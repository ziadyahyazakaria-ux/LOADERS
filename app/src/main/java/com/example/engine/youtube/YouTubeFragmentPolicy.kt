package com.example.engine.youtube

import android.app.ActivityManager
import android.content.Context
import com.example.core.NetworkMonitor

/**
 * Internal policy selecting safe --concurrent-fragments concurrency for YouTube downloads
 * based on device memory class, CPU core count, and metered/unmetered network state.
 * Never exposed to end users as a settings toggle.
 */
class YouTubeFragmentPolicy(
  private val context: Context,
  private val networkMonitor: NetworkMonitor,
) {

  fun selectConcurrentFragments(
    isUnmeteredOverride: Boolean? = null,
    isLowRamOverride: Boolean? = null,
    cpuCoresOverride: Int? = null,
  ): Int {
    val isUnmetered = isUnmeteredOverride ?: networkMonitor.isUnmeteredWifi()
    val isLowRam = isLowRamOverride ?: isLowRamDevice()
    val cores = cpuCoresOverride ?: Runtime.getRuntime().availableProcessors()

    return when {
      isLowRam -> FRAGMENTS_CONSERVATIVE
      !isUnmetered -> FRAGMENTS_CONSERVATIVE
      cores >= 8 -> FRAGMENTS_FAST
      cores >= 4 -> FRAGMENTS_BALANCED
      else -> FRAGMENTS_CONSERVATIVE
    }
  }

  private fun isLowRamDevice(): Boolean {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
      ?: return false
    return am.isLowRamDevice || am.memoryClass < 192
  }

  companion object {
    const val FRAGMENTS_CONSERVATIVE = 4
    const val FRAGMENTS_BALANCED = 6
    const val FRAGMENTS_FAST = 8
  }
}
