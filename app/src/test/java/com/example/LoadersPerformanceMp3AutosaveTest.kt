package com.example

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.core.NetworkMonitor
import com.example.data.db.LoadersDatabase
import com.example.data.repository.ComponentRepository
import com.example.data.repository.DownloadRepository
import com.example.data.settings.SettingsDataStore
import com.example.domain.engine.DownloadEngine
import com.example.domain.format.FormatSelectionRules
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.media.MediaInspectionResult
import com.example.domain.media.MediaMerger
import com.example.domain.model.AppSettings
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ComponentRecord
import com.example.domain.model.ComponentType
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ComponentUpdateStrategy
import com.example.domain.model.ContainerPreference
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.domain.model.EngineInfo
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import com.example.domain.updates.UpdatePhase
import com.example.domain.updates.UpdateProgressState
import com.example.download.DownloadQueueManager
import com.example.download.DynamicPermitPool
import com.example.engine.YtDlpDownloadEngine
import com.example.media.FfmpegMediaMerger
import com.example.media.MediaStoreSaver
import com.example.ui.components.DownloadTaskCard
import com.example.ui.components.FormatSelectionSheetContent
import com.example.ui.screens.settings.SettingsScreenContent
import com.example.ui.screens.settings.SettingsUiState
import com.example.ui.screens.settings.SimpleUpdateStatus
import com.example.ui.screens.settings.SimpleUpdateUiState
import com.example.ui.theme.LoadersTheme
import com.example.updates.OfficialComponentUpdateManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LoadersPerformanceMp3AutosaveTest {

  @get:Rule
  val composeTestRule = createComposeRule()

  @Test
  fun `normalizeUrl preserves query params and handles percent escapes cleanly`() {
    val raw = "  HTTPS://YouTube.COM:443/watch?v=dQw4w9&t=42s&q=a%20b%26c  "
    val normalized = YtDlpDownloadEngine.normalizeUrl(raw)
    assertEquals("https://youtube.com/watch?v=dQw4w9&t=42s&q=a%20b%26c", normalized)
    assertNull(YtDlpDownloadEngine.normalizeUrl("ftp://invalid.org/file"))
  }

  @Test
  fun `single flight extraction deduplicates concurrent calls, tolerates single caller cancel, and respects fresh refresh`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val calls = AtomicInteger(0)
    val gate = CompletableDeferred<Unit>()
    val secondBatchGate = CompletableDeferred<Unit>()

    val engine = YtDlpDownloadEngine(
      context = context,
      diagnosticsLog = DiagnosticsLog(),
      mediaMerger = FfmpegMediaMerger(context, DiagnosticsLog()),
      extractExecutorOverride = { url ->
        val n = calls.incrementAndGet()
        if (n == 1) gate.await() else secondBatchGate.await()
        MediaInfoResult(
          sourceUrl = url,
          extractorKey = "youtube",
          title = "Extracted #$n",
          uploader = "Tester",
          thumbnailUrl = null,
          durationSeconds = 60,
          formats = listOf(
            MediaFormatItem("22", "mp4", "720p", 720, 1280, 30, "avc1", "mp4a", 1500.0, 20_000_000L, FormatKind.VIDEO_WITH_AUDIO, "720p"),
          ),
        )
      },
    )

    val firstCaller = async { engine.extractMedia("https://EXAMPLE.com/watch?v=99") }
    val secondCaller = async { engine.extractMedia("https://example.com/watch?v=99") }
    delay(40)
    // Cancel caller 1 only — caller 2 must still receive result without re-extracting
    firstCaller.cancel()
    gate.complete(Unit)

    val result2 = secondCaller.await()
    assertEquals("Extracted #1", result2.title)
    assertEquals(1, calls.get())

    // Subsequent normal extract hits cache
    val cached = engine.extractMedia("https://example.com/watch?v=99")
    assertEquals("Extracted #1", cached.title)
    assertEquals(1, calls.get())

    // extractMediaFresh forces a second extraction
    secondBatchGate.complete(Unit)
    val fresh = engine.extractMediaFresh("https://example.com/watch?v=99")
    assertEquals("Extracted #2", fresh.title)
    assertEquals(2, calls.get())
  }

  @Test
  fun `dynamic permit pool resizes up, shrinks down without leaking, and releases on cancel`() = runBlocking {
    val pool = DynamicPermitPool(initialLimit = 1)
    val active = AtomicInteger(0)
    val maxSeen = AtomicInteger(0)

    val gate1 = CompletableDeferred<Unit>()
    val j1 = launch {
      pool.withPermit {
        val now = active.incrementAndGet()
        maxSeen.set(maxOf(maxSeen.get(), now))
        gate1.await()
        active.decrementAndGet()
      }
    }
    delay(30)
    assertEquals(1, active.get())

    val acquired2 = CompletableDeferred<Unit>()
    val j2 = launch {
      pool.withPermit {
        acquired2.complete(Unit)
        val now = active.incrementAndGet()
        maxSeen.set(maxOf(maxSeen.get(), now))
        delay(50)
        active.decrementAndGet()
      }
    }
    delay(30)
    // While limit is 1, j2 is blocked
    assertFalse(acquired2.isCompleted)

    // Resizing up to 2 immediately wakes j2
    pool.setLimit(2)
    acquired2.await()
    assertEquals(2, maxSeen.get())

    // Resizing down to 1 and cancelling waiting j3 leaves pool clean
    pool.setLimit(1)
    val j3 = launch {
      pool.withPermit { delay(100) }
    }
    delay(20)
    j3.cancel()
    gate1.complete(Unit)
    j1.join()
    j2.join()
    j3.join()

    // Ensure final permit can be acquired cleanly with no leak
    var finalAcquired = false
    pool.withPermit { finalAcquired = true }
    assertTrue(finalAcquired)
  }

  @Test
  fun `format selection and media rules handle MP3 encoding vs M4A and silent video policy`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val diagnostics = DiagnosticsLog()
    val merger = FfmpegMediaMerger(context, diagnostics)

    // 1. Silent video-only source (like Pinterest GIF/video without audio)
    val silentFormats = listOf(
      MediaFormatItem("v1", "mp4", "1080p", 1080, 1920, 30, "avc1", "none", 2200.0, 10_000_000L, FormatKind.VIDEO_ONLY, "1080p"),
    )
    val silentMedia = MediaInfoResult(
      sourceUrl = "https://pinterest.com/pin/123",
      extractorKey = "Pinterest",
      title = "Silent Pin",
      uploader = null,
      thumbnailUrl = null,
      durationSeconds = 12,
      formats = silentFormats,
    )
    assertFalse(FormatSelectionRules.hasAnyAudioSource(silentMedia))
    assertNull(
      FormatSelectionRules.resolvePreset(
        mediaInfo = silentMedia,
        preset = QualityPreset.BEST_AVAILABLE,
        preferredContainer = ContainerPreference.AUTO,
        includeAudioWithVideo = true,
      ),
    )
    val mutedSelection = FormatSelectionRules.resolvePreset(
      mediaInfo = silentMedia,
      preset = QualityPreset.BEST_AVAILABLE,
      preferredContainer = ContainerPreference.AUTO,
      includeAudioWithVideo = false,
    )
    assertNotNull(mutedSelection)
    assertFalse(mutedSelection!!.expectsAudio)

    // 2. MP3 conversion selection & MIME type
    val m4aMedia = MediaInfoResult(
      sourceUrl = "https://example.org/song",
      extractorKey = "youtube",
      title = "Track",
      uploader = null,
      thumbnailUrl = null,
      durationSeconds = 90,
      formats = listOf(
        MediaFormatItem("140", "m4a", "Audio", null, null, null, null, "mp4a", 128.0, 2_000_000L, FormatKind.AUDIO_ONLY, "medium"),
      ),
    )
    val mp3Selection = FormatSelectionRules.resolvePreset(
      mediaInfo = m4aMedia,
      preset = QualityPreset.AUDIO_ONLY,
      preferredContainer = ContainerPreference.AUTO,
      audioOutputFormat = AudioOutputFormat.MP3,
    )
    assertNotNull(mp3Selection)
    assertEquals("mp3", mp3Selection!!.container)
    assertEquals(AudioOutputFormat.MP3, mp3Selection.audioOutputFormat)
    assertTrue(mp3Selection.requiresMerge)
    assertEquals("audio/mpeg", MediaStoreSaver.mimeTypeForExtension("mp3", isAudioOnly = true))

    // 3. Engine refuses to fall back to M4A when MP3 encoding fails
    val tempRoot = File(context.cacheDir, "mp3_fail_${System.nanoTime()}").apply { mkdirs() }
    try {
      File(tempRoot, "media.m4a").writeBytes(ByteArray(256) { 2 })
      val failingMp3Merger = object : MediaMerger {
        override suspend fun merge(videoFile: File, audioFile: File, outputFile: File) = Result.success(outputFile)
        override suspend fun extractAudio(inputFile: File, outputFile: File): Result<File> {
          return Result.failure(AppError(ErrorCode.MP3_ENCODING_FAILED, "lame unavailable"))
        }
        override suspend fun inspect(file: File) = MediaInspectionResult(true, false, true, 90_000L, "audio/mp4", null, null)
        override suspend fun cleanupTemporaryFiles(taskTempDir: File) {}
      }
      val engine = YtDlpDownloadEngine(context, diagnostics, failingMp3Merger)
      val mp3Req = DownloadRequest(
        taskId = "t-mp3-fail",
        sourceUrl = "https://example.org/song",
        title = "Track",
        extractorKey = "youtube",
        thumbnailUrl = null,
        durationSeconds = 90,
        preset = QualityPreset.AUDIO_ONLY,
        selectedFormatId = "140",
        videoFormatId = null,
        audioFormatId = "140",
        container = "mp3",
        outputFileName = "track",
        estimatedTotalBytes = 2000L,
        requiresMerge = true,
        isAudioOnly = true,
        tempDirPath = tempRoot.absolutePath,
        isResume = false,
        qualityLabel = "Audio (MP3)",
        expectsAudio = true,
        audioOutputFormat = AudioOutputFormat.MP3,
      )
      val res = engine.finalizeProducedMedia(mp3Req, tempRoot) {}
      assertTrue(res.isFailure)
      assertEquals(ErrorCode.MP3_ENCODING_FAILED, (res.exceptionOrNull() as AppError).code)

      // 4. Genuine MP3 stream with ID3 header passes header check & parseFfprobeJson
      val validMp3 = File(tempRoot, "valid.mp3").apply {
        writeBytes(byteArrayOf('I'.code.toByte(), 'D'.code.toByte(), '3'.code.toByte(), 3, 0, 0) + ByteArray(64))
      }
      assertTrue(
        merger.isRealMp3File(
          validMp3,
          MediaInspectionResult(true, false, true, 45_000L, "audio/mpeg", null, null),
        ),
      )
      val fakeMp3 = File(tempRoot, "fake.mp3").apply { writeBytes(ByteArray(64) { 0 }) }
      assertFalse(
        merger.isRealMp3File(
          fakeMp3,
          MediaInspectionResult(true, false, true, 45_000L, "audio/mp4", null, null),
        ),
      )
      val probeMp3 = merger.parseFfprobeJson(
        """{"streams":[{"codec_type":"audio","codec_name":"mp3"}],"format":{"duration":"45.0"}}""",
        "mp3",
      )
      assertTrue(probeMp3.isValid)
      assertTrue(probeMp3.hasAudioTrack)
      assertEquals("audio/mpeg", probeMp3.mimeType)
    } finally {
      tempRoot.deleteRecursively()
    }
  }

  @Test
  fun `queue manager rebuilds expired task on re-extract, rejects silent video when audio expected, and respects autoSaveToDevice off`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val db = Room.inMemoryDatabaseBuilder(context, LoadersDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val repo = DownloadRepository(db.downloadTaskDao())
    val settingsStore = SettingsDataStore(context)
    val diagnostics = DiagnosticsLog()
    val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
    val activeNet = cm.activeNetwork ?: org.robolectric.shadows.ShadowNetwork.newInstance(1)
    Shadows.shadowOf(cm).setDefaultNetworkActive(true)
    val caps = ShadowNetworkCapabilities.newInstance()
    Shadows.shadowOf(caps).apply {
      addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
      addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
      addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
      addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
    }
    Shadows.shadowOf(cm).setNetworkCapabilities(activeNet, caps)
    val networkMonitor = NetworkMonitor(context)
    assertTrue("Expected Robolectric test network to be online", networkMonitor.isOnline())
    val mediaStoreSaver = MediaStoreSaver(context)
    val tempDirs = ArrayList<File>()

    try {
      // Configure autoSaveToDevice = false and reset after test
      settingsStore.setAutoSaveToDevice(false)
      settingsStore.setWifiOnlyDownloads(false)

      var startCount = 0
      var extractFreshCalls = 0

      val fakeEngine = object : DownloadEngine {
        override suspend fun initialize() = EngineInfo(true, "2026.01.01", "0.18.1", "0.18.1", "quickjs")
        override suspend fun getEngineInfo() = initialize()
        override suspend fun refreshYtDlpVersion() = "2026.01.01"
        override suspend fun extractMedia(url: String) = extractMediaFresh(url)
        override suspend fun listFormats(url: String) = extractMediaFresh(url).formats
        override suspend fun extractMediaFresh(url: String): MediaInfoResult {
          extractFreshCalls++
          return MediaInfoResult(
            sourceUrl = url,
            extractorKey = "youtube",
            title = "Refreshed Clip",
            uploader = "Creator",
            thumbnailUrl = null,
            durationSeconds = 30L,
            formats = listOf(
              MediaFormatItem("22", "mp4", "720p", 720, 1280, 30, "avc1", "mp4a", 1200.0, 2048L, FormatKind.VIDEO_WITH_AUDIO, "720p"),
            ),
          )
        }
        override suspend fun startDownload(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit): Result<String> {
          startCount++
          if (startCount == 1) {
            return Result.failure(AppError(ErrorCode.URL_EXPIRED, "HTTP 403 stale URL"))
          }
          val dir = File(request.tempDirPath).apply { mkdirs() }
          tempDirs.add(dir)
          val out = File(dir, "media.${request.container}").apply { writeBytes(ByteArray(512) { 7 }) }
          return Result.success(out.absolutePath)
        }
        override suspend fun resume(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit) =
          startDownload(request, onProgress)
        override suspend fun pause(taskId: String) = true
        override suspend fun cancel(taskId: String) = true
        override fun observeProgress(taskId: String): Flow<DownloadProgressEvent> = emptyFlow()
      }

      val fakeMerger = object : MediaMerger {
        override suspend fun merge(videoFile: File, audioFile: File, outputFile: File) = Result.success(outputFile)
        override suspend fun extractAudio(inputFile: File, outputFile: File) = Result.success(outputFile)
        override suspend fun inspect(file: File): MediaInspectionResult {
          return if (file.name.contains("silent")) {
            MediaInspectionResult(true, hasVideoTrack = true, hasAudioTrack = false, 15_000L, "video/mp4", 720, 1280)
          } else {
            MediaInspectionResult(true, hasVideoTrack = true, hasAudioTrack = true, 30_000L, "video/mp4", 1280, 720)
          }
        }
        override suspend fun cleanupTemporaryFiles(taskTempDir: File) {
          taskTempDir.deleteRecursively()
        }
      }

      val qm = DownloadQueueManager(
        context = context,
        downloadRepository = repo,
        settingsDataStore = settingsStore,
        downloadEngine = fakeEngine,
        mediaMerger = fakeMerger,
        mediaStoreSaver = mediaStoreSaver,
        networkMonitor = networkMonitor,
        diagnosticsLog = diagnostics,
      )

      // 1. Expired URL triggers extractMediaFresh + rebuild to format "22" + stays in app storage because autoSaveToDevice = false
      val taskId = "task-rebuild-1"
      val dir1 = File(context.filesDir, "downloads_temp/$taskId").apply { mkdirs() }
      tempDirs.add(dir1)
      repo.upsert(
        DownloadTaskRecord(
          id = taskId,
          sourceUrl = "https://example.org/video/1",
          extractorKey = "youtube",
          title = "Clip",
          thumbnailUrl = null,
          durationSeconds = 30L,
          selectedFormatId = "137+140",
          videoFormatId = "137",
          audioFormatId = "140",
          container = "mp4",
          qualityLabel = "1080p · MP4",
          isAudioOnly = false,
          requiresMerge = true,
          outputFileName = "clip_1",
          temporaryFilePath = dir1.absolutePath,
          finalUri = null,
          status = DownloadStatus.QUEUED,
          progressPercent = 0f,
          downloadedBytes = 0L,
          estimatedTotalBytes = 4096L,
          speedBytesPerSecond = null,
          etaSeconds = null,
          supportsResume = true,
          createdAt = 1L,
          updatedAt = 1L,
          lastErrorCode = null,
          lastErrorMessage = null,
          expectsAudio = true,
          preset = QualityPreset.BEST_AVAILABLE,
          audioOutputFormat = AudioOutputFormat.M4A,
        ),
      )

      qm.executeSingleTask(taskId, isResume = false)

      val updated = repo.getTask(taskId)!!
      assertEquals(1, extractFreshCalls)
      assertEquals("22", updated.selectedFormatId)
      assertEquals(DownloadStatus.COMPLETED, updated.status)
      assertNull(updated.finalUri)
      assertNotNull(qm.findStagedMediaFile(updated))
      assertNotNull(qm.getPlayableUriString(updated))

      // Manually export staged file to device folder
      val saveRes = qm.saveTaskToDevice(taskId)
      assertTrue(saveRes.isSuccess)
      val savedTask = repo.getTask(taskId)!!
      assertNotNull(savedTask.finalUri)

      // 2. Silent video-only inspection when user expected audio fails cleanly with SOURCE_NO_AUDIO after re-extract check
      val silentEngine = object : DownloadEngine {
        override suspend fun initialize() = EngineInfo(true, "2026.01.01", "0.18.1", "0.18.1", "quickjs")
        override suspend fun getEngineInfo() = initialize()
        override suspend fun refreshYtDlpVersion() = "2026.01.01"
        override suspend fun listFormats(url: String) = extractMedia(url).formats
        override suspend fun extractMedia(url: String) = MediaInfoResult(
          sourceUrl = url,
          extractorKey = "Pinterest",
          title = "Silent Pin",
          uploader = null,
          thumbnailUrl = null,
          durationSeconds = 10L,
          formats = listOf(
            MediaFormatItem("v0", "mp4", "720p", 720, 720, 30, "avc1", "none", 900.0, 1024L, FormatKind.VIDEO_ONLY, "720p"),
          ),
        )
        override suspend fun startDownload(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit): Result<String> {
          val dir = File(request.tempDirPath).apply { mkdirs() }
          tempDirs.add(dir)
          val out = File(dir, "silent.mp4").apply { writeBytes(ByteArray(256) { 1 }) }
          return Result.success(out.absolutePath)
        }
        override suspend fun resume(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit) =
          startDownload(request, onProgress)
        override suspend fun pause(taskId: String) = true
        override suspend fun cancel(taskId: String) = true
        override fun observeProgress(taskId: String): Flow<DownloadProgressEvent> = emptyFlow()
      }

      val qmSilent = DownloadQueueManager(
        context = context,
        downloadRepository = repo,
        settingsDataStore = settingsStore,
        downloadEngine = silentEngine,
        mediaMerger = fakeMerger,
        mediaStoreSaver = mediaStoreSaver,
        networkMonitor = networkMonitor,
        diagnosticsLog = diagnostics,
      )
      val silentId = "task-silent-pin"
      val dirSilent = File(context.filesDir, "downloads_temp/$silentId").apply { mkdirs() }
      tempDirs.add(dirSilent)
      repo.upsert(
        updated.copy(
          id = silentId,
          sourceUrl = "https://pinterest.com/pin/999",
          extractorKey = "Pinterest",
          selectedFormatId = "v0",
          videoFormatId = "v0",
          audioFormatId = null,
          requiresMerge = false,
          temporaryFilePath = dirSilent.absolutePath,
          finalUri = null,
          status = DownloadStatus.QUEUED,
          expectsAudio = true,
        ),
      )
      qmSilent.executeSingleTask(silentId, isResume = false)
      val failedSilent = repo.getTask(silentId)!!
      assertEquals(DownloadStatus.FAILED, failedSilent.status)
      assertEquals(ErrorCode.SOURCE_NO_AUDIO.name, failedSilent.lastErrorCode)
    } finally {
      settingsStore.setAutoSaveToDevice(true)
      db.close()
      tempDirs.forEach { it.deleteRecursively() }
    }
  }

  @Test
  fun `component update manager uses 256KB buffer, emits live phases, resumes 206 matching ETag, and restarts on ETag change`() = runBlocking {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals(256 * 1024, OfficialComponentUpdateManager.UPDATE_BUFFER_BYTES)

    val db = Room.inMemoryDatabaseBuilder(context, LoadersDatabase::class.java)
      .allowMainThreadQueries()
      .build()
    val componentRepo = ComponentRepository(db.componentDao())
    val downloadRepo = DownloadRepository(db.downloadTaskDao())

    val fullPayload = ("#!/usr/bin/env python3\n".toByteArray() + ByteArray(120_000) { (it % 97).toByte() })
    val expectedSha = OfficialComponentUpdateManager.computeSha256(
      File.createTempFile("sha_ref", ".bin").apply {
        writeBytes(fullPayload)
        deleteOnExit()
      },
    )

    var etagToReturn = "\"v1-etag\""
    var sawRangeHeader: String? = null
    val interceptor = Interceptor { chain ->
      val req = chain.request()
      val range = req.header("Range")
      sawRangeHeader = range
      if (range != null && etagToReturn == "\"v1-etag\"") {
        val offset = range.removePrefix("bytes=").removeSuffix("-").toInt()
        val slice = fullPayload.copyOfRange(offset, fullPayload.size)
        Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(206)
          .message("Partial Content")
          .header("Accept-Ranges", "bytes")
          .header("ETag", etagToReturn)
          .header("Content-Range", "bytes $offset-${fullPayload.size - 1}/${fullPayload.size}")
          .header("Content-Length", slice.size.toString())
          .body(slice.toResponseBody("application/octet-stream".toMediaType()))
          .build()
      } else if (range != null && etagToReturn != "\"v1-etag\"") {
        // Mismatched ETag on 206 -> manager must reject & re-fetch clean from byte 0
        val slice = fullPayload.copyOfRange(10, fullPayload.size)
        Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(206)
          .message("Partial Content")
          .header("Accept-Ranges", "bytes")
          .header("ETag", etagToReturn)
          .header("Content-Range", "bytes 10-${fullPayload.size - 1}/${fullPayload.size}")
          .body(slice.toResponseBody("application/octet-stream".toMediaType()))
          .build()
      } else {
        Response.Builder()
          .request(req)
          .protocol(Protocol.HTTP_1_1)
          .code(200)
          .message("OK")
          .header("Accept-Ranges", "bytes")
          .header("ETag", etagToReturn)
          .header("Content-Length", fullPayload.size.toString())
          .body(fullPayload.toResponseBody("application/octet-stream".toMediaType()))
          .build()
      }
    }

    val client = OkHttpClient.Builder().addInterceptor(interceptor).build()
    val stubEngine = object : DownloadEngine {
      override suspend fun initialize() = EngineInfo(true, "bundled", "0.18.1", "0.18.1", "quickjs")
      override suspend fun getEngineInfo() = initialize()
      override suspend fun refreshYtDlpVersion() = "2026.12.14"
      override suspend fun extractMedia(url: String) = throw UnsupportedOperationException()
      override suspend fun listFormats(url: String) = emptyList<MediaFormatItem>()
      override suspend fun startDownload(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit) = Result.failure<String>(Exception())
      override suspend fun resume(request: DownloadRequest, onProgress: suspend (DownloadProgressEvent) -> Unit) = Result.failure<String>(Exception())
      override suspend fun pause(taskId: String) = true
      override suspend fun cancel(taskId: String) = true
      override fun observeProgress(taskId: String): Flow<DownloadProgressEvent> = emptyFlow()
    }

    val manager = OfficialComponentUpdateManager(
      context = context,
      componentRepository = componentRepo,
      downloadRepository = downloadRepo,
      downloadEngine = stubEngine,
      networkMonitor = NetworkMonitor(context),
      diagnosticsLog = DiagnosticsLog(),
      customHttpClient = client,
    )

    val assetUrl = "https://github.com/yt-dlp/yt-dlp/releases/download/2026.12.14/yt-dlp"
    componentRepo.upsert(
      ComponentRecord(
        componentId = OfficialComponentUpdateManager.ID_YT_DLP,
        displayName = "yt-dlp",
        installedVersion = "2026.01.01",
        latestKnownVersion = "2026.12.14",
        sourceRepository = "https://github.com/yt-dlp/yt-dlp",
        releasePageUrl = "https://github.com/yt-dlp/yt-dlp/releases",
        lastCheckedAt = System.currentTimeMillis(),
        lastUpdatedAt = null,
        updateStatus = ComponentUpdateStatus.UPDATE_AVAILABLE,
        checksum = expectedSha,
        componentType = ComponentType.YT_DLP,
        updateStrategy = ComponentUpdateStrategy.RUNTIME_UPDATABLE,
        downloadAssetUrl = assetUrl,
        updateSizeBytes = fullPayload.size.toLong(),
      ),
    )

    val stageDir = File(context.filesDir, "updates/staging/${OfficialComponentUpdateManager.ID_YT_DLP}").apply { mkdirs() }
    try {
      // Seed partial file + matching ETag metadata -> should send Range: bytes=4096- and append
      val partialBytes = 4096
      File(stageDir, "staged_update.part").writeBytes(fullPayload.copyOfRange(0, partialBytes))
      File(stageDir, "staged_update.meta.json").writeText(
        """{"url":"$assetUrl","etag":"\"v1-etag\"","acceptRanges":true,"totalBytes":${fullPayload.size}}""",
      )

      val observedPhases = mutableListOf<UpdatePhase>()
      val collectJob = launch {
        manager.updateProgress.collect { state ->
          if (state.phase != UpdatePhase.IDLE && observedPhases.lastOrNull() != state.phase) {
            observedPhases.add(state.phase)
          }
        }
      }

      val dl1 = manager.downloadUpdate(OfficialComponentUpdateManager.ID_YT_DLP)
      assertTrue(dl1.isSuccess)
      assertEquals("bytes=$partialBytes-", sawRangeHeader)

      val verify1 = manager.verifyUpdate(OfficialComponentUpdateManager.ID_YT_DLP)
      assertTrue(verify1.isSuccess)
      val finalProgress = manager.updateProgress.first()
      assertEquals(UpdatePhase.VERIFYING, finalProgress.phase)
      collectJob.cancel()
      assertTrue(UpdatePhase.DOWNLOADING in observedPhases)
      assertTrue(UpdatePhase.VERIFYING in observedPhases)

      // Now test ETag mismatch discards stale partial and downloads cleanly from byte 0
      etagToReturn = "\"v2-changed-etag\""
      File(stageDir, "staged_update.part").writeBytes(ByteArray(1024) { 99 })
      File(stageDir, "staged_update.meta.json").writeText(
        """{"url":"$assetUrl","etag":"\"v1-etag\"","acceptRanges":true,"totalBytes":${fullPayload.size}}""",
      )
      val dl2 = manager.downloadUpdate(OfficialComponentUpdateManager.ID_YT_DLP)
      assertTrue(dl2.isSuccess)
      val verify2 = manager.verifyUpdate(OfficialComponentUpdateManager.ID_YT_DLP)
      assertTrue(verify2.isSuccess)
    } finally {
      db.close()
      stageDir.deleteRecursively()
    }
  }

  @Test
  fun `room migration 1 to 2 adds expectsAudio, preset, and audioOutputFormat columns with safe defaults`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val dbName = "migration_test_${System.nanoTime()}.db"
    try {
      // Create v1 schema manually
      val config = SupportSQLiteOpenHelper.Configuration.builder(context)
        .name(dbName)
        .callback(object : SupportSQLiteOpenHelper.Callback(1) {
          override fun onCreate(db: SupportSQLiteDatabase) {
            db.execSQL(
              """
              CREATE TABLE IF NOT EXISTS `download_tasks` (
                `id` TEXT NOT NULL,
                `sourceUrl` TEXT NOT NULL,
                `extractorKey` TEXT NOT NULL,
                `title` TEXT NOT NULL,
                `thumbnailUrl` TEXT,
                `durationSeconds` INTEGER,
                `selectedFormatId` TEXT NOT NULL,
                `videoFormatId` TEXT,
                `audioFormatId` TEXT,
                `container` TEXT NOT NULL,
                `qualityLabel` TEXT NOT NULL,
                `isAudioOnly` INTEGER NOT NULL,
                `requiresMerge` INTEGER NOT NULL,
                `outputFileName` TEXT NOT NULL,
                `temporaryFilePath` TEXT NOT NULL,
                `finalUri` TEXT,
                `status` TEXT NOT NULL,
                `progressPercent` REAL NOT NULL,
                `downloadedBytes` INTEGER NOT NULL,
                `estimatedTotalBytes` INTEGER,
                `speedBytesPerSecond` INTEGER,
                `etaSeconds` INTEGER,
                `supportsResume` INTEGER NOT NULL,
                `createdAt` INTEGER NOT NULL,
                `updatedAt` INTEGER NOT NULL,
                `lastErrorCode` TEXT,
                `lastErrorMessage` TEXT,
                PRIMARY KEY(`id`)
              )
              """.trimIndent(),
            )
            db.execSQL(
              """
              INSERT INTO download_tasks VALUES (
                'legacy-1', 'https://example.org/v', 'youtube', 'Legacy', NULL, 60,
                '22', '22', NULL, 'mp4', '720p', 0, 0, 'legacy', '', NULL,
                'COMPLETED', 100.0, 1000, 1000, NULL, 0, 1, 10, 20, NULL, NULL
              )
              """.trimIndent(),
            )
          }
          override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
        })
        .build()
      val helper = FrameworkSQLiteOpenHelperFactory().create(config)
      val v1Db = helper.writableDatabase
      LoadersDatabase.MIGRATION_1_2.migrate(v1Db)
      v1Db.query("SELECT expectsAudio, preset, audioOutputFormat FROM download_tasks WHERE id='legacy-1'").use { cursor ->
        assertTrue(cursor.moveToFirst())
        assertEquals(1, cursor.getInt(0))
        assertEquals("BEST_AVAILABLE", cursor.getString(1))
        assertEquals("M4A", cursor.getString(2))
      }
      helper.close()
    } finally {
      context.deleteDatabase(dbName)
    }
  }

  @Test
  fun `format sheet supports MP3 selector in audio mode and muted toggle for silent video sources`() {
    var pickedSelection: ResolvedFormatSelection? = null
    val silentPin = MediaInfoResult(
      sourceUrl = "https://pinterest.com/pin/10",
      extractorKey = "Pinterest",
      title = "Animated Pin",
      uploader = null,
      thumbnailUrl = null,
      durationSeconds = 8L,
      formats = listOf(
        MediaFormatItem("v0", "mp4", "720p", 720, 720, 30, "avc1", "none", 1200.0, 2_000_000L, FormatKind.VIDEO_ONLY, "720p"),
      ),
    )

    composeTestRule.setContent {
      LoadersTheme {
        FormatSelectionSheetContent(
          mediaInfo = silentPin,
          defaultPreset = QualityPreset.BEST_AVAILABLE,
          preferredContainer = ContainerPreference.AUTO,
          saveDestinationLabel = "Downloads/LOADERS",
          onDismiss = {},
          onStartDownload = { sel, _ -> pickedSelection = sel },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("format_no_audio_warning_banner").assertIsDisplayed()
    composeTestRule.onNodeWithTag("start_download_button").assertIsNotEnabled()
    composeTestRule.onNodeWithTag("include_audio_switch").performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("start_download_button").assertIsEnabled().performClick()
    composeTestRule.waitForIdle()
    assertNotNull(pickedSelection)
    assertFalse(pickedSelection!!.expectsAudio)
  }

  @Test
  fun `format sheet audio mode selects MP3 cleanly`() {
    var pickedSelection: ResolvedFormatSelection? = null
    val audioMedia = MediaInfoResult(
      sourceUrl = "https://example.org/song",
      extractorKey = "youtube",
      title = "Track",
      uploader = "Artist",
      thumbnailUrl = null,
      durationSeconds = 180L,
      formats = listOf(
        MediaFormatItem("137", "mp4", "1080p", 1080, 1920, 30, "avc1", null, 3000.0, 40_000_000L, FormatKind.VIDEO_ONLY, "1080p"),
        MediaFormatItem("140", "m4a", "Audio", null, null, null, null, "mp4a", 128.0, 3_000_000L, FormatKind.AUDIO_ONLY, "medium"),
      ),
    )

    composeTestRule.setContent {
      LoadersTheme {
        FormatSelectionSheetContent(
          mediaInfo = audioMedia,
          defaultPreset = QualityPreset.AUDIO_ONLY,
          preferredContainer = ContainerPreference.AUTO,
          saveDestinationLabel = "Downloads/LOADERS",
          onDismiss = {},
          onStartDownload = { sel, _ -> pickedSelection = sel },
          defaultAudioFormat = AudioOutputFormat.M4A,
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("audio_format_chip_mp3").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("start_download_button").performClick()
    composeTestRule.waitForIdle()
    assertEquals("mp3", pickedSelection?.container)
    assertEquals(AudioOutputFormat.MP3, pickedSelection?.audioOutputFormat)
  }

  @Test
  fun `settings screen shows auto save toggle, MP3 selector, and live update progress`() {
    var autoSaveValue = true
    var chosenAudioFormat = AudioOutputFormat.M4A

    composeTestRule.setContent {
      LoadersTheme {
        SettingsScreenContent(
          uiState = SettingsUiState(
            settings = AppSettings(autoSaveToDevice = true, audioOutputFormat = AudioOutputFormat.M4A),
            updates = SimpleUpdateUiState(
              status = SimpleUpdateStatus.UPDATING,
              progress = UpdateProgressState(
                componentId = OfficialComponentUpdateManager.ID_YT_DLP,
                phase = UpdatePhase.DOWNLOADING,
                bytesDownloaded = 1_500_000L,
                totalBytes = 3_000_000L,
                speedBytesPerSecond = 500_000L,
              ),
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
          onSetAudioOutputFormat = { chosenAudioFormat = it },
          onSetAutoSaveToDevice = { autoSaveValue = it },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_auto_save_switch"))
    composeTestRule.onNodeWithTag("settings_auto_save_switch").performClick()
    composeTestRule.waitForIdle()
    assertFalse(autoSaveValue)
    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_audio_format_mp3"))
    composeTestRule.onNodeWithTag("settings_audio_format_mp3").performClick()
    composeTestRule.waitForIdle()
    assertEquals(AudioOutputFormat.MP3, chosenAudioFormat)

    composeTestRule.onNodeWithTag("settings_lazy_list")
      .performScrollToNode(hasTestTag("settings_update_progress_section"))
    composeTestRule.onNodeWithTag("settings_update_progress_section").assertIsDisplayed()
    composeTestRule.onNodeWithTag("settings_update_progress_label").assertIsDisplayed()
  }

  @Test
  fun `completed task card without auto save displays pending badge and Save to device CTA`() {
    var savedTaskId: String? = null
    val pendingTask = DownloadTaskRecord(
      id = "task-app-local-1",
      sourceUrl = "https://example.org/v",
      extractorKey = "youtube",
      title = "App Storage Video",
      thumbnailUrl = null,
      durationSeconds = 30L,
      selectedFormatId = "22",
      videoFormatId = "22",
      audioFormatId = null,
      container = "mp4",
      qualityLabel = "720p · MP4",
      isAudioOnly = false,
      requiresMerge = false,
      outputFileName = "app_storage_video",
      temporaryFilePath = "/tmp/app_storage",
      finalUri = null,
      status = DownloadStatus.COMPLETED,
      progressPercent = 100f,
      downloadedBytes = 10_000_000L,
      estimatedTotalBytes = 10_000_000L,
      speedBytesPerSecond = null,
      etaSeconds = 0L,
      supportsResume = true,
      createdAt = 1_700_000_000_000L,
      updatedAt = 1_700_000_005_000L,
      lastErrorCode = null,
      lastErrorMessage = null,
    )

    composeTestRule.setContent {
      LoadersTheme {
        DownloadTaskCard(
          task = pendingTask,
          onPause = {},
          onResume = {},
          onRetry = {},
          onCancel = {},
          onOpen = {},
          onShare = {},
          onRequestDelete = {},
          hasPendingLocalFile = true,
          onSaveToDevice = { savedTaskId = it.id },
        )
      }
    }

    composeTestRule.waitForIdle()
    composeTestRule.onNodeWithTag("pending_device_save_label_task-app-local-1").assertIsDisplayed()
    composeTestRule.onNodeWithTag("save_to_device_button_task-app-local-1").assertIsDisplayed().performClick()
    composeTestRule.waitForIdle()
    assertEquals("task-app-local-1", savedTaskId)
  }
}
