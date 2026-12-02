package com.example.data.repository

import android.app.Application
import android.net.Network
import com.example.data.download.AvMuxer
import com.example.data.download.HlsDownloader
import com.example.data.download.MediaStoreSaver
import com.example.data.download.SegmentedDownloader
import com.example.data.local.AppDatabase
import com.example.data.local.DownloadEntity
import com.example.data.network.ExtractedMedia
import com.example.data.network.MediaExtractor
import com.example.data.network.NetworkManager
import com.example.data.network.NetworkSummary
import com.example.data.prefs.SettingsPreferences
import com.example.data.prefs.UserPreferencesState
import com.example.model.DownloadOptions
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.service.DownloadNotificationService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class DownloadRepository(private val app: Application) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val dao = AppDatabase.getInstance(app).downloadDao()
    private val prefs = SettingsPreferences(app)
    val networkManager = NetworkManager(app).also { it.start() }
    private val extractor = MediaExtractor(networkManager)

    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val pausedIds = ConcurrentHashMap.newKeySet<String>()

    val tasks: Flow<List<DownloadTask>> = dao.observeAll().map { entities ->
        entities.map { it.toDomain() }
    }

    val preferences: Flow<UserPreferencesState> = prefs.state
    val networkSummary: StateFlow<NetworkSummary> = networkManager.summary

    init {
        scope.launch {
            dao.pauseInterruptedDownloads()
        }
    }

    suspend fun saveOptions(options: DownloadOptions) = prefs.saveOptions(options)
    suspend fun setBdixMode(enabled: Boolean) = prefs.setBdixMode(enabled)
    suspend fun setNetworkMerge(enabled: Boolean) = prefs.setNetworkMerge(enabled)
    suspend fun setMergeThreads(threads: Int) = prefs.setMergeThreads(threads)
    suspend fun setSpeedLimitMbPerSec(limitMb: Int) = prefs.setSpeedLimitMbPerSec(limitMb)
    suspend fun setUpdateSource(source: String) = prefs.setUpdateSource(source)
    suspend fun setAutoCheckUpdates(enabled: Boolean) = prefs.setAutoCheckUpdates(enabled)
    suspend fun setLastNotifiedVersion(version: String) = prefs.setLastNotifiedVersion(version)

    fun refreshNetwork() = networkManager.refreshSummary()

    fun enqueueFromBrowser(
        url: String,
        suggestedTitle: String?,
        referer: String?,
        userAgent: String?,
        cookie: String?,
        options: DownloadOptions,
        bdixMode: Boolean,
        networkMerge: Boolean,
        mergeThreads: Int,
        speedLimitMbPerSec: Int = 0
    ): Boolean {
        val cleanUrl = url.trim()
        if (!cleanUrl.startsWith("http://", true) && !cleanUrl.startsWith("https://", true)) return false

        val headers = buildMap {
            if (!userAgent.isNullOrBlank()) put("User-Agent", userAgent)
            if (!referer.isNullOrBlank()) put("Referer", referer)
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }

        val initialId = UUID.randomUUID().toString()
        val bdixEffective = bdixMode || extractor.isBdixCandidate(cleanUrl)
        val initialTitle = suggestedTitle?.takeIf { it.isNotBlank() }
            ?: cleanUrl.substringAfterLast('/').substringBefore('?').ifBlank { cleanUrl }

        DownloadNotificationService.updateProgress(
            context = app,
            title = initialTitle,
            statusText = "Starting browser download…",
            progressPercent = -1
        )

        val initialTask = DownloadTask(
            id = initialId,
            url = cleanUrl,
            resolvedUrl = cleanUrl,
            title = initialTitle,
            quality = options.quality,
            status = DownloadStatus.PROBING,
            isBdix = bdixEffective,
            isNetworkMerged = networkMerge,
            subtitlesRequested = options.subtitles,
            thumbnailRequested = options.embedThumb
        )
        launchExtractionAndDownload(
            initialTask = initialTask,
            options = options,
            bdixMode = bdixEffective,
            networkMerge = networkMerge,
            mergeThreads = mergeThreads,
            speedLimitMbPerSec = speedLimitMbPerSec,
            extraHeaders = headers
        )
        return true
    }

    fun enqueueBatch(
        rawInput: String,
        options: DownloadOptions,
        bdixMode: Boolean,
        networkMerge: Boolean,
        mergeThreads: Int,
        speedLimitMbPerSec: Int = 0
    ): Int {
        val urls = parseUrls(rawInput)
        if (urls.isEmpty()) return 0

        DownloadNotificationService.updateProgress(
            context = app,
            title = "All Video Downloader HD",
            statusText = if (urls.size > 1) "Preparing ${urls.size} downloads…" else "Resolving media link…",
            progressPercent = -1
        )

        urls.forEach { url ->
            val initialId = UUID.randomUUID().toString()
            val bdixEffective = bdixMode || extractor.isBdixCandidate(url)
            val initialTitle = url.substringAfterLast('/').substringBefore('?')
                .ifBlank { url }
            val initialTask = DownloadTask(
                id = initialId,
                url = url,
                resolvedUrl = url,
                title = initialTitle,
                quality = options.quality,
                status = DownloadStatus.PROBING,
                isBdix = bdixEffective,
                isNetworkMerged = networkMerge,
                subtitlesRequested = options.subtitles,
                thumbnailRequested = options.embedThumb
            )
            launchExtractionAndDownload(
                initialTask = initialTask,
                options = options,
                bdixMode = bdixEffective,
                networkMerge = networkMerge,
                mergeThreads = mergeThreads,
                speedLimitMbPerSec = speedLimitMbPerSec
            )
        }
        return urls.size
    }

    private fun launchExtractionAndDownload(
        initialTask: DownloadTask,
        options: DownloadOptions,
        bdixMode: Boolean,
        networkMerge: Boolean,
        mergeThreads: Int,
        speedLimitMbPerSec: Int,
        extraHeaders: Map<String, String> = emptyMap()
    ) {
        val job = scope.launch {
            dao.upsert(DownloadEntity.fromDomain(initialTask))
            try {
                val extractedList = extractor.extract(initialTask.url, options, bdixMode, extraHeaders)
                if (extractedList.isEmpty()) error("No downloadable media found")

                val first = extractedList.first()
                runDownloadForItem(
                    task = initialTask.copy(
                        resolvedUrl = first.mediaUrl,
                        title = first.title,
                        mimeType = first.mimeType,
                        totalBytes = first.totalBytes,
                        status = DownloadStatus.DOWNLOADING
                    ),
                    media = first,
                    bdixMode = bdixMode,
                    networkMerge = networkMerge,
                    mergeThreads = mergeThreads,
                    speedLimitMbPerSec = speedLimitMbPerSec
                )

                extractedList.drop(1).forEach { item ->
                    val extraId = UUID.randomUUID().toString()
                    val extraTask = DownloadTask(
                        id = extraId,
                        url = item.sourceUrl,
                        resolvedUrl = item.mediaUrl,
                        title = item.title,
                        quality = options.quality,
                        status = DownloadStatus.DOWNLOADING,
                        totalBytes = item.totalBytes,
                        isBdix = bdixMode,
                        isNetworkMerged = networkMerge,
                        subtitlesRequested = options.subtitles,
                        thumbnailRequested = options.embedThumb,
                        mimeType = item.mimeType
                    )
                    val subJob = scope.launch {
                        dao.upsert(DownloadEntity.fromDomain(extraTask))
                        try {
                            runDownloadForItem(
                                extraTask,
                                item,
                                bdixMode,
                                networkMerge,
                                mergeThreads,
                                speedLimitMbPerSec
                            )
                        } catch (_: CancellationException) {
                            handleCancellation(extraId)
                        } catch (e: Exception) {
                            markFailed(extraId, e)
                        } finally {
                            activeJobs.remove(extraId)
                            if (activeJobs.isEmpty()) DownloadNotificationService.stop(app)
                        }
                    }
                    activeJobs[extraId] = subJob
                }
            } catch (_: CancellationException) {
                handleCancellation(initialTask.id)
            } catch (e: Exception) {
                markFailed(initialTask.id, e)
            } finally {
                activeJobs.remove(initialTask.id)
                if (activeJobs.isEmpty()) DownloadNotificationService.stop(app)
            }
        }
        activeJobs[initialTask.id] = job
    }

    private suspend fun runDownloadForItem(
        task: DownloadTask,
        media: ExtractedMedia,
        bdixMode: Boolean,
        networkMerge: Boolean,
        mergeThreads: Int,
        speedLimitMbPerSec: Int
    ) {
        var current = task
        dao.upsert(DownloadEntity.fromDomain(current))

        val isBdixUrl = extractor.isBdixCandidate(media.mediaUrl) || extractor.isBdixCandidate(media.sourceUrl)
        val networks: List<Network?> = when {
            isBdixUrl || (bdixMode && !networkMerge) -> listOf(networkManager.bdixNetwork())
            networkMerge -> networkManager.mergeNetworks()
            else -> listOf(null)
        }

        val stagedDir = MediaStoreSaver.getStagingDir(app)
        val stagedFile = File(stagedDir, "${task.id}_${task.title}")
        var lastDbWrite = 0L

        if (media.isHls) {
            val hls = HlsDownloader(
                context = app,
                networkManager = networkManager,
                networks = networks,
                bdixMode = bdixMode,
                parallelWorkers = if (networkMerge) mergeThreads else 2,
                headers = media.headers
            )
            hls.download(
                taskId = task.id,
                segments = media.hlsSegments,
                outputFile = stagedFile,
                onProgress = { progress, downloaded, speedBps, workers ->
                    val now = System.currentTimeMillis()
                    if (now - lastDbWrite >= 350L || progress >= 1f) {
                        lastDbWrite = now
                        current = current.copy(
                            status = DownloadStatus.DOWNLOADING,
                            progress = progress,
                            downloadedBytes = downloaded,
                            speedBytesPerSec = speedBps,
                            activeThreads = workers
                        )
                        scope.launch { dao.upsert(DownloadEntity.fromDomain(current)) }
                        DownloadNotificationService.updateProgress(
                            context = app,
                            title = current.title,
                            statusText = "${(progress * 100).toInt()}% ${current.speed}",
                            progressPercent = (progress * 100).toInt()
                        )
                    }
                },
                onMerging = {
                    current = current.copy(status = DownloadStatus.MERGING, speedBytesPerSec = 0L)
                    scope.launch { dao.upsert(DownloadEntity.fromDomain(current)) }
                }
            )
        } else if (media.secondaryAudioUrl != null) {
            val videoPart = File(stagedDir, "${task.id}_video.part.mp4")
            val audioPart = File(stagedDir, "${task.id}_audio.part.m4a")
            val videoExpected = if (media.totalBytes > 0L && media.secondaryAudioBytes > 0L) {
                (media.totalBytes - media.secondaryAudioBytes).coerceAtLeast(-1L)
            } else -1L
            val audioExpected = media.secondaryAudioBytes
            val combinedTotal = media.totalBytes

            val segmented = SegmentedDownloader(
                networkManager = networkManager,
                networks = networks,
                bdixMode = bdixMode,
                threadsPerNetwork = if (networkMerge || bdixMode) mergeThreads else 2,
                speedLimitBytesPerSec = speedLimitMbPerSec * 1_048_576L,
                headers = media.headers
            )

            var videoDoneBytes = 0L
            segmented.download(
                url = media.mediaUrl,
                outputFile = videoPart,
                totalBytes = videoExpected,
                acceptRanges = media.acceptRanges,
                onProgress = { downloaded, total, speedBps, workers ->
                    videoDoneBytes = downloaded
                    val now = System.currentTimeMillis()
                    val denom = if (combinedTotal > 0L) combinedTotal else if (total > 0L) total else -1L
                    val frac = if (denom > 0L) (downloaded.toFloat() / denom.toFloat()).coerceIn(0f, 0.92f) else 0f
                    val eta = if (denom > downloaded && speedBps > 0L) (denom - downloaded) / speedBps else -1L
                    if (now - lastDbWrite >= 350L) {
                        lastDbWrite = now
                        current = current.copy(
                            status = DownloadStatus.DOWNLOADING,
                            progress = frac,
                            downloadedBytes = downloaded,
                            totalBytes = denom,
                            speedBytesPerSec = speedBps,
                            etaSeconds = eta,
                            activeThreads = workers
                        )
                        scope.launch { dao.upsert(DownloadEntity.fromDomain(current)) }
                        DownloadNotificationService.updateProgress(
                            context = app,
                            title = current.title,
                            statusText = "${(frac * 100).toInt()}% ${current.speed}",
                            progressPercent = if (denom > 0L) (frac * 100).toInt() else -1
                        )
                    }
                }
            )

            segmented.download(
                url = media.secondaryAudioUrl,
                outputFile = audioPart,
                totalBytes = audioExpected,
                acceptRanges = media.acceptRanges,
                onProgress = { downloaded, total, speedBps, workers ->
                    val now = System.currentTimeMillis()
                    val totalDownloaded = videoDoneBytes + downloaded
                    val denom = if (combinedTotal > 0L) combinedTotal
                    else if (total > 0L) videoDoneBytes + total else -1L
                    val frac = if (denom > 0L) (totalDownloaded.toFloat() / denom.toFloat()).coerceIn(0f, 0.98f) else 0.95f
                    if (now - lastDbWrite >= 350L) {
                        lastDbWrite = now
                        current = current.copy(
                            status = DownloadStatus.DOWNLOADING,
                            progress = frac,
                            downloadedBytes = totalDownloaded,
                            totalBytes = denom,
                            speedBytesPerSec = speedBps,
                            etaSeconds = if (denom > totalDownloaded && speedBps > 0L) (denom - totalDownloaded) / speedBps else -1L,
                            activeThreads = workers
                        )
                        scope.launch { dao.upsert(DownloadEntity.fromDomain(current)) }
                        DownloadNotificationService.updateProgress(
                            context = app,
                            title = current.title,
                            statusText = "${(frac * 100).toInt()}% ${current.speed}",
                            progressPercent = (frac * 100).toInt()
                        )
                    }
                }
            )

            current = current.copy(status = DownloadStatus.MERGING, speedBytesPerSec = 0L, progress = 0.98f)
            dao.upsert(DownloadEntity.fromDomain(current))
            DownloadNotificationService.updateProgress(
                context = app,
                title = current.title,
                statusText = "Merging audio & video…",
                progressPercent = 99
            )
            try {
                AvMuxer.mux(videoPart, audioPart, stagedFile)
            } finally {
                runCatching { videoPart.delete() }
                runCatching { audioPart.delete() }
            }
        } else {
            val downloadTarget = if (media.extractAudioOnly) {
                File(stagedDir, "${task.id}_raw.part.mp4")
            } else {
                stagedFile
            }
            val segmented = SegmentedDownloader(
                networkManager = networkManager,
                networks = networks,
                bdixMode = bdixMode,
                threadsPerNetwork = if (networkMerge || bdixMode) mergeThreads else 2,
                speedLimitBytesPerSec = speedLimitMbPerSec * 1_048_576L,
                headers = media.headers
            )
            segmented.download(
                url = media.mediaUrl,
                outputFile = downloadTarget,
                totalBytes = media.totalBytes,
                acceptRanges = media.acceptRanges,
                onProgress = { downloaded, total, speedBps, workers ->
                    val now = System.currentTimeMillis()
                    val frac = if (total > 0L) (downloaded.toFloat() / total.toFloat()).coerceIn(0f, 1f) else 0f
                    val eta = if (total > downloaded && speedBps > 0L) (total - downloaded) / speedBps else -1L
                    if (now - lastDbWrite >= 350L || (total > 0L && downloaded >= total)) {
                        lastDbWrite = now
                        current = current.copy(
                            status = DownloadStatus.DOWNLOADING,
                            progress = if (media.extractAudioOnly) frac * 0.94f else frac,
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBytesPerSec = speedBps,
                            etaSeconds = eta,
                            activeThreads = workers
                        )
                        scope.launch { dao.upsert(DownloadEntity.fromDomain(current)) }
                        DownloadNotificationService.updateProgress(
                            context = app,
                            title = current.title,
                            statusText = "${(frac * 100).toInt()}% ${current.speed}",
                            progressPercent = if (total > 0L) (frac * 100).toInt() else -1
                        )
                    }
                }
            )
            if (media.extractAudioOnly) {
                current = current.copy(status = DownloadStatus.MERGING, speedBytesPerSec = 0L, progress = 0.96f)
                dao.upsert(DownloadEntity.fromDomain(current))
                DownloadNotificationService.updateProgress(
                    context = app,
                    title = current.title,
                    statusText = "Extracting audio…",
                    progressPercent = 98
                )
                try {
                    AvMuxer.extractAudioToM4a(downloadTarget, stagedFile)
                } finally {
                    runCatching { downloadTarget.delete() }
                }
            }
        }

        val saved = MediaStoreSaver.saveToDeviceDownloads(
            context = app,
            stagedFile = stagedFile,
            displayName = current.title,
            mimeType = current.mimeType
        )

        var thumbPath: String? = null
        if (current.thumbnailRequested) {
            thumbPath = media.thumbnailUrl?.let { downloadSidecarThumbnail(it, current.id, bdixMode, media.headers) }
                ?: if (current.mimeType.startsWith("video/")) {
                    MediaStoreSaver.extractLocalVideoThumbnail(app, saved.localFilePath, current.id)
                } else null
        }

        var subPath: String? = null
        if (current.subtitlesRequested && media.subtitleUrl != null) {
            subPath = downloadSidecarSubtitle(media.subtitleUrl, current.title, bdixMode, media.headers)
        }

        val finalSize = File(saved.localFilePath).length().takeIf { it > 0L } ?: current.downloadedBytes
        val completed = current.copy(
            status = DownloadStatus.COMPLETED,
            progress = 1f,
            downloadedBytes = finalSize,
            totalBytes = finalSize,
            speedBytesPerSec = 0L,
            etaSeconds = -1L,
            localFilePath = saved.localFilePath,
            mediaUri = saved.mediaUri,
            thumbnailPath = thumbPath,
            subtitlePath = subPath,
            errorMessage = null
        )
        dao.upsert(DownloadEntity.fromDomain(completed))
        DownloadNotificationService.notifyCompleted(
            context = app,
            title = completed.title,
            sizeText = DownloadTask.formatSize(finalSize)
        )
    }

    private fun downloadSidecarThumbnail(
        url: String,
        taskId: String,
        bdixMode: Boolean,
        headers: Map<String, String> = emptyMap()
    ): String? {
        return runCatching {
            val client = networkManager.buildClient(null, bdixMode)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                val file = File(MediaStoreSaver.getThumbnailsDir(app), "$taskId.jpg")
                file.writeBytes(bytes)
                file.absolutePath
            }
        }.getOrNull()
    }

    private fun downloadSidecarSubtitle(
        url: String,
        videoTitle: String,
        bdixMode: Boolean,
        headers: Map<String, String> = emptyMap()
    ): String? {
        return runCatching {
            val client = networkManager.buildClient(null, bdixMode)
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val bytes = resp.body?.bytes() ?: return null
                val ext = if (url.contains(".vtt", true)) "vtt" else "srt"
                val baseName = videoTitle.substringBeforeLast('.')
                val file = File(MediaStoreSaver.getSubtitlesDir(app), "$baseName.$ext")
                file.writeBytes(bytes)
                file.absolutePath
            }
        }.getOrNull()
    }

    fun pause(id: String) {
        pausedIds.add(id)
        activeJobs[id]?.cancel()
    }

    fun pauseAll() {
        activeJobs.keys.toList().forEach { id ->
            pause(id)
        }
    }

    fun cancel(id: String) {
        pausedIds.remove(id)
        activeJobs[id]?.cancel()
        scope.launch {
            val existing = dao.getById(id)?.toDomain()
            if (existing != null && !existing.status.isTerminal) {
                dao.upsert(
                    DownloadEntity.fromDomain(
                        existing.copy(status = DownloadStatus.CANCELLED, speedBytesPerSec = 0L, etaSeconds = -1L)
                    )
                )
            }
        }
    }

    fun retryOrResume(
        id: String,
        options: DownloadOptions,
        bdixMode: Boolean,
        networkMerge: Boolean,
        mergeThreads: Int,
        speedLimitMbPerSec: Int
    ) {
        pausedIds.remove(id)
        scope.launch {
            val existing = dao.getById(id)?.toDomain() ?: return@launch
            if (existing.status.isActive) return@launch
            val resumed = existing.copy(
                status = DownloadStatus.PROBING,
                errorMessage = null,
                speedBytesPerSec = 0L,
                etaSeconds = -1L
            )
            launchExtractionAndDownload(
                initialTask = resumed,
                options = options.copy(quality = existing.quality),
                bdixMode = bdixMode || existing.isBdix,
                networkMerge = networkMerge,
                mergeThreads = mergeThreads,
                speedLimitMbPerSec = speedLimitMbPerSec
            )
        }
    }

    fun delete(id: String) {
        activeJobs[id]?.cancel()
        scope.launch {
            val existing = dao.getById(id)?.toDomain()
            existing?.localFilePath?.let { runCatching { File(it).delete() } }
            existing?.thumbnailPath?.let { runCatching { File(it).delete() } }
            existing?.subtitlePath?.let { runCatching { File(it).delete() } }
            dao.deleteById(id)
        }
    }

    fun clearFinished() {
        scope.launch { dao.clearFinished() }
    }

    private suspend fun handleCancellation(id: String) {
        val existing = dao.getById(id)?.toDomain() ?: return
        val newStatus = if (pausedIds.remove(id)) DownloadStatus.PAUSED else DownloadStatus.CANCELLED
        dao.upsert(
            DownloadEntity.fromDomain(
                existing.copy(status = newStatus, speedBytesPerSec = 0L, etaSeconds = -1L)
            )
        )
    }

    private suspend fun markFailed(id: String, e: Exception) {
        val existing = dao.getById(id)?.toDomain() ?: return
        dao.upsert(
            DownloadEntity.fromDomain(
                existing.copy(
                    status = DownloadStatus.FAILED,
                    speedBytesPerSec = 0L,
                    etaSeconds = -1L,
                    errorMessage = e.message?.take(64) ?: "Download failed"
                )
            )
        )
    }

    companion object {
        fun parseUrls(raw: String): List<String> {
            return raw.lines()
                .flatMap { it.split(Regex("""\s+""")) }
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .mapNotNull { token ->
                    when {
                        token.startsWith("http://", true) || token.startsWith("https://", true) -> token
                        Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""").matches(token) -> "http://$token"
                        Regex("""^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(/.*)?$""").matches(token) -> "https://$token"
                        else -> null
                    }
                }
                .distinct()
        }
    }
}
