package com.example.download

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.LoadersApplication
import com.example.MainActivity
import com.example.R
import com.example.core.Formatters
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class DownloadForegroundService : Service() {

  private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
  private var observerJob: Job? = null
  private lateinit var notificationManager: NotificationManager

  override fun onCreate() {
    super.onCreate()
    notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
    ensureNotificationChannels(this)
  }

  override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
    val app = application as? LoadersApplication ?: return START_NOT_STICKY
    val queueManager = app.container.downloadQueueManager

    when (intent?.action) {
      ACTION_PAUSE -> {
        intent.getStringExtra(EXTRA_TASK_ID)?.let { queueManager.pause(it) }
      }
      ACTION_RESUME -> {
        intent.getStringExtra(EXTRA_TASK_ID)?.let { queueManager.resume(it) }
      }
      ACTION_CANCEL -> {
        intent.getStringExtra(EXTRA_TASK_ID)?.let { queueManager.cancel(it) }
      }
    }

    startForegroundPlaceholder()
    observeActiveDownloads(app)
    return START_NOT_STICKY
  }

  private fun startForegroundPlaceholder() {
    val notification = NotificationCompat.Builder(this, CHANNEL_DOWNLOADS)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle(getString(R.string.app_name))
      .setContentText(getString(R.string.status_downloading))
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openDownloadsPendingIntent())
      .build()

    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
      startForeground(
        NOTIFICATION_ID_PROGRESS,
        notification,
        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
      )
    } else {
      startForeground(NOTIFICATION_ID_PROGRESS, notification)
    }
  }

  private fun observeActiveDownloads(app: LoadersApplication) {
    if (observerJob?.isActive == true) return
    observerJob = serviceScope.launch {
      app.container.downloadQueueManager.tasksFlow.collect { tasks ->
        val settings = app.container.settingsDataStore.settingsFlow.first()
        val active = tasks.filter { it.status.isActiveWork }
        if (active.isEmpty()) {
          stopForeground(STOP_FOREGROUND_REMOVE)
          stopSelf()
          return@collect
        }

        if (settings.notificationsEnabled) {
          val primary = active.firstOrNull { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.MERGING }
            ?: active.first()
          val notification = buildProgressNotification(primary, active.size)
          notificationManager.notify(NOTIFICATION_ID_PROGRESS, notification)
        }
      }
    }
  }

  private fun buildProgressNotification(task: DownloadTaskRecord, activeCount: Int): Notification {
    val title = when (task.status) {
      DownloadStatus.MERGING, DownloadStatus.VERIFYING -> getString(R.string.notif_merging_title, task.title)
      else -> getString(R.string.notif_downloading_title, task.title)
    }

    val details = buildString {
      if (activeCount > 1) {
        append("+$activeCount · ")
      }
      val pct = task.progressPercent.toInt().coerceIn(0, 100)
      if (pct > 0) append("$pct%")
      val speed = task.speedBytesPerSecond?.let { Formatters.formatSpeed(this@DownloadForegroundService, it) }
      if (!speed.isNullOrBlank()) {
        if (isNotEmpty()) append(" · ")
        append(speed)
      }
      val eta = task.etaSeconds?.let { Formatters.formatDurationSeconds(it) }
      if (!eta.isNullOrBlank()) {
        if (isNotEmpty()) append(" · ")
        append(getString(R.string.task_eta_estimate, eta))
      }
    }.ifBlank { task.qualityLabel }

    val builder = NotificationCompat.Builder(this, CHANNEL_DOWNLOADS)
      .setSmallIcon(R.drawable.ic_launcher_foreground)
      .setContentTitle(title)
      .setContentText(details)
      .setOngoing(true)
      .setOnlyAlertOnce(true)
      .setContentIntent(openDownloadsPendingIntent())
      .setProgress(
        100,
        task.progressPercent.toInt().coerceIn(0, 100),
        task.status == DownloadStatus.QUEUED ||
          task.status == DownloadStatus.EXTRACTING ||
          task.status == DownloadStatus.MERGING ||
          task.status == DownloadStatus.VERIFYING ||
          task.progressPercent <= 0f,
      )

    if (task.status == DownloadStatus.PAUSED) {
      builder.addAction(
        0,
        getString(R.string.action_resume),
        serviceActionPendingIntent(ACTION_RESUME, task.id, 101),
      )
    } else if (task.status == DownloadStatus.DOWNLOADING || task.status == DownloadStatus.QUEUED) {
      builder.addAction(
        0,
        getString(R.string.action_pause),
        serviceActionPendingIntent(ACTION_PAUSE, task.id, 102),
      )
    }

    builder.addAction(
      0,
      getString(R.string.action_cancel),
      serviceActionPendingIntent(ACTION_CANCEL, task.id, 103),
    )

    return builder.build()
  }

  private fun openDownloadsPendingIntent(): PendingIntent {
    val intent = Intent(this, MainActivity::class.java).apply {
      flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
      putExtra(EXTRA_OPEN_DOWNLOADS, true)
    }
    return PendingIntent.getActivity(
      this,
      1,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  private fun serviceActionPendingIntent(action: String, taskId: String, reqCode: Int): PendingIntent {
    val intent = Intent(this, DownloadForegroundService::class.java).apply {
      this.action = action
      putExtra(EXTRA_TASK_ID, taskId)
    }
    return PendingIntent.getService(
      this,
      reqCode,
      intent,
      PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )
  }

  override fun onDestroy() {
    observerJob?.cancel()
    serviceScope.cancel()
    super.onDestroy()
  }

  override fun onBind(intent: Intent?): IBinder? = null

  companion object {
    const val CHANNEL_DOWNLOADS = "loaders_downloads"
    const val CHANNEL_UPDATES = "loaders_updates"
    const val NOTIFICATION_ID_PROGRESS = 4001
    const val EXTRA_TASK_ID = "extra_task_id"
    const val EXTRA_OPEN_DOWNLOADS = "extra_open_downloads"

    private const val ACTION_PAUSE = "com.example.download.ACTION_PAUSE"
    private const val ACTION_RESUME = "com.example.download.ACTION_RESUME"
    private const val ACTION_CANCEL = "com.example.download.ACTION_CANCEL"

    fun start(context: Context) {
      val intent = Intent(context, DownloadForegroundService::class.java)
      runCatching {
        ContextCompat.startForegroundService(context, intent)
      }
    }

    fun ensureNotificationChannels(context: Context) {
      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val downloadsChannel = NotificationChannel(
          CHANNEL_DOWNLOADS,
          context.getString(R.string.notif_channel_downloads_name),
          NotificationManager.IMPORTANCE_LOW,
        ).apply {
          description = context.getString(R.string.notif_channel_downloads_desc)
        }
        val updatesChannel = NotificationChannel(
          CHANNEL_UPDATES,
          context.getString(R.string.notif_channel_updates_name),
          NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
          description = context.getString(R.string.notif_channel_updates_desc)
        }
        nm.createNotificationChannel(downloadsChannel)
        nm.createNotificationChannel(updatesChannel)
      }
    }
  }
}
