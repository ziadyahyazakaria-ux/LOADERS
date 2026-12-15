package com.example.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.domain.model.DownloadStatus
import kotlinx.coroutines.flow.Flow

@Dao
interface DownloadTaskDao {
  @Query("SELECT * FROM download_tasks ORDER BY createdAt DESC")
  fun observeAllTasks(): Flow<List<DownloadTaskEntity>>

  @Query("SELECT * FROM download_tasks WHERE status = 'COMPLETED' ORDER BY updatedAt DESC")
  fun observeCompletedTasks(): Flow<List<DownloadTaskEntity>>

  @Query("SELECT * FROM download_tasks WHERE id = :id")
  suspend fun getTaskById(id: String): DownloadTaskEntity?

  @Query("SELECT * FROM download_tasks")
  suspend fun getAllTasksOnce(): List<DownloadTaskEntity>

  @Query(
    "SELECT * FROM download_tasks WHERE status IN ('QUEUED', 'EXTRACTING', 'DOWNLOADING', 'MERGING', 'VERIFYING', 'RETRY_WAITING') ORDER BY createdAt ASC",
  )
  suspend fun getInterruptedActiveTasks(): List<DownloadTaskEntity>

  @Insert(onConflict = OnConflictStrategy.REPLACE)
  suspend fun upsert(task: DownloadTaskEntity)

  @Update
  suspend fun update(task: DownloadTaskEntity)

  @Query(
    "UPDATE download_tasks SET status = :status, progressPercent = :progressPercent, downloadedBytes = :downloadedBytes, estimatedTotalBytes = COALESCE(:estimatedTotalBytes, estimatedTotalBytes), speedBytesPerSecond = :speedBps, etaSeconds = :etaSeconds, updatedAt = :updatedAt WHERE id = :id",
  )
  suspend fun updateProgress(
    id: String,
    status: DownloadStatus,
    progressPercent: Float,
    downloadedBytes: Long,
    estimatedTotalBytes: Long?,
    speedBps: Long?,
    etaSeconds: Long?,
    updatedAt: Long,
  )

  @Query("DELETE FROM download_tasks WHERE id = :id")
  suspend fun deleteById(id: String)
}
