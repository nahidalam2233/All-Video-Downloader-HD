package com.example.data.download

import android.app.Application
import com.example.model.DownloadOptions
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import java.io.File

object YoutubeDlExtractor {

    @Volatile
    private var initialized = false

    @Synchronized
    fun ensureInitialized(app: Application): Boolean {
        if (initialized) return true
        return runCatching {
            YoutubeDL.getInstance().init(app)
            FFmpeg.getInstance().init(app)
            initialized = true
            true
        }.getOrDefault(false)
    }

    fun fetchTitle(app: Application, url: String): String? {
        if (!ensureInitialized(app)) return null
        return runCatching {
            YoutubeDL.getInstance().getInfo(url).title
        }.getOrNull()
    }

    fun download(
        app: Application,
        url: String,
        stagingDir: File,
        options: DownloadOptions,
        processId: String,
        speedLimitMbPerSec: Int,
        connections: Int,
        onProgress: (progressPercent: Float, etaSeconds: Long, line: String) -> Unit
    ): File {
        if (!ensureInitialized(app)) {
            error("Extractor native runtime unavailable on this device")
        }

        val taskDir = File(stagingDir, "ytdl_$processId").apply { mkdirs() }
        val request = YoutubeDLRequest(url).apply {
            addOption("-o", "${taskDir.absolutePath}/%(title).80s.%(ext)s")
            addOption("-N", connections.coerceIn(1, 8))
            addOption("--no-mtime")
            if (options.quality.isAudioOnly) {
                addOption("-x")
                addOption("--audio-format", "mp3")
                addOption("--audio-quality", 0)
            } else {
                val formatExpr = when (options.quality) {
                    com.example.model.Quality.BEST -> "bv*+ba/b"
                    com.example.model.Quality.UHD_8K -> "bv*[height<=4320]+ba/b[height<=4320]"
                    com.example.model.Quality.UHD_4K -> "bv*[height<=2160]+ba/b[height<=2160]"
                    com.example.model.Quality.QHD_1440 -> "bv*[height<=1440]+ba/b[height<=1440]"
                    com.example.model.Quality.FHD_1080 -> "bv*[height<=1080]+ba/b[height<=1080]"
                    com.example.model.Quality.HD_720 -> "bv*[height<=720]+ba/b[height<=720]"
                    com.example.model.Quality.MP4 -> "bv*[ext=mp4]+ba[ext=m4a]/b[ext=mp4]/b"
                    com.example.model.Quality.MP3 -> "ba/b"
                }
                addOption("-f", formatExpr)
                addOption("--merge-output-format", "mp4")
            }
            if (options.embedThumb) addOption("--embed-thumbnail")
            if (options.subtitles) {
                addOption("--write-subs")
                addOption("--embed-subs")
            }
            if (!options.playlist) addOption("--no-playlist")
            if (speedLimitMbPerSec > 0) {
                addOption("-r", "${speedLimitMbPerSec}M")
            }
        }

        YoutubeDL.getInstance().execute(request, processId) { progress, etaInSeconds, line ->
            onProgress(progress, etaInSeconds, line)
        }

        val produced = taskDir.listFiles()
            ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
            ?.maxByOrNull { it.length() }
            ?: error("No output file produced by extractor")

        return produced
    }

    fun destroy(processId: String) {
        runCatching {
            YoutubeDL.getInstance().destroyProcessById(processId)
        }
    }
}
