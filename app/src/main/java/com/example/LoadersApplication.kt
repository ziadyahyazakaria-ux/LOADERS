package com.example

import android.app.Application
import androidx.work.Configuration
import com.example.download.DownloadForegroundService
import com.example.updates.ComponentUpdateWorker
import com.example.updates.PlatformLogoWorker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class LoadersApplication : Application(), Configuration.Provider {

  lateinit var container: AppContainer
    private set

  private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  override val workManagerConfiguration: Configuration
    get() = Configuration.Builder().build()

  override fun onCreate() {
    super.onCreate()
    container = AppContainer(this)
    DownloadForegroundService.ensureNotificationChannels(this)

    // Non-blocking background startup initialization (never delays splash screen)
    appScope.launch {
      runCatching {
        PlatformLogoWorker.schedule(this@LoadersApplication)
        container.platformLogoRepository.syncLogosIfNeeded(force = false)
      }
    }

    appScope.launch {
      runCatching { container.downloadEngine.initialize() }
      runCatching { container.componentUpdateManager.seedInitialComponentsIfNeeded() }
      runCatching {
        container.downloadQueueManager.restoreInterruptedTasksOnStartup(allowAutoStartService = true)
      }

      runCatching {
        val settings = container.settingsDataStore.settingsFlow.first()
        ComponentUpdateWorker.schedule(
          context = this@LoadersApplication,
          enabled = settings.autoCheckUpdates,
          wifiOnly = settings.wifiOnlyUpdates,
        )
        if (settings.autoCheckUpdates && (!settings.wifiOnlyUpdates || container.networkMonitor.isUnmeteredWifi())) {
          val hasActiveDownloads = container.downloadRepository.allTasks.first().any { it.status.isActiveWork }
          if (!hasActiveDownloads) {
            container.componentUpdateManager.syncNeededUpdates()
          }
        }
      }
    }
  }
}
