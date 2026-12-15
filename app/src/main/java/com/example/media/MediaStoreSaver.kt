package com.example.media

import android.content.ActivityNotFoundException
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.core.Formatters
import com.example.domain.model.AppSettings
import com.example.domain.model.SaveLocationMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream

class MediaStoreSaver(private val context: Context) {

  private val appContext = context.applicationContext

  suspend fun saveToDestination(
    sourceFile: File,
    desiredBaseName: String,
    containerExt: String,
    isAudioOnly: Boolean,
    settings: AppSettings,
  ): Result<String> = withContext(Dispatchers.IO) {
    if (!sourceFile.exists() || sourceFile.length() == 0L) {
      return@withContext Result.failure(IllegalStateException("Source media file is missing or empty"))
    }
    val safeBase = Formatters.sanitizeFileName(desiredBaseName)
    val ext = containerExt.lowercase().ifBlank { if (isAudioOnly) "m4a" else "mp4" }
    val mimeType = mimeTypeForExtension(ext, isAudioOnly)

    return@withContext try {
      when {
        settings.saveLocationMode == SaveLocationMode.CUSTOM_SAF && !settings.customSafTreeUri.isNullOrBlank() -> {
          saveToSafTree(sourceFile, Uri.parse(settings.customSafTreeUri), safeBase, ext, mimeType)
        }
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
          val primary = saveViaMediaStore(sourceFile, safeBase, ext, mimeType, isAudioOnly, settings.saveLocationMode)
          if (primary.isSuccess || settings.saveLocationMode == SaveLocationMode.DOWNLOADS) {
            primary
          } else {
            // MediaStore.Video.Media / Audio.Media can reject .mkv/.webm/.opus on some Android builds; fall back to Downloads/LOADERS
            saveViaMediaStore(sourceFile, safeBase, ext, mimeType, isAudioOnly, SaveLocationMode.DOWNLOADS)
          }
        }
        else -> {
          saveToLegacyPublicOrAppDir(sourceFile, safeBase, ext, mimeType, isAudioOnly, settings.saveLocationMode)
        }
      }
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  private fun saveViaMediaStore(
    sourceFile: File,
    baseName: String,
    ext: String,
    mimeType: String,
    isAudioOnly: Boolean,
    mode: SaveLocationMode,
  ): Result<String> {
    val resolver = appContext.contentResolver
    val collection: Uri
    val relativePath: String

    if (mode == SaveLocationMode.MOVIES) {
      if (isAudioOnly) {
        collection = MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        relativePath = "${Environment.DIRECTORY_MUSIC}/LOADERS"
      } else {
        collection = MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        relativePath = "${Environment.DIRECTORY_MOVIES}/LOADERS"
      }
    } else {
      collection = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
      relativePath = "${Environment.DIRECTORY_DOWNLOADS}/LOADERS"
    }

    val nowMillis = System.currentTimeMillis()
    val nowSeconds = nowMillis / 1000L

    var insertedUri: Uri? = null
    for (attempt in 0..5) {
      val candidateName = if (attempt == 0) "$baseName.$ext" else "$baseName ($attempt).$ext"
      val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, candidateName)
        put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
        put(MediaStore.MediaColumns.DATE_ADDED, nowSeconds)
        put(MediaStore.MediaColumns.DATE_MODIFIED, nowSeconds)
        if (mode == SaveLocationMode.MOVIES) {
          put(MediaStore.MediaColumns.TITLE, baseName)
          if (!isAudioOnly) {
            put(MediaStore.Video.VideoColumns.DATE_TAKEN, nowMillis)
          }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
          put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
          put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
      }
      insertedUri = runCatching { resolver.insert(collection, values) }.getOrNull()
      if (insertedUri != null) break
    }

    val itemUri = insertedUri
      ?: return Result.failure(IllegalStateException("MediaStore insert rejected ($mimeType in $relativePath)"))

    return try {
      resolver.openOutputStream(itemUri)?.use { out ->
        FileInputStream(sourceFile).use { input ->
          input.copyTo(out, bufferSize = 64 * 1024)
        }
        out.flush()
      } ?: error("Cannot open MediaStore output stream")

      if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val completeValues = ContentValues().apply {
          put(MediaStore.MediaColumns.IS_PENDING, 0)
          put(MediaStore.MediaColumns.DATE_MODIFIED, System.currentTimeMillis() / 1000L)
        }
        resolver.update(itemUri, completeValues, null, null)
      }

      // Prompt OEM media scanners (MIUI/HyperOS, Samsung Gallery, Google Photos) to refresh immediately
      queryDiskPath(itemUri)?.let { diskPath ->
        MediaScannerConnection.scanFile(appContext, arrayOf(diskPath), arrayOf(mimeType), null)
      }

      Result.success(itemUri.toString())
    } catch (t: Throwable) {
      runCatching { resolver.delete(itemUri, null, null) }
      Result.failure(t)
    }
  }

  private fun saveToSafTree(
    sourceFile: File,
    treeUri: Uri,
    baseName: String,
    ext: String,
    mimeType: String,
  ): Result<String> {
    val resolver = appContext.contentResolver
    val parentDocId = DocumentsContract.getTreeDocumentId(treeUri)
    val parentDocUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, parentDocId)

    var createdUri: Uri? = null
    for (attempt in 0..5) {
      val candidateName = if (attempt == 0) "$baseName.$ext" else "$baseName ($attempt).$ext"
      createdUri = runCatching {
        DocumentsContract.createDocument(resolver, parentDocUri, mimeType, candidateName)
      }.getOrNull()
      if (createdUri != null) break
    }
    val targetUri = createdUri
      ?: return Result.failure(SecurityException("SAF destination folder is inaccessible or permission expired"))

    return try {
      resolver.openOutputStream(targetUri)?.use { out ->
        FileInputStream(sourceFile).use { input ->
          input.copyTo(out, bufferSize = 64 * 1024)
        }
        out.flush()
      } ?: error("Cannot open SAF output stream")
      Result.success(targetUri.toString())
    } catch (t: Throwable) {
      runCatching { DocumentsContract.deleteDocument(resolver, targetUri) }
      Result.failure(t)
    }
  }

  @Suppress("DEPRECATION")
  private fun saveToLegacyPublicOrAppDir(
    sourceFile: File,
    baseName: String,
    ext: String,
    mimeType: String,
    isAudioOnly: Boolean,
    mode: SaveLocationMode,
  ): Result<String> {
    val publicRoot = when {
      mode == SaveLocationMode.MOVIES && isAudioOnly ->
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MUSIC)
      mode == SaveLocationMode.MOVIES ->
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_MOVIES)
      else ->
        Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
    }
    val publicDir = File(publicRoot, "LOADERS")
    val canWritePublic = runCatching {
      (publicDir.exists() || publicDir.mkdirs()) && publicDir.canWrite()
    }.getOrDefault(false)

    val dir = if (canWritePublic) {
      publicDir
    } else {
      appContext.getExternalFilesDir(
        if (mode == SaveLocationMode.MOVIES && !isAudioOnly) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_DOWNLOADS,
      ) ?: File(appContext.filesDir, "downloads")
    }
    if (!dir.exists()) dir.mkdirs()

    var target = File(dir, "$baseName.$ext")
    var counter = 1
    while (target.exists()) {
      target = File(dir, "$baseName ($counter).$ext")
      counter++
    }
    sourceFile.copyTo(target, overwrite = false)
    if (canWritePublic) {
      MediaScannerConnection.scanFile(appContext, arrayOf(target.absolutePath), arrayOf(mimeType), null)
    }
    val providerUri = FileProvider.getUriForFile(
      appContext,
      "${appContext.packageName}.fileprovider",
      target,
    )
    return Result.success(providerUri.toString())
  }

  suspend fun copySavedMediaToUri(
    sourceUriString: String,
    targetUri: Uri,
  ): Result<Unit> = withContext(Dispatchers.IO) {
    return@withContext try {
      val sourceUri = Uri.parse(sourceUriString)
      val resolver = appContext.contentResolver
      resolver.openInputStream(sourceUri)?.use { input ->
        resolver.openOutputStream(targetUri)?.use { out ->
          input.copyTo(out, bufferSize = 64 * 1024)
          out.flush()
        } ?: error("Cannot open destination output stream")
      } ?: error("Source file is no longer accessible")
      Result.success(Unit)
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  fun describeSavedLocation(uriString: String?): String? {
    if (uriString.isNullOrBlank()) return null
    val uri = Uri.parse(uriString)
    return runCatching {
      val cols = arrayOf(
        MediaStore.MediaColumns.RELATIVE_PATH,
        MediaStore.MediaColumns.DISPLAY_NAME,
      )
      appContext.contentResolver.query(uri, cols, null, null, null)?.use { cursor ->
        if (!cursor.moveToFirst()) return@use null
        val relIdx = cursor.getColumnIndex(MediaStore.MediaColumns.RELATIVE_PATH)
        val nameIdx = cursor.getColumnIndex(MediaStore.MediaColumns.DISPLAY_NAME)
        val rel = if (relIdx >= 0) cursor.getString(relIdx)?.trimEnd('/') else null
        val name = if (nameIdx >= 0) cursor.getString(nameIdx) else null
        when {
          !rel.isNullOrBlank() && !name.isNullOrBlank() -> "$rel/$name"
          !rel.isNullOrBlank() -> rel
          !name.isNullOrBlank() -> name
          else -> null
        }
      } ?: appContext.contentResolver.query(
        uri,
        arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
        null,
        null,
        null,
      )?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0)?.takeIf { it.isNotBlank() } else null
      }
    }.getOrNull()
  }

  private fun queryDiskPath(uri: Uri): String? {
    return runCatching {
      @Suppress("DEPRECATION")
      appContext.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns.DATA), null, null, null)?.use { c ->
        if (c.moveToFirst()) c.getString(0)?.takeIf { it.isNotBlank() } else null
      }
    }.getOrNull()
  }

  fun exists(uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    val uri = Uri.parse(uriString)
    return try {
      appContext.contentResolver.openAssetFileDescriptor(uri, "r")?.use { afd ->
        afd.length != 0L
      } ?: false
    } catch (_: Exception) {
      false
    }
  }

  fun delete(uriString: String?): Boolean {
    if (uriString.isNullOrBlank()) return false
    val uri = Uri.parse(uriString)
    return try {
      appContext.contentResolver.delete(uri, null, null) > 0
    } catch (_: Exception) {
      runCatching { DocumentsContract.deleteDocument(appContext.contentResolver, uri) }.getOrDefault(false)
    }
  }

  fun buildOpenIntent(uriString: String, containerExt: String, isAudioOnly: Boolean): Intent {
    val uri = Uri.parse(uriString)
    val mime = resolveIntentMime(uri, containerExt, isAudioOnly)
    return Intent(Intent.ACTION_VIEW).apply {
      setDataAndType(uri, mime)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun openMedia(
    launcherContext: Context,
    uriString: String,
    containerExt: String,
    isAudioOnly: Boolean,
    title: String,
  ): Result<Unit> {
    val uri = Uri.parse(uriString)
    val primary = buildOpenIntent(uriString, containerExt, isAudioOnly)
    return try {
      launcherContext.startActivity(primary)
      Result.success(Unit)
    } catch (_: ActivityNotFoundException) {
      try {
        val wildcard = Intent(Intent.ACTION_VIEW).apply {
          setDataAndType(uri, if (isAudioOnly) "audio/*" else "video/*")
          addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        launcherContext.startActivity(Intent.createChooser(wildcard, title).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        Result.success(Unit)
      } catch (t: Throwable) {
        Result.failure(t)
      }
    } catch (t: Throwable) {
      Result.failure(t)
    }
  }

  fun buildShareIntent(uriString: String, containerExt: String, isAudioOnly: Boolean, title: String): Intent {
    val uri = Uri.parse(uriString)
    val mime = resolveIntentMime(uri, containerExt, isAudioOnly)
    val shareIntent = Intent(Intent.ACTION_SEND).apply {
      type = mime
      putExtra(Intent.EXTRA_STREAM, uri)
      putExtra(Intent.EXTRA_SUBJECT, title)
      addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
    return Intent.createChooser(shareIntent, title).apply {
      addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
  }

  fun shareMedia(
    launcherContext: Context,
    uriString: String,
    containerExt: String,
    isAudioOnly: Boolean,
    title: String,
  ): Result<Unit> {
    return runCatching {
      launcherContext.startActivity(buildShareIntent(uriString, containerExt, isAudioOnly, title))
    }
  }

  private fun resolveIntentMime(uri: Uri, containerExt: String, isAudioOnly: Boolean): String {
    val resolved = runCatching { appContext.contentResolver.getType(uri) }.getOrNull()
    if (!resolved.isNullOrBlank() && resolved != "application/octet-stream") {
      return resolved
    }
    return mimeTypeForExtension(containerExt, isAudioOnly)
  }

  companion object {
    fun mimeTypeForExtension(ext: String, isAudioOnly: Boolean): String {
      return when (ext.lowercase().trimStart('.')) {
        "mp4", "m4v" -> if (isAudioOnly) "audio/mp4" else "video/mp4"
        "webm" -> if (isAudioOnly) "audio/webm" else "video/webm"
        "mkv" -> "video/x-matroska"
        "3gp" -> "video/3gpp"
        "mov" -> "video/quicktime"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "opus" -> "audio/opus"
        "ogg", "oga" -> "audio/ogg"
        "aac" -> "audio/aac"
        "flac" -> "audio/flac"
        "wav" -> "audio/wav"
        else -> MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase())
          ?: if (isAudioOnly) "audio/mp4" else "video/mp4"
      }
    }
  }
}
