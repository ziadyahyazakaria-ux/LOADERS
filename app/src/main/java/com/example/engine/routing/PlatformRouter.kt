package com.example.engine.routing

import java.net.URI
import java.util.Locale

object PlatformRouter {

  private val YOUTUBE_EXACT_HOSTS = setOf(
    "youtube.com",
    "youtu.be",
    "youtube-nocookie.com",
  )

  private val PINTEREST_DOMAIN_REGEX = Regex(
    """^(?:[a-z0-9-]+\.)*pinterest\.(?:com|co\.[a-z]{2}|com\.[a-z]{2}|[a-z]{2,3})$""",
    RegexOption.IGNORE_CASE,
  )

  private val PINIMG_DOMAIN_REGEX = Regex(
    """^(?:[a-z0-9-]+\.)*pinimg\.com$""",
    RegexOption.IGNORE_CASE,
  )

  fun extractHost(rawUrl: String): String? {
    val trimmed = rawUrl.trim()
    if (trimmed.isEmpty()) return null
    val parsed = runCatching { URI(trimmed) }.getOrNull() ?: return null
    val scheme = parsed.scheme?.lowercase(Locale.US)
    if (scheme != "http" && scheme != "https") return null
    return parsed.host?.lowercase(Locale.US)?.trimEnd('.')?.takeIf { it.isNotEmpty() }
  }

  fun isYouTubeHost(host: String): Boolean {
    val h = host.lowercase(Locale.US).trimEnd('.')
    return h in YOUTUBE_EXACT_HOSTS ||
      h.endsWith(".youtube.com") ||
      h.endsWith(".youtube-nocookie.com")
  }

  fun isYouTubeUrl(rawUrl: String): Boolean {
    val host = extractHost(rawUrl) ?: return false
    return isYouTubeHost(host)
  }

  fun isPinterestShortHost(host: String): Boolean {
    val h = host.lowercase(Locale.US).trimEnd('.')
    return h == "pin.it"
  }

  fun isPinterestHost(host: String): Boolean {
    val h = host.lowercase(Locale.US).trimEnd('.')
    return isPinterestShortHost(h) ||
      PINTEREST_DOMAIN_REGEX.matches(h) ||
      PINIMG_DOMAIN_REGEX.matches(h)
  }

  fun isPinterestUrl(rawUrl: String): Boolean {
    val host = extractHost(rawUrl) ?: return false
    return isPinterestHost(host)
  }

  fun classify(rawUrl: String): PlatformType {
    val host = extractHost(rawUrl) ?: return PlatformType.GENERIC
    return when {
      isYouTubeHost(host) -> PlatformType.YOUTUBE
      isPinterestHost(host) -> PlatformType.PINTEREST
      else -> PlatformType.GENERIC
    }
  }
}
