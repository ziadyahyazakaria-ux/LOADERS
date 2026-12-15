package com.example.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.domain.model.AppSettings
import com.example.domain.model.AudioOutputFormat
import com.example.domain.model.ContainerPreference
import com.example.domain.model.LanguagePreference
import com.example.domain.model.QualityPreset
import com.example.domain.model.SaveLocationMode
import com.example.domain.model.ThemeMode
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.settingsDataStore: DataStore<Preferences> by preferencesDataStore(name = "loaders_settings")

class SettingsDataStore(private val context: Context) {

  private object Keys {
    val THEME_MODE = stringPreferencesKey("theme_mode")
    val LANGUAGE = stringPreferencesKey("language")
    val SAVE_LOCATION_MODE = stringPreferencesKey("save_location_mode")
    val CUSTOM_SAF_URI = stringPreferencesKey("custom_saf_uri")
    val CUSTOM_SAF_NAME = stringPreferencesKey("custom_saf_name")
    val DEFAULT_QUALITY = stringPreferencesKey("default_quality")
    val PREFERRED_CONTAINER = stringPreferencesKey("preferred_container")
    val AUDIO_OUTPUT_FORMAT = stringPreferencesKey("audio_output_format")
    val AUTO_SAVE_TO_DEVICE = booleanPreferencesKey("auto_save_to_device")
    val WIFI_ONLY_DOWNLOADS = booleanPreferencesKey("wifi_only_downloads")
    val CONCURRENT_DOWNLOADS = intPreferencesKey("concurrent_downloads")
    val NOTIFICATIONS_ENABLED = booleanPreferencesKey("notifications_enabled")
    val CLEANUP_TEMP_FILES = booleanPreferencesKey("cleanup_temp_files")
    val WIFI_ONLY_UPDATES = booleanPreferencesKey("wifi_only_updates")
    val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
  }

  val settingsFlow: Flow<AppSettings> = context.settingsDataStore.data.map { prefs ->
    AppSettings(
      themeMode = prefs[Keys.THEME_MODE]?.let { runCatching { ThemeMode.valueOf(it) }.getOrNull() } ?: ThemeMode.SYSTEM,
      language = prefs[Keys.LANGUAGE]?.let { runCatching { LanguagePreference.valueOf(it) }.getOrNull() } ?: LanguagePreference.SYSTEM,
      saveLocationMode = prefs[Keys.SAVE_LOCATION_MODE]?.let { runCatching { SaveLocationMode.valueOf(it) }.getOrNull() } ?: SaveLocationMode.MOVIES,
      customSafTreeUri = prefs[Keys.CUSTOM_SAF_URI],
      customSafDisplayName = prefs[Keys.CUSTOM_SAF_NAME],
      defaultQualityPreset = prefs[Keys.DEFAULT_QUALITY]?.let { runCatching { QualityPreset.valueOf(it) }.getOrNull() } ?: QualityPreset.BEST_AVAILABLE,
      preferredContainer = prefs[Keys.PREFERRED_CONTAINER]?.let { runCatching { ContainerPreference.valueOf(it) }.getOrNull() } ?: ContainerPreference.AUTO,
      audioOutputFormat = prefs[Keys.AUDIO_OUTPUT_FORMAT]?.let { runCatching { AudioOutputFormat.valueOf(it) }.getOrNull() } ?: AudioOutputFormat.M4A,
      autoSaveToDevice = prefs[Keys.AUTO_SAVE_TO_DEVICE] ?: true,
      wifiOnlyDownloads = prefs[Keys.WIFI_ONLY_DOWNLOADS] ?: false,
      concurrentDownloads = (prefs[Keys.CONCURRENT_DOWNLOADS] ?: 2).coerceIn(1, 4),
      notificationsEnabled = prefs[Keys.NOTIFICATIONS_ENABLED] ?: true,
      cleanupTempFiles = prefs[Keys.CLEANUP_TEMP_FILES] ?: true,
      wifiOnlyUpdates = prefs[Keys.WIFI_ONLY_UPDATES] ?: true,
      autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
    )
  }

  suspend fun currentSettings(): AppSettings = settingsFlow.first()

  suspend fun setThemeMode(mode: ThemeMode) {
    context.settingsDataStore.edit { it[Keys.THEME_MODE] = mode.name }
  }

  suspend fun setLanguage(language: LanguagePreference) {
    context.settingsDataStore.edit { it[Keys.LANGUAGE] = language.name }
  }

  suspend fun setSaveLocation(mode: SaveLocationMode, customUri: String? = null, customName: String? = null) {
    context.settingsDataStore.edit { prefs ->
      prefs[Keys.SAVE_LOCATION_MODE] = mode.name
      if (mode == SaveLocationMode.CUSTOM_SAF && customUri != null) {
        prefs[Keys.CUSTOM_SAF_URI] = customUri
        if (customName != null) prefs[Keys.CUSTOM_SAF_NAME] = customName
      }
    }
  }

  suspend fun setDefaultQuality(preset: QualityPreset) {
    context.settingsDataStore.edit { it[Keys.DEFAULT_QUALITY] = preset.name }
  }

  suspend fun setPreferredContainer(container: ContainerPreference) {
    context.settingsDataStore.edit { it[Keys.PREFERRED_CONTAINER] = container.name }
  }

  suspend fun setAudioOutputFormat(format: AudioOutputFormat) {
    context.settingsDataStore.edit { it[Keys.AUDIO_OUTPUT_FORMAT] = format.name }
  }

  suspend fun setAutoSaveToDevice(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.AUTO_SAVE_TO_DEVICE] = enabled }
  }

  suspend fun setWifiOnlyDownloads(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.WIFI_ONLY_DOWNLOADS] = enabled }
  }

  suspend fun setConcurrentDownloads(count: Int) {
    context.settingsDataStore.edit { it[Keys.CONCURRENT_DOWNLOADS] = count.coerceIn(1, 4) }
  }

  suspend fun setNotificationsEnabled(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.NOTIFICATIONS_ENABLED] = enabled }
  }

  suspend fun setCleanupTempFiles(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.CLEANUP_TEMP_FILES] = enabled }
  }

  suspend fun setWifiOnlyUpdates(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.WIFI_ONLY_UPDATES] = enabled }
  }

  suspend fun setAutoCheckUpdates(enabled: Boolean) {
    context.settingsDataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
  }
}
