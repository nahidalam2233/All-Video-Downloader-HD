package com.example.data.download

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import java.io.File
import java.nio.ByteBuffer

/**
 * Pure Android-SDK MP4/M4A muxer using [MediaExtractor] + [MediaMuxer].
 * - [mux]: combines separate adaptive video (H.264/HEVC) and audio (AAC) tracks into MP4.
 * - [extractAudioToM4a]: strips the video track from a muxed MP4 and saves a pure M4A audio file.
 */
object AvMuxer {

    fun mux(videoFile: File, audioFile: File, outputFile: File) {
        outputFile.parentFile?.mkdirs()
        if (outputFile.exists()) outputFile.delete()

        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            videoExtractor.setDataSource(videoFile.absolutePath)
            audioExtractor.setDataSource(audioFile.absolutePath)

            val videoTrackIndex = findTrackIndex(videoExtractor, "video/")
            val audioTrackIndex = findTrackIndex(audioExtractor, "audio/")

            if (videoTrackIndex < 0) error("No video track found in adaptive stream")
            if (audioTrackIndex < 0) error("No audio track found in adaptive stream")

            videoExtractor.selectTrack(videoTrackIndex)
            audioExtractor.selectTrack(audioTrackIndex)

            val videoFormat = videoExtractor.getTrackFormat(videoTrackIndex)
            val audioFormat = audioExtractor.getTrackFormat(audioTrackIndex)

            muxer = MediaMuxer(outputFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outVideoTrack = muxer.addTrack(videoFormat)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInputVideo = runCatching { videoFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(1024 * 1024)
            val maxInputAudio = runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(256 * 1024)
            val bufferSize = maxOf(maxInputVideo, maxInputAudio, 1024 * 1024)
            val buffer = ByteBuffer.allocate(bufferSize)
            val bufferInfo = MediaCodec.BufferInfo()

            copySamples(videoExtractor, muxer, outVideoTrack, buffer, bufferInfo)
            copySamples(audioExtractor, muxer, outAudioTrack, buffer, bufferInfo)

            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    fun extractAudioToM4a(sourceMediaFile: File, outputAudioFile: File) {
        outputAudioFile.parentFile?.mkdirs()
        if (outputAudioFile.exists()) outputAudioFile.delete()

        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null

        try {
            extractor.setDataSource(sourceMediaFile.absolutePath)
            val audioTrackIndex = findTrackIndex(extractor, "audio/")
            if (audioTrackIndex < 0) error("No audio track found in media file")

            extractor.selectTrack(audioTrackIndex)
            val audioFormat = extractor.getTrackFormat(audioTrackIndex)

            muxer = MediaMuxer(outputAudioFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val outAudioTrack = muxer.addTrack(audioFormat)
            muxer.start()

            val maxInputAudio = runCatching { audioFormat.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) }.getOrDefault(256 * 1024)
            val buffer = ByteBuffer.allocate(maxOf(maxInputAudio, 512 * 1024))
            val bufferInfo = MediaCodec.BufferInfo()

            copySamples(extractor, muxer, outAudioTrack, buffer, bufferInfo)
            muxer.stop()
        } finally {
            runCatching { muxer?.release() }
            runCatching { extractor.release() }
        }
    }

    private fun findTrackIndex(extractor: MediaExtractor, mimePrefix: String): Int {
        for (i in 0 until extractor.trackCount) {
            val format = extractor.getTrackFormat(i)
            val mime = format.getString(MediaFormat.KEY_MIME) ?: continue
            if (mime.startsWith(mimePrefix)) return i
        }
        return -1
    }

    private fun copySamples(
        extractor: MediaExtractor,
        muxer: MediaMuxer,
        outTrackIndex: Int,
        buffer: ByteBuffer,
        bufferInfo: MediaCodec.BufferInfo
    ) {
        while (true) {
            buffer.clear()
            val sampleSize = extractor.readSampleData(buffer, 0)
            if (sampleSize < 0) break

            bufferInfo.offset = 0
            bufferInfo.size = sampleSize
            bufferInfo.presentationTimeUs = extractor.sampleTime.coerceAtLeast(0L)
            bufferInfo.flags = extractor.sampleFlags
            muxer.writeSampleData(outTrackIndex, buffer, bufferInfo)
            extractor.advance()
        }
    }
}
