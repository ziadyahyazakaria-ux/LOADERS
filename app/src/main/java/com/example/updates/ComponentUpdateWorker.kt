package com.example.updates

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.LoadersApplication
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

class ComponentUpdateWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? LoadersApplication ?: return Result.success()
    val settings = app.container.settingsDataStore.currentSettings()
    if (!settings.autoCheckUpdates) return Result.success()
    if (settings.wifiOnlyUpdates && !app.container.networkMonitor.isUnmeteredWifi()) {
      return Result.retry()
    }
    val hasActiveDownloads = app.container.downloadRepository.allTasks.first().any { it.status.isActiveWork }
    if (hasActiveDownloads) {
      return Result.retry()
    }
    return try {
      app.container.componentUpdateManager.syncNeededUpdates()
      Result.success()
    } catch (_: Throwable) {
      Result.retry()
    }
  }

  companion object {
    private const val WORK_NAME = "loaders_component_update_check"

    fun schedule(context: Context, enabled: Boolean, wifiOnly: Boolean) {
      val wm = WorkManager.getInstance(context)
      if (!enabled) {
        wm.cancelUniqueWork(WORK_NAME)
        return
      }
      val constraints = Constraints.Builder()
        .setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

      val request = PeriodicWorkRequestBuilder<ComponentUpdateWorker>(1, TimeUnit.DAYS)
        .setConstraints(constraints)
        .build()

      wm.enqueueUniquePeriodicWork(
        WORK_NAME,
        ExistingPeriodicWorkPolicy.UPDATE,
        request,
      )
    }
  }
}
