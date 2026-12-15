package com.example.ui.screens.library

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.core.AppError
import com.example.data.repository.DownloadRepository
import com.example.domain.model.DownloadTaskRecord
import com.example.download.DownloadQueueManager
import com.example.media.MediaStoreSaver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibrarySort {
  NEWEST,
  OLDEST,
  NAME,
  SIZE,
}

data class LibraryUiState(
  val searchQuery: String = "",
  val sort: LibrarySort = LibrarySort.NEWEST,
  val items: List<DownloadTaskRecord> = emptyList(),
  val totalCompletedCount: Int = 0,
  val missingFileIds: Set<String> = emptySet(),
  val pendingDeviceSaveIds: Set<String> = emptySet(),
  val actionMessage: String? = null,
)

class LibraryViewModel(
  private val appContext: Context,
  private val downloadRepository: DownloadRepository,
  private val queueManager: DownloadQueueManager,
  private val mediaStoreSaver: MediaStoreSaver,
) : ViewModel() {

  private val searchQueryState = MutableStateFlow("")
  private val sortState = MutableStateFlow(LibrarySort.NEWEST)
  private val missingIdsState = MutableStateFlow<Set<String>>(emptySet())
  private val pendingSaveIdsState = MutableStateFlow<Set<String>>(emptySet())
  private val actionMessageState = MutableStateFlow<String?>(null)

  private val controlsFlow = combine(
    searchQueryState,
    sortState,
    missingIdsState,
    pendingSaveIdsState,
    actionMessageState,
  ) { query, sort, missingIds, pendingSaveIds, message ->
    LibraryControls(query, sort, missingIds, pendingSaveIds, message)
  }

  val uiState: StateFlow<LibraryUiState> = combine(
    controlsFlow,
    downloadRepository.completedTasks,
  ) { controls, completed ->
    val query = controls.query
    val filtered = if (query.isBlank()) {
      completed
    } else {
      val q = query.trim().lowercase()
      completed.filter {
        it.title.lowercase().contains(q) ||
          it.outputFileName.lowercase().contains(q) ||
          it.extractorKey.lowercase().contains(q) ||
          it.container.lowercase().contains(q)
      }
    }
    val sorted = when (controls.sort) {
      LibrarySort.NEWEST -> filtered.sortedByDescending { it.updatedAt }
      LibrarySort.OLDEST -> filtered.sortedBy { it.updatedAt }
      LibrarySort.NAME -> filtered.sortedBy { it.title.lowercase() }
      LibrarySort.SIZE -> filtered.sortedByDescending { it.estimatedTotalBytes ?: it.downloadedBytes }
    }
    val completedIds = completed.map { it.id }.toSet()
    LibraryUiState(
      searchQuery = query,
      sort = controls.sort,
      items = sorted,
      totalCompletedCount = completed.size,
      missingFileIds = controls.missingIds.intersect(completedIds),
      pendingDeviceSaveIds = controls.pendingSaveIds.intersect(completedIds),
      actionMessage = controls.message,
    )
  }.stateIn(
    scope = viewModelScope,
    started = SharingStarted.WhileSubscribed(5000),
    initialValue = LibraryUiState(),
  )

  init {
    viewModelScope.launch {
      downloadRepository.completedTasks.collect { completed ->
        refreshAvailabilityFor(completed)
      }
    }
  }

  fun setSearchQuery(query: String) {
    searchQueryState.value = query
  }

  fun setSort(sort: LibrarySort) {
    sortState.value = sort
  }

  fun refreshAvailability() {
    viewModelScope.launch {
      val completed = downloadRepository.completedTasks.first()
      refreshAvailabilityFor(completed)
    }
  }

  private suspend fun refreshAvailabilityFor(tasks: List<DownloadTaskRecord>) {
    val (missing, pendingSave) = withContext(Dispatchers.IO) {
      val missingIds = LinkedHashSet<String>()
      val pendingIds = LinkedHashSet<String>()
      for (task in tasks) {
        val uri = task.finalUri
        if (!uri.isNullOrBlank()) {
          if (!mediaStoreSaver.exists(uri)) {
            missingIds.add(task.id)
          }
        } else if (queueManager.findStagedMediaFile(task) != null) {
          pendingIds.add(task.id)
        } else {
          missingIds.add(task.id)
        }
      }
      missingIds to pendingIds
    }
    missingIdsState.value = missing
    pendingSaveIdsState.value = pendingSave
  }

  fun getPlayableUri(task: DownloadTaskRecord): String? = queueManager.getPlayableUriString(task)

  fun saveToDevice(taskId: String) {
    viewModelScope.launch {
      val result = queueManager.saveTaskToDevice(taskId)
      if (result.isSuccess) {
        actionMessageState.value = appContext.getString(R.string.task_save_to_device_success)
      } else {
        val err = result.exceptionOrNull()
        actionMessageState.value = if (err is AppError) {
          err.userMessage(appContext)
        } else {
          appContext.getString(R.string.error_storage_save_failed)
        }
      }
      refreshAvailability()
    }
  }

  fun cleanMissingEntries() {
    viewModelScope.launch {
      val missing = missingIdsState.value
      if (missing.isEmpty()) return@launch
      var removed = 0
      for (id in missing) {
        queueManager.deleteTask(id, deleteSavedFile = false)
        removed++
      }
      missingIdsState.value = emptySet()
      actionMessageState.value = appContext.getString(R.string.library_cleaned_missing_msg, removed)
    }
  }

  fun deleteTask(taskId: String, deleteSavedFile: Boolean) {
    queueManager.deleteTask(taskId, deleteSavedFile)
    actionMessageState.value = appContext.getString(R.string.library_deleted_msg)
  }

  fun consumeMessage() {
    actionMessageState.value = null
  }

  private data class LibraryControls(
    val query: String,
    val sort: LibrarySort,
    val missingIds: Set<String>,
    val pendingSaveIds: Set<String>,
    val message: String?,
  )

  class Factory(
    private val appContext: Context,
    private val downloadRepository: DownloadRepository,
    private val queueManager: DownloadQueueManager,
    private val mediaStoreSaver: MediaStoreSaver,
  ) : ViewModelProvider.Factory {
    @Suppress("UNCHECKED_CAST")
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
      return LibraryViewModel(appContext, downloadRepository, queueManager, mediaStoreSaver) as T
    }
  }
}
