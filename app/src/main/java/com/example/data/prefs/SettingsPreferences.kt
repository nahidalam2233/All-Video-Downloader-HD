package com.example.data.prefs

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.example.model.DownloadOptions
import com.example.model.Quality
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.dataStore by preferencesDataStore(name = "downloader_prefs")

data class UserPreferencesState(
    val options: DownloadOptions = DownloadOptions(),
    val bdixMode: Boolean = true,
    val networkMerge: Boolean = false,
    val mergeThreads: Int = 4,
    val speedLimitMbPerSec: Int = 0, // 0 = Unlimited
    val updateSource: String = "",
    val autoCheckUpdates: Boolean = true,
    val lastNotifiedVersion: String = ""
)

class SettingsPreferences(private val context: Context) {
    private object Keys {
        val QUALITY = stringPreferencesKey("quality")
        val SUBTITLES = booleanPreferencesKey("subtitles")
        val PLAYLIST = booleanPreferencesKey("playlist")
        val EMBED_THUMB = booleanPreferencesKey("embed_thumb")
        val BDIX_MODE = booleanPreferencesKey("bdix_mode")
        val NETWORK_MERGE = booleanPreferencesKey("network_merge")
        val MERGE_THREADS = intPreferencesKey("merge_threads")
        val SPEED_LIMIT_MB = intPreferencesKey("speed_limit_mb")
        val UPDATE_SOURCE = stringPreferencesKey("update_source")
        val AUTO_CHECK_UPDATES = booleanPreferencesKey("auto_check_updates")
        val LAST_NOTIFIED_VERSION = stringPreferencesKey("last_notified_version")
    }

    val state: Flow<UserPreferencesState> = context.dataStore.data.map { prefs ->
        val quality = prefs[Keys.QUALITY]?.let { name ->
            runCatching { Quality.valueOf(name) }.getOrNull()
        } ?: Quality.BEST
        UserPreferencesState(
            options = DownloadOptions(
                quality = quality,
                subtitles = prefs[Keys.SUBTITLES] ?: false,
                playlist = prefs[Keys.PLAYLIST] ?: false,
                embedThumb = prefs[Keys.EMBED_THUMB] ?: true
            ),
            bdixMode = prefs[Keys.BDIX_MODE] ?: true,
            networkMerge = prefs[Keys.NETWORK_MERGE] ?: false,
            mergeThreads = (prefs[Keys.MERGE_THREADS] ?: 4).coerceIn(2, 8),
            speedLimitMbPerSec = (prefs[Keys.SPEED_LIMIT_MB] ?: 0).coerceIn(0, 50),
            updateSource = prefs[Keys.UPDATE_SOURCE] ?: "",
            autoCheckUpdates = prefs[Keys.AUTO_CHECK_UPDATES] ?: true,
            lastNotifiedVersion = prefs[Keys.LAST_NOTIFIED_VERSION] ?: ""
        )
    }

    suspend fun saveOptions(options: DownloadOptions) {
        context.dataStore.edit { prefs ->
            prefs[Keys.QUALITY] = options.quality.name
            prefs[Keys.SUBTITLES] = options.subtitles
            prefs[Keys.PLAYLIST] = options.playlist
            prefs[Keys.EMBED_THUMB] = options.embedThumb
        }
    }

    suspend fun setBdixMode(enabled: Boolean) {
        context.dataStore.edit { it[Keys.BDIX_MODE] = enabled }
    }

    suspend fun setNetworkMerge(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NETWORK_MERGE] = enabled }
    }

    suspend fun setMergeThreads(threads: Int) {
        context.dataStore.edit { it[Keys.MERGE_THREADS] = threads.coerceIn(2, 8) }
    }

    suspend fun setSpeedLimitMbPerSec(limitMb: Int) {
        context.dataStore.edit { it[Keys.SPEED_LIMIT_MB] = limitMb.coerceIn(0, 50) }
    }

    suspend fun setUpdateSource(source: String) {
        context.dataStore.edit { it[Keys.UPDATE_SOURCE] = source.trim() }
    }

    suspend fun setAutoCheckUpdates(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_CHECK_UPDATES] = enabled }
    }

    suspend fun setLastNotifiedVersion(version: String) {
        context.dataStore.edit { it[Keys.LAST_NOTIFIED_VERSION] = version.trim() }
    }
}
