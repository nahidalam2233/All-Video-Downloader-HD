package com.example.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.model.DownloadStatus
import com.example.model.DownloadTask
import com.example.model.Quality

@Entity(tableName = "downloads")
data class DownloadEntity(
    @PrimaryKey val id: String,
    val url: String,
    val resolvedUrl: String,
    val title: String,
    val qualityName: String,
    val statusName: String,
    val progress: Float,
    val downloadedBytes: Long,
    val totalBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val activeThreads: Int,
    val isBdix: Boolean,
    val isNetworkMerged: Boolean,
    val subtitlesRequested: Boolean,
    val thumbnailRequested: Boolean,
    val thumbnailPath: String?,
    val subtitlePath: String?,
    val localFilePath: String?,
    val mediaUri: String?,
    val mimeType: String,
    val errorMessage: String?,
    val createdAt: Long
) {
    fun toDomain(): DownloadTask = DownloadTask(
        id = id,
        url = url,
        resolvedUrl = resolvedUrl,
        title = title,
        quality = runCatching { Quality.valueOf(qualityName) }.getOrDefault(Quality.BEST),
        status = runCatching { DownloadStatus.valueOf(statusName) }.getOrDefault(DownloadStatus.QUEUED),
        progress = progress,
        downloadedBytes = downloadedBytes,
        totalBytes = totalBytes,
        speedBytesPerSec = speedBytesPerSec,
        etaSeconds = etaSeconds,
        activeThreads = activeThreads,
        isBdix = isBdix,
        isNetworkMerged = isNetworkMerged,
        subtitlesRequested = subtitlesRequested,
        thumbnailRequested = thumbnailRequested,
        thumbnailPath = thumbnailPath,
        subtitlePath = subtitlePath,
        localFilePath = localFilePath,
        mediaUri = mediaUri,
        mimeType = mimeType,
        errorMessage = errorMessage,
        createdAt = createdAt
    )

    companion object {
        fun fromDomain(task: DownloadTask): DownloadEntity = DownloadEntity(
            id = task.id,
            url = task.url,
            resolvedUrl = task.resolvedUrl,
            title = task.title,
            qualityName = task.quality.name,
            statusName = task.status.name,
            progress = task.progress,
            downloadedBytes = task.downloadedBytes,
            totalBytes = task.totalBytes,
            speedBytesPerSec = task.speedBytesPerSec,
            etaSeconds = task.etaSeconds,
            activeThreads = task.activeThreads,
            isBdix = task.isBdix,
            isNetworkMerged = task.isNetworkMerged,
            subtitlesRequested = task.subtitlesRequested,
            thumbnailRequested = task.thumbnailRequested,
            thumbnailPath = task.thumbnailPath,
            subtitlePath = task.subtitlePath,
            localFilePath = task.localFilePath,
            mediaUri = task.mediaUri,
            mimeType = task.mimeType,
            errorMessage = task.errorMessage,
            createdAt = task.createdAt
        )
    }
}
