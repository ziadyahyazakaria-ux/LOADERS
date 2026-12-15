package com.example.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class DiagnosticsLog {
  private val _entries = MutableStateFlow<List<String>>(emptyList())
  val entries: StateFlow<List<String>> = _entries.asStateFlow()

  private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

  fun log(tag: String, message: String) {
    val sanitized = redactSensitive(message)
    val line = "${timeFormat.format(Date())} [$tag] $sanitized"
    _entries.update { current ->
      (current + line).takeLast(MAX_ENTRIES)
    }
  }

  fun clear() {
    _entries.value = emptyList()
  }

  companion object {
    private const val MAX_ENTRIES = 200
    private val SENSITIVE_QUERY_REGEX =
      Regex("([?&](?:signature|sig|lsig|token|auth|key|cookie|expires|policy)=)[^&\\s]+", RegexOption.IGNORE_CASE)
    private val COOKIE_HEADER_REGEX =
      Regex("(cookie|authorization|set-cookie)\\s*:\\s*[^\\r\\n]+", RegexOption.IGNORE_CASE)

    fun redactSensitive(input: String): String {
      return input
        .replace(SENSITIVE_QUERY_REGEX, "$1[REDACTED]")
        .replace(COOKIE_HEADER_REGEX, "$1: [REDACTED]")
        .take(500)
    }
  }
}
