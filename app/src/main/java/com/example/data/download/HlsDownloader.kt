package com.example.data.download

import android.content.Context
import android.net.Network
import com.example.data.network.MediaExtractor
import com.example.data.network.NetworkManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

class HlsDownloader(
    private val context: Context,
    private val networkManager: NetworkManager,
    private val networks: List<Network?>,
    private val bdixMode: Boolean,
    private val parallelWorkers: Int,
    private val headers: Map<String, String> = emptyMap()
) {

    suspend fun download(
        taskId: String,
        segments: List<String>,
        outputFile: File,
        onProgress: (progress: Float, downloadedBytes: Long, bytesPerSec: Long, activeThreads: Int) -> Unit,
        onMerging: () -> Unit
    ) = coroutineScope {
        if (segments.isEmpty()) error("No HLS segments found in playlist")

        val segDir = File(context.cacheDir, "hls/$taskId").apply { mkdirs() }
        val completedCount = AtomicInteger(0)
        val downloadedBytes = AtomicLong(0L)
        val workers = parallelWorkers.coerceIn(1, 6)

        val monitorJob = launch(Dispatchers.Default) {
            var lastBytes = 0L
            var lastTime = System.currentTimeMillis()
            while (isActive) {
                delay(450L)
                val now = System.currentTimeMillis()
                val cur = downloadedBytes.get()
                val dt = (now - lastTime).coerceAtLeast(1L)
                val speed = ((cur - lastBytes) * 1000L) / dt
                lastBytes = cur
                lastTime = now
                val frac = completedCount.get().toFloat() / segments.size.toFloat()
                onProgress(frac.coerceIn(0f, 0.99f), cur, speed.coerceAtLeast(0L), workers)
            }
        }

        try {
            val partFiles = segments.indices.map { idx -> File(segDir, "seg_$idx.ts") }
            val nextIdx = AtomicInteger(0)

            val workerJobs = (0 until workers).map { workerId ->
                val net = networks[workerId % networks.size]
                val client = networkManager.buildClient(net, bdixMode)
                async(Dispatchers.IO) {
                    while (isActive) {
                        val idx = nextIdx.getAndIncrement()
                        if (idx >= segments.size) break
                        val segFile = partFiles[idx]
                        if (segFile.exists() && segFile.length() > 0L) {
                            downloadedBytes.addAndGet(segFile.length())
                            completedCount.incrementAndGet()
                            continue
                        }
                        val reqBuilder = Request.Builder()
                            .url(segments[idx])
                            .header("User-Agent", headers["User-Agent"] ?: MediaExtractor.DEFAULT_BROWSER_UA)
                        headers.forEach { (k, v) ->
                            if (!k.equals("User-Agent", ignoreCase = true)) reqBuilder.header(k, v)
                        }
                        client.newCall(reqBuilder.build()).execute().use { resp ->
                            if (!resp.isSuccessful) error("Segment $idx failed (HTTP ${resp.code})")
                            val body = resp.body ?: error("Empty HLS segment $idx")
                            FileOutputStream(segFile).use { fos ->
                                val bytes = body.bytes()
                                fos.write(bytes)
                                downloadedBytes.addAndGet(bytes.size.toLong())
                            }
                        }
                        completedCount.incrementAndGet()
                    }
                }
            }
            workerJobs.awaitAll()
            monitorJob.cancel()

            onMerging()
            outputFile.parentFile?.mkdirs()
            FileOutputStream(outputFile, false).use { fos ->
                val buf = ByteArray(64 * 1024)
                partFiles.forEach { part ->
                    if (part.exists()) {
                        part.inputStream().use { input ->
                            while (true) {
                                val r = input.read(buf)
                                if (r == -1) break
                                fos.write(buf, 0, r)
                            }
                        }
                        part.delete()
                    }
                }
            }
            segDir.deleteRecursively()
            onProgress(1f, outputFile.length(), 0L, workers)
        } finally {
            monitorJob.cancel()
        }
    }
}
