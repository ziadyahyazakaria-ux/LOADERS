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
import java.util.concurrent.TimeUnit

class PlatformLogoWorker(
  appContext: Context,
  params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

  override suspend fun doWork(): Result {
    val app = applicationContext as? LoadersApplication ?: return Result.success()
    return runCatching {
      app.container.platformLogoRepository.syncLogosIfNeeded(force = false)
      Result.success()
    }.getOrElse {
      Result.retry()
    }
  }

  companion object {
    private const val WORK_NAME = "loaders_platform_logos_sync"

    fun schedule(context: Context) {
      val constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

      val request = PeriodicWorkRequestBuilder<PlatformLogoWorker>(7, TimeUnit.DAYS)
        .setConstraints(constraints)
        .build()

      WorkManager.getInstance(context).enqueueUniquePeriodicWork(
        WORK_NAME,
        ExistingPeriodicWorkPolicy.KEEP,
        request,
      )
    }
  }
}
