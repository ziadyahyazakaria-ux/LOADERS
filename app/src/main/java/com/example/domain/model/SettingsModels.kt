package com.example.domain.model

enum class ThemeMode {
  SYSTEM,
  LIGHT,
  DARK,
}

enum class LanguagePreference(val tag: String?) {
  SYSTEM(null),
  ARABIC("ar"),
  ENGLISH("en"),
}

enum class SaveLocationMode {
  DOWNLOADS,
  MOVIES,
  CUSTOM_SAF,
}

enum class ContainerPreference {
  AUTO,
  MP4,
  WEBM,
}

enum class AudioOutputFormat(val ext: String) {
  MP3("mp3"),
  M4A("m4a"),
}

data class AppSettings(
  val themeMode: ThemeMode = ThemeMode.SYSTEM,
  val language: LanguagePreference = LanguagePreference.SYSTEM,
  val saveLocationMode: SaveLocationMode = SaveLocationMode.MOVIES,
  val customSafTreeUri: String? = null,
  val customSafDisplayName: String? = null,
  val defaultQualityPreset: QualityPreset = QualityPreset.BEST_AVAILABLE,
  val preferredContainer: ContainerPreference = ContainerPreference.AUTO,
  val audioOutputFormat: AudioOutputFormat = AudioOutputFormat.M4A,
  val autoSaveToDevice: Boolean = true,
  val wifiOnlyDownloads: Boolean = false,
  val concurrentDownloads: Int = 2,
  val notificationsEnabled: Boolean = true,
  val cleanupTempFiles: Boolean = true,
  val wifiOnlyUpdates: Boolean = true,
  val autoCheckUpdates: Boolean = true,
)
