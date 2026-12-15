package com.example.ui.screens.home

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.core.AppError
import com.example.core.ErrorCode
import com.example.core.Formatters
import com.example.data.repository.DownloadRepository
import com.example.data.settings.SettingsDataStore
import com.example.domain.engine.DownloadEngine
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.model.AppSettings
import com.example.domain.model.ComponentRecord
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.PlatformEntry
import com.example.domain.model.PlatformLogoItemState
import com.example.domain.model.QualityPreset
import com.example.download.DownloadQueueManager
import com.example.engine.routing.PlatformType
import com.example.engine.routing.PreviewMedia
import com.example.engine.routing.PreviewProbe
import com.example.ui.components.AnalyzerPhase
import com.example.ui.screens.settings.SimpleUpdateStatus
import com.example.ui.screens.settings.SimpleUpdateUiState
import com.example.domain.updates.ComponentUpdateManager
import com.example.domain.updates.UpdateProgressState
import com.example.updates.OfficialComponentUpdateManager
import com.example.updates.PlatformCatalog
import com.example.updates.PlatformLogoRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class HomeUiState(
  val urlInput: String = "",
  val clipboardUrl: String? = null,
  val isAnalyzing: Boolean = false,
  val analysisPhase: AnalyzerPhase = AnalyzerPhase.Idle,
  val extractedMedia: MediaInfoResult? = null,
  val previewMedia: MediaInfoResult? = null,
  val errorMessage: String? = null,
  val activeTasks: List<DownloadTaskRecord> = emptyList(),
  val completedCount: Int = 0,
  val settings: AppSettings = AppSettings(),
  val enqueuedEventMessage: String? = null,
  val platformLogos: List<PlatformLogoItemState> =
    PlatformCatalog.priorityPlatforms.map { PlatformLogoItemState(entry = it) },
  val selectedPlatformHint: PlatformEntry? = null,
  val updates: SimpleUpdateUiState = SimpleUpdateUiState(),
)

class HomeViewModel(
  private val appContext: Context,
  private val downloadEngine: DownloadEngine,
  private val queueManager: DownloadQueueManager,
  private val settingsDataStore: SettingsDataStore,
  private val platformLogoRepository: PlatformLogoRepository,
  private val updateManager: ComponentUpdateManager,
  private val downloadRepository: DownloadRepository,
  private val previewProbe: PreviewProbe = PreviewProbe(),
) : ViewModel() {

  private val urlInputState = MutableStateFlow("")
  private val clipboardUrlState = MutableStateFlow<String?>(null)
  private val analysisPhaseState = MutableStateFlow(AnalyzerPhase.Idle)
  private val extractedMediaState = MutableStateFlow<MediaInfoResult?>(null)
  private val previewMediaState = MutableStateFlow<MediaInfoResult?>(null)
  private val errorState = MutableStateFlow<String?>(null)
  private val enqueuedNoticeState = MutableStateFlow<String?>(null)
  private val selectedPlatformHintState = MutableStateFlow<PlatformEntry?>(null)
  private val updatingState = MutableStateFlow(false)

  private data class DraftInputState(
    val url: String,
    val clipboardUrl: String?,
    val phase: AnalyzerPhase,
    val extractedMedia: MediaInfoResult?,
    val error: String?,
  )

  private val draftFlow = combine(
    urlInputState,
    clipboardUrlState,
    analysisPhaseState,
    extractedMediaState,
    errorState,
  ) { url, clip, phase, media, err ->
    DraftInputState(url, clip, phase, media, err)
  }

  val uiState: StateFlow<HomeUiState> = combine(
    draftFlow,
    queueManager.tasksFlow,
    settingsDataStore.settingsFlow,
    enqueuedNoticeState,
    platformLogoRepository.logos,
    selectedPlatformHintState,
    updateManager.observeComponents(),
    updateManager.updateProgress,
    updatingState,
    previewMediaState,
  ) { values ->
    val draft = values[0] as DraftInputState
    @Suppress("UNCHECKED_CAST")
    val tasks = values[1] as List<DownloadTaskRecord>
    val settings = values[2] as AppSettings
    val notice = values[3] as String?
    @Suppress("UNCHECKED_CAST")
    val logos = values[4] as List<PlatformLogoItemState>
    val platformHint = values[5] as PlatformEntry?
    @Suppress("UNCHECKED_CAST")
    val components = values[6] as List<ComponentRecord>
    val updateProgress = values[7] as UpdateProgressState
    val updating = values[8] as Boolean
    val previewMedia = values[9] as MediaInfoResult?

    val ytDlp = components.firstOrNull { it.componentId == OfficialComponentUpdateManager.ID_YT_DLP }
    val hasVerifiedAvailable = ytDlp != null &&
      ytDlp.updateStatus == ComponentUpdateStatus.UPDATE_AVAILABLE &&
      !ytDlp.downloadAssetUrl.isNullOrBlank() &&
      OfficialComponentUpdateManager.isValidSha256Hex(ytDlp.checksum)

    val updateStatus = when {
      updating || ytDlp?.updateStatus == ComponentUpdateStatus.UPDATING -> SimpleUpdateStatus.UPDATING
      hasVerifiedAvailable -> SimpleUpdateStatus.UPDATE_AVAILABLE
      else -> SimpleUpdateStatus.UP_TO_DATE
    }

    val active = tasks.filter { it.status.isActiveWork || it.status == DownloadStatus.PAUSED }
    val completedCount = tasks.count { it.status == DownloadStatus.COMPLETED }
    val isBusy = draft.phase == AnalyzerPhase.Analyzing || draft.phase == AnalyzerPhase.ResolvingFormats

    HomeUiState(
      urlInput = draft.url,
      clipboardUrl = draft.clipboardUrl,
      isAnalyzing = isBusy,
      analysisPhase = draft.phase,
      extractedMedia = draft.extractedMedia,
      previewMedia = previewMedia,
      errorMessage = draft.error,
      activeTasks = active,
      completedCount = completedCount,
      settings = settings,
      enqueuedEventMessage = notice,
      platformLogos = logos,
      selectedPlatformHint = platformHint,
      updates = SimpleUpdateUiState(
        status = updateStatus,
        latestVersion = if (hasVerifiedAvailable) ytDlp?.latestKnownVersion else null,
        updateSizeBytes = if (hasVerifiedAvailable) ytDlp?.updateSizeBytes else null,
        progress = if (updateStatus == SimpleUpdateStatus.UPDATING) updateProgress else UpdateProgressState(),
      ),
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = HomeUiState(),
  )

  init {
    viewModelScope.launch {
      platformLogoRepository.syncLogosIfNeeded(force = false)
    }
  }

  fun retryMissingLogosIfNeeded() {
    viewModelScope.launch {
      platformLogoRepository.syncMissingLogosIfNeeded()
    }
  }

  fun onUrlChanged(newUrl: String) {
    urlInputState.value = newUrl
    if (errorState.value != null) errorState.value = null
    if (analysisPhaseState.value == AnalyzerPhase.Failed ||
      analysisPhaseState.value == AnalyzerPhase.Pasting ||
      analysisPhaseState.value == AnalyzerPhase.Ready
    ) {
      analysisPhaseState.value = AnalyzerPhase.Idle
    }
  }

  fun onClipboardTextChecked(rawText: String?) {
    val found = Formatters.extractFirstHttpUrl(rawText)
    if (found != null && found != urlInputState.value.trim()) {
      clipboardUrlState.value = found
    } else {
      clipboardUrlState.value = null
    }
  }

  fun applyClipboardUrl() {
    val found = clipboardUrlState.value ?: return
    urlInputState.value = found
    clipboardUrlState.value = null
    errorState.value = null
    analysisPhaseState.value = AnalyzerPhase.Pasting
  }

  fun handleSharedText(sharedText: String?) {
    val found = Formatters.extractFirstHttpUrl(sharedText) ?: return
    urlInputState.value = found
    clipboardUrlState.value = null
    analysisPhaseState.value = AnalyzerPhase.Pasting
    analyzeUrl()
  }

  private var analyzeJob: kotlinx.coroutines.Job? = null

  fun clearUrl() {
    analyzeJob?.cancel()
    analyzeJob = null
    previewMediaState.value = null
    analysisPhaseState.value = AnalyzerPhase.Idle
    urlInputState.value = ""
    errorState.value = null
  }

  fun onPlatformTapped(entry: PlatformEntry) {
    selectedPlatformHintState.value = entry
  }

  fun dismissPlatformHint() {
    selectedPlatformHintState.value = null
  }

  fun analyzeUrl() {
    val candidate = urlInputState.value.trim()
    if (!Formatters.isValidHttpUrl(candidate)) {
      errorState.value = AppError(ErrorCode.INVALID_URL).userMessage(appContext)
      analysisPhaseState.value = AnalyzerPhase.Failed
      return
    }
    if (analysisPhaseState.value == AnalyzerPhase.Analyzing ||
      analysisPhaseState.value == AnalyzerPhase.ResolvingFormats
    ) {
      return
    }

    analyzeJob = viewModelScope.launch {
      analysisPhaseState.value = AnalyzerPhase.Analyzing
      errorState.value = null
      previewMediaState.value = null
      // One cheap metadata request runs alongside the extraction so the sheet can open on the
      // title and thumbnail. It is dropped as soon as the extraction lands, never delays it, and
      // never reports its own failures.
      val probeJob = launch {
        val preview = previewProbe.probe(candidate) ?: return@launch
        if (!isActive) return@launch
        previewMediaState.value = preview.toPreviewMediaInfo()
      }
      try {
        // The call below is what actually fetches the formats, so the label switches here.
        analysisPhaseState.value = AnalyzerPhase.ResolvingFormats
        val result = downloadEngine.extractMedia(candidate)
        extractedMediaState.value = result
        analysisPhaseState.value = AnalyzerPhase.Ready
      } catch (c: kotlinx.coroutines.CancellationException) {
        analysisPhaseState.value = AnalyzerPhase.Idle
        throw c
      } catch (t: Throwable) {
        val appErr = AppError.fromEngineThrowable(t)
        errorState.value = appErr.userMessage(appContext)
        analysisPhaseState.value = AnalyzerPhase.Failed
      } finally {
        probeJob.cancel()
        previewMediaState.value = null
        analyzeJob = null
      }
    }
  }

  fun dismissFormatSheet() {
    analyzeJob?.cancel()
    analyzeJob = null
    previewMediaState.value = null
    extractedMediaState.value = null
    if (analysisPhaseState.value == AnalyzerPhase.Ready) {
      analysisPhaseState.value = AnalyzerPhase.Idle
    }
  }

  fun startDownload(selection: ResolvedFormatSelection, preset: QualityPreset) {
    val media = extractedMediaState.value ?: return
    extractedMediaState.value = null
    viewModelScope.launch {
      val result = queueManager.enqueueDownload(media, selection, preset)
      if (result.isFailure) {
        val err = result.exceptionOrNull()
        val msg = if (err is AppError) err.userMessage(appContext) else err?.message
        errorState.value = msg
        analysisPhaseState.value = AnalyzerPhase.Failed
      } else {
        urlInputState.value = ""
        enqueuedNoticeState.value = media.title
        analysisPhaseState.value = AnalyzerPhase.Idle
      }
    }
  }

  fun startUpdate() = viewModelScope.launch {
    val targetId = OfficialComponentUpdateManager.ID_YT_DLP
    updatingState.value = true
    val dlRes = updateManager.downloadUpdate(targetId)
    if (dlRes.isFailure) {
      updatingState.value = false
      return@launch
    }
    val verifyRes = updateManager.verifyUpdate(targetId)
    if (verifyRes.isFailure) {
      updatingState.value = false
      return@launch
    }
    updateManager.applyUpdate(targetId)
    updatingState.value = false
  }

  fun consumeEnqueuedNotice() {
    enqueuedNoticeState.value = null
  }

  fun pauseTask(taskId: String) = queueManager.pause(taskId)
  fun resumeTask(taskId: String) = queueManager.resume(taskId)
  fun cancelTask(taskId: String) = queueManager.cancel(taskId)
  fun retryTask(taskId: String) = queueManager.retry(taskId)

  private fun PreviewMedia.toPreviewMediaInfo(): MediaInfoResult = MediaInfoResult(
    sourceUrl = sourceUrl,
    extractorKey = when (platformType) {
      PlatformType.YOUTUBE -> "YouTube"
      PlatformType.PINTEREST -> "Pinterest"
      PlatformType.GENERIC -> "Generic"
    },
    title = title,
    uploader = author,
    thumbnailUrl = thumbnailUrl,
    durationSeconds = null,
    formats = emptyList(),
  )

  class Factory(
    private val appContext: Context,
    private val downloadEngine: DownloadEngine,
    private val queueManager: DownloadQueueManager,
    private val settingsDataStore: SettingsDataStore,
    private val platformLogoRepository: PlatformLogoRepository,
    private val updateManager: ComponentUpdateManager,
    private val downloadRepository: DownloadRepository,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return HomeViewModel(
        appContext = appContext,
        downloadEngine = downloadEngine,
        queueManager = queueManager,
        settingsDataStore = settingsDataStore,
        platformLogoRepository = platformLogoRepository,
        updateManager = updateManager,
        downloadRepository = downloadRepository,
      ) as T
    }
  }
}
