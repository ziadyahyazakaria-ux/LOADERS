package com.example.data.repository

import com.example.data.db.DownloadTaskDao
import com.example.data.db.DownloadTaskEntity
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.domain.model.QualityPreset
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

class DownloadRepository(private val dao: DownloadTaskDao) {

  val allTasks: Flow<List<DownloadTaskRecord>> = dao.observeAllTasks().map { list ->
    list.map { it.toDomain() }
  }

  val completedTasks: Flow<List<DownloadTaskRecord>> = dao.observeCompletedTasks().map { list ->
    list.map { it.toDomain() }
  }

  suspend fun getTask(id: String): DownloadTaskRecord? = dao.getTaskById(id)?.toDomain()

  suspend fun getInterruptedTasks(): List<DownloadTaskRecord> =
    dao.getInterruptedActiveTasks().map { it.toDomain() }

  suspend fun upsert(record: DownloadTaskRecord) = dao.upsert(record.toEntity())

  suspend fun updateProgress(
    id: String,
    status: DownloadStatus,
    progressPercent: Float,
    downloadedBytes: Long,
    estimatedTotalBytes: Long?,
    speedBps: Long?,
    etaSeconds: Long?,
  ) {
    dao.updateProgress(
      id = id,
      status = status,
      progressPercent = progressPercent,
      downloadedBytes = downloadedBytes,
      estimatedTotalBytes = estimatedTotalBytes,
      speedBps = speedBps,
      etaSeconds = etaSeconds,
      updatedAt = System.currentTimeMillis(),
    )
  }

  suspend fun deleteTask(id: String) = dao.deleteById(id)
}

fun DownloadTaskEntity.toDomain(): DownloadTaskRecord = DownloadTaskRecord(
  id = id,
  sourceUrl = sourceUrl,
  extractorKey = extractorKey,
  title = title,
  thumbnailUrl = thumbnailUrl,
  durationSeconds = durationSeconds,
  selectedFormatId = selectedFormatId,
  videoFormatId = videoFormatId,
  audioFormatId = audioFormatId,
  container = container,
  qualityLabel = qualityLabel,
  isAudioOnly = isAudioOnly,
  requiresMerge = requiresMerge,
  outputFileName = outputFileName,
  temporaryFilePath = temporaryFilePath,
  finalUri = finalUri,
  status = status,
  progressPercent = progressPercent,
  downloadedBytes = downloadedBytes,
  estimatedTotalBytes = estimatedTotalBytes,
  speedBytesPerSecond = speedBytesPerSecond,
  etaSeconds = etaSeconds,
  supportsResume = supportsResume,
  createdAt = createdAt,
  updatedAt = updatedAt,
  lastErrorCode = lastErrorCode,
  lastErrorMessage = lastErrorMessage,
  expectsAudio = expectsAudio,
  preset = runCatching { QualityPreset.valueOf(preset) }.getOrDefault(QualityPreset.BEST_AVAILABLE),
  audioOutputFormat = runCatching { AudioOutputFormat.valueOf(audioOutputFormat) }.getOrDefault(AudioOutputFormat.M4A),
)

fun DownloadTaskRecord.toEntity(): DownloadTaskEntity = DownloadTaskEntity(
  id = id,
  sourceUrl = sourceUrl,
  extractorKey = extractorKey,
  title = title,
  thumbnailUrl = thumbnailUrl,
  durationSeconds = durationSeconds,
  selectedFormatId = selectedFormatId,
  videoFormatId = videoFormatId,
  audioFormatId = audioFormatId,
  container = container,
  qualityLabel = qualityLabel,
  isAudioOnly = isAudioOnly,
  requiresMerge = requiresMerge,
  outputFileName = outputFileName,
  temporaryFilePath = temporaryFilePath,
  finalUri = finalUri,
  status = status,
  progressPercent = progressPercent,
  downloadedBytes = downloadedBytes,
  estimatedTotalBytes = estimatedTotalBytes,
  speedBytesPerSecond = speedBytesPerSecond,
  etaSeconds = etaSeconds,
  supportsResume = supportsResume,
  createdAt = createdAt,
  updatedAt = updatedAt,
  lastErrorCode = lastErrorCode,
  lastErrorMessage = lastErrorMessage,
  expectsAudio = expectsAudio,
  preset = preset.name,
  audioOutputFormat = audioOutputFormat.name,
)
