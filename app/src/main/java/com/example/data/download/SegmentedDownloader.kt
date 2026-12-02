package com.example.data.download

import android.net.Network
import com.example.data.network.MediaExtractor
import com.example.data.network.NetworkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicLong

/**
 * High-speed work-stealing segmented downloader.
 * When [networks] contains multiple active interfaces (e.g. Wi-Fi + Cellular),
 * workers pull 1-4 MB chunks dynamically from a shared Channel so faster
 * interfaces naturally carry more throughput = true Network Merge.
 *
 * For YouTube CDN (`googlevideo.com`) URLs, downloads sequentially via a single
 * clean connection to avoid CDN multi-range HTTP 403 throttling.
 */
class SegmentedDownloader(
    private val networkManager: NetworkManager,
    private val networks: List<Network?>,
    private val bdixMode: Boolean,
    private val threadsPerNetwork: Int,
    private val speedLimitBytesPerSec: Long = 0L,
    private val headers: Map<String, String> = emptyMap()
) {

    suspend fun download(
        url: String,
        outputFile: File,
        totalBytes: Long,
        acceptRanges: Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, bytesPerSec: Long, activeThreads: Int) -> Unit
    ) {
        val validNetworks = networks.ifEmpty { listOf(null) }
        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)

        val perNetThreads = if (!isGoogleVideo && acceptRanges && totalBytes > 512L * 1024L && threadsPerNetwork > 1) {
            threadsPerNetwork.coerceIn(2, 8)
        } else {
            1
        }
        val totalWorkers = if (!isGoogleVideo && acceptRanges && totalBytes > 512L * 1024L) {
            validNetworks.size * perNetThreads
        } else {
            1
        }

        outputFile.parentFile?.mkdirs()

        if (isGoogleVideo || totalBytes <= 0L || !acceptRanges || totalWorkers <= 1) {
            singleStream(
                url = url,
                outputFile = outputFile,
                knownTotal = totalBytes,
                acceptRanges = !isGoogleVideo && acceptRanges,
                network = validNetworks.firstOrNull(),
                onProgress = onProgress
            )
            return
        }

        // Run multi-segment workers inside an isolated inner coroutineScope so a worker
        // failure (e.g. HTTP 403/416 on Range) does NOT cancel the caller's scope before fallback.
        val failure: Exception? = try {
            coroutineScope {
                RandomAccessFile(outputFile, "rw").use { raf ->
                    raf.setLength(totalBytes)
                    val chunkSize = if (totalBytes >= 32L * 1024 * 1024) 4L * 1024 * 1024 else 1L * 1024 * 1024
                    val queue = Channel<LongRange>(Channel.UNLIMITED)
                    var offset = 0L
                    while (offset < totalBytes) {
                        val end = minOf(offset + chunkSize, totalBytes) - 1L
                        queue.trySend(offset..end)
                        offset = end + 1L
                    }
                    queue.close()

                    val done = AtomicLong(0L)
                    val fileChannel = raf.channel
                    val startTimeMs = System.currentTimeMillis()

                    val monitorJob = launch(Dispatchers.Default) {
                        var lastBytes = 0L
                        var lastTime = System.currentTimeMillis()
                        while (isActive) {
                            delay(400L)
                            val now = System.currentTimeMillis()
                            val cur = done.get().coerceAtMost(totalBytes)
                            val dt = (now - lastTime).coerceAtLeast(1L)
                            val speed = ((cur - lastBytes) * 1000L) / dt
                            lastBytes = cur
                            lastTime = now
                            onProgress(cur, totalBytes, speed.coerceAtLeast(0L), totalWorkers)
                        }
                    }

                    try {
                        val workerJobs = validNetworks.flatMap { net ->
                            val client = networkManager.buildClient(net, bdixMode)
                            List(perNetThreads) {
                                launch(Dispatchers.IO) {
                                    for (range in queue) {
                                        if (!isActive) break
                                        val reqBuilder = Request.Builder()
                                            .url(url)
                                            .header("Range", "bytes=${range.first}-${range.last}")
                                            .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
                                        headers.forEach { (k, v) ->
                                            if (!k.equals("User-Agent", ignoreCase = true)) reqBuilder.header(k, v)
                                        }

                                        client.newCall(reqBuilder.build()).execute().use { resp ->
                                            if (resp.code != 206 && !resp.isSuccessful) {
                                                error("Segment HTTP ${resp.code}")
                                            }
                                            val ct = resp.header("Content-Type").orEmpty().lowercase()
                                            if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) {
                                                error("Server returned webpage (HTML) instead of media file")
                                            }
                                            val body = resp.body ?: error("Empty segment body")
                                            val src = body.source()
                                            var pos = range.first
                                            val buf = ByteArray(64 * 1024)
                                            while (isActive) {
                                                val read = src.read(buf)
                                                if (read < 0) break
                                                val bb = ByteBuffer.wrap(buf, 0, read)
                                                while (bb.hasRemaining()) {
                                                    pos += fileChannel.write(bb, pos)
                                                }
                                                val totalNow = done.addAndGet(read.toLong())
                                                applyThrottle(totalNow, startTimeMs)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        workerJobs.joinAll()
                        onProgress(totalBytes, totalBytes, 0L, totalWorkers)
                    } finally {
                        monitorJob.cancel()
                    }
                }
            }
            null
        } catch (e: CancellationException) {
            currentCoroutineContext().ensureActive()
            e
        } catch (e: Exception) {
            e
        }

        if (failure != null) {
            val msg = failure.message.orEmpty()
            if (msg.contains("Segment HTTP 403") || msg.contains("Segment HTTP 416") || msg.contains("Segment HTTP 503")) {
                runCatching { outputFile.delete() }
                singleStream(url, outputFile, totalBytes, acceptRanges = false, validNetworks.firstOrNull(), onProgress)
            } else {
                throw failure
            }
        }
    }

    private suspend fun singleStream(
        url: String,
        outputFile: File,
        knownTotal: Long,
        acceptRanges: Boolean,
        network: Network?,
        onProgress: (Long, Long, Long, Int) -> Unit
    ) {
        try {
            executeSingleStream(url, outputFile, knownTotal, acceptRanges, network, onProgress)
        } catch (e: java.io.IOException) {
            if (network != null) {
                executeSingleStream(url, outputFile, knownTotal, acceptRanges, null, onProgress)
            } else {
                throw e
            }
        }
    }

    private suspend fun executeSingleStream(
        url: String,
        outputFile: File,
        knownTotal: Long,
        acceptRanges: Boolean,
        network: Network?,
        onProgress: (Long, Long, Long, Int) -> Unit
    ) {
        val client = networkManager.buildClient(network, bdixMode)
        val existingBytes = if (acceptRanges && outputFile.exists()) outputFile.length() else 0L

        if (knownTotal > 0L && existingBytes >= knownTotal) {
            onProgress(knownTotal, knownTotal, 0L, 1)
            return
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
        headers.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true)) reqBuilder.header(k, v)
        }
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        val retryFreshWithoutRange = client.newCall(reqBuilder.build()).execute().use { resp ->
            if ((resp.code == 403 || resp.code == 416) && existingBytes > 0L) {
                true
            } else {
                if (!resp.isSuccessful && resp.code != 206) {
                    error("HTTP ${resp.code} ${resp.message}")
                }
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) {
                    error("Server returned webpage (HTML) instead of media file")
                }
                val body = resp.body ?: error("Empty response body")
                val isResumed = resp.code == 206 && existingBytes > 0L
                val contentLen = body.contentLength()
                val total = when {
                    knownTotal > 0L -> knownTotal
                    contentLen > 0L && isResumed -> existingBytes + contentLen
                    contentLen > 0L -> contentLen
                    else -> -1L
                }

                streamBodyToFile(
                    bodySource = body.source(),
                    outputFile = outputFile,
                    isResumed = isResumed,
                    existingBytes = existingBytes,
                    total = total,
                    onProgress = onProgress
                )
                false
            }
        }

        if (retryFreshWithoutRange) {
            runCatching { outputFile.delete() }
            val freshReq = Request.Builder()
                .url(url)
                .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
            headers.forEach { (k, v) ->
                if (!k.equals("User-Agent", ignoreCase = true)) freshReq.header(k, v)
            }
            client.newCall(freshReq.build()).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("HTTP ${resp.code} ${resp.message}")
                }
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) {
                    error("Server returned webpage (HTML) instead of media file")
                }
                val body = resp.body ?: error("Empty response body")
                val total = if (knownTotal > 0L) knownTotal else body.contentLength()
                streamBodyToFile(
                    bodySource = body.source(),
                    outputFile = outputFile,
                    isResumed = false,
                    existingBytes = 0L,
                    total = total,
                    onProgress = onProgress
                )
            }
        }
    }

    private suspend fun streamBodyToFile(
        bodySource: okio.BufferedSource,
        outputFile: File,
        isResumed: Boolean,
        existingBytes: Long,
        total: Long,
        onProgress: (Long, Long, Long, Int) -> Unit
    ) = coroutineScope {
        val downloaded = AtomicLong(if (isResumed) existingBytes else 0L)
        val startTimeMs = System.currentTimeMillis()
        val sessionBytes = AtomicLong(0L)

        val monitorJob = launch(Dispatchers.Default) {
            var lastBytes = downloaded.get()
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(400L)
                val now = System.currentTimeMillis()
                val cur = downloaded.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val speed = ((cur - lastBytes) * 1000L) / dt
                lastBytes = cur
                lastTime = now
                onProgress(cur, total, speed.coerceAtLeast(0L), 1)
            }
        }

        try {
            RandomAccessFile(outputFile, "rw").use { raf ->
                if (isResumed) {
                    raf.seek(existingBytes)
                } else {
                    raf.setLength(0L)
                }
                val buf = ByteArray(64 * 1024)
                while (isActive) {
                    val read = bodySource.read(buf)
                    if (read < 0) break
                    raf.write(buf, 0, read)
                    downloaded.addAndGet(read.toLong())
                    val sessionTotal = sessionBytes.addAndGet(read.toLong())
                    applyThrottle(sessionTotal, startTimeMs)
                }
            }
            onProgress(downloaded.get(), total, 0L, 1)
        } finally {
            monitorJob.cancel()
        }
    }

    private suspend fun applyThrottle(bytesTransferred: Long, startTimeMs: Long) {
        if (speedLimitBytesPerSec <= 0L) return
        val expectedElapsedMs = (bytesTransferred * 1000L) / speedLimitBytesPerSec
        val actualElapsedMs = System.currentTimeMillis() - startTimeMs
        val sleepMs = expectedElapsedMs - actualElapsedMs
        if (sleepMs > 15L) {
            delay(sleepMs.coerceAtMost(500L))
        }
    }
}
