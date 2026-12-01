package com.example.model

data class DownloadTask(
    val id: String,
    val url: String,
    val resolvedUrl: String = url,
    val title: String,
    val quality: Quality = Quality.BEST,
    val status: DownloadStatus = DownloadStatus.QUEUED,
    val progress: Float = 0f,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val etaSeconds: Long = -1L,
    val activeThreads: Int = 1,
    val isBdix: Boolean = false,
    val isNetworkMerged: Boolean = false,
    val subtitlesRequested: Boolean = false,
    val thumbnailRequested: Boolean = true,
    val thumbnailPath: String? = null,
    val subtitlePath: String? = null,
    val localFilePath: String? = null,
    val mediaUri: String? = null,
    val mimeType: String = "video/mp4",
    val errorMessage: String? = null,
    val createdAt: Long = System.currentTimeMillis()
) {
    val speed: String
        get() = when {
            status == DownloadStatus.MERGING -> "Merging parts"
            status == DownloadStatus.PROBING -> "Resolving link"
            status == DownloadStatus.PAUSED -> "Paused"
            status == DownloadStatus.COMPLETED -> formatSize(if (totalBytes > 0) totalBytes else downloadedBytes)
            status == DownloadStatus.FAILED -> errorMessage ?: "Error"
            status == DownloadStatus.QUEUED -> "Waiting"
            speedBytesPerSec > 0L && etaSeconds > 0L -> "• ${formatSpeed(speedBytesPerSec)} • ETA ${etaSeconds}s"
            speedBytesPerSec > 0L -> "• ${formatSpeed(speedBytesPerSec)}"
            etaSeconds > 0L -> "• ETA ${etaSeconds}s"
            else -> ""
        }

    val sizeSummary: String
        get() = if (totalBytes > 0L) {
            "${formatSize(downloadedBytes)} / ${formatSize(totalBytes)}"
        } else if (downloadedBytes > 0L) {
            formatSize(downloadedBytes)
        } else {
            "Processing stream…"
        }

    val isAudio: Boolean
        get() = mimeType.startsWith("audio/") || quality.isAudioOnly

    companion object {
        fun formatSpeed(bytesPerSec: Long): String {
            if (bytesPerSec < 1024) return "$bytesPerSec B/s"
            val kb = bytesPerSec / 1024.0
            if (kb < 1024) return String.format("%.0f KB/s", kb)
            val mb = kb / 1024.0
            return String.format("%.2f MB/s", mb)
        }

        fun formatSize(bytes: Long): String {
            if (bytes <= 0L) return "0 B"
            val kb = bytes / 1024.0
            if (kb < 1024) return String.format("%.0f KB", kb)
            val mb = kb / 1024.0
            if (mb < 1024) return String.format("%.1f MB", mb)
            val gb = mb / 1024.0
            return String.format("%.2f GB", gb)
        }
    }
}
