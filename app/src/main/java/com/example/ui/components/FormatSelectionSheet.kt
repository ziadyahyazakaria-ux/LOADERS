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
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MergeType
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.example.R
import com.example.core.Formatters
import com.example.domain.format.FormatSelectionRules
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import com.example.ui.theme.LoadersTheme
import com.example.ui.theme.LocalIsDarkTheme
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FormatSelectionSheet(
  mediaInfo: MediaInfoResult,
  defaultPreset: QualityPreset,
  preferredContainer: ContainerPreference,
  saveDestinationLabel: String,
  onDismiss: () -> Unit,
  onStartDownload: (ResolvedFormatSelection, QualityPreset) -> Unit,
  defaultAudioFormat: AudioOutputFormat = AudioOutputFormat.M4A,
  isPreviewOnly: Boolean = false,
) {
  val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
  ModalBottomSheet(
    onDismissRequest = onDismiss,
    sheetState = sheetState,
    shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
    containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
  ) {
    FormatSelectionSheetContent(
      mediaInfo = mediaInfo,
      defaultPreset = defaultPreset,
      preferredContainer = preferredContainer,
      saveDestinationLabel = saveDestinationLabel,
      onDismiss = onDismiss,
      onStartDownload = onStartDownload,
      defaultAudioFormat = defaultAudioFormat,
      isPreviewOnly = isPreviewOnly,
    )
  }
}

@Composable
fun FormatSelectionSheetContent(
  mediaInfo: MediaInfoResult,
  defaultPreset: QualityPreset,
  preferredContainer: ContainerPreference,
  saveDestinationLabel: String,
  onDismiss: () -> Unit,
  onStartDownload: (ResolvedFormatSelection, QualityPreset) -> Unit,
  defaultAudioFormat: AudioOutputFormat = AudioOutputFormat.M4A,
  isPreviewOnly: Boolean = false,
) {
  val context = LocalContext.current
  val reduceMotion = rememberReduceMotion()
  val isDark = LocalIsDarkTheme.current
  val hasAudioSources = remember(mediaInfo) { FormatSelectionRules.hasAnyAudioSource(mediaInfo) }
  val hasVideoStreams = remember(mediaInfo) { FormatSelectionRules.hasVideoFormats(mediaInfo) }

  var selectedPreset by remember(mediaInfo.sourceUrl, defaultPreset, mediaInfo.formats.isNotEmpty()) {
    mutableStateOf(
      when {
        defaultPreset == QualityPreset.MANUAL -> QualityPreset.BEST_AVAILABLE
        defaultPreset == QualityPreset.AUDIO_ONLY && !hasAudioSources && hasVideoStreams -> QualityPreset.BEST_AVAILABLE
        !hasVideoStreams && hasAudioSources -> QualityPreset.AUDIO_ONLY
        else -> defaultPreset
      },
    )
  }
  var selectedManualFormat by remember(mediaInfo.sourceUrl) {
    mutableStateOf<MediaFormatItem?>(null)
  }
  var selectedAudioFormat by remember(mediaInfo.sourceUrl, defaultAudioFormat) {
    mutableStateOf(defaultAudioFormat)
  }
  var includeAudioWithVideo by remember(mediaInfo.sourceUrl) {
    mutableStateOf(true)
  }

  val isAudioMode = selectedPreset == QualityPreset.AUDIO_ONLY ||
    (selectedPreset == QualityPreset.MANUAL && selectedManualFormat?.kind == FormatKind.AUDIO_ONLY)

  val resolvedSelection = remember(
    mediaInfo,
    selectedPreset,
    selectedManualFormat,
    preferredContainer,
    selectedAudioFormat,
    includeAudioWithVideo,
  ) {
    val manual = selectedManualFormat
    if (selectedPreset == QualityPreset.MANUAL && manual != null) {
      FormatSelectionRules.resolveManualOrNull(
        mediaInfo = mediaInfo,
        chosen = manual,
        preferredContainer = preferredContainer,
        audioOutputFormat = selectedAudioFormat,
        includeAudioWithVideo = includeAudioWithVideo,
      )
    } else {
      FormatSelectionRules.resolvePreset(
        mediaInfo = mediaInfo,
        preset = selectedPreset,
        preferredContainer = preferredContainer,
        audioOutputFormat = selectedAudioFormat,
        includeAudioWithVideo = includeAudioWithVideo,
      )
    }
  }

  val showNoAudioWarning = mediaInfo.formats.isNotEmpty() &&
    !isAudioMode &&
    includeAudioWithVideo &&
    (!hasAudioSources || resolvedSelection == null)

  val chipColors = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.secondary,
    selectedLabelColor = MaterialTheme.colorScheme.onSecondary,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onSecondary,
  )

  Column(
    modifier = Modifier
      .fillMaxWidth()
      .padding(horizontal = 20.dp)
      .padding(bottom = 24.dp),
  ) {
    LazyColumn(
      modifier = Modifier
        .fillMaxWidth()
        .weight(1f, fill = false)
        .testTag("format_sheet_list"),
      contentPadding = PaddingValues(bottom = 8.dp),
      verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      item {
        Text(
          text = stringResource(R.string.format_sheet_title),
          style = MaterialTheme.typography.titleLarge,
          fontWeight = FontWeight.Bold,
          color = MaterialTheme.colorScheme.onSurface,
        )
        Spacer(modifier = Modifier.height(10.dp))

        // Extracted metadata header
        Surface(
          color = MaterialTheme.colorScheme.surfaceContainerHigh,
          shape = MaterialTheme.shapes.medium,
          border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Row(
            modifier = Modifier.padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            if (!mediaInfo.thumbnailUrl.isNullOrBlank()) {
              AsyncImage(
                model = mediaInfo.thumbnailUrl,
                contentDescription = mediaInfo.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                  .size(width = 88.dp, height = 56.dp)
                  .clip(MaterialTheme.shapes.small),
              )
            }
            Column(modifier = Modifier.weight(1f)) {
              Text(
                text = mediaInfo.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
              )
              Spacer(modifier = Modifier.height(4.dp))
              val uploader = mediaInfo.uploader ?: stringResource(R.string.format_channel_unknown)
              val duration = mediaInfo.durationSeconds?.let { Formatters.formatDurationSeconds(it) }
                ?.takeIf { it.isNotBlank() }
                ?: stringResource(R.string.format_duration_unknown)
              val platform = friendlyPlatformDisplayName(mediaInfo.extractorKey)
              Text(
                text = listOfNotNull(uploader, duration, platform).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
              )
            }
          }
        }
      }

      if (mediaInfo.formats.isEmpty()) {
        item {
          if (isPreviewOnly) {
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp)
                .testTag("format_sheet_pending"),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              CircularProgressIndicator(
                modifier = Modifier.size(18.dp),
                strokeWidth = 2.2.dp,
              )
              Text(
                text = stringResource(R.string.phase_fetching_formats),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          } else {
            LoadersErrorState(message = stringResource(R.string.format_no_formats))
          }
        }
      } else {
        // Two-mode expressive toggle: Video vs Audio only
        item {
          Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
          ) {
            FilterChip(
              selected = !isAudioMode,
              onClick = {
                if (isAudioMode) {
                  selectedPreset = if (defaultPreset == QualityPreset.BEST_MP4) {
                    QualityPreset.BEST_MP4
                  } else {
                    QualityPreset.BEST_AVAILABLE
                  }
                  selectedManualFormat = null
                }
              },
              enabled = hasVideoStreams,
              shape = RoundedCornerShape(50),
              colors = chipColors,
              leadingIcon = {
                Icon(Icons.Default.Videocam, contentDescription = null, modifier = Modifier.size(18.dp))
              },
              label = { Text(stringResource(R.string.format_mode_video)) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("format_mode_video"),
            )
            FilterChip(
              selected = isAudioMode,
              onClick = {
                selectedPreset = QualityPreset.AUDIO_ONLY
                selectedManualFormat = null
              },
              enabled = hasAudioSources,
              shape = RoundedCornerShape(50),
              colors = chipColors,
              leadingIcon = {
                Icon(Icons.Default.MusicNote, contentDescription = null, modifier = Modifier.size(18.dp))
              },
              label = { Text(stringResource(R.string.format_mode_audio)) },
              modifier = Modifier
                .weight(1f)
                .heightIn(min = 48.dp)
                .testTag("format_mode_audio"),
            )
          }
        }

        // Audio format choice chips vs Include Audio switch with smooth AnimatedContent
        item {
          AnimatedContent(
            targetState = isAudioMode,
            transitionSpec = {
              if (reduceMotion) {
                fadeIn(tween(0)) togetherWith fadeOut(tween(0))
              } else {
                (fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically()) togetherWith
                  (fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically())
              }
            },
            label = "audioModeOptions",
          ) { audioMode ->
            if (audioMode) {
              Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = stringResource(R.string.format_audio_output_label),
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f),
                  )
                  FilterChip(
                    selected = selectedAudioFormat == AudioOutputFormat.MP3,
                    onClick = { selectedAudioFormat = AudioOutputFormat.MP3 },
                    shape = RoundedCornerShape(50),
                    colors = chipColors,
                    label = { Text(stringResource(R.string.audio_format_mp3)) },
                    modifier = Modifier
                      .heightIn(min = 48.dp)
                      .testTag("audio_format_chip_mp3"),
                  )
                  FilterChip(
                    selected = selectedAudioFormat == AudioOutputFormat.M4A,
                    onClick = { selectedAudioFormat = AudioOutputFormat.M4A },
                    shape = RoundedCornerShape(50),
                    colors = chipColors,
                    label = { Text(stringResource(R.string.audio_format_m4a)) },
                    modifier = Modifier
                      .heightIn(min = 48.dp)
                      .testTag("audio_format_chip_m4a"),
                  )
                }
              }
            } else {
              Surface(
                shape = MaterialTheme.shapes.medium,
                color = MaterialTheme.colorScheme.surfaceContainerLowest,
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
                modifier = Modifier.fillMaxWidth(),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  Text(
                    text = stringResource(R.string.format_include_audio_label),
                    style = MaterialTheme.typography.bodyMedium,
                    modifier = Modifier.weight(1f),
                  )
                  Switch(
                    checked = includeAudioWithVideo,
                    onCheckedChange = { includeAudioWithVideo = it },
                    modifier = Modifier.testTag("include_audio_switch"),
                  )
                }
              }
            }
          }
        }

        item {
          AnimatedVisibility(
            visible = showNoAudioWarning,
            enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
            exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
          ) {
            Surface(
              color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.86f),
              shape = MaterialTheme.shapes.medium,
              modifier = Modifier
                .fillMaxWidth()
                .testTag("format_no_audio_warning_banner"),
            ) {
              Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
              ) {
                Icon(
                  imageVector = Icons.Default.WarningAmber,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.size(18.dp),
                )
                Text(
                  text = stringResource(R.string.format_no_audio_warning),
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onErrorContainer,
                  modifier = Modifier.weight(1f),
                )
              }
            }
          }
        }

        item {
          val presets = listOf(
            QualityPreset.BEST_AVAILABLE to R.string.format_preset_best,
            QualityPreset.BEST_MP4 to R.string.format_preset_best_mp4,
            QualityPreset.AUDIO_ONLY to R.string.format_preset_audio,
          )
          Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.forEach { (preset, labelRes) ->
              val isSelected = selectedPreset == preset
              val label = when {
                preset == QualityPreset.BEST_AVAILABLE && !includeAudioWithVideo ->
                  stringResource(R.string.format_video_only_silent_mode)
                preset == QualityPreset.AUDIO_ONLY ->
                  "${stringResource(labelRes)} (${selectedAudioFormat.name})"
                else -> stringResource(labelRes)
              }
              Surface(
                shape = MaterialTheme.shapes.small,
                color = if (isSelected) {
                  MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
                } else {
                  MaterialTheme.colorScheme.surfaceContainerLowest
                },
                border = BorderStroke(
                  width = if (isSelected) 1.5.dp else 1.dp,
                  color = if (isSelected) {
                    MaterialTheme.colorScheme.secondary
                  } else {
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.6f)
                  },
                ),
                modifier = Modifier
                  .fillMaxWidth()
                  .clickable {
                    selectedPreset = preset
                    selectedManualFormat = null
                  }
                  .testTag("preset_${preset.name.lowercase(Locale.US)}"),
              ) {
                Row(
                  modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                  RadioButton(
                    selected = isSelected,
                    onClick = {
                      selectedPreset = preset
                      selectedManualFormat = null
                    },
                  )
                  Text(
                    text = label,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                  )
                  if (isSelected) {
                    Icon(
                      imageVector = Icons.Default.Check,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }
              }
            }
          }
        }

        item {
          HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))
          Text(
            text = stringResource(R.string.format_manual_header),
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }

        items(mediaInfo.formats, key = { "${it.formatId}_${it.ext}_${it.kind}" }) { item ->
          val isSelected = selectedPreset == QualityPreset.MANUAL && selectedManualFormat == item
          FormatOptionRow(
            item = item,
            selected = isSelected,
            includeAudioWithVideo = includeAudioWithVideo,
            sizeText = item.estimatedBytes?.let { Formatters.formatBytes(context, it) }
              ?: stringResource(R.string.format_size_unknown),
            onClick = {
              selectedPreset = QualityPreset.MANUAL
              selectedManualFormat = item
            },
          )
        }
      }
    }

    Spacer(modifier = Modifier.height(8.dp))
    Text(
      text = stringResource(R.string.format_save_to_label, saveDestinationLabel),
      style = MaterialTheme.typography.bodySmall,
      color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
    Spacer(modifier = Modifier.height(10.dp))

    Row(
      modifier = Modifier.fillMaxWidth(),
      horizontalArrangement = Arrangement.spacedBy(12.dp),
      verticalAlignment = Alignment.CenterVertically,
    ) {
      TextButton(
        onClick = onDismiss,
        modifier = Modifier
          .heightIn(min = 48.dp)
          .testTag("format_cancel_button"),
      ) {
        Text(stringResource(R.string.format_close))
      }
      Spacer(modifier = Modifier.weight(1f))
      if (mediaInfo.formats.isNotEmpty()) {
        val interactionSource = remember { MutableInteractionSource() }
        Button(
          enabled = resolvedSelection != null,
          interactionSource = interactionSource,
          onClick = {
            resolvedSelection?.let { onStartDownload(it, selectedPreset) }
          },
          shape = RoundedCornerShape(50),
          contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
          colors = ButtonDefaults.buttonColors(
            containerColor = if (isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary,
            contentColor = if (isDark) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondary,
          ),
          modifier = Modifier
            .heightIn(min = 50.dp)
            .expressivePressFeedback(interactionSource, enabled = resolvedSelection != null, reduceMotion = reduceMotion)
            .testTag("start_download_button"),
        ) {
          Icon(
            imageVector = Icons.Default.Download,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
          )
          Spacer(modifier = Modifier.width(8.dp))
          Text(
            text = resolvedSelection?.let {
              "${stringResource(R.string.format_download_action)} (${it.qualityLabel})"
            } ?: stringResource(R.string.format_download_action),
            fontWeight = FontWeight.SemiBold,
          )
        }
      }
    }
  }
}

@Composable
private fun FormatOptionRow(
  item: MediaFormatItem,
  selected: Boolean,
  includeAudioWithVideo: Boolean,
  sizeText: String,
  onClick: () -> Unit,
) {
  val kindLabel = when (item.kind) {
    FormatKind.VIDEO_WITH_AUDIO -> stringResource(R.string.format_type_muxed)
    FormatKind.VIDEO_ONLY -> if (includeAudioWithVideo) {
      stringResource(R.string.format_type_video_only)
    } else {
      stringResource(R.string.format_type_video_silent)
    }
    FormatKind.AUDIO_ONLY -> stringResource(R.string.format_type_audio_only)
  }
  val icon = when (item.kind) {
    FormatKind.VIDEO_WITH_AUDIO -> Icons.Default.HighQuality
    FormatKind.VIDEO_ONLY -> Icons.Default.VideoFile
    FormatKind.AUDIO_ONLY -> Icons.Default.AudioFile
  }

  Surface(
    shape = MaterialTheme.shapes.small,
    color = if (selected) {
      MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.65f)
    } else {
      MaterialTheme.colorScheme.surfaceContainerLowest
    },
    border = if (selected) BorderStroke(1.5.dp, MaterialTheme.colorScheme.secondary) else null,
    modifier = Modifier
      .fillMaxWidth()
      .clickable(onClick = onClick)
      .testTag("format_row_${item.formatId}"),
  ) {
    Row(
      modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
      verticalAlignment = Alignment.CenterVertically,
      horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
      Icon(
        imageVector = icon,
        contentDescription = null,
        tint = if (selected) MaterialTheme.colorScheme.onSecondaryContainer else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.size(20.dp),
      )
      Column(modifier = Modifier.weight(1f)) {
        Row(
          verticalAlignment = Alignment.CenterVertically,
          horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
          Text(
            text = item.resolutionLabel,
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.onSurface,
          )
          if (item.fps != null && item.fps > 0) {
            Text(
              text = stringResource(R.string.format_fps_suffix, item.fps),
              style = MaterialTheme.typography.labelSmall,
              color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
          }
          Text(
            text = item.ext.uppercase(Locale.US),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            fontWeight = FontWeight.SemiBold,
          )
          if (item.kind == FormatKind.VIDEO_ONLY && includeAudioWithVideo) {
            Icon(
              imageVector = Icons.AutoMirrored.Filled.MergeType,
              contentDescription = null,
              modifier = Modifier.size(14.dp),
              tint = MaterialTheme.colorScheme.tertiary,
            )
          }
        }
        val codecs = listOfNotNull(item.vcodec, item.acodec).joinToString(" / ")
        Text(
          text = listOfNotNull(kindLabel, codecs.takeIf { it.isNotBlank() }, sizeText).joinToString(" · "),
          style = MaterialTheme.typography.bodySmall,
          color = MaterialTheme.colorScheme.onSurfaceVariant,
          maxLines = 1,
          overflow = TextOverflow.Ellipsis,
        )
      }
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun FormatSelectionSheetPreview() {
  LoadersTheme {
    FormatSelectionSheetContent(
      mediaInfo = MediaInfoResult(
        sourceUrl = "https://example.org/video/1",
        extractorKey = "youtube",
        title = "Sample Documentary Clip",
        uploader = "Archive Channel",
        thumbnailUrl = null,
        durationSeconds = 245,
        formats = listOf(
          MediaFormatItem("137", "mp4", "1080p", 1080, 1920, 60, "avc1", null, 4500.0, 120_000_000L, FormatKind.VIDEO_ONLY, "1080p60"),
          MediaFormatItem("22", "mp4", "720p", 720, 1280, 30, "avc1", "mp4a", 1500.0, 48_000_000L, FormatKind.VIDEO_WITH_AUDIO, "720p"),
          MediaFormatItem("140", "m4a", "Audio", null, null, null, null, "mp4a", 128.0, 4_200_000L, FormatKind.AUDIO_ONLY, "medium"),
        ),
      ),
      defaultPreset = QualityPreset.BEST_AVAILABLE,
      preferredContainer = ContainerPreference.AUTO,
      saveDestinationLabel = "Downloads/LOADERS",
      onDismiss = {},
      onStartDownload = { _, _ -> },
    )
  }
}
