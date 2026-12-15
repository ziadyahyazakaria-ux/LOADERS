package com.example.engine.pinterest

import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.domain.format.FormatSelectionRules
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.util.concurrent.TimeUnit

/**
 * Extracts Pin metadata + separated/muxed video and audio tracks cleanly.
 * Uses primary extraction first and performs at most ONE bounded alternate reliable extraction
 * when primary yields no formats or lacks an audio stream.
 */
class PinterestExtractor(
  private val diagnosticsLog: DiagnosticsLog,
  private val primaryExtract: suspend (canonicalUrl: String) -> MediaInfoResult,
  private val alternateExtractOverride: (suspend (canonicalUrl: String) -> MediaInfoResult?)? = null,
  customHttpClient: OkHttpClient? = null,
) {

  private val httpClient: OkHttpClient = (customHttpClient ?: OkHttpClient.Builder()
    .connectTimeout(15, TimeUnit.SECONDS)
    .readTimeout(20, TimeUnit.SECONDS)
    .build())

  private val json = Json { ignoreUnknownKeys = true; isLenient = true }

  suspend fun extract(canonicalUrl: String): MediaInfoResult {
    var primaryError: Throwable? = null
    val primary = try {
      primaryExtract(canonicalUrl)
    } catch (c: CancellationException) {
      throw c
    } catch (t: Throwable) {
      primaryError = t
      null
    }

    val primaryHasAudio = primary != null && FormatSelectionRules.hasAnyAudioSource(primary)
    val primaryHasFormats = primary != null && primary.formats.isNotEmpty()
    if (primary != null && primaryHasFormats && primaryHasAudio) {
      return primary.copy(
        extractorKey = "Pinterest",
        providerKey = PinterestDownloadProvider.PROVIDER_KEY,
        hasAudioAvailable = true,
      )
    }

    // Perform at most ONE bounded alternate extraction pass when primary failed or returned silent-only formats
    val reason = when {
      primary == null -> "primary_failed"
      !primaryHasFormats -> "empty_formats"
      else -> "missing_audio_in_primary"
    }
    diagnosticsLog.log("Pinterest", "Running single alternate extraction pass (reason=$reason)")

    val alternate = runCatching {
      alternateExtractOverride?.invoke(canonicalUrl) ?: extractFromStructuredPinPage(canonicalUrl)
    }.getOrNull()

    val merged = mergeExtractionResults(canonicalUrl, primary, alternate)
    if (merged != null && merged.formats.isNotEmpty()) {
      return merged.copy(
        extractorKey = "Pinterest",
        providerKey = PinterestDownloadProvider.PROVIDER_KEY,
      )
    }

    if (primary != null && primary.formats.isNotEmpty()) {
      return primary.copy(
        extractorKey = "Pinterest",
        providerKey = PinterestDownloadProvider.PROVIDER_KEY,
      )
    }

    throw AppError.fromEngineThrowable(
      primaryError ?: AppError(ErrorCode.EXTRACT_FAILED, "Could not extract Pinterest pin streams"),
    )
  }

  private fun mergeExtractionResults(
    canonicalUrl: String,
    primary: MediaInfoResult?,
    alternate: MediaInfoResult?,
  ): MediaInfoResult? {
    if (primary == null) return alternate
    if (alternate == null) return primary

    val seen = LinkedHashMap<String, MediaFormatItem>()
    (primary.formats + alternate.formats).forEach { fmt ->
      val key = "${fmt.formatId}|${fmt.kind}|${fmt.ext}|${fmt.height ?: 0}"
      seen.putIfAbsent(key, fmt)
    }
    val combined = seen.values.sortedWith(
      compareByDescending<MediaFormatItem> { it.height ?: 0 }
        .thenByDescending { if (it.kind == FormatKind.VIDEO_WITH_AUDIO) 1 else 0 }
        .thenByDescending { it.tbrKbps ?: 0.0 },
    )
    return MediaInfoResult(
      sourceUrl = canonicalUrl,
      extractorKey = "Pinterest",
      title = primary.title.ifBlank { alternate.title },
      uploader = primary.uploader ?: alternate.uploader,
      thumbnailUrl = primary.thumbnailUrl ?: alternate.thumbnailUrl,
      durationSeconds = primary.durationSeconds ?: alternate.durationSeconds,
      formats = combined,
      providerKey = PinterestDownloadProvider.PROVIDER_KEY,
    )
  }

  private suspend fun extractFromStructuredPinPage(canonicalUrl: String): MediaInfoResult? =
    withContext(Dispatchers.IO) {
      val request = Request.Builder()
        .url(canonicalUrl)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "text/html,application/xhtml+xml,application/json")
        .get()
        .build()

      val html = httpClient.newCall(request).execute().use { resp ->
        if (!resp.isSuccessful) return@withContext null
        resp.body?.string()
      } ?: return@withContext null

      parseStructuredPinHtml(canonicalUrl, html)
    }

  internal suspend fun parseStructuredPinHtml(canonicalUrl: String, html: String): MediaInfoResult? {
    val formats = mutableListOf<MediaFormatItem>()
    val title = META_TITLE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()
      ?.takeIf { it.isNotBlank() } ?: "Pinterest Pin"
    val thumbnail = META_IMAGE_REGEX.find(html)?.groupValues?.getOrNull(1)?.trim()

    val pwsJson = PWS_SCRIPT_REGEX.find(html)?.groupValues?.getOrNull(1)
    if (!pwsJson.isNullOrBlank()) {
      runCatching {
        val root = json.parseToJsonElement(pwsJson)
        collectVideoObjects(root, formats)
      }
    }

    // Fallback: inspect HLS playlists discovered in structured Pin data for separated audio streams
    val hlsCandidates = HLS_URL_REGEX.findAll(html).map { it.value }.distinct().take(2).toList()
    for (hlsUrl in hlsCandidates) {
      fetchHlsSeparatedStreams(hlsUrl, formats)
    }

    if (formats.isEmpty()) return null

    return MediaInfoResult(
      sourceUrl = canonicalUrl,
      extractorKey = "Pinterest",
      title = title,
      uploader = null,
      thumbnailUrl = thumbnail,
      durationSeconds = null,
      formats = formats.distinctBy { "${it.formatId}_${it.kind}_${it.directUrl}" },
      providerKey = PinterestDownloadProvider.PROVIDER_KEY,
    )
  }

  private fun collectVideoObjects(element: JsonElement, out: MutableList<MediaFormatItem>) {
    when (element) {
      is JsonObject -> {
        val videoList = element["video_list"] as? JsonObject
        if (videoList != null) {
          videoList.forEach { (key, value) ->
            val obj = value as? JsonObject ?: return@forEach
            val url = obj["url"]?.jsonPrimitive?.content?.takeIf { it.startsWith("https://") }
              ?: return@forEach
            val height = obj["height"]?.jsonPrimitive?.intOrNull
            val width = obj["width"]?.jsonPrimitive?.intOrNull
            val size = obj["size"]?.jsonPrimitive?.longOrNull
            val lowerUrl = url.lowercase()
            when {
              lowerUrl.endsWith(".mp4") -> {
                out.add(
                  MediaFormatItem(
                    formatId = "pin_$key",
                    ext = "mp4",
                    resolutionLabel = height?.let { "${it}p" } ?: key,
                    height = height,
                    width = width,
                    fps = null,
                    vcodec = "avc1",
                    acodec = null,
                    tbrKbps = null,
                    estimatedBytes = size,
                    kind = FormatKind.VIDEO_ONLY,
                    formatNote = key,
                    directUrl = url,
                  ),
                )
              }
            }
          }
        }
        element.values.forEach { collectVideoObjects(it, out) }
      }
      is JsonArray -> element.forEach { collectVideoObjects(it, out) }
      else -> Unit
    }
  }

  private suspend fun fetchHlsSeparatedStreams(
    masterUrl: String,
    out: MutableList<MediaFormatItem>,
  ) = withContext(Dispatchers.IO) {
    val body = runCatching {
      val req = Request.Builder().url(masterUrl).header("User-Agent", USER_AGENT).get().build()
      httpClient.newCall(req).execute().use { resp ->
        if (resp.isSuccessful) resp.body?.string() else null
      }
    }.getOrNull() ?: return@withContext

    parseMasterM3u8(masterUrl, body, out)
  }

  internal fun parseMasterM3u8(
    masterUrl: String,
    manifest: String,
    out: MutableList<MediaFormatItem>,
  ) {
    val lines = manifest.lineSequence().map { it.trim() }.toList()
    val baseUri = runCatching { URI(masterUrl) }.getOrNull() ?: return
    var audioIndex = 0
    var videoIndex = 0

    lines.forEachIndexed { idx, line ->
      if (line.startsWith("#EXT-X-MEDIA:") && "TYPE=AUDIO" in line) {
        val rawUri = M3U8_URI_REGEX.find(line)?.groupValues?.getOrNull(1)
        if (!rawUri.isNullOrBlank()) {
          val resolved = runCatching { baseUri.resolve(rawUri).toString() }.getOrNull()
          if (resolved != null && resolved.startsWith("https://")) {
            audioIndex++
            out.add(
              MediaFormatItem(
                formatId = "pin_hls_audio_$audioIndex",
                ext = "m4a",
                resolutionLabel = "Audio",
                height = null,
                width = null,
                fps = null,
                vcodec = "none",
                acodec = "mp4a",
                tbrKbps = 128.0,
                estimatedBytes = null,
                kind = FormatKind.AUDIO_ONLY,
                formatNote = "HLS Audio",
                directUrl = resolved,
              ),
            )
          }
        }
      } else if (line.startsWith("#EXT-X-STREAM-INF:")) {
        val nextLine = lines.getOrNull(idx + 1)
        if (!nextLine.isNullOrBlank() && !nextLine.startsWith("#")) {
          val resolved = runCatching { baseUri.resolve(nextLine).toString() }.getOrNull()
          if (resolved != null && resolved.startsWith("https://")) {
            val resMatch = RESOLUTION_REGEX.find(line)
            val w = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull()
            val h = resMatch?.groupValues?.getOrNull(2)?.toIntOrNull()
            val bwKbps = BANDWIDTH_REGEX.find(line)?.groupValues?.getOrNull(1)?.toDoubleOrNull()?.div(1000.0)
            videoIndex++
            val hasAudioGroup = "AUDIO=" in line
            out.add(
              MediaFormatItem(
                formatId = "pin_hls_v$videoIndex",
                ext = "mp4",
                resolutionLabel = h?.let { "${it}p" } ?: "Video",
                height = h,
                width = w,
                fps = null,
                vcodec = "avc1",
                acodec = if (hasAudioGroup && audioIndex == 0) "mp4a" else "none",
                tbrKbps = bwKbps,
                estimatedBytes = null,
                kind = if (hasAudioGroup && audioIndex == 0) FormatKind.VIDEO_WITH_AUDIO else FormatKind.VIDEO_ONLY,
                formatNote = "HLS",
                directUrl = resolved,
              ),
            )
          }
        }
      }
    }
  }

  companion object {
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
    private val PWS_SCRIPT_REGEX =
      Regex("""<script[^>]*id="__PWS_DATA__"[^>]*>(.*?)</script>""", setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE))
    private val META_TITLE_REGEX =
      Regex("""<meta[^>]*property="og:title"[^>]*content="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val META_IMAGE_REGEX =
      Regex("""<meta[^>]*property="og:image"[^>]*content="([^"]+)"""", RegexOption.IGNORE_CASE)
    private val HLS_URL_REGEX = Regex("""https://[a-zA-Z0-9.-]+\.pinimg\.com/[^"'\s\\]+\.m3u8""")
    private val M3U8_URI_REGEX = Regex("""URI="([^"]+)"""")
    private val RESOLUTION_REGEX = Regex("""RESOLUTION=(\d+)x(\d+)""")
    private val BANDWIDTH_REGEX = Regex("""BANDWIDTH=(\d+)""")
  }
}
