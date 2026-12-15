package com.example.ui.screens.settings

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BugReport
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.SaveAlt
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.core.Formatters
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.LanguagePreference
import com.example.domain.model.QualityPreset
import com.example.domain.model.SaveLocationMode
import com.example.domain.model.ThemeMode
import com.example.domain.updates.UpdatePhase
import com.example.ui.components.LoadersExpressiveProgressBar
import com.example.ui.components.LoadersMotionSpecs
import com.example.ui.components.LoadersSectionHeader
import com.example.ui.components.LoadersTopBar
import com.example.ui.components.rememberReduceMotion
import com.example.ui.theme.LoadersTheme
import com.example.ui.theme.LocalIsDarkTheme
import com.example.ui.theme.TechnicalMonoStyle

@Composable
fun SettingsScreen(
  viewModel: SettingsViewModel,
  onNavigateToLicenses: () -> Unit,
  onShowMessage: (String) -> Unit,
  modifier: Modifier = Modifier,
) {
  val uiState by viewModel.uiState.collectAsStateWithLifecycle()
  val context = LocalContext.current

  LaunchedEffect(uiState.actionMessage) {
    uiState.actionMessage?.let {
      onShowMessage(it)
      viewModel.consumeMessage()
    }
  }

  val safPicker = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.OpenDocumentTree(),
  ) { uri ->
    if (uri != null) {
      runCatching {
        context.contentResolver.takePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
        )
      }
      val display = uri.lastPathSegment?.substringAfterLast(':') ?: uri.toString()
      viewModel.setSaveLocation(SaveLocationMode.CUSTOM_SAF, uri.toString(), display)
    }
  }

  SettingsScreenContent(
    uiState = uiState,
    onSetTheme = viewModel::setThemeMode,
    onSetLanguage = viewModel::setLanguage,
    onSetSaveLocation = viewModel::setSaveLocation,
    onPickCustomFolder = { safPicker.launch(null) },
    onSetDefaultQuality = viewModel::setDefaultQuality,
    onSetPreferredContainer = viewModel::setPreferredContainer,
    onSetWifiOnlyDownloads = viewModel::setWifiOnlyDownloads,
    onSetConcurrentDownloads = viewModel::setConcurrentDownloads,
    onSetNotifications = viewModel::setNotificationsEnabled,
    onSetCleanupTemp = viewModel::setCleanupTempFiles,
    onSetWifiOnlyUpdates = viewModel::setWifiOnlyUpdates,
    onSetAutoCheckUpdates = viewModel::setAutoCheckUpdates,
    onPrimaryUpdateAction = viewModel::onPrimaryUpdateAction,
    onConfirmRollback = viewModel::confirmRollbackLastUpdate,
    onDismissAutoRollbackNotice = viewModel::dismissAutoRollbackNotice,
    onClearDiagnostics = {
      viewModel.clearDiagnosticsLog()
      onShowMessage(context.getString(R.string.settings_diagnostics_cleared))
    },
    onNavigateToLicenses = onNavigateToLicenses,
    onSetAudioOutputFormat = viewModel::setAudioOutputFormat,
    onSetAutoSaveToDevice = viewModel::setAutoSaveToDevice,
    modifier = modifier,
  )
}

@Composable
fun SettingsScreenContent(
  uiState: SettingsUiState,
  onSetTheme: (ThemeMode) -> Unit,
  onSetLanguage: (LanguagePreference) -> Unit,
  onSetSaveLocation: (SaveLocationMode) -> Unit,
  onPickCustomFolder: () -> Unit,
  onSetDefaultQuality: (QualityPreset) -> Unit,
  onSetPreferredContainer: (ContainerPreference) -> Unit,
  onSetWifiOnlyDownloads: (Boolean) -> Unit,
  onSetConcurrentDownloads: (Int) -> Unit,
  onSetNotifications: (Boolean) -> Unit,
  onSetCleanupTemp: (Boolean) -> Unit,
  onSetWifiOnlyUpdates: (Boolean) -> Unit,
  onSetAutoCheckUpdates: (Boolean) -> Unit,
  onPrimaryUpdateAction: () -> Unit,
  onConfirmRollback: () -> Unit,
  onDismissAutoRollbackNotice: () -> Unit,
  onClearDiagnostics: () -> Unit,
  onNavigateToLicenses: () -> Unit,
  modifier: Modifier = Modifier,
  onSetAudioOutputFormat: (AudioOutputFormat) -> Unit = {},
  onSetAutoSaveToDevice: (Boolean) -> Unit = {},
) {
  val context = LocalContext.current
  val reduceMotion = rememberReduceMotion()
  val isDark = LocalIsDarkTheme.current

  var showThemeDialog by remember { mutableStateOf(false) }
  var showLanguageDialog by remember { mutableStateOf(false) }
  var showFolderDialog by remember { mutableStateOf(false) }
  var showQualityDialog by remember { mutableStateOf(false) }
  var showContainerDialog by remember { mutableStateOf(false) }
  var showDiagnosticsDialog by remember { mutableStateOf(false) }
  var showPrivacyDialog by remember { mutableStateOf(false) }
  var showRollbackDialog by remember { mutableStateOf(false) }

  val settings = uiState.settings
  val updates = uiState.updates

  val chipColors = FilterChipDefaults.filterChipColors(
    selectedContainerColor = MaterialTheme.colorScheme.secondary,
    selectedLabelColor = MaterialTheme.colorScheme.onSecondary,
  )

  Column(
    modifier = modifier
      .fillMaxSize()
      .background(MaterialTheme.colorScheme.background),
    horizontalAlignment = Alignment.CenterHorizontally,
  ) {
    LoadersTopBar(title = stringResource(R.string.settings_title))

    val navBarBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    LazyColumn(
      modifier = Modifier
        .widthIn(max = 720.dp)
        .fillMaxSize()
        .testTag("settings_lazy_list"),
      contentPadding = PaddingValues(
        start = 16.dp,
        top = 12.dp,
        end = 16.dp,
        bottom = 24.dp + navBarBottom,
      ),
      verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
      // Appearance & Language
      item {
        LoadersSectionHeader(stringResource(R.string.settings_section_appearance))
        ExpressiveSettingsCard {
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_theme_label)) },
            supportingContent = {
              Text(
                when (settings.themeMode) {
                  ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                  ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                  ThemeMode.DARK -> stringResource(R.string.theme_dark)
                },
              )
            },
            leadingContent = { Icon(Icons.Default.DarkMode, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { showThemeDialog = true }
              .testTag("settings_theme_row"),
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_language_label)) },
            supportingContent = {
              Text(
                when (settings.language) {
                  LanguagePreference.SYSTEM -> stringResource(R.string.lang_system)
                  LanguagePreference.ARABIC -> stringResource(R.string.lang_arabic)
                  LanguagePreference.ENGLISH -> stringResource(R.string.lang_english)
                },
              )
            },
            leadingContent = { Icon(Icons.Default.Language, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { showLanguageDialog = true }
              .testTag("settings_language_row"),
          )
        }
      }

      // Downloads & Save Folder
      item {
        LoadersSectionHeader(stringResource(R.string.settings_section_downloads))
        ExpressiveSettingsCard {
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_save_folder_label)) },
            supportingContent = {
              Text(
                when (settings.saveLocationMode) {
                  SaveLocationMode.DOWNLOADS -> stringResource(R.string.save_loc_downloads)
                  SaveLocationMode.MOVIES -> stringResource(R.string.save_loc_movies)
                  SaveLocationMode.CUSTOM_SAF -> settings.customSafDisplayName
                    ?: stringResource(R.string.save_loc_custom)
                },
              )
            },
            leadingContent = { Icon(Icons.Default.Folder, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { showFolderDialog = true }
              .testTag("settings_folder_row"),
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_auto_save_label)) },
            supportingContent = { Text(stringResource(R.string.settings_auto_save_desc)) },
            leadingContent = { Icon(Icons.Default.SaveAlt, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.autoSaveToDevice,
                onCheckedChange = onSetAutoSaveToDevice,
                modifier = Modifier.testTag("settings_auto_save_switch"),
              )
            },
          )
        }
      }

      // Quality, Container & Audio Output Format
      item {
        ExpressiveSettingsCard {
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_default_quality_label)) },
            supportingContent = {
              Text(
                when (settings.defaultQualityPreset) {
                  QualityPreset.BEST_AVAILABLE, QualityPreset.MANUAL ->
                    stringResource(R.string.format_preset_best)
                  QualityPreset.BEST_MP4 -> stringResource(R.string.format_preset_best_mp4)
                  QualityPreset.AUDIO_ONLY -> stringResource(R.string.format_preset_audio)
                },
              )
            },
            leadingContent = { Icon(Icons.Default.HighQuality, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { showQualityDialog = true },
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_preferred_container_label)) },
            supportingContent = {
              Text(
                when (settings.preferredContainer) {
                  ContainerPreference.AUTO -> stringResource(R.string.container_auto)
                  ContainerPreference.MP4 -> stringResource(R.string.container_mp4)
                  ContainerPreference.WEBM -> stringResource(R.string.container_webm)
                },
              )
            },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier.clickable { showContainerDialog = true },
          )
          CardRowDivider()
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
          ) {
            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
              Icon(
                imageVector = Icons.Default.MusicNote,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
              )
              Text(
                text = stringResource(R.string.settings_audio_output_label),
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }
            Row(
              modifier = Modifier.fillMaxWidth(),
              horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
              FilterChip(
                selected = settings.audioOutputFormat == AudioOutputFormat.MP3,
                onClick = { onSetAudioOutputFormat(AudioOutputFormat.MP3) },
                shape = RoundedCornerShape(50),
                colors = chipColors,
                label = { Text(stringResource(R.string.audio_format_mp3)) },
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .testTag("settings_audio_format_mp3"),
              )
              FilterChip(
                selected = settings.audioOutputFormat == AudioOutputFormat.M4A,
                onClick = { onSetAudioOutputFormat(AudioOutputFormat.M4A) },
                shape = RoundedCornerShape(50),
                colors = chipColors,
                label = { Text(stringResource(R.string.audio_format_m4a)) },
                modifier = Modifier
                  .heightIn(min = 48.dp)
                  .testTag("settings_audio_format_m4a"),
              )
            }
          }
        }
      }

      // Network, Concurrency & Notifications
      item {
        ExpressiveSettingsCard {
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_wifi_only_downloads)) },
            supportingContent = { Text(stringResource(R.string.settings_wifi_only_downloads_desc)) },
            leadingContent = { Icon(Icons.Default.Wifi, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.wifiOnlyDownloads,
                onCheckedChange = onSetWifiOnlyDownloads,
              )
            },
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_concurrent_downloads)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                  onClick = { onSetConcurrentDownloads((settings.concurrentDownloads - 1).coerceAtLeast(1)) },
                  enabled = settings.concurrentDownloads > 1,
                ) {
                  Icon(Icons.Default.Remove, contentDescription = null)
                }
                Text(
                  text = settings.concurrentDownloads.toString(),
                  style = MaterialTheme.typography.titleMedium,
                  modifier = Modifier.padding(horizontal = 8.dp),
                )
                IconButton(
                  onClick = { onSetConcurrentDownloads((settings.concurrentDownloads + 1).coerceAtMost(4)) },
                  enabled = settings.concurrentDownloads < 4,
                ) {
                  Icon(Icons.Default.Add, contentDescription = null)
                }
              }
            },
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_notifications_enabled)) },
            supportingContent = { Text(stringResource(R.string.settings_notifications_desc)) },
            leadingContent = { Icon(Icons.Default.Notifications, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.notificationsEnabled,
                onCheckedChange = onSetNotifications,
              )
            },
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_cleanup_temp)) },
            supportingContent = { Text(stringResource(R.string.settings_cleanup_temp_desc)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.cleanupTempFiles,
                onCheckedChange = onSetCleanupTemp,
              )
            },
          )
        }
      }

      // Simplified Updates Section
      item {
        LoadersSectionHeader(stringResource(R.string.settings_section_engines))
        ExpressiveSettingsCard {
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
          ) {
            AnimatedVisibility(
              visible = updates.autoRollbackNotice,
              enter = fadeIn(tween(LoadersMotionSpecs.DURATION_FAST)) + expandVertically(),
              exit = fadeOut(tween(LoadersMotionSpecs.DURATION_FAST)) + shrinkVertically(),
            ) {
              Surface(
                color = MaterialTheme.colorScheme.secondaryContainer,
                shape = MaterialTheme.shapes.small,
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("settings_auto_rollback_notice"),
              ) {
                Row(
                  modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                  verticalAlignment = Alignment.CenterVertically,
                  horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                  Icon(
                    imageVector = Icons.Default.WarningAmber,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(18.dp),
                  )
                  Text(
                    text = stringResource(R.string.updates_auto_rollback_notice),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.weight(1f),
                  )
                  IconButton(
                    onClick = onDismissAutoRollbackNotice,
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

            val statusIcon = when (updates.status) {
              SimpleUpdateStatus.UPDATE_AVAILABLE -> Icons.Default.SystemUpdate
              SimpleUpdateStatus.UNAVAILABLE -> Icons.Default.CloudOff
              SimpleUpdateStatus.CHECKING, SimpleUpdateStatus.UPDATING -> Icons.Default.Refresh
              SimpleUpdateStatus.UP_TO_DATE -> Icons.Default.CheckCircle
            }
            val statusTint = when (updates.status) {
              SimpleUpdateStatus.UPDATE_AVAILABLE -> if (isDark) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondary
              SimpleUpdateStatus.UNAVAILABLE -> MaterialTheme.colorScheme.onSurfaceVariant
              SimpleUpdateStatus.CHECKING, SimpleUpdateStatus.UPDATING -> MaterialTheme.colorScheme.onSurface
              SimpleUpdateStatus.UP_TO_DATE -> MaterialTheme.colorScheme.tertiary
            }
            val statusText = when (updates.status) {
              SimpleUpdateStatus.CHECKING -> stringResource(R.string.settings_update_checking)
              SimpleUpdateStatus.UPDATING -> stringResource(R.string.settings_update_updating)
              SimpleUpdateStatus.UPDATE_AVAILABLE -> {
                val ver = updates.latestVersion.orEmpty()
                val sizeText = updates.updateSizeBytes?.takeIf { it > 0L }
                  ?.let { Formatters.formatBytes(context, it) }
                if (sizeText != null) {
                  stringResource(R.string.settings_update_status_available_size, ver, sizeText)
                } else {
                  stringResource(R.string.settings_update_status_available, ver)
                }
              }
              SimpleUpdateStatus.UNAVAILABLE -> stringResource(R.string.settings_update_status_unavailable)
              SimpleUpdateStatus.UP_TO_DATE -> stringResource(R.string.settings_update_status_up_to_date)
            }

            Row(
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(10.dp),
              modifier = Modifier.testTag("settings_update_status_text"),
            ) {
              Icon(
                imageVector = statusIcon,
                contentDescription = null,
                tint = statusTint,
                modifier = Modifier.size(20.dp),
              )
              Text(
                text = statusText,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
              )
            }

            AnimatedVisibility(visible = updates.status == SimpleUpdateStatus.UPDATING) {
              val progress = updates.progress
              Column(
                verticalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier
                  .fillMaxWidth()
                  .testTag("settings_update_progress_section"),
              ) {
                val pct = progress.percent
                val fraction = if (progress.phase == UpdatePhase.DOWNLOADING && pct != null) {
                  (pct / 100f).coerceIn(0f, 1f)
                } else {
                  null
                }
                LoadersExpressiveProgressBar(
                  progress = fraction,
                  isActive = true,
                  reduceMotion = reduceMotion,
                )

                val dlBytesText = Formatters.formatBytes(context, progress.bytesDownloaded)
                val speedText = if (progress.speedBytesPerSecond > 0L) {
                  Formatters.formatSpeed(context, progress.speedBytesPerSecond)
                } else {
                  "…"
                }
                val phaseLabel = when (progress.phase) {
                  UpdatePhase.VERIFYING -> stringResource(R.string.update_phase_verifying)
                  UpdatePhase.INSTALLING -> stringResource(R.string.update_phase_installing)
                  UpdatePhase.DOWNLOADING, UpdatePhase.IDLE -> {
                    val total = progress.totalBytes
                    if (pct != null && total != null && total > 0L) {
                      stringResource(
                        R.string.update_phase_downloading,
                        pct,
                        dlBytesText,
                        Formatters.formatBytes(context, total),
                        speedText,
                      )
                    } else {
                      stringResource(R.string.update_phase_downloading_unknown, dlBytesText, speedText)
                    }
                  }
                }
                Text(
                  text = phaseLabel,
                  style = MaterialTheme.typography.bodySmall,
                  color = MaterialTheme.colorScheme.onSurfaceVariant,
                  modifier = Modifier.testTag("settings_update_progress_label"),
                )
              }
            }

            val isBusy = updates.status == SimpleUpdateStatus.CHECKING ||
              updates.status == SimpleUpdateStatus.UPDATING
            val buttonLabel = when (updates.status) {
              SimpleUpdateStatus.CHECKING -> stringResource(R.string.settings_update_checking)
              SimpleUpdateStatus.UPDATING -> stringResource(R.string.settings_update_updating)
              SimpleUpdateStatus.UPDATE_AVAILABLE -> {
                val sizeText = updates.updateSizeBytes?.takeIf { it > 0L }
                  ?.let { Formatters.formatBytes(context, it) }
                if (sizeText != null) {
                  stringResource(R.string.settings_update_now_with_size, sizeText)
                } else {
                  stringResource(R.string.settings_update_now)
                }
              }
              else -> stringResource(R.string.settings_check_updates_now)
            }

            val useYellowButton = updates.status == SimpleUpdateStatus.UPDATE_AVAILABLE || isDark
            Button(
              onClick = onPrimaryUpdateAction,
              enabled = !isBusy,
              shape = RoundedCornerShape(50),
              contentPadding = PaddingValues(horizontal = 20.dp, vertical = 14.dp),
              colors = ButtonDefaults.buttonColors(
                containerColor = if (useYellowButton) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.primary,
                contentColor = if (useYellowButton) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimary,
              ),
              modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .testTag("settings_primary_update_button"),
            ) {
              if (isBusy) {
                CircularProgressIndicator(
                  modifier = Modifier.size(18.dp),
                  strokeWidth = 2.dp,
                  color = if (useYellowButton) MaterialTheme.colorScheme.onSecondary else MaterialTheme.colorScheme.onPrimary,
                )
              } else {
                Icon(
                  imageVector = if (updates.status == SimpleUpdateStatus.UPDATE_AVAILABLE) {
                    Icons.Default.SystemUpdate
                  } else {
                    Icons.Default.Refresh
                  },
                  contentDescription = null,
                  modifier = Modifier.size(18.dp),
                )
              }
              Spacer(Modifier.width(8.dp))
              Text(text = buttonLabel, fontWeight = FontWeight.SemiBold)
            }

            if (updates.canRollback) {
              OutlinedButton(
                onClick = { showRollbackDialog = true },
                enabled = !isBusy,
                shape = RoundedCornerShape(50),
                modifier = Modifier
                  .fillMaxWidth()
                  .heightIn(min = 48.dp)
                  .testTag("settings_rollback_button"),
              ) {
                Icon(Icons.Default.History, contentDescription = null, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(stringResource(R.string.settings_rollback_action))
              }
            }
          }

          CardRowDivider()

          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_auto_check_updates)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.autoCheckUpdates,
                onCheckedChange = onSetAutoCheckUpdates,
                modifier = Modifier.testTag("settings_auto_check_updates"),
              )
            },
          )
          CardRowDivider()

          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_wifi_only_updates)) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            trailingContent = {
              Switch(
                checked = settings.wifiOnlyUpdates,
                onCheckedChange = onSetWifiOnlyUpdates,
                enabled = settings.autoCheckUpdates,
                modifier = Modifier.testTag("settings_wifi_only_updates"),
              )
            },
          )
        }
      }

      // Diagnostics, Licenses & Privacy
      item {
        LoadersSectionHeader(stringResource(R.string.settings_section_about))
        ExpressiveSettingsCard {
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_licenses_title)) },
            supportingContent = { Text(stringResource(R.string.settings_licenses_desc)) },
            leadingContent = { Icon(Icons.Default.Description, contentDescription = null) },
            trailingContent = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable(onClick = onNavigateToLicenses)
              .testTag("settings_licenses_row"),
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_diagnostics_title)) },
            leadingContent = { Icon(Icons.Default.BugReport, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { showDiagnosticsDialog = true }
              .testTag("settings_diagnostics_row"),
          )
          CardRowDivider()
          ListItem(
            headlineContent = { Text(stringResource(R.string.settings_privacy_title)) },
            leadingContent = { Icon(Icons.Default.PrivacyTip, contentDescription = null) },
            colors = ListItemDefaults.colors(containerColor = Color.Transparent),
            modifier = Modifier
              .clickable { showPrivacyDialog = true }
              .testTag("settings_privacy_row"),
          )
        }
      }

      // Crafted with love footer
      item {
        Box(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 12.dp),
          contentAlignment = Alignment.Center,
        ) {
          Surface(
            shape = RoundedCornerShape(50),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)),
          ) {
            Row(
              modifier = Modifier.padding(horizontal = 20.dp, vertical = 10.dp),
              verticalAlignment = Alignment.CenterVertically,
              horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
              Icon(
                imageVector = Icons.Default.Favorite,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(16.dp),
              )
              Text(
                text = stringResource(R.string.settings_crafted_by),
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
              )
            }
          }
        }
      }
    }
  }

  if (showRollbackDialog) {
    AlertDialog(
      onDismissRequest = { showRollbackDialog = false },
      title = { Text(stringResource(R.string.settings_rollback_dialog_title)) },
      text = { Text(stringResource(R.string.settings_rollback_dialog_body)) },
      confirmButton = {
        TextButton(
          onClick = {
            showRollbackDialog = false
            onConfirmRollback()
          },
          modifier = Modifier.testTag("confirm_rollback_button"),
        ) {
          Text(stringResource(R.string.dialog_confirm))
        }
      },
      dismissButton = {
        TextButton(
          onClick = { showRollbackDialog = false },
          modifier = Modifier.testTag("cancel_rollback_button"),
        ) {
          Text(stringResource(R.string.dialog_cancel))
        }
      },
    )
  }

  if (showThemeDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_theme_label),
      options = listOf(
        ThemeMode.SYSTEM to stringResource(R.string.theme_system),
        ThemeMode.LIGHT to stringResource(R.string.theme_light),
        ThemeMode.DARK to stringResource(R.string.theme_dark),
      ),
      selected = settings.themeMode,
      onSelect = {
        onSetTheme(it)
        showThemeDialog = false
      },
      onDismiss = { showThemeDialog = false },
    )
  }

  if (showLanguageDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_language_label),
      options = listOf(
        LanguagePreference.SYSTEM to stringResource(R.string.lang_system),
        LanguagePreference.ARABIC to stringResource(R.string.lang_arabic),
        LanguagePreference.ENGLISH to stringResource(R.string.lang_english),
      ),
      selected = settings.language,
      onSelect = {
        onSetLanguage(it)
        showLanguageDialog = false
      },
      onDismiss = { showLanguageDialog = false },
    )
  }

  if (showFolderDialog) {
    AlertDialog(
      onDismissRequest = { showFolderDialog = false },
      title = { Text(stringResource(R.string.settings_save_folder_label)) },
      text = {
        Column {
          listOf(
            SaveLocationMode.DOWNLOADS to stringResource(R.string.save_loc_downloads),
            SaveLocationMode.MOVIES to stringResource(R.string.save_loc_movies),
          ).forEach { (mode, label) ->
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .clickable {
                  onSetSaveLocation(mode)
                  showFolderDialog = false
                }
                .padding(vertical = 8.dp),
              verticalAlignment = Alignment.CenterVertically,
            ) {
              RadioButton(
                selected = settings.saveLocationMode == mode,
                onClick = {
                  onSetSaveLocation(mode)
                  showFolderDialog = false
                },
              )
              Spacer(Modifier.width(8.dp))
              Text(label)
            }
          }
          TextButton(
            onClick = {
              showFolderDialog = false
              onPickCustomFolder()
            },
          ) {
            Text(stringResource(R.string.settings_choose_custom_folder))
          }
        }
      },
      confirmButton = {
        TextButton(onClick = { showFolderDialog = false }) {
          Text(stringResource(R.string.format_close))
        }
      },
    )
  }

  if (showQualityDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_default_quality_label),
      options = listOf(
        QualityPreset.BEST_AVAILABLE to stringResource(R.string.format_preset_best),
        QualityPreset.BEST_MP4 to stringResource(R.string.format_preset_best_mp4),
        QualityPreset.AUDIO_ONLY to stringResource(R.string.format_preset_audio),
      ),
      selected = settings.defaultQualityPreset,
      onSelect = {
        onSetDefaultQuality(it)
        showQualityDialog = false
      },
      onDismiss = { showQualityDialog = false },
    )
  }

  if (showContainerDialog) {
    ChoiceDialog(
      title = stringResource(R.string.settings_preferred_container_label),
      options = listOf(
        ContainerPreference.AUTO to stringResource(R.string.container_auto),
        ContainerPreference.MP4 to stringResource(R.string.container_mp4),
        ContainerPreference.WEBM to stringResource(R.string.container_webm),
      ),
      selected = settings.preferredContainer,
      onSelect = {
        onSetPreferredContainer(it)
        showContainerDialog = false
      },
      onDismiss = { showContainerDialog = false },
    )
  }

  if (showDiagnosticsDialog) {
    AlertDialog(
      onDismissRequest = { showDiagnosticsDialog = false },
      title = { Text(stringResource(R.string.settings_diagnostics_title)) },
      text = {
        Column(
          modifier = Modifier
            .heightIn(max = 320.dp)
            .verticalScroll(rememberScrollState()),
        ) {
          val text = if (uiState.diagnosticsEntries.isEmpty()) {
            "—"
          } else {
            uiState.diagnosticsEntries.joinToString("\n")
          }
          Text(
            text = text,
            style = TechnicalMonoStyle,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
          )
        }
      },
      dismissButton = {
        TextButton(onClick = onClearDiagnostics) {
          Text(stringResource(R.string.settings_diagnostics_clear))
        }
      },
      confirmButton = {
        TextButton(onClick = { showDiagnosticsDialog = false }) {
          Text(stringResource(R.string.format_close))
        }
      },
    )
  }

  if (showPrivacyDialog) {
    AlertDialog(
      onDismissRequest = { showPrivacyDialog = false },
      title = { Text(stringResource(R.string.settings_privacy_title)) },
      text = { Text(stringResource(R.string.settings_privacy_body)) },
      confirmButton = {
        TextButton(onClick = { showPrivacyDialog = false }) {
          Text(stringResource(R.string.format_close))
        }
      },
    )
  }
}

@Composable
private fun ExpressiveSettingsCard(
  modifier: Modifier = Modifier,
  content: @Composable () -> Unit,
) {
  Surface(
    shape = MaterialTheme.shapes.large,
    color = MaterialTheme.colorScheme.surfaceContainerLow,
    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)),
    modifier = modifier.fillMaxWidth(),
  ) {
    Column(modifier = Modifier.fillMaxWidth()) {
      content()
    }
  }
}

@Composable
private fun CardRowDivider() {
  HorizontalDivider(
    color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f),
    modifier = Modifier.padding(horizontal = 16.dp),
  )
}

@Composable
private fun <T> ChoiceDialog(
  title: String,
  options: List<Pair<T, String>>,
  selected: T,
  onSelect: (T) -> Unit,
  onDismiss: () -> Unit,
) {
  AlertDialog(
    onDismissRequest = onDismiss,
    title = { Text(title) },
    text = {
      Column {
        options.forEach { (value, label) ->
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .clickable { onSelect(value) }
              .padding(vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
          ) {
            RadioButton(selected = selected == value, onClick = { onSelect(value) })
            Spacer(Modifier.width(8.dp))
            Text(label)
          }
        }
      }
    },
    confirmButton = {
      TextButton(onClick = onDismiss) {
        Text(stringResource(R.string.format_close))
      }
    },
  )
}

@Preview(showBackground = true)
@Composable
private fun SettingsScreenPreview() {
  LoadersTheme {
    SettingsScreenContent(
      uiState = SettingsUiState(
        updates = SimpleUpdateUiState(
          status = SimpleUpdateStatus.UPDATE_AVAILABLE,
          latestVersion = "2026.12.01",
          updateSizeBytes = 3_150_000L,
          canRollback = true,
        ),
      ),
      onSetTheme = {},
      onSetLanguage = {},
      onSetSaveLocation = {},
      onPickCustomFolder = {},
      onSetDefaultQuality = {},
      onSetPreferredContainer = {},
      onSetWifiOnlyDownloads = {},
      onSetConcurrentDownloads = {},
      onSetNotifications = {},
      onSetCleanupTemp = {},
      onSetWifiOnlyUpdates = {},
      onSetAutoCheckUpdates = {},
      onPrimaryUpdateAction = {},
      onConfirmRollback = {},
      onDismissAutoRollbackNotice = {},
      onClearDiagnostics = {},
      onNavigateToLicenses = {},
    )
  }
}
