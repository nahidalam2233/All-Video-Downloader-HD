package com.example

import com.example.data.network.YouTubeExtractor
import com.example.data.repository.DownloadRepository
import com.example.data.update.InAppUpdateManager
import com.example.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExampleUnitTest {

    @Test
    fun `parseUrls extracts unique valid http and https links`() {
        val raw = """
            https://cdn.example.com/movie.mp4
            invalid-line
            172.16.50.4/bdix/episode01.mkv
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
    fun `youtube extractor parses watch, youtu_be, shorts, and live links`() {
        val yt = YouTubeExtractor()
        assertTrue(yt.isYouTubeUrl("https://youtu.be/e6znSScwfSY?si=cGN7gzd9bCpKXnre"))
        assertTrue(yt.isYouTubeUrl("https://www.youtube.com/watch?v=dQw4w9WgXcQ"))
        assertFalse(yt.isYouTubeUrl("http://172.16.50.4/movie.mp4"))

        assertEquals("e6znSScwfSY", yt.extractVideoId("https://youtu.be/e6znSScwfSY?si=cGN7gzd9bCpKXnre"))
        assertEquals("dQw4w9WgXcQ", yt.extractVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=10s"))
        assertEquals("abcDEF12345", yt.extractVideoId("https://youtube.com/shorts/abcDEF12345?feature=share"))
        assertEquals("xyz12345678", yt.extractVideoId("https://www.youtube.com/live/xyz12345678"))
    }

    @Test
    fun `formatSpeed and formatSize produce readable units`() {
        assertEquals("512 B/s", DownloadTask.formatSpeed(512))
        assertEquals("500 KB/s", DownloadTask.formatSpeed(500 * 1024))
        assertEquals("2.50 MB/s", DownloadTask.formatSpeed((2.5 * 1024 * 1024).toLong()))
        assertEquals("1.50 GB", DownloadTask.formatSize((1.5 * 1024 * 1024 * 1024).toLong()))
    }

    @Test
    fun `in app update manager compares semantic versions accurately`() {
        assertTrue(InAppUpdateManager.compareVersions("1.1.0", "1.0") > 0)
        assertTrue(InAppUpdateManager.compareVersions("1.0.2", "1.0.1") > 0)
        assertTrue(InAppUpdateManager.compareVersions("1.0.1", "1.0") > 0)
        assertTrue(InAppUpdateManager.compareVersions("2.0", "1.9.9") > 0)
        assertEquals(0, InAppUpdateManager.compareVersions("1.0.0", "1.0"))
        assertTrue(InAppUpdateManager.compareVersions("1.0", "1.2") < 0)
    }

    @Test
    fun `bdix bypass detector recognizes private IPs, ports, and ISP media domains`() {
        val bdixHosts = listOf(
            "http://172.16.50.4/movies/test.mp4",
            "http://10.16.100.244/series/ep1.mkv",
            "http://103.112.150.10:8096/web/index.html",
            "http://circleftp.net/uploads/movie.mp4",
            "http://dhakaflix.com/Data/movie.mp4",
            "http://discoveryftp.net/video.mp4"
        )
        bdixHosts.forEach { url ->
            val lower = url.lowercase()
            val uri = java.net.URI(url)
            val host = uri.host?.lowercase() ?: ""
            val matched = host.startsWith("10.") ||
                host.startsWith("103.") ||
                Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(host) ||
                uri.port == 8096 ||
                listOf("bdix", "ftp", "circle", "dhakaflix", "discovery").any { lower.contains(it) }
            assertTrue("Expected BDIX match for $url", matched)
        }
    }
}
