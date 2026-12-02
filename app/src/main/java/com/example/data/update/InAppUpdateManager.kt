package com.example.data.update

import com.example.BuildConfig
import com.example.data.network.MediaExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val isUpdateAvailable: Boolean
)

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class Available(val info: AppUpdateInfo) : UpdateCheckState
    data class UpToDate(val currentVersion: String) : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

/**
 * Policy-compliant In-App Update checker.
 * Fetches release version metadata over HTTPS (GitHub Releases API or custom JSON manifest)
 * and directs the user to the official Store/Release page via ACTION_VIEW without downloading
 * or executing dynamic APK/DEX binaries at runtime.
 */
class InAppUpdateManager {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(20L, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdate(sourceInput: String): UpdateCheckState = withContext(Dispatchers.IO) {
        val trimmed = sourceInput.trim()
        if (trimmed.isBlank()) {
            return@withContext UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME)
        }

        val apiUrl = resolveFeedUrl(trimmed)
        return@withContext try {
            val req = Request.Builder()
                .url(apiUrl)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    return@withContext UpdateCheckState.Error("Update server HTTP ${resp.code}")
                }
                val body = resp.body?.string().orEmpty()
                val json = JSONObject(body)

                val rawTag = json.optString("tag_name")
                    .ifBlank { json.optString("versionName") }
                    .ifBlank { json.optString("version") }
                    .trim()

                if (rawTag.isBlank()) {
                    return@withContext UpdateCheckState.Error("Invalid update metadata")
                }

                val latestClean = rawTag.removePrefix("v").removePrefix("V").trim()
                val notes = json.optString("body")
                    .ifBlank { json.optString("releaseNotes") }
                    .ifBlank { "Bug fixes, faster engine, and stability improvements." }
                val htmlUrl = json.optString("html_url")
                    .ifBlank { json.optString("updateUrl") }
                    .ifBlank { defaultStoreUrl() }

                val hasUpdate = compareVersions(latestClean, BuildConfig.VERSION_NAME) > 0
                if (hasUpdate) {
                    UpdateCheckState.Available(
                        AppUpdateInfo(
                            currentVersion = BuildConfig.VERSION_NAME,
                            latestVersion = latestClean,
                            releaseNotes = notes.take(600),
                            releaseUrl = htmlUrl,
                            isUpdateAvailable = true
                        )
                    )
                } else {
                    UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME)
                }
            }
        } catch (e: Exception) {
            UpdateCheckState.Error(e.message?.take(80) ?: "Unable to check for updates")
        }
    }

    private fun resolveFeedUrl(source: String): String {
        return when {
            source.startsWith("http://", true) || source.startsWith("https://", true) -> {
                if (source.contains("github.com/", true) && !source.contains("api.github.com", true)) {
                    val path = source.substringAfter("github.com/").trim('/').split('/')
                    if (path.size >= 2) {
                        "https://api.github.com/repos/${path[0]}/${path[1]}/releases/latest"
                    } else source
                } else {
                    source
                }
            }
            source.contains('/') -> {
                val parts = source.trim('/').split('/')
                "https://api.github.com/repos/${parts[0]}/${parts[1]}/releases/latest"
            }
            else -> source
        }
    }

    companion object {
        fun defaultStoreUrl(): String =
            "https://apkpure.com/search?q=${BuildConfig.APPLICATION_ID}"

        fun playStoreUrl(): String =
            "https://play.google.com/store/apps/details?id=${BuildConfig.APPLICATION_ID}"

        fun compareVersions(remote: String, current: String): Int {
            val rParts = remote.split(Regex("[^0-9]+")).filter { it.isNotBlank() }.mapNotNull { it.toIntOrNull() }
            val cParts = current.split(Regex("[^0-9]+")).filter { it.isNotBlank() }.mapNotNull { it.toIntOrNull() }
            val maxLen = maxOf(rParts.size, cParts.size)
            for (i in 0 until maxLen) {
                val r = rParts.getOrElse(i) { 0 }
                val c = cParts.getOrElse(i) { 0 }
                if (r != c) return r.compareTo(c)
            }
            return 0
        }
    }
}
