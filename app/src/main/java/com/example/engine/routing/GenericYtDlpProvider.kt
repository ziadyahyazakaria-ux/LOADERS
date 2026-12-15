package com.example.engine.routing

import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.MediaInfoResult
import com.example.engine.YtDlpDownloadEngine

class GenericYtDlpProvider(
  private val ytDlpEngine: YtDlpDownloadEngine,
) : PlatformDownloadProvider {

  override val providerKey: String = PROVIDER_KEY
  override val platformType: PlatformType = PlatformType.GENERIC

  override fun supports(url: String): Boolean = true

  override suspend fun extractMedia(url: String, forceRefresh: Boolean): MediaInfoResult {
    val result = if (forceRefresh) {
      ytDlpEngine.extractMediaFresh(url)
    } else {
      ytDlpEngine.extractMedia(url)
    }
    return result.copy(providerKey = PROVIDER_KEY)
  }

  override fun invalidateCache(url: String) {
    ytDlpEngine.invalidateExtractCache(url)
  }

  override suspend fun startDownload(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = ytDlpEngine.startDownload(request, onProgress)

  override suspend fun resume(
    request: DownloadRequest,
    onProgress: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String> = ytDlpEngine.resume(request, onProgress)

  override suspend fun pause(taskId: String): Boolean = ytDlpEngine.pause(taskId)

  override suspend fun cancel(taskId: String): Boolean = ytDlpEngine.cancel(taskId)

  companion object {
    const val PROVIDER_KEY = "generic_ytdlp_provider"
  }
}
