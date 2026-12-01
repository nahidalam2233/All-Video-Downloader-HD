package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.repository.DownloadRepository
import com.example.model.DownloadTask
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("All Video HD", appName)
    }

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
