package com.example.engine.pinterest

import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.domain.format.FormatSelectionRules
import com.example.domain.media.MediaMerger
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.DownloadStatus
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.routing.PlatformDownloadProvider
import com.example.engine.routing.PlatformRouter
import com.example.engine.routing.PlatformType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

typealias PinterestStreamDownloader = suspend (
  streamUrl: String,
  targetFile: File,
  taskId: String,
  onProgress: (downloadedBytes: Long, totalBytes: Long?) -> Unit,
) -> Result<Unit>

class PinterestDownloadProvider(
  private val resolver: PinterestMediaResolver,
  private val extractor: PinterestExtractor,
  private val audioValidator: PinterestAudioValidator,
  private val mediaMerger: MediaMerger,
  private val diagnosticsLog: DiagnosticsLog,
  private val ytDlpFallbackDownload: suspend (DownloadRequest, suspend (DownloadProgressEvent) -> Unit) -> Result<String>,
  private val ytDlpPause: suspend (String) -> Boolean,
  private val ytDlpCancel: suspend (String) -> Boolean,
  customHttpClient: OkHttpClient? = null,
  streamDownloaderOverride: PinterestStreamDownloader? = null,
) : PlatformDownloadProvider {

  override val providerKey: String = PROVIDER_KEY
  override val platformType: PlatformType = PlatformType.PINTEREST

  private val httpClient: OkHttpClient = (customHttpClient ?: OkHttpClient.Builder()
    .connectTimeout(20, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build())

  private val streamDownloader: PinterestStreamDownloader = streamDownloaderOverride ?: ::downloadDirectHttpStream

  private val cacheMutex = Mutex()
  private val extractCache = ConcurrentHashMap<String, MediaInfoResult>()
  private val pausedTasks = ConcurrentHashMap.newKeySet<String>()
  private val cancelledTasks = ConcurrentHashMap.newKeySet<String>()

  override fun supports(url: String): Boolean = PlatformRouter.isPinterestUrl(url)

  override fun invalidateCache(url: String) {
    val norm = YtDlpDownloadEngine.normalizeUrl(url) ?: url.trim()
    extractCache.remove(norm)
    extractCache.remove(url.trim())
  }

  override suspend fun extractMedia(url: String, forceRefresh: Boolean): MediaInfoResult {
    val normalized = YtDlpDownloadEngine.normalizeUrl(url)
      ?: throw AppError(ErrorCode.INVALID_URL)
    if (!forceRefresh) {
      extractCache[normalized]?.let { cached ->
        val ageMs = System.currentTimeMillis() - cached.extractedAtMillis
        if (ageMs < CACHE_TTL_MS) {
          return cached
        }
      }
    } else {
      extractCache.remove(normalized)
    }

    val resolved = resolver.resolve(normalized)
    val extracted = extractor.extract(resolved.canonicalUrl).copy(
      sourceUrl = resolved.canonicalUrl,
      extractorKey = "Pinterest",
      providerKey = PROVIDER_KEY,
    )

    cacheMutex.withLock {
      extractCache[normalized] = extracted
      extractCache[resolved.canonicalUrl] = extracted
    }
    return extracted
  }

  override suspend fun startDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(request, onProgress)

  override suspend fun resume(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = executeDownload(request.copy(isResume = true), onProgress)

  override suspend fun pause(taskId: String): Boolean {
    pausedTasks.add(taskId)
    return ytDlpPause(taskId)
  }

  override suspend fun cancel(taskId: String): Boolean {
    cancelledTasks.add(taskId)
    return ytDlpCancel(taskId)
  }

  private suspend fun executeDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = withContext(Dispatchers.IO) {
    pausedTasks.remove(request.taskId)
    cancelledTasks.remove(request.taskId)

    val tempDir = File(request.tempDirPath).apply { mkdirs() }

    val resolvedUrl = try {
      resolver.resolve(request.sourceUrl).canonicalUrl
    } catch (c: CancellationException) {
      throw c
    } catch (t: Throwable) {
      return@withContext Result.failure(AppError.fromEngineThrowable(t))
    }

    // Attempt 1 + single refresh if direct URL expired
    var attempt = 0
    while (attempt < 2) {
      val forceRefresh = attempt > 0
      val mediaInfo = try {
        extractMedia(resolvedUrl, forceRefresh = forceRefresh)
      } catch (c: CancellationException) {
        throw c
      } catch (t: Throwable) {
        return@withContext Result.failure(AppError.fromEngineThrowable(t))
      }

      if (request.expectsAudio && !FormatSelectionRules.hasAnyAudioSource(mediaInfo)) {
        return@withContext Result.failure(
          AppError(ErrorCode.SOURCE_NO_AUDIO, "Pinterest source has no audio track"),
        )
      }

      val directPlan = resolveDirectStreamPlan(request, mediaInfo)
      if (directPlan != null) {
        val directResult = executeDirectPlan(request, directPlan, tempDir, onProgress)
        if (directResult.isSuccess) {
          return@withContext directResult
        }
        val err = directResult.exceptionOrNull()
        val mapped = err?.let { AppError.fromEngineThrowable(it) }
        if (mapped?.code == ErrorCode.URL_EXPIRED && attempt == 0) {
          diagnosticsLog.log("Pinterest", "Direct URL expired on task=${request.taskId}; re-extracting fresh streams")
          invalidateCache(resolvedUrl)
          attempt++
          continue
        }
        return@withContext Result.failure(mapped ?: AppError(ErrorCode.EXTRACT_FAILED, err?.message))
      }

      // Delegate non-direct/HLS formats to yt-dlp fallback while keeping Pinterest validation strict
      val fallbackReq = request.copy(sourceUrl = resolvedUrl)
      val ytResult = ytDlpFallbackDownload(fallbackReq, onProgress)
      if (ytResult.isFailure) {
        val err = ytResult.exceptionOrNull()
        if (err is YtDlpDownloadEngine.PausedSignalException ||
          err is YtDlpDownloadEngine.CancelledSignalException
        ) {
          return@withContext ytResult
        }
        val mapped = err?.let { AppError.fromEngineThrowable(it) }
        if (mapped?.code == ErrorCode.URL_EXPIRED && attempt == 0) {
          invalidateCache(resolvedUrl)
          attempt++
          continue
        }
        return@withContext Result.failure(mapped ?: AppError(ErrorCode.EXTRACT_FAILED, err?.message))
      }

      val producedFile = File(ytResult.getOrThrow())
      val validation = audioValidator.validateFinalMediaFile(
        file = producedFile,
        expectsAudio = request.expectsAudio || request.isAudioOnly,
        wasMergedFromSplit = request.requiresMerge,
        isAudioOnly = request.isAudioOnly,
      )
      return@withContext validation.fold(
        onSuccess = { Result.success(producedFile.absolutePath) },
        onFailure = { Result.failure(it) },
      )
    }

    Result.failure(AppError(ErrorCode.EXTRACT_FAILED, "Pinterest download retries exhausted"))
  }

  private sealed interface DirectStreamPlan {
    data class Muxed(val stream: MediaFormatItem) : DirectStreamPlan
    data class AudioOnly(val audio: MediaFormatItem) : DirectStreamPlan
    data class Split(
      val video: MediaFormatItem,
      val audio: MediaFormatItem,
      val targetContainer: String,
    ) : DirectStreamPlan
  }

  private fun resolveDirectStreamPlan(
    request: DownloadRequest,
    mediaInfo: MediaInfoResult,
  ): DirectStreamPlan? {
    val selected = mediaInfo.formats.firstOrNull { it.formatId == request.selectedFormatId }
    if (request.isAudioOnly) {
      val audioFmt = mediaInfo.formats.firstOrNull {
        it.formatId == (request.audioFormatId ?: request.selectedFormatId)
      } ?: FormatSelectionRules.pickBestAudio(mediaInfo.formats, request.audioOutputFormat.name.lowercase(Locale.US))
      val direct = audioFmt?.directUrl
      if (!direct.isNullOrBlank() && !isHlsUrl(direct)) {
        return DirectStreamPlan.AudioOnly(audioFmt)
      }
      return null
    }

    val videoFmt = mediaInfo.formats.firstOrNull { it.formatId == request.videoFormatId }
      ?: selected?.takeIf { it.kind != FormatKind.AUDIO_ONLY }
      ?: return null

    if (videoFmt.kind == FormatKind.VIDEO_WITH_AUDIO) {
      val url = videoFmt.directUrl
      if (!url.isNullOrBlank() && !isHlsUrl(url)) {
        return DirectStreamPlan.Muxed(videoFmt)
      }
      return null
    }

    if (!request.expectsAudio) {
      val url = videoFmt.directUrl
      if (!url.isNullOrBlank() && !isHlsUrl(url)) {
        return DirectStreamPlan.Muxed(videoFmt)
      }
      return null
    }

    val audioFmt = mediaInfo.formats.firstOrNull { it.formatId == request.audioFormatId }
      ?: FormatSelectionRules.pickBestAudio(mediaInfo.formats, "m4a")
      ?: return null

    val vUrl = videoFmt.directUrl
    val aUrl = audioFmt.directUrl
    if (!vUrl.isNullOrBlank() && !aUrl.isNullOrBlank() && !isHlsUrl(vUrl) && !isHlsUrl(aUrl)) {
      val container = request.container.lowercase(Locale.US).ifBlank { "mp4" }
      return DirectStreamPlan.Split(videoFmt, audioFmt, container)
    }
    return null
  }

  private suspend fun executeDirectPlan(
    request: DownloadRequest,
    plan: DirectStreamPlan,
    tempDir: File,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    return when (plan) {
      is DirectStreamPlan.Muxed -> {
        val ext = plan.stream.ext.lowercase(Locale.US).ifBlank { "mp4" }
        val outFile = File(tempDir, "media.$ext")
        val dl = streamDownloader(plan.stream.directUrl!!, outFile, request.taskId) { dlBytes, totalBytes ->
          val total = totalBytes ?: request.estimatedTotalBytes
          val pct = if (total != null && total > 0L) ((dlBytes * 100f) / total).coerceIn(0f, 95f) else 0f
          kotlinx.coroutines.runBlocking {
            onProgress(
              DownloadProgressEvent(
                taskId = request.taskId,
                status = DownloadStatus.DOWNLOADING,
                progressPercent = pct,
                downloadedBytes = dlBytes,
                estimatedTotalBytes = total,
                speedBytesPerSecond = null,
                etaSeconds = null,
                supportsResume = true,
              ),
            )
          }
        }
        if (dl.isFailure) return Result.failure(dl.exceptionOrNull()!!)

        val verification = audioValidator.validateFinalMediaFile(
          file = outFile,
          expectsAudio = request.expectsAudio,
          wasMergedFromSplit = false,
        )
        verification.fold(
          onSuccess = { Result.success(outFile.absolutePath) },
          onFailure = { err ->
            // Do not keep silent output masquerading as final; fail cleanly
            Result.failure(err)
          },
        )
      }

      is DirectStreamPlan.AudioOnly -> {
        val rawExt = plan.audio.ext.lowercase(Locale.US).ifBlank { "m4a" }
        val rawFile = File(tempDir, "audio_raw.$rawExt")
        val dl = streamDownloader(plan.audio.directUrl!!, rawFile, request.taskId) { dlBytes, totalBytes ->
          val total = totalBytes ?: request.estimatedTotalBytes
          val pct = if (total != null && total > 0L) ((dlBytes * 100f) / total).coerceIn(0f, 95f) else 0f
          kotlinx.coroutines.runBlocking {
            onProgress(
              DownloadProgressEvent(
                taskId = request.taskId,
                status = DownloadStatus.DOWNLOADING,
                progressPercent = pct,
                downloadedBytes = dlBytes,
                estimatedTotalBytes = total,
                speedBytesPerSecond = null,
                etaSeconds = null,
                supportsResume = true,
              ),
            )
          }
        }
        if (dl.isFailure) return Result.failure(dl.exceptionOrNull()!!)

        val targetExt = request.container.lowercase(Locale.US).ifBlank { "m4a" }
        val finalAudioFile = if (rawExt == targetExt) {
          rawFile
        } else {
          onProgress(
            DownloadProgressEvent(
              taskId = request.taskId,
              status = DownloadStatus.MERGING,
              progressPercent = 96f,
              downloadedBytes = rawFile.length(),
              estimatedTotalBytes = rawFile.length(),
              speedBytesPerSecond = null,
              etaSeconds = null,
            ),
          )
          val extracted = mediaMerger.extractAudio(rawFile, File(tempDir, "media.$targetExt"))
          if (extracted.isFailure) {
            return Result.failure(extracted.exceptionOrNull() ?: AppError(ErrorCode.MERGE_FAILED))
          }
          val out = extracted.getOrThrow()
          if (rawFile.absolutePath != out.absolutePath) rawFile.delete()
          out
        }

        val check = audioValidator.validateFinalMediaFile(
          file = finalAudioFile,
          expectsAudio = true,
          wasMergedFromSplit = false,
          isAudioOnly = true,
        )
        check.fold(
          onSuccess = { Result.success(finalAudioFile.absolutePath) },
          onFailure = { Result.failure(it) },
        )
      }

      is DirectStreamPlan.Split -> {
        val videoFile = File(tempDir, "pin_video.${plan.video.ext.ifBlank { "mp4" }}")
        val audioFile = File(tempDir, "pin_audio.${plan.audio.ext.ifBlank { "m4a" }}")

        val videoDl = streamDownloader(plan.video.directUrl!!, videoFile, request.taskId) { dlBytes, totalBytes ->
          val total = totalBytes ?: plan.video.estimatedBytes ?: request.estimatedTotalBytes
          val pct = if (total != null && total > 0L) ((dlBytes * 50f) / total).coerceIn(0f, 50f) else 0f
          kotlinx.coroutines.runBlocking {
            onProgress(
              DownloadProgressEvent(
                taskId = request.taskId,
                status = DownloadStatus.DOWNLOADING,
                progressPercent = pct,
                downloadedBytes = dlBytes,
                estimatedTotalBytes = request.estimatedTotalBytes,
                speedBytesPerSecond = null,
                etaSeconds = null,
                supportsResume = true,
              ),
            )
          }
        }
        if (videoDl.isFailure) return Result.failure(videoDl.exceptionOrNull()!!)

        val audioDl = streamDownloader(plan.audio.directUrl!!, audioFile, request.taskId) { dlBytes, totalBytes ->
          val total = totalBytes ?: plan.audio.estimatedBytes
          val pct = if (total != null && total > 0L) 50f + ((dlBytes * 45f) / total).coerceIn(0f, 45f) else 50f
          kotlinx.coroutines.runBlocking {
            onProgress(
              DownloadProgressEvent(
                taskId = request.taskId,
                status = DownloadStatus.DOWNLOADING,
                progressPercent = pct,
                downloadedBytes = videoFile.length() + dlBytes,
                estimatedTotalBytes = request.estimatedTotalBytes,
                speedBytesPerSecond = null,
                etaSeconds = null,
                supportsResume = true,
              ),
            )
          }
        }
        if (audioDl.isFailure) {
          // Keep videoFile intact in tempDir for diagnostics/retry rather than discarding downloaded work
          return Result.failure(audioDl.exceptionOrNull()!!)
        }

        onProgress(
          DownloadProgressEvent(
            taskId = request.taskId,
            status = DownloadStatus.MERGING,
            progressPercent = 96f,
            downloadedBytes = videoFile.length() + audioFile.length(),
            estimatedTotalBytes = videoFile.length() + audioFile.length(),
            speedBytesPerSecond = null,
            etaSeconds = null,
          ),
        )

        val mergedOutput = File(tempDir, "media.${plan.targetContainer}")
        val mergedResult = mediaMerger.merge(videoFile, audioFile, mergedOutput)
        if (mergedResult.isFailure) {
          // CRITICAL: Keep temporary source files (videoFile + audioFile) intact on FFmpeg merge failure
          val err = mergedResult.exceptionOrNull()
          diagnosticsLog.log("Pinterest", "FFmpeg merge failed on task=${request.taskId}; keeping source streams for retry")
          return Result.failure(
            if (err is AppError) err else AppError(ErrorCode.MERGE_FAILED, err?.message),
          )
        }

        val produced = mergedResult.getOrThrow()
        onProgress(
          DownloadProgressEvent(
            taskId = request.taskId,
            status = DownloadStatus.VERIFYING,
            progressPercent = 99f,
            downloadedBytes = produced.length(),
            estimatedTotalBytes = produced.length(),
            speedBytesPerSecond = null,
            etaSeconds = null,
          ),
        )

        val verified = audioValidator.validateFinalMediaFile(
          file = produced,
          expectsAudio = true,
          wasMergedFromSplit = true,
        )
        verified.fold(
          onSuccess = {
            if (videoFile.absolutePath != produced.absolutePath) videoFile.delete()
            if (audioFile.absolutePath != produced.absolutePath) audioFile.delete()
            Result.success(produced.absolutePath)
          },
          onFailure = { err ->
            // Preserve source streams when verification rejects merged output
            Result.failure(err)
          },
        )
      }
    }
  }

  private suspend fun downloadDirectHttpStream(
    url: String,
    targetFile: File,
    taskId: String,
    onProgress: (Long, Long?) -> Unit,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    try {
      val existingBytes = if (targetFile.exists()) targetFile.length() else 0L
      val reqBuilder = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
      if (existingBytes > 0L) {
        reqBuilder.header("Range", "bytes=$existingBytes-")
      }
      httpClient.newCall(reqBuilder.build()).execute().use { resp ->
        when {
          resp.code == 403 || resp.code == 410 ->
            return@withContext Result.failure(AppError(ErrorCode.URL_EXPIRED, "HTTP ${resp.code}"))
          resp.code == 429 ->
            return@withContext Result.failure(AppError(ErrorCode.RATE_LIMITED, "HTTP 429"))
          !resp.isSuccessful ->
            return@withContext Result.failure(AppError(ErrorCode.NETWORK_LOST, "HTTP ${resp.code}"))
        }
        val body = resp.body ?: return@withContext Result.failure(AppError(ErrorCode.NETWORK_LOST, "Empty stream"))
        val append = resp.code == 206 && existingBytes > 0L
        var totalWritten = if (append) existingBytes else 0L
        val expectedTotal = body.contentLength().takeIf { it > 0L }?.let { len ->
          if (append) existingBytes + len else len
        }
        java.io.FileOutputStream(targetFile, append).use { out ->
          val buffer = ByteArray(128 * 1024)
          body.byteStream().use { input ->
            while (true) {
              if (pausedTasks.remove(taskId)) {
                return@withContext Result.failure(YtDlpDownloadEngine.PausedSignalException())
              }
              if (cancelledTasks.remove(taskId)) {
                return@withContext Result.failure(YtDlpDownloadEngine.CancelledSignalException())
              }
              val read = input.read(buffer)
              if (read == -1) break
              out.write(buffer, 0, read)
              totalWritten += read
              onProgress(totalWritten, expectedTotal)
            }
          }
          out.flush()
        }
      }
      Result.success(Unit)
    } catch (c: CancellationException) {
      throw c
    } catch (io: IOException) {
      Result.failure(AppError(ErrorCode.NETWORK_LOST, io.message))
    } catch (t: Throwable) {
      Result.failure(AppError.fromEngineThrowable(t))
    }
  }

  private fun isHlsUrl(url: String): Boolean {
    return url.substringBefore('?').lowercase(Locale.US).endsWith(".m3u8")
  }

  companion object {
    const val PROVIDER_KEY = "pinterest_audio_provider"
    private val CACHE_TTL_MS = TimeUnit.MINUTES.toMillis(10)
    private const val USER_AGENT =
      "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0.0.0 Mobile Safari/537.36"
  }
}
