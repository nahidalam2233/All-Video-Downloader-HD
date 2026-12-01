package com.example

import com.example.data.repository.DownloadRepository
import com.example.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `parseUrls extracts unique valid http and https links`() {
        val raw = """
            https://cdn.example.com/movie.mp4
            invalid-line
            http://172.16.50.4/bdix/episode01.mkv
            https://cdn.example.com/movie.mp4
        """.trimIndent()
        val parsed = DownloadRepository.parseUrls(raw)
        assertEquals(
            listOf(
                "https://cdn.example.com/movie.mp4",
                "http://172.16.50.4/bdix/episode01.mkv"
            ),
            parsed
        )
    }

    @Test
    fun `formatSpeed and formatSize produce readable units`() {
        assertEquals("512 B/s", DownloadTask.formatSpeed(512))
        assertEquals("500 KB/s", DownloadTask.formatSpeed(500 * 1024))
        assertEquals("2.50 MB/s", DownloadTask.formatSpeed((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", DownloadTask.formatSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }
}
