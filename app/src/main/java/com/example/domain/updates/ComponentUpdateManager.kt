package com.example.domain.updates

import com.example.domain.model.ComponentRecord
import com.example.domain.model.UpdateHistoryRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

enum class UpdatePhase {
  IDLE,
  DOWNLOADING,
  VERIFYING,
  INSTALLING,
}

data class UpdateProgressState(
  val componentId: String? = null,
  val phase: UpdatePhase = UpdatePhase.IDLE,
  val bytesDownloaded: Long = 0L,
  val totalBytes: Long? = null,
  val speedBytesPerSecond: Long = 0L,
) {
  val percent: Int?
    get() = totalBytes?.takeIf { it > 0L }?.let { total ->
      ((bytesDownloaded * 100L) / total).toInt().coerceIn(0, 100)
    }
}

interface ComponentUpdateManager {
  val autoRollbackNotice: Flow<Boolean>
  val updateProgress: Flow<UpdateProgressState>
    get() = emptyFlow()
  suspend fun consumeAutoRollbackNotice()
  suspend fun seedInitialComponentsIfNeeded()
  suspend fun checkUpdates(): List<ComponentRecord>
  fun observeComponents(): Flow<List<ComponentRecord>>
  fun observeHistory(): Flow<List<UpdateHistoryRecord>>
  suspend fun getInstalledComponents(): List<ComponentRecord>
  suspend fun downloadUpdate(componentId: String): Result<Unit>
  suspend fun verifyUpdate(componentId: String): Result<Unit>
  suspend fun applyUpdate(componentId: String): Result<Unit>
  suspend fun syncNeededUpdates(): Result<Int>
  suspend fun rollback(componentId: String): Result<Unit>
}
