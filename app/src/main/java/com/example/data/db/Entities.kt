package com.example.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.domain.model.ComponentType
import com.example.domain.model.ComponentUpdateStatus
import com.example.domain.model.ComponentUpdateStrategy
import com.example.domain.model.DownloadStatus

@Entity(tableName = "download_tasks")
data class DownloadTaskEntity(
  @PrimaryKey val id: String,
  val sourceUrl: String,
  val extractorKey: String,
  val title: String,
  val thumbnailUrl: String?,
  val durationSeconds: Long?,
  val selectedFormatId: String,
  val videoFormatId: String?,
  val audioFormatId: String?,
  val container: String,
  val qualityLabel: String,
  val isAudioOnly: Boolean,
  val requiresMerge: Boolean,
  val outputFileName: String,
  val temporaryFilePath: String,
  val finalUri: String?,
  val status: DownloadStatus,
  val progressPercent: Float,
  val downloadedBytes: Long,
  val estimatedTotalBytes: Long?,
  val speedBytesPerSecond: Long?,
  val etaSeconds: Long?,
  val supportsResume: Boolean,
  val createdAt: Long,
  val updatedAt: Long,
  val lastErrorCode: String?,
  val lastErrorMessage: String?,
  val expectsAudio: Boolean = true,
  val preset: String = "BEST_AVAILABLE",
  val audioOutputFormat: String = "M4A",
)

@Entity(tableName = "component_info")
data class ComponentInfoEntity(
  @PrimaryKey val componentId: String,
  val displayName: String,
  val installedVersion: String,
  val latestKnownVersion: String?,
  val sourceRepository: String,
  val releasePageUrl: String,
  val lastCheckedAt: Long?,
  val lastUpdatedAt: Long?,
  val updateStatus: ComponentUpdateStatus,
  val checksum: String?,
  val componentType: ComponentType,
  val updateStrategy: ComponentUpdateStrategy,
  val releaseNotes: String?,
  val updateSizeBytes: Long?,
  val downloadAssetUrl: String?,
  val canRollback: Boolean,
)

@Entity(tableName = "update_history")
data class UpdateHistoryEntity(
  @PrimaryKey(autoGenerate = true) val id: Long = 0,
  val componentId: String,
  val componentName: String,
  val fromVersion: String,
  val toVersion: String,
  val sourceUrl: String,
  val succeeded: Boolean,
  val message: String,
  val timestamp: Long,
)
