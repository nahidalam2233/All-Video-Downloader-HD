package com.example.data.network

import com.example.model.DownloadOptions
import com.example.model.Quality
import okhttp3.OkHttpClient
import okhttp3.Request
import java.net.URI
import java.net.URLDecoder

data class ExtractedMedia(
    val sourceUrl: String,
    val mediaUrl: String,
    val title: String,
    val mimeType: String,
    val totalBytes: Long = -1L,
    val acceptRanges: Boolean = false,
    val isHls: Boolean = false,
    val hlsSegments: List<String> = emptyList(),
    val thumbnailUrl: String? = null,
    val subtitleUrl: String? = null
)

class MediaExtractor(private val networkManager: NetworkManager) {

    private val directMediaRegex = Regex(
        """\.(mp4|mkv|webm|mov|avi|flv|m4v|3gp|mp3|m4a|aac|flac|ogg|wav|zip|iso|rar|7z|apk|pdf)(\?.*)?$""",
        RegexOption.IGNORE_CASE
    )

    private val hlsRegex = Regex("""\.m3u8(\?.*)?$""", RegexOption.IGNORE_CASE)

    fun isDirectMediaUrl(url: String): Boolean {
        return directMediaRegex.containsMatchIn(url.trim())
    }

    fun isBdixCandidate(url: String): Boolean {
        val lower = url.lowercase()
        val host = runCatching { URI(url).host?.lowercase() ?: "" }.getOrDefault("")
        return lower.contains("bdix") ||
            lower.contains("ftp") ||
            host.startsWith("10.") ||
            host.startsWith("172.") ||
            host.startsWith("192.168.") ||
            host.endsWith(".local") ||
            host.contains("circle") ||
            host.contains("sam") ||
            host.contains("dhakaflix") ||
            host.contains("icc") ||
            host.contains("nagordola")
    }

    suspend fun extract(
        inputUrl: String,
        options: DownloadOptions,
        bdixMode: Boolean
    ): List<ExtractedMedia> {
        val url = normalizeUrl(inputUrl)
        val client = networkManager.buildClient(
            network = if (bdixMode) networkManager.bdixNetwork() else null,
            bdixMode = bdixMode
        )

        if (hlsRegex.containsMatchIn(url)) {
            return listOf(resolveHls(client, url, url, options))
        }

        if (isDirectMediaUrl(url)) {
            val probe = probeDirectUrl(client, url)
            return listOf(probe)
        }

        // Probe headers first to see if it's a direct binary/video without extension
        val headProbe = runCatching { probeHeadOnly(client, url) }.getOrNull()
        if (headProbe != null) {
            val ct = headProbe.contentType.lowercase()
            if (ct.contains("mpegurl") || ct.contains("x-mpegurl")) {
                return listOf(resolveHls(client, url, url, options))
            }
            if (ct.startsWith("video/") ||
                ct.startsWith("audio/") ||
                ct.contains("octet-stream") ||
                ct.contains("application/zip") ||
                ct.contains("application/x-rar") ||
                ct.contains("application/pdf") ||
                headProbe.contentDispositionFilename != null
            ) {
                val filename = sanitizeFilename(
                    headProbe.contentDispositionFilename ?: deriveFileName(url, ct)
                )
                return listOf(
                    ExtractedMedia(
                        sourceUrl = url,
                        mediaUrl = headProbe.finalUrl,
                        title = filename,
                        mimeType = ct.ifBlank { guessMimeFromFilename(filename) },
                        totalBytes = headProbe.contentLength,
                        acceptRanges = headProbe.acceptRanges
                    )
                )
            }
        }

        // Otherwise fetch HTML page / BDIX directory index and extract media links
        return extractFromHtmlPage(client, url, options)
    }

    private fun resolveHls(
        client: OkHttpClient,
        sourceUrl: String,
        m3u8Url: String,
        options: DownloadOptions,
        fallbackTitle: String? = null,
        fallbackThumb: String? = null,
        fallbackSub: String? = null
    ): ExtractedMedia {
        val body = fetchText(client, m3u8Url)
        val baseUri = URI(m3u8Url)
        val lines = body.lines().map { it.trim() }.filter { it.isNotEmpty() }

        var subtitleUrl = fallbackSub
        if (options.subtitles && subtitleUrl == null) {
            val subLine = lines.firstOrNull {
                it.startsWith("#EXT-X-MEDIA:") && it.contains("TYPE=SUBTITLES") && it.contains("URI=")
            }
            if (subLine != null) {
                val rawUri = Regex("""URI="([^"]+)"""").find(subLine)?.groupValues?.getOrNull(1)
                if (rawUri != null) subtitleUrl = resolveRelative(baseUri, rawUri)
            }
        }

        // Check if Master Playlist
        if (lines.any { it.startsWith("#EXT-X-STREAM-INF:") }) {
            data class Variant(val url: String, val height: Int, val bandwidth: Long)
            val variants = mutableListOf<Variant>()
            for (i in lines.indices) {
                val line = lines[i]
                if (line.startsWith("#EXT-X-STREAM-INF:")) {
                    val nextUrlLine = lines.drop(i + 1).firstOrNull { !it.startsWith("#") } ?: continue
                    val resMatch = Regex("""RESOLUTION=\d+x(\d+)""").find(line)
                    val bwMatch = Regex("""BANDWIDTH=(\d+)""").find(line)
                    val h = resMatch?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 720
                    val bw = bwMatch?.groupValues?.getOrNull(1)?.toLongOrNull() ?: 0L
                    variants.add(Variant(resolveRelative(baseUri, nextUrlLine), h, bw))
                }
            }
            if (variants.isNotEmpty()) {
                val chosen = if (options.quality == Quality.BEST) {
                    variants.maxByOrNull { it.height * 1_000_000L + it.bandwidth }!!
                } else if (options.quality.isAudioOnly) {
                    variants.minByOrNull { it.bandwidth }!!
                } else {
                    variants.minByOrNull { kotlin.math.abs(it.height - options.quality.targetHeight) }!!
                }
                return resolveHls(
                    client = client,
                    sourceUrl = sourceUrl,
                    m3u8Url = chosen.url,
                    options = options,
                    fallbackTitle = fallbackTitle,
                    fallbackThumb = fallbackThumb,
                    fallbackSub = subtitleUrl
                )
            }
        }

        // Media playlist -> collect segment URLs
        val segments = lines.filter { !it.startsWith("#") }.map { resolveRelative(baseUri, it) }
        val rawTitle = fallbackTitle ?: deriveFileName(m3u8Url, "video/mp2t")
        val finalTitle = if (rawTitle.endsWith(".m3u8", ignoreCase = true)) {
            rawTitle.removeSuffix(".m3u8") + ".ts"
        } else if (!rawTitle.contains('.')) {
            "$rawTitle.ts"
        } else {
            rawTitle
        }

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            mediaUrl = m3u8Url,
            title = sanitizeFilename(finalTitle),
            mimeType = "video/mp2t",
            isHls = true,
            hlsSegments = segments,
            thumbnailUrl = fallbackThumb,
            subtitleUrl = subtitleUrl
        )
    }

    private fun extractFromHtmlPage(
        client: OkHttpClient,
        url: String,
        options: DownloadOptions
    ): List<ExtractedMedia> {
        val req = Request.Builder()
            .url(url)
            .header(
                "User-Agent",
                "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0 Mobile Safari/537.36"
            )
            .build()

        val (finalUrl, html) = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} while loading page")
            val text = resp.body?.string() ?: ""
            resp.request.url.toString() to text
        }

        val baseUri = URI(finalUrl)
        val pageTitle = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
            ?: deriveFileName(finalUrl, "video/mp4")

        val thumbUrl = if (options.embedThumb) {
            val rawThumb = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?: Regex("""poster=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
            rawThumb?.let { resolveRelative(baseUri, it) }
        } else null

        val subUrl = if (options.subtitles) {
            val rawSub = Regex("""<track[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?: Regex("""href=["']([^"']+\.(?:srt|vtt))["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
            rawSub?.let { resolveRelative(baseUri, it) }
        } else null

        val candidates = linkedSetOf<String>()

        // 1. OpenGraph / Twitter stream / JSON-LD contentUrl
        listOf(
            Regex("""<meta[^>]+property=["']og:video(?::url|:secure_url)?["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<source[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex(""""contentUrl"\s*:\s*"([^"]+)""""),
            Regex("""href=["']([^"']+\.(?:mp4|mkv|webm|mov|avi|mp3|m4a|m3u8)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE),
            Regex("""(https?://[^\s"'<>\\]+\.(?:mp4|m3u8|mkv|webm|mp3)(?:\?[^\s"'<>\\]*)?)""", RegexOption.IGNORE_CASE)
        ).forEach { regex ->
            regex.findAll(html).forEach { match ->
                val raw = match.groupValues.getOrNull(1)?.replace("\\/", "/") ?: return@forEach
                if (!raw.startsWith("blob:") && !raw.startsWith("data:")) {
                    candidates.add(resolveRelative(baseUri, raw))
                }
            }
        }

        if (candidates.isEmpty()) {
            error("No downloadable video or media stream found on this page")
        }

        // If playlist mode is enabled and multiple media links are found (e.g. BDIX directory index)
        if (options.playlist && candidates.size > 1) {
            return candidates.take(20).map { candidate ->
                if (hlsRegex.containsMatchIn(candidate)) {
                    resolveHls(client, url, candidate, options, null, thumbUrl, subUrl)
                } else {
                    probeDirectUrl(client, candidate).copy(
                        sourceUrl = url,
                        thumbnailUrl = thumbUrl,
                        subtitleUrl = subUrl
                    )
                }
            }
        }

        // Choose best candidate matching requested quality
        val filtered = if (options.quality.isAudioOnly) {
            candidates.filter {
                it.contains(".mp3", true) || it.contains(".m4a", true) || it.contains("audio", true)
            }.ifEmpty { candidates.toList() }
        } else {
            val qualityToken = when (options.quality) {
                Quality.UHD_8K -> listOf("4320", "8k")
                Quality.UHD_4K -> listOf("2160", "4k", "uhd")
                Quality.QHD_1440 -> listOf("1440", "2k", "qhd")
                Quality.FHD_1080 -> listOf("1080", "fhd")
                Quality.HD_720 -> listOf("720", "hd")
                Quality.MP4 -> listOf(".mp4")
                else -> emptyList()
            }
            val matched = candidates.filter { link ->
                qualityToken.any { tok -> link.contains(tok, ignoreCase = true) }
            }
            matched.ifEmpty { candidates.toList() }
        }

        val bestUrl = filtered.first()
        return if (hlsRegex.containsMatchIn(bestUrl)) {
            listOf(resolveHls(client, url, bestUrl, options, pageTitle, thumbUrl, subUrl))
        } else {
            val probed = probeDirectUrl(client, bestUrl)
            val cleanTitle = if (probed.title.startsWith("video_") && pageTitle.isNotBlank()) {
                val ext = probed.title.substringAfterLast('.', "mp4")
                sanitizeFilename("$pageTitle.$ext")
            } else {
                probed.title
            }
            listOf(
                probed.copy(
                    sourceUrl = url,
                    title = cleanTitle,
                    thumbnailUrl = thumbUrl,
                    subtitleUrl = subUrl
                )
            )
        }
    }

    private data class HeadProbeResult(
        val finalUrl: String,
        val contentType: String,
        val contentLength: Long,
        val acceptRanges: Boolean,
        val contentDispositionFilename: String?
    )

    private fun probeHeadOnly(client: OkHttpClient, url: String): HeadProbeResult {
        val headReq = Request.Builder()
            .url(url)
            .head()
            .header("User-Agent", "AllVideoDownloaderHD/1.0")
            .build()

        client.newCall(headReq).execute().use { resp ->
            if (resp.isSuccessful) {
                val len = resp.header("Content-Length")?.toLongOrNull() ?: -1L
                val acceptRanges = resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
                val ct = resp.header("Content-Type") ?: ""
                val disp = parseContentDisposition(resp.header("Content-Disposition"))
                return HeadProbeResult(
                    finalUrl = resp.request.url.toString(),
                    contentType = ct,
                    contentLength = len,
                    acceptRanges = acceptRanges,
                    contentDispositionFilename = disp
                )
            }
        }

        // Fallback to GET Range: bytes=0-0 (many BDIX/CDN servers disallow HEAD)
        val rangeReq = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-0")
            .header("User-Agent", "AllVideoDownloaderHD/1.0")
            .build()

        client.newCall(rangeReq).execute().use { resp ->
            val contentRange = resp.header("Content-Range")
            val totalFromRange = contentRange?.substringAfter('/')?.toLongOrNull()
            val len = totalFromRange ?: resp.header("Content-Length")?.toLongOrNull() ?: -1L
            val acceptRanges = resp.code == 206 ||
                resp.header("Accept-Ranges")?.contains("bytes", ignoreCase = true) == true
            val ct = resp.header("Content-Type") ?: ""
            val disp = parseContentDisposition(resp.header("Content-Disposition"))
            return HeadProbeResult(
                finalUrl = resp.request.url.toString(),
                contentType = ct,
                contentLength = len,
                acceptRanges = acceptRanges,
                contentDispositionFilename = disp
            )
        }
    }

    private fun probeDirectUrl(client: OkHttpClient, url: String): ExtractedMedia {
        val probe = runCatching { probeHeadOnly(client, url) }.getOrNull()
        val finalUrl = probe?.finalUrl ?: url
        val ct = probe?.contentType?.substringBefore(';')?.trim().orEmpty()
        val rawName = probe?.contentDispositionFilename ?: deriveFileName(finalUrl, ct)
        val title = sanitizeFilename(rawName)
        val mime = if (ct.isNotBlank() && ct != "application/octet-stream") ct else guessMimeFromFilename(title)
        return ExtractedMedia(
            sourceUrl = url,
            mediaUrl = finalUrl,
            title = title,
            mimeType = mime,
            totalBytes = probe?.contentLength ?: -1L,
            acceptRanges = probe?.acceptRanges ?: false
        )
    }

    private fun fetchText(client: OkHttpClient, url: String): String {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "AllVideoDownloaderHD/1.0")
            .build()
        return client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    private fun resolveRelative(base: URI, target: String): String {
        return runCatching { base.resolve(target).toString() }.getOrDefault(target)
    }

    private fun parseContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        val match = Regex("""filename\*?=(?:UTF-8'')?["']?([^"';]+)["']?""", RegexOption.IGNORE_CASE).find(header)
        return match?.groupValues?.getOrNull(1)?.let {
            runCatching { URLDecoder.decode(it, "UTF-8") }.getOrDefault(it)
        }
    }

    private fun deriveFileName(url: String, contentType: String): String {
        val path = runCatching { URI(url).path }.getOrNull().orEmpty()
        val last = path.substringAfterLast('/').substringBefore('?')
        val decoded = runCatching { URLDecoder.decode(last, "UTF-8") }.getOrDefault(last)
        if (decoded.isNotBlank() && decoded.contains('.')) return decoded
        val ext = when {
            contentType.contains("mp4") -> "mp4"
            contentType.contains("webm") -> "webm"
            contentType.contains("matroska") -> "mkv"
            contentType.contains("mpegurl") -> "ts"
            contentType.contains("mpeg") -> "mp3"
            contentType.contains("audio/mp4") -> "m4a"
            else -> "mp4"
        }
        val stem = decoded.ifBlank { "video_${System.currentTimeMillis() % 100000}" }
        return "$stem.$ext"
    }

    private fun sanitizeFilename(name: String): String {
        val cleaned = name.replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim()
        return cleaned.ifBlank { "media_${System.currentTimeMillis()}.mp4" }
    }

    private fun guessMimeFromFilename(filename: String): String {
        return when (filename.substringAfterLast('.', "").lowercase()) {
            "mp4", "m4v" -> "video/mp4"
            "mkv" -> "video/x-matroska"
            "webm" -> "video/webm"
            "mov" -> "video/quicktime"
            "avi" -> "video/x-msvideo"
            "ts" -> "video/mp2t"
            "mp3" -> "audio/mpeg"
            "m4a", "aac" -> "audio/mp4"
            "flac" -> "audio/flac"
            "ogg" -> "audio/ogg"
            "zip" -> "application/zip"
            "pdf" -> "application/pdf"
            else -> "video/mp4"
        }
    }

    private fun normalizeUrl(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }
}
