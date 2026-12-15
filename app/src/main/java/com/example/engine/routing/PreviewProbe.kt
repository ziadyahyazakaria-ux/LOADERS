package com.example.engine.routing

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Best-effort metadata for the first paint of the format sheet.
 *
 * One unauthenticated request per analysis: YouTube uses the public oEmbed endpoint, every other
 * host is read for its Open Graph title and image. [probe] never throws and returns null on any
 * failure, so the caller can drop the preview without touching the extraction path.
 */
class PreviewProbe(
  customHttpClient: OkHttpClient? = null,
) {

  private val httpClient: OkHttpClient = customHttpClient ?: OkHttpClient.Builder()
    .connectTimeout(CONNECT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .readTimeout(READ_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .callTimeout(CALL_TIMEOUT_MS, TimeUnit.MILLISECONDS)
    .retryOnConnectionFailure(false)
    .build()

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  suspend fun probe(rawUrl: String): PreviewMedia? {
    val url = rawUrl.trim()
    if (!url.startsWith("http://", ignoreCase = true) &&
      !url.startsWith("https://", ignoreCase = true)
    ) {
      return null
    }
    return try {
      withTimeoutOrNull(TOTAL_TIMEOUT_MS) {
        withContext(Dispatchers.IO) {
          if (PlatformRouter.isYouTubeUrl(url)) probeYouTube(url) else probeOpenGraph(url)
        }
      }
    } catch (c: CancellationException) {
      throw c
    } catch (t: Throwable) {
      null
    }
  }

  private fun probeYouTube(url: String): PreviewMedia? {
    val encoded = URLEncoder.encode(url, "UTF-8")
    val body = fetchText("$OEMBED_ENDPOINT?url=$encoded&format=json") ?: return null
    val root = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull() ?: return null
    val title = root["title"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
      ?: return null
    return PreviewMedia(
      sourceUrl = url,
      title = title,
      author = root["author_name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() },
      thumbnailUrl = root["thumbnail_url"]?.jsonPrimitive?.contentOrNull?.trim()
        ?.takeIf { it.isNotBlank() },
      platformType = PlatformType.YOUTUBE,
    )
  }

  private fun probeOpenGraph(url: String): PreviewMedia? {
    val html = fetchText(url) ?: return null
    val title = metaContent(html, OG_TITLE_TAG) ?: return null
    return PreviewMedia(
      sourceUrl = url,
      title = title,
      author = null,
      thumbnailUrl = metaContent(html, OG_IMAGE_TAG),
      platformType = PlatformRouter.classify(url),
    )
  }

  private fun metaContent(html: String, tagRegex: Regex): String? {
    val tag = tagRegex.find(html)?.value ?: return null
    val raw = CONTENT_ATTRIBUTE_REGEX.find(tag)?.groupValues?.getOrNull(1) ?: return null
    return decodeHtmlEntities(raw).trim().takeIf { it.isNotBlank() }
  }

  private fun fetchText(url: String): String? = runCatching {
    val request = Request.Builder()
      .url(url)
      .header("User-Agent", USER_AGENT)
      .header("Accept", "text/html,application/json;q=0.9,*/*;q=0.8")
      .get()
      .build()

    httpClient.newCall(request).execute().use { response ->
      if (!response.isSuccessful) return null
      response.peekBody(MAX_BODY_BYTES).string()
    }
  }.getOrNull()

  private fun decodeHtmlEntities(value: String): String = value
    .replace("&quot;", "\"")
    .replace("&#39;", "'")
    .replace("&#x27;", "'")
    .replace("&lt;", "<")
    .replace("&gt;", ">")
    .replace("&amp;", "&")

  companion object {
    private const val OEMBED_ENDPOINT = "https://www.youtube.com/oembed"
    private const val CONNECT_TIMEOUT_MS = 2500L
    private const val READ_TIMEOUT_MS = 2500L
    private const val CALL_TIMEOUT_MS = 4000L
    private const val TOTAL_TIMEOUT_MS = 4000L
    private const val MAX_BODY_BYTES = 64L * 1024L
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"

    private val OG_TITLE_TAG = Regex(
      """<meta[^>]*property=["']og:title["'][^>]*>""",
      RegexOption.IGNORE_CASE,
    )
    private val OG_IMAGE_TAG = Regex(
      """<meta[^>]*property=["']og:image["'][^>]*>""",
      RegexOption.IGNORE_CASE,
    )
    private val CONTENT_ATTRIBUTE_REGEX = Regex(
      """content=["']([^"']*)["']""",
      RegexOption.IGNORE_CASE,
    )
  }
}

data class PreviewMedia(
  val sourceUrl: String,
  val title: String,
  val author: String?,
  val thumbnailUrl: String?,
  val platformType: PlatformType,
)
