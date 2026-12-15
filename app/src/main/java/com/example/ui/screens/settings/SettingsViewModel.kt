package com.example.ui.screens.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.data.repository.DownloadRepository
import com.example.data.settings.SettingsDataStore
import com.example.domain.engine.DownloadEngine
import com.example.domain.model.AppSettings
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ComponentRecord
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ContainerPreference
import com.example.domain.model.LanguagePreference
import com.example.domain.model.QualityPreset
import com.example.domain.model.SaveLocationMode
import com.example.domain.model.ThemeMode
import com.example.domain.updates.ComponentUpdateManager
import com.example.domain.updates.UpdateProgressState
import com.example.updates.ComponentUpdateWorker
import com.example.updates.OfficialComponentUpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SimpleUpdateStatus {
  UP_TO_DATE,
  UPDATE_AVAILABLE,
  CHECKING,
  UPDATING,
  UNAVAILABLE,
}

data class SimpleUpdateUiState(
  val status: SimpleUpdateStatus = SimpleUpdateStatus.UP_TO_DATE,
  val latestVersion: String? = null,
  val updateSizeBytes: Long? = null,
  val canRollback: Boolean = false,
  val autoRollbackNotice: Boolean = false,
  val progress: UpdateProgressState = UpdateProgressState(),
)

data class SettingsUiState(
  val settings: AppSettings = AppSettings(),
  val diagnosticsEntries: List<String> = emptyList(),
  val updates: SimpleUpdateUiState = SimpleUpdateUiState(),
  val actionMessage: String? = null,
)

class SettingsViewModel(
  private val appContext: Context,
  private val settingsDataStore: SettingsDataStore,
  private val updateManager: ComponentUpdateManager,
  private val downloadRepository: DownloadRepository,
  private val downloadEngine: DownloadEngine,
  private val diagnosticsLog: DiagnosticsLog,
) : ViewModel() {

  private val checkingState = MutableStateFlow(false)
  private val updatingState = MutableStateFlow(false)
  private val messageState = MutableStateFlow<String?>(null)

  val uiState: StateFlow<SettingsUiState> = combine(
    settingsDataStore.settingsFlow,
    diagnosticsLog.entries,
    updateManager.observeComponents(),
    updateManager.autoRollbackNotice,
    checkingState,
    updatingState,
    messageState,
    updateManager.updateProgress,
  ) { values ->
    val settings = values[0] as AppSettings
    @Suppress("UNCHECKED_CAST")
    val logs = values[1] as List<String>
    @Suppress("UNCHECKED_CAST")
    val components = values[2] as List<ComponentRecord>
    val autoRollback = values[3] as Boolean
    val checking = values[4] as Boolean
    val updating = values[5] as Boolean
    val msg = values[6] as String?
    val updateProgress = values[7] as UpdateProgressState

    val ytDlp = components.firstOrNull { it.componentId == OfficialComponentUpdateManager.ID_YT_DLP }
    val hasVerifiedAvailable = ytDlp != null &&
      ytDlp.updateStatus == ComponentUpdateStatus.UPDATE_AVAILABLE &&
      !ytDlp.downloadAssetUrl.isNullOrBlank() &&
      OfficialComponentUpdateManager.isValidSha256Hex(ytDlp.checksum)

    val status = when {
      updating || ytDlp?.updateStatus == ComponentUpdateStatus.UPDATING -> SimpleUpdateStatus.UPDATING
      checking || ytDlp?.updateStatus == ComponentUpdateStatus.CHECKING -> SimpleUpdateStatus.CHECKING
      hasVerifiedAvailable -> SimpleUpdateStatus.UPDATE_AVAILABLE
      ytDlp?.updateStatus == ComponentUpdateStatus.UNAVAILABLE ||
        ytDlp?.updateStatus == ComponentUpdateStatus.FAILED -> SimpleUpdateStatus.UNAVAILABLE
      else -> SimpleUpdateStatus.UP_TO_DATE
    }

    SettingsUiState(
      settings = settings,
      diagnosticsEntries = logs,
      updates = SimpleUpdateUiState(
        status = status,
        latestVersion = if (hasVerifiedAvailable) ytDlp?.latestKnownVersion else null,
        updateSizeBytes = if (hasVerifiedAvailable) ytDlp?.updateSizeBytes else null,
        canRollback = ytDlp?.canRollback == true,
        autoRollbackNotice = autoRollback,
        progress = if (status == SimpleUpdateStatus.UPDATING) updateProgress else UpdateProgressState(),
      ),
      actionMessage = msg,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = SettingsUiState(),
  )

  init {
    viewModelScope.launch {
      runCatching { updateManager.seedInitialComponentsIfNeeded() }
    }
  }

  fun setThemeMode(mode: ThemeMode) = viewModelScope.launch {
    settingsDataStore.setThemeMode(mode)
  }

  fun setLanguage(lang: LanguagePreference) = viewModelScope.launch {
    settingsDataStore.setLanguage(lang)
  }

  fun setSaveLocation(mode: SaveLocationMode, customUri: String? = null, customName: String? = null) =
    viewModelScope.launch {
      settingsDataStore.setSaveLocation(mode, customUri, customName)
    }

  fun setAutoSaveToDevice(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setAutoSaveToDevice(enabled)
  }

  fun setDefaultQuality(preset: QualityPreset) = viewModelScope.launch {
    settingsDataStore.setDefaultQuality(preset)
  }

  fun setPreferredContainer(container: ContainerPreference) = viewModelScope.launch {
    settingsDataStore.setPreferredContainer(container)
  }

  fun setAudioOutputFormat(format: AudioOutputFormat) = viewModelScope.launch {
    settingsDataStore.setAudioOutputFormat(format)
  }

  fun setWifiOnlyDownloads(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setWifiOnlyDownloads(enabled)
  }

  fun setConcurrentDownloads(count: Int) = viewModelScope.launch {
    settingsDataStore.setConcurrentDownloads(count)
  }

  fun setNotificationsEnabled(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setNotificationsEnabled(enabled)
  }

  fun setCleanupTempFiles(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setCleanupTempFiles(enabled)
  }

  fun setWifiOnlyUpdates(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setWifiOnlyUpdates(enabled)
    val current = uiState.value.settings
    ComponentUpdateWorker.schedule(appContext, current.autoCheckUpdates, enabled)
  }

  fun setAutoCheckUpdates(enabled: Boolean) = viewModelScope.launch {
    settingsDataStore.setAutoCheckUpdates(enabled)
    val current = uiState.value.settings
    ComponentUpdateWorker.schedule(appContext, enabled, current.wifiOnlyUpdates)
  }

  fun onPrimaryUpdateAction() {
    val currentStatus = uiState.value.updates.status
    if (currentStatus == SimpleUpdateStatus.CHECKING || currentStatus == SimpleUpdateStatus.UPDATING) return
    if (currentStatus == SimpleUpdateStatus.UPDATE_AVAILABLE) {
      applyAvailableUpdate()
    } else {
      checkUpdatesNow()
    }
  }

  fun checkUpdatesNow() = viewModelScope.launch {
    checkingState.value = true
    runCatching { updateManager.checkUpdates() }
    checkingState.value = false
  }

  private fun applyAvailableUpdate() = viewModelScope.launch {
    val hasActive = downloadRepository.allTasks.first().any { it.status.isActiveWork }
    if (hasActive) {
      messageState.value = appContext.getString(R.string.update_blocked_active_download)
      return@launch
    }

    updatingState.value = true
    val targetId = OfficialComponentUpdateManager.ID_YT_DLP
    val dlRes = updateManager.downloadUpdate(targetId)
    if (dlRes.isFailure) {
      updatingState.value = false
      messageState.value = formatUpdateError(dlRes.exceptionOrNull())
      return@launch
    }
    val verifyRes = updateManager.verifyUpdate(targetId)
    if (verifyRes.isFailure) {
      updatingState.value = false
      messageState.value = formatUpdateError(verifyRes.exceptionOrNull())
      return@launch
    }
    val applyRes = updateManager.applyUpdate(targetId)
    updatingState.value = false

    if (applyRes.isSuccess) {
      val updatedRecord = updateManager.getInstalledComponents()
        .firstOrNull { it.componentId == targetId }
      val ver = updatedRecord?.installedVersion ?: uiState.value.updates.latestVersion.orEmpty()
      messageState.value = appContext.getString(R.string.settings_update_success, ver)
    } else if (!uiState.value.updates.autoRollbackNotice) {
      messageState.value = formatUpdateError(applyRes.exceptionOrNull())
    }
  }

  fun confirmRollbackLastUpdate() = viewModelScope.launch {
    val hasActive = downloadRepository.allTasks.first().any { it.status.isActiveWork }
    if (hasActive) {
      messageState.value = appContext.getString(R.string.update_blocked_active_download)
      return@launch
    }

    updatingState.value = true
    val res = updateManager.rollback(OfficialComponentUpdateManager.ID_YT_DLP)
    if (res.isSuccess) {
      runCatching { downloadEngine.refreshYtDlpVersion() }
      messageState.value = appContext.getString(R.string.settings_rollback_success)
    } else {
      messageState.value = res.exceptionOrNull()?.message
        ?: appContext.getString(R.string.error_update_check_failed)
    }
    updatingState.value = false
  }

  fun dismissAutoRollbackNotice() = viewModelScope.launch {
    updateManager.consumeAutoRollbackNotice()
  }

  fun consumeMessage() {
    messageState.value = null
  }

  fun clearDiagnosticsLog() {
    diagnosticsLog.clear()
  }

  private fun formatUpdateError(err: Throwable?): String {
    if (err is AppError) return err.userMessage(appContext)
    return appContext.getString(R.string.error_update_check_failed)
  }

  class Factory(
    private val appContext: Context,
    private val settingsDataStore: SettingsDataStore,
    private val updateManager: ComponentUpdateManager,
    private val downloadRepository: DownloadRepository,
    private val downloadEngine: DownloadEngine,
    private val diagnosticsLog: DiagnosticsLog,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return SettingsViewModel(
        appContext = appContext,
        settingsDataStore = settingsDataStore,
        updateManager = updateManager,
        downloadRepository = downloadRepository,
        downloadEngine = downloadEngine,
        diagnosticsLog = diagnosticsLog,
      ) as T
    }
  }
}
