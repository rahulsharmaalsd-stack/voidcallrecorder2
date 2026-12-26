package com.rahul.voidrecorder

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.ContactsContract
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class RecordingItem(
    val file: File,
    val displayName: String,
    val category: String,
    val timestampMs: Long,
    val durationMs: Long,
    val sizeBytes: Long
)

object RecordingStorage {

    fun getRecordingsDir(context: Context): File {
        val dir = File(context.filesDir, "recordings")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun createOutputFile(context: Context, category: String, label: String): File {
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val safeCat = category.uppercase(Locale.US).replace(Regex("[^A-Z0-9]"), "")
        val safeLabel = label.trim()
            .replace(Regex("[^a-zA-Z0-9 _+-]"), "")
            .replace(Regex("\\s+"), "_")
            .take(36)
            .ifBlank { "Recording" }
        return File(getRecordingsDir(context), "${ts}_${safeCat}_${safeLabel}.m4a")
    }

    fun listRecordings(context: Context): List<RecordingItem> {
        val files = getRecordingsDir(context).listFiles { f ->
            f.isFile && (f.name.endsWith(".m4a", true) || f.name.endsWith(".mp3", true) || f.name.endsWith(".3gp", true))
        } ?: return emptyList()

        return files
            .filter { it.length() > 1024 }
            .sortedByDescending { it.lastModified() }
            .map { file ->
                val base = file.nameWithoutExtension
                val parts = base.split("_")
                val category = when {
                    parts.size >= 3 && parts[2].equals("PHONE", true) -> "PHONE"
                    parts.size >= 3 && (parts[2].equals("WHATSAPP", true) || parts[2].equals("VOIP", true)) -> "WHATSAPP"
                    parts.size >= 3 && parts[2].equals("MANUAL", true) -> "MANUAL"
                    else -> "MANUAL"
                }
                val title = if (parts.size >= 4 && parts[0].length == 8 && parts[1].length == 6) {
                    parts.drop(3).joinToString(" ").replace("_", " ").trim().ifBlank { base }
                } else {
                    base.replace("_", " ")
                }
                RecordingItem(
                    file = file,
                    displayName = title,
                    category = category,
                    timestampMs = file.lastModified(),
                    durationMs = readDurationMs(file),
                    sizeBytes = file.length()
                )
            }
    }

    private fun readDurationMs(file: File): Long {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(file.absolutePath)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        } catch (_: Exception) {
            0L
        } finally {
            try {
                retriever.release()
            } catch (_: Exception) {
            }
        }
    }

    fun resolveContactName(context: Context, phoneNumber: String?): String? {
        if (phoneNumber.isNullOrBlank()) return null
        return try {
            val uri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(phoneNumber)
            )
            context.contentResolver.query(
                uri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) cursor.getString(0) else null
            }
        } catch (_: Exception) {
            null
        }
    }

    fun copyFileToBackupTree(context: Context, sourceFile: File, treeUriStr: String): Boolean {
        return try {
            val treeUri = Uri.parse(treeUriStr)
            val root = DocumentFile.fromTreeUri(context, treeUri) ?: return false
            if (root.findFile(sourceFile.name) != null) return true
            val dest = root.createFile("audio/mp4", sourceFile.name) ?: return false
            context.contentResolver.openOutputStream(dest.uri)?.use { out ->
                sourceFile.inputStream().use { inp -> inp.copyTo(out) }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun copyFileToDocumentUri(context: Context, sourceFile: File, destUri: Uri): Boolean {
        return try {
            context.contentResolver.openOutputStream(destUri)?.use { out ->
                sourceFile.inputStream().use { inp -> inp.copyTo(out) }
            } ?: return false
            true
        } catch (_: Exception) {
            false
        }
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60
        val secs = totalSec % 60
        return String.format(Locale.US, "%02d:%02d", mins, secs)
    }

    fun formatSize(bytes: Long): String {
        return when {
            bytes >= 1024 * 1024 -> String.format(Locale.US, "%.1f MB", bytes / (1024.0 * 1024.0))
            bytes >= 1024 -> String.format(Locale.US, "%d KB", bytes / 1024)
            else -> "$bytes B"
        }
    }
}
