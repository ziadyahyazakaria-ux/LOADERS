package com.example.domain.format

import com.example.core.AppError
import com.example.core.ErrorCode
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaFormatItem
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import java.util.Locale

data class ResolvedFormatSelection(
  val selectedFormatId: String,
  val videoFormatId: String?,
  val audioFormatId: String?,
  val container: String,
  val qualityLabel: String,
  val estimatedTotalBytes: Long?,
  val requiresMerge: Boolean,
  val isAudioOnly: Boolean,
  val expectsAudio: Boolean = true,
  val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
)

object FormatSelectionRules {

  private val NON_MEDIA_EXTENSIONS = setOf(
    "mhtml", "jpg", "jpeg", "webp", "png", "gif", "vtt", "srt", "ass", "lrc", "json", "txt",
  )
  private val AUDIO_ONLY_EXTENSIONS = setOf(
    "m4a", "mp3", "aac", "opus", "ogg", "oga", "flac", "wav", "weba", "mka",
  )
  private val VIDEO_CONTAINER_EXTENSIONS = setOf(
    "mp4", "m4v", "webm", "mkv", "mov", "3gp", "ts", "flv", "avi",
  )

  fun classifyFormat(
    vcodec: String?,
    acodec: String?,
    ext: String? = null,
    height: Int? = null,
    width: Int? = null,
    asr: Int? = null,
    abr: Int? = null,
    formatNote: String? = null,
  ): FormatKind? {
    val extLower = ext?.lowercase(Locale.US)?.trimStart('.').orEmpty()
    if (extLower in NON_MEDIA_EXTENSIONS || vcodec.equals("images", ignoreCase = true)) {
      return null
    }
    val hasExplicitVideo = !vcodec.isNullOrBlank() && !vcodec.equals("none", ignoreCase = true)
    val hasExplicitAudio = !acodec.isNullOrBlank() && !acodec.equals("none", ignoreCase = true)
    val videoExplicitlyNone = vcodec.equals("none", ignoreCase = true)
    val audioExplicitlyNone = acodec.equals("none", ignoreCase = true)

    when {
      hasExplicitVideo && hasExplicitAudio -> return FormatKind.VIDEO_WITH_AUDIO
      hasExplicitVideo && audioExplicitlyNone -> return FormatKind.VIDEO_ONLY
      videoExplicitlyNone && hasExplicitAudio -> return FormatKind.AUDIO_ONLY
      videoExplicitlyNone && audioExplicitlyNone -> return null
    }

    val noteLower = formatNote?.lowercase(Locale.US).orEmpty()
    val hasVideoDims = (height ?: 0) > 0 || (width ?: 0) > 0
    val hasAudioMetrics = (asr ?: 0) > 0 || (abr ?: 0) > 0

    if (extLower in AUDIO_ONLY_EXTENSIONS || "audio only" in noteLower) {
      return FormatKind.AUDIO_ONLY
    }
    if (videoExplicitlyNone) {
      return if (hasAudioMetrics || "audio" in noteLower) FormatKind.AUDIO_ONLY else null
    }
    if (hasExplicitVideo) {
      return FormatKind.VIDEO_ONLY
    }
    if (hasExplicitAudio) {
      return if (hasVideoDims) FormatKind.VIDEO_WITH_AUDIO else FormatKind.AUDIO_ONLY
    }
    if (audioExplicitlyNone) {
      return if (hasVideoDims || extLower in VIDEO_CONTAINER_EXTENSIONS) FormatKind.VIDEO_ONLY else null
    }
    // Both vcodec and acodec omitted (common on HLS .m3u8, SoundCloud, TikTok, direct MP3/MP4 feeds)
    return when {
      hasVideoDims || extLower in VIDEO_CONTAINER_EXTENSIONS -> FormatKind.VIDEO_WITH_AUDIO
      hasAudioMetrics || "audio" in noteLower -> FormatKind.AUDIO_ONLY
      else -> null
    }
  }

  fun resolutionLabelFor(height: Int?, width: Int?, kind: FormatKind, formatNote: String?): String {
    if (kind == FormatKind.AUDIO_ONLY) {
      return formatNote?.takeIf { it.isNotBlank() } ?: "Audio"
    }
    if (height != null && height > 0) {
      return "${height}p"
    }
    if (width != null && width > 0) {
      return "${width}w"
    }
    return formatNote?.takeIf { it.isNotBlank() } ?: "Video"
  }

  fun hasAnyAudioSource(mediaInfo: MediaInfoResult): Boolean {
    return mediaInfo.formats.any {
      it.kind == FormatKind.AUDIO_ONLY || it.kind == FormatKind.VIDEO_WITH_AUDIO
    }
  }

  fun hasVideoFormats(mediaInfo: MediaInfoResult): Boolean {
    return mediaInfo.formats.any {
      it.kind == FormatKind.VIDEO_WITH_AUDIO || it.kind == FormatKind.VIDEO_ONLY
    }
  }

  fun resolvePreset(
    mediaInfo: MediaInfoResult,
    preset: QualityPreset,
    preferredContainer: ContainerPreference,
    audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    includeAudioWithVideo: Boolean = true,
  ): ResolvedFormatSelection? {
    val formats = mediaInfo.formats
    if (formats.isEmpty()) return null

    return when (preset) {
      QualityPreset.AUDIO_ONLY -> resolveAudioOnlyPreset(
        formats = formats,
        preferredContainer = preferredContainer,
        audioOutputFormat = audioOutputFormat,
      )

      QualityPreset.BEST_MP4 -> {
        val hasAudioOnly = formats.any { it.kind == FormatKind.AUDIO_ONLY }
        val eligibleMp4 = formats.filter { fmt ->
          fmt.ext.equals("mp4", ignoreCase = true) && (
            fmt.kind == FormatKind.VIDEO_WITH_AUDIO ||
              (fmt.kind == FormatKind.VIDEO_ONLY && (!includeAudioWithVideo || hasAudioOnly))
            )
        }
        val mp4Video = eligibleMp4.maxWithOrNull(videoComparator)
        if (mp4Video != null) {
          resolveManualOrNull(
            mediaInfo = mediaInfo,
            chosen = mp4Video,
            preferredContainer = ContainerPreference.MP4,
            audioOutputFormat = audioOutputFormat,
            includeAudioWithVideo = includeAudioWithVideo,
          )
        } else {
          resolveBestAvailable(
            mediaInfo = mediaInfo,
            preferredContainer = ContainerPreference.MP4,
            audioOutputFormat = audioOutputFormat,
            includeAudioWithVideo = includeAudioWithVideo,
          )
        }
      }

      QualityPreset.BEST_AVAILABLE, QualityPreset.MANUAL -> {
        resolveBestAvailable(
          mediaInfo = mediaInfo,
          preferredContainer = preferredContainer,
          audioOutputFormat = audioOutputFormat,
          includeAudioWithVideo = includeAudioWithVideo,
        )
      }
    }
  }

  private fun resolveAudioOnlyPreset(
    formats: List<MediaFormatItem>,
    preferredContainer: ContainerPreference,
    audioOutputFormat: AudioOutputFormat,
  ): ResolvedFormatSelection? {
    val preferredExt = when {
      audioOutputFormat == AudioOutputFormat.MP3 -> "mp3"
      preferredContainer == ContainerPreference.MP4 -> "m4a"
      else -> null
    }
    val bestAudio = pickBestAudio(formats, preferredExt = preferredExt)
      ?: formats.filter { it.kind == FormatKind.VIDEO_WITH_AUDIO }.maxWithOrNull(videoComparator)
      ?: return null

    return resolveAudioFormat(bestAudio, audioOutputFormat)
  }

  fun resolveManual(
    mediaInfo: MediaInfoResult,
    chosen: MediaFormatItem,
    preferredContainer: ContainerPreference,
    audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    includeAudioWithVideo: Boolean = true,
  ): ResolvedFormatSelection {
    return resolveManualOrNull(
      mediaInfo = mediaInfo,
      chosen = chosen,
      preferredContainer = preferredContainer,
      audioOutputFormat = audioOutputFormat,
      includeAudioWithVideo = includeAudioWithVideo,
    ) ?: throw AppError(
      ErrorCode.SOURCE_NO_AUDIO,
      "No compatible audio stream found for video-only format ${chosen.formatId}",
    )
  }

  fun resolveManualOrNull(
    mediaInfo: MediaInfoResult,
    chosen: MediaFormatItem,
    preferredContainer: ContainerPreference,
    audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
    includeAudioWithVideo: Boolean = true,
  ): ResolvedFormatSelection? {
    return when (chosen.kind) {
      FormatKind.AUDIO_ONLY -> {
        resolveAudioFormat(chosen, audioOutputFormat, includeBitrate = true)
      }

      FormatKind.VIDEO_WITH_AUDIO -> {
        val outContainer = when (preferredContainer) {
          ContainerPreference.MP4 -> "mp4"
          ContainerPreference.WEBM -> "webm"
          ContainerPreference.AUTO -> chosen.ext.ifBlank { "mp4" }
        }
        ResolvedFormatSelection(
          selectedFormatId = chosen.formatId,
          videoFormatId = chosen.formatId,
          audioFormatId = null,
          container = outContainer,
          qualityLabel = formatVideoLabel(chosen, outContainer),
          estimatedTotalBytes = chosen.estimatedBytes,
          requiresMerge = !outContainer.equals(chosen.ext, ignoreCase = true),
          isAudioOnly = false,
          expectsAudio = includeAudioWithVideo,
          audioOutputFormat = audioOutputFormat,
        )
      }

      FormatKind.VIDEO_ONLY -> {
        if (!includeAudioWithVideo) {
          val outContainer = when (preferredContainer) {
            ContainerPreference.MP4 -> "mp4"
            ContainerPreference.WEBM -> "webm"
            ContainerPreference.AUTO -> chosen.ext.ifBlank { "mp4" }
          }
          return ResolvedFormatSelection(
            selectedFormatId = chosen.formatId,
            videoFormatId = chosen.formatId,
            audioFormatId = null,
            container = outContainer,
            qualityLabel = formatVideoLabel(chosen, outContainer),
            estimatedTotalBytes = chosen.estimatedBytes,
            requiresMerge = !outContainer.equals(chosen.ext, ignoreCase = true),
            isAudioOnly = false,
            expectsAudio = false,
            audioOutputFormat = audioOutputFormat,
          )
        }

        val preferWebmAudio = preferredContainer == ContainerPreference.WEBM ||
          (preferredContainer == ContainerPreference.AUTO && chosen.ext.equals("webm", ignoreCase = true))
        val compatibleAudio = pickBestAudio(
          mediaInfo.formats,
          preferredExt = if (preferWebmAudio) "webm" else "m4a",
        ) ?: return null

        val outContainer = when (preferredContainer) {
          ContainerPreference.MP4 -> "mp4"
          ContainerPreference.WEBM -> "webm"
          ContainerPreference.AUTO -> if (chosen.ext.equals("webm", true) && compatibleAudio.ext.equals("webm", true)) "webm" else "mp4"
        }
        val combinedBytes = if (chosen.estimatedBytes != null && compatibleAudio.estimatedBytes != null) {
          chosen.estimatedBytes + compatibleAudio.estimatedBytes
        } else {
          chosen.estimatedBytes
        }
        ResolvedFormatSelection(
          selectedFormatId = "${chosen.formatId}+${compatibleAudio.formatId}",
          videoFormatId = chosen.formatId,
          audioFormatId = compatibleAudio.formatId,
          container = outContainer,
          qualityLabel = formatVideoLabel(chosen, outContainer),
          estimatedTotalBytes = combinedBytes,
          requiresMerge = true,
          isAudioOnly = false,
          expectsAudio = true,
          audioOutputFormat = audioOutputFormat,
        )
      }
    }
  }

  private fun resolveAudioFormat(
    chosen: MediaFormatItem,
    audioOutputFormat: AudioOutputFormat,
    includeBitrate: Boolean = false,
  ): ResolvedFormatSelection {
    val rawExt = chosen.ext.lowercase(Locale.US).ifBlank { "m4a" }
    val outContainer: String
    val needsExtractOrTranscode: Boolean

    when (audioOutputFormat) {
      AudioOutputFormat.MP3 -> {
        outContainer = "mp3"
        val alreadyPureMp3 = chosen.kind == FormatKind.AUDIO_ONLY && rawExt == "mp3"
        needsExtractOrTranscode = !alreadyPureMp3
      }
      AudioOutputFormat.M4A -> {
        val mustExtract = chosen.kind != FormatKind.AUDIO_ONLY || rawExt == "mp4"
        outContainer = if (mustExtract) "m4a" else rawExt
        needsExtractOrTranscode = mustExtract
      }
    }

    val label = if (includeBitrate && chosen.tbrKbps != null && chosen.tbrKbps > 0) {
      "Audio · ${chosen.tbrKbps.toInt()} kbps · ${outContainer.uppercase(Locale.US)}"
    } else {
      "Audio (${outContainer.uppercase(Locale.US)})"
    }

    return ResolvedFormatSelection(
      selectedFormatId = chosen.formatId,
      videoFormatId = null,
      audioFormatId = chosen.formatId,
      container = outContainer,
      qualityLabel = label,
      estimatedTotalBytes = chosen.estimatedBytes,
      requiresMerge = needsExtractOrTranscode,
      isAudioOnly = true,
      expectsAudio = true,
      audioOutputFormat = audioOutputFormat,
    )
  }

  private fun resolveBestAvailable(
    mediaInfo: MediaInfoResult,
    preferredContainer: ContainerPreference,
    audioOutputFormat: AudioOutputFormat,
    includeAudioWithVideo: Boolean,
  ): ResolvedFormatSelection? {
    val formats = mediaInfo.formats
    val hasAudioOnly = formats.any { it.kind == FormatKind.AUDIO_ONLY }
    val eligibleVideoPool = if (includeAudioWithVideo) {
      formats.filter { fmt ->
        fmt.kind == FormatKind.VIDEO_WITH_AUDIO ||
          (fmt.kind == FormatKind.VIDEO_ONLY && hasAudioOnly)
      }
    } else {
      formats.filter { it.kind == FormatKind.VIDEO_WITH_AUDIO || it.kind == FormatKind.VIDEO_ONLY }
    }

    val bestVideo = eligibleVideoPool.maxWithOrNull(videoComparator)
    if (bestVideo != null) {
      return resolveManualOrNull(
        mediaInfo = mediaInfo,
        chosen = bestVideo,
        preferredContainer = preferredContainer,
        audioOutputFormat = audioOutputFormat,
        includeAudioWithVideo = includeAudioWithVideo,
      )
    }

    if (includeAudioWithVideo && hasVideoFormats(mediaInfo)) {
      // Source only returned silent video-only streams without any audio stream
      return null
    }

    // Fallback to audio-only if source has no video streams
    val bestAudio = pickBestAudio(
      formats,
      preferredExt = if (audioOutputFormat == AudioOutputFormat.MP3) "mp3" else null,
    ) ?: return null
    return resolveManualOrNull(
      mediaInfo = mediaInfo,
      chosen = bestAudio,
      preferredContainer = preferredContainer,
      audioOutputFormat = audioOutputFormat,
      includeAudioWithVideo = includeAudioWithVideo,
    )
  }

  fun pickBestAudio(formats: List<MediaFormatItem>, preferredExt: String?): MediaFormatItem? {
    val audioOnly = formats.filter { it.kind == FormatKind.AUDIO_ONLY }
    if (audioOnly.isEmpty()) return null
    val preferred = if (!preferredExt.isNullOrBlank()) {
      audioOnly.filter { it.ext.equals(preferredExt, ignoreCase = true) }
    } else {
      emptyList()
    }
    val pool = preferred.ifEmpty { audioOnly }
    return pool.maxWithOrNull(
      compareBy<MediaFormatItem>(
        { it.tbrKbps ?: 0.0 },
        { it.estimatedBytes ?: 0L },
      ),
    )
  }

  private val videoComparator = compareBy<MediaFormatItem>(
    { it.height ?: 0 },
    { it.fps ?: 0 },
    { if (it.kind == FormatKind.VIDEO_WITH_AUDIO) 1 else 0 },
    { it.tbrKbps ?: 0.0 },
    { it.estimatedBytes ?: 0L },
  )

  private fun formatVideoLabel(item: MediaFormatItem, outContainer: String): String {
    return buildString {
      append(item.resolutionLabel)
      if (item.fps != null && item.fps > 30) {
        append(" ${item.fps}fps")
      }
      append(" · ${outContainer.uppercase(Locale.US)}")
    }
  }
}
