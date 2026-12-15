package com.example.domain.model

enum class ComponentType {
  YT_DLP,
  ANDROID_WRAPPER,
  FFMPEG,
  FFPROBE,
  YT_DLP_EJS,
  JS_RUNTIME,
}

enum class ComponentUpdateStatus {
  UP_TO_DATE,
  UPDATE_AVAILABLE,
  CHECKING,
  UPDATING,
  FAILED,
  UNAVAILABLE,
}

enum class ComponentUpdateStrategy {
  /** Updated via youtubedl-android's official yt-dlp updater / verified release download */
  RUNTIME_UPDATABLE,
  /** Bundled inside the signed APK/AAR (DCL-prohibited native libs); tracks official GitHub Releases */
  APP_RELEASE_BUNDLED,
}

data class ComponentRecord(
  val componentId: String,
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
  val releaseNotes: String? = null,
  val updateSizeBytes: Long? = null,
  val downloadAssetUrl: String? = null,
  val canRollback: Boolean = false,
)

data class UpdateHistoryRecord(
  val id: Long = 0,
  val componentId: String,
  val componentName: String,
  val fromVersion: String,
  val toVersion: String,
  val sourceUrl: String,
  val succeeded: Boolean,
  val message: String,
  val timestamp: Long,
)

data class OpenSourceLicenseInfo(
  val name: String,
  val version: String,
  val licenseName: String,
  val repositoryUrl: String,
  val notice: String,
)
