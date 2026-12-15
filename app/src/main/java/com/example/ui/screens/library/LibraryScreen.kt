package com.example.ui.screens.library

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SearchOff
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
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
fun LibraryScreen(
  viewModel: LibraryViewModel,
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

  LifecycleResumeEffect(Unit) {
    viewModel.refreshAvailability()
    onPauseOrDispose {}
  }

  LaunchedEffect(uiState.actionMessage) {
    uiState.actionMessage?.let {
      onShowMessage(it)
      viewModel.consumeMessage()
    }
  }

  LibraryScreenContent(
    uiState = uiState,
    onSearchChanged = viewModel::setSearchQuery,
    onSortChanged = viewModel::setSort,
    onCleanMissing = viewModel::cleanMissingEntries,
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
        viewModel.refreshAvailability()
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
        viewModel.refreshAvailability()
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
        viewModel.refreshAvailability()
        onShowMessage(context.getString(R.string.library_file_missing))
      }
    },
    onSaveToDevice = { task -> viewModel.saveToDevice(task.id) },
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
fun LibraryScreenContent(
  uiState: LibraryUiState,
  onSearchChanged: (String) -> Unit,
  onSortChanged: (LibrarySort) -> Unit,
  onCleanMissing: () -> Unit,
  onOpen: (DownloadTaskRecord) -> Unit,
  onShare: (DownloadTaskRecord) -> Unit,
  onRequestDelete: (DownloadTaskRecord) -> Unit,
  modifier: Modifier = Modifier,
  onSaveCopy: ((DownloadTaskRecord) -> Unit)? = null,
  savedLocationForTask: (DownloadTaskRecord) -> String? = { null },
  onSaveToDevice: ((DownloadTaskRecord) -> Unit)? = null,
) {
  var sortMenuExpanded by remember { mutableStateOf(false) }
  val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    LoadersTopBar(
      title = stringResource(R.string.library_title),
      actions = {
        Box {
          IconButton(
            onClick = { sortMenuExpanded = true },
            modifier = Modifier
              .size(48.dp)
              .testTag("library_sort_button"),
          ) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.Sort,
              contentDescription = stringResource(R.string.library_sort_newest),
            )
          }
          DropdownMenu(
            expanded = sortMenuExpanded,
            onDismissRequest = { sortMenuExpanded = false },
          ) {
            val sortItems = listOf(
              LibrarySort.NEWEST to R.string.library_sort_newest,
              LibrarySort.OLDEST to R.string.library_sort_oldest,
              LibrarySort.NAME to R.string.library_sort_name,
              LibrarySort.SIZE to R.string.library_sort_size,
            )
            sortItems.forEach { (sort, labelRes) ->
              DropdownMenuItem(
                text = { Text(stringResource(labelRes)) },
                onClick = {
                  onSortChanged(sort)
                  sortMenuExpanded = false
                },
              )
            }
          }
        }
      },
    )

    Column(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize(),
    ) {
      OutlinedTextField(
        value = uiState.searchQuery,
        onValueChange = onSearchChanged,
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 10.dp)
          .testTag("library_search_input"),
        placeholder = { Text(stringResource(R.string.library_search_hint)) },
        leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
        trailingIcon = {
          if (uiState.searchQuery.isNotEmpty()) {
            IconButton(onClick = { onSearchChanged("") }) {
              Icon(Icons.Default.Clear, contentDescription = stringResource(R.string.home_clear_button))
            }
          }
        },
        singleLine = true,
        shape = RoundedCornerShape(50),
        colors = OutlinedTextFieldDefaults.colors(
          focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
          unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerLow,
          focusedBorderColor = MaterialTheme.colorScheme.secondary,
          unfocusedBorderColor = MaterialTheme.colorScheme.outlineVariant,
        ),
      )

      if (uiState.missingFileIds.isNotEmpty()) {
        Surface(
          color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.78f),
          shape = MaterialTheme.shapes.medium,
          modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        ) {
          Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            Icon(
              imageVector = Icons.Default.WarningAmber,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.size(18.dp),
            )
            Text(
              text = stringResource(R.string.library_missing_banner, uiState.missingFileIds.size),
              style = MaterialTheme.typography.bodySmall,
              color = MaterialTheme.colorScheme.onErrorContainer,
              modifier = Modifier.weight(1f),
            )
            TextButton(onClick = onCleanMissing) {
              Icon(Icons.Default.CleaningServices, contentDescription = null, modifier = Modifier.size(16.dp))
              Spacer(Modifier.width(4.dp))
              Text(stringResource(R.string.library_clean_missing))
            }
          }
        }
      }

      if (uiState.items.isEmpty()) {
        val isSearchEmpty = uiState.searchQuery.isNotBlank() && uiState.totalCompletedCount > 0
        LoadersEmptyState(
          icon = if (isSearchEmpty) Icons.Default.SearchOff else Icons.Default.FolderCopy,
          title = stringResource(
            if (isSearchEmpty) R.string.library_search_empty_title else R.string.library_empty_title,
          ),
          body = stringResource(
            if (isSearchEmpty) R.string.library_search_empty_body else R.string.library_empty_body,
          ),
          actionLabel = if (isSearchEmpty) stringResource(R.string.library_clear_search) else null,
          onAction = if (isSearchEmpty) { { onSearchChanged("") } } else null,
          modifier = Modifier.padding(16.dp),
        )
      } else {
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
          items(uiState.items, key = { it.id }) { task ->
            val savedLocation = remember(task.finalUri) { savedLocationForTask(task) }
            DownloadTaskCard(
              task = task,
              onPause = {},
              onResume = {},
              onRetry = {},
              onCancel = {},
              onOpen = onOpen,
              onShare = onShare,
              onRequestDelete = onRequestDelete,
              isFileMissing = task.id in uiState.missingFileIds,
              savedLocationText = savedLocation,
              onSaveCopy = onSaveCopy,
              hasPendingLocalFile = task.id in uiState.pendingDeviceSaveIds,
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
private fun LibraryScreenPreview() {
  LoadersTheme {
    LibraryScreenContent(
      uiState = LibraryUiState(),
      onSearchChanged = {},
      onSortChanged = {},
      onCleanMissing = {},
      onOpen = {},
      onShare = {},
      onRequestDelete = {},
    )
  }
}
