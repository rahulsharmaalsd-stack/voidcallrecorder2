package com.rahul.voidrecorder

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var prefs: PrefsManager
    private lateinit var adapter: RecordingsAdapter

    private lateinit var tvServiceStatus: TextView
    private lateinit var btnToggleMonitor: TextView
    private lateinit var btnToggleSettings: TextView
    private lateinit var layoutPermissionsBanner: LinearLayout
    private lateinit var btnGrantPermissions: TextView
    private lateinit var layoutSettingsPanel: LinearLayout
    private lateinit var switchAutoPhone: SwitchCompat
    private lateinit var switchAutoVoip: SwitchCompat
    private lateinit var btnAudioSource: TextView
    private lateinit var tvBackupFolder: TextView
    private lateinit var btnPickFolder: TextView
    private lateinit var btnBackupAll: TextView
    private lateinit var btnManualRecord: TextView

    private lateinit var filterAll: TextView
    private lateinit var filterPhone: TextView
    private lateinit var filterWhatsApp: TextView
    private lateinit var filterManual: TextView

    private lateinit var recyclerRecordings: RecyclerView
    private lateinit var tvEmptyState: TextView

    private lateinit var layoutPlayerBar: LinearLayout
    private lateinit var tvNowPlaying: TextView
    private lateinit var tvPlayerTime: TextView
    private lateinit var btnPlayerPlayPause: TextView
    private lateinit var btnPlayerClose: TextView
    private lateinit var seekBarPlayer: SeekBar

    private var allRecordings: List<RecordingItem> = emptyList()
    private var currentFilter: String = "ALL"
    private var pendingDriveExportItem: RecordingItem? = null

    private var mediaPlayer: MediaPlayer? = null
    private val uiHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newSingleThreadExecutor()

    private val seekUpdater = object : Runnable {
        override fun run() {
            val mp = mediaPlayer ?: return
            try {
                if (mp.isPlaying) {
                    val pos = mp.currentPosition
                    val dur = mp.duration.coerceAtLeast(1)
                    seekBarPlayer.max = dur
                    seekBarPlayer.progress = pos
                    tvPlayerTime.text = "${RecordingStorage.formatDuration(pos.toLong())} / ${RecordingStorage.formatDuration(dur.toLong())}"
                    uiHandler.postDelayed(this, 300L)
                }
            } catch (_: Exception) {}
        }
    }

    private val stateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            updateServiceStatusUi()
            reloadRecordings()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updatePermissionsBanner()
    }

    private val pickFolderLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri: Uri? ->
        if (uri != null) {
            try {
                contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            } catch (_: Exception) {}
            prefs.backupTreeUri = uri.toString()
            tvBackupFolder.text = prefs.getBackupFolderDisplayName()
            Toast.makeText(this, "Auto-backup folder saved", Toast.LENGTH_SHORT).show()
        }
    }

    private val saveToDriveLauncher = registerForActivityResult(
        ActivityResultContracts.CreateDocument("audio/mp4")
    ) { uri: Uri? ->
        val item = pendingDriveExportItem
        pendingDriveExportItem = null
        if (uri != null && item != null) {
            ioExecutor.execute {
                val ok = RecordingStorage.copyFileToDocumentUri(this, item.file, uri)
                runOnUiThread {
                    Toast.makeText(this, if (ok) "Saved to Google Drive / Storage" else "Export failed", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        // Android 15/16/17 Edge-to-Edge safe insets (status bar + 3-button nav bar)
        val root = findViewById<LinearLayout>(R.id.rootLayout)
        val baseH = (20 * resources.displayMetrics.density).toInt()
        val baseTop = (14 * resources.displayMetrics.density).toInt()
        val baseBottom = (12 * resources.displayMetrics.density).toInt()
        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            v.setPadding(baseH + bars.left, baseTop + bars.top, baseH + bars.right, baseBottom + bars.bottom)
            insets
        }

        prefs = PrefsManager(this)
        bindViews()
        setupControls()
        setupRecycler()
        updatePermissionsBanner()
        updateServiceStatusUi()
        reloadRecordings()
    }

    override fun onResume() {
        super.onResume()
        val filter = IntentFilter(CallRecorderService.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(stateReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(stateReceiver, filter)
        }
        updatePermissionsBanner()
        updateServiceStatusUi()
        reloadRecordings()
    }

    override fun onPause() {
        super.onPause()
        try { unregisterReceiver(stateReceiver) } catch (_: Exception) {}
    }

    override fun onDestroy() {
        super.onDestroy()
        stopPlayback()
    }

    private fun bindViews() {
        tvServiceStatus = findViewById(R.id.tvServiceStatus)
        btnToggleMonitor = findViewById(R.id.btnToggleMonitor)
        btnToggleSettings = findViewById(R.id.btnToggleSettings)
        layoutPermissionsBanner = findViewById(R.id.layoutPermissionsBanner)
        btnGrantPermissions = findViewById(R.id.btnGrantPermissions)
        layoutSettingsPanel = findViewById(R.id.layoutSettingsPanel)
        switchAutoPhone = findViewById(R.id.switchAutoPhone)
        switchAutoVoip = findViewById(R.id.switchAutoVoip)
        btnAudioSource = findViewById(R.id.btnAudioSource)
        tvBackupFolder = findViewById(R.id.tvBackupFolder)
        btnPickFolder = findViewById(R.id.btnPickFolder)
        btnBackupAll = findViewById(R.id.btnBackupAll)
        btnManualRecord = findViewById(R.id.btnManualRecord)

        filterAll = findViewById(R.id.filterAll)
        filterPhone = findViewById(R.id.filterPhone)
        filterWhatsApp = findViewById(R.id.filterWhatsApp)
        filterManual = findViewById(R.id.filterManual)

        recyclerRecordings = findViewById(R.id.recyclerRecordings)
        tvEmptyState = findViewById(R.id.tvEmptyState)

        layoutPlayerBar = findViewById(R.id.layoutPlayerBar)
        tvNowPlaying = findViewById(R.id.tvNowPlaying)
        tvPlayerTime = findViewById(R.id.tvPlayerTime)
        btnPlayerPlayPause = findViewById(R.id.btnPlayerPlayPause)
        btnPlayerClose = findViewById(R.id.btnPlayerClose)
        seekBarPlayer = findViewById(R.id.seekBarPlayer)
    }

    private fun setupControls() {
        switchAutoPhone.isChecked = prefs.autoRecordPhone
        switchAutoVoip.isChecked = prefs.autoRecordVoip
        btnAudioSource.text = "${prefs.getAudioSourceLabel()} ▾"
        tvBackupFolder.text = prefs.getBackupFolderDisplayName()

        switchAutoPhone.setOnCheckedChangeListener { _, checked -> prefs.autoRecordPhone = checked }
        switchAutoVoip.setOnCheckedChangeListener { _, checked -> prefs.autoRecordVoip = checked }

        btnToggleSettings.setOnClickListener {
            val show = layoutSettingsPanel.visibility != View.VISIBLE
            layoutSettingsPanel.visibility = if (show) View.VISIBLE else View.GONE
            btnToggleSettings.text = if (show) "Settings ▴" else "Settings ▾"
        }

        btnGrantPermissions.setOnClickListener { requestAllPermissions() }

        btnToggleMonitor.setOnClickListener {
            if (!hasCorePermissions()) {
                requestAllPermissions()
                return@setOnClickListener
            }
            if (CallRecorderService.instance == null) {
                ContextCompat.startForegroundService(this, Intent(this, CallRecorderService::class.java))
            } else {
                val stopIntent = Intent(this, CallRecorderService::class.java).setAction(CallRecorderService.ACTION_STOP_SERVICE)
                startService(stopIntent)
            }
        }

        btnManualRecord.setOnClickListener {
            if (!hasCorePermissions()) {
                requestAllPermissions()
                return@setOnClickListener
            }
            val i = Intent(this, CallRecorderService::class.java).setAction(CallRecorderService.ACTION_TOGGLE_MANUAL)
            ContextCompat.startForegroundService(this, i)
        }

        btnAudioSource.setOnClickListener {
            val labels = PrefsManager.ALL_SOURCES.map { it.second }.toTypedArray()
            val keys = PrefsManager.ALL_SOURCES.map { it.first }
            val currentIdx = keys.indexOf(prefs.audioSourceKey).coerceAtLeast(0)
            AlertDialog.Builder(this)
                .setTitle("Select Audio Source")
                .setSingleChoiceItems(labels, currentIdx) { dialog, which ->
                    prefs.audioSourceKey = keys[which]
                    btnAudioSource.text = "${prefs.getAudioSourceLabel()} ▾"
                    dialog.dismiss()
                }
                .show()
        }

        btnPickFolder.setOnClickListener { pickFolderLauncher.launch(null) }

        btnBackupAll.setOnClickListener {
            val treeUri = prefs.backupTreeUri
            if (treeUri.isNullOrBlank()) {
                Toast.makeText(this, "Tap 'Folder' first", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            val list = RecordingStorage.listRecordings(this)
            if (list.isEmpty()) {
                Toast.makeText(this, "No recordings to sync", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            ioExecutor.execute {
                var synced = 0
                for (item in list) {
                    if (RecordingStorage.copyFileToBackupTree(this, item.file, treeUri)) synced++
                }
                runOnUiThread {
                    Toast.makeText(this, "Synced $synced / ${list.size} recordings", Toast.LENGTH_SHORT).show()
                }
            }
        }

        filterAll.setOnClickListener { setFilter("ALL") }
        filterPhone.setOnClickListener { setFilter("PHONE") }
        filterWhatsApp.setOnClickListener { setFilter("WHATSAPP") }
        filterManual.setOnClickListener { setFilter("MANUAL") }

        btnPlayerPlayPause.setOnClickListener {
            val mp = mediaPlayer ?: return@setOnClickListener
            if (mp.isPlaying) {
                mp.pause()
                btnPlayerPlayPause.text = "Play"
            } else {
                mp.start()
                btnPlayerPlayPause.text = "Pause"
                uiHandler.post(seekUpdater)
            }
        }

        btnPlayerClose.setOnClickListener { stopPlayback() }

        seekBarPlayer.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser) mediaPlayer?.seekTo(progress)
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        })
    }

    private fun setupRecycler() {
        adapter = RecordingsAdapter(
            onPlay = { startPlayback(it) },
            onSaveDrive = { item ->
                pendingDriveExportItem = item
                saveToDriveLauncher.launch(item.file.name)
            },
            onShare = { shareRecording(it) },
            onRename = { showRenameDialog(it) },
            onDelete = { showDeleteDialog(it) }
        )
        recyclerRecordings.layoutManager = LinearLayoutManager(this)
        recyclerRecordings.adapter = adapter
    }

    private fun setFilter(filter: String) {
        currentFilter = filter
        val pills = listOf(filterAll to "ALL", filterPhone to "PHONE", filterWhatsApp to "WHATSAPP", filterManual to "MANUAL")
        for ((tv, key) in pills) {
            if (key == filter) {
                tv.setBackgroundResource(R.drawable.bg_pill_active)
                tv.setTextColor(ContextCompat.getColor(this, R.color.pure_black))
            } else {
                tv.setBackgroundResource(R.drawable.bg_pill)
                tv.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            }
        }
        applyFilter()
    }

    private fun reloadRecordings() {
        ioExecutor.execute {
            val list = RecordingStorage.listRecordings(this)
            runOnUiThread {
                allRecordings = list
                applyFilter()
            }
        }
    }

    private fun applyFilter() {
        val filtered = if (currentFilter == "ALL") allRecordings else allRecordings.filter { it.category == currentFilter }
        adapter.submitList(filtered)
        tvEmptyState.visibility = if (filtered.isEmpty()) View.VISIBLE else View.GONE
    }

    private fun updateServiceStatusUi() {
        val svc = CallRecorderService.instance
        if (svc == null) {
            tvServiceStatus.text = "● Monitor OFF"
            tvServiceStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_amber))
            btnToggleMonitor.text = "Start Monitor"
            btnToggleMonitor.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            btnManualRecord.text = "● REC"
        } else if (svc.isCurrentlyRecording()) {
            val active = svc.getActiveType() ?: "AUDIO"
            tvServiceStatus.text = "● RECORDING ($active)"
            tvServiceStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_red))
            btnToggleMonitor.text = "Stop Monitor"
            btnToggleMonitor.setTextColor(ContextCompat.getColor(this, R.color.accent_red))
            btnManualRecord.text = if (active == "MANUAL") "■ STOP" else "● LIVE"
        } else {
            tvServiceStatus.text = "● Monitor ACTIVE (Ready)"
            tvServiceStatus.setTextColor(ContextCompat.getColor(this, R.color.accent_green))
            btnToggleMonitor.text = "Stop Monitor"
            btnToggleMonitor.setTextColor(ContextCompat.getColor(this, R.color.text_secondary))
            btnManualRecord.text = "● REC"
        }
    }

    private fun hasCorePermissions(): Boolean {
        val mic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val phone = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_PHONE_STATE) == PackageManager.PERMISSION_GRANTED
        return mic && phone
    }

    private fun updatePermissionsBanner() {
        layoutPermissionsBanner.visibility = if (hasCorePermissions()) View.GONE else View.VISIBLE
    }

    private fun requestAllPermissions() {
        val perms = mutableListOf(
            Manifest.permission.RECORD_AUDIO,
            Manifest.permission.READ_PHONE_STATE,
            Manifest.permission.READ_CALL_LOG,
            Manifest.permission.READ_CONTACTS
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            perms.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        permissionLauncher.launch(perms.toTypedArray())
    }

    private fun startPlayback(item: RecordingItem) {
        stopPlayback()
        try {
            val mp = MediaPlayer().apply {
                setDataSource(item.file.absolutePath)
                prepare()
                setOnCompletionListener {
                    btnPlayerPlayPause.text = "Play"
                    seekBarPlayer.progress = seekBarPlayer.max
                }
                start()
            }
            mediaPlayer = mp
            layoutPlayerBar.visibility = View.VISIBLE
            tvNowPlaying.text = item.displayName
            btnPlayerPlayPause.text = "Pause"
            uiHandler.post(seekUpdater)
        } catch (_: Exception) {
            Toast.makeText(this, "Could not play recording", Toast.LENGTH_SHORT).show()
        }
    }

    private fun stopPlayback() {
        uiHandler.removeCallbacks(seekUpdater)
        mediaPlayer?.let {
            try { if (it.isPlaying) it.stop(); it.release() } catch (_: Exception) {}
        }
        mediaPlayer = null
        layoutPlayerBar.visibility = View.GONE
    }

    private fun shareRecording(item: RecordingItem) {
        try {
            val uri = FileProvider.getUriForFile(this, "${packageName}.fileprovider", item.file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "audio/mp4"
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(intent, "Share Recording"))
        } catch (_: Exception) {
            Toast.makeText(this, "Share failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun showRenameDialog(item: RecordingItem) {
        val input = EditText(this).apply {
            setText(item.displayName)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setSelection(text.length)
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Recording")
            .setView(input)
            .setPositiveButton("Save") { _, _ ->
                val newLabel = input.text.toString().trim()
                    .replace(Regex("[^a-zA-Z0-9 _+-]"), "")
                    .replace(Regex("\\s+"), "_")
                if (newLabel.isNotBlank()) {
                    val parts = item.file.nameWithoutExtension.split("_")
                    val prefix = if (parts.size >= 3 && parts[0].length == 8 && parts[1].length == 6) {
                        "${parts[0]}_${parts[1]}_${parts[2]}_"
                    } else {
                        "20260101_000000_${item.category}_"
                    }
                    val dest = File(item.file.parentFile, "${prefix}${newLabel}.m4a")
                    if (item.file.renameTo(dest)) reloadRecordings()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showDeleteDialog(item: RecordingItem) {
        AlertDialog.Builder(this)
            .setTitle("Delete Recording?")
            .setMessage(item.displayName)
            .setPositiveButton("Delete") { _, _ ->
                stopPlayback()
                if (item.file.delete()) reloadRecordings()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
