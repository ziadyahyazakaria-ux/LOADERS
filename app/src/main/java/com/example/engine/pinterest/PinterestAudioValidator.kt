package com.example.engine.pinterest

import com.example.core.AppError
import com.example.core.ErrorCode
import com.example.domain.format.FormatSelectionRules
import com.example.domain.media.MediaInspectionResult
import com.example.domain.media.MediaMerger
import com.example.domain.model.MediaInfoResult
import java.io.File

class PinterestAudioValidator(
  private val mediaMerger: MediaMerger,
) {

  fun validateExtractedAudio(mediaInfo: MediaInfoResult, expectsAudio: Boolean): Result<Unit> {
    if (!expectsAudio) return Result.success(Unit)
    if (!FormatSelectionRules.hasAnyAudioSource(mediaInfo)) {
      return Result.failure(
        AppError(ErrorCode.SOURCE_NO_AUDIO, "Pinterest pin has no available audio track"),
      )
    }
    return Result.success(Unit)
  }

  suspend fun validateFinalMediaFile(
    file: File,
    expectsAudio: Boolean,
    wasMergedFromSplit: Boolean,
    isAudioOnly: Boolean = false,
  ): Result<MediaInspectionResult> {
    if (!file.exists() || file.length() <= 0L) {
      return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Produced file missing or empty"))
    }
    val inspected = mediaMerger.inspect(file)
    if (!inspected.isValid) {
      return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Media inspector rejected output file"))
    }
    if (!isAudioOnly && !inspected.hasVideoTrack) {
      return Result.failure(AppError(ErrorCode.VERIFY_FAILED, "Output video file missing video track"))
    }
    if (expectsAudio && !inspected.hasAudioTrack) {
      val code = if (wasMergedFromSplit) ErrorCode.VERIFY_FAILED else ErrorCode.SOURCE_NO_AUDIO
      return Result.failure(
        AppError(code, "Output Pinterest media lacks audio track after validation"),
      )
    }
    return Result.success(inspected)
  }
}
