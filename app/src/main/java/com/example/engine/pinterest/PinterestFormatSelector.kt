package com.example.engine.pinterest

import com.example.core.AppError
import com.example.core.ErrorCode
import com.example.domain.format.FormatSelectionRules
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset

object PinterestFormatSelector {

  fun selectBestPlayable(
    mediaInfo: MediaInfoResult,
    preset: QualityPreset = QualityPreset.BEST_AVAILABLE,
    preferredContainer: ContainerPreference = ContainerPreference.MP4,
    audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    expectsAudio: Boolean = true,
  ): ResolvedFormatSelection {
    if (expectsAudio && !FormatSelectionRules.hasAnyAudioSource(mediaInfo)) {
      throw AppError(
        ErrorCode.SOURCE_NO_AUDIO,
        "Source does not provide an available audio track",
      )
    }

    return FormatSelectionRules.resolvePreset(
      mediaInfo = mediaInfo,
      preset = preset,
      preferredContainer = preferredContainer,
      audioOutputFormat = audioOutputFormat,
      includeAudioWithVideo = expectsAudio,
    ) ?: throw AppError(
      if (expectsAudio && FormatSelectionRules.hasVideoFormats(mediaInfo)) {
        ErrorCode.SOURCE_NO_AUDIO
      } else {
        ErrorCode.NO_SUITABLE_FORMAT
      },
      "No playable format available for Pinterest pin",
    )
  }
}
