package com.example.ui.screens.home

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.FolderCopy
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SystemUpdate
import com.example.ui.screens.settings.SimpleUpdateStatus
import com.example.ui.screens.settings.SimpleUpdateUiState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.model.PlatformEntry
import com.example.domain.model.QualityPreset
import com.example.domain.model.SaveLocationMode
import com.example.ui.components.AnalyzerPhase
import com.example.ui.components.DownloadTaskCard
import com.example.ui.components.FormatSelectionSheet
import com.example.ui.components.LoadersEmptyState
import com.example.ui.components.LoadersErrorState
import com.example.ui.components.LoadersExpressiveProgressBar
import com.example.ui.components.LoadersLinkInput
import com.example.ui.components.LoadersMotionSpecs
import com.example.ui.components.LoadersPrimaryButton
import com.example.ui.components.LoadersSectionHeader
import com.example.ui.components.LoadersWordmark
import com.example.ui.components.PlatformLogoStrip
import com.example.ui.components.expressivePressFeedback
import com.example.ui.components.rememberReduceMotion
import com.example.ui.theme.LoadersTheme
import com.example.ui.theme.LocalIsDarkTheme

@Composable
fun HomeScreen(
  viewModel: HomeViewModel,
  onNavigateToDownloads: () -> Unit,
  onNavigateToLibrary: () -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  var pendingDownload by remember { mutableStateOf<Pair<ResolvedFormatSelection, QualityPreset>?>(null) }

  val notifPermissionLauncher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission(),
  ) {
    pendingDownload?.let { (selection, preset) ->
      viewModel.startDownload(selection, preset)
      pendingDownload = null
    }
  }

  LifecycleResumeEffect(Unit) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
    val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
    viewModel.onClipboardTextChecked(clipText)
    viewModel.retryMissingLogosIfNeeded()
    onPauseOrDispose {}
  }

  val saveDestinationLabel = when (uiState.settings.saveLocationMode) {
    SaveLocationMode.DOWNLOADS -> stringResource(R.string.save_loc_downloads)
    SaveLocationMode.MOVIES -> stringResource(R.string.save_loc_movies)
    SaveLocationMode.CUSTOM_SAF -> uiState.settings.customSafDisplayName
      ?: stringResource(R.string.save_loc_custom)
  }

  HomeScreenContent(
    uiState = uiState,
    onUrlChanged = viewModel::onUrlChanged,
    onPasteFromClipboard = {
      val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
      val clipText = cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()
      if (!clipText.isNullOrBlank()) {
        viewModel.onClipboardTextChecked(clipText)
        viewModel.applyClipboardUrl()
      }
    },
    onApplyDetectedClipboard = viewModel::applyClipboardUrl,
    onClearUrl = viewModel::clearUrl,
    onAnalyze = viewModel::analyzeUrl,
    onPlatformTap = viewModel::onPlatformTapped,
    onDismissPlatformHint = viewModel::dismissPlatformHint,
    onNavigateToDownloads = onNavigateToDownloads,
    onNavigateToLibrary = onNavigateToLibrary,
    onPauseTask = viewModel::pauseTask,
    onResumeTask = viewModel::resumeTask,
    onCancelTask = viewModel::cancelTask,
    onRetryTask = viewModel::retryTask,
    onStartUpdate = viewModel::startUpdate,
    modifier = modifier,
  )

  val sheetMedia = uiState.extractedMedia ?: uiState.previewMedia
  sheetMedia?.let { mediaInfo ->
    FormatSelectionSheet(
      mediaInfo = mediaInfo,
      defaultPreset = uiState.settings.defaultQualityPreset,
      preferredContainer = uiState.settings.preferredContainer,
      saveDestinationLabel = saveDestinationLabel,
      onDismiss = viewModel::dismissFormatSheet,
      onStartDownload = { selection, preset ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
          uiState.settings.notificationsEnabled &&
          ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
          PackageManager.PERMISSION_GRANTED
        ) {
          pendingDownload = selection to preset
          notifPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
          viewModel.startDownload(selection, preset)
        }
      },
      defaultAudioFormat = uiState.settings.audioOutputFormat,
      isPreviewOnly = uiState.extractedMedia == null,
    )
  }
}

@Composable
fun HomeScreenContent(
  uiState: HomeUiState,
  onUrlChanged: (String) -> Unit,
  onPasteFromClipboard: () -> Unit,
  onApplyDetectedClipboard: () -> Unit,
  onClearUrl: () -> Unit,
  onAnalyze: () -> Unit,
  onPlatformTap: (PlatformEntry) -> Unit,
  onDismissPlatformHint: () -> Unit,
  onNavigateToDownloads: () -> Unit,
  onNavigateToLibrary: () -> Unit,
  onPauseTask: (String) -> Unit,
  onResumeTask: (String) -> Unit,
  onCancelTask: (String) -> Unit,
  onRetryTask: (String) -> Unit,
  onStartUpdate: () -> Unit = {},
  modifier: Modifier = Modifier,
) {
  val reduceMotion = rememberReduceMotion()
  val isDark = LocalIsDarkTheme.current

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    HomeTopHeader(
      updates = uiState.updates,
      onStartUpdate = onStartUpdate,
    )

    LazyColumn(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize(),
      contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Horizontal platform compatibility strip (Monochrome + Black/Yellow expressive styling)
      item {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
          PlatformLogoStrip(
            items = uiState.platformLogos,
            onPlatformTap = onPlatformTap,
          )

          AnimatedVisibility(
            visible = uiState.selectedPlatformHint != null,
            enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
            exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
          ) {
            uiState.selectedPlatformHint?.let { entry ->
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("platform_tap_hint_banner"),
              ) {
                Row(
                  modifier = Modifier.padding(start = 14.dp, end = 6.dp, top = 8.dp, bottom = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Text(
                    text = stringResource(R.string.platform_strip_tap_hint, entry.displayName),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                  )
                  IconButton(
                    onClick = onDismissPlatformHint,
                    modifier = Modifier.size(48.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Default.Close,
                      contentDescription = stringResource(R.string.format_close),
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.size(18.dp),
                    )
                  }
                }
              }
            }
          }
        }
      }

      // Expressive URL analysis hero card
      item {
        Surface(
          shape = MaterialTheme.shapes.large,
          color = MaterialTheme.colorScheme.surfaceContainerLow,
          border = BorderStroke(
            width = 1.dp,
            color = if (uiState.errorMessage != null) {
              MaterialTheme.colorScheme.error.copy(alpha = 0.6f)
            } else {
              MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f)
            },
          ),
          modifier = Modifier.fillMaxWidth(),
        ) {
          Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            LoadersLinkInput(
              value = uiState.urlInput,
              onValueChange = onUrlChanged,
              onClear = onClearUrl,
              onSubmit = onAnalyze,
              errorMessage = uiState.errorMessage,
              isPasteHighlighted = uiState.analysisPhase == AnalyzerPhase.Pasting,
              reduceMotion = reduceMotion,
            )

            AnimatedVisibility(
              visible = uiState.errorMessage != null,
              enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
              exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
            ) {
              uiState.errorMessage?.let { msg ->
                LoadersErrorState(
                  message = msg,
                  onRetry = if (uiState.urlInput.isNotBlank()) onAnalyze else null,
                )
              }
            }

            AnimatedVisibility(
              visible = uiState.clipboardUrl != null,
              enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
              exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
            ) {
              uiState.clipboardUrl?.let { clipUrl ->
                Surface(
                  color = MaterialTheme.colorScheme.secondaryContainer,
                  shape = MaterialTheme.shapes.small,
                  modifier = Modifier.fillMaxWidth(),
                ) {
                  Row(
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                  ) {
                    Icon(
                      imageVector = Icons.Default.ContentPaste,
                      contentDescription = null,
                      tint = MaterialTheme.colorScheme.onSecondaryContainer,
                      modifier = Modifier.size(18.dp),
                    )
                    Column(modifier = Modifier.weight(1f)) {
                      Text(
                        text = stringResource(R.string.home_clipboard_detected),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                      )
                      Text(
                        text = clipUrl,
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f),
                      )
                    }
                    TextButton(
                      onClick = onApplyDetectedClipboard,
                      modifier = Modifier.testTag("clipboard_banner_paste"),
                    ) {
                      Text(
                        text = stringResource(R.string.home_clipboard_paste_action),
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                        fontWeight = FontWeight.SemiBold,
                      )
                    }
                  }
                }
              }
            }

            // Real state-driven analysis progress line
            val effectivePhase = when {
              uiState.analysisPhase != AnalyzerPhase.Idle -> uiState.analysisPhase
              uiState.isAnalyzing -> AnalyzerPhase.Analyzing
              else -> AnalyzerPhase.Idle
            }
            val showAnalysisProgress = effectivePhase == AnalyzerPhase.Analyzing ||
              effectivePhase == AnalyzerPhase.ResolvingFormats
            AnimatedVisibility(
              visible = showAnalysisProgress,
              enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
              exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
            ) {
              Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                LoadersExpressiveProgressBar(
                  progress = null,
                  isActive = true,
                  reduceMotion = reduceMotion,
                )
                AnimatedContent(
                  targetState = effectivePhase,
                  transitionSpec = {
                    if (reduceMotion) {
                      fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                    } else {
                      fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) togetherWith
                        fadeOut(tween(LoadersMotionSpecs.DURATION_FAST))
                    }
                  },
                  label = "analysisPhaseLabel",
                ) { phase ->
                  val label = when (phase) {
                    AnalyzerPhase.ResolvingFormats -> stringResource(R.string.phase_fetching_formats)
                    AnalyzerPhase.Ready -> stringResource(R.string.phase_analysis_complete)
                    else -> stringResource(R.string.phase_checking_link)
                  }
                  Text(
                    text = label,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                  )
                }
              }
            }

            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              val pasteInteraction = remember { MutableInteractionSource() }
              FilledTonalButton(
                onClick = onPasteFromClipboard,
                interactionSource = pasteInteraction,
                shape = RoundedCornerShape(50),
                contentPadding = PaddingValues(horizontal = 18.dp, vertical = 14.dp),
                colors = ButtonDefaults.filledTonalButtonColors(
                  containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                  contentColor = MaterialTheme.colorScheme.onSurface,
                ),
                modifier = Modifier
                  .heightIn(min = 52.dp)
                  .expressivePressFeedback(pasteInteraction, reduceMotion = reduceMotion)
                  .testTag("paste_button"),
              ) {
                Icon(Icons.Default.ContentPaste, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.home_paste_button))
              }

              LoadersPrimaryButton(
                text = stringResource(R.string.home_analyze_button),
                loadingText = stringResource(R.string.home_analyzing),
                completedText = stringResource(R.string.phase_analysis_complete),
                onClick = onAnalyze,
                enabled = !uiState.isAnalyzing && uiState.urlInput.isNotBlank(),
                phase = effectivePhase,
                leadingIcon = Icons.Default.Search,
                useAccentHighlight = !isDark,
                reduceMotion = reduceMotion,
                modifier = Modifier
                  .weight(1f)
                  .testTag("analyze_button"),
              )
            }
          }
        }
      }

      // Expressive library shortcut card when saved items exist
      if (uiState.completedCount > 0) {
        item {
          Surface(
            onClick = onNavigateToLibrary,
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
              width = 1.dp,
              color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            ),
            modifier = Modifier
              .fillMaxWidth()
              .testTag("library_shortcut_card"),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 16.dp, vertical = 14.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Box(
                modifier = Modifier
                  .size(40.dp)
                  .clip(CircleShape)
                  .background(MaterialTheme.colorScheme.secondaryContainer),
                contentAlignment = Alignment.Center,
              ) {
                Icon(
                  imageVector = Icons.Default.FolderCopy,
                  contentDescription = null,
                  tint = MaterialTheme.colorScheme.onSecondaryContainer,
                  modifier = Modifier.size(20.dp),
                )
              }
              Text(
                text = stringResource(R.string.home_recent_history_shortcut, uiState.completedCount),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
              )
              Icon(
                imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface,
              )
            }
          }
        }
      }

      // Active downloads or expressive calm empty hero
      if (uiState.activeTasks.isNotEmpty()) {
        item {
          LoadersSectionHeader(
            title = stringResource(R.string.home_active_downloads_title),
            action = {
              TextButton(onClick = onNavigateToDownloads) {
                Text(stringResource(R.string.home_view_all))
              }
            },
          )
        }

        items(uiState.activeTasks, key = { it.id }) { task ->
          DownloadTaskCard(
            task = task,
            onPause = onPauseTask,
            onResume = onResumeTask,
            onRetry = onRetryTask,
            onCancel = onCancelTask,
            onOpen = {},
            onShare = {},
            onRequestDelete = {},
            modifier = Modifier.animateItem(),
          )
        }
      } else {
        item {
          LoadersEmptyState(
            icon = Icons.Default.AutoAwesome,
            title = stringResource(R.string.home_empty_title),
            body = stringResource(R.string.home_empty_body),
          )
        }
      }
    }
  }
}

@Composable
private fun HomeTopHeader(
  updates: SimpleUpdateUiState,
  onStartUpdate: () -> Unit,
  modifier: Modifier = Modifier,
) {
  Surface(
    color = MaterialTheme.colorScheme.background,
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(
      modifier = Modifier
        .fillMaxWidth()
        .statusBarsPadding(),
      horizontalAlignment = Alignment.CenterHorizontally,
    ) {
      Row(
        modifier = Modifier
          .widthIn(max = 720.dp)
          .fillMaxWidth()
          .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
      ) {
        LoadersWordmark()

        if (updates.status == SimpleUpdateStatus.UPDATE_AVAILABLE || updates.status == SimpleUpdateStatus.UPDATING) {
          val isUpdating = updates.status == SimpleUpdateStatus.UPDATING
          androidx.compose.material3.Button(
            onClick = onStartUpdate,
            enabled = !isUpdating,
            shape = RoundedCornerShape(50),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
            colors = androidx.compose.material3.ButtonDefaults.buttonColors(
              containerColor = MaterialTheme.colorScheme.secondary,
              contentColor = MaterialTheme.colorScheme.onSecondary,
            ),
            modifier = Modifier.testTag("top_bar_update_button"),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
              if (isUpdating) {
                androidx.compose.material3.CircularProgressIndicator(
                  modifier = Modifier.size(16.dp),
                  strokeWidth = 2.dp,
                  color = MaterialTheme.colorScheme.onSecondary,
                )
              } else {
                Icon(
                  imageVector = androidx.compose.material.icons.Icons.Default.SystemUpdate,
                  contentDescription = null,
                  modifier = Modifier.size(16.dp),
                )
              }
              Text(
                text = if (isUpdating) stringResource(R.string.settings_update_updating) else stringResource(R.string.settings_update_now),
                style = MaterialTheme.typography.labelMedium,
                fontWeight = androidx.compose.ui.text.font.FontWeight.Bold,
              )
            }
          }
        }
      }
      HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
    }
  }
}

@Preview(showBackground = true)
@Composable
private fun HomeScreenPreview() {
  LoadersTheme {
    HomeScreenContent(
      uiState = HomeUiState(),
      onUrlChanged = {},
      onPasteFromClipboard = {},
      onApplyDetectedClipboard = {},
      onClearUrl = {},
      onAnalyze = {},
      onPlatformTap = {},
      onDismissPlatformHint = {},
      onNavigateToDownloads = {},
      onNavigateToLibrary = {},
      onPauseTask = {},
      onResumeTask = {},
      onCancelTask = {},
      onRetryTask = {},
      onStartUpdate = {},
    )
  }
}
