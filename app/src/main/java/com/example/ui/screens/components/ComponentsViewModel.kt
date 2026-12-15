package com.example.ui.screens.components

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.core.AppError
import com.example.data.repository.DownloadRepository
import com.example.domain.engine.DownloadEngine
import com.example.domain.model.ComponentRecord
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ComponentUpdateStrategy
import com.example.domain.model.UpdateHistoryRecord
import com.example.domain.updates.ComponentUpdateManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class ComponentsUiState(
  val components: List<ComponentRecord> = emptyList(),
  val history: List<UpdateHistoryRecord> = emptyList(),
  val isChecking: Boolean = false,
  val isSyncingAll: Boolean = false,
  val neededUpdateCount: Int = 0,
  val neededDownloadBytes: Long = 0L,
  val actionMessage: String? = null,
)

class ComponentsViewModel(
  private val appContext: Context,
  private val updateManager: ComponentUpdateManager,
  private val downloadRepository: DownloadRepository,
  private val downloadEngine: DownloadEngine,
) : ViewModel() {

  private val checkingState = MutableStateFlow(false)
  private val syncingAllState = MutableStateFlow(false)
  private val messageState = MutableStateFlow<String?>(null)

  private val statusFlags = combine(checkingState, syncingAllState, messageState) { checking, syncing, msg ->
    Triple(checking, syncing, msg)
  }

  val uiState: StateFlow<ComponentsUiState> = combine(
    updateManager.observeComponents(),
    updateManager.observeHistory(),
    statusFlags,
  ) { components, history, (checking, syncing, msg) ->
    val needed = components.filter {
      it.updateStrategy == ComponentUpdateStrategy.RUNTIME_UPDATABLE &&
        it.updateStatus == ComponentUpdateStatus.UPDATE_AVAILABLE
    }
    ComponentsUiState(
      components = components,
      history = history,
      isChecking = checking,
      isSyncingAll = syncing,
      neededUpdateCount = needed.size,
      neededDownloadBytes = needed.sumOf { it.updateSizeBytes ?: 0L },
      actionMessage = msg,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = ComponentsUiState(),
  )

  init {
    viewModelScope.launch {
      updateManager.seedInitialComponentsIfNeeded()
    }
  }

  fun checkAll() {
    if (checkingState.value || syncingAllState.value) return
    viewModelScope.launch {
      checkingState.value = true
      val res = runCatching { updateManager.checkUpdates() }
      runCatching { downloadEngine.getEngineInfo() }
      checkingState.value = false
      if (res.isFailure) {
        messageState.value = formatError(res.exceptionOrNull())
      } else {
        messageState.value = appContext.getString(R.string.components_check_completed)
      }
    }
  }

  fun updateAllNeeded() {
    if (checkingState.value || syncingAllState.value) return
    viewModelScope.launch {
      val hasActive = downloadRepository.allTasks.first().any { it.status.isActiveWork }
      if (hasActive) {
        messageState.value = appContext.getString(R.string.update_blocked_active_download)
        return@launch
      }
      syncingAllState.value = true
      val res = updateManager.syncNeededUpdates()
      runCatching { downloadEngine.getEngineInfo() }
      syncingAllState.value = false
      if (res.isFailure) {
        messageState.value = formatError(res.exceptionOrNull())
      } else {
        messageState.value = appContext.getString(R.string.components_check_completed)
      }
    }
  }

  fun updateComponent(componentId: String) {
    viewModelScope.launch {
      val hasActive = downloadRepository.allTasks.first().any { it.status.isActiveWork }
      if (hasActive) {
        messageState.value = appContext.getString(R.string.update_blocked_active_download)
        return@launch
      }
      val dl = updateManager.downloadUpdate(componentId)
      if (dl.isFailure) {
        messageState.value = formatError(dl.exceptionOrNull())
        return@launch
      }
      val verify = updateManager.verifyUpdate(componentId)
      if (verify.isFailure) {
        messageState.value = formatError(verify.exceptionOrNull())
        return@launch
      }
      val apply = updateManager.applyUpdate(componentId)
      if (apply.isFailure) {
        messageState.value = formatError(apply.exceptionOrNull())
      } else {
        runCatching { downloadEngine.getEngineInfo() }
        val updated = updateManager.getInstalledComponents().firstOrNull { it.componentId == componentId }
        if (updated != null) {
          messageState.value = appContext.getString(
            R.string.components_update_success,
            updated.displayName,
            updated.installedVersion,
          )
        }
      }
    }
  }

  fun rollbackComponent(componentId: String) {
    viewModelScope.launch {
      val hasActive = downloadRepository.allTasks.first().any { it.status.isActiveWork }
      if (hasActive) {
        messageState.value = appContext.getString(R.string.update_blocked_active_download)
        return@launch
      }
      val res = updateManager.rollback(componentId)
      if (res.isFailure) {
        messageState.value = formatError(res.exceptionOrNull())
      } else {
        runCatching { downloadEngine.getEngineInfo() }
        val restored = updateManager.getInstalledComponents().firstOrNull { it.componentId == componentId }
        if (restored != null) {
          messageState.value = appContext.getString(
            R.string.components_rollback_success,
            restored.displayName,
          )
        }
      }
    }
  }

  fun consumeMessage() {
    messageState.value = null
  }

  private fun formatError(t: Throwable?): String {
    return if (t is AppError) t.userMessage(appContext)
    else t?.message ?: appContext.getString(R.string.error_update_check_failed)
  }

  class Factory(
    private val appContext: Context,
    private val updateManager: ComponentUpdateManager,
    private val downloadRepository: DownloadRepository,
    private val downloadEngine: DownloadEngine,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return ComponentsViewModel(appContext, updateManager, downloadRepository, downloadEngine) as T
    }
  }
}
