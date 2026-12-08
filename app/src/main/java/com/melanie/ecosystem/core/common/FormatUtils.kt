package com.melanie.ecosystem.core.common

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object FormatUtils {

    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "0 B"
        if (bytes < 1024L) return "$bytes B"
        val units = arrayOf("KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = -1
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }

    fun formatSpeed(bytesPerSec: Long): String {
        if (bytesPerSec <= 0L) return "0 B/s"
        return "${formatBytes(bytesPerSec)}/s"
    }

    fun formatEta(seconds: Long): String {
        if (seconds <= 0L) return "--"
        val mins = seconds / 60
        val secs = seconds % 60
        return if (mins > 0) "${mins}m ${secs}s" else "${secs}s"
    }

    fun formatTimestamp(millis: Long): String {
        val formatter = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
        return formatter.format(Date(millis))
    }

    /**
     * Prevents directory traversal, control characters, path separators, and empty filenames.
     */
    fun sanitizeFileName(rawName: String?): String {
        val candidate = rawName
            ?.replace('\u0000', '_')
            ?.substringAfterLast('/')
            ?.substringAfterLast('\\')
            ?.trim()
            .orEmpty()

        val cleaned = candidate
            .replace(Regex("[\\r\\n\\t<>:\"|?*]"), "_")
            .replace("..", "_")
            .trim('.', ' ')

        if (cleaned.isBlank() || cleaned == "." || cleaned == "..") {
            return "received_file_${System.currentTimeMillis()}.bin"
        }
        return if (cleaned.length > 180) {
            val ext = cleaned.substringAfterLast('.', "")
            if (ext.isNotBlank() && ext.length <= 12) {
                "${cleaned.take(165)}.$ext"
            } else {
                cleaned.take(180)
            }
        } else {
            cleaned
        }
    }
}
