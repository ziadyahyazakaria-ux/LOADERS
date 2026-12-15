package com.example.download

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.LoadersApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class BootCompletedReceiver : BroadcastReceiver() {
  override fun onReceive(context: Context, intent: Intent?) {
    val action = intent?.action ?: return
    if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
      return
    }
    val app = context.applicationContext as? LoadersApplication ?: return
    val pendingResult = goAsync()
    CoroutineScope(Dispatchers.IO).launch {
      try {
        // Android 12+ restricts launching dataSync FGS directly from BOOT_COMPLETED;
        // mark interrupted tasks as safely PAUSED so partial chunks are preserved for resume.
        app.container.downloadQueueManager.restoreInterruptedTasksOnStartup(allowAutoStartService = false)
      } finally {
        pendingResult.finish()
      }
    }
  }
}
