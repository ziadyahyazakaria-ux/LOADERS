package com.example.engine.youtube

import android.os.SystemClock
import com.example.core.DiagnosticsLog
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.MediaInfoResult
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.routing.PlatformDownloadProvider
import com.example.engine.routing.PlatformRouter
import com.example.engine.routing.PlatformType

class YouTubeDownloadProvider(
  private val ytDlpEngine: YtDlpDownloadEngine,
  private val fragmentPolicy: YouTubeFragmentPolicy,
  private val diagnosticsLog: DiagnosticsLog,
) : PlatformDownloadProvider {

  override val providerKey: String = PROVIDER_KEY
  override val platformType: PlatformType = PlatformType.YOUTUBE

  override fun supports(url: String): Boolean = PlatformRouter.isYouTubeUrl(url)

  override suspend fun extractMedia(url: String, forceRefresh: Boolean): MediaInfoResult {
    val startMs = SystemClock.elapsedRealtime()
    val base = if (forceRefresh) {
      ytDlpEngine.extractMediaFresh(url)
    } else {
      ytDlpEngine.extractMedia(url)
    }
    val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    diagnosticsLog.log(
      "YouTube",
      "Analyzed in ${elapsedMs}ms formats=${base.formats.size} muxed=${base.formats.count { it.kind.name == "VIDEO_WITH_AUDIO" }} provider=$PROVIDER_KEY",
    )
    return base.copy(providerKey = PROVIDER_KEY)
  }

  override fun invalidateCache(url: String) {
    ytDlpEngine.invalidateExtractCache(url)
  }

  override suspend fun startDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    val fragments = fragmentPolicy.selectConcurrentFragments()
    val startMs = SystemClock.elapsedRealtime()
    diagnosticsLog.log(
      "YouTube",
      "Starting task=${request.taskId} format=${request.selectedFormatId} fragments=$fragments merge=${request.requiresMerge}",
    )
    val result = ytDlpEngine.startDownloadWithPolicy(
      request = request,
      concurrentFragments = fragments,
      onProgress = onProgress,
    )
    val elapsedMs = (SystemClock.elapsedRealtime() - startMs).coerceAtLeast(0L)
    diagnosticsLog.log(
      "YouTube",
      "Finished task=${request.taskId} success=${result.isSuccess} elapsedMs=$elapsedMs fragments=$fragments",
    )
    return result
  }

  override suspend fun resume(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    val fragments = fragmentPolicy.selectConcurrentFragments()
    return ytDlpEngine.resumeWithPolicy(
      request = request,
      concurrentFragments = fragments,
      onProgress = onProgress,
    )
  }

  override suspend fun pause(taskId: String): Boolean = ytDlpEngine.pause(taskId)

  override suspend fun cancel(taskId: String): Boolean = ytDlpEngine.cancel(taskId)

  companion object {
    const val PROVIDER_KEY = "youtube_speed_provider"
  }
}
