package com.example

import android.content.Context
import com.example.core.DiagnosticsLog
import com.example.core.NetworkMonitor
import com.example.data.db.LoadersDatabase
import com.example.data.repository.ComponentRepository
import com.example.data.repository.DownloadRepository
import com.example.data.settings.SettingsDataStore
import com.example.domain.engine.DownloadEngine
import com.example.domain.media.MediaMerger
import com.example.domain.updates.ComponentUpdateManager
import com.example.download.DownloadQueueManager
import com.example.engine.YtDlpDownloadEngine
import com.example.engine.pinterest.PinterestAudioValidator
import com.example.engine.pinterest.PinterestDownloadProvider
import com.example.engine.pinterest.PinterestExtractor
import com.example.engine.pinterest.PinterestMediaResolver
import com.example.engine.routing.GenericYtDlpProvider
import com.example.engine.routing.RoutedDownloadEngine
import com.example.engine.youtube.YouTubeDownloadProvider
import com.example.engine.youtube.YouTubeFragmentPolicy
import com.example.media.FfmpegMediaMerger
import com.example.media.MediaStoreSaver
import com.example.updates.OfficialComponentUpdateManager
import com.example.updates.PlatformLogoRepository

class AppContainer(context: Context) {
  private val appContext = context.applicationContext

  val diagnosticsLog = DiagnosticsLog()
  val networkMonitor = NetworkMonitor(appContext)
  val database = LoadersDatabase.getInstance(appContext)
  val settingsDataStore = SettingsDataStore(appContext)

  val downloadRepository = DownloadRepository(database.downloadTaskDao())
  val componentRepository = ComponentRepository(database.componentDao())

  val mediaMerger: MediaMerger = FfmpegMediaMerger(appContext, diagnosticsLog)
  val mediaStoreSaver = MediaStoreSaver(appContext)

  private val ytDlpEngine = YtDlpDownloadEngine(appContext, diagnosticsLog, mediaMerger)
  private val youTubeFragmentPolicy = YouTubeFragmentPolicy(appContext, networkMonitor)
  private val youTubeProvider = YouTubeDownloadProvider(
    ytDlpEngine = ytDlpEngine,
    fragmentPolicy = youTubeFragmentPolicy,
    diagnosticsLog = diagnosticsLog,
  )
  private val pinterestMediaResolver = PinterestMediaResolver(diagnosticsLog = diagnosticsLog)
  private val pinterestExtractor = PinterestExtractor(
    diagnosticsLog = diagnosticsLog,
    primaryExtract = { url -> ytDlpEngine.extractMediaFresh(url) },
  )
  private val pinterestAudioValidator = PinterestAudioValidator(mediaMerger = mediaMerger)
  private val pinterestProvider = PinterestDownloadProvider(
    resolver = pinterestMediaResolver,
    extractor = pinterestExtractor,
    audioValidator = pinterestAudioValidator,
    mediaMerger = mediaMerger,
    diagnosticsLog = diagnosticsLog,
    ytDlpFallbackDownload = { req, onProg -> ytDlpEngine.startDownload(req, onProg) },
    ytDlpPause = { taskId -> ytDlpEngine.pause(taskId) },
    ytDlpCancel = { taskId -> ytDlpEngine.cancel(taskId) },
  )
  private val genericProvider = GenericYtDlpProvider(ytDlpEngine)

  val downloadEngine: DownloadEngine = RoutedDownloadEngine(
    ytDlpEngine = ytDlpEngine,
    youTubeProvider = youTubeProvider,
    pinterestProvider = pinterestProvider,
    genericProvider = genericProvider,
    diagnosticsLog = diagnosticsLog,
  )
  val platformLogoRepository = PlatformLogoRepository(appContext, networkMonitor, diagnosticsLog)

  val componentUpdateManager: ComponentUpdateManager = OfficialComponentUpdateManager(
    context = appContext,
    componentRepository = componentRepository,
    downloadRepository = downloadRepository,
    downloadEngine = downloadEngine,
    networkMonitor = networkMonitor,
    diagnosticsLog = diagnosticsLog,
  )

  val downloadQueueManager = DownloadQueueManager(
    context = appContext,
    downloadRepository = downloadRepository,
    settingsDataStore = settingsDataStore,
    downloadEngine = downloadEngine,
    mediaMerger = mediaMerger,
    mediaStoreSaver = mediaStoreSaver,
    networkMonitor = networkMonitor,
    diagnosticsLog = diagnosticsLog,
  )
}
