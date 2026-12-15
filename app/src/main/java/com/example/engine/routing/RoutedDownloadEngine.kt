package com.example.engine.routing

import com.example.core.DiagnosticsLog
import com.example.domain.engine.DownloadEngine
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.EngineInfo
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.pinterest.PinterestDownloadProvider
import com.example.engine.youtube.YouTubeDownloadProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import java.util.concurrent.ConcurrentHashMap

class RoutedDownloadEngine(
  private val ytDlpEngine: YtDlpDownloadEngine,
  private val youTubeProvider: YouTubeDownloadProvider,
  private val pinterestProvider: PinterestDownloadProvider,
  private val genericProvider: GenericYtDlpProvider,
  private val diagnosticsLog: DiagnosticsLog,
) : DownloadEngine {

  private val directProgressEvents = MutableSharedFlow<DownloadProgressEvent>(extraBufferCapacity = 64)
  private val activeTaskPlatforms = ConcurrentHashMap<String, PlatformType>()

  fun resolveProvider(url: String): PlatformDownloadProvider {
    return when (PlatformRouter.classify(url)) {
      PlatformType.YOUTUBE -> youTubeProvider
      PlatformType.PINTEREST -> pinterestProvider
      PlatformType.GENERIC -> genericProvider
    }
  }

  override suspend fun initialize(): EngineInfo = ytDlpEngine.initialize()

  override suspend fun getEngineInfo(): EngineInfo = ytDlpEngine.getEngineInfo()

  override suspend fun refreshYtDlpVersion(): String? = ytDlpEngine.refreshYtDlpVersion()

  override suspend fun extractMedia(url: String): MediaInfoResult {
    val provider = resolveProvider(url)
    diagnosticsLog.log("Router", "Extract -> ${provider.platformType} (${provider.providerKey})")
    return provider.extractMedia(url, forceRefresh = false)
  }

  override suspend fun extractMediaFresh(url: String): MediaInfoResult {
    val provider = resolveProvider(url)
    diagnosticsLog.log("Router", "Fresh extract -> ${provider.platformType} (${provider.providerKey})")
    return provider.extractMedia(url, forceRefresh = true)
  }

  override fun invalidateExtractCache(url: String) {
    resolveProvider(url).invalidateCache(url)
    ytDlpEngine.invalidateExtractCache(url)
  }

  override suspend fun listFormats(url: String): List<MediaFormatItem> {
    return extractMedia(url).formats
  }

  override suspend fun startDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    val provider = resolveProvider(request.sourceUrl)
    activeTaskPlatforms[request.taskId] = provider.platformType
    diagnosticsLog.log("Router", "Download task=${request.taskId} -> ${provider.providerKey}")
    return try {
      provider.startDownload(request) { event ->
        directProgressEvents.tryEmit(event)
        onProgress(event)
      }
    } finally {
      activeTaskPlatforms.remove(request.taskId)
    }
  }

  override suspend fun resume(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> {
    val provider = resolveProvider(request.sourceUrl)
    activeTaskPlatforms[request.taskId] = provider.platformType
    diagnosticsLog.log("Router", "Resume task=${request.taskId} -> ${provider.providerKey}")
    return try {
      provider.resume(request) { event ->
        directProgressEvents.tryEmit(event)
        onProgress(event)
      }
    } finally {
      activeTaskPlatforms.remove(request.taskId)
    }
  }

  override suspend fun pause(taskId: String): Boolean {
    return when (activeTaskPlatforms[taskId]) {
      PlatformType.PINTEREST -> pinterestProvider.pause(taskId)
      PlatformType.YOUTUBE -> youTubeProvider.pause(taskId)
      PlatformType.GENERIC -> genericProvider.pause(taskId)
      null -> pinterestProvider.pause(taskId) || ytDlpEngine.pause(taskId)
    }
  }

  override suspend fun cancel(taskId: String): Boolean {
    return when (activeTaskPlatforms[taskId]) {
      PlatformType.PINTEREST -> pinterestProvider.cancel(taskId)
      PlatformType.YOUTUBE -> youTubeProvider.cancel(taskId)
      PlatformType.GENERIC -> genericProvider.cancel(taskId)
      null -> pinterestProvider.cancel(taskId) || ytDlpEngine.cancel(taskId)
    }
  }

  override fun observeProgress(taskId: String): Flow<DownloadProgressEvent> {
    return merge(
      ytDlpEngine.observeProgress(taskId),
      directProgressEvents.filter { it.taskId == taskId },
    )
  }
}
