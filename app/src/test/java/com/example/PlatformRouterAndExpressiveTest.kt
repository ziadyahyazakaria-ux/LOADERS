package com.example

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.core.NetworkMonitor
import com.example.domain.media.MediaInspectionResult
import com.example.domain.media.MediaMerger
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.DownloadRequest
import com.example.domain.model.DownloadStatus
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import com.example.domain.model.ThemeMode
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.pinterest.PinterestAudioValidator
import com.example.engine.pinterest.PinterestDownloadProvider
import com.example.engine.pinterest.PinterestExtractor
import com.example.engine.pinterest.PinterestFormatSelector
import com.example.engine.pinterest.PinterestMediaResolver
import com.example.engine.routing.PlatformRouter
import com.example.engine.routing.PlatformType
import com.example.engine.youtube.YouTubeFragmentPolicy
import com.example.ui.theme.LoadersTheme
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PlatformRouterAndExpressiveTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `LoadersTheme enforces Black and Yellow brand tokens with dynamicColor disabled by default`() {
    var lightPrimary: Color? = null
    var lightSecondary: Color? = null
    var lightBackground: Color? = null
    var darkPrimary: Color? = null
    var darkBackground: Color? = null

    composeTestRule.setContent {
      LoadersTheme(themeMode = ThemeMode.LIGHT) {
        lightPrimary = MaterialTheme.colorScheme.primary
        lightSecondary = MaterialTheme.colorScheme.secondary
        lightBackground = MaterialTheme.colorScheme.background
      }
      LoadersTheme(themeMode = ThemeMode.DARK) {
        darkPrimary = MaterialTheme.colorScheme.primary
        darkBackground = MaterialTheme.colorScheme.background
      }
    }

    composeTestRule.waitForIdle()
    assertEquals(Color(0xFF171717), lightPrimary)
    assertEquals(Color(0xFFE5B900), lightSecondary)
    assertEquals(Color(0xFFF7F7F4), lightBackground)
    assertEquals(Color(0xFFFFD400), darkPrimary)
    assertEquals(Color(0xFF101010), darkBackground)
  }

  @Test
  fun `splash screen vector drawables and theme attributes resolve cleanly`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertNotEquals(0, R.drawable.ic_splash_loaders)
    assertNotEquals(0, R.drawable.ic_splash_branding_ziad)
    assertNotEquals(0, R.drawable.ic_loaders_symbol)
    assertNotEquals(0, R.style.Theme_Loaders_Splash)
    assertNotEquals(0, context.resources.getIdentifier("Theme.Loaders.Splash", "style", context.packageName))
  }

  @Test
  fun `PlatformRouter classifies official YouTube and Pinterest domains strictly by hostname`() {
    assertEquals(PlatformType.YOUTUBE, PlatformRouter.classify("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
    assertEquals(PlatformType.YOUTUBE, PlatformRouter.classify("https://m.youtube.com/shorts/abc123"))
    assertEquals(PlatformType.YOUTUBE, PlatformRouter.classify("https://youtu.be/abc123"))
    assertEquals(PlatformType.YOUTUBE, PlatformRouter.classify("https://www.youtube-nocookie.com/embed/abc"))

    assertEquals(PlatformType.PINTEREST, PlatformRouter.classify("https://www.pinterest.com/pin/123456789/"))
    assertEquals(PlatformType.PINTEREST, PlatformRouter.classify("https://uk.pinterest.com/pin/123456789/"))
    assertEquals(PlatformType.PINTEREST, PlatformRouter.classify("https://pin.it/AbCdEfG"))

    // Spoofed query params / paths must NEVER misroute to YouTube or Pinterest providers
    assertEquals(PlatformType.GENERIC, PlatformRouter.classify("https://example.com/watch?ref=youtube.com"))
    assertEquals(PlatformType.GENERIC, PlatformRouter.classify("https://example.org/pin?src=pinterest.com"))
    assertEquals(PlatformType.GENERIC, PlatformRouter.classify("https://notyoutube.com/video/1"))
    assertEquals(PlatformType.GENERIC, PlatformRouter.classify("https://tiktok.com/@user/video/123"))
  }

  @Test
  fun `YouTubeFragmentPolicy scales concurrent fragments internally and respects metadata expiry`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val policy = YouTubeFragmentPolicy(context, NetworkMonitor(context))

    assertEquals(4, policy.selectConcurrentFragments(isUnmeteredOverride = false, isLowRamOverride = false, cpuCoresOverride = 8))
    assertEquals(4, policy.selectConcurrentFragments(isUnmeteredOverride = true, isLowRamOverride = true, cpuCoresOverride = 8))
    assertEquals(6, policy.selectConcurrentFragments(isUnmeteredOverride = true, isLowRamOverride = false, cpuCoresOverride = 4))
    assertEquals(8, policy.selectConcurrentFragments(isUnmeteredOverride = true, isLowRamOverride = false, cpuCoresOverride = 8))

    val merger = fakeMerger(hasAudioOnInspect = true, mergeShouldSucceed = true)
    val ytEngine = YtDlpDownloadEngine(context, DiagnosticsLog(), merger)
    val nowMs = System.currentTimeMillis()
    val nowSec = nowMs / 1000L
    val freshValid = MediaInfoResult(
      sourceUrl = "https://www.youtube.com/watch?v=abc",
      extractorKey = "youtube",
      title = "Valid",
      uploader = null,
      thumbnailUrl = null,
      durationSeconds = 60,
      formats = listOf(
        MediaFormatItem(
          formatId = "18",
          ext = "mp4",
          resolutionLabel = "360p",
          height = 360,
          width = 640,
          fps = 30,
          vcodec = "avc1",
          acodec = "mp4a",
          tbrKbps = 500.0,
          estimatedBytes = 5_000_000L,
          kind = FormatKind.VIDEO_WITH_AUDIO,
          formatNote = "360p",
          directUrl = "https://rr1.googlevideo.com/videoplayback?expire=${nowSec + 3600}",
        ),
      ),
      extractedAtMillis = nowMs,
    )
    assertTrue(ytEngine.isMetadataCacheValid(freshValid, nowMs))

    val nearExpiry = freshValid.copy(
      formats = listOf(
        freshValid.formats.first().copy(
          directUrl = "https://rr1.googlevideo.com/videoplayback?expire=${nowSec + 30}",
        ),
      ),
    )
    assertFalse(ytEngine.isMetadataCacheValid(nearExpiry, nowMs))
  }

  // --- 9 MANDATORY PINTEREST AUDIO & RELIABILITY SCENARIOS ---

  @Test
  fun `pinterest scenario 1 - muxed video plus audio pin succeeds and passes media inspector`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_1_${System.nanoTime()}").apply { mkdirs() }
    try {
      val muxedFormat = MediaFormatItem(
        formatId = "muxed_720",
        ext = "mp4",
        resolutionLabel = "720p",
        height = 720,
        width = 720,
        fps = 30,
        vcodec = "avc1",
        acodec = "mp4a.40.2",
        tbrKbps = 1500.0,
        estimatedBytes = 2048L,
        kind = FormatKind.VIDEO_WITH_AUDIO,
        formatNote = "720p",
        directUrl = "https://v1.pinimg.com/videos/mc/720p/test.mp4",
      )
      val provider = createPinterestProvider(
        primaryResult = MediaInfoResult(
          sourceUrl = "https://www.pinterest.com/pin/1001/",
          extractorKey = "Pinterest",
          title = "Muxed Pin",
          uploader = null,
          thumbnailUrl = null,
          durationSeconds = 12,
          formats = listOf(muxedFormat),
        ),
        merger = fakeMerger(hasAudioOnInspect = true, mergeShouldSucceed = true),
        streamDownloader = { _, target, _, onProgress ->
          target.writeBytes(byteArrayOf(1, 2, 3, 4))
          onProgress(4L, 4L)
          Result.success(Unit)
        },
      )

      val req = pinRequest(
        taskId = "pin-muxed",
        sourceUrl = "https://www.pinterest.com/pin/1001/",
        selectedFormatId = "muxed_720",
        videoFormatId = "muxed_720",
        audioFormatId = null,
        requiresMerge = false,
        tempDir = tempDir,
        outputFileName = "muxed_pin",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isSuccess)
      assertTrue(File(res.getOrThrow()).exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 2 - split video and audio downloads both merges via FFmpeg validates and cleans temps`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_2_${System.nanoTime()}").apply { mkdirs() }
    try {
      var mergeInvocations = 0
      val downloadedUrls = mutableListOf<String>()
      val splitMedia = MediaInfoResult(
        sourceUrl = "https://www.pinterest.com/pin/2002/",
        extractorKey = "Pinterest",
        title = "Split Pin",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 15,
        formats = listOf(
          MediaFormatItem(
            formatId = "v1080",
            ext = "mp4",
            resolutionLabel = "1080p",
            height = 1080,
            width = 1920,
            fps = 30,
            vcodec = "avc1",
            acodec = "none",
            tbrKbps = 2500.0,
            estimatedBytes = 4096L,
            kind = FormatKind.VIDEO_ONLY,
            formatNote = "1080p",
            directUrl = "https://v1.pinimg.com/videos/1080_video.mp4",
          ),
          MediaFormatItem(
            formatId = "a128",
            ext = "m4a",
            resolutionLabel = "Audio",
            height = null,
            width = null,
            fps = null,
            vcodec = "none",
            acodec = "mp4a",
            tbrKbps = 128.0,
            estimatedBytes = 1024L,
            kind = FormatKind.AUDIO_ONLY,
            formatNote = "audio",
            directUrl = "https://v1.pinimg.com/videos/audio.m4a",
          ),
        ),
      )

      val events = mutableListOf<DownloadStatus>()
      val provider = createPinterestProvider(
        primaryResult = splitMedia,
        merger = fakeMerger(
          hasAudioOnInspect = true,
          mergeShouldSucceed = true,
          onMerge = { mergeInvocations++ },
        ),
        streamDownloader = { url, target, _, onProgress ->
          downloadedUrls.add(url)
          target.writeBytes(byteArrayOf(5, 6, 7, 8))
          onProgress(4L, 4L)
          Result.success(Unit)
        },
      )

      val req = pinRequest(
        taskId = "pin-split",
        sourceUrl = "https://www.pinterest.com/pin/2002/",
        selectedFormatId = "v1080+a128",
        videoFormatId = "v1080",
        audioFormatId = "a128",
        requiresMerge = true,
        tempDir = tempDir,
        outputFileName = "split_pin",
      )
      val res = provider.startDownload(req) { events.add(it.status) }
      assertTrue(res.isSuccess)
      assertEquals(1, mergeInvocations)
      assertEquals(2, downloadedUrls.size)
      assertTrue(DownloadStatus.MERGING in events)
      assertTrue(DownloadStatus.VERIFYING in events)
      assertFalse(File(tempDir, "pin_video.mp4").exists())
      assertFalse(File(tempDir, "pin_audio.m4a").exists())
      assertTrue(File(res.getOrThrow()).exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 3 - truly silent video pin triggers bounded single alternate extract and fails with SOURCE_NO_AUDIO`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_3_${System.nanoTime()}").apply { mkdirs() }
    try {
      var alternateCount = 0
      val silentMedia = MediaInfoResult(
        sourceUrl = "https://www.pinterest.com/pin/3003/",
        extractorKey = "Pinterest",
        title = "Silent Pin",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 9,
        formats = listOf(
          MediaFormatItem(
            formatId = "v0",
            ext = "mp4",
            resolutionLabel = "720p",
            height = 720,
            width = 720,
            fps = 30,
            vcodec = "avc1",
            acodec = "none",
            tbrKbps = 900.0,
            estimatedBytes = 1024L,
            kind = FormatKind.VIDEO_ONLY,
            formatNote = "silent",
            directUrl = "https://v1.pinimg.com/videos/silent.mp4",
          ),
        ),
      )

      val provider = createPinterestProvider(
        primaryResult = silentMedia,
        alternateExtract = {
          alternateCount++
          silentMedia
        },
        merger = fakeMerger(hasAudioOnInspect = false, mergeShouldSucceed = true),
        streamDownloader = { _, target, _, _ ->
          target.writeBytes(byteArrayOf(1, 2))
          Result.success(Unit)
        },
      )

      val req = pinRequest(
        taskId = "pin-silent",
        sourceUrl = "https://www.pinterest.com/pin/3003/",
        selectedFormatId = "v0",
        videoFormatId = "v0",
        audioFormatId = null,
        requiresMerge = false,
        tempDir = tempDir,
        outputFileName = "silent_pin",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isFailure)
      assertEquals(1, alternateCount)
      val err = res.exceptionOrNull() as AppError
      assertEquals(ErrorCode.SOURCE_NO_AUDIO, err.code)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 4 - short pin it link resolves safely and rejects non HTTPS or localhost redirect`() = runBlocking {
    val diagnostics = DiagnosticsLog()
    val safeClient = OkHttpClient.Builder()
      .addInterceptor(
        Interceptor { chain ->
          Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", "https://www.pinterest.com/pin/987654321/")
            .body("".toResponseBody("text/plain".toMediaType()))
            .build()
        },
      )
      .build()

    val safeResolver = PinterestMediaResolver(diagnosticsLog = diagnostics, customHttpClient = safeClient)
    val resolved = safeResolver.resolve("https://pin.it/AbC123")
    assertTrue(resolved.wasShortened)
    assertEquals(1, resolved.hops)
    assertEquals("https://www.pinterest.com/pin/987654321/", resolved.canonicalUrl)

    val maliciousClient = OkHttpClient.Builder()
      .addInterceptor(
        Interceptor { chain ->
          Response.Builder()
            .request(chain.request())
            .protocol(Protocol.HTTP_1_1)
            .code(302)
            .message("Found")
            .header("Location", "http://127.0.0.1/internal")
            .body("".toResponseBody("text/plain".toMediaType()))
            .build()
        },
      )
      .build()
    val unsafeResolver = PinterestMediaResolver(diagnosticsLog = diagnostics, customHttpClient = maliciousClient)
    val blocked = runCatching { unsafeResolver.resolve("https://pin.it/Evil1") }
    assertTrue(blocked.isFailure)
    val err = blocked.exceptionOrNull() as AppError
    assertEquals(ErrorCode.INVALID_URL, err.code)
  }

  @Test
  fun `pinterest scenario 5 - multi quality selector picks highest playable quality and audio preset`() {
    val multiQuality = MediaInfoResult(
      sourceUrl = "https://www.pinterest.com/pin/5005/",
      extractorKey = "Pinterest",
      title = "Multi Quality",
      uploader = null,
      thumbnailUrl = null,
      durationSeconds = 22,
      formats = listOf(
        MediaFormatItem("v360", "mp4", "360p", 360, 640, 30, "avc1", "mp4a", 500.0, 1_000_000L, FormatKind.VIDEO_WITH_AUDIO, "360p"),
        MediaFormatItem("v720", "mp4", "720p", 720, 1280, 30, "avc1", "none", 1400.0, 3_000_000L, FormatKind.VIDEO_ONLY, "720p"),
        MediaFormatItem("v1080", "mp4", "1080p", 1080, 1920, 30, "avc1", "none", 2600.0, 5_000_000L, FormatKind.VIDEO_ONLY, "1080p"),
        MediaFormatItem("a128", "m4a", "Audio", null, null, null, "none", "mp4a", 128.0, 400_000L, FormatKind.AUDIO_ONLY, "audio"),
      ),
    )

    val bestVideo = PinterestFormatSelector.selectBestPlayable(
      mediaInfo = multiQuality,
      preset = QualityPreset.BEST_MP4,
      preferredContainer = ContainerPreference.MP4,
      expectsAudio = true,
    )
    assertEquals("v1080", bestVideo.videoFormatId)
    assertEquals("a128", bestVideo.audioFormatId)
    assertTrue(bestVideo.requiresMerge)

    val audioOnly = PinterestFormatSelector.selectBestPlayable(
      mediaInfo = multiQuality,
      preset = QualityPreset.AUDIO_ONLY,
      audioOutputFormat = AudioOutputFormat.MP3,
      expectsAudio = true,
    )
    assertTrue(audioOnly.isAudioOnly)
    assertEquals("mp3", audioOnly.container)
  }

  @Test
  fun `pinterest scenario 6 - expired URL triggers cache invalidation re-extraction and retry success`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_6_${System.nanoTime()}").apply { mkdirs() }
    try {
      var extractCount = 0
      var dlCount = 0
      val diagnostics = DiagnosticsLog()
      val resolver = PinterestMediaResolver(diagnostics)
      val extractor = PinterestExtractor(
        diagnosticsLog = diagnostics,
        primaryExtract = { canonical ->
          extractCount++
          val token = if (extractCount == 1) "stale" else "fresh"
          MediaInfoResult(
            sourceUrl = canonical,
            extractorKey = "Pinterest",
            title = "Expiring Pin",
            uploader = null,
            thumbnailUrl = null,
            durationSeconds = 10,
            formats = listOf(
              MediaFormatItem(
                formatId = "muxed_720",
                ext = "mp4",
                resolutionLabel = "720p",
                height = 720,
                width = 720,
                fps = 30,
                vcodec = "avc1",
                acodec = "mp4a",
                tbrKbps = 1200.0,
                estimatedBytes = 100L,
                kind = FormatKind.VIDEO_WITH_AUDIO,
                formatNote = "720p",
                directUrl = "https://v1.pinimg.com/videos/$token.mp4",
              ),
            ),
          )
        },
      )
      val merger = fakeMerger(hasAudioOnInspect = true, mergeShouldSucceed = true)
      val provider = PinterestDownloadProvider(
        resolver = resolver,
        extractor = extractor,
        audioValidator = PinterestAudioValidator(merger),
        mediaMerger = merger,
        diagnosticsLog = diagnostics,
        ytDlpFallbackDownload = { _, _ -> Result.failure(Exception("unused")) },
        ytDlpPause = { false },
        ytDlpCancel = { false },
        streamDownloaderOverride = { url, target, _, _ ->
          dlCount++
          if ("stale" in url) {
            Result.failure(AppError(ErrorCode.URL_EXPIRED, "HTTP 403"))
          } else {
            target.writeBytes(byteArrayOf(7, 8, 9))
            Result.success(Unit)
          }
        },
      )

      val req = pinRequest(
        taskId = "pin-expired",
        sourceUrl = "https://www.pinterest.com/pin/6006/",
        selectedFormatId = "muxed_720",
        videoFormatId = "muxed_720",
        audioFormatId = null,
        requiresMerge = false,
        tempDir = tempDir,
        outputFileName = "expired_pin",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isSuccess)
      assertEquals(2, extractCount)
      assertEquals(2, dlCount)
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 7 - network failure on audio stream fails with NETWORK_LOST and keeps video stream`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_7_${System.nanoTime()}").apply { mkdirs() }
    try {
      val splitMedia = MediaInfoResult(
        sourceUrl = "https://www.pinterest.com/pin/7007/",
        extractorKey = "Pinterest",
        title = "Drop Mid Audio",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 12,
        formats = listOf(
          MediaFormatItem("v720", "mp4", "720p", 720, 720, 30, "avc1", "none", 1500.0, 100L, FormatKind.VIDEO_ONLY, "720p", "https://v1.pinimg.com/v.mp4"),
          MediaFormatItem("a128", "m4a", "Audio", null, null, null, "none", "mp4a", 128.0, 50L, FormatKind.AUDIO_ONLY, "audio", "https://v1.pinimg.com/a.m4a"),
        ),
      )

      val provider = createPinterestProvider(
        primaryResult = splitMedia,
        merger = fakeMerger(hasAudioOnInspect = true, mergeShouldSucceed = true),
        streamDownloader = { url, target, _, _ ->
          if (url.endsWith("v.mp4")) {
            target.writeBytes(byteArrayOf(1, 2, 3))
            Result.success(Unit)
          } else {
            Result.failure(AppError(ErrorCode.NETWORK_LOST, "Socket closed mid-stream"))
          }
        },
      )

      val req = pinRequest(
        taskId = "pin-net-drop",
        sourceUrl = "https://www.pinterest.com/pin/7007/",
        selectedFormatId = "v720+a128",
        videoFormatId = "v720",
        audioFormatId = "a128",
        requiresMerge = true,
        tempDir = tempDir,
        outputFileName = "net_drop",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isFailure)
      val err = res.exceptionOrNull() as AppError
      assertEquals(ErrorCode.NETWORK_LOST, err.code)
      assertTrue(File(tempDir, "pin_video.mp4").exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 8 - FFmpeg merge failure returns MERGE_FAILED and preserves both temp streams`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_8_${System.nanoTime()}").apply { mkdirs() }
    try {
      val splitMedia = MediaInfoResult(
        sourceUrl = "https://www.pinterest.com/pin/8008/",
        extractorKey = "Pinterest",
        title = "Merge Error Pin",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 10,
        formats = listOf(
          MediaFormatItem("v720", "mp4", "720p", 720, 720, 30, "avc1", "none", 1500.0, 100L, FormatKind.VIDEO_ONLY, "720p", "https://v1.pinimg.com/v.mp4"),
          MediaFormatItem("a128", "m4a", "Audio", null, null, null, "none", "mp4a", 128.0, 50L, FormatKind.AUDIO_ONLY, "audio", "https://v1.pinimg.com/a.m4a"),
        ),
      )

      val provider = createPinterestProvider(
        primaryResult = splitMedia,
        merger = fakeMerger(hasAudioOnInspect = true, mergeShouldSucceed = false),
        streamDownloader = { _, target, _, _ ->
          target.writeBytes(byteArrayOf(9, 8, 7))
          Result.success(Unit)
        },
      )

      val req = pinRequest(
        taskId = "pin-merge-fail",
        sourceUrl = "https://www.pinterest.com/pin/8008/",
        selectedFormatId = "v720+a128",
        videoFormatId = "v720",
        audioFormatId = "a128",
        requiresMerge = true,
        tempDir = tempDir,
        outputFileName = "merge_fail",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isFailure)
      val err = res.exceptionOrNull() as AppError
      assertEquals(ErrorCode.MERGE_FAILED, err.code)
      assertTrue(File(tempDir, "pin_video.mp4").exists())
      assertTrue(File(tempDir, "pin_audio.m4a").exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  @Test
  fun `pinterest scenario 9 - post-merge inspector rejecting audio fails with VERIFY_FAILED and preserves temps`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val tempDir = File(context.filesDir, "pin_test_9_${System.nanoTime()}").apply { mkdirs() }
    try {
      val splitMedia = MediaInfoResult(
        sourceUrl = "https://www.pinterest.com/pin/9009/",
        extractorKey = "Pinterest",
        title = "Silent Post-Merge Pin",
        uploader = null,
        thumbnailUrl = null,
        durationSeconds = 10,
        formats = listOf(
          MediaFormatItem("v720", "mp4", "720p", 720, 720, 30, "avc1", "none", 1500.0, 100L, FormatKind.VIDEO_ONLY, "720p", "https://v1.pinimg.com/v.mp4"),
          MediaFormatItem("a128", "m4a", "Audio", null, null, null, "none", "mp4a", 128.0, 50L, FormatKind.AUDIO_ONLY, "audio", "https://v1.pinimg.com/a.m4a"),
        ),
      )

      val provider = createPinterestProvider(
        primaryResult = splitMedia,
        merger = fakeMerger(hasAudioOnInspect = false, mergeShouldSucceed = true),
        streamDownloader = { _, target, _, _ ->
          target.writeBytes(byteArrayOf(4, 5, 6))
          Result.success(Unit)
        },
      )

      val req = pinRequest(
        taskId = "pin-verify-fail",
        sourceUrl = "https://www.pinterest.com/pin/9009/",
        selectedFormatId = "v720+a128",
        videoFormatId = "v720",
        audioFormatId = "a128",
        requiresMerge = true,
        tempDir = tempDir,
        outputFileName = "verify_fail",
      )
      val res = provider.startDownload(req) {}
      assertTrue(res.isFailure)
      val err = res.exceptionOrNull() as AppError
      assertEquals(ErrorCode.VERIFY_FAILED, err.code)
      assertTrue(File(tempDir, "pin_video.mp4").exists())
      assertTrue(File(tempDir, "pin_audio.m4a").exists())
    } finally {
      tempDir.deleteRecursively()
    }
  }

  private fun pinRequest(
    taskId: String,
    sourceUrl: String,
    selectedFormatId: String,
    videoFormatId: String?,
    audioFormatId: String?,
    requiresMerge: Boolean,
    tempDir: File,
    outputFileName: String,
  ): DownloadRequest = DownloadRequest(
    taskId = taskId,
    sourceUrl = sourceUrl,
    title = outputFileName,
    extractorKey = "Pinterest",
    thumbnailUrl = null,
    durationSeconds = 12L,
    preset = QualityPreset.BEST_AVAILABLE,
    selectedFormatId = selectedFormatId,
    videoFormatId = videoFormatId,
    audioFormatId = audioFormatId,
    container = "mp4",
    outputFileName = outputFileName,
    estimatedTotalBytes = 4096L,
    requiresMerge = requiresMerge,
    isAudioOnly = false,
    tempDirPath = tempDir.absolutePath,
    expectsAudio = true,
  )

  private fun createPinterestProvider(
    primaryResult: MediaInfoResult,
    alternateExtract: (suspend (String) -> MediaInfoResult?)? = { null },
    merger: MediaMerger,
    streamDownloader: suspend (String, File, String, (Long, Long?) -> Unit) -> Result<Unit>,
  ): PinterestDownloadProvider {
    val diagnostics = DiagnosticsLog()
    val resolver = PinterestMediaResolver(diagnosticsLog = diagnostics)
    val extractor = PinterestExtractor(
      diagnosticsLog = diagnostics,
      primaryExtract = { primaryResult },
      alternateExtractOverride = alternateExtract,
    )
    return PinterestDownloadProvider(
      resolver = resolver,
      extractor = extractor,
      audioValidator = PinterestAudioValidator(merger),
      mediaMerger = merger,
      diagnosticsLog = diagnostics,
      ytDlpFallbackDownload = { _, _ -> Result.failure(AppError(ErrorCode.EXTRACT_FAILED, "Fallback not expected")) },
      ytDlpPause = { false },
      ytDlpCancel = { false },
      streamDownloaderOverride = streamDownloader,
    )
  }

  private fun fakeMerger(
    hasAudioOnInspect: Boolean,
    mergeShouldSucceed: Boolean,
    onMerge: () -> Unit = {},
  ): MediaMerger = object : MediaMerger {
    override suspend fun merge(videoFile: File, audioFile: File, outputFile: File): Result<File> {
      onMerge()
      if (!mergeShouldSucceed) {
        return Result.failure(AppError(ErrorCode.MERGE_FAILED, "Simulated FFmpeg failure"))
      }
      outputFile.writeBytes(byteArrayOf(10, 20, 30, 40))
      return Result.success(outputFile)
    }

    override suspend fun extractAudio(sourceFile: File, outputFile: File): Result<File> {
      outputFile.writeBytes(byteArrayOf(11, 22, 33))
      return Result.success(outputFile)
    }

    override suspend fun inspect(file: File): MediaInspectionResult {
      return MediaInspectionResult(
        isValid = true,
        hasVideoTrack = !file.name.endsWith(".m4a") && !file.name.endsWith(".mp3"),
        hasAudioTrack = hasAudioOnInspect,
        mimeType = if (file.name.endsWith(".m4a")) "audio/mp4" else "video/mp4",
        durationMillis = 12_000L,
        width = 1080,
        height = 1920,
      )
    }

    override suspend fun cleanupTemporaryFiles(taskTempDir: File) {
      taskTempDir.deleteRecursively()
    }
  }
}
