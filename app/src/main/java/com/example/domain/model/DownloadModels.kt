package com.example.domain.model

enum class DownloadStatus {
  QUEUED,
  EXTRACTING,
  READY,
  DOWNLOADING,
  PAUSED,
  MERGING,
  VERIFYING,
  COMPLETED,
  FAILED,
  CANCELLED,
  RETRY_WAITING,
  RESUME_UNSUPPORTED;

  val isTerminal: Boolean
    get() = this == COMPLETED || this == FAILED || this == CANCELLED || this == RESUME_UNSUPPORTED

  val isActiveWork: Boolean
    get() = this == QUEUED || this == EXTRACTING || this == READY ||
      this == DOWNLOADING || this == MERGING || this == VERIFYING || this == RETRY_WAITING
}

enum class FormatKind {
  VIDEO_WITH_AUDIO,
  VIDEO_ONLY,
  AUDIO_ONLY,
}

enum class QualityPreset {
  BEST_AVAILABLE,
  BEST_MP4,
  AUDIO_ONLY,
  MANUAL,
}

data class MediaFormatItem(
  val formatId: String,
  val ext: String,
  val resolutionLabel: String,
  val height: Int?,
  val width: Int?,
  val fps: Int?,
  val vcodec: String?,
  val acodec: String?,
  val tbrKbps: Double?,
  val estimatedBytes: Long?,
  val kind: FormatKind,
  val formatNote: String?,
  val directUrl: String? = null,
)

data class MediaInfoResult(
  val sourceUrl: String,
  val extractorKey: String,
  val title: String,
  val uploader: String?,
  val thumbnailUrl: String?,
  val durationSeconds: Long?,
  val formats: List<MediaFormatItem>,
  val extractedAtMillis: Long = System.currentTimeMillis(),
  val providerKey: String = extractorKey,
  val hasAudioAvailable: Boolean = formats.any {
    it.kind == FormatKind.AUDIO_ONLY || it.kind == FormatKind.VIDEO_WITH_AUDIO
  },
  val hasVideoAvailable: Boolean = formats.any {
    it.kind == FormatKind.VIDEO_WITH_AUDIO || it.kind == FormatKind.VIDEO_ONLY
  },
  val requiresMergeHint: Boolean = formats.none { it.kind == FormatKind.VIDEO_WITH_AUDIO } &&
    hasVideoAvailable &&
    hasAudioAvailable,
)

data class DownloadRequest(
  val taskId: String,
  val sourceUrl: String,
  val title: String,
  val extractorKey: String,
  val thumbnailUrl: String?,
  val durationSeconds: Long?,
  val preset: QualityPreset,
  val selectedFormatId: String,
  val videoFormatId: String?,
  val audioFormatId: String?,
  val container: String,
  val outputFileName: String,
  val estimatedTotalBytes: Long?,
  val requiresMerge: Boolean,
  val isAudioOnly: Boolean,
  val tempDirPath: String,
  val isResume: Boolean = false,
  val qualityLabel: String = "",
  val expectsAudio: Boolean = true,
  val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
)

data class DownloadProgressEvent(
  val taskId: String,
  val status: DownloadStatus,
  val progressPercent: Float,
  val downloadedBytes: Long,
  val estimatedTotalBytes: Long?,
  val speedBytesPerSecond: Long?,
  val etaSeconds: Long?,
  val supportsResume: Boolean? = null,
  val message: String? = null,
)

data class DownloadTaskRecord(
  val id: String,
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
  val preset: QualityPreset = QualityPreset.BEST_AVAILABLE,
  val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
)

data class EngineInfo(
  val isInitialized: Boolean,
  val ytDlpVersion: String,
  val wrapperVersion: String,
  val ffmpegVersion: String,
  val jsRuntimeInfo: String,
  val initError: String? = null,
)
