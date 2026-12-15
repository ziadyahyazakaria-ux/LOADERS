package com.example.ui.components

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.Autorenew
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Downloading
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.HourglassTop
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Verified
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.DownloadStatus
import com.example.ui.theme.LoadersTheme

@Composable
fun DownloadStatusBadge(
  status: DownloadStatus,
  modifier: Modifier = Modifier,
  reduceMotion: Boolean = rememberReduceMotion(),
) {
  AnimatedContent(
    targetState = status,
    transitionSpec = {
      if (reduceMotion) {
        fadeIn(tween(0)) togetherWith fadeOut(tween(0))
      } else {
        fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) togetherWith
          fadeOut(tween(LoadersMotionSpecs.DURATION_FAST))
      }
    },
    label = "downloadStatusBadge",
    modifier = modifier,
  ) { currentStatus ->
    val (labelRes, icon, containerColor, contentColor) = when (currentStatus) {
      DownloadStatus.QUEUED -> StatusStyle(
        R.string.status_queued,
        Icons.Default.Schedule,
        MaterialTheme.colorScheme.surfaceContainerHighest,
        MaterialTheme.colorScheme.onSurfaceVariant,
      )
      DownloadStatus.EXTRACTING -> StatusStyle(
        R.string.status_extracting,
        Icons.Default.Search,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer,
      )
      DownloadStatus.READY -> StatusStyle(
        R.string.status_ready,
        Icons.Default.CheckCircle,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer,
      )
      DownloadStatus.DOWNLOADING -> StatusStyle(
        R.string.status_downloading,
        Icons.Default.Downloading,
        MaterialTheme.colorScheme.secondary,
        MaterialTheme.colorScheme.onSecondary,
      )
      DownloadStatus.PAUSED -> StatusStyle(
        R.string.status_paused,
        Icons.Default.PauseCircle,
        MaterialTheme.colorScheme.surfaceVariant,
        MaterialTheme.colorScheme.onSurfaceVariant,
      )
      DownloadStatus.MERGING -> StatusStyle(
        R.string.status_merging,
        Icons.AutoMirrored.Filled.MergeType,
        MaterialTheme.colorScheme.primary,
        MaterialTheme.colorScheme.onPrimary,
      )
      DownloadStatus.VERIFYING -> StatusStyle(
        R.string.status_verifying,
        Icons.Default.Verified,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer,
      )
      DownloadStatus.COMPLETED -> StatusStyle(
        R.string.status_completed,
        Icons.Default.CheckCircle,
        MaterialTheme.colorScheme.tertiaryContainer,
        MaterialTheme.colorScheme.onTertiaryContainer,
      )
      DownloadStatus.FAILED -> StatusStyle(
        R.string.status_failed,
        Icons.Default.Error,
        MaterialTheme.colorScheme.errorContainer,
        MaterialTheme.colorScheme.onErrorContainer,
      )
      DownloadStatus.CANCELLED -> StatusStyle(
        R.string.status_cancelled,
        Icons.Default.Block,
        MaterialTheme.colorScheme.surfaceVariant,
        MaterialTheme.colorScheme.onSurfaceVariant,
      )
      DownloadStatus.RETRY_WAITING -> StatusStyle(
        R.string.status_retry_waiting,
        Icons.Default.HourglassTop,
        MaterialTheme.colorScheme.secondaryContainer,
        MaterialTheme.colorScheme.onSecondaryContainer,
      )
      DownloadStatus.RESUME_UNSUPPORTED -> StatusStyle(
        R.string.status_resume_unsupported,
        Icons.Default.Error,
        MaterialTheme.colorScheme.errorContainer,
        MaterialTheme.colorScheme.onErrorContainer,
      )
    }

    StatusPill(
      label = stringResource(labelRes),
      icon = icon,
      containerColor = containerColor,
      contentColor = contentColor,
      isCompletedCheck = currentStatus == DownloadStatus.COMPLETED,
      reduceMotion = reduceMotion,
    )
  }
}

@Composable
fun ComponentStatusBadge(
  status: ComponentUpdateStatus,
  modifier: Modifier = Modifier,
) {
  val (labelRes, icon, containerColor, contentColor) = when (status) {
    ComponentUpdateStatus.UP_TO_DATE -> StatusStyle(
      R.string.update_status_up_to_date,
      Icons.Default.CheckCircle,
      MaterialTheme.colorScheme.tertiaryContainer,
      MaterialTheme.colorScheme.onTertiaryContainer,
    )
    ComponentUpdateStatus.UPDATE_AVAILABLE -> StatusStyle(
      R.string.update_status_available,
      Icons.Default.SystemUpdate,
      MaterialTheme.colorScheme.secondary,
      MaterialTheme.colorScheme.onSecondary,
    )
    ComponentUpdateStatus.CHECKING -> StatusStyle(
      R.string.update_status_checking,
      Icons.Default.Autorenew,
      MaterialTheme.colorScheme.secondaryContainer,
      MaterialTheme.colorScheme.onSecondaryContainer,
    )
    ComponentUpdateStatus.UPDATING -> StatusStyle(
      R.string.update_status_updating,
      Icons.Default.Downloading,
      MaterialTheme.colorScheme.secondary,
      MaterialTheme.colorScheme.onSecondary,
    )
    ComponentUpdateStatus.FAILED -> StatusStyle(
      R.string.update_status_failed,
      Icons.Default.Error,
      MaterialTheme.colorScheme.errorContainer,
      MaterialTheme.colorScheme.onErrorContainer,
    )
    ComponentUpdateStatus.UNAVAILABLE -> StatusStyle(
      R.string.update_status_unavailable,
      Icons.Default.CloudOff,
      MaterialTheme.colorScheme.surfaceVariant,
      MaterialTheme.colorScheme.onSurfaceVariant,
    )
  }

  StatusPill(
    label = stringResource(labelRes),
    icon = icon,
    containerColor = containerColor,
    contentColor = contentColor,
  )
}

@Composable
private fun StatusPill(
  label: String,
  icon: ImageVector,
  containerColor: Color,
  contentColor: Color,
  isCompletedCheck: Boolean = false,
  reduceMotion: Boolean = false,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = containerColor,
    contentColor = contentColor,
    shape = RoundedCornerShape(50),
    modifier = modifier,
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
      if (isCompletedCheck) {
        AnimatedStateCheckmark(
          color = contentColor,
          reduceMotion = reduceMotion,
          modifier = Modifier.size(14.dp),
        )
      } else {
        Icon(
          imageVector = icon,
          contentDescription = null,
          modifier = Modifier.size(14.dp),
        )
      }
      Text(
        text = label,
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.SemiBold,
      )
    }
  }
}

private data class StatusStyle(
  val labelRes: Int,
  val icon: ImageVector,
  val containerColor: Color,
  val contentColor: Color,
)

@Preview(showBackground = true)
@Composable
private fun StatusBadgesPreview() {
  LoadersTheme {
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(16.dp)) {
      DownloadStatusBadge(DownloadStatus.DOWNLOADING)
      DownloadStatusBadge(DownloadStatus.MERGING)
      DownloadStatusBadge(DownloadStatus.COMPLETED)
    }
  }
}
