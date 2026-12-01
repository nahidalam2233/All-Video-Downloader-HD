package com.example.data.network

import com.example.model.DownloadOptions
import com.example.model.Quality
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * Pure-Kotlin YouTube stream extractor using YouTube InnerTube API,
 * embed/watch-page JSON, and public Piped/Invidious fallback.
 * Verifies every candidate stream URL with a tiny byte probe before returning
 * so 403/ciphered profiles are automatically skipped.
 */
class YouTubeExtractor {

    private data class ClientProfile(
        val name: String,
        val version: String,
        val userAgent: String,
        val osName: String,
        val osVersion: String,
        val androidSdkVersion: Int? = null,
        val deviceMake: String? = null,
        val deviceModel: String? = null,
        val clientId: String,
        val embedUrl: String? = null,
        val sendWebHeadersOnDownload: Boolean = false
    )

    private val profiles = listOf(
        ClientProfile(
            name = "ANDROID_VR",
            version = "1.62.27",
            userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
            osName = "Android",
            osVersion = "12L",
            androidSdkVersion = 32,
            deviceMake = "Oculus",
            deviceModel = "Quest 3",
            clientId = "28"
        ),
        ClientProfile(
            name = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
            version = "2.0",
            userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
            osName = "Linux",
            osVersion = "",
            clientId = "85",
            embedUrl = "https://www.youtube.com/",
            sendWebHeadersOnDownload = true
        ),
        ClientProfile(
            name = "IOS",
            version = "20.10.4",
            userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
            osName = "iPhone",
            osVersion = "18.3.2.22D82",
            deviceMake = "Apple",
            deviceModel = "iPhone16,2",
            clientId = "5"
        ),
        ClientProfile(
            name = "WEB_EMBEDDED_PLAYER",
            version = "1.20250310.01.00",
            userAgent = MediaExtractor.DEFAULT_BROWSER_UA,
            osName = "Android",
            osVersion = "14",
            clientId = "56",
            embedUrl = "https://www.youtube.com/",
            sendWebHeadersOnDownload = true
        ),
        ClientProfile(
            name = "ANDROID",
            version = "20.10.38",
            userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 14) gzip",
            osName = "Android",
            osVersion = "14",
            androidSdkVersion = 34,
            deviceMake = "Google",
            deviceModel = "Pixel 8",
            clientId = "3"
        )
    )

    private val pipedInstances = listOf(
        "https://pipedapi.kavin.rocks",
        "https://pipedapi.adminforge.de",
        "https://api.piped.private.coffee"
    )

    fun isYouTubeUrl(url: String): Boolean {
        val host = runCatching { URI(url).host?.lowercase() ?: "" }.getOrDefault("")
        return host == "youtu.be" ||
            host.endsWith(".youtu.be") ||
            host == "youtube.com" ||
            host.endsWith(".youtube.com") ||
            host == "youtube-nocookie.com" ||
            host.endsWith(".youtube-nocookie.com")
    }

    fun extractVideoId(url: String): String? {
        val uri = runCatching { URI(url) }.getOrNull() ?: return null
        val host = uri.host?.lowercase().orEmpty()
        val pathSegments = uri.path?.split('/')?.filter { it.isNotBlank() }.orEmpty()

        if (host == "youtu.be" || host.endsWith(".youtu.be")) {
            return pathSegments.firstOrNull()?.takeIf { it.length >= 6 }
        }

        val query = uri.rawQuery.orEmpty()
        val vParam = Regex("""(?:^|&)v=([^&]+)""").find(query)?.groupValues?.getOrNull(1)
        if (!vParam.isNullOrBlank()) return vParam

        if (pathSegments.size >= 2 && pathSegments[0] in setOf("shorts", "live", "embed", "v", "e")) {
            return pathSegments[1].takeIf { it.length >= 6 }
        }
        return null
    }

    private fun extractPlaylistId(url: String): String? {
        val query = runCatching { URI(url).rawQuery }.getOrNull().orEmpty()
        return Regex("""(?:^|&)list=([^&]+)""").find(query)?.groupValues?.getOrNull(1)
    }

    fun extract(
        client: OkHttpClient,
        url: String,
        options: DownloadOptions,
        resolveHlsFn: (OkHttpClient, String, String, DownloadOptions, String?, String?, String?, Map<String, String>) -> ExtractedMedia
    ): List<ExtractedMedia> {
        val videoId = extractVideoId(url)
        val playlistId = extractPlaylistId(url)

        if (options.playlist && playlistId != null) {
            val playlistVideoIds = fetchPlaylistVideoIds(client, playlistId, videoId)
            if (playlistVideoIds.isNotEmpty()) {
                val results = playlistVideoIds.take(15).mapNotNull { id ->
                    runCatching {
                        extractSingleVideo(client, "https://www.youtube.com/watch?v=$id", id, options, resolveHlsFn)
                    }.getOrNull()
                }
                if (results.isNotEmpty()) return results
            }
        }

        val targetId = videoId ?: error("Valid YouTube video ID not found in link")
        return listOf(extractSingleVideo(client, url, targetId, options, resolveHlsFn))
    }

    private fun extractSingleVideo(
        client: OkHttpClient,
        sourceUrl: String,
        videoId: String,
        options: DownloadOptions,
        resolveHlsFn: (OkHttpClient, String, String, DownloadOptions, String?, String?, String?, Map<String, String>) -> ExtractedMedia
    ): ExtractedMedia {
        var lastError: String? = null
        var muxedAudioFallback: ExtractedMedia? = null

        for (profile in profiles) {
            val playerJson = runCatching { callInnerTubePlayer(client, videoId, profile) }.getOrNull() ?: continue
            // Important: Native Android/iOS/VR profiles must NOT send Origin/Referer to googlevideo.com
            val downloadHeaders = if (profile.sendWebHeadersOnDownload) {
                mapOf(
                    "User-Agent" to profile.userAgent,
                    "Origin" to "https://www.youtube.com",
                    "Referer" to "https://www.youtube.com/"
                )
            } else {
                mapOf("User-Agent" to profile.userAgent)
            }

            val parsed = parsePlayerResponse(
                client = client,
                sourceUrl = sourceUrl,
                playerJson = playerJson,
                options = options,
                headers = downloadHeaders,
                allowMuxedAudioFallback = false,
                resolveHlsFn = resolveHlsFn
            )
            if (parsed.isSuccess) {
                return parsed.getOrThrow()
            } else {
                lastError = parsed.exceptionOrNull()?.message
                if (options.quality.isAudioOnly && muxedAudioFallback == null) {
                    muxedAudioFallback = parsePlayerResponse(
                        client = client,
                        sourceUrl = sourceUrl,
                        playerJson = playerJson,
                        options = options,
                        headers = downloadHeaders,
                        allowMuxedAudioFallback = true,
                        resolveHlsFn = resolveHlsFn
                    ).getOrNull()
                }
            }
        }

        // Watch page ytInitialPlayerResponse fallback
        val watchJson = runCatching { fetchWatchPagePlayerJson(client, videoId) }.getOrNull()
        if (watchJson != null) {
            val headers = mapOf(
                "User-Agent" to MediaExtractor.DEFAULT_BROWSER_UA,
                "Referer" to "https://www.youtube.com/watch?v=$videoId"
            )
            val parsed = parsePlayerResponse(
                client = client,
                sourceUrl = sourceUrl,
                playerJson = watchJson,
                options = options,
                headers = headers,
                allowMuxedAudioFallback = false,
                resolveHlsFn = resolveHlsFn
            )
            if (parsed.isSuccess) return parsed.getOrThrow()
            lastError = parsed.exceptionOrNull()?.message
            if (options.quality.isAudioOnly && muxedAudioFallback == null) {
                muxedAudioFallback = parsePlayerResponse(
                    client = client,
                    sourceUrl = sourceUrl,
                    playerJson = watchJson,
                    options = options,
                    headers = headers,
                    allowMuxedAudioFallback = true,
                    resolveHlsFn = resolveHlsFn
                ).getOrNull()
            }
        }

        // Public Piped API fallback (handles server-enforced PO-token / IP challenges)
        for (base in pipedInstances) {
            val pipedResult = runCatching {
                extractViaPiped(client, base, sourceUrl, videoId, options, resolveHlsFn)
            }
            if (pipedResult.isSuccess) return pipedResult.getOrThrow()
        }

        if (muxedAudioFallback != null) {
            return muxedAudioFallback
        }

        error(lastError ?: "YouTube video stream could not be extracted (403 / protected)")
    }

    private fun callInnerTubePlayer(
        client: OkHttpClient,
        videoId: String,
        profile: ClientProfile
    ): JSONObject {
        val clientObj = JSONObject().apply {
            put("clientName", profile.name)
            put("clientVersion", profile.version)
            if (profile.osName.isNotBlank()) put("osName", profile.osName)
            if (profile.osVersion.isNotBlank()) put("osVersion", profile.osVersion)
            put("hl", "en")
            put("gl", "US")
            profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
            profile.deviceMake?.let { put("deviceMake", it) }
            profile.deviceModel?.let { put("deviceModel", it) }
        }

        val contextObj = JSONObject().put("client", clientObj)
        if (profile.embedUrl != null) {
            contextObj.put("thirdParty", JSONObject().put("embedUrl", profile.embedUrl))
        }

        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            put("context", contextObj)
        }

        val req = Request.Builder()
            .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
            .header("Content-Type", "application/json")
            .header("User-Agent", profile.userAgent)
            .header("X-YouTube-Client-Name", profile.clientId)
            .header("X-YouTube-Client-Version", profile.version)
            .header("Origin", "https://www.youtube.com")
            .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("InnerTube HTTP ${resp.code}")
            val body = resp.body?.string() ?: error("Empty InnerTube response")
            return JSONObject(body)
        }
    }

    private fun fetchWatchPagePlayerJson(client: OkHttpClient, videoId: String): JSONObject? {
        val req = Request.Builder()
            .url("https://www.youtube.com/watch?v=$videoId&bpctr=9999999999&has_verified=1")
            .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()

        val html = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string() ?: return null
        }

        val marker = "var ytInitialPlayerResponse = "
        val idx = html.indexOf(marker)
        val start = if (idx >= 0) idx + marker.length else {
            val altMarker = "ytInitialPlayerResponse = "
            val altIdx = html.indexOf(altMarker)
            if (altIdx < 0) return null
            altIdx + altMarker.length
        }

        val jsonStr = extractBalancedJsonObject(html, start) ?: return null
        return runCatching { JSONObject(jsonStr) }.getOrNull()
    }

    private fun fetchPlaylistVideoIds(
        client: OkHttpClient,
        playlistId: String,
        fallbackVideoId: String?
    ): List<String> {
        val url = "https://www.youtube.com/playlist?list=$playlistId"
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
            .build()
        val html = runCatching {
            client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
        }.getOrDefault("")

        val ids = linkedSetOf<String>()
        Regex(""""playlistVideoRenderer"\s*:\s*\{"videoId"\s*:\s*"([a-zA-Z0-9_-]{11})"""").findAll(html).forEach {
            ids.add(it.groupValues[1])
        }
        if (ids.isEmpty() && fallbackVideoId != null) {
            ids.add(fallbackVideoId)
        }
        return ids.toList()
    }

    private data class FormatItem(
        val url: String,
        val mimeType: String,
        val height: Int,
        val bitrate: Long,
        val contentLength: Long,
        val hasAudio: Boolean,
        val hasVideo: Boolean
    )

    private data class StreamProbe(
        val readable: Boolean,
        val supportsRanges: Boolean
    )

    private fun parsePlayerResponse(
        client: OkHttpClient,
        sourceUrl: String,
        playerJson: JSONObject,
        options: DownloadOptions,
        headers: Map<String, String>,
        allowMuxedAudioFallback: Boolean = false,
        resolveHlsFn: (OkHttpClient, String, String, DownloadOptions, String?, String?, String?, Map<String, String>) -> ExtractedMedia
    ): Result<ExtractedMedia> = runCatching {
        val statusObj = playerJson.optJSONObject("playabilityStatus")
        val status = statusObj?.optString("status").orEmpty()
        val streamingData = playerJson.optJSONObject("streamingData")
            ?: error(statusObj?.optString("reason")?.ifBlank { null } ?: "Playability status: $status")

        val videoDetails = playerJson.optJSONObject("videoDetails")
        val rawTitle = videoDetails?.optString("title")?.takeIf { it.isNotBlank() }
            ?: "youtube_video"
        val cleanStem = sanitizeFileStem(rawTitle)

        val thumbUrl = if (options.embedThumb) {
            val thumbs = videoDetails?.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            thumbs?.let { arr ->
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                    .maxByOrNull { it.optInt("width", 0) }
                    ?.optString("url")
            }
        } else null

        val subtitleUrl = if (options.subtitles) {
            val tracks = playerJson.optJSONObject("captions")
                ?.optJSONObject("playerCaptionsTracklistRenderer")
                ?.optJSONArray("captionTracks")
            tracks?.let { arr ->
                val list = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
                val preferred = list.firstOrNull { it.optString("languageCode").startsWith("en") }
                    ?: list.firstOrNull { it.optString("languageCode").startsWith("bn") }
                    ?: list.firstOrNull()
                preferred?.optString("baseUrl")?.takeIf { it.isNotBlank() }?.let { "$it&fmt=vtt" }
            }
        } else null

        val muxedFormats = parseFormatArray(streamingData.optJSONArray("formats"), defaultHasAudio = true)
        val adaptiveFormats = parseFormatArray(streamingData.optJSONArray("adaptiveFormats"), defaultHasAudio = false)
        val hlsManifestUrl = streamingData.optString("hlsManifestUrl").takeIf { it.isNotBlank() }

        // Audio-only selection (MP3 chip -> real M4A/WebM audio-only stream; never save raw MP4 video)
        if (options.quality.isAudioOnly) {
            val pureAudioCandidates = buildList {
                addAll(
                    adaptiveFormats
                        .filter { !it.hasVideo && it.hasAudio && it.mimeType.startsWith("audio/mp4") }
                        .sortedByDescending { it.bitrate }
                )
                addAll(
                    adaptiveFormats
                        .filter { !it.hasVideo && it.hasAudio && it.mimeType.startsWith("audio/webm") }
                        .sortedByDescending { it.bitrate }
                )
            }

            for (chosenAudio in pureAudioCandidates) {
                val probe = probeStreamReadable(client, chosenAudio.url, headers)
                if (!probe.readable) continue

                val ext = when {
                    chosenAudio.mimeType.contains("audio/mp4") -> "m4a"
                    chosenAudio.mimeType.contains("audio/webm") -> "webm"
                    chosenAudio.mimeType.contains("audio/mpeg") -> "mp3"
                    else -> "m4a"
                }
                val cleanMime = chosenAudio.mimeType.substringBefore(';').trim().ifBlank { "audio/mp4" }
                return@runCatching ExtractedMedia(
                    sourceUrl = sourceUrl,
                    mediaUrl = chosenAudio.url,
                    title = "$cleanStem.$ext",
                    mimeType = cleanMime,
                    totalBytes = chosenAudio.contentLength,
                    acceptRanges = probe.supportsRanges,
                    thumbnailUrl = thumbUrl,
                    subtitleUrl = subtitleUrl,
                    headers = headers
                )
            }

            if (allowMuxedAudioFallback) {
                for (muxed in muxedFormats.sortedBy { it.bitrate }) {
                    val probe = probeStreamReadable(client, muxed.url, headers)
                    if (!probe.readable) continue
                    return@runCatching ExtractedMedia(
                        sourceUrl = sourceUrl,
                        mediaUrl = muxed.url,
                        title = "$cleanStem.m4a",
                        mimeType = "audio/mp4",
                        totalBytes = muxed.contentLength,
                        acceptRanges = probe.supportsRanges,
                        thumbnailUrl = thumbUrl,
                        subtitleUrl = subtitleUrl,
                        headers = headers,
                        extractAudioOnly = true
                    )
                }
            }

            error("No direct audio-only stream readable on this profile")
        }

        // Video selection
        val targetH = options.quality.targetHeight
        val adaptiveMp4Videos = adaptiveFormats.filter {
            it.hasVideo && !it.hasAudio && it.mimeType.startsWith("video/mp4")
        }
        val avcVideos = adaptiveMp4Videos.filter { it.mimeType.contains("avc1", ignoreCase = true) }
            .ifEmpty { adaptiveMp4Videos }

        val chosenAdaptiveVideo = if (avcVideos.isNotEmpty()) {
            val notExceeding = avcVideos.filter { it.height <= targetH }
            if (options.quality == Quality.BEST) {
                avcVideos.maxByOrNull { it.height * 1_000_000L + it.bitrate }
            } else {
                notExceeding.maxByOrNull { it.height * 1_000_000L + it.bitrate }
                    ?: avcVideos.minByOrNull { kotlin.math.abs(it.height - targetH) }
            }
        } else null

        val matchingAudio = adaptiveFormats
            .filter { !it.hasVideo && it.hasAudio && it.mimeType.startsWith("audio/mp4") }
            .maxByOrNull { it.bitrate }

        val bestMuxed = if (muxedFormats.isNotEmpty()) {
            val notExceeding = muxedFormats.filter { it.height <= targetH }
            if (options.quality == Quality.BEST) {
                muxedFormats.maxByOrNull { it.height * 1_000_000L + it.bitrate }
            } else {
                notExceeding.maxByOrNull { it.height * 1_000_000L + it.bitrate }
                    ?: muxedFormats.minByOrNull { kotlin.math.abs(it.height - targetH) }
            }
        } else null

        if (chosenAdaptiveVideo != null && matchingAudio != null &&
            (bestMuxed == null || chosenAdaptiveVideo.height > bestMuxed.height || options.quality != Quality.MP4)
        ) {
            val vProbe = probeStreamReadable(client, chosenAdaptiveVideo.url, headers)
            val aProbe = if (vProbe.readable) probeStreamReadable(client, matchingAudio.url, headers) else StreamProbe(false, false)
            if (vProbe.readable && aProbe.readable) {
                val combinedLen = if (chosenAdaptiveVideo.contentLength > 0L && matchingAudio.contentLength > 0L) {
                    chosenAdaptiveVideo.contentLength + matchingAudio.contentLength
                } else -1L
                return@runCatching ExtractedMedia(
                    sourceUrl = sourceUrl,
                    mediaUrl = chosenAdaptiveVideo.url,
                    title = "$cleanStem.mp4",
                    mimeType = "video/mp4",
                    totalBytes = combinedLen,
                    acceptRanges = vProbe.supportsRanges && aProbe.supportsRanges,
                    thumbnailUrl = thumbUrl,
                    subtitleUrl = subtitleUrl,
                    secondaryAudioUrl = matchingAudio.url,
                    secondaryAudioBytes = matchingAudio.contentLength,
                    headers = headers
                )
            }
        }

        if (bestMuxed != null) {
            val probe = probeStreamReadable(client, bestMuxed.url, headers)
            if (probe.readable) {
                return@runCatching ExtractedMedia(
                    sourceUrl = sourceUrl,
                    mediaUrl = bestMuxed.url,
                    title = "$cleanStem.mp4",
                    mimeType = bestMuxed.mimeType.substringBefore(';').trim().ifBlank { "video/mp4" },
                    totalBytes = bestMuxed.contentLength,
                    acceptRanges = probe.supportsRanges,
                    thumbnailUrl = thumbUrl,
                    subtitleUrl = subtitleUrl,
                    headers = headers
                )
            }
        }

        if (hlsManifestUrl != null) {
            val hlsMedia = runCatching {
                resolveHlsFn(client, sourceUrl, hlsManifestUrl, options, "$cleanStem.ts", thumbUrl, subtitleUrl, headers)
            }.getOrNull()
            if (hlsMedia != null && hlsMedia.hlsSegments.isNotEmpty()) {
                val segProbe = probeStreamReadable(client, hlsMedia.hlsSegments.first(), headers)
                if (segProbe.readable) return@runCatching hlsMedia
            }
        }

        error("No readable non-403 video stream on this profile")
    }

    private fun extractViaPiped(
        client: OkHttpClient,
        baseUrl: String,
        sourceUrl: String,
        videoId: String,
        options: DownloadOptions,
        resolveHlsFn: (OkHttpClient, String, String, DownloadOptions, String?, String?, String?, Map<String, String>) -> ExtractedMedia
    ): ExtractedMedia {
        val req = Request.Builder()
            .url("$baseUrl/streams/$videoId")
            .header("User-Agent", MediaExtractor.DEFAULT_BROWSER_UA)
            .build()
        val json = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) error("Piped HTTP ${resp.code}")
            JSONObject(resp.body?.string() ?: error("Empty Piped body"))
        }
        val cleanStem = sanitizeFileStem(json.optString("title").ifBlank { "youtube_$videoId" })
        val thumbUrl = if (options.embedThumb) json.optString("thumbnailUrl").takeIf { it.isNotBlank() } else null
        val headers = mapOf("User-Agent" to MediaExtractor.DEFAULT_BROWSER_UA)

        if (options.quality.isAudioOnly) {
            val audioArr = json.optJSONArray("audioStreams") ?: JSONArray()
            val items = (0 until audioArr.length()).mapNotNull { audioArr.optJSONObject(it) }
                .sortedByDescending { it.optLong("bitrate", 0L) }
            val preferred = items.firstOrNull { it.optString("mimeType").contains("mp4", true) }
                ?: items.firstOrNull()
                ?: error("No Piped audio streams")
            val audioUrl = preferred.optString("url")
            val probe = probeStreamReadable(client, audioUrl, headers)
            if (!probe.readable) error("Piped audio stream unreadable")
            val mime = preferred.optString("mimeType").substringBefore(';').trim().ifBlank { "audio/mp4" }
            val ext = if (mime.contains("webm")) "webm" else "m4a"
            return ExtractedMedia(
                sourceUrl = sourceUrl,
                mediaUrl = audioUrl,
                title = "$cleanStem.$ext",
                mimeType = mime,
                totalBytes = preferred.optLong("contentLength", -1L),
                acceptRanges = probe.supportsRanges,
                thumbnailUrl = thumbUrl,
                headers = headers
            )
        }

        val videoArr = json.optJSONArray("videoStreams") ?: JSONArray()
        val videos = (0 until videoArr.length()).mapNotNull { videoArr.optJSONObject(it) }
        val muxed = videos.filter { !it.optBoolean("videoOnly", true) && it.optString("url").isNotBlank() }
        val adaptiveMp4 = videos.filter {
            it.optBoolean("videoOnly", true) &&
                it.optString("mimeType").contains("video/mp4", true) &&
                it.optString("url").isNotBlank()
        }

        val targetH = options.quality.targetHeight
        val chosenVideo = adaptiveMp4
            .filter { parseHeight(it.optString("quality")) <= targetH }
            .maxByOrNull { parseHeight(it.optString("quality")) }
            ?: adaptiveMp4.minByOrNull { kotlin.math.abs(parseHeight(it.optString("quality")) - targetH) }

        val audioArr = json.optJSONArray("audioStreams") ?: JSONArray()
        val bestAudio = (0 until audioArr.length()).mapNotNull { audioArr.optJSONObject(it) }
            .filter { it.optString("mimeType").contains("mp4", true) && it.optString("url").isNotBlank() }
            .maxByOrNull { it.optLong("bitrate", 0L) }

        if (chosenVideo != null && bestAudio != null) {
            val vUrl = chosenVideo.optString("url")
            val aUrl = bestAudio.optString("url")
            val vProbe = probeStreamReadable(client, vUrl, headers)
            val aProbe = if (vProbe.readable) probeStreamReadable(client, aUrl, headers) else StreamProbe(false, false)
            if (vProbe.readable && aProbe.readable) {
                val vLen = chosenVideo.optLong("contentLength", -1L)
                val aLen = bestAudio.optLong("contentLength", -1L)
                return ExtractedMedia(
                    sourceUrl = sourceUrl,
                    mediaUrl = vUrl,
                    title = "$cleanStem.mp4",
                    mimeType = "video/mp4",
                    totalBytes = if (vLen > 0 && aLen > 0) vLen + aLen else -1L,
                    acceptRanges = vProbe.supportsRanges && aProbe.supportsRanges,
                    thumbnailUrl = thumbUrl,
                    secondaryAudioUrl = aUrl,
                    secondaryAudioBytes = aLen,
                    headers = headers
                )
            }
        }

        val bestMuxed = muxed.maxByOrNull { parseHeight(it.optString("quality")) }
        if (bestMuxed != null) {
            val mUrl = bestMuxed.optString("url")
            val probe = probeStreamReadable(client, mUrl, headers)
            if (probe.readable) {
                return ExtractedMedia(
                    sourceUrl = sourceUrl,
                    mediaUrl = mUrl,
                    title = "$cleanStem.mp4",
                    mimeType = "video/mp4",
                    totalBytes = bestMuxed.optLong("contentLength", -1L),
                    acceptRanges = probe.supportsRanges,
                    thumbnailUrl = thumbUrl,
                    headers = headers
                )
            }
        }

        val hls = json.optString("hls")
        if (hls.isNotBlank()) {
            return resolveHlsFn(client, sourceUrl, hls, options, "$cleanStem.ts", thumbUrl, null, headers)
        }

        error("No readable Piped stream")
    }

    private fun probeStreamReadable(
        client: OkHttpClient,
        url: String,
        headers: Map<String, String>
    ): StreamProbe {
        val isGoogleVideo = url.contains("googlevideo.com", ignoreCase = true)

        if (!isGoogleVideo) {
            val rangeReq = Request.Builder()
                .url(url)
                .get()
                .header("Range", "bytes=0-1023")
            headers.forEach { (k, v) -> rangeReq.header(k, v) }
            val rangeOk = runCatching {
                client.newCall(rangeReq.build()).execute().use { resp ->
                    val ct = resp.header("Content-Type").orEmpty().lowercase()
                    (resp.code == 206 || resp.isSuccessful) && !ct.startsWith("text/html")
                }
            }.getOrDefault(false)
            if (rangeOk) return StreamProbe(readable = true, supportsRanges = true)
        }

        // Plain GET without Range header (matches singleStream download for googlevideo.com)
        val plainReq = Request.Builder().url(url).get()
        headers.forEach { (k, v) -> plainReq.header(k, v) }
        val plainOk = runCatching {
            client.newCall(plainReq.build()).execute().use { resp ->
                val ct = resp.header("Content-Type").orEmpty().lowercase()
                resp.isSuccessful && !ct.startsWith("text/html")
            }
        }.getOrDefault(false)
        return StreamProbe(readable = plainOk, supportsRanges = false)
    }

    private fun parseHeight(label: String): Int {
        return Regex("""(\d{3,4})p""").find(label)?.groupValues?.getOrNull(1)?.toIntOrNull() ?: 360
    }

    private fun parseFormatArray(array: JSONArray?, defaultHasAudio: Boolean): List<FormatItem> {
        if (array == null) return emptyList()
        val list = mutableListOf<FormatItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val url = obj.optString("url")
            if (url.isBlank()) continue
            val mime = obj.optString("mimeType")
            val height = obj.optInt("height", 0)
            val bitrate = obj.optLong("bitrate", 0L)
            val len = obj.optString("contentLength").toLongOrNull() ?: obj.optLong("contentLength", -1L)
            val isAudio = mime.startsWith("audio/") || defaultHasAudio || obj.has("audioQuality")
            val isVideo = mime.startsWith("video/") || height > 0
            list.add(
                FormatItem(
                    url = url,
                    mimeType = mime,
                    height = height,
                    bitrate = bitrate,
                    contentLength = len,
                    hasAudio = isAudio,
                    hasVideo = isVideo
                )
            )
        }
        return list
    }

    private fun extractBalancedJsonObject(text: String, startIdx: Int): String? {
        if (startIdx >= text.length) return null
        val openIdx = text.indexOf('{', startIdx)
        if (openIdx < 0) return null
        var depth = 0
        var inString = false
        var escaped = false
        for (i in openIdx until text.length) {
            val ch = text[i]
            if (escaped) {
                escaped = false
                continue
            }
            if (ch == '\\' && inString) {
                escaped = true
                continue
            }
            if (ch == '"') {
                inString = !inString
                continue
            }
            if (!inString) {
                if (ch == '{') depth++
                else if (ch == '}') {
                    depth--
                    if (depth == 0) return text.substring(openIdx, i + 1)
                }
            }
        }
        return null
    }

    private fun sanitizeFileStem(raw: String): String {
        val cleaned = raw.replace(Regex("""[\\/:*?"<>|\r\n]+"""), "_").trim()
        return cleaned.take(90).ifBlank { "youtube_${System.currentTimeMillis() % 100000}" }
    }
}
