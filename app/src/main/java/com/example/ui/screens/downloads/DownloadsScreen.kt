package com.example.ui.screens.downloads

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.Formatters
import com.example.domain.model.DownloadTaskRecord
import com.example.media.MediaStoreSaver
import com.example.ui.components.DeleteTaskConfirmationDialog
import com.example.ui.components.DownloadTaskCard
import com.example.ui.components.LoadersEmptyState
import com.example.ui.components.LoadersTopBar
import com.example.ui.theme.LoadersTheme
import kotlinx.coroutines.launch

@Composable
fun DownloadsScreen(
  viewModel: DownloadsViewModel,
  mediaStoreSaver: MediaStoreSaver,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current
  val coroutineScope = rememberCoroutineScope()
  var deleteCandidate by remember { mutableStateOf<DownloadTaskRecord?>(null) }
  var pendingExportTask by remember { mutableStateOf<DownloadTaskRecord?>(null) }

  val saveCopyLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.CreateDocument("*/*"),
  ) { targetUri ->
    val task = pendingExportTask
    pendingExportTask = null
    val sourceUri = task?.let { viewModel.getPlayableUri(it) }
    if (targetUri != null && !sourceUri.isNullOrBlank()) {
      coroutineScope.launch {
        val result = mediaStoreSaver.copySavedMediaToUri(sourceUri, targetUri)
        onShowMessage(
          context.getString(
            if (result.isSuccess) R.string.library_save_copy_success else R.string.library_save_copy_failed,
          ),
        )
      }
    }
  }

  DownloadsScreenContent(
    uiState = uiState,
    onSelectFilter = viewModel::setFilter,
    onPause = viewModel::pause,
    onResume = viewModel::resume,
    onRetry = viewModel::retry,
    onCancel = viewModel::cancel,
    onOpen = { task ->
      val uri = viewModel.getPlayableUri(task)
      if (uri != null && mediaStoreSaver.exists(uri)) {
        val result = mediaStoreSaver.openMedia(
          launcherContext = context,
          uriString = uri,
          containerExt = task.container,
          isAudioOnly = task.isAudioOnly,
          title = task.title,
        )
        if (result.isFailure) {
          onShowMessage(context.getString(R.string.library_no_player))
        }
      } else {
        onShowMessage(context.getString(R.string.library_file_missing))
      }
    },
    onShare = { task ->
      val uri = viewModel.getPlayableUri(task)
      if (uri != null && mediaStoreSaver.exists(uri)) {
        val result = mediaStoreSaver.shareMedia(
          launcherContext = context,
          uriString = uri,
          containerExt = task.container,
          isAudioOnly = task.isAudioOnly,
          title = task.title,
        )
        if (result.isFailure) {
          onShowMessage(context.getString(R.string.library_share_failed))
        }
      } else {
        onShowMessage(context.getString(R.string.library_file_missing))
      }
    },
    onSaveCopy = { task ->
      val uri = viewModel.getPlayableUri(task)
      if (uri != null && mediaStoreSaver.exists(uri)) {
        pendingExportTask = task
        val ext = task.container.ifBlank { if (task.isAudioOnly) "m4a" else "mp4" }
        saveCopyLauncher.launch("${Formatters.sanitizeFileName(task.title)}.$ext")
      } else {
        onShowMessage(context.getString(R.string.library_file_missing))
      }
    },
    onSaveToDevice = { task ->
      viewModel.saveToDevice(task.id) { res ->
        if (res.isSuccess) {
          onShowMessage(context.getString(R.string.task_save_to_device_success))
        } else {
          val err = res.exceptionOrNull()
          val msg = if (err is com.example.core.AppError) {
            err.userMessage(context)
          } else {
            context.getString(R.string.error_storage_save_failed)
          }
          onShowMessage(msg)
        }
      }
    },
    savedLocationForTask = { task -> mediaStoreSaver.describeSavedLocation(task.finalUri) },
    onRequestDelete = { deleteCandidate = it },
    modifier = modifier,
  )

  deleteCandidate?.let { task ->
    DeleteTaskConfirmationDialog(
      task = task,
      onDismiss = { deleteCandidate = null },
      onDeleteEntryOnly = {
        viewModel.deleteTask(task.id, deleteSavedFile = false)
        deleteCandidate = null
      },
      onDeleteWithFile = {
        viewModel.deleteTask(task.id, deleteSavedFile = true)
        deleteCandidate = null
      },
    )
  }
}

@Composable
fun DownloadsScreenContent(
  uiState: DownloadsUiState,
  onSelectFilter: (DownloadFilter) -> Unit,
  onPause: (String) -> Unit,
  onResume: (String) -> Unit,
  onRetry: (String) -> Unit,
  onCancel: (String) -> Unit,
  onOpen: (DownloadTaskRecord) -> Unit,
  onShare: (DownloadTaskRecord) -> Unit,
  onRequestDelete: (DownloadTaskRecord) -> Unit,
  modifier: Modifier = Modifier,
  onSaveCopy: ((DownloadTaskRecord) -> Unit)? = null,
  savedLocationForTask: (DownloadTaskRecord) -> String? = { null },
  onSaveToDevice: ((DownloadTaskRecord) -> Unit)? = null,
) {
  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    LoadersTopBar(title = stringResource(R.string.downloads_title))

    Column(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize(),
    ) {
      val filters = listOf(
        DownloadFilter.ALL to R.string.downloads_filter_all,
        DownloadFilter.ACTIVE to R.string.downloads_filter_active,
        DownloadFilter.COMPLETED to R.string.downloads_filter_completed,
        DownloadFilter.FAILED to R.string.downloads_filter_failed,
      )
      Row(
        modifier = Modifier
          .fillMaxWidth()
          .horizontalScroll(rememberScrollState())
          .padding(horizontal = 16.dp, vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
      ) {
        val chipColors = FilterChipDefaults.filterChipColors(
          selectedContainerColor = MaterialTheme.colorScheme.secondary,
          selectedLabelColor = MaterialTheme.colorScheme.onSecondary,
        )
        filters.forEach { (filter, labelRes) ->
          FilterChip(
            selected = uiState.filter == filter,
            onClick = { onSelectFilter(filter) },
            shape = RoundedCornerShape(50),
            colors = chipColors,
            label = {
              Text(
                text = stringResource(labelRes),
                fontWeight = if (uiState.filter == filter) FontWeight.SemiBold else FontWeight.Medium,
              )
            },
            modifier = Modifier
              .heightIn(min = 48.dp)
              .testTag("filter_${filter.name.lowercase()}"),
          )
        }
      }

      if (uiState.tasks.isEmpty()) {
        LoadersEmptyState(
          icon = Icons.Default.Downloading,
          title = stringResource(R.string.downloads_empty_title),
          body = stringResource(R.string.downloads_empty_body),
          modifier = Modifier.padding(16.dp),
        )
      } else {
        val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
        LazyColumn(
          modifier = Modifier.fillMaxSize(),
          contentPadding = PaddingValues(
            start = 16.dp,
            top = 8.dp,
            end = 16.dp,
            bottom = 16.dp + navBarBottom,
          ),
          verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
          items(uiState.tasks, key = { it.id }) { task ->
            val savedLocation = remember(task.finalUri) { savedLocationForTask(task) }
            DownloadTaskCard(
              task = task,
              onPause = onPause,
              onResume = onResume,
              onRetry = onRetry,
              onCancel = onCancel,
              onOpen = onOpen,
              onShare = onShare,
              onRequestDelete = onRequestDelete,
              savedLocationText = savedLocation,
              onSaveCopy = onSaveCopy,
              hasPendingLocalFile = task.id in uiState.stagedLocalTaskIds,
              onSaveToDevice = onSaveToDevice,
              modifier = Modifier.animateItem(),
            )
          }
        }
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun DownloadsScreenPreview() {
  LoadersTheme {
    DownloadsScreenContent(
      uiState = DownloadsUiState(),
      onSelectFilter = {},
      onPause = {},
      onResume = {},
      onRetry = {},
      onCancel = {},
      onOpen = {},
      onShare = {},
      onRequestDelete = {},
    )
  }
}
