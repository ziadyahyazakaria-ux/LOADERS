package com.example.domain.media

import java.io.File

data class MediaInspectionResult(
  val isValid: Boolean,
  val hasVideoTrack: Boolean,
  val hasAudioTrack: Boolean,
  val durationMillis: Long?,
  val mimeType: String?,
  val width: Int?,
  val height: Int?,
  val detail: String? = null,
)

interface MediaMerger {
  suspend fun merge(videoFile: File, audioFile: File, outputFile: File): Result<File>
  suspend fun extractAudio(sourceFile: File, outputFile: File): Result<File>
  suspend fun inspect(file: File): MediaInspectionResult
  suspend fun cleanupTemporaryFiles(taskTempDir: File)
}
