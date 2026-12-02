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
    val subtitleUrl: String? = null,
    val secondaryAudioUrl: String? = null,
    val secondaryAudioBytes: Long = -1L,
    val headers: Map<String, String> = emptyMap(),
    val extractAudioOnly: Boolean = false
)

class MediaExtractor(private val networkManager: NetworkManager) {

    private val youtubeExtractor = YouTubeExtractor()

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
        val parsed = runCatching { URI(url) }.getOrNull()
        val host = parsed?.host?.lowercase() ?: ""
        val port = parsed?.port ?: -1
        if (host.startsWith("10.") ||
            host.startsWith("192.168.") ||
            host.startsWith("103.") ||
            host.endsWith(".local") ||
            Regex("""^172\.(1[6-9]|2\d|3[01])\.""").containsMatchIn(host) ||
            Regex("""^100\.(6[4-9]|[7-9]\d|1[01]\d|12[0-7])\.""").containsMatchIn(host) ||
            port in setOf(8080, 8081, 8096, 8888, 5000, 8000, 9000)
        ) {
            return true
        }
        return BDIX_KEYWORDS.any { kw -> lower.contains(kw) || host.contains(kw) }
    }

    suspend fun extract(
        inputUrl: String,
        options: DownloadOptions,
        bdixMode: Boolean,
        extraHeaders: Map<String, String> = emptyMap()
    ): List<ExtractedMedia> {
        val url = normalizeUrl(inputUrl)
        val isBdixTarget = isBdixCandidate(url)
        val preferBdixNet = (bdixMode || isBdixTarget) && networkManager.bdixNetwork() != null

        val primaryClient = networkManager.buildClient(
            network = if (preferBdixNet) networkManager.bdixNetwork() else null,
            bdixMode = bdixMode || isBdixTarget
        )

        return try {
            extractWithClient(primaryClient, url, options, extraHeaders, bdixBypass = bdixMode || isBdixTarget)
        } catch (primaryErr: Exception) {
            // Dual-path BDIX Bypass fallback:
            // 1) If physical Wi-Fi/LAN network failed, retry on default active network.
            // 2) If default network failed (e.g. VPN blocked BDIX), retry on physical Wi-Fi/LAN network.
            val altNetwork = if (preferBdixNet) null else networkManager.bdixNetwork()
            val canRetryAltNet = preferBdixNet || altNetwork != null
            if (canRetryAltNet && !youtubeExtractor.isYouTubeUrl(url)) {
                val altClient = networkManager.buildClient(network = altNetwork, bdixMode = bdixMode || isBdixTarget)
                val altResult = runCatching {
                    extractWithClient(altClient, url, options, extraHeaders, bdixBypass = bdixMode || isBdixTarget)
                }.getOrNull()
                if (altResult != null) return altResult
            }

            // 3) If BDIX / local IP server was entered with https:// and failed TLS/port, retry http://
            if ((bdixMode || isBdixTarget) && url.startsWith("https://", true)) {
                val httpUrl = "http://" + url.removePrefix("https://").removePrefix("HTTPS://")
                val httpResult = runCatching {
                    extractWithClient(primaryClient, httpUrl, options, extraHeaders, bdixBypass = true)
                }.getOrNull()
                if (httpResult != null) return httpResult
            }
            throw primaryErr
        }
    }

    private suspend fun extractWithClient(
        client: OkHttpClient,
        url: String,
        options: DownloadOptions,
        extraHeaders: Map<String, String>,
        bdixBypass: Boolean
    ): List<ExtractedMedia> {
        if (youtubeExtractor.isYouTubeUrl(url)) {
            return youtubeExtractor.extract(client, url, options, ::resolveHls)
        }

        val mergedHeaders = defaultHeaders(extraHeaders["Referer"] ?: url) + extraHeaders

        if (hlsRegex.containsMatchIn(url)) {
            return listOf(resolveHls(client, url, url, options, headers = mergedHeaders))
        }

        val probeAttempt = if (bdixBypass) {
            runCatching { probeWithHeaderBypass(client, url, mergedHeaders) }.getOrNull()
        } else {
            runCatching { probeHeadOnly(client, url, mergedHeaders) to mergedHeaders }.getOrNull()
        }
        val headProbe = probeAttempt?.first
        val workingHeaders = probeAttempt?.second ?: mergedHeaders
        val ct = headProbe?.contentType?.substringBefore(';')?.trim()?.lowercase().orEmpty()

        if (ct.contains("mpegurl") || ct.contains("x-mpegurl")) {
            return listOf(resolveHls(client, url, headProbe?.finalUrl ?: url, options, headers = workingHeaders))
        }

        val isHtmlResponse = ct.startsWith("text/html") || ct.startsWith("application/xhtml")
        val isConfirmedBinaryOrMedia = !isHtmlResponse && (
            ct.startsWith("video/") ||
                ct.startsWith("audio/") ||
                ct.contains("octet-stream") ||
                ct.contains("application/zip") ||
                ct.contains("application/x-rar") ||
                ct.contains("application/pdf") ||
                headProbe?.contentDispositionFilename != null ||
                (isDirectMediaUrl(url) && ct.isBlank())
            )

        if (isConfirmedBinaryOrMedia && headProbe != null) {
            val filename = sanitizeFilename(
                headProbe.contentDispositionFilename ?: deriveFileName(headProbe.finalUrl, ct)
            )
            val mime = if (ct.isNotBlank() && ct != "application/octet-stream") ct else guessMimeFromFilename(filename)
            return listOf(
                ExtractedMedia(
                    sourceUrl = url,
                    mediaUrl = headProbe.finalUrl,
                    title = filename,
                    mimeType = mime,
                    totalBytes = headProbe.contentLength,
                    acceptRanges = headProbe.acceptRanges,
                    headers = workingHeaders
                )
            )
        }

        if (isDirectMediaUrl(url) && !isHtmlResponse) {
            return listOf(probeDirectUrl(client, url, workingHeaders))
        }

        // Otherwise fetch HTML page / BDIX directory index and extract verified media links
        return extractFromHtmlPage(client, url, options, workingHeaders)
    }

    private fun resolveHls(
        client: OkHttpClient,
        sourceUrl: String,
        m3u8Url: String,
        options: DownloadOptions,
        fallbackTitle: String? = null,
        fallbackThumb: String? = null,
        fallbackSub: String? = null,
        headers: Map<String, String> = defaultHeaders(sourceUrl)
    ): ExtractedMedia {
        val body = fetchText(client, m3u8Url, headers)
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
                    fallbackSub = subtitleUrl,
                    headers = headers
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
            subtitleUrl = subtitleUrl,
            headers = headers
        )
    }

    private fun extractFromHtmlPage(
        client: OkHttpClient,
        url: String,
        options: DownloadOptions,
        initialHeaders: Map<String, String> = defaultHeaders(url)
    ): List<ExtractedMedia> {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", initialHeaders["User-Agent"] ?: DEFAULT_BROWSER_UA)
            .header("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            .header("Accept-Language", "en-US,en;q=0.9")
        initialHeaders.forEach { (k, v) ->
            if (!k.equals("User-Agent", ignoreCase = true)) reqBuilder.header(k, v)
        }

        val (finalUrl, html) = client.newCall(reqBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code} while loading page")
            val text = resp.body?.string() ?: ""
            resp.request.url.toString() to text
        }

        val baseUri = URI(finalUrl)
        val rawTitle = Regex("""<meta[^>]+property=["']og:title["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
            .find(html)?.groupValues?.getOrNull(1)
            ?: Regex("""<title[^>]*>([^<]+)</title>""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
            ?: ""
        val pageTitle = decodeHtmlEntities(rawTitle).trim()

        val thumbUrl = if (options.embedThumb) {
            val rawThumb = Regex("""<meta[^>]+property=["']og:image["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?: Regex("""poster=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
            rawThumb?.let { resolveRelative(baseUri, unescapeEmbeddedUrl(it)) }
        } else null

        val subUrl = if (options.subtitles) {
            val rawSub = Regex("""<track[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE)
                .find(html)?.groupValues?.getOrNull(1)
                ?: Regex("""href=["']([^"']+\.(?:srt|vtt))["']""", RegexOption.IGNORE_CASE)
                    .find(html)?.groupValues?.getOrNull(1)
            rawSub?.let { resolveRelative(baseUri, unescapeEmbeddedUrl(it)) }
        } else null

        val candidates = linkedSetOf<String>()

        listOf(
            Regex("""<meta[^>]+property=["'](?:og:video(?::url|:secure_url)?|twitter:player:stream)["'][^>]+content=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<source[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<video[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex("""<audio[^>]+src=["']([^"']+)["']""", RegexOption.IGNORE_CASE),
            Regex(""""(?:playable_url_quality_hd|playable_url|browser_native_hd_url|browser_native_sd_url|hd_src|sd_src|video_url|contentUrl)"\s*:\s*"([^"]+)""""),
            Regex(""""(?:file|src)"\s*:\s*"(https?://[^"]+\.(?:mp4|m3u8|mkv|webm|mp3|m4a)[^"]*)"""", RegexOption.IGNORE_CASE),
            Regex("""href=["']([^"']+\.(?:mp4|mkv|webm|mov|avi|mp3|m4a|m3u8|zip|rar|apk)(?:\?[^"']*)?)["']""", RegexOption.IGNORE_CASE),
            Regex("""(https?:\\?/\\?/[^\s"'<>\\]+\.(?:mp4|m3u8|mkv|webm|mp3|m4a)(?:\?[^\s"'<>\\]*)?)""", RegexOption.IGNORE_CASE)
        ).forEach { regex ->
            regex.findAll(html).forEach { match ->
                val raw = unescapeEmbeddedUrl(match.groupValues.getOrNull(1).orEmpty())
                if (raw.isNotBlank() &&
                    raw != "../" &&
                    !raw.startsWith("?", true) &&
                    !raw.startsWith("blob:", true) &&
                    !raw.startsWith("data:", true) &&
                    !raw.endsWith(".js", true) &&
                    !raw.endsWith(".css", true)
                ) {
                    candidates.add(resolveRelative(baseUri, raw))
                }
            }
        }

        if (candidates.isEmpty()) {
            error("No downloadable video or media stream found on this page")
        }

        val headers = mapOf(
            "User-Agent" to DEFAULT_BROWSER_UA,
            "Referer" to finalUrl
        )

        // If playlist mode is enabled and multiple media links are found (e.g. BDIX directory index)
        if (options.playlist && candidates.size > 1) {
            val resolved = candidates.take(20).mapNotNull { candidate ->
                runCatching {
                    verifyAndBuildCandidate(client, url, candidate, options, pageTitle, thumbUrl, subUrl, headers)
                }.getOrNull()
            }
            if (resolved.isNotEmpty()) return resolved
        }

        // Order candidates by requested quality preference, then probe until a real non-HTML media stream responds
        val prioritized = if (options.quality.isAudioOnly) {
            val audioFirst = candidates.filter {
                it.contains(".mp3", true) || it.contains(".m4a", true) || it.contains("audio", true)
            }
            (audioFirst + candidates).distinct()
        } else {
            val qualityTokens = when (options.quality) {
                Quality.UHD_8K -> listOf("4320", "8k")
                Quality.UHD_4K -> listOf("2160", "4k", "uhd")
                Quality.QHD_1440 -> listOf("1440", "2k", "qhd")
                Quality.FHD_1080 -> listOf("1080", "fhd", "hd")
                Quality.HD_720 -> listOf("720", "hd")
                Quality.MP4 -> listOf(".mp4")
                else -> emptyList()
            }
            val matched = if (qualityTokens.isEmpty()) emptyList() else candidates.filter { link ->
                qualityTokens.any { tok -> link.contains(tok, ignoreCase = true) }
            }
            (matched + candidates).distinct()
        }

        for (candidate in prioritized) {
            val resolved = runCatching {
                verifyAndBuildCandidate(client, url, candidate, options, pageTitle, thumbUrl, subUrl, headers)
            }.getOrNull()
            if (resolved != null) return listOf(resolved)
        }

        error("Found page links, but none returned a playable media stream")
    }

    private fun verifyAndBuildCandidate(
        client: OkHttpClient,
        sourceUrl: String,
        candidateUrl: String,
        options: DownloadOptions,
        pageTitle: String,
        thumbUrl: String?,
        subUrl: String?,
        headers: Map<String, String>
    ): ExtractedMedia? {
        if (hlsRegex.containsMatchIn(candidateUrl)) {
            return resolveHls(client, sourceUrl, candidateUrl, options, pageTitle.ifBlank { null }, thumbUrl, subUrl, headers)
        }

        val (probe, workingHeaders) = probeWithHeaderBypass(client, candidateUrl, headers)
        val ct = probe.contentType.substringBefore(';').trim().lowercase()
        if (ct.contains("mpegurl") || ct.contains("x-mpegurl")) {
            return resolveHls(client, sourceUrl, probe.finalUrl, options, pageTitle.ifBlank { null }, thumbUrl, subUrl, workingHeaders)
        }
        // Reject webpages disguised behind candidate URLs
        if (ct.startsWith("text/html") || ct.startsWith("application/xhtml")) {
            return null
        }

        val rawName = probe.contentDispositionFilename ?: deriveFileName(probe.finalUrl, ct)
        val probedTitle = sanitizeFilename(rawName)
        val cleanTitle = if (probedTitle.startsWith("video_") && pageTitle.isNotBlank()) {
            val ext = probedTitle.substringAfterLast('.', "mp4")
            sanitizeFilename("$pageTitle.$ext")
        } else {
            probedTitle
        }
        val mime = if (ct.isNotBlank() && ct != "application/octet-stream") ct else guessMimeFromFilename(cleanTitle)

        return ExtractedMedia(
            sourceUrl = sourceUrl,
            mediaUrl = probe.finalUrl,
            title = cleanTitle,
            mimeType = mime,
            totalBytes = probe.contentLength,
            acceptRanges = probe.acceptRanges,
            thumbnailUrl = thumbUrl,
            subtitleUrl = subUrl,
            headers = workingHeaders
        )
    }

    private fun probeWithHeaderBypass(
        client: OkHttpClient,
        url: String,
        preferredHeaders: Map<String, String>
    ): Pair<HeadProbeResult, Map<String, String>> {
        val origin = runCatching {
            val u = URI(url)
            if (u.scheme != null && u.authority != null) "${u.scheme}://${u.authority}" else null
        }.getOrNull()

        val candidates = listOfNotNull(
            preferredHeaders,
            origin?.let {
                mapOf(
                    "User-Agent" to DEFAULT_BROWSER_UA,
                    "Referer" to "$it/",
                    "Origin" to it
                )
            },
            mapOf("User-Agent" to DEFAULT_BROWSER_UA)
        ).distinct()

        var lastError: Exception? = null
        for (hdrs in candidates) {
            try {
                return probeHeadOnly(client, url, hdrs) to hdrs
            } catch (e: Exception) {
                lastError = e
            }
        }
        throw (lastError ?: IllegalStateException("Unable to probe media URL"))
    }

    private data class HeadProbeResult(
        val finalUrl: String,
        val contentType: String,
        val contentLength: Long,
        val acceptRanges: Boolean,
        val contentDispositionFilename: String?
    )

    private fun probeHeadOnly(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = defaultHeaders(url)
    ): HeadProbeResult {
        val headBuilder = Request.Builder().url(url).head()
        headers.forEach { (k, v) -> headBuilder.header(k, v) }

        client.newCall(headBuilder.build()).execute().use { resp ->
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
        val rangeBuilder = Request.Builder()
            .url(url)
            .get()
            .header("Range", "bytes=0-0")
        headers.forEach { (k, v) -> rangeBuilder.header(k, v) }

        client.newCall(rangeBuilder.build()).execute().use { resp ->
            if (!resp.isSuccessful && resp.code != 206) {
                error("HTTP ${resp.code} probing media")
            }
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

    private fun probeDirectUrl(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = defaultHeaders(url)
    ): ExtractedMedia {
        val probe = runCatching { probeHeadOnly(client, url, headers) }.getOrNull()
        val finalUrl = probe?.finalUrl ?: url
        val ct = probe?.contentType?.substringBefore(';')?.trim().orEmpty()
        if (ct.startsWith("text/html", true)) {
            error("Link points to an HTML webpage instead of a direct media file")
        }
        val rawName = probe?.contentDispositionFilename ?: deriveFileName(finalUrl, ct)
        val title = sanitizeFilename(rawName)
        val mime = if (ct.isNotBlank() && ct != "application/octet-stream") ct else guessMimeFromFilename(title)
        return ExtractedMedia(
            sourceUrl = url,
            mediaUrl = finalUrl,
            title = title,
            mimeType = mime,
            totalBytes = probe?.contentLength ?: -1L,
            acceptRanges = probe?.acceptRanges ?: false,
            headers = headers
        )
    }

    private fun fetchText(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String> = defaultHeaders(url)
    ): String {
        val builder = Request.Builder().url(url)
        headers.forEach { (k, v) -> builder.header(k, v) }
        return client.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) error("HTTP ${resp.code}")
            resp.body?.string() ?: ""
        }
    }

    private fun defaultHeaders(refererUrl: String): Map<String, String> = mapOf(
        "User-Agent" to DEFAULT_BROWSER_UA,
        "Referer" to refererUrl
    )

    private fun unescapeEmbeddedUrl(raw: String): String {
        return raw.trim()
            .replace("\\/", "/")
            .replace("\\u0026", "&")
            .replace("\\u003d", "=")
            .replace("&amp;", "&")
    }

    private fun decodeHtmlEntities(raw: String): String {
        return raw.replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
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
        val trimmed = raw.trim().replace(" ", "%20")
        return if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            trimmed
        } else {
            "http://$trimmed"
        }
    }

    companion object {
        const val DEFAULT_BROWSER_UA =
            "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"

        private val BDIX_KEYWORDS = listOf(
            "bdix", "ftp", "circle", "samonline", "dhakaflix", "icc", "nagordola",
            "discovery", "roarzone", "crazyctg", "ctgfun", "ctgmovies", "bossbd",
            "naturalbd", "amaderftp", "fnf", "dfnbd", "plusbd", "showtimebd",
            "mojaloss", "cinehub", "dflix", "elaach", "moviefreak", "bhalobasha",
            "tajpata", "skynet", "link3", "carnival", "amberit", "dotinternet",
            "antbd", "mazebd", "timepassbd", "starplex", "alphamedia", "binodon",
            "alphabd", "bdlan"
        )
    }
}
