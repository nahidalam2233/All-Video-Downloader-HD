package com.example.data.update

import com.example.BuildConfig
import com.example.data.network.MediaExtractor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class AppUpdateInfo(
    val currentVersion: String,
    val latestVersion: String,
    val releaseNotes: String,
    val releaseUrl: String,
    val isUpdateAvailable: Boolean,
    val resolvedRepo: String = ""
)

sealed interface UpdateCheckState {
    data object Idle : UpdateCheckState
    data object Checking : UpdateCheckState
    data class Available(val info: AppUpdateInfo) : UpdateCheckState
    data class UpToDate(val currentVersion: String, val resolvedRepo: String = "") : UpdateCheckState
    data class Error(val message: String) : UpdateCheckState
}

/**
 * Policy-compliant In-App Update checker with GitHub Releases + Push Commit detection.
 * Automatically discovers the project's GitHub repository (via user setting, CI-injected
 * BuildConfig.DEFAULT_UPDATE_REPO, or owner repo lookup) and notifies the user whenever a new
 * push/release lands on GitHub. Opens the official Release/Store page via ACTION_VIEW without
 * downloading or executing external APK/DEX binaries at runtime.
 */
class InAppUpdateManager {

    private val client = OkHttpClient.Builder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(20L, TimeUnit.SECONDS)
        .build()

    suspend fun checkForUpdate(
        sourceInput: String,
        lastSeenVersion: String = ""
    ): UpdateCheckState = withContext(Dispatchers.IO) {
        val effectiveSource = resolveEffectiveSource(sourceInput)
        if (effectiveSource.isBlank()) {
            return@withContext UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME)
        }

        val resolvedSlug = extractRepoSlug(effectiveSource).orEmpty()
        val releaseApiUrl = resolveFeedUrl(effectiveSource)

        return@withContext try {
            val req = Request.Builder()
                .url(releaseApiUrl)
                .header("Accept", "application/vnd.github+json, application/json")
                .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
                .build()

            client.newCall(req).execute().use { resp ->
                if (resp.code == 404 && resolvedSlug.isNotBlank()) {
                    return@withContext checkLatestCommitFallback(resolvedSlug, lastSeenVersion)
                }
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

                val buildSha = BuildConfig.BUILD_COMMIT_SHA
                val hasNewShaInRelease = buildSha.isNotBlank() &&
                    notes.contains("commit ", ignoreCase = true) &&
                    !notes.contains(buildSha, ignoreCase = true)

                val hasUpdate = compareVersions(latestClean, BuildConfig.VERSION_NAME) > 0 || hasNewShaInRelease
                if (hasUpdate) {
                    UpdateCheckState.Available(
                        AppUpdateInfo(
                            currentVersion = BuildConfig.VERSION_NAME,
                            latestVersion = latestClean,
                            releaseNotes = notes.take(600),
                            releaseUrl = htmlUrl,
                            isUpdateAvailable = true,
                            resolvedRepo = resolvedSlug
                        )
                    )
                } else {
                    UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME, resolvedSlug)
                }
            }
        } catch (e: Exception) {
            UpdateCheckState.Error(e.message?.take(80) ?: "Unable to check for updates")
        }
    }

    private fun checkLatestCommitFallback(
        repoSlug: String,
        lastSeenVersion: String
    ): UpdateCheckState {
        val commitsUrl = "https://api.github.com/repos/$repoSlug/commits?per_page=1"
        val req = Request.Builder()
            .url(commitsUrl)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                return UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME, repoSlug)
            }
            val arr = JSONArray(resp.body?.string().orEmpty())
            if (arr.length() == 0) {
                return UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME, repoSlug)
            }
            val latest = arr.getJSONObject(0)
            val fullSha = latest.optString("sha")
            val shortSha = fullSha.take(7)
            val message = latest.optJSONObject("commit")?.optString("message")?.lines()?.firstOrNull().orEmpty()
            val htmlUrl = "https://github.com/$repoSlug/actions"

            val localSha = BuildConfig.BUILD_COMMIT_SHA
            val seenTag = "git-$shortSha"
            val isNewerPush = shortSha.isNotBlank() &&
                (localSha.isBlank() || !fullSha.startsWith(localSha, ignoreCase = true)) &&
                lastSeenVersion != seenTag

            // Only surface commit fallback if a commit exists and differs from the running CI SHA
            return if (isNewerPush && localSha.isNotBlank()) {
                UpdateCheckState.Available(
                    AppUpdateInfo(
                        currentVersion = BuildConfig.VERSION_NAME,
                        latestVersion = seenTag,
                        releaseNotes = "New commit pushed to $repoSlug: $message",
                        releaseUrl = htmlUrl,
                        isUpdateAvailable = true,
                        resolvedRepo = repoSlug
                    )
                )
            } else {
                UpdateCheckState.UpToDate(BuildConfig.VERSION_NAME, repoSlug)
            }
        }
    }

    private fun resolveEffectiveSource(sourceInput: String): String {
        val explicit = sourceInput.trim()
        if (explicit.isNotBlank()) return explicit
        if (BuildConfig.DEFAULT_UPDATE_REPO.isNotBlank()) return BuildConfig.DEFAULT_UPDATE_REPO
        return discoverOwnerRepo()
    }

    private fun discoverOwnerRepo(): String {
        return runCatching {
            val req = Request.Builder()
                .url("https://api.github.com/users/$DEFAULT_GITHUB_OWNER/repos?sort=pushed&per_page=15")
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use ""
                val arr = JSONArray(resp.body?.string().orEmpty())
                for (i in 0 until arr.length()) {
                    val obj = arr.getJSONObject(i)
                    val fullName = obj.optString("full_name")
                    val name = obj.optString("name").lowercase()
                    if (name.startsWith("all-video-do") || name.contains("videodownloader")) {
                        return@use fullName
                    }
                }
                ""
            }
        }.getOrDefault("")
    }

    private fun extractRepoSlug(source: String): String? {
        val s = source.trim()
        return when {
            s.contains("api.github.com/repos/", true) -> {
                val parts = s.substringAfter("api.github.com/repos/").trim('/').split('/')
                if (parts.size >= 2) "${parts[0]}/${parts[1]}" else null
            }
            s.contains("github.com/", true) -> {
                val parts = s.substringAfter("github.com/").trim('/').split('/')
                if (parts.size >= 2) "${parts[0]}/${parts[1]}" else null
            }
            !s.startsWith("http", true) && s.count { it == '/' } == 1 -> s.trim('/')
            else -> null
        }
    }

    private fun resolveFeedUrl(source: String): String {
        val slug = extractRepoSlug(source)
        if (slug != null && !source.endsWith(".json", true)) {
            return "https://api.github.com/repos/$slug/releases/latest"
        }
        return source
    }

    companion object {
        private const val DEFAULT_GITHUB_OWNER = "nahidalam2233"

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
