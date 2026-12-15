package com.example.core

import android.content.Context
import android.os.StatFs
import android.text.format.Formatter
import java.io.File
import java.net.URI
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

object Formatters {

  private val URL_EXTRACT_REGEX = Regex("""https?://[^\s<>"']+""", RegexOption.IGNORE_CASE)

  fun extractFirstHttpUrl(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val match = URL_EXTRACT_REGEX.find(text.trim()) ?: return null
    val candidate = match.value.trimEnd('.', ',', ';', ')', ']')
    return if (isValidHttpUrl(candidate)) candidate else null
  }

  fun isValidHttpUrl(url: String): Boolean {
    val trimmed = url.trim()
    if (trimmed.isEmpty()) return false
    return try {
      val uri = URI(trimmed)
      val scheme = uri.scheme?.lowercase(Locale.US)
      (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    } catch (_: Exception) {
      false
    }
  }

  fun sanitizeFileName(raw: String, fallback: String = "media"): String {
    val cleaned = raw
      .replace(Regex("""[\\/:*?"<>|\u0000-\u001F]"""), "_")
      .replace(Regex("""\s+"""), " ")
      .trim()
      .trim('.')
    val safe = if (cleaned.isBlank()) fallback else cleaned
    return safe.take(120)
  }

  fun formatBytes(context: Context, bytes: Long): String {
    if (bytes < 0L) return ""
    return Formatter.formatFileSize(context, bytes)
  }

  fun formatSpeed(context: Context, bytesPerSecond: Long): String {
    if (bytesPerSecond <= 0L) return ""
    return "${Formatter.formatShortFileSize(context, bytesPerSecond)}/s"
  }

  fun formatDurationSeconds(totalSeconds: Long?): String {
    if (totalSeconds == null || totalSeconds <= 0L) return ""
    val hours = totalSeconds / 3600
    val minutes = (totalSeconds % 3600) / 60
    val seconds = totalSeconds % 60
    val nf = NumberFormat.getIntegerInstance(Locale.getDefault())
    nf.minimumIntegerDigits = 2
    return if (hours > 0) {
      "$hours:${nf.format(minutes)}:${nf.format(seconds)}"
    } else {
      "$minutes:${nf.format(seconds)}"
    }
  }

  fun formatTimestamp(epochMillis: Long): String {
    if (epochMillis <= 0L) return ""
    return DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
      .format(Date(epochMillis))
  }

  fun availableBytesInDir(dir: File): Long {
    return try {
      if (!dir.exists()) dir.mkdirs()
      val stat = StatFs(dir.absolutePath)
      stat.availableBytes
    } catch (_: Exception) {
      Long.MAX_VALUE
    }
  }
}
