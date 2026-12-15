package com.example.media

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaMuxer
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.domain.media.MediaInspectionResult
import com.example.domain.media.MediaMerger
import com.yausername.ffmpeg.FFmpeg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.TimeUnit

class FfmpegMediaMerger(
  context: Context,
  private val diagnosticsLog: DiagnosticsLog,
) : MediaMerger {

  private val appContext = context.applicationContext
  private val json = Json { ignoreUnknownKeys = true }

  override suspend fun merge(videoFile: File, audioFile: File, outputFile: File): Result<File> =
    withContext(Dispatchers.IO) {
      if (!videoFile.exists() || videoFile.length() == 0L || !audioFile.exists() || audioFile.length() == 0L) {
        return@withContext Result.failure(AppError(ErrorCode.MERGE_FAILED, "Input track missing or empty"))
      }

      outputFile.parentFile?.mkdirs()
      val ext = outputFile.extension.lowercase()

      // 1. Run bundled FFmpeg stream copy first (properly interleaved, handles edit lists and B-frames)
      val copyResult = mergeWithFfmpeg(videoFile, audioFile, outputFile, transcodeAudioToAac = false)
      if (copyResult.isSuccess && verifyMergedStreams(copyResult.getOrThrow())) {
        return@withContext copyResult
      }
      if (copyResult.isFailure) {
        diagnosticsLog.log("MediaMerger", "FFmpeg stream copy failed: ${copyResult.exceptionOrNull()?.message}")
      }

      // 2. If target is mp4/m4a and audio codec (e.g. Opus/Vorbis) was rejected by mp4 muxer, transcode audio to AAC
      if (ext == "mp4" || ext == "m4a") {
        val aacResult = mergeWithFfmpeg(videoFile, audioFile, outputFile, transcodeAudioToAac = true)
        if (aacResult.isSuccess && verifyMergedStreams(aacResult.getOrThrow())) {
          return@withContext aacResult
        }
        if (aacResult.isFailure) {
          diagnosticsLog.log("MediaMerger", "FFmpeg AAC merge failed: ${aacResult.exceptionOrNull()?.message}")
        }
      }

      // 3. Fallback to Android MediaMuxer when container is natively supported
      if (ext == "mp4" || ext == "m4a" || ext == "webm") {
        val muxerResult = mergeWithMediaMuxer(videoFile, audioFile, outputFile)
        if (muxerResult.isSuccess && verifyMergedStreams(muxerResult.getOrThrow())) {
          return@withContext muxerResult
        }
        diagnosticsLog.log("MediaMerger", "MediaMuxer merge fallback failed: ${muxerResult.exceptionOrNull()?.message}")
      }

      // 4. Final fallback: mux losslessly into Matroska (.mkv) which supports almost every codec combination
      val mkvFallback = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.mkv")
      val mkvResult = mergeWithFfmpeg(videoFile, audioFile, mkvFallback, transcodeAudioToAac = false)
      if (mkvResult.isSuccess && verifyMergedStreams(mkvResult.getOrThrow())) {
        return@withContext mkvResult
      }

      Result.failure(
        AppError(
          ErrorCode.MERGE_FAILED,
          mkvResult.exceptionOrNull()?.message ?: copyResult.exceptionOrNull()?.message,
        ),
      )
    }

  override suspend fun extractAudio(sourceFile: File, outputFile: File): Result<File> =
    withContext(Dispatchers.IO) {
      if (!sourceFile.exists() || sourceFile.length() == 0L) {
        return@withContext Result.failure(AppError(ErrorCode.MERGE_FAILED, "Audio source file missing or empty"))
      }
      val sourceInfo = inspect(sourceFile)
      if (!sourceInfo.isValid || !sourceInfo.hasAudioTrack) {
        return@withContext Result.failure(AppError(ErrorCode.SOURCE_NO_AUDIO, "Source media has no audio track"))
      }

      outputFile.parentFile?.mkdirs()
      val targetExt = outputFile.extension.lowercase().ifBlank { "m4a" }
      val sourceExt = sourceFile.extension.lowercase()

      // Try fast lossless stream copy when container is compatible
      val copyCandidate = (targetExt == "m4a" && sourceExt in setOf("mp4", "m4a", "aac", "mov", "3gp")) ||
        (targetExt in setOf("opus", "ogg") && sourceExt in setOf("opus", "ogg", "oga", "webm")) ||
        (targetExt == "mp3" && sourceExt == "mp3" && !sourceInfo.hasVideoTrack && isRealMp3File(sourceFile, sourceInfo)) ||
        (targetExt != "mp3" && targetExt == sourceExt && !sourceInfo.hasVideoTrack)

      if (copyCandidate) {
        val copyRes = runFfmpegAudioExtract(sourceFile, outputFile, codecArgs = listOf("-c:a", "copy"))
        if (copyRes.isSuccess) {
          val out = copyRes.getOrThrow()
          val valid = if (targetExt == "mp3") verifyMp3Output(out) else verifyAudioStream(out)
          if (valid) return@withContext copyRes
        }
      }

      // Codec-specific clean extraction
      val codecArgs = when (targetExt) {
        "mp3" -> listOf("-c:a", "libmp3lame", "-q:a", "2")
        "opus", "ogg" -> listOf("-c:a", "libopus", "-b:a", "160k")
        else -> listOf("-c:a", "aac", "-b:a", "192k")
      }
      val transcodeRes = runFfmpegAudioExtract(sourceFile, outputFile, codecArgs = codecArgs)
      if (transcodeRes.isSuccess) {
        val out = transcodeRes.getOrThrow()
        val valid = if (targetExt == "mp3") verifyMp3Output(out) else verifyAudioStream(out)
        if (valid) return@withContext transcodeRes
      }

      // Strict MP3 rule: never silently replace a requested MP3 with an M4A container
      if (targetExt == "mp3") {
        runCatching { outputFile.delete() }
        return@withContext Result.failure(
          AppError(
            ErrorCode.MP3_ENCODING_FAILED,
            transcodeRes.exceptionOrNull()?.message ?: "libmp3lame unavailable or MP3 verification failed",
          ),
        )
      }

      // Universal M4A/AAC fallback only when an exotic non-MP3 audio codec (e.g. libopus) is unavailable
      if (targetExt != "m4a") {
        val m4aFallback = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.m4a")
        val fallbackRes = runFfmpegAudioExtract(sourceFile, m4aFallback, codecArgs = listOf("-c:a", "aac", "-b:a", "192k"))
        if (fallbackRes.isSuccess && verifyAudioStream(fallbackRes.getOrThrow())) {
          return@withContext fallbackRes
        }
      }

      Result.failure(
        AppError(
          ErrorCode.MERGE_FAILED,
          transcodeRes.exceptionOrNull()?.message ?: "Audio extraction failed",
        ),
      )
    }

  private suspend fun verifyMergedStreams(file: File): Boolean {
    val info = inspect(file)
    val ok = info.isValid && info.hasVideoTrack && info.hasAudioTrack
    if (!ok) {
      runCatching { file.delete() }
    }
    return ok
  }

  private suspend fun verifyAudioStream(file: File): Boolean {
    val info = inspect(file)
    val ok = info.isValid && info.hasAudioTrack && !info.hasVideoTrack
    if (!ok) {
      runCatching { file.delete() }
    }
    return ok
  }

  private suspend fun verifyMp3Output(file: File): Boolean {
    val info = inspect(file)
    val ok = info.isValid && info.hasAudioTrack && !info.hasVideoTrack && isRealMp3File(file, info)
    if (!ok) {
      runCatching { file.delete() }
    }
    return ok
  }

  internal fun isRealMp3File(file: File, inspection: MediaInspectionResult? = null): Boolean {
    if (!file.exists() || file.length() < 4L) return false
    val mime = inspection?.mimeType?.lowercase()
    if (mime != null && mime != "audio/mpeg" && mime != "audio/mp3") {
      return false
    }
    return runCatching {
      file.inputStream().use { input ->
        val header = ByteArray(16)
        val read = input.read(header)
        if (read < 3) return@use false
        val hasId3 = header[0] == 'I'.code.toByte() &&
          header[1] == 'D'.code.toByte() &&
          header[2] == '3'.code.toByte()
        val hasMpegSync = (header[0].toInt() and 0xFF) == 0xFF &&
          (header[1].toInt() and 0xE0) == 0xE0
        hasId3 || hasMpegSync || mime == "audio/mpeg"
      }
    }.getOrDefault(false)
  }

  private fun mergeWithMediaMuxer(videoFile: File, audioFile: File, outputFile: File): Result<File> {
    val videoExtractor = MediaExtractor()
    val audioExtractor = MediaExtractor()
    var muxer: MediaMuxer? = null

    return try {
      videoExtractor.setDataSource(videoFile.absolutePath)
      audioExtractor.setDataSource(audioFile.absolutePath)

      val videoTrackIdx = findTrackIndex(videoExtractor, "video/")
      val audioTrackIdx = findTrackIndex(audioExtractor, "audio/")
      if (videoTrackIdx < 0 || audioTrackIdx < 0) {
        return Result.failure(AppError(ErrorCode.MERGE_FAILED, "Missing video or audio stream"))
      }

      videoExtractor.selectTrack(videoTrackIdx)
      audioExtractor.selectTrack(audioTrackIdx)

      val videoFormat = videoExtractor.getTrackFormat(videoTrackIdx)
      val audioFormat = audioExtractor.getTrackFormat(audioTrackIdx)

      val muxerFormat = if (outputFile.extension.equals("webm", ignoreCase = true)) {
        MediaMuxer.OutputFormat.MUXER_OUTPUT_WEBM
      } else {
        MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4
      }
      muxer = MediaMuxer(outputFile.absolutePath, muxerFormat)
      val outVideoTrack = muxer.addTrack(videoFormat)
      val outAudioTrack = muxer.addTrack(audioFormat)
      muxer.start()

      copyTracksInterleaved(videoExtractor, audioExtractor, muxer, outVideoTrack, outAudioTrack)

      muxer.stop()
      if (!outputFile.exists() || outputFile.length() == 0L) {
        error("Muxed output file is empty")
      }
      Result.success(outputFile)
    } catch (t: Throwable) {
      runCatching { outputFile.delete() }
      Result.failure(AppError(ErrorCode.MERGE_FAILED, t.message))
    } finally {
      runCatching { muxer?.release() }
      runCatching { videoExtractor.release() }
      runCatching { audioExtractor.release() }
    }
  }

  private fun mergeWithFfmpeg(
    videoFile: File,
    audioFile: File,
    outputFile: File,
    transcodeAudioToAac: Boolean,
  ): Result<File> {
    runCatching { FFmpeg.getInstance().init(appContext) }
    val ffmpegBin = File(appContext.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    if (!ffmpegBin.exists()) {
      return Result.failure(AppError(ErrorCode.MERGE_FAILED, "FFmpeg binary unavailable"))
    }

    val tempOut = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.tmp.${outputFile.extension}")
    if (tempOut.exists()) tempOut.delete()

    val outExt = outputFile.extension.lowercase()
    val args = mutableListOf(
      ffmpegBin.absolutePath,
      "-y",
      "-fflags",
      "+genpts",
      "-i",
      videoFile.absolutePath,
      "-i",
      audioFile.absolutePath,
      "-map",
      "0:v:0",
      "-map",
      "1:a:0",
      "-c:v",
      "copy",
    )
    if (transcodeAudioToAac) {
      args += listOf("-c:a", "aac", "-b:a", "192k")
    } else {
      args += listOf("-c:a", "copy")
      if ((outExt == "mp4" || outExt == "m4a") && audioFile.extension.lowercase() in setOf("aac", "ts", "adts")) {
        args += listOf("-bsf:a", "aac_adtstoasc")
      }
    }
    args += listOf("-avoid_negative_ts", "make_zero")
    if (outExt == "mp4" || outExt == "m4a") {
      args += listOf("-movflags", "+faststart")
    }
    args += tempOut.absolutePath

    return runFfmpegProcess(args, tempOut, outputFile, timeoutSeconds = 120L)
  }

  private fun runFfmpegAudioExtract(
    sourceFile: File,
    outputFile: File,
    codecArgs: List<String>,
  ): Result<File> {
    runCatching { FFmpeg.getInstance().init(appContext) }
    val ffmpegBin = File(appContext.applicationInfo.nativeLibraryDir, "libffmpeg.so")
    if (!ffmpegBin.exists()) {
      return Result.failure(AppError(ErrorCode.MERGE_FAILED, "FFmpeg binary unavailable"))
    }

    val outExt = outputFile.extension.lowercase().ifBlank { "m4a" }
    val tempOut = File(outputFile.parentFile, "${outputFile.nameWithoutExtension}.extract.tmp.$outExt")
    if (tempOut.exists()) tempOut.delete()

    val args = mutableListOf(
      ffmpegBin.absolutePath,
      "-y",
      "-fflags",
      "+genpts",
      "-i",
      sourceFile.absolutePath,
      "-vn",
      "-map",
      "0:a:0",
    )
    args += codecArgs
    args += listOf("-avoid_negative_ts", "make_zero")
    if (outExt == "m4a") {
      args += listOf("-movflags", "+faststart")
    }
    args += tempOut.absolutePath

    return runFfmpegProcess(args, tempOut, outputFile, timeoutSeconds = 120L)
  }

  private fun runFfmpegProcess(
    args: List<String>,
    tempOut: File,
    outputFile: File,
    timeoutSeconds: Long,
  ): Result<File> {
    return try {
      val pb = ProcessBuilder(args).redirectErrorStream(true)
      pb.environment()["LD_LIBRARY_PATH"] = buildLdLibraryPath()
      val process = pb.start()
      val outputText = process.inputStream.bufferedReader().use { it.readText() }
      val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
      if (!finished) {
        process.destroyForcibly()
        tempOut.delete()
        error("FFmpeg timed out")
      }
      if (process.exitValue() != 0 || !tempOut.exists() || tempOut.length() == 0L) {
        tempOut.delete()
        error(outputText.lineSequence().lastOrNull { it.isNotBlank() } ?: "FFmpeg exit ${process.exitValue()}")
      }
      if (outputFile.exists() && outputFile.absolutePath != tempOut.absolutePath) {
        outputFile.delete()
      }
      if (!tempOut.renameTo(outputFile)) {
        tempOut.copyTo(outputFile, overwrite = true)
        tempOut.delete()
      }
      Result.success(outputFile)
    } catch (t: Throwable) {
      runCatching { tempOut.delete() }
      Result.failure(AppError(ErrorCode.MERGE_FAILED, t.message))
    }
  }

  override suspend fun inspect(file: File): MediaInspectionResult = withContext(Dispatchers.IO) {
    if (!file.exists() || file.length() == 0L) {
      return@withContext MediaInspectionResult(
        isValid = false,
        hasVideoTrack = false,
        hasAudioTrack = false,
        durationMillis = null,
        mimeType = null,
        width = null,
        height = null,
        detail = "File missing or empty",
      )
    }

    var combined = inspectWithMediaExtractor(file)
    if (combined.isValid && combined.hasVideoTrack && combined.hasAudioTrack) {
      return@withContext combined
    }

    // Consult ffprobe for containers/codecs MediaExtractor may miss (mkv, webm/opus, av1, ogg, eac3)
    val ffprobeResult = inspectWithFfprobe(file)
    if (ffprobeResult != null && ffprobeResult.isValid) {
      combined = mergeInspectionResults(combined, ffprobeResult)
      if (combined.isValid && combined.hasVideoTrack && combined.hasAudioTrack) {
        return@withContext combined
      }
    }

    // Also consult MediaMetadataRetriever whenever either track is still unreported
    val retrieverResult = inspectWithRetriever(file)
    if (retrieverResult != null && retrieverResult.isValid) {
      combined = mergeInspectionResults(combined, retrieverResult)
    }

    combined
  }

  private fun mergeInspectionResults(
    primary: MediaInspectionResult,
    secondary: MediaInspectionResult,
  ): MediaInspectionResult {
    val hasVideo = primary.hasVideoTrack || secondary.hasVideoTrack
    val hasAudio = primary.hasAudioTrack || secondary.hasAudioTrack
    return MediaInspectionResult(
      isValid = hasVideo || hasAudio,
      hasVideoTrack = hasVideo,
      hasAudioTrack = hasAudio,
      durationMillis = primary.durationMillis ?: secondary.durationMillis,
      mimeType = primary.mimeType ?: secondary.mimeType,
      width = primary.width ?: secondary.width,
      height = primary.height ?: secondary.height,
      detail = secondary.detail ?: primary.detail,
    )
  }

  private fun inspectWithMediaExtractor(file: File): MediaInspectionResult {
    val extractor = MediaExtractor()
    return try {
      extractor.setDataSource(file.absolutePath)
      var hasVideo = false
      var hasAudio = false
      var durationUs = 0L
      var primaryMime: String? = null
      var width: Int? = null
      var height: Int? = null

      for (i in 0 until extractor.trackCount) {
        val format = extractor.getTrackFormat(i)
        val mime = format.getString(MediaFormat.KEY_MIME).orEmpty()
        if (mime.startsWith("video/")) {
          hasVideo = true
          if (primaryMime == null) primaryMime = mime
          if (format.containsKey(MediaFormat.KEY_WIDTH)) width = format.getInteger(MediaFormat.KEY_WIDTH)
          if (format.containsKey(MediaFormat.KEY_HEIGHT)) height = format.getInteger(MediaFormat.KEY_HEIGHT)
        } else if (mime.startsWith("audio/")) {
          hasAudio = true
          if (primaryMime == null) primaryMime = mime
        }
        if (format.containsKey(MediaFormat.KEY_DURATION)) {
          durationUs = maxOf(durationUs, format.getLong(MediaFormat.KEY_DURATION))
        }
      }

      MediaInspectionResult(
        isValid = hasVideo || hasAudio,
        hasVideoTrack = hasVideo,
        hasAudioTrack = hasAudio,
        durationMillis = (durationUs / 1000L).takeIf { it > 0L },
        mimeType = primaryMime,
        width = width,
        height = height,
      )
    } catch (t: Throwable) {
      diagnosticsLog.log("MediaMerger", "MediaExtractor inspection fallback: ${t.message}")
      MediaInspectionResult(
        isValid = false,
        hasVideoTrack = false,
        hasAudioTrack = false,
        durationMillis = null,
        mimeType = null,
        width = null,
        height = null,
        detail = t.message,
      )
    } finally {
      runCatching { extractor.release() }
    }
  }

  private fun inspectWithFfprobe(file: File): MediaInspectionResult? {
    runCatching { FFmpeg.getInstance().init(appContext) }
    val ffprobeBin = File(appContext.applicationInfo.nativeLibraryDir, "libffprobe.so")
    if (!ffprobeBin.exists()) return null

    return runCatching {
      val pb = ProcessBuilder(
        ffprobeBin.absolutePath,
        "-v",
        "quiet",
        "-print_format",
        "json",
        "-show_streams",
        "-show_format",
        file.absolutePath,
      )
      pb.environment()["LD_LIBRARY_PATH"] = buildLdLibraryPath()
      val process = pb.start()
      val stdout = process.inputStream.bufferedReader().use { it.readText() }
      val finished = process.waitFor(20, TimeUnit.SECONDS)
      if (!finished) {
        process.destroyForcibly()
        return@runCatching null
      }
      if (process.exitValue() != 0 || stdout.isBlank()) return@runCatching null
      parseFfprobeJson(stdout, file.extension)
    }.onFailure { err ->
      diagnosticsLog.log("MediaMerger", "ffprobe inspection failed: ${err.message}")
    }.getOrNull()
  }

  private fun inspectWithRetriever(file: File): MediaInspectionResult? {
    val retriever = MediaMetadataRetriever()
    return try {
      retriever.setDataSource(file.absolutePath)
      val hasVideo = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO)
        ?.equals("yes", ignoreCase = true) == true
      val hasAudio = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)
        ?.equals("yes", ignoreCase = true) == true
      val durationMs = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()
      val width = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull()
      val height = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull()
      val mime = retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_MIMETYPE)
      MediaInspectionResult(
        isValid = hasVideo || hasAudio,
        hasVideoTrack = hasVideo,
        hasAudioTrack = hasAudio,
        durationMillis = durationMs,
        mimeType = mime,
        width = width,
        height = height,
      )
    } catch (_: Throwable) {
      null
    } finally {
      runCatching { retriever.release() }
    }
  }

  private fun buildLdLibraryPath(): String {
    val packagesDir = File(appContext.noBackupFilesDir, "youtubedl-android/packages")
    return listOf(
      File(packagesDir, "ffmpeg/usr/lib").absolutePath,
      File(packagesDir, "python/usr/lib").absolutePath,
      File(packagesDir, "aria2c/usr/lib").absolutePath,
      appContext.applicationInfo.nativeLibraryDir,
    ).joinToString(":")
  }

  override suspend fun cleanupTemporaryFiles(taskTempDir: File) {
    withContext(Dispatchers.IO) {
      runCatching {
        if (taskTempDir.exists()) {
          taskTempDir.deleteRecursively()
        }
      }
    }
  }

  private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
    for (i in 0 until extractor.trackCount) {
      val mime = extractor.getTrackFormat(i).getString(MediaFormat.KEY_MIME).orEmpty()
      if (mime.startsWith(mimePrefix)) return i
    }
    return -1
  }

  private fun copyTracksInterleaved(
    videoExtractor: MediaExtractor,
    audioExtractor: MediaExtractor,
    muxer: MediaMuxer,
    outVideoTrack: Int,
    outAudioTrack: Int,
  ) {
    val buffer = ByteBuffer.allocate(1024 * 1024)
    val bufferInfo = android.media.MediaCodec.BufferInfo()
    var videoTimeOffsetUs: Long? = null
    var audioTimeOffsetUs: Long? = null
    var videoDone = videoExtractor.sampleTime < 0L
    var audioDone = audioExtractor.sampleTime < 0L

    while (!videoDone || !audioDone) {
      val vTime = if (videoDone) -1L else videoExtractor.sampleTime
      val aTime = if (audioDone) -1L else audioExtractor.sampleTime
      if (vTime < 0L) videoDone = true
      if (aTime < 0L) audioDone = true
      if (videoDone && audioDone) break

      val pickVideo = !videoDone && (audioDone || vTime <= aTime)
      val extractor = if (pickVideo) videoExtractor else audioExtractor
      val outTrack = if (pickVideo) outVideoTrack else outAudioTrack
      val sampleSize = extractor.readSampleData(buffer, 0)
      if (sampleSize < 0) {
        if (pickVideo) videoDone = true else audioDone = true
        continue
      }

      val rawTime = extractor.sampleTime
      val normalizedTime = if (pickVideo) {
        val offset = videoTimeOffsetUs ?: (if (rawTime < 0L) -rawTime else 0L).also { videoTimeOffsetUs = it }
        (rawTime + offset).coerceAtLeast(0L)
      } else {
        val offset = audioTimeOffsetUs ?: (if (rawTime < 0L) -rawTime else 0L).also { audioTimeOffsetUs = it }
        (rawTime + offset).coerceAtLeast(0L)
      }

      bufferInfo.offset = 0
      bufferInfo.size = sampleSize
      bufferInfo.presentationTimeUs = normalizedTime
      @Suppress("DEPRECATION")
      bufferInfo.flags = if ((extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC) != 0) {
        android.media.MediaCodec.BUFFER_FLAG_KEY_FRAME
      } else {
        0
      }
      muxer.writeSampleData(outTrack, buffer, bufferInfo)
      if (!extractor.advance()) {
        if (pickVideo) videoDone = true else audioDone = true
      }
    }
  }

  internal fun parseFfprobeJson(rawJson: String, fileExtension: String): MediaInspectionResult {
    val parsed = json.decodeFromString<FfprobeResponseDto>(rawJson)
    val videoStream = parsed.streams.firstOrNull { it.codecType.equals("video", ignoreCase = true) }
    val audioStream = parsed.streams.firstOrNull { it.codecType.equals("audio", ignoreCase = true) }
    val durationMs = parsed.format?.duration?.toDoubleOrNull()?.let { (it * 1000.0).toLong() }
      ?.takeIf { it > 0L }
    val inferredExt = when {
      videoStream == null && audioStream?.codecName.equals("mp3", ignoreCase = true) -> "mp3"
      videoStream == null && audioStream?.codecName.equals("aac", ignoreCase = true) && fileExtension.isBlank() -> "m4a"
      else -> fileExtension
    }
    val primaryMime = MediaStoreSaver.mimeTypeForExtension(
      ext = inferredExt,
      isAudioOnly = videoStream == null && audioStream != null,
    )
    return MediaInspectionResult(
      isValid = videoStream != null || audioStream != null,
      hasVideoTrack = videoStream != null,
      hasAudioTrack = audioStream != null,
      durationMillis = durationMs,
      mimeType = primaryMime,
      width = videoStream?.width,
      height = videoStream?.height,
    )
  }

  @Serializable
  private data class FfprobeResponseDto(
    val streams: List<FfprobeStreamDto> = emptyList(),
    val format: FfprobeFormatDto? = null,
  )

  @Serializable
  private data class FfprobeStreamDto(
    @kotlinx.serialization.SerialName("codec_type") val codecType: String? = null,
    @kotlinx.serialization.SerialName("codec_name") val codecName: String? = null,
    val width: Int? = null,
    val height: Int? = null,
  )

  @Serializable
  private data class FfprobeFormatDto(
    val duration: String? = null,
  )
}
