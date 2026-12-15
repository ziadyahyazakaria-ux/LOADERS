package com.example.download

import android.content.Context
import android.os.SystemClock
import androidx.core.content.FileProvider
import com.example.core.AppError
import com.example.core.DiagnosticsLog
import com.example.core.ErrorCode
import com.example.core.Formatters
import com.example.core.NetworkMonitor
import com.example.data.repository.DownloadRepository
import com.example.data.settings.SettingsDataStore
import com.example.domain.engine.DownloadEngine
import com.example.domain.format.FormatSelectionRules
import com.example.domain.format.ResolvedFormatSelection
import com.example.domain.media.MediaMerger
import com.example.domain.model.AppSettings
import com.example.domain.model.DownloadProgressEvent
import com.example.domain.model.DownloadRequest
import com.example.domain.model.DownloadStatus
import com.example.domain.model.DownloadTaskRecord
import com.example.domain.model.FormatKind
import com.example.domain.model.MediaInfoResult
import com.example.domain.model.QualityPreset
import com.example.engine.YtDlpDownloadEngine
import com.example.media.MediaStoreSaver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

internal class DynamicPermitPool(initialLimit: Int) {
  private val mutex = Mutex()
  private var limit: Int = initialLimit.coerceIn(1, 4)
  private var activeCount: Int = 0
  private val waiters = ArrayDeque<CompletableDeferred<Unit>>()

  suspend fun setLimit(newLimit: Int) {
    val clamped = newLimit.coerceIn(1, 4)
    val toWake = mutableListOf<CompletableDeferred<Unit>>()
    mutex.withLock {
      limit = clamped
      while (activeCount < limit && waiters.isNotEmpty()) {
        val next = waiters.removeFirst()
        if (next.isActive) {
          activeCount++
          toWake += next
        }
      }
    }
    toWake.forEach { deferred ->
      if (!deferred.complete(Unit)) {
        release()
      }
    }
  }

  suspend fun acquire() {
    val waiter: CompletableDeferred<Unit>? = mutex.withLock {
      if (activeCount < limit) {
        activeCount++
        null
      } else {
        CompletableDeferred<Unit>().also { waiters.addLast(it) }
      }
    }
    if (waiter == null) return

    try {
      waiter.await()
    } catch (c: CancellationException) {
      val hadBeenGranted = mutex.withLock {
        val removedFromQueue = waiters.remove(waiter)
        !removedFromQueue && waiter.isCompleted && !waiter.isCancelled
      }
      if (hadBeenGranted) {
        release()
      }
      throw c
    }
  }

  suspend fun release() {
    var toWake: CompletableDeferred<Unit>? = null
    mutex.withLock {
      if (activeCount > 0) {
        activeCount--
      }
      while (activeCount < limit && waiters.isNotEmpty()) {
        val next = waiters.removeFirst()
        if (next.isActive) {
          activeCount++
          toWake = next
          break
        }
      }
    }
    if (toWake != null && !toWake!!.complete(Unit)) {
      release()
    }
  }

  suspend inline fun <T> withPermit(block: () -> T): T {
    acquire()
    return try {
      block()
    } finally {
      kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
        release()
      }
    }
  }
}

class DownloadQueueManager(
  context: Context,
  private val downloadRepository: DownloadRepository,
  private val settingsDataStore: SettingsDataStore,
  private val downloadEngine: DownloadEngine,
  private val mediaMerger: MediaMerger,
  private val mediaStoreSaver: MediaStoreSaver,
  private val networkMonitor: NetworkMonitor,
  private val diagnosticsLog: DiagnosticsLog,
) {
  private val appContext = context.applicationContext
  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private val liveProgress = MutableStateFlow<Map<String, DownloadProgressEvent>>(emptyMap())
  private val runningJobs = ConcurrentHashMap<String, Job>()
  private val permitPool = DynamicPermitPool(initialLimit = 2)

  val tasksFlow: Flow<List<DownloadTaskRecord>> = combine(
    downloadRepository.allTasks,
    liveProgress,
  ) { tasks, progressMap ->
    tasks.map { task ->
      val live = progressMap[task.id]
      if (live != null && task.status.isActiveWork) {
        task.copy(
          status = live.status,
          progressPercent = live.progressPercent,
          downloadedBytes = live.downloadedBytes,
          estimatedTotalBytes = live.estimatedTotalBytes ?: task.estimatedTotalBytes,
          speedBytesPerSecond = live.speedBytesPerSecond,
          etaSeconds = live.etaSeconds,
          supportsResume = live.supportsResume ?: task.supportsResume,
        )
      } else {
        task
      }
    }
  }

  init {
    scope.launch {
      settingsDataStore.settingsFlow.collect { settings ->
        permitPool.setLimit(settings.concurrentDownloads)
      }
    }
  }

  suspend fun enqueueDownload(
    mediaInfo: MediaInfoResult,
    selection: ResolvedFormatSelection,
    preset: QualityPreset,
  ): Result<String> {
    val taskId = UUID.randomUUID().toString()
    val tempDir = File(appContext.filesDir, "downloads_temp/$taskId").apply { mkdirs() }

    val availableBytes = Formatters.availableBytesInDir(tempDir)
    val requiredBytes = (selection.estimatedTotalBytes ?: 0L) + MIN_FREE_SPACE_BUFFER_BYTES
    if (selection.estimatedTotalBytes != null && availableBytes < requiredBytes) {
      tempDir.deleteRecursively()
      return Result.failure(AppError(ErrorCode.INSUFFICIENT_STORAGE))
    }

    val safeBaseName = Formatters.sanitizeFileName(mediaInfo.title)
    val now = System.currentTimeMillis()
    val record = DownloadTaskRecord(
      id = taskId,
      sourceUrl = mediaInfo.sourceUrl,
      extractorKey = mediaInfo.extractorKey,
      title = mediaInfo.title,
      thumbnailUrl = mediaInfo.thumbnailUrl,
      durationSeconds = mediaInfo.durationSeconds,
      selectedFormatId = selection.selectedFormatId,
      videoFormatId = selection.videoFormatId,
      audioFormatId = selection.audioFormatId,
      container = selection.container,
      qualityLabel = selection.qualityLabel,
      isAudioOnly = selection.isAudioOnly,
      requiresMerge = selection.requiresMerge,
      outputFileName = safeBaseName,
      temporaryFilePath = tempDir.absolutePath,
      finalUri = null,
      status = DownloadStatus.QUEUED,
      progressPercent = 0f,
      downloadedBytes = 0L,
      estimatedTotalBytes = selection.estimatedTotalBytes,
      speedBytesPerSecond = null,
      etaSeconds = null,
      supportsResume = true,
      createdAt = now,
      updatedAt = now,
      lastErrorCode = null,
      lastErrorMessage = null,
      expectsAudio = selection.expectsAudio,
      preset = preset,
      audioOutputFormat = selection.audioOutputFormat,
    )

    downloadRepository.upsert(record)
    diagnosticsLog.log("Queue", "Enqueued task $taskId (${selection.qualityLabel}, expectsAudio=${selection.expectsAudio})")
    DownloadForegroundService.start(appContext)
    launchTaskWorker(record, isResume = false)
    return Result.success(taskId)
  }

  fun pause(taskId: String) {
    scope.launch {
      downloadEngine.pause(taskId)
      runningJobs[taskId]?.cancel()
      runningJobs.remove(taskId)
      liveProgress.update { it - taskId }
      val current = downloadRepository.getTask(taskId) ?: return@launch
      if (!current.status.isTerminal) {
        downloadRepository.upsert(
          current.copy(
            status = DownloadStatus.PAUSED,
            speedBytesPerSecond = null,
            etaSeconds = null,
            updatedAt = System.currentTimeMillis(),
          ),
        )
      }
    }
  }

  fun resume(taskId: String) {
    scope.launch {
      val current = downloadRepository.getTask(taskId) ?: return@launch
      if (current.status == DownloadStatus.RESUME_UNSUPPORTED) {
        retry(taskId)
        return@launch
      }
      val updated = current.copy(
        status = DownloadStatus.QUEUED,
        lastErrorCode = null,
        lastErrorMessage = null,
        updatedAt = System.currentTimeMillis(),
      )
      downloadRepository.upsert(updated)
      DownloadForegroundService.start(appContext)
      launchTaskWorker(updated, isResume = true)
    }
  }

  fun retry(taskId: String) {
    scope.launch {
      val current = downloadRepository.getTask(taskId) ?: return@launch
      val shouldRestartFresh = current.status == DownloadStatus.RESUME_UNSUPPORTED ||
        current.status == DownloadStatus.CANCELLED ||
        current.lastErrorCode == ErrorCode.SOURCE_NO_AUDIO.name ||
        current.lastErrorCode == ErrorCode.MP3_ENCODING_FAILED.name
      if (shouldRestartFresh) {
        mediaMerger.cleanupTemporaryFiles(File(current.temporaryFilePath))
      }
      val reset = current.copy(
        status = DownloadStatus.QUEUED,
        progressPercent = if (shouldRestartFresh) 0f else current.progressPercent,
        downloadedBytes = if (shouldRestartFresh) 0L else current.downloadedBytes,
        speedBytesPerSecond = null,
        etaSeconds = null,
        lastErrorCode = null,
        lastErrorMessage = null,
        updatedAt = System.currentTimeMillis(),
      )
      downloadRepository.upsert(reset)
      DownloadForegroundService.start(appContext)
      launchTaskWorker(reset, isResume = !shouldRestartFresh)
    }
  }

  fun cancel(taskId: String) {
    scope.launch {
      downloadEngine.cancel(taskId)
      runningJobs[taskId]?.cancel()
      runningJobs.remove(taskId)
      liveProgress.update { it - taskId }
      val current = downloadRepository.getTask(taskId) ?: return@launch
      mediaMerger.cleanupTemporaryFiles(File(current.temporaryFilePath))
      downloadRepository.upsert(
        current.copy(
          status = DownloadStatus.CANCELLED,
          speedBytesPerSecond = null,
          etaSeconds = null,
          updatedAt = System.currentTimeMillis(),
        ),
      )
    }
  }

  fun deleteTask(taskId: String, deleteSavedFile: Boolean) {
    scope.launch {
      downloadEngine.cancel(taskId)
      runningJobs[taskId]?.cancel()
      runningJobs.remove(taskId)
      liveProgress.update { it - taskId }
      val current = downloadRepository.getTask(taskId)
      if (current != null) {
        if (deleteSavedFile && !current.finalUri.isNullOrBlank()) {
          mediaStoreSaver.delete(current.finalUri)
        }
        mediaMerger.cleanupTemporaryFiles(File(current.temporaryFilePath))
      }
      downloadRepository.deleteTask(taskId)
    }
  }

  /**
   * Saves a verified completed download that was held in internal app storage (when autoSaveToDevice = false)
   * into the user's configured device storage folder.
   */
  suspend fun saveTaskToDevice(taskId: String): Result<String> = withContext(Dispatchers.IO) {
    val task = downloadRepository.getTask(taskId)
      ?: return@withContext Result.failure(AppError(ErrorCode.STORAGE_SAVE_FAILED, "Task not found"))
    if (!task.finalUri.isNullOrBlank() && mediaStoreSaver.exists(task.finalUri)) {
      return@withContext Result.success(task.finalUri)
    }

    val stagedFile = findStagedMediaFile(task)
      ?: return@withContext Result.failure(AppError(ErrorCode.STORAGE_SAVE_FAILED, "Staged file missing"))

    val inspection = mediaMerger.inspect(stagedFile)
    val streamValid = verifyInspectionMatchesTask(task, inspection)
    if (!streamValid) {
      return@withContext Result.failure(
        AppError(
          if (!task.isAudioOnly && task.expectsAudio && !inspection.hasAudioTrack) {
            ErrorCode.SOURCE_NO_AUDIO
          } else {
            ErrorCode.VERIFY_FAILED
          },
          inspection.detail,
        ),
      )
    }

    val settings = settingsDataStore.currentSettings()
    val producedExt = stagedFile.extension.lowercase().ifBlank { task.container }
    val saveResult = mediaStoreSaver.saveToDestination(
      sourceFile = stagedFile,
      desiredBaseName = task.outputFileName,
      containerExt = producedExt,
      isAudioOnly = task.isAudioOnly,
      settings = settings,
    )
    if (saveResult.isFailure) {
      val errMsg = saveResult.exceptionOrNull()?.message.orEmpty()
      val isSpaceError = "no space" in errMsg.lowercase() || "enospc" in errMsg.lowercase()
      return@withContext Result.failure(
        AppError(if (isSpaceError) ErrorCode.INSUFFICIENT_STORAGE else ErrorCode.STORAGE_SAVE_FAILED, errMsg),
      )
    }

    val savedUri = saveResult.getOrThrow()
    if (settings.cleanupTempFiles) {
      mediaMerger.cleanupTemporaryFiles(File(task.temporaryFilePath))
    }
    downloadRepository.upsert(
      task.copy(
        finalUri = savedUri,
        container = producedExt,
        updatedAt = System.currentTimeMillis(),
      ),
    )
    diagnosticsLog.log("Queue", "Manually saved task $taskId to device folder")
    Result.success(savedUri)
  }

  fun findStagedMediaFile(task: DownloadTaskRecord): File? {
    val root = File(task.temporaryFilePath)
    if (!root.exists()) return null
    if (root.isFile) return root.takeIf { it.length() > 0L }

    val candidates = root.listFiles().orEmpty()
      .filter { file ->
        file.isFile &&
          file.length() > 0L &&
          !file.name.endsWith(".part", true) &&
          !file.name.endsWith(".ytdl", true) &&
          ".temp." !in file.name.lowercase() &&
          ".tmp." !in file.name.lowercase()
      }
    if (candidates.isEmpty()) return null
    return candidates.firstOrNull { it.extension.equals(task.container, ignoreCase = true) }
      ?: candidates.maxByOrNull { it.length() }
  }

  fun getPlayableUriString(task: DownloadTaskRecord): String? {
    if (!task.finalUri.isNullOrBlank()) return task.finalUri
    val staged = findStagedMediaFile(task) ?: return null
    return runCatching {
      FileProvider.getUriForFile(
        appContext,
        "${appContext.packageName}.fileprovider",
        staged,
      ).toString()
    }.getOrNull()
  }

  suspend fun restoreInterruptedTasksOnStartup(allowAutoStartService: Boolean) {
    val interrupted = downloadRepository.getInterruptedTasks()
    if (interrupted.isEmpty()) return

    var hasQueuedToStart = false
    for (task in interrupted) {
      if (task.status == DownloadStatus.QUEUED) {
        if (allowAutoStartService) {
          hasQueuedToStart = true
          launchTaskWorker(task, isResume = task.downloadedBytes > 0L)
        } else {
          downloadRepository.upsert(
            task.copy(status = DownloadStatus.PAUSED, updatedAt = System.currentTimeMillis()),
          )
        }
      } else {
        // Safely pause interrupted DOWNLOADING/MERGING/EXTRACTING tasks so .part files remain intact
        downloadRepository.upsert(
          task.copy(
            status = DownloadStatus.PAUSED,
            speedBytesPerSecond = null,
            etaSeconds = null,
            updatedAt = System.currentTimeMillis(),
          ),
        )
      }
    }
    if (hasQueuedToStart && allowAutoStartService) {
      DownloadForegroundService.start(appContext)
    }
  }

  private fun launchTaskWorker(
    initialRecord: DownloadTaskRecord,
    isResume: Boolean,
  ) {
    if (runningJobs[initialRecord.id]?.isActive == true) return

    val job = scope.launch {
      permitPool.withPermit {
        executeSingleTask(initialRecord.id, isResume)
      }
      runningJobs.remove(initialRecord.id)
      liveProgress.update { it - initialRecord.id }
    }
    runningJobs[initialRecord.id] = job
  }

  internal suspend fun executeSingleTask(
    taskId: String,
    isResume: Boolean,
  ) {
    var currentTask = downloadRepository.getTask(taskId) ?: return
    if (currentTask.status == DownloadStatus.CANCELLED || currentTask.status == DownloadStatus.PAUSED) return

    val settings = settingsDataStore.currentSettings()
    if (!networkMonitor.isOnline()) {
      failTask(currentTask, AppError(ErrorCode.NETWORK_LOST))
      return
    }
    if (settings.wifiOnlyDownloads && !networkMonitor.isUnmeteredWifi()) {
      val wifiErr = AppError(ErrorCode.WIFI_REQUIRED)
      downloadRepository.upsert(
        currentTask.copy(
          status = DownloadStatus.PAUSED,
          lastErrorCode = wifiErr.code.name,
          lastErrorMessage = wifiErr.userMessage(appContext),
          updatedAt = System.currentTimeMillis(),
        ),
      )
      return
    }

    var lastDbPersist = 0L
    val progressHandler: suspend (DownloadProgressEvent) -> Unit = { event ->
      liveProgress.update { it + (taskId to event) }
      val now = System.currentTimeMillis()
      if (now - lastDbPersist >= 500L || event.status == DownloadStatus.MERGING) {
        lastDbPersist = now
        downloadRepository.updateProgress(
          id = taskId,
          status = event.status,
          progressPercent = event.progressPercent,
          downloadedBytes = event.downloadedBytes,
          estimatedTotalBytes = event.estimatedTotalBytes,
          speedBps = event.speedBytesPerSecond,
          etaSeconds = event.etaSeconds,
        )
      }
    }

    var activeRequest = buildDownloadRequest(currentTask, isResume)
    downloadRepository.updateProgress(
      id = taskId,
      status = DownloadStatus.DOWNLOADING,
      progressPercent = currentTask.progressPercent,
      downloadedBytes = currentTask.downloadedBytes,
      estimatedTotalBytes = currentTask.estimatedTotalBytes,
      speedBps = null,
      etaSeconds = null,
    )

    var downloadResult = if (isResume) {
      downloadEngine.resume(activeRequest, progressHandler)
    } else {
      downloadEngine.startDownload(activeRequest, progressHandler)
    }

    var reExtractedOnce = false
    val firstErr = downloadResult.exceptionOrNull()
    if (firstErr is AppError && (firstErr.code == ErrorCode.URL_EXPIRED || firstErr.code == ErrorCode.NO_SUITABLE_FORMAT)) {
      reExtractedOnce = true
      val rebuilt = tryReExtractAndRebuild(
        task = currentTask,
        settings = settings,
        excludeFormatId = null,
      )
      if (rebuilt.isFailure) {
        val rebuildErr = (rebuilt.exceptionOrNull() as? AppError) ?: firstErr
        failTask(downloadRepository.getTask(taskId) ?: currentTask, rebuildErr)
        return
      }
      val rebuildData = rebuilt.getOrThrow()
      currentTask = rebuildData.updatedTask
      val sameFormats = rebuildData.formatsMatchPrevious
      activeRequest = buildDownloadRequest(currentTask, isResume = sameFormats)
      if (!sameFormats) {
        mediaMerger.cleanupTemporaryFiles(File(currentTask.temporaryFilePath))
        File(currentTask.temporaryFilePath).mkdirs()
        downloadResult = downloadEngine.startDownload(activeRequest.copy(isResume = false), progressHandler)
      } else {
        downloadResult = downloadEngine.resume(activeRequest, progressHandler)
      }
    }

    if (downloadResult.isFailure) {
      val err = downloadResult.exceptionOrNull()
      when (err) {
        is YtDlpDownloadEngine.PausedSignalException -> {
          val latest = downloadRepository.getTask(taskId) ?: return
          downloadRepository.upsert(
            latest.copy(
              status = DownloadStatus.PAUSED,
              speedBytesPerSecond = null,
              etaSeconds = null,
              updatedAt = System.currentTimeMillis(),
            ),
          )
        }
        is YtDlpDownloadEngine.CancelledSignalException -> {
          mediaMerger.cleanupTemporaryFiles(File(currentTask.temporaryFilePath))
          val latest = downloadRepository.getTask(taskId) ?: return
          downloadRepository.upsert(
            latest.copy(
              status = DownloadStatus.CANCELLED,
              speedBytesPerSecond = null,
              etaSeconds = null,
              updatedAt = System.currentTimeMillis(),
            ),
          )
        }
        is AppError -> {
          if (err.code == ErrorCode.RESUME_UNSUPPORTED) {
            val latest = downloadRepository.getTask(taskId) ?: return
            downloadRepository.upsert(
              latest.copy(
                status = DownloadStatus.RESUME_UNSUPPORTED,
                supportsResume = false,
                speedBytesPerSecond = null,
                etaSeconds = null,
                lastErrorCode = err.code.name,
                lastErrorMessage = err.userMessage(appContext),
                updatedAt = System.currentTimeMillis(),
              ),
            )
          } else if (err.code == ErrorCode.SOURCE_NO_AUDIO && !reExtractedOnce && currentTask.expectsAudio && !currentTask.isAudioOnly) {
            // Silent muxed clip returned when user wanted video + audio: try fresh extraction for another format
            reExtractedOnce = true
            val altAttempt = attemptAudioBearingFallback(currentTask, settings, progressHandler)
            if (altAttempt != null) {
              if (altAttempt.isSuccess) {
                finalizeVerifiedDownload(
                  taskId = taskId,
                  producedPath = altAttempt.getOrThrow(),
                  settings = settings,
                )
                return
              }
              val altErr = altAttempt.exceptionOrNull()
              failTask(
                downloadRepository.getTask(taskId) ?: currentTask,
                (altErr as? AppError) ?: AppError.fromEngineThrowable(altErr ?: err),
              )
              return
            }
            failTask(downloadRepository.getTask(taskId) ?: currentTask, err)
          } else {
            failTask(downloadRepository.getTask(taskId) ?: currentTask, err)
          }
        }
        else -> {
          failTask(downloadRepository.getTask(taskId) ?: currentTask, AppError.fromEngineThrowable(err ?: Exception("Unknown")))
        }
      }
      return
    }

    var producedPath = downloadResult.getOrThrow()
    var latest = downloadRepository.getTask(taskId) ?: currentTask

    downloadRepository.updateProgress(
      id = taskId,
      status = DownloadStatus.VERIFYING,
      progressPercent = 99f,
      downloadedBytes = File(producedPath).length(),
      estimatedTotalBytes = File(producedPath).length(),
      speedBps = null,
      etaSeconds = null,
    )

    var inspection = mediaMerger.inspect(File(producedPath))
    var streamValid = verifyInspectionMatchesTask(latest, inspection)

    // If video lacks audio when user expected video + audio, re-extract once for an audio-bearing alternative
    if (!streamValid && !latest.isAudioOnly && latest.expectsAudio && inspection.hasVideoTrack && !inspection.hasAudioTrack && !reExtractedOnce) {
      reExtractedOnce = true
      val altAttempt = attemptAudioBearingFallback(latest, settings, progressHandler)
      if (altAttempt != null && altAttempt.isSuccess) {
        producedPath = altAttempt.getOrThrow()
        latest = downloadRepository.getTask(taskId) ?: latest
        inspection = mediaMerger.inspect(File(producedPath))
        streamValid = verifyInspectionMatchesTask(latest, inspection)
      } else if (altAttempt != null && altAttempt.isFailure) {
        val altErr = altAttempt.exceptionOrNull()
        failTask(
          downloadRepository.getTask(taskId) ?: latest,
          (altErr as? AppError) ?: AppError.fromEngineThrowable(altErr ?: Exception("Missing audio")),
        )
        return
      }
    }

    if (!streamValid) {
      val verifyError = if (!latest.isAudioOnly && latest.expectsAudio && !inspection.hasAudioTrack) {
        AppError(ErrorCode.SOURCE_NO_AUDIO, inspection.detail)
      } else {
        AppError(ErrorCode.VERIFY_FAILED, inspection.detail)
      }
      failTask(latest, verifyError)
      return
    }

    finalizeVerifiedDownload(
      taskId = taskId,
      producedPath = producedPath,
      settings = settings,
      preComputedInspection = inspection,
    )
  }

  private suspend fun attemptAudioBearingFallback(
    task: DownloadTaskRecord,
    settings: AppSettings,
    progressHandler: suspend (DownloadProgressEvent) -> Unit,
  ): Result<String>? {
    val rebuilt = tryReExtractAndRebuild(
      task = task,
      settings = settings,
      excludeFormatId = task.selectedFormatId,
    )
    if (rebuilt.isFailure) return Result.failure(rebuilt.exceptionOrNull()!!)
    val rebuildData = rebuilt.getOrThrow()
    val updatedTask = rebuildData.updatedTask
    mediaMerger.cleanupTemporaryFiles(File(updatedTask.temporaryFilePath))
    File(updatedTask.temporaryFilePath).mkdirs()
    val newReq = buildDownloadRequest(updatedTask, isResume = false)
    return downloadEngine.startDownload(newReq, progressHandler)
  }

  private data class RebuildResult(
    val updatedTask: DownloadTaskRecord,
    val formatsMatchPrevious: Boolean,
  )

  private suspend fun tryReExtractAndRebuild(
    task: DownloadTaskRecord,
    settings: AppSettings,
    excludeFormatId: String?,
  ): Result<RebuildResult> {
    diagnosticsLog.log("Queue", "Re-extracting fresh formats for task ${task.id} (exclude=$excludeFormatId)")
    downloadRepository.updateProgress(
      id = task.id,
      status = DownloadStatus.EXTRACTING,
      progressPercent = task.progressPercent,
      downloadedBytes = task.downloadedBytes,
      estimatedTotalBytes = task.estimatedTotalBytes,
      speedBps = null,
      etaSeconds = null,
    )

    val freshMedia = try {
      downloadEngine.extractMediaFresh(task.sourceUrl)
    } catch (t: Throwable) {
      return Result.failure(AppError.fromEngineThrowable(t))
    }

    val filteredFormats = if (excludeFormatId.isNullOrBlank()) {
      freshMedia.formats
    } else {
      freshMedia.formats.filterNot { it.formatId == excludeFormatId }
    }
    val candidateMedia = freshMedia.copy(formats = filteredFormats)

    val resolved = resolveReplacementSelection(
      task = task,
      media = candidateMedia,
      settings = settings,
    ) ?: return Result.failure(
      AppError(
        if (!task.isAudioOnly && task.expectsAudio &&
          FormatSelectionRules.hasVideoFormats(freshMedia) &&
          !FormatSelectionRules.hasAnyAudioSource(freshMedia)
        ) {
          ErrorCode.SOURCE_NO_AUDIO
        } else {
          ErrorCode.NO_SUITABLE_FORMAT
        },
        "No matching format available after re-extraction",
      ),
    )

    val formatsMatchPrevious = resolved.selectedFormatId == task.selectedFormatId &&
      resolved.videoFormatId == task.videoFormatId &&
      resolved.audioFormatId == task.audioFormatId &&
      resolved.container.equals(task.container, ignoreCase = true)

    val updatedTask = task.copy(
      title = freshMedia.title.ifBlank { task.title },
      extractorKey = freshMedia.extractorKey.ifBlank { task.extractorKey },
      thumbnailUrl = freshMedia.thumbnailUrl ?: task.thumbnailUrl,
      durationSeconds = freshMedia.durationSeconds ?: task.durationSeconds,
      selectedFormatId = resolved.selectedFormatId,
      videoFormatId = resolved.videoFormatId,
      audioFormatId = resolved.audioFormatId,
      container = resolved.container,
      qualityLabel = resolved.qualityLabel,
      isAudioOnly = resolved.isAudioOnly,
      requiresMerge = resolved.requiresMerge,
      expectsAudio = resolved.expectsAudio,
      audioOutputFormat = resolved.audioOutputFormat,
      estimatedTotalBytes = resolved.estimatedTotalBytes ?: task.estimatedTotalBytes,
      downloadedBytes = if (formatsMatchPrevious) task.downloadedBytes else 0L,
      progressPercent = if (formatsMatchPrevious) task.progressPercent else 0f,
      updatedAt = System.currentTimeMillis(),
    )
    downloadRepository.upsert(updatedTask)
    return Result.success(RebuildResult(updatedTask = updatedTask, formatsMatchPrevious = formatsMatchPrevious))
  }

  private fun resolveReplacementSelection(
    task: DownloadTaskRecord,
    media: MediaInfoResult,
    settings: AppSettings,
  ): ResolvedFormatSelection? {
    if (media.formats.isEmpty()) return null
    if (task.preset == QualityPreset.MANUAL) {
      val exactMatch = when {
        task.isAudioOnly && !task.audioFormatId.isNullOrBlank() ->
          media.formats.firstOrNull { it.formatId == task.audioFormatId }
        !task.videoFormatId.isNullOrBlank() ->
          media.formats.firstOrNull { it.formatId == task.videoFormatId }
        else -> media.formats.firstOrNull { it.formatId == task.selectedFormatId }
      }
      if (exactMatch != null) {
        return FormatSelectionRules.resolveManualOrNull(
          mediaInfo = media,
          chosen = exactMatch,
          preferredContainer = settings.preferredContainer,
          audioOutputFormat = task.audioOutputFormat,
          includeAudioWithVideo = task.expectsAudio,
        )
      }
      // If manual video format ID rotated on CDN, match same height/kind when possible
      val targetHeight = HEIGHT_REGEX.find(task.qualityLabel)?.groupValues?.getOrNull(1)?.toIntOrNull()
      if (!task.isAudioOnly && targetHeight != null) {
        val sameHeight = media.formats.firstOrNull {
          it.height == targetHeight &&
            (it.kind == FormatKind.VIDEO_WITH_AUDIO ||
              (it.kind == FormatKind.VIDEO_ONLY && (!task.expectsAudio || media.formats.any { f -> f.kind == FormatKind.AUDIO_ONLY })))
        }
        if (sameHeight != null) {
          return FormatSelectionRules.resolveManualOrNull(
            mediaInfo = media,
            chosen = sameHeight,
            preferredContainer = settings.preferredContainer,
            audioOutputFormat = task.audioOutputFormat,
            includeAudioWithVideo = task.expectsAudio,
          )
        }
      }
      return null
    }

    return FormatSelectionRules.resolvePreset(
      mediaInfo = media,
      preset = task.preset,
      preferredContainer = settings.preferredContainer,
      audioOutputFormat = task.audioOutputFormat,
      includeAudioWithVideo = task.expectsAudio,
    )
  }

  private fun buildDownloadRequest(task: DownloadTaskRecord, isResume: Boolean): DownloadRequest {
    return DownloadRequest(
      taskId = task.id,
      sourceUrl = task.sourceUrl,
      title = task.title,
      extractorKey = task.extractorKey,
      thumbnailUrl = task.thumbnailUrl,
      durationSeconds = task.durationSeconds,
      preset = task.preset,
      selectedFormatId = task.selectedFormatId,
      videoFormatId = task.videoFormatId,
      audioFormatId = task.audioFormatId,
      container = task.container,
      outputFileName = task.outputFileName,
      estimatedTotalBytes = task.estimatedTotalBytes,
      requiresMerge = task.requiresMerge,
      isAudioOnly = task.isAudioOnly,
      tempDirPath = task.temporaryFilePath,
      isResume = isResume,
      qualityLabel = task.qualityLabel,
      expectsAudio = task.expectsAudio,
      audioOutputFormat = task.audioOutputFormat,
    )
  }

  private suspend fun verifyInspectionMatchesTask(
    task: DownloadTaskRecord,
    inspection: com.example.domain.media.MediaInspectionResult,
  ): Boolean {
    if (!inspection.isValid) return false
    return if (task.isAudioOnly) {
      inspection.hasAudioTrack && !inspection.hasVideoTrack
    } else {
      inspection.hasVideoTrack && (!task.expectsAudio || inspection.hasAudioTrack)
    }
  }

  private suspend fun finalizeVerifiedDownload(
    taskId: String,
    producedPath: String,
    settings: AppSettings,
    preComputedInspection: com.example.domain.media.MediaInspectionResult? = null,
  ) {
    val latest = downloadRepository.getTask(taskId) ?: return
    val producedFile = File(producedPath)
    val inspection = preComputedInspection ?: mediaMerger.inspect(producedFile)
    val producedExt = producedFile.extension.lowercase().ifBlank { latest.container }
    val finalSize = producedFile.length()
    val durationSec = inspection.durationMillis?.div(1000L) ?: latest.durationSeconds
    val updatedQualityLabel = if (!producedExt.equals(latest.container, ignoreCase = true) &&
      latest.qualityLabel.contains(latest.container, ignoreCase = true)
    ) {
      latest.qualityLabel.replace(Regex(Regex.escape(latest.container), RegexOption.IGNORE_CASE), producedExt.uppercase())
    } else {
      latest.qualityLabel
    }

    var savedUri: String? = null
    if (settings.autoSaveToDevice) {
      val saveStartMs = SystemClock.elapsedRealtime()
      val saveResult = mediaStoreSaver.saveToDestination(
        sourceFile = producedFile,
        desiredBaseName = latest.outputFileName,
        containerExt = producedExt,
        isAudioOnly = latest.isAudioOnly,
        settings = settings,
      )
      if (saveResult.isFailure) {
        val errMsg = saveResult.exceptionOrNull()?.message.orEmpty()
        val isSpaceError = "no space" in errMsg.lowercase() || "enospc" in errMsg.lowercase()
        val code = if (isSpaceError) ErrorCode.INSUFFICIENT_STORAGE else ErrorCode.STORAGE_SAVE_FAILED
        failTask(latest, AppError(code, errMsg))
        return
      }
      savedUri = saveResult.getOrThrow()
      val saveElapsed = (SystemClock.elapsedRealtime() - saveStartMs).coerceAtLeast(0L)
      diagnosticsLog.log("Queue", "Saved task $taskId to MediaStore in ${saveElapsed}ms")

      if (settings.cleanupTempFiles) {
        mediaMerger.cleanupTemporaryFiles(File(latest.temporaryFilePath))
      }
    } else {
      // Auto-save is OFF: keep verified output intact inside app staging dir, clean leftover scraps only
      val tempDir = File(latest.temporaryFilePath)
      tempDir.listFiles().orEmpty().forEach { child ->
        if (child.absolutePath != producedFile.absolutePath) {
          runCatching { child.deleteRecursively() }
        }
      }
      diagnosticsLog.log("Queue", "Completed task $taskId in app storage (auto-save disabled)")
    }

    downloadRepository.upsert(
      latest.copy(
        container = producedExt,
        qualityLabel = updatedQualityLabel,
        finalUri = savedUri,
        durationSeconds = durationSec,
        status = DownloadStatus.COMPLETED,
        progressPercent = 100f,
        downloadedBytes = finalSize,
        estimatedTotalBytes = finalSize,
        speedBytesPerSecond = null,
        etaSeconds = 0L,
        lastErrorCode = null,
        lastErrorMessage = null,
        updatedAt = System.currentTimeMillis(),
      ),
    )
    diagnosticsLog.log("Queue", "Completed and verified task $taskId (${latest.outputFileName}.$producedExt)")
  }

  private suspend fun failTask(task: DownloadTaskRecord, error: AppError) {
    diagnosticsLog.log("Queue", "Task ${task.id} error [${error.code}]: ${error.technicalDetail}")
    val baseMessage = error.userMessage(appContext)
    val detail = error.technicalDetail?.trim()?.takeIf {
      it.isNotEmpty() && !it.equals(error.code.name, ignoreCase = true)
    }
    val combinedMessage = if (detail != null) "$baseMessage\n($detail)" else baseMessage
    downloadRepository.upsert(
      task.copy(
        status = DownloadStatus.FAILED,
        speedBytesPerSecond = null,
        etaSeconds = null,
        lastErrorCode = error.code.name,
        lastErrorMessage = combinedMessage,
        updatedAt = System.currentTimeMillis(),
      ),
    )
  }

  companion object {
    private const val MIN_FREE_SPACE_BUFFER_BYTES = 20L * 1024L * 1024L
    private val HEIGHT_REGEX = Regex("""(\d{3,4})p""")
  }
}
