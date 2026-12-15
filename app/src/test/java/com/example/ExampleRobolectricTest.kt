package com.example

import android.content.Context
import android.content.res.Configuration
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.example.core.LocalizedAppWrapper
import com.example.domain.model.ContainerPreference
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.domain.model.FormatKind
import com.example.domain.model.LanguagePreference
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.PlatformLogoItemState
import com.example.domain.model.QualityPreset
import com.example.ui.components.DownloadTaskCard
import com.example.ui.components.FormatSelectionSheetContent
import com.example.ui.components.PlatformLogoStrip
import com.example.ui.screens.home.HomeScreenContent
import com.example.ui.screens.home.HomeUiState
import com.example.ui.screens.settings.SettingsScreenContent
import com.example.ui.screens.settings.SettingsUiState
import com.example.ui.screens.settings.SimpleUpdateStatus
import com.example.ui.screens.settings.SimpleUpdateUiState
import com.example.ui.theme.LoadersTheme
import com.example.updates.PlatformCatalog
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.Locale

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `main activity launches cleanly without registry owner crash`() {
    ActivityScenario.launch(MainActivity::class.java).use { scenario ->
      scenario.onActivity { activity ->
        assertNotNull(activity.activityResultRegistry)
      }
    }
  }

  @Test
  fun `localized wrapper preserves activity result registry owner for arabic and english`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    try {
      composeTestRule.setContent {
        LocalizedAppWrapper(language = LanguagePreference.ARABIC) {
          val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
          assertNotNull(launcher)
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
            )
          }
        }
      }
      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("url_input").assertIsDisplayed()
      composeTestRule.onNodeWithTag("platform_logo_strip").assertIsDisplayed()
      composeTestRule.onNodeWithTag("engine_status_chip").assertDoesNotExist()
    } finally {
      Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }
  }

  @Test
  fun `app name and rollback notice match English and Arabic localization`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("LOADERS", context.getString(R.string.app_name))

    val arConfig = Configuration(context.resources.configuration).apply {
      setLocale(Locale.forLanguageTag("ar"))
    }
    val arContext = context.createConfigurationContext(arConfig)
    assertEquals("لودرز", arContext.getString(R.string.app_name))
    assertEquals(
      "حدثت مشكلة في التحديث، تمت استعادة النسخة السابقة",
      arContext.getString(R.string.updates_auto_rollback_notice),
    )
    assertEquals(
      "يدعم LOADERS مجموعة واسعة من مواقع ومنصات الفيديو، ويتم التحقق من كل رابط قبل التنزيل.",
      arContext.getString(R.string.home_empty_body),
    )
  }

  @Test
  fun `home screen hides engine UI shows platform strip and handles platform tap without download`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
    try {
      var analyzedCount = 0
      var tappedPlatformId: String? = null
      val tiktok = PlatformCatalog.priorityPlatforms.first { it.platformId == "tiktok" }
      composeTestRule.setContent {
        LoadersTheme {
          HomeScreenContent(
            uiState = HomeUiState(
              urlInput = "https://example.org/watch?v=1",
              selectedPlatformHint = tiktok,
            ),
            onUrlChanged = {},
            onPasteFromClipboard = {},
            onApplyDetectedClipboard = {},
            onClearUrl = {},
            onAnalyze = { analyzedCount++ },
            onPlatformTap = { tappedPlatformId = it.platformId },
            onDismissPlatformHint = {},
            onNavigateToDownloads = {},
            onNavigateToLibrary = {},
            onPauseTask = {},
            onResumeTask = {},
            onCancelTask = {},
            onRetryTask = {},
          )
        }
      }

      composeTestRule.waitForIdle()
      composeTestRule.onNodeWithTag("engine_status_chip").assertDoesNotExist()
      composeTestRule.onNodeWithTag("platform_logo_strip").assertIsDisplayed()
      composeTestRule.onNodeWithTag("platform_tap_hint_banner").assertIsDisplayed()
      composeTestRule.onNodeWithTag("platform_chip_youtube").performClick()
      composeTestRule.waitForIdle()
      assertEquals("youtube", tappedPlatformId)
      assertEquals(0, analyzedCount)

      composeTestRule.onNodeWithTag("analyze_button").performClick()
      composeTestRule.waitForIdle()
      assertEquals(1, analyzedCount)
    } finally {
      Settings.Global.putFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f)
    }
  }

  @Test
  fun `platform logo strip supports RTL Arabic and static reduced motion mode`() {
    var tappedId: String? = null
    composeTestRule.setContent {
      LocalizedAppWrapper(language = LanguagePreference.ARABIC) {
        LoadersTheme {
          PlatformLogoStrip(
            items = PlatformCatalog.priorityPlatforms.map { PlatformLogoItemState(entry = it) },
            onPlatformTap = { tappedId = it.platformId },
            forceStaticMode = true,
          )
        }
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("platform_logo_strip").assertIsDisplayed()
    composeTestRule.onNodeWithTag("platform_chip_tiktok").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertEquals("tiktok", tappedId)
  }

  @Test
  fun `settings screen hides component management and hides rollback unless backup exists`() {
    composeTestRule.setContent {
      LoadersTheme {
        SettingsScreenContent(
          uiState = SettingsUiState(
            updates = SimpleUpdateUiState(
              status = SimpleUpdateStatus.UP_TO_DATE,
              canRollback = false,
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

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_components_row").assertDoesNotExist()
    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_primary_update_button"))
    composeTestRule.onNodeWithTag("settings_primary_update_button").assertExists()
    composeTestRule.onNodeWithTag("settings_rollback_button").assertDoesNotExist()
  }

  @Test
  fun `settings screen shows rollback button with confirmation dialog when backup exists and auto rollback notice`() {
    var rollbackConfirmed = 0
    composeTestRule.setContent {
      LocalizedAppWrapper(language = LanguagePreference.ARABIC) {
        LoadersTheme {
          SettingsScreenContent(
            uiState = SettingsUiState(
              updates = SimpleUpdateUiState(
                status = SimpleUpdateStatus.UPDATE_AVAILABLE,
                latestVersion = "2026.12.14",
                updateSizeBytes = 3_200_000L,
                canRollback = true,
                autoRollbackNotice = true,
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
            onConfirmRollback = { rollbackConfirmed++ },
            onDismissAutoRollbackNotice = {},
            onClearDiagnostics = {},
            onNavigateToLicenses = {},
          )
        }
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_auto_rollback_notice"))
    composeTestRule.onNodeWithText("حدثت مشكلة في التحديث، تمت استعادة النسخة السابقة").assertExists()
    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_rollback_button"))
    composeTestRule.onNodeWithTag("settings_rollback_button").assertExists().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("confirm_rollback_button").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertEquals(1, rollbackConfirmed)
  }

  @Test
  fun `format sheet displays only real source formats and selects video plus audio`() {
    var selectedFormatId: String? = null
    val mediaInfo = MediaInfoResult(
      sourceUrl = "https://example.org/video/1",
      extractorKey = "youtube",
      title = "Real Extracted Video",
      uploader = "Creator",
      thumbnailUrl = null,
      durationSeconds = 125,
      formats = listOf(
        MediaFormatItem("137", "mp4", "1080p", 1080, 1920, 60, "avc1", null, 4500.0, 100_000_000L, FormatKind.VIDEO_ONLY, "1080p60"),
        MediaFormatItem("140", "m4a", "Audio", null, null, null, null, "mp4a", 128.0, 4_000_000L, FormatKind.AUDIO_ONLY, "medium"),
      ),
    )

    composeTestRule.setContent {
      LoadersTheme {
        FormatSelectionSheetContent(
          mediaInfo = mediaInfo,
          defaultPreset = QualityPreset.BEST_AVAILABLE,
          preferredContainer = ContainerPreference.AUTO,
          saveDestinationLabel = "Downloads/LOADERS",
          onDismiss = {},
          onStartDownload = { selection, _ -> selectedFormatId = selection.selectedFormatId },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Real Extracted Video").assertIsDisplayed()
    composeTestRule.onNodeWithTag("format_sheet_list").performScrollToNode(hasTestTag("format_row_137"))
    composeTestRule.onNodeWithTag("format_row_137").assertExists()
    composeTestRule.onNodeWithTag("format_sheet_list").performScrollToNode(hasTestTag("format_row_140"))
    composeTestRule.onNodeWithTag("format_row_140").assertExists()
    composeTestRule.onNodeWithTag("start_download_button").performClick()
    composeTestRule.waitForIdle()

    assertNotNull(selectedFormatId)
    assertEquals("137+140", selectedFormatId)
  }

  @Test
  fun `library screen shows search empty state when search has no matches`() {
    var cleared = false
    composeTestRule.setContent {
      LoadersTheme {
        com.example.ui.screens.library.LibraryScreenContent(
          uiState = com.example.ui.screens.library.LibraryUiState(
            searchQuery = "nonexistent_clip",
            totalCompletedCount = 3,
            items = emptyList(),
          ),
          onSearchChanged = { if (it.isEmpty()) cleared = true },
          onSortChanged = {},
          onCleanMissing = {},
          onOpen = {},
          onShare = {},
          onRequestDelete = {},
        )
      }
    }
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("No matching files").assertIsDisplayed()
    composeTestRule.onNodeWithText("Clear search").performClick()
    composeTestRule.waitForIdle()
    assertEquals(true, cleared)
  }

  @Test
  fun `ffprobe json parser detects video and audio tracks in mkv output`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val merger = com.example.media.FfmpegMediaMerger(context, com.example.core.DiagnosticsLog())
    val json = """
      {
        "streams": [
          { "codec_type": "video", "width": 1920, "height": 1080 },
          { "codec_type": "audio" }
        ],
        "format": { "duration": "123.456" }
      }
    """.trimIndent()
    val result = merger.parseFfprobeJson(json, "mkv")
    assertEquals(true, result.isValid)
    assertEquals(true, result.hasVideoTrack)
    assertEquals(true, result.hasAudioTrack)
    assertEquals("video/x-matroska", result.mimeType)
    assertEquals(1920, result.width)
    assertEquals(1080, result.height)
    assertEquals(123456L, result.durationMillis)
  }

  @Test
  fun `completed task card displays local saved path and triggers save copy action`() {
    var saveCopyTaskId: String? = null
    val completedTask = DownloadTaskRecord(
      id = "task-local-1",
      sourceUrl = "https://example.org/video/local",
      extractorKey = "youtube",
      title = "Local Saved Clip",
      thumbnailUrl = null,
      durationSeconds = 42,
      selectedFormatId = "18",
      videoFormatId = "18",
      audioFormatId = null,
      container = "mp4",
      qualityLabel = "720p · MP4",
      isAudioOnly = false,
      requiresMerge = false,
      outputFileName = "local_saved_clip",
      temporaryFilePath = "",
      finalUri = "content://media/external/video/media/42",
      status = DownloadStatus.COMPLETED,
      progressPercent = 100f,
      downloadedBytes = 12_000_000L,
      estimatedTotalBytes = 12_000_000L,
      speedBytesPerSecond = null,
      etaSeconds = null,
      supportsResume = true,
      createdAt = 1_700_000_000_000L,
      updatedAt = 1_700_000_005_000L,
      lastErrorCode = null,
      lastErrorMessage = null,
    )

    composeTestRule.setContent {
      LoadersTheme {
        DownloadTaskCard(
          task = completedTask,
          onPause = {},
          onResume = {},
          onRetry = {},
          onCancel = {},
          onOpen = {},
          onShare = {},
          onRequestDelete = {},
          savedLocationText = "Movies/LOADERS/local_saved_clip.mp4",
          onSaveCopy = { saveCopyTaskId = it.id },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithText("Saved on device: Movies/LOADERS/local_saved_clip.mp4").assertIsDisplayed()
    composeTestRule.onNodeWithTag("save_copy_button_task-local-1").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertEquals("task-local-1", saveCopyTaskId)
  }
}
