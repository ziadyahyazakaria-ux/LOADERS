package com.example.ui.screens.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.download.DownloadQueueManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class DownloadFilter {
  ALL,
  ACTIVE,
  COMPLETED,
  FAILED,
}

data class DownloadsUiState(
  val filter: DownloadFilter = DownloadFilter.ALL,
  val tasks: List<DownloadTaskRecord> = emptyList(),
  val stagedLocalTaskIds: Set<String> = emptySet(),
)

class DownloadsViewModel(
  private val queueManager: DownloadQueueManager,
) : ViewModel() {

  private val filterState = MutableStateFlow(DownloadFilter.ALL)

  val uiState: StateFlow<DownloadsUiState> = combine(
    filterState,
    queueManager.tasksFlow,
  ) { filter, allTasks ->
    val filtered = when (filter) {
      DownloadFilter.ALL -> allTasks
      DownloadFilter.ACTIVE -> allTasks.filter {
        it.status.isActiveWork || it.status == DownloadStatus.PAUSED
      }
      DownloadFilter.COMPLETED -> allTasks.filter { it.status == DownloadStatus.COMPLETED }
      DownloadFilter.FAILED -> allTasks.filter {
        it.status == DownloadStatus.FAILED ||
          it.status == DownloadStatus.CANCELLED ||
          it.status == DownloadStatus.RESUME_UNSUPPORTED
      }
    }
    val stagedIds = withContext(Dispatchers.IO) {
      filtered.filter {
        it.status == DownloadStatus.COMPLETED &&
          it.finalUri.isNullOrBlank() &&
          queueManager.findStagedMediaFile(it) != null
      }.map { it.id }.toSet()
    }
    DownloadsUiState(
      filter = filter,
      tasks = filtered,
      stagedLocalTaskIds = stagedIds,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = DownloadsUiState(),
  )

  fun setFilter(filter: DownloadFilter) {
    filterState.value = filter
  }

  fun pause(taskId: String) = queueManager.pause(taskId)
  fun resume(taskId: String) = queueManager.resume(taskId)
  fun retry(taskId: String) = queueManager.retry(taskId)
  fun cancel(taskId: String) = queueManager.cancel(taskId)
  fun deleteTask(taskId: String, deleteSavedFile: Boolean) =
    queueManager.deleteTask(taskId, deleteSavedFile)

  fun getPlayableUri(task: DownloadTaskRecord): String? = queueManager.getPlayableUriString(task)

  fun saveToDevice(taskId: String, onOutcome: (Result<String>) -> Unit = {}) {
    viewModelScope.launch {
      val res = queueManager.saveTaskToDevice(taskId)
      onOutcome(res)
    }
  }

  class Factory(
    private val queueManager: DownloadQueueManager,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return DownloadsViewModel(queueManager) as T
    }
  }
}
