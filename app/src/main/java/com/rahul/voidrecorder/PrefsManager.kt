package com.rahul.voidrecorder

import android.content.Context
import android.media.MediaRecorder
import android.net.Uri

class PrefsManager(context: Context) {
    private val prefs = context.getSharedPreferences("void_recorder_v2_prefs", Context.MODE_PRIVATE)

    var autoRecordPhone: Boolean
        get() = prefs.getBoolean(KEY_AUTO_PHONE, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_PHONE, value).apply()

    var autoRecordVoip: Boolean
        get() = prefs.getBoolean(KEY_AUTO_VOIP, true)
        set(value) = prefs.edit().putBoolean(KEY_AUTO_VOIP, value).apply()

    var audioSourceKey: String
        get() = prefs.getString(KEY_AUDIO_SOURCE, SRC_MIC) ?: SRC_MIC
        set(value) = prefs.edit().putString(KEY_AUDIO_SOURCE, value).apply()

    var backupTreeUri: String?
        get() = prefs.getString(KEY_BACKUP_TREE_URI, null)
        set(value) = prefs.edit().putString(KEY_BACKUP_TREE_URI, value).apply()

    fun getAudioSourceInt(): Int {
        return when (audioSourceKey) {
            SRC_VOICE_RECOGNITION -> MediaRecorder.AudioSource.VOICE_RECOGNITION
            SRC_VOICE_COMMUNICATION -> MediaRecorder.AudioSource.VOICE_COMMUNICATION
            SRC_UNPROCESSED -> MediaRecorder.AudioSource.UNPROCESSED
            else -> MediaRecorder.AudioSource.MIC
        }
    }

    fun getAudioSourceLabel(): String {
        return when (audioSourceKey) {
            SRC_VOICE_RECOGNITION -> "Voice Recognition"
            SRC_VOICE_COMMUNICATION -> "Voice Communication"
            SRC_UNPROCESSED -> "Unprocessed"
            else -> "Microphone"
        }
    }

    fun getBackupFolderDisplayName(): String {
        val raw = backupTreeUri ?: return "Not set"
        val parsed = Uri.parse(raw)
        val seg = parsed.lastPathSegment ?: raw
        return seg.substringAfterLast(':').ifBlank { seg }
    }

    companion object {
        private const val KEY_AUTO_PHONE = "auto_record_phone"
        private const val KEY_AUTO_VOIP = "auto_record_voip"
        private const val KEY_AUDIO_SOURCE = "audio_source"
        private const val KEY_BACKUP_TREE_URI = "backup_tree_uri"

        const val SRC_MIC = "mic"
        const val SRC_VOICE_RECOGNITION = "voice_recognition"
        const val SRC_VOICE_COMMUNICATION = "voice_communication"
        const val SRC_UNPROCESSED = "unprocessed"

        val ALL_SOURCES = listOf(
            SRC_MIC to "Microphone (Best for Speakerphone / Offline)",
            SRC_VOICE_RECOGNITION to "Voice Recognition",
            SRC_VOICE_COMMUNICATION to "Voice Communication (VoIP)",
            SRC_UNPROCESSED to "Unprocessed (Raw Mic)"
        )
    }
}
