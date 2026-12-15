package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.Formatters
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.ui.theme.LoadersTheme

@Composable
fun DownloadTaskCard(
  task: DownloadTaskRecord,
  onPause: (String) -> Unit,
  onResume: (String) -> Unit,
  onRetry: (String) -> Unit,
  onCancel: (String) -> Unit,
  onOpen: (DownloadTaskRecord) -> Unit,
  onShare: (DownloadTaskRecord) -> Unit,
  onRequestDelete: (DownloadTaskRecord) -> Unit,
  modifier: Modifier = Modifier,
  isFileMissing: Boolean = false,
  savedLocationText: String? = null,
  onSaveCopy: ((DownloadTaskRecord) -> Unit)? = null,
  hasPendingLocalFile: Boolean = false,
  onSaveToDevice: ((DownloadTaskRecord) -> Unit)? = null,
) {
  val context = LocalContext.current
  val reduceMotion = rememberReduceMotion()
  val platformLabel = friendlyPlatformDisplayName(task.extractorKey)

  val borderColor = when {
    task.status == DownloadStatus.FAILED || task.status == DownloadStatus.RESUME_UNSUPPORTED ->
      MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
    task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.MERGING ->
      MaterialTheme.colorScheme.secondary.copy(alpha = 0.65f)
    else -> MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
  }

  Surface(
    modifier = modifier
      .fillMaxWidth()
      .testTag("task_card_${task.id}"),
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(width = 1.dp, color = borderColor),
  ) {
    Column(
      modifier = Modifier.padding(16.dp),
      verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
      Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
      ) {
        if (!task.thumbnailUrl.isNullOrBlank()) {
          AsyncImage(
            model = task.thumbnailUrl,
            contentDescription = task.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
              .size(width = 76.dp, height = 52.dp)
              .clip(MaterialTheme.shapes.small),
          )
        } else {
          Box(
            modifier = Modifier
              .size(width = 52.dp, height = 52.dp)
              .clip(MaterialTheme.shapes.small)
              .background(MaterialTheme.colorScheme.surfaceContainerHigh),
            contentAlignment = Alignment.Center,
          ) {
            Icon(
              imageVector = if (task.isAudioOnly) Icons.Default.AudioFile else Icons.Default.VideoFile,
              contentDescription = null,
              tint = MaterialTheme.colorScheme.onSurfaceVariant,
              modifier = Modifier.size(24.dp),
            )
          }
        }
        Column(modifier = Modifier.weight(1f)) {
          Text(
            text = task.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
          )
          Spacer(modifier = Modifier.height(6.dp))
          Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            DownloadStatusBadge(
              status = task.status,
              reduceMotion = reduceMotion,
            )
            val metaText = listOfNotNull(
              platformLabel?.takeIf { it.isNotBlank() },
              task.qualityLabel.takeIf { it.isNotBlank() },
            ).joinToString(" · ")
            if (metaText.isNotBlank()) {
              Text(
                text = metaText,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      val showProgressArea = task.status.isActiveWork || task.status == DownloadStatus.PAUSED
      AnimatedVisibility(
        visible = showProgressArea,
        enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
        exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
      ) {
        Column(
          verticalArrangement = Arrangement.spacedBy(8.dp),
          modifier = Modifier.semantics {
            liveRegion = LiveRegionMode.Polite
          },
        ) {
          val isPaused = task.status == DownloadStatus.PAUSED
          val isIndeterminatePhase = task.status == DownloadStatus.EXTRACTING ||
            task.status == DownloadStatus.QUEUED ||
            task.status == DownloadStatus.MERGING ||
            task.status == DownloadStatus.VERIFYING ||
            task.status == DownloadStatus.RETRY_WAITING

          val progressFraction = if (!isIndeterminatePhase && (task.progressPercent > 0f || isPaused)) {
            (task.progressPercent / 100f).coerceIn(0f, 1f)
          } else {
            null
          }

          LoadersExpressiveProgressBar(
            progress = progressFraction,
            isActive = task.status.isActiveWork,
            isPaused = isPaused,
            reduceMotion = reduceMotion,
            modifier = Modifier.semantics {
              contentDescription = "${task.status.name} ${task.progressPercent.toInt()}%"
            },
          )

          when (task.status) {
            DownloadStatus.MERGING -> {
              Text(
                text = stringResource(R.string.status_merging),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            DownloadStatus.VERIFYING -> {
              Text(
                text = stringResource(R.string.phase_saving),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
            else -> {
              val metrics = buildList {
                if (task.progressPercent > 0f) {
                  add("${task.progressPercent.toInt()}%")
                }
                val total = task.estimatedTotalBytes
                if (total != null && total > 0L && task.downloadedBytes > 0L) {
                  add(
                    stringResource(
                      R.string.task_progress_bytes,
                      Formatters.formatBytes(context, task.downloadedBytes),
                      Formatters.formatBytes(context, total),
                    ),
                  )
                } else if (task.downloadedBytes > 0L) {
                  add(
                    stringResource(
                      R.string.task_progress_downloaded_only,
                      Formatters.formatBytes(context, task.downloadedBytes),
                    ),
                  )
                }
                if (!isPaused) {
                  task.speedBytesPerSecond?.takeIf { it > 0L }?.let {
                    add(Formatters.formatSpeed(context, it))
                  }
                  task.etaSeconds?.takeIf { it > 0L }?.let {
                    add(stringResource(R.string.task_eta_estimate, Formatters.formatDurationSeconds(it)))
                  }
                }
              }
              if (metrics.isNotEmpty()) {
                Text(
                  text = metrics.joinToString(" · "),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
              }
            }
          }
        }
      }

      if (task.status == DownloadStatus.COMPLETED) {
        val sizeText = task.estimatedTotalBytes?.takeIf { it > 0L }
          ?.let { Formatters.formatBytes(context, it) }
        val durationText = task.durationSeconds?.takeIf { it > 0L }
          ?.let { Formatters.formatDurationSeconds(it) }
        val summary = listOfNotNull(
          sizeText,
          durationText,
          Formatters.formatTimestamp(task.updatedAt),
        ).joinToString(" · ")
        if (summary.isNotBlank()) {
          Text(
            text = summary,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
        if (!isFileMissing && !savedLocationText.isNullOrBlank()) {
          Text(
            text = stringResource(R.string.library_saved_to_device, savedLocationText),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.tertiary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
          )
        } else if (!isFileMissing && hasPendingLocalFile) {
          Text(
            text = stringResource(R.string.task_pending_device_save),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.testTag("pending_device_save_label_${task.id}"),
          )
        }
        if (isFileMissing) {
          Text(
            text = stringResource(R.string.library_file_missing_badge),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.error,
          )
        }
      }

      if (!task.lastErrorMessage.isNullOrBlank() &&
        (task.status == DownloadStatus.FAILED ||
          task.status == DownloadStatus.PAUSED ||
          task.status == DownloadStatus.RESUME_UNSUPPORTED)
      ) {
        if (task.status == DownloadStatus.PAUSED) {
          Text(
            text = task.lastErrorMessage,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        } else {
          LoadersErrorState(message = task.lastErrorMessage)
        }
      }

      // Expressive action row with AnimatedContent between action sets
      AnimatedContent(
        targetState = task.status,
        transitionSpec = {
          if (reduceMotion) {
            fadeIn(tween(0)) togetherWith fadeOut(tween(0))
          } else {
            fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) togetherWith
              fadeOut(tween(LoadersMotionSpecs.DURATION_FAST))
          }
        },
        label = "taskActions",
      ) { actionStatus ->
        Row(
          modifier = Modifier.fillMaxWidth(),
          horizontalArrangement = Arrangement.End,
          verticalAlignment = Alignment.CenterVertically,
        ) {
          when (actionStatus) {
            DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.EXTRACTING, DownloadStatus.RETRY_WAITING -> {
              IconButton(
                onClick = { onPause(task.id) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("pause_button_${task.id}"),
              ) {
                Icon(Icons.Default.Pause, contentDescription = stringResource(R.string.action_pause))
              }
              IconButton(
                onClick = { onCancel(task.id) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("cancel_button_${task.id}"),
              ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
              }
            }

            DownloadStatus.MERGING, DownloadStatus.VERIFYING -> {
              IconButton(
                onClick = { onCancel(task.id) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("cancel_button_${task.id}"),
              ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
              }
            }

            DownloadStatus.PAUSED -> {
              FilledTonalButton(
                onClick = { onResume(task.id) },
                shape = RoundedCornerShape(50),
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = MaterialTheme.colorScheme.secondary,
                  contentColor = MaterialTheme.colorScheme.onSecondary,
                ),
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .testTag("resume_button_${task.id}"),
              ) {
                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_resume))
              }
              Spacer(Modifier.width(6.dp))
              IconButton(
                onClick = { onCancel(task.id) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("cancel_button_${task.id}"),
              ) {
                Icon(Icons.Default.Close, contentDescription = stringResource(R.string.action_cancel))
              }
            }

            DownloadStatus.FAILED, DownloadStatus.CANCELLED, DownloadStatus.RESUME_UNSUPPORTED -> {
              OutlinedButton(
                onClick = { onRetry(task.id) },
                shape = RoundedCornerShape(50),
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .testTag("retry_button_${task.id}"),
              ) {
                Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(4.dp))
                Text(stringResource(R.string.action_retry))
              }
              Spacer(Modifier.width(6.dp))
              IconButton(
                onClick = { onRequestDelete(task) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("delete_button_${task.id}"),
              ) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
              }
            }

            DownloadStatus.COMPLETED -> {
              if (hasPendingLocalFile && task.finalUri.isNullOrBlank() && onSaveToDevice != null && !isFileMissing) {
                FilledTonalButton(
                  onClick = { onSaveToDevice(task) },
                  shape = RoundedCornerShape(50),
                  colors = ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.secondary,
                    contentColor = MaterialTheme.colorScheme.onSecondary,
                  ),
                  modifier = Modifier
                    .heightIn(min = 48.dp)
                    .testTag("save_to_device_button_${task.id}"),
                ) {
                  Icon(Icons.Default.SaveAlt, contentDescription = null, modifier = Modifier.size(18.dp))
                  Spacer(Modifier.width(4.dp))
                  Text(stringResource(R.string.action_save_to_device))
                }
                Spacer(Modifier.width(6.dp))
              }
              IconButton(
                onClick = { onOpen(task) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("open_button_${task.id}"),
              ) {
                Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = stringResource(R.string.action_open))
              }
              if (onSaveCopy != null && !isFileMissing) {
                IconButton(
                  onClick = { onSaveCopy(task) },
                  modifier = Modifier
                    .size(48.dp)
                    .testTag("save_copy_button_${task.id}"),
                ) {
                  Icon(Icons.Default.SaveAlt, contentDescription = stringResource(R.string.action_save_copy))
                }
              }
              IconButton(
                onClick = { onShare(task) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("share_button_${task.id}"),
              ) {
                Icon(Icons.Default.Share, contentDescription = stringResource(R.string.action_share))
              }
              IconButton(
                onClick = { onRequestDelete(task) },
                modifier = Modifier
                  .size(48.dp)
                  .testTag("delete_button_${task.id}"),
              ) {
                Icon(Icons.Default.Delete, contentDescription = stringResource(R.string.action_delete))
              }
            }

            DownloadStatus.READY -> {}
          }
        }
      }
    }
  }
}

internal fun friendlyPlatformDisplayName(extractorKey: String): String? {
  val key = extractorKey.trim().lowercase()
  return when {
    key.isBlank() || key == "generic" || "yt-dlp" in key || "provider" in key -> null
    "youtube" in key -> "YouTube"
    "pinterest" in key -> "Pinterest"
    "tiktok" in key -> "TikTok"
    "instagram" in key -> "Instagram"
    "facebook" in key -> "Facebook"
    "twitter" in key || key == "x" -> "X"
    "vimeo" in key -> "Vimeo"
    "dailymotion" in key -> "Dailymotion"
    else -> extractorKey.replaceFirstChar { it.uppercaseChar() }
  }
}

@Composable
fun DeleteTaskConfirmationDialog(
  task: DownloadTaskRecord,
  onDismiss: () -> Unit,
  onDeleteEntryOnly: () -> Unit,
  onDeleteWithFile: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(stringResource(R.string.delete_task_dialog_title)) },
    text = { Text(stringResource(R.string.delete_task_dialog_message)) },
    confirmButton = {
      if (!task.finalUri.isNullOrBlank()) {
        TextButton(
          onClick = onDeleteWithFile,
          modifier = Modifier.testTag("confirm_delete_with_file"),
        ) {
          Text(
            text = stringResource(R.string.delete_with_file),
            color = MaterialTheme.colorScheme.error,
          )
        }
      }
    },
    dismissButton = {
      Row {
        TextButton(onClick = onDismiss) {
          Text(stringResource(R.string.dialog_cancel))
        }
        TextButton(
          onClick = onDeleteEntryOnly,
          modifier = Modifier.testTag("confirm_delete_entry_only"),
        ) {
          Text(stringResource(R.string.delete_entry_only))
        }
      }
    },
  )
}

@Preview(showBackground = true)
@Composable
private fun DownloadTaskCardPreview() {
  LoadersTheme {
    DownloadTaskCard(
      task = DownloadTaskRecord(
        id = "preview-1",
        sourceUrl = "https://example.org/video",
        extractorKey = "youtube",
        title = "Field Recording Sample",
        thumbnailUrl = null,
        durationSeconds = 180,
        selectedFormatId = "137+140",
        videoFormatId = "137",
        audioFormatId = "140",
        container = "mp4",
        qualityLabel = "1080p · MP4",
        isAudioOnly = false,
        requiresMerge = true,
        outputFileName = "field_recording",
        temporaryFilePath = "",
        finalUri = null,
        status = DownloadStatus.DOWNLOADING,
        progressPercent = 48.5f,
        downloadedBytes = 24_000_000L,
        estimatedTotalBytes = 50_000_000L,
        speedBytesPerSecond = 2_400_000L,
        etaSeconds = 11L,
        supportsResume = true,
        createdAt = 1700000000000L,
        updatedAt = 1700000000000L,
        lastErrorCode = null,
        lastErrorMessage = null,
      ),
      onPause = {},
      onResume = {},
      onRetry = {},
      onCancel = {},
      onOpen = {},
      onShare = {},
      onRequestDelete = {},
      modifier = Modifier.padding(16.dp),
    )
  }
}
