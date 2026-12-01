package com.example.data.download

import android.net.Network
import com.example.data.network.NetworkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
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
 */
class SegmentedDownloader(
    private val networkManager: NetworkManager,
    private val networks: List<Network?>,
    private val bdixMode: Boolean,
    private val threadsPerNetwork: Int,
    private val speedLimitBytesPerSec: Long = 0L
) {

    suspend fun download(
        url: String,
        outputFile: File,
        totalBytes: Long,
        acceptRanges: Boolean,
        onProgress: (downloadedBytes: Long, totalBytes: Long, bytesPerSec: Long, activeThreads: Int) -> Unit
    ) = coroutineScope {
        val validNetworks = networks.ifEmpty { listOf(null) }
        val perNetThreads = if (acceptRanges && totalBytes > 512L * 1024L && threadsPerNetwork > 1) {
            threadsPerNetwork.coerceIn(2, 8)
        } else {
            1
        }
        val totalWorkers = if (acceptRanges && totalBytes > 512L * 1024L) {
            validNetworks.size * perNetThreads
        } else {
            1
        }

        outputFile.parentFile?.mkdirs()

        if (totalBytes <= 0L || !acceptRanges || totalWorkers <= 1) {
            singleStream(url, outputFile, totalBytes, acceptRanges, validNetworks.firstOrNull(), onProgress)
            return@coroutineScope
        }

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
                                val req = Request.Builder()
                                    .url(url)
                                    .header("Range", "bytes=${range.first}-${range.last}")
                                    .header("User-Agent", "AllVideoDownloaderHD/1.0")
                                    .build()

                                client.newCall(req).execute().use { resp ->
                                    if (resp.code != 206 && !resp.isSuccessful) {
                                        error("Segment HTTP ${resp.code}")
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

    private suspend fun singleStream(
        url: String,
        outputFile: File,
        knownTotal: Long,
        acceptRanges: Boolean,
        network: Network?,
        onProgress: (Long, Long, Long, Int) -> Unit
    ) = coroutineScope {
        val client = networkManager.buildClient(network, bdixMode)
        val existingBytes = if (acceptRanges && outputFile.exists()) outputFile.length() else 0L

        if (knownTotal > 0L && existingBytes >= knownTotal) {
            onProgress(knownTotal, knownTotal, 0L, 1)
            return@coroutineScope
        }

        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", "AllVideoDownloaderHD/1.0")
        if (existingBytes > 0L) {
            reqBuilder.header("Range", "bytes=$existingBytes-")
        }

        client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                error("HTTP ${resp.code} ${resp.message}")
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
                    val src = body.source()
                    val buf = ByteArray(64 * 1024)
                    while (isActive) {
                        val read = src.read(buf)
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
