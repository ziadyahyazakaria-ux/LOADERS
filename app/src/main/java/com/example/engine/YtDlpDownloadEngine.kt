package com.example.engine

import android.content.Context
import android.os.SystemClock
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.core.Formatters
import com.example.domain.engine.DownloadEngine
import com.example.domain.format.FormatSelectionRules
import com.example.domain.media.MediaMerger
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.DownloadStatus
import com.example.domain.model.EngineInfo
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.engine.routing.PlatformRouter
import com.example.engine.ytdlp.YtDlp
import com.example.engine.ytdlp.YtDlpDownloadRequest
import com.example.engine.ytdlp.YtDlpInfo
import com.example.engine.ytdlp.YtDlpLogger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class YtDlpDownloadEngine(
  context: Context,
  private val diagnosticsLog: DiagnosticsLog,
  private val mediaMerger: MediaMerger,
  private val extractExecutorOverride: (suspend (String) -> MediaInfoResult)? = null,
) : DownloadEngine {

  private val appContext = context.applicationContext

  // The launcher lives in its own repository (ytdlp-launcher-android) and is pulled in as a
  // composite build; see settings.gradle.kts. It owns the CPython runtime, the bundled yt-dlp
  // release, QuickJS and the LGPL FFmpeg binaries.
  private val ytDlp = YtDlp(
    appContext,
    YtDlpLogger { tag, message -> diagnosticsLog.log(tag, message) },
  )

  private val initMutex = Mutex()
  private val extractScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
  private val extractMutex = Mutex()
  private val inFlightExtractions = HashMap<String, InFlightExtraction>()

  @Volatile private var initialized = false
  @Volatile private var initErrorMessage: String? = null
  @Volatile private var cachedYtDlpVersion: String? = null

  private val progressEvents = MutableSharedFlow<DownloadProgressEvent>(extraBufferCapacity = 64)
  private val extractCache = ConcurrentHashMap<String, MediaInfoResult>()
  private val extractInfoFiles = ConcurrentHashMap<String, ExtractInfoFile>()
  private val pausedTasks = ConcurrentHashMap.newKeySet<String>()
  private val cancelledTasks = ConcurrentHashMap.newKeySet<String>()
  private val activeProcessIds = ConcurrentHashMap<String, String>()

  private class InFlightExtraction(
    val isFresh: Boolean,
    val deferred: Deferred<MediaInfoResult>,
    val refCount: AtomicInteger = AtomicInteger(0),
  )

  /** The document an extraction printed, kept for the download that follows it. */
  private class ExtractInfoFile(
    val file: File,
    val extractedAtMillis: Long,
  )

  override suspend fun initialize(): EngineInfo = withContext(Dispatchers.IO) {
    initMutex.withLock {
      if (!initialized) {
        try {
          ytDlp.initialize()
          initialized = true
          initErrorMessage = null
          cachedYtDlpVersion = resolveYtDlpVersion()
          diagnosticsLog.log("Engine", "Initialized yt-dlp (${cachedYtDlpVersion ?: "bundled"}) & FFmpeg")
        } catch (t: Throwable) {
          initErrorMessage = t.message
          diagnosticsLog.log("Engine", "Initialization failed: ${t.message}")
        }
      }
      buildEngineInfo()
    }
  }

  override suspend fun getEngineInfo(): EngineInfo = withContext(Dispatchers.IO) {
    if (!initialized && initErrorMessage == null) {
      initialize()
    } else {
      if (initialized) {
        val currentDirect = ytDlp.version()
        if (currentDirect != null) {
          cachedYtDlpVersion = currentDirect
        } else if (cachedYtDlpVersion.isNullOrBlank()) {
          cachedYtDlpVersion = resolveYtDlpVersion()
        }
      }
      buildEngineInfo()
    }
  }

  override suspend fun refreshYtDlpVersion(): String? = withContext(Dispatchers.IO) {
    val info = initialize()
    if (!info.isInitialized) return@withContext null
    val probed = probeYtDlpVersionCli() ?: ytDlp.version()
    if (probed != null) {
      cachedYtDlpVersion = probed
    }
    probed
  }

  private suspend fun resolveYtDlpVersion(): String? = ytDlp.version()

  private suspend fun probeYtDlpVersionCli(): String? = ytDlp.version()

  private fun buildEngineInfo(): EngineInfo {
    val ytVer = if (initialized) {
      cachedYtDlpVersion ?: "bundled"
    } else {
      "unavailable"
    }
    return EngineInfo(
      isInitialized = initialized,
      ytDlpVersion = ytVer,
      wrapperVersion = "python-process",
      ffmpegVersion = if (initialized) "lgpl-bundled" else "unavailable",
      jsRuntimeInfo = "yt-dlp-ejs / QuickJS",
      initError = initErrorMessage,
    )
  }

  override suspend fun extractMedia(url: String): MediaInfoResult {
    return extractMediaInternal(url = url, forceRefresh = false)
  }

  override suspend fun extractMediaFresh(url: String): MediaInfoResult {
    return extractMediaInternal(url = url, forceRefresh = true)
  }

  override fun invalidateExtractCache(url: String) {
    val normalized = normalizeUrl(url) ?: url.trim()
    extractCache.remove(normalized)
  }

  private suspend fun extractMediaInternal(url: String, forceRefresh: Boolean): MediaInfoResult {
    val normalized = normalizeUrl(url)
      ?: throw AppError(ErrorCode.INVALID_URL)

    if (forceRefresh) {
      extractCache.remove(normalized)
    } else {
      val cached = extractCache[normalized]
      if (cached != null && isMetadataCacheValid(cached)) {
        diagnosticsLog.log(
          "Engine",
          "Extract cache hit: durationMs=0 extractor=${cached.extractorKey} formats=${cached.formats.size} cacheHit=true fallback=false",
        )
        return cached
      }
    }

    val entry = extractMutex.withLock {
      val existing = inFlightExtractions[normalized]
      if (existing != null && existing.deferred.isActive && (!forceRefresh || existing.isFresh)) {
        existing.refCount.incrementAndGet()
        existing
      } else {
        lateinit var created: InFlightExtraction
        val deferred = extractScope.async {
          performExtraction(normalized)
        }
        created = InFlightExtraction(isFresh = forceRefresh, deferred = deferred)
        created.refCount.incrementAndGet()
        inFlightExtractions[normalized] = created
        deferred.invokeOnCompletion {
          extractScope.launchClearInFlight(normalized, created)
        }
        created
      }
    }

    return try {
      entry.deferred.await()
    } catch (c: CancellationException) {
      val remaining = entry.refCount.decrementAndGet()
      if (remaining <= 0) {
        extractMutex.withLock {
          if (inFlightExtractions[normalized] === entry && entry.refCount.get() <= 0) {
            entry.deferred.cancel()
            inFlightExtractions.remove(normalized)
          }
        }
      }
      throw c
    } finally {
      if (entry.deferred.isCompleted) {
        entry.refCount.decrementAndGet()
      }
    }
  }

  private fun CoroutineScope.launchClearInFlight(key: String, entry: InFlightExtraction) {
    extractMutex.tryLock().let { acquired ->
      if (acquired) {
        try {
          if (inFlightExtractions[key] === entry) {
            inFlightExtractions.remove(key)
          }
        } finally {
          extractMutex.unlock()
        }
      }
    }
    // Always remove reliably if tryLock missed while coroutine exited
    extractCache[key]?.let { /* cached by performExtraction */ }
    if (inFlightExtractions[key] === entry) {
      // Launch non-blocking cleanup if lock was contended
      extractScope.launch {
        extractMutex.withLock {
          if (inFlightExtractions[key] === entry) {
            inFlightExtractions.remove(key)
          }
        }
      }
    }
  }

  private suspend fun performExtraction(normalizedUrl: String): MediaInfoResult = withContext(Dispatchers.IO) {
    val startMs = SystemClock.elapsedRealtime()
    extractExecutorOverride?.let { overrideExec ->
      val result = overrideExec(normalizedUrl)
      extractCache[normalizedUrl] = result
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      diagnosticsLog.log(
        "Engine",
        "Extracted in ${elapsed}ms extractor=${result.extractorKey} formats=${result.formats.size} cacheHit=false fallback=false",
      )
      return@withContext result
    }

    val info = initialize()
    if (!info.isInitialized) {
      throw AppError(ErrorCode.ENGINE_INCOMPATIBLE, info.initError)
    }

    var usedFallback = false
    try {
      val primaryInfoFile = newExtractInfoFile()
      val fallbackInfoFile = newExtractInfoFile()
      val primaryInfo = runCatching {
        ytDlp.extractInfo(
          url = normalizedUrl,
          cacheDir = ytDlpCacheDir(),
          fallbackYoutubeClients = false,
          infoJsonFile = primaryInfoFile,
        )
      }.getOrNull()

      val primaryFormats = primaryInfo?.let { mapVideoFormats(it) }.orEmpty()
      val needsYoutubeFallback = isYouTubeUrl(normalizedUrl) && (
        primaryInfo == null ||
          primaryFormats.isEmpty() ||
          primaryFormats.none { it.kind == FormatKind.AUDIO_ONLY } ||
          primaryFormats.none { it.kind == FormatKind.AUDIO_ONLY || it.kind == FormatKind.VIDEO_WITH_AUDIO }
      )

      val fallbackReason = when {
        primaryInfo == null -> "primary extractor failed"
        primaryFormats.isEmpty() -> "no formats returned"
        primaryFormats.none { it.kind == FormatKind.AUDIO_ONLY } -> "missing audio-only stream"
        else -> "missing playable audio/muxed track"
      }

      val fallbackInfo = if (needsYoutubeFallback) {
        usedFallback = true
        diagnosticsLog.log("YouTube", "Switching to fallback player clients during extract: reason=$fallbackReason")
        runCatching {
          ytDlp.extractInfo(
            url = normalizedUrl,
            cacheDir = ytDlpCacheDir(),
            fallbackYoutubeClients = true,
            infoJsonFile = fallbackInfoFile,
          )
        }.getOrElse { fallbackErr ->
          if (primaryInfo == null) throw fallbackErr else null
        }
      } else {
        null
      }

      val chosenInfo = primaryInfo ?: fallbackInfo
        ?: ytDlp.extractInfo(
          url = normalizedUrl,
          cacheDir = ytDlpCacheDir(),
          fallbackYoutubeClients = false,
          infoJsonFile = primaryInfoFile,
        )
      rememberExtractInfoFile(
        normalizedUrl = normalizedUrl,
        file = if (primaryInfo == null && fallbackInfo != null) fallbackInfoFile else primaryInfoFile,
      )
      val fallbackFormats = fallbackInfo?.let { mapVideoFormats(it) }.orEmpty()
      val mappedFormats = mergeExtractedFormats(primaryFormats, fallbackFormats)

      val result = MediaInfoResult(
        sourceUrl = normalizedUrl,
        extractorKey = chosenInfo.extractorKey?.takeIf { it.isNotBlank() }
          ?: chosenInfo.extractor?.takeIf { it.isNotBlank() }
          ?: "generic",
        title = chosenInfo.title?.takeIf { it.isNotBlank() } ?: "media_${System.currentTimeMillis()}",
        uploader = chosenInfo.uploader?.takeIf { it.isNotBlank() },
        thumbnailUrl = chosenInfo.thumbnail?.takeIf { it.isNotBlank() },
        durationSeconds = chosenInfo.duration?.takeIf { it > 0.0 }?.toLong(),
        formats = mappedFormats,
      )
      extractCache[normalizedUrl] = result
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      diagnosticsLog.log(
        "Engine",
        "Extracted in ${elapsed}ms extractor=${result.extractorKey} formats=${result.formats.size} cacheHit=false fallback=$usedFallback",
      )
      result
    } catch (t: Throwable) {
      if (t is CancellationException) throw t
      val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
      diagnosticsLog.log("Engine", "Extraction failed after ${elapsed}ms: ${t.message}")
      throw AppError.fromEngineThrowable(t)
    }
  }

  internal fun isMetadataCacheValid(
    result: MediaInfoResult,
    nowMillis: Long = System.currentTimeMillis(),
  ): Boolean {
    val ageMs = nowMillis - result.extractedAtMillis
    if (ageMs >= CACHE_TTL_MS) return false
    val nowSec = nowMillis / 1000L
    val anyStreamExpired = result.formats.any { fmt ->
      val url = fmt.directUrl ?: return@any false
      val expireEpoch = EXPIRE_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()
        ?: return@any false
      // Refresh before CDN expiry buffer (60s safety margin)
      expireEpoch - nowSec < 60L
    }
    return !anyStreamExpired
  }

  private fun mapVideoFormats(videoInfo: YtDlpInfo): List<MediaFormatItem> {
    return videoInfo.formats.mapNotNull { fmt ->
      val formatId = fmt.formatId?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
      val ext = fmt.ext?.takeIf { it.isNotBlank() } ?: "mp4"
      val height = fmt.height?.takeIf { it > 0 }
      val width = fmt.width?.takeIf { it > 0 }
      val asr = fmt.asr?.takeIf { it > 0 }
      val abr = fmt.abr?.takeIf { it > 0.0 }
      val kind = FormatSelectionRules.classifyFormat(
        vcodec = fmt.vcodec,
        acodec = fmt.acodec,
        ext = ext,
        height = height,
        width = width,
        asr = asr,
        abr = abr,
        formatNote = fmt.formatNote,
      ) ?: return@mapNotNull null
      val fps = fmt.fps?.takeIf { it > 0.0 }?.toInt()
      val bytes = fmt.fileSize?.takeIf { it > 0L }
        ?: fmt.fileSizeApproximate?.takeIf { it > 0L }
      val tbr = fmt.tbr?.takeIf { it > 0.0 }
        ?: abr
      MediaFormatItem(
        formatId = formatId,
        ext = ext,
        resolutionLabel = FormatSelectionRules.resolutionLabelFor(height, width, kind, fmt.formatNote),
        height = height,
        width = width,
        fps = fps,
        vcodec = fmt.vcodec?.takeIf { it.isNotBlank() && !it.equals("none", true) },
        acodec = fmt.acodec?.takeIf { it.isNotBlank() && !it.equals("none", true) },
        tbrKbps = tbr,
        estimatedBytes = bytes,
        kind = kind,
        formatNote = fmt.formatNote?.takeIf { it.isNotBlank() },
        directUrl = fmt.url?.takeIf { it.isNotBlank() },
      )
    }.sortedWith(
      compareByDescending<MediaFormatItem> { it.height ?: 0 }
        .thenByDescending { it.fps ?: 0 }
        .thenByDescending { it.tbrKbps ?: 0.0 },
    )
  }

  private fun mergeExtractedFormats(
    primary: List<MediaFormatItem>,
    fallback: List<MediaFormatItem>,
  ): List<MediaFormatItem> {
    if (fallback.isEmpty()) return primary
    if (primary.isEmpty()) return fallback
    val seen = LinkedHashMap<String, MediaFormatItem>()
    (primary + fallback).forEach { item ->
      val key = "${item.formatId}|${item.ext.lowercase(Locale.US)}|${item.kind}"
      seen.putIfAbsent(key, item)
    }
    return seen.values.sortedWith(
      compareByDescending<MediaFormatItem> { it.height ?: 0 }
        .thenByDescending { it.fps ?: 0 }
        .thenByDescending { it.tbrKbps ?: 0.0 },
    )
  }

  override suspend fun listFormats(url: String): List<MediaFormatItem> = extractMedia(url).formats

  override suspend fun startDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(request, CONCURRENT_FRAGMENTS_DEFAULT, onProgress)

  override suspend fun resume(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(request.copy(isResume = true), CONCURRENT_FRAGMENTS_DEFAULT, onProgress)

  suspend fun startDownloadWithPolicy(
    request: DownloadRequest,
    concurrentFragments: Int,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(request, concurrentFragments.coerceIn(1, 8), onProgress)

  suspend fun resumeWithPolicy(
    request: DownloadRequest,
    concurrentFragments: Int,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(
    request.copy(isResume = true),
    concurrentFragments.coerceIn(1, 8),
    onProgress,
  )

  private suspend fun executeDownload(
    request: DownloadRequest,
    concurrentFragments: Int,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = withContext(Dispatchers.IO) {
    pausedTasks.remove(request.taskId)
    cancelledTasks.remove(request.taskId)

    val info = initialize()
    if (!info.isInitialized) {
      return@withContext Result.failure(AppError(ErrorCode.ENGINE_INCOMPATIBLE, info.initError))
    }

    val startMs = SystemClock.elapsedRealtime()
    val tempDir = File(request.tempDirPath).apply { mkdirs() }
    val outputTemplate = File(tempDir, "$TEMP_BASE_NAME.%(ext)s").absolutePath

    var primaryResult = runDownloadAttemptWithBackoff(
      request = request,
      formatSelector = request.selectedFormatId,
      outputTemplate = outputTemplate,
      concurrentFragments = concurrentFragments,
      useFallbackYoutubeClients = false,
      onProgress = onProgress,
    )

    var firstError: Throwable? = null
    if (primaryResult.isSuccess) {
      val finalized = finalizeProducedMedia(request, tempDir, onProgress)
      if (finalized.isSuccess) {
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        diagnosticsLog.log("Download", "Task ${request.taskId} completed in ${elapsed}ms")
        return@withContext finalized
      }
      firstError = finalized.exceptionOrNull()
    } else {
      firstError = primaryResult.exceptionOrNull()
    }

    if (firstError is PausedSignalException || firstError is CancelledSignalException) {
      return@withContext Result.failure(firstError)
    }

    if (primaryResult.isFailure && canRescueDownloadedStreams(request, tempDir)) {
      diagnosticsLog.log("Download", "Rescuing downloaded streams for task ${request.taskId} via FfmpegMediaMerger")
      val rescueResult = finalizeProducedMedia(request, tempDir, onProgress)
      if (rescueResult.isSuccess) {
        val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
        diagnosticsLog.log("Download", "Task ${request.taskId} rescued in ${elapsed}ms")
        return@withContext rescueResult
      }
      firstError = rescueResult.exceptionOrNull() ?: firstError
    }

    if (isYouTubeUrl(request.sourceUrl) && shouldRetryWithFallbackYoutubeClient(firstError)) {
      val mappedReason = firstError?.let { AppError.fromEngineThrowable(it).code.name } ?: "UNKNOWN"
      diagnosticsLog.log(
        "Download",
        "Retrying task ${request.taskId} using fallback YouTube player clients (reason=$mappedReason)",
      )
      val fallbackFormat = fallbackFormatSelector(request, firstError)
      if (fallbackFormat != request.selectedFormatId) {
        // Format selector changed; purge partial chunks that belong to a different format
        tempDir.listFiles().orEmpty().forEach { runCatching { it.deleteRecursively() } }
      }
      val fallbackResult = runDownloadAttemptWithBackoff(
        request = request,
        formatSelector = fallbackFormat,
        outputTemplate = outputTemplate,
        concurrentFragments = concurrentFragments,
        useFallbackYoutubeClients = true,
        onProgress = onProgress,
      )
      if (fallbackResult.isSuccess) {
        val finalizedFallback = finalizeProducedMedia(request, tempDir, onProgress)
        if (finalizedFallback.isSuccess) {
          val elapsed = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
          diagnosticsLog.log("Download", "Task ${request.taskId} fallback completed in ${elapsed}ms")
          return@withContext finalizedFallback
        }
        val mappedVerify = AppError.fromEngineThrowable(
          finalizedFallback.exceptionOrNull() ?: firstError ?: Exception("Verification failed"),
        )
        return@withContext Result.failure(mappedVerify)
      }
      val secondError = fallbackResult.exceptionOrNull()
      if (secondError is PausedSignalException || secondError is CancelledSignalException) {
        return@withContext Result.failure(secondError)
      }
      if (canRescueDownloadedStreams(request, tempDir)) {
        val rescueResult = finalizeProducedMedia(request, tempDir, onProgress)
        if (rescueResult.isSuccess) {
          return@withContext rescueResult
        }
      }
      val mappedSecond = AppError.fromEngineThrowable(secondError ?: firstError ?: Exception("Download failed"))
      diagnosticsLog.log("Download", "Task ${request.taskId} fallback failed [${mappedSecond.code}]: ${mappedSecond.technicalDetail}")
      return@withContext Result.failure(mappedSecond)
    }

    val mappedFirst = AppError.fromEngineThrowable(firstError ?: Exception("Download failed"))
    diagnosticsLog.log("Download", "Task ${request.taskId} failed [${mappedFirst.code}]: ${mappedFirst.technicalDetail}")
    Result.failure(mappedFirst)
  }

  private suspend fun runDownloadAttemptWithBackoff(
    request: DownloadRequest,
    formatSelector: String,
    outputTemplate: String,
    concurrentFragments: Int,
    useFallbackYoutubeClients: Boolean,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<Unit> {
    var attempt = 0
    var activeRequest = request
    while (true) {
      val res = runDownloadAttempt(
        request = activeRequest,
        formatSelector = formatSelector,
        outputTemplate = outputTemplate,
        concurrentFragments = concurrentFragments,
        useFallbackYoutubeClients = useFallbackYoutubeClients,
        onProgress = onProgress,
      )
      if (res.isSuccess) return res
      val err = res.exceptionOrNull()
      if (err is PausedSignalException || err is CancelledSignalException) return res

      val mapped = err?.let { AppError.fromEngineThrowable(it) }
      val transient = mapped != null && (mapped.code == ErrorCode.NETWORK_LOST || mapped.code == ErrorCode.RATE_LIMITED)
      if (!transient || attempt >= TRANSIENT_RETRY_BACKOFF_MS.size) {
        return res
      }

      val delayMs = TRANSIENT_RETRY_BACKOFF_MS[attempt]
      attempt++
      diagnosticsLog.log(
        "Download",
        "Transient ${mapped?.code} on task ${request.taskId}; backing off ${delayMs}ms before retry #$attempt (keeping .part files)",
      )
      onProgress(
        DownloadProgressEvent(
          taskId = request.taskId,
          status = DownloadStatus.RETRY_WAITING,
          progressPercent = 0f,
          downloadedBytes = 0L,
          estimatedTotalBytes = request.estimatedTotalBytes,
          speedBytesPerSecond = null,
          etaSeconds = null,
        ),
      )
      delay(delayMs)
      if (pausedTasks.remove(request.taskId)) return Result.failure(PausedSignalException())
      if (cancelledTasks.remove(request.taskId)) return Result.failure(CancelledSignalException())
      // Continue from existing .part chunks
      activeRequest = activeRequest.copy(isResume = true)
    }
  }

  private fun canRescueDownloadedStreams(request: DownloadRequest, tempDir: File): Boolean {
    val files = tempDir.listFiles().orEmpty()
    val hasPendingPart = files.any { it.isFile && (it.name.endsWith(".part", true) || it.name.endsWith(".ytdl", true)) }
    if (hasPendingPart) return false
    val mediaCount = files.count { it.isFile && it.length() > 0L && isCandidateMediaFile(it) }
    return when {
      request.isAudioOnly -> mediaCount >= 1
      request.requiresMerge -> mediaCount >= 2
      else -> false
    }
  }

  private fun ytDlpCacheDir(): File = File(appContext.cacheDir, "ytdlp_cache").apply { mkdirs() }

  /**
   * A fresh path for one extraction's document. Each extraction gets its own file so a document
   * can never be read for a URL that did not write it.
   */
  private fun newExtractInfoFile(): File {
    val dir = File(appContext.cacheDir, EXTRACT_INFO_DIR).apply { mkdirs() }
    return File(dir, "info-${System.nanoTime()}.json")
  }

  private fun rememberExtractInfoFile(normalizedUrl: String, file: File) {
    if (!file.isFile || file.length() == 0L) return
    val previous = extractInfoFiles.put(
      normalizedUrl,
      ExtractInfoFile(file = file, extractedAtMillis = System.currentTimeMillis()),
    )
    if (previous != null && previous.file.absolutePath != file.absolutePath) {
      runCatching { previous.file.delete() }
    }
  }

  /**
   * The document the last extraction of [url] printed, while it is still young enough to use.
   *
   * The stream URLs inside it carry their own `expire=` parameter, so a document older than a
   * couple of minutes is worse than no document: yt-dlp would download from a dead link instead
   * of simply extracting the page again.
   */
  private fun freshExtractInfoFile(url: String): File? {
    val normalized = normalizeUrl(url) ?: url.trim()
    val entry = extractInfoFiles[normalized] ?: return null
    val ageMs = System.currentTimeMillis() - entry.extractedAtMillis
    if (ageMs < 0L || ageMs > EXTRACT_INFO_MAX_AGE_MS || !entry.file.isFile || entry.file.length() == 0L) {
      extractInfoFiles.remove(normalized, entry)
      return null
    }
    return entry.file
  }

  private fun forgetExtractInfoFile(url: String) {
    val normalized = normalizeUrl(url) ?: url.trim()
    extractInfoFiles.remove(normalized)?.let { entry -> runCatching { entry.file.delete() } }
  }

  private fun runDownloadAttempt(
    request: DownloadRequest,
    formatSelector: String,
    outputTemplate: String,
    concurrentFragments: Int,
    useFallbackYoutubeClients: Boolean,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<Unit> {
    val infoJsonFile = freshExtractInfoFile(request.sourceUrl)
    val downloadRequest = YtDlpDownloadRequest(
      taskId = "${request.taskId}_${System.nanoTime()}",
      url = request.sourceUrl,
      formatSelector = formatSelector,
      outputTemplate = outputTemplate,
      cacheDir = ytDlpCacheDir(),
      concurrentFragments = concurrentFragments,
      fallbackYoutubeClients = useFallbackYoutubeClients,
      mergeOutputFormat = if (!request.isAudioOnly && request.requiresMerge) request.container else null,
      infoJsonFile = infoJsonFile,
    )

    val attemptProcessId = downloadRequest.taskId
    activeProcessIds[request.taskId] = attemptProcessId
    return try {
      diagnosticsLog.log(
        "Download",
        "Starting task ${request.taskId} format=$formatSelector fallback=$useFallbackYoutubeClients " +
          "resume=${request.isResume} fragments=$concurrentFragments infoJson=${infoJsonFile != null}",
      )
      ytDlp.download(downloadRequest) { progress, etaInSeconds, line ->
        val parsed = parseProgressLine(
          taskId = request.taskId,
          rawProgress = progress,
          rawEta = etaInSeconds,
          line = line,
          fallbackTotalBytes = request.estimatedTotalBytes,
        )
        progressEvents.tryEmit(parsed)
        runCatching {
          kotlinx.coroutines.runBlocking {
            onProgress(parsed)
          }
        }
      }
      when {
        pausedTasks.remove(request.taskId) -> Result.failure(PausedSignalException())
        cancelledTasks.remove(request.taskId) -> Result.failure(CancelledSignalException())
        else -> Result.success(Unit)
      }
    } catch (t: Throwable) {
      if (infoJsonFile != null) {
        // A document that just failed must not be handed to the next attempt: the retry and the
        // fallback player clients both re-enter here and would fail on the same dead links.
        forgetExtractInfoFile(request.sourceUrl)
      }
      when {
        pausedTasks.remove(request.taskId) -> Result.failure(PausedSignalException())
        cancelledTasks.remove(request.taskId) -> Result.failure(CancelledSignalException())
        else -> Result.failure(t)
      }
    } finally {
      activeProcessIds.remove(request.taskId, attemptProcessId)
    }
  }

  private fun isYouTubeUrl(url: String): Boolean {
    return PlatformRouter.isYouTubeUrl(url)
  }

  private fun shouldRetryWithFallbackYoutubeClient(t: Throwable?): Boolean {
    if (t == null) return false
    val mapped = AppError.fromEngineThrowable(t)
    return mapped.code == ErrorCode.URL_EXPIRED ||
      mapped.code == ErrorCode.ENGINE_INCOMPATIBLE ||
      mapped.code == ErrorCode.NO_SUITABLE_FORMAT ||
      mapped.code == ErrorCode.EXTRACT_FAILED ||
      mapped.code == ErrorCode.MERGE_FAILED ||
      mapped.code == ErrorCode.VERIFY_FAILED
  }

  private fun fallbackFormatSelector(request: DownloadRequest, firstError: Throwable?): String {
    val msg = firstError?.message?.lowercase(Locale.US).orEmpty()
    val mappedCode = firstError?.let { AppError.fromEngineThrowable(it).code }
    val needFlexibleSelector = "requested format" in msg ||
      "not available" in msg ||
      mappedCode == ErrorCode.NO_SUITABLE_FORMAT ||
      mappedCode == ErrorCode.URL_EXPIRED ||
      mappedCode == ErrorCode.VERIFY_FAILED
    if (!needFlexibleSelector) {
      return request.selectedFormatId
    }
    if (request.isAudioOnly) {
      return if (request.audioOutputFormat == AudioOutputFormat.MP3) {
        "bestaudio[ext=mp3]/bestaudio/best"
      } else {
        "bestaudio[ext=m4a]/bestaudio/best"
      }
    }
    val height = HEIGHT_REGEX.find(request.qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
    val heightFilter = if (height != null && height > 0) "[height<=?$height]" else ""
    if (!request.expectsAudio) {
      return "bestvideo${heightFilter}/best${heightFilter}/best"
    }
    return if (request.container.equals("mp4", ignoreCase = true)) {
      "bestvideo${heightFilter}[ext=mp4]+bestaudio[ext=m4a]/bestvideo${heightFilter}+bestaudio/best${heightFilter}/best"
    } else {
      "bestvideo${heightFilter}+bestaudio/best${heightFilter}/best"
    }
  }

  override suspend fun pause(taskId: String): Boolean = withContext(Dispatchers.IO) {
    pausedTasks.add(taskId)
    val procId = activeProcessIds[taskId] ?: taskId
    ytDlp.cancel(procId)
  }

  override suspend fun cancel(taskId: String): Boolean = withContext(Dispatchers.IO) {
    cancelledTasks.add(taskId)
    val procId = activeProcessIds[taskId] ?: taskId
    ytDlp.cancel(procId)
  }

  override fun observeProgress(taskId: String): Flow<DownloadProgressEvent> {
    return progressEvents.filter { it.taskId == taskId }
  }

  internal suspend fun finalizeProducedMedia(
    request: DownloadRequest,
    tempDir: File,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    val mediaFiles = tempDir.listFiles().orEmpty()
      .filter { it.isFile && it.length() > 0L && isCandidateMediaFile(it) }

    if (mediaFiles.isEmpty()) {
      return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Output file missing after yt-dlp execution"))
    }

    val mergedCandidate = mediaFiles.firstOrNull { it.nameWithoutExtension == TEMP_BASE_NAME }

    // Audio-only downloads: verify audio exists and extract/convert cleanly (never convert a silent video)
    if (request.isAudioOnly) {
      val sourceAudioFile = mergedCandidate ?: mediaFiles.maxByOrNull { it.length() }
        ?: return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Downloaded audio file missing"))
      val info = mediaMerger.inspect(sourceAudioFile)
      if (!info.isValid || !info.hasAudioTrack) {
        return Result.failure(AppError(ErrorCode.SOURCE_NO_AUDIO, "Source media has no audio track"))
      }

      val targetExt = if (request.audioOutputFormat == AudioOutputFormat.MP3 || request.container.equals("mp3", ignoreCase = true)) {
        "mp3"
      } else {
        request.container.lowercase(Locale.US).ifBlank { "m4a" }
      }

      val alreadyPureTargetAudio = info.hasAudioTrack &&
        !info.hasVideoTrack &&
        sourceAudioFile.extension.equals(targetExt, ignoreCase = true) &&
        (targetExt != "mp3" || hasValidMp3Header(sourceAudioFile, info.mimeType))

      if (alreadyPureTargetAudio) {
        return Result.success(sourceAudioFile.absolutePath)
      }

      diagnosticsLog.log("Download", "Extracting clean audio ($targetExt) from ${sourceAudioFile.name}")
      onProgress(
        DownloadProgressEvent(
          taskId = request.taskId,
          status = DownloadStatus.MERGING,
          progressPercent = 98f,
          downloadedBytes = sourceAudioFile.length(),
          estimatedTotalBytes = sourceAudioFile.length(),
          speedBytesPerSecond = null,
          etaSeconds = null,
        ),
      )
      val targetAudioFile = File(tempDir, "$TEMP_BASE_NAME.$targetExt")
      val extractResult = mediaMerger.extractAudio(sourceAudioFile, targetAudioFile)
      if (extractResult.isSuccess) {
        val produced = extractResult.getOrThrow()
        if (sourceAudioFile.absolutePath != produced.absolutePath) {
          sourceAudioFile.delete()
        }
        return Result.success(produced.absolutePath)
      }
      return Result.failure(
        extractResult.exceptionOrNull() ?: AppError(ErrorCode.MERGE_FAILED, "Audio extraction failed"),
      )
    }

    // Video downloads: prefer verified already-merged base file when it is the sole output
    if (mergedCandidate != null && mediaFiles.size == 1) {
      val info = mediaMerger.inspect(mergedCandidate)
      if (request.requiresMerge && request.audioFormatId != null && !info.hasAudioTrack) {
        return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Downloaded video is missing its audio track"))
      }
      if (request.expectsAudio && !info.hasAudioTrack) {
        return Result.failure(AppError(ErrorCode.SOURCE_NO_AUDIO, "Source video has no audio track"))
      }
      return Result.success(mergedCandidate.absolutePath)
    }

    // If yt-dlp left separate unmerged video & audio files (e.g. media.f137.mp4 + media.f140.m4a), merge via FfmpegMediaMerger
    if (mediaFiles.size >= 2) {
      if (mergedCandidate != null) {
        val mergedInfo = mediaMerger.inspect(mergedCandidate)
        if (mergedInfo.isValid && mergedInfo.hasVideoTrack && (!request.expectsAudio || mergedInfo.hasAudioTrack)) {
          return Result.success(mergedCandidate.absolutePath)
        }
      }

      var videoOnlyFile: File? = null
      var audioOnlyFile: File? = null
      var alreadyMuxed: File? = null

      for (file in mediaFiles.sortedByDescending { it.length() }) {
        val info = mediaMerger.inspect(file)
        if (!info.isValid) continue
        if (info.hasVideoTrack && info.hasAudioTrack) {
          if (alreadyMuxed == null) alreadyMuxed = file
        } else if (info.hasVideoTrack && videoOnlyFile == null) {
          videoOnlyFile = file
        } else if (info.hasAudioTrack && audioOnlyFile == null) {
          audioOnlyFile = file
        }
      }

      if (videoOnlyFile != null && audioOnlyFile != null) {
        diagnosticsLog.log("Download", "Detected unmerged streams (${videoOnlyFile.name} + ${audioOnlyFile.name}); merging via FfmpegMediaMerger")
        onProgress(
          DownloadProgressEvent(
            taskId = request.taskId,
            status = DownloadStatus.MERGING,
            progressPercent = 98f,
            downloadedBytes = videoOnlyFile.length() + audioOnlyFile.length(),
            estimatedTotalBytes = videoOnlyFile.length() + audioOnlyFile.length(),
            speedBytesPerSecond = null,
            etaSeconds = null,
          ),
        )
        val mergeStartMs = SystemClock.elapsedRealtime()
        val targetExt = request.container.lowercase(Locale.US).ifBlank { "mp4" }
        val mergedOutput = File(tempDir, "$TEMP_BASE_NAME.$targetExt")
        val mergeResult = mediaMerger.merge(videoOnlyFile, audioOnlyFile, mergedOutput)
        val mergeElapsed = (SystemClock.elapsedRealtime() - mergeStartMs).coerceAtLeast(0L)
        if (mergeResult.isSuccess) {
          val finalMerged = mergeResult.getOrThrow()
          diagnosticsLog.log("Download", "FFmpeg merge completed in ${mergeElapsed}ms for task ${request.taskId}")
          if (videoOnlyFile.absolutePath != finalMerged.absolutePath) videoOnlyFile.delete()
          if (audioOnlyFile.absolutePath != finalMerged.absolutePath) audioOnlyFile.delete()
          return Result.success(finalMerged.absolutePath)
        }
        return Result.failure(
          mergeResult.exceptionOrNull() ?: AppError(ErrorCode.MERGE_FAILED, "Unmerged stream merge failed"),
        )
      }

      if (alreadyMuxed != null) {
        return Result.success(alreadyMuxed.absolutePath)
      }
    }

    val best = mergedCandidate ?: mediaFiles.maxByOrNull { it.length() }
    return if (best != null && best.exists() && best.length() > 0L) {
      val info = mediaMerger.inspect(best)
      when {
        request.requiresMerge && request.audioFormatId != null && !info.hasAudioTrack ->
          Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Output file missing expected audio track"))
        request.expectsAudio && !info.hasAudioTrack ->
          Result.failure(AppError(ErrorCode.SOURCE_NO_AUDIO, "Source video has no audio track"))
        else -> Result.success(best.absolutePath)
      }
    } else {
      Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Output file missing after yt-dlp execution"))
    }
  }

  private fun hasValidMp3Header(file: File, mimeType: String?): Boolean {
    if (mimeType != null && !mimeType.equals("audio/mpeg", true) && !mimeType.equals("audio/mp3", true)) {
      return false
    }
    return runCatching {
      file.inputStream().use { input ->
        val header = ByteArray(16)
        val read = input.read(header)
        if (read < 3) return@use false
        val hasId3 = header[0] == 'I'.code.toByte() &&
          header[1] == 'D'.code.toByte() &&
          header[2] == '3'.code.toByte()
        val hasMpegSync = (header[0].toInt() and 0xFF) == 0xFF &&
          (header[1].toInt() and 0xE0) == 0xE0
        hasId3 || hasMpegSync
      }
    }.getOrDefault(false)
  }

  private fun isCandidateMediaFile(file: File): Boolean {
    val name = file.name.lowercase(Locale.US)
    if (".temp." in name || ".tmp." in name) return false
    val excludedSuffixes = listOf(
      ".part", ".ytdl", ".temp", ".tmp",
      ".jpg", ".jpeg", ".webp", ".png",
      ".vtt", ".srt", ".ass", ".lrc", ".json", ".description",
    )
    return excludedSuffixes.none { name.endsWith(it) }
  }

  internal fun parseProgressLine(
    taskId: String,
    rawProgress: Float,
    rawEta: Long,
    line: String,
    fallbackTotalBytes: Long?,
  ): DownloadProgressEvent {
    val lower = line.lowercase()
    val status = when {
      "[merger]" in lower || "[extractaudio]" in lower || "[fixup" in lower || "merging formats" in lower ->
        DownloadStatus.MERGING
      else -> DownloadStatus.DOWNLOADING
    }

    val percent = rawProgress.takeIf { it in 0f..100f } ?: 0f
    val totalBytes = parseBytesToken(TOTAL_SIZE_REGEX.find(line)?.groupValues?.getOrNull(1))
      ?: fallbackTotalBytes
    val speedBps = parseBytesToken(SPEED_REGEX.find(line)?.groupValues?.getOrNull(1))
    val downloadedBytes = if (totalBytes != null && totalBytes > 0L && percent > 0f) {
      ((totalBytes.toDouble() * percent.toDouble()) / 100.0).toLong()
    } else {
      0L
    }
    val eta = rawEta.takeIf { it > 0L }

    return DownloadProgressEvent(
      taskId = taskId,
      status = status,
      progressPercent = percent,
      downloadedBytes = downloadedBytes,
      estimatedTotalBytes = totalBytes,
      speedBytesPerSecond = speedBps,
      etaSeconds = eta,
      supportsResume = if ("resuming download at byte" in lower) true else null,
    )
  }

  private fun parseBytesToken(token: String?): Long? {
    if (token.isNullOrBlank()) return null
    val match = SIZE_VALUE_REGEX.find(token.trim()) ?: return null
    val num = match.groupValues[1].toDoubleOrNull() ?: return null
    val unit = match.groupValues[2].lowercase()
    val multiplier = when (unit) {
      "b" -> 1.0
      "k", "kb" -> 1000.0
      "kib" -> 1024.0
      "m", "mb" -> 1000.0 * 1000.0
      "mib" -> 1024.0 * 1024.0
      "g", "gb" -> 1000.0 * 1000.0 * 1000.0
      "gib" -> 1024.0 * 1024.0 * 1024.0
      else -> 1.0
    }
    return (num * multiplier).toLong()
  }

  class PausedSignalException : Exception("Download paused")
  class CancelledSignalException : Exception("Download cancelled")

  companion object {
    private const val TEMP_BASE_NAME = "media"
    private const val CONCURRENT_FRAGMENTS_DEFAULT = 4
    private val TRANSIENT_RETRY_BACKOFF_MS = longArrayOf(1500L, 3500L)
    private val CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10)
    private val EXTRACT_INFO_MAX_AGE_MS = TimeUnit.MINUTES.toMillis(2)
    private const val EXTRACT_INFO_DIR = "ytdlp_info"
    private val EXPIRE_PARAM_REGEX = Regex("""(?:[?&])expire=(\d{9,12})""", RegexOption.IGNORE_CASE)
    private val HEIGHT_REGEX = Regex("""(\d{3,4})p""")
    private val TOTAL_SIZE_REGEX = Regex("""of\s+~?\s*([0-9]+(?:\.[0-9]+)?\s*[KMG]?i?B)""", RegexOption.IGNORE_CASE)
    private val SPEED_REGEX = Regex("""at\s+([0-9]+(?:\.[0-9]+)?\s*[KMG]?i?B)/s""", RegexOption.IGNORE_CASE)
    private val SIZE_VALUE_REGEX = Regex("""([0-9]+(?:\.[0-9]+)?)\s*([KMG]?i?B)""", RegexOption.IGNORE_CASE)

    /**
     * Normalizes HTTP/HTTPS URLs (trimming whitespace and lowercasing scheme + host)
     * while preserving path, query parameters, and fragments needed by extractors.
     */
    fun normalizeUrl(rawUrl: String): String? {
      val trimmed = rawUrl.trim()
      if (!Formatters.isValidHttpUrl(trimmed)) return null
      return try {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase(Locale.US) ?: return trimmed
        val host = uri.host?.lowercase(Locale.US) ?: return trimmed
        val userInfo = uri.rawUserInfo?.let { "$it@" } ?: ""
        val ipv6Host = if (':' in host && !host.startsWith("[")) "[$host]" else host
        val portPart = when {
          uri.port == -1 -> ""
          uri.port == 80 && scheme == "http" -> ""
          uri.port == 443 && scheme == "https" -> ""
          else -> ":${uri.port}"
        }
        val pathPart = uri.rawPath.orEmpty()
        val queryPart = uri.rawQuery?.let { "?$it" }.orEmpty()
        val fragmentPart = uri.rawFragment?.let { "#$it" }.orEmpty()
        "$scheme://$userInfo$ipv6Host$portPart$pathPart$queryPart$fragmentPart"
      } catch (_: Exception) {
        trimmed
      }
    }
  }
}
