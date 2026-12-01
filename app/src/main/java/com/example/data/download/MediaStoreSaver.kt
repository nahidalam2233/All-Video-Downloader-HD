package com.example.data.download

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File
import java.io.FileOutputStream

data class SavedMediaResult(
    val mediaUri: String,
    val localFilePath: String
)

object MediaStoreSaver {

    fun getStagingDir(context: Context): File {
        return File(context.cacheDir, "staging_downloads").apply { mkdirs() }
    }

    fun getAppDownloadsDir(context: Context): File {
        val base = context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir
        return File(base, "AllVideoDownloaderHD").apply { mkdirs() }
    }

    fun getThumbnailsDir(context: Context): File {
        return File(context.filesDir, "thumbnails").apply { mkdirs() }
    }

    fun getSubtitlesDir(context: Context): File {
        return File(context.filesDir, "subtitles").apply { mkdirs() }
    }

    fun saveToDeviceDownloads(
        context: Context,
        stagedFile: File,
        displayName: String,
        mimeType: String
    ): SavedMediaResult {
        val safeName = displayName.replace(Regex("""[\\/:*?"<>|]"""), "_")

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, safeName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(
                    MediaStore.Downloads.RELATIVE_PATH,
                    "${Environment.DIRECTORY_DOWNLOADS}/AllVideoDownloaderHD"
                )
                put(MediaStore.Downloads.IS_PENDING, 1)
            }

            val insertedUri = runCatching {
                resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            }.getOrNull()

            if (insertedUri != null) {
                try {
                    resolver.openOutputStream(insertedUri)?.use { out ->
                        stagedFile.inputStream().use { input ->
                            input.copyTo(out, bufferSize = 64 * 1024)
                        }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(insertedUri, values, null, null)

                    // Also keep a clean app-private copy or delete staged file to save space
                    val targetCopy = File(getAppDownloadsDir(context), safeName)
                    stagedFile.copyTo(targetCopy, overwrite = true)
                    stagedFile.delete()

                    return SavedMediaResult(
                        mediaUri = insertedUri.toString(),
                        localFilePath = targetCopy.absolutePath
                    )
                } catch (_: Exception) {
                    runCatching { resolver.delete(insertedUri, null, null) }
                }
            }
        }

        // App-scoped Downloads fallback (Android 7-9 or if MediaStore insert fails)
        val destFile = File(getAppDownloadsDir(context), safeName)
        if (stagedFile.absolutePath != destFile.absolutePath) {
            stagedFile.copyTo(destFile, overwrite = true)
            stagedFile.delete()
        }
        val providerUri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            destFile
        )
        return SavedMediaResult(
            mediaUri = providerUri.toString(),
            localFilePath = destFile.absolutePath
        )
    }

    fun extractLocalVideoThumbnail(context: Context, videoPath: String, taskId: String): String? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(videoPath)
            val bitmap = retriever.getFrameAtTime(1_500_000L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                ?: retriever.frameAtTime
                ?: return null
            val outFile = File(getThumbnailsDir(context), "$taskId.jpg")
            FileOutputStream(outFile).use { fos ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 82, fos)
            }
            bitmap.recycle()
            outFile.absolutePath
        } catch (_: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }
}
