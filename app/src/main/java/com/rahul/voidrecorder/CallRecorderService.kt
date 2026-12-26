package com.rahul.voidrecorder

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioManager
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.telephony.TelephonyManager
import androidx.core.app.NotificationCompat
import java.io.File
import java.util.concurrent.Executors

class CallRecorderService : Service() {

    private lateinit var prefs: PrefsManager
    private lateinit var audioManager: AudioManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private var mediaRecorder: MediaRecorder? = null
    private var currentOutputFile: File? = null
    private var activeRecordingType: String? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private var lastPhoneNumber: String? = null
    private var isCellularCallActive: Boolean = false
    private var voipDebounceRunnable: Runnable? = null

    private val voipPollRunnable = object : Runnable {
        override fun run() {
            checkVoipAudioMode()
            mainHandler.postDelayed(this, 1200L)
        }
    }

    private val phoneStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != TelephonyManager.ACTION_PHONE_STATE_CHANGED) return
            val stateStr = intent.getStringExtra(TelephonyManager.EXTRA_STATE) ?: return
            @Suppress("DEPRECATION")
            val incomingNum = intent.getStringExtra(TelephonyManager.EXTRA_INCOMING_NUMBER)
            if (!incomingNum.isNullOrBlank()) lastPhoneNumber = incomingNum

            when (stateStr) {
                TelephonyManager.EXTRA_STATE_OFFHOOK -> {
                    isCellularCallActive = true
                    if (prefs.autoRecordPhone && activeRecordingType == null) {
                        val contact = RecordingStorage.resolveContactName(this@CallRecorderService, lastPhoneNumber)
                        startRecordingInternal("PHONE", contact ?: lastPhoneNumber ?: "PhoneCall")
                    }
                }
                TelephonyManager.EXTRA_STATE_IDLE -> {
                    isCellularCallActive = false
                    lastPhoneNumber = null
                    if (activeRecordingType == "PHONE") {
                        stopRecordingInternal()
                    }
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        prefs = PrefsManager(this)
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        createNotificationChannel()
        startForegroundCompat(buildNotification("Ready", "Listening for Phone & WhatsApp calls (Offline)"))

        val filter = IntentFilter(TelephonyManager.ACTION_PHONE_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(phoneStateReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(phoneStateReceiver, filter)
        }

        mainHandler.postDelayed(voipPollRunnable, 1500L)
        notifyUiStateChanged()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE_MANUAL -> toggleManualRecording()
            ACTION_STOP_SERVICE -> {
                stopRecordingInternal()
                stopSelf()
                return START_NOT_STICKY
            }
        }
        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        mainHandler.removeCallbacksAndMessages(null)
        stopRecordingInternal()
        try {
            unregisterReceiver(phoneStateReceiver)
        } catch (_: Exception) {
        }
        instance = null
        notifyUiStateChanged()
    }

    private fun checkVoipAudioMode() {
        val mode = try { audioManager.mode } catch (_: Exception) { AudioManager.MODE_NORMAL }
        if (mode == AudioManager.MODE_IN_COMMUNICATION) {
            if (!isCellularCallActive && activeRecordingType == null && prefs.autoRecordVoip && voipDebounceRunnable == null) {
                val r = Runnable {
                    voipDebounceRunnable = null
                    val cur = try { audioManager.mode } catch (_: Exception) { AudioManager.MODE_NORMAL }
                    if (cur == AudioManager.MODE_IN_COMMUNICATION && !isCellularCallActive && activeRecordingType == null && prefs.autoRecordVoip) {
                        startRecordingInternal("WHATSAPP", "WhatsApp_VoIP_Call")
                    }
                }
                voipDebounceRunnable = r
                mainHandler.postDelayed(r, 700L)
            }
        } else {
            voipDebounceRunnable?.let {
                mainHandler.removeCallbacks(it)
                voipDebounceRunnable = null
            }
            if (activeRecordingType == "WHATSAPP") {
                stopRecordingInternal()
            }
        }
    }

    fun toggleManualRecording() {
        if (activeRecordingType == "MANUAL") {
            stopRecordingInternal()
        } else if (activeRecordingType == null) {
            startRecordingInternal("MANUAL", "Voice_Note")
        }
    }

    fun isCurrentlyRecording(): Boolean = activeRecordingType != null
    fun getActiveType(): String? = activeRecordingType

    private fun startRecordingInternal(category: String, label: String) {
        if (mediaRecorder != null) return
        val outFile = RecordingStorage.createOutputFile(this, category, label)
        acquireWakeLock()

        val sources = linkedSetOf(
            prefs.getAudioSourceInt(),
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION
        )

        var started = false
        for (src in sources) {
            val rec = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                MediaRecorder(this)
            } else {
                @Suppress("DEPRECATION")
                MediaRecorder()
            }
            try {
                rec.setAudioSource(src)
                rec.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
                rec.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                rec.setAudioSamplingRate(44100)
                rec.setAudioEncodingBitRate(96000)
                rec.setOutputFile(outFile.absolutePath)
                rec.prepare()
                rec.start()
                mediaRecorder = rec
                currentOutputFile = outFile
                activeRecordingType = category
                started = true
                updateNotification("Recording $category", label.replace("_", " "))
                break
            } catch (_: Exception) {
                try {
                    rec.reset()
                    rec.release()
                } catch (_: Exception) {
                }
            }
        }

        if (!started) {
            if (outFile.exists()) outFile.delete()
            releaseWakeLock()
        }
        notifyUiStateChanged()
    }

    private fun stopRecordingInternal() {
        val rec = mediaRecorder
        val finished = currentOutputFile
        mediaRecorder = null
        currentOutputFile = null
        activeRecordingType = null

        if (rec != null) {
            try { rec.stop() } catch (_: Exception) {}
            try { rec.reset(); rec.release() } catch (_: Exception) {}
        }

        releaseWakeLock()
        updateNotification("Ready", "Listening for Phone & WhatsApp calls (Offline)")

        if (finished != null && finished.exists()) {
            if (finished.length() < 1500) {
                finished.delete()
            } else {
                val treeUri = prefs.backupTreeUri
                if (!treeUri.isNullOrBlank()) {
                    ioExecutor.execute {
                        RecordingStorage.copyFileToBackupTree(this, finished, treeUri)
                    }
                }
            }
        }
        notifyUiStateChanged()
    }

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun updateNotification(title: String, text: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(title, text))
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val ch = NotificationChannel(CHANNEL_ID, "Void Recorder", NotificationManager.IMPORTANCE_LOW).apply {
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(ch)
        }
    }

    private fun buildNotification(title: String, text: String): Notification {
        val pi = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notif_rec)
            .setContentTitle(title)
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(pi)
            .build()
    }

    private fun acquireWakeLock() {
        try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "VoidRecorder::WakeLock")
            wakeLock?.acquire(3 * 60 * 60 * 1000L)
        } catch (_: Exception) {}
    }

    private fun releaseWakeLock() {
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
            wakeLock = null
        } catch (_: Exception) {}
    }

    private fun notifyUiStateChanged() {
        sendBroadcast(Intent(ACTION_STATE_CHANGED).setPackage(packageName))
    }

    companion object {
        private const val CHANNEL_ID = "void_recorder_v2_ch"
        private const val NOTIF_ID = 4092
        const val ACTION_STATE_CHANGED = "com.rahul.voidrecorder.STATE_CHANGED"
        const val ACTION_TOGGLE_MANUAL = "com.rahul.voidrecorder.TOGGLE_MANUAL"
        const val ACTION_STOP_SERVICE = "com.rahul.voidrecorder.STOP_SERVICE"

        @Volatile
        var instance: CallRecorderService? = null
            private set
    }
}
