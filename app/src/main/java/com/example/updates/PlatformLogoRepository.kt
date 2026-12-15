package com.example.updates

import android.content.Context
import com.example.core.DiagnosticsLog
import com.example.core.NetworkMonitor
import com.example.domain.model.PlatformEntry
import com.example.domain.model.PlatformLogoItemState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

class PlatformLogoRepository(
  context: Context,
  private val networkMonitor: NetworkMonitor,
  private val diagnosticsLog: DiagnosticsLog,
  private val catalog: List<PlatformEntry> = PlatformCatalog.priorityPlatforms,
  private val httpClient: OkHttpClient = defaultHttpClient(),
) {

  private val appContext = context.applicationContext
  private val cacheDir = File(appContext.filesDir, "platform_logos")
  private val metadataFile = File(cacheDir, "metadata.json")
  private val json = Json { ignoreUnknownKeys = true }
  private val syncMutex = Mutex()
  private val stateMutex = Mutex()

  private val _logos = MutableStateFlow(buildStatesFromDisk())
  val logos: StateFlow<List<PlatformLogoItemState>> = _logos.asStateFlow()

  private fun buildStatesFromDisk(): List<PlatformLogoItemState> {
    return catalog.map { entry ->
      val cached = findCachedLogoFile(entry.platformId)
      PlatformLogoItemState(
        entry = entry,
        cachedFilePath = cached?.absolutePath,
        cachedVersionKey = cached?.let { it.lastModified() xor (it.length() shl 16) } ?: 0L,
      )
    }
  }

  private fun findCachedLogoFile(platformId: String): File? {
    val candidate = File(cacheDir, "$platformId.img")
    return candidate.takeIf { it.isFile && it.length() in 16..MAX_LOGO_BYTES }
  }

  suspend fun syncMissingLogosIfNeeded() {
    val hasMissing = catalog.any { entry ->
      val hasAnyUrl = entry.assetUrl != null || entry.fallbackAssetUrls.isNotEmpty()
      hasAnyUrl && findCachedLogoFile(entry.platformId) == null
    }
    if (hasMissing) {
      syncLogosIfNeeded(force = false)
    }
  }

  suspend fun syncLogosIfNeeded(force: Boolean = false) = withContext(Dispatchers.IO) {
    syncMutex.withLock {
      if (!cacheDir.exists()) cacheDir.mkdirs()
      _logos.value = buildStatesFromDisk()

      if (!networkMonitor.isOnline()) return@withLock

      val metadataMap = loadMetadata().toMutableMap()
      val now = System.currentTimeMillis()
      val limiter = Semaphore(4)
      var changed = false

      coroutineScope {
        catalog.map { entry ->
          async {
            val candidateUrls = (listOfNotNull(entry.assetUrl) + entry.fallbackAssetUrls)
              .map { it.trim() }
              .filter { it.isNotEmpty() }
              .distinct()
            if (candidateUrls.isEmpty()) return@async

            val existingFile = findCachedLogoFile(entry.platformId)
            val meta = metadataMap[entry.platformId]
            val isFresh = existingFile != null && meta != null && (now - meta.fetchedAtMillis) < CACHE_TTL_MS
            if (!force && isFresh) return@async

            val updatedMeta = limiter.withPermit {
              fetchFirstAvailable(entry, candidateUrls, existingFile, meta, now)
            }
            if (updatedMeta != null) {
              stateMutex.withLock {
                metadataMap[entry.platformId] = updatedMeta
                changed = true
                _logos.value = buildStatesFromDisk()
              }
            }
          }
        }.awaitAll()
      }

      if (changed) {
        saveMetadata(metadataMap)
      }
      _logos.value = buildStatesFromDisk()
    }
  }

  private fun fetchFirstAvailable(
    entry: PlatformEntry,
    candidateUrls: List<String>,
    existingFile: File?,
    oldMeta: CachedLogoMetadata?,
    nowMillis: Long,
  ): CachedLogoMetadata? {
    for (candidateUrl in candidateUrls) {
      if (!isAllowedUrl(candidateUrl, entry.allowedHosts)) {
        diagnosticsLog.log("Logos", "Skipped disallowed asset URL for ${entry.platformId}: $candidateUrl")
        continue
      }
      val result = fetchAndCacheSingle(entry, candidateUrl, existingFile, oldMeta, nowMillis)
      if (result != null) return result
    }
    diagnosticsLog.log("Logos", "All ${candidateUrls.size} URL(s) failed for ${entry.platformId}")
    return null
  }

  private fun fetchAndCacheSingle(
    entry: PlatformEntry,
    assetUrl: String,
    existingFile: File?,
    oldMeta: CachedLogoMetadata?,
    nowMillis: Long,
  ): CachedLogoMetadata? {
    return runCatching {
      val reqBuilder = Request.Builder()
        .url(assetUrl)
        .header("User-Agent", USER_AGENT)
        .header("Accept", "image/webp,image/png,image/jpeg,image/*;q=0.8")
      if (existingFile != null && oldMeta != null && oldMeta.sourceUrl == assetUrl) {
        oldMeta.etag?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("If-None-Match", it) }
        oldMeta.lastModified?.takeIf { it.isNotBlank() }?.let { reqBuilder.header("If-Modified-Since", it) }
      }

      httpClient.newCall(reqBuilder.build()).execute().use { resp ->
        if (resp.code == 304 && existingFile != null && oldMeta != null) {
          return@use oldMeta.copy(fetchedAtMillis = nowMillis)
        }
        if (!resp.isSuccessful) {
          diagnosticsLog.log("Logos", "HTTP ${resp.code} for ${entry.platformId} ($assetUrl)")
          return@use null
        }

        // Verify final redirected URL stays within HTTPS & allowed hosts
        val finalUrl = resp.request.url.toString()
        if (!isAllowedUrl(finalUrl, entry.allowedHosts)) {
          diagnosticsLog.log("Logos", "Rejected redirect host for ${entry.platformId}: ${resp.request.url.host}")
          return@use null
        }

        val contentType = resp.header("Content-Type")?.substringBefore(';')?.trim()?.lowercase(Locale.US)
        if (contentType != null && contentType !in ALLOWED_MIME_TYPES) {
          diagnosticsLog.log("Logos", "Rejected MIME '$contentType' for ${entry.platformId}")
          return@use null
        }

        val declaredLen = resp.header("Content-Length")?.toLongOrNull()
        if (declaredLen != null && declaredLen > MAX_LOGO_BYTES) {
          diagnosticsLog.log("Logos", "Rejected oversized logo ($declaredLen bytes) for ${entry.platformId}")
          return@use null
        }

        val bodyBytes = resp.body?.bytes() ?: return@use null
        if (!validateAssetBytes(bodyBytes, contentType, entry.sha256)) {
          diagnosticsLog.log("Logos", "Failed binary/SHA validation for ${entry.platformId}")
          return@use null
        }

        val tempFile = File(cacheDir, "${entry.platformId}.tmp")
        val targetFile = File(cacheDir, "${entry.platformId}.img")
        tempFile.writeBytes(bodyBytes)
        if (targetFile.exists()) targetFile.delete()
        if (!tempFile.renameTo(targetFile)) {
          tempFile.copyTo(targetFile, overwrite = true)
          tempFile.delete()
        }

        CachedLogoMetadata(
          platformId = entry.platformId,
          sourceUrl = assetUrl,
          etag = resp.header("ETag"),
          lastModified = resp.header("Last-Modified"),
          fetchedAtMillis = nowMillis,
          sha256 = computeSha256(bodyBytes),
          mimeType = contentType ?: "image/png",
        )
      }
    }.onFailure { err ->
      diagnosticsLog.log("Logos", "Fetch error for ${entry.platformId}: ${err.message}")
    }.getOrNull()
  }

  private fun loadMetadata(): Map<String, CachedLogoMetadata> {
    if (!metadataFile.isFile) return emptyMap()
    return runCatching {
      val list = json.decodeFromString<List<CachedLogoMetadata>>(metadataFile.readText())
      list.associateBy { it.platformId }
    }.getOrDefault(emptyMap())
  }

  private fun saveMetadata(map: Map<String, CachedLogoMetadata>) {
    runCatching {
      val temp = File(cacheDir, "metadata.tmp")
      temp.writeText(json.encodeToString(map.values.toList()))
      if (metadataFile.exists()) metadataFile.delete()
      if (!temp.renameTo(metadataFile)) {
        temp.copyTo(metadataFile, overwrite = true)
        temp.delete()
      }
    }
  }

  @Serializable
  private data class CachedLogoMetadata(
    val platformId: String,
    val sourceUrl: String? = null,
    val etag: String? = null,
    val lastModified: String? = null,
    val fetchedAtMillis: Long = 0L,
    val sha256: String = "",
    val mimeType: String = "image/png",
  )

  companion object {
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
    const val MAX_LOGO_BYTES = 512 * 1024
    val CACHE_TTL_MS = TimeUnit.DAYS.toMillis(7)
    val ALLOWED_MIME_TYPES = setOf("image/png", "image/jpeg", "image/webp")

    private fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
      .connectTimeout(10, TimeUnit.SECONDS)
      .readTimeout(15, TimeUnit.SECONDS)
      .followRedirects(true)
      .build()

    fun isAllowedUrl(url: String, allowedHosts: Set<String>): Boolean {
      return runCatching {
        val uri = URI(url.trim())
        if (!uri.scheme.equals("https", ignoreCase = true)) return false
        val host = uri.host?.lowercase(Locale.US) ?: return false
        allowedHosts.any { allowed ->
          val cleanAllowed = allowed.lowercase(Locale.US)
          host == cleanAllowed || host.endsWith(".$cleanAllowed")
        }
      }.getOrDefault(false)
    }

    fun validateAssetBytes(
      bytes: ByteArray,
      contentType: String?,
      expectedSha256: String?,
    ): Boolean {
      if (bytes.size < 16 || bytes.size > MAX_LOGO_BYTES) return false
      if (contentType != null && contentType.lowercase(Locale.US) !in ALLOWED_MIME_TYPES) return false

      // Explicitly reject HTML, SVG, scripts, and executables
      val headerSnippet = bytes.take(128).toByteArray().decodeToString().trimStart().lowercase(Locale.US)
      if (headerSnippet.startsWith("<svg") ||
        headerSnippet.startsWith("<html") ||
        headerSnippet.startsWith("<!doctype") ||
        headerSnippet.startsWith("<?xml") ||
        headerSnippet.startsWith("#!")
      ) {
        return false
      }
      val isElf = bytes[0] == 0x7F.toByte() && bytes[1] == 'E'.code.toByte() &&
        bytes[2] == 'L'.code.toByte() && bytes[3] == 'F'.code.toByte()
      val isPe = bytes[0] == 'M'.code.toByte() && bytes[1] == 'Z'.code.toByte()
      if (isElf || isPe) return false

      // Require PNG, JPEG, or WEBP magic signature
      val isPng = bytes.size >= 8 &&
        bytes[0] == 0x89.toByte() && bytes[1] == 0x50.toByte() &&
        bytes[2] == 0x4E.toByte() && bytes[3] == 0x47.toByte()
      val isJpeg = bytes.size >= 3 &&
        bytes[0] == 0xFF.toByte() && bytes[1] == 0xD8.toByte() && bytes[2] == 0xFF.toByte()
      val isWebp = bytes.size >= 12 &&
        bytes[0] == 'R'.code.toByte() && bytes[1] == 'I'.code.toByte() &&
        bytes[2] == 'F'.code.toByte() && bytes[3] == 'F'.code.toByte() &&
        bytes[8] == 'W'.code.toByte() && bytes[9] == 'E'.code.toByte() &&
        bytes[10] == 'B'.code.toByte() && bytes[11] == 'P'.code.toByte()

      if (!isPng && !isJpeg && !isWebp) return false

      if (!expectedSha256.isNullOrBlank()) {
        val actual = computeSha256(bytes)
        if (!actual.equals(expectedSha256.trim(), ignoreCase = true)) return false
      }
      return true
    }

    fun computeSha256(bytes: ByteArray): String {
      val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
      return digest.joinToString("") { "%02x".format(it) }
    }
  }
}
