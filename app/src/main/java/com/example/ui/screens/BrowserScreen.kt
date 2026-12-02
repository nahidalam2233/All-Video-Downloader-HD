package com.example.ui.screens

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Build
import android.view.View
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayCircle
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.data.network.MediaExtractor
import com.example.data.network.YouTubeExtractor
import com.example.model.DownloadOptions
import com.example.model.Quality
import java.net.URLEncoder

data class QuickBookmark(
    val title: String,
    val subtitle: String,
    val url: String,
    val icon: ImageVector,
    val prefillOnly: Boolean = false
)

data class DetectedBrowserMedia(
    val url: String,
    val label: String,
    val isPageExtractor: Boolean = false
)

private val QUICK_BOOKMARKS = listOf(
    QuickBookmark("YouTube", "Videos, Shorts & Music", "https://m.youtube.com", Icons.Default.PlayCircle),
    QuickBookmark("Dailymotion", "HD Videos & Channels", "https://www.dailymotion.com", Icons.Default.Movie),
    QuickBookmark("Archive Video", "Public Domain Movies", "https://archive.org/details/movies", Icons.Default.Public),
    QuickBookmark("Google Search", "Find any media link", "https://www.google.com", Icons.Default.Search),
    QuickBookmark("CircleFTP (BDIX)", "ISP Peering Portal", "http://circleftp.net", Icons.Default.Lan),
    QuickBookmark("DhakaFlix (BDIX)", "ISP Movie Server", "http://172.16.50.4", Icons.Default.Lan),
    QuickBookmark("SamOnline (BDIX)", "ISP Media Portal", "http://172.16.50.7", Icons.Default.Lan),
    QuickBookmark("ICC FTP (BDIX)", "ISP FTP Server", "http://10.16.100.244", Icons.Default.Lan),
    QuickBookmark("Discovery FTP", "BDIX Media Hub", "http://discoveryftp.net", Icons.Default.Lan),
    QuickBookmark("Nagordola (BDIX)", "BDIX Streaming", "http://nagordola.com.bd", Icons.Default.Lan),
    QuickBookmark("RoarZone (BDIX)", "BDIX Media Server", "http://roarzone.info", Icons.Default.Lan),
    QuickBookmark("Custom BDIX IP", "Enter local FTP/HTTP IP", "http://172.16.", Icons.Default.Lan, prefillOnly = true)
)

@SuppressLint("SetJavaScriptEnabled")
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    currentUrl: String,
    options: DownloadOptions,
    onUrlChange: (String) -> Unit,
    onSelectQuality: (Quality) -> Unit,
    onInterceptDownload: (
        url: String,
        suggestedTitle: String?,
        referer: String?,
        userAgent: String?,
        cookie: String?
    ) -> Unit,
    onExtractPageMedia: (pageUrl: String) -> Unit,
    modifier: Modifier = Modifier
) {
    val focusManager = LocalFocusManager.current
    var addressInput by remember(currentUrl) { mutableStateOf(currentUrl) }
    var activePageUrl by remember { mutableStateOf(currentUrl) }
    var pageTitle by remember { mutableStateOf("") }
    var pageProgress by remember { mutableIntStateOf(0) }
    var isLoading by remember { mutableStateOf(false) }
    var canGoBack by remember { mutableStateOf(false) }
    var canGoForward by remember { mutableStateOf(false) }
    var showMediaSheet by remember { mutableStateOf(false) }
    var webViewError by remember { mutableStateOf<String?>(null) }
    var forceSoftwareLayer by remember { mutableStateOf(false) }
    var webViewGeneration by remember { mutableIntStateOf(0) }

    val detectedStreams = remember { mutableStateListOf<DetectedBrowserMedia>() }
    val ytExtractor = remember { YouTubeExtractor() }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val navigateTo: (String) -> Unit = { raw ->
        val target = resolveBrowserInput(raw)
        if (target.isNotBlank()) {
            focusManager.clearFocus()
            webViewError = null
            addressInput = target
            activePageUrl = target
            onUrlChange(target)
            detectedStreams.clear()
            webViewRef?.loadUrl(target)
        }
    }

    val directFileRegex = remember {
        Regex(
            """\.(mp4|mkv|webm|mov|avi|mp3|m4a|aac|flac|ogg|m3u8|zip|rar|7z|pdf)(\?.*)?$""",
            RegexOption.IGNORE_CASE
        )
    }

    val isVideoPage = remember(activePageUrl) {
        ytExtractor.isYouTubeUrl(activePageUrl) && ytExtractor.extractVideoId(activePageUrl) != null
    }

    val recordDetectedUrl: (String, String) -> Unit = { mediaUrl, label ->
        if (mediaUrl.startsWith("http", true) &&
            !mediaUrl.contains("googlevideo.com", true) &&
            detectedStreams.none { it.url == mediaUrl }
        ) {
            if (detectedStreams.size < 20) {
                detectedStreams.add(DetectedBrowserMedia(url = mediaUrl, label = label))
            }
        }
    }

    BackHandler(enabled = activePageUrl.isNotBlank()) {
        val wv = webViewRef
        if (wv != null && wv.canGoBack()) {
            wv.goBack()
        } else {
            activePageUrl = ""
            addressInput = ""
            onUrlChange("")
            detectedStreams.clear()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
            webViewRef = null
        }
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Browser Navigation + URL Bar
            Surface(
                tonalElevation = 2.dp,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        IconButton(
                            onClick = { webViewRef?.goBack() },
                            enabled = canGoBack && activePageUrl.isNotBlank(),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("browser_back_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back")
                        }

                        IconButton(
                            onClick = { webViewRef?.goForward() },
                            enabled = canGoForward && activePageUrl.isNotBlank(),
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("browser_forward_button")
                        ) {
                            Icon(Icons.AutoMirrored.Filled.ArrowForward, contentDescription = "Forward")
                        }

                        OutlinedTextField(
                            value = addressInput,
                            onValueChange = { addressInput = it },
                            placeholder = { Text("URL / search / BDIX IP", maxLines = 1) },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                            keyboardActions = KeyboardActions(onGo = { navigateTo(addressInput) }),
                            trailingIcon = {
                                if (activePageUrl.isNotBlank() && addressInput == activePageUrl) {
                                    IconButton(
                                        onClick = {
                                            if (isLoading) webViewRef?.stopLoading() else webViewRef?.reload()
                                        },
                                        modifier = Modifier.testTag("browser_reload_button")
                                    ) {
                                        Icon(
                                            imageVector = if (isLoading) Icons.Default.Close else Icons.Default.Refresh,
                                            contentDescription = if (isLoading) "Stop" else "Reload"
                                        )
                                    }
                                } else if (addressInput.isNotBlank()) {
                                    IconButton(
                                        onClick = { addressInput = "" },
                                        modifier = Modifier.testTag("browser_clear_url_button")
                                    ) {
                                        Icon(Icons.Default.Close, contentDescription = "Clear URL")
                                    }
                                }
                            },
                            modifier = Modifier
                                .weight(1f)
                                .testTag("browser_address_bar")
                        )

                        IconButton(
                            onClick = {
                                webViewError = null
                                activePageUrl = ""
                                addressInput = ""
                                onUrlChange("")
                                detectedStreams.clear()
                            },
                            modifier = Modifier
                                .size(48.dp)
                                .testTag("browser_home_button")
                        ) {
                            Icon(Icons.Default.Home, contentDescription = "Browser Home")
                        }
                    }

                    if (isLoading && pageProgress in 1..99) {
                        LinearProgressIndicator(
                            progress = { pageProgress / 100f },
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }

            if (activePageUrl.isBlank()) {
                // Speed Dial Bookmarks Screen
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(minSize = 156.dp),
                    contentPadding = PaddingValues(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier.fillMaxSize()
                ) {
                    items(QUICK_BOOKMARKS) { bm ->
                        Card(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    if (bm.prefillOnly) {
                                        addressInput = bm.url
                                    } else {
                                        navigateTo(bm.url)
                                    }
                                }
                                .testTag("bookmark_${bm.title}"),
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.65f)
                            )
                        ) {
                            Column(
                                modifier = Modifier.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Icon(
                                    imageVector = bm.icon,
                                    contentDescription = bm.title,
                                    tint = MaterialTheme.colorScheme.primary
                                )
                                Text(bm.title, style = MaterialTheme.typography.titleSmall)
                                Text(
                                    bm.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            } else if (webViewError != null) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(24.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = webViewError ?: "WebView unavailable",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(
                            onClick = {
                                webViewError = null
                                forceSoftwareLayer = true
                                webViewGeneration++
                            }
                        ) {
                            Text("Retry in Compatibility Mode")
                        }
                    }
                }
            } else {
                // Live WebView Browser with DownloadListener + Media Sniffer
                androidx.compose.runtime.key(webViewGeneration) {
                    AndroidView(
                        factory = { ctx ->
                            try {
                                WebView(ctx).apply {
                                    if (forceSoftwareLayer) {
                                        setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                    }
                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.useWideViewPort = true
                                    settings.loadWithOverviewMode = true
                                    settings.builtInZoomControls = true
                                    settings.displayZoomControls = false
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.mediaPlaybackRequiresUserGesture = false
                                    settings.mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                    settings.userAgentString = MediaExtractor.DEFAULT_BROWSER_UA
                                    CookieManager.getInstance().setAcceptCookie(true)
                                    CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)

                                    setDownloadListener { dlUrl, userAgent, contentDisposition, mimeType, _ ->
                                        val guessedName = URLUtil.guessFileName(dlUrl, contentDisposition, mimeType)
                                        val cookie = runCatching { CookieManager.getInstance().getCookie(dlUrl) }.getOrNull()
                                        onInterceptDownload(
                                            dlUrl,
                                            guessedName,
                                            this.url ?: activePageUrl,
                                            userAgent ?: settings.userAgentString,
                                            cookie
                                        )
                                    }

                                    webChromeClient = object : WebChromeClient() {
                                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                                            pageProgress = newProgress
                                        }

                                        override fun onReceivedTitle(view: WebView?, title: String?) {
                                            if (!title.isNullOrBlank()) pageTitle = title
                                        }
                                    }

                                    webViewClient = object : WebViewClient() {
                                        override fun onRenderProcessGone(
                                            view: WebView?,
                                            detail: RenderProcessGoneDetail?
                                        ): Boolean {
                                            isLoading = false
                                            if (!forceSoftwareLayer) {
                                                forceSoftwareLayer = true
                                                webViewGeneration++
                                            } else {
                                                webViewError = "Browser renderer stopped. Tap Retry or paste the link in Downloader."
                                            }
                                            return true
                                        }

                                        override fun shouldOverrideUrlLoading(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): Boolean {
                                            val reqUrl = request?.url?.toString() ?: return false
                                            if (!reqUrl.startsWith("http://", true) && !reqUrl.startsWith("https://", true)) {
                                                return true // Block unsafe custom schemes inside WebView
                                            }
                                            if (directFileRegex.containsMatchIn(reqUrl) && !reqUrl.contains(".m3u8", true)) {
                                                val cookie = runCatching { CookieManager.getInstance().getCookie(reqUrl) }.getOrNull()
                                                onInterceptDownload(
                                                    reqUrl,
                                                    null,
                                                    view?.url ?: activePageUrl,
                                                    view?.settings?.userAgentString,
                                                    cookie
                                                )
                                                return true
                                            }
                                            return false
                                        }

                                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                                            isLoading = true
                                            if (!url.isNullOrBlank()) {
                                                activePageUrl = url
                                                addressInput = url
                                                onUrlChange(url)
                                                detectedStreams.clear()
                                            }
                                            canGoBack = view?.canGoBack() == true
                                            canGoForward = view?.canGoForward() == true
                                        }

                                        override fun doUpdateVisitedHistory(view: WebView?, url: String?, isReload: Boolean) {
                                            super.doUpdateVisitedHistory(view, url, isReload)
                                            if (!url.isNullOrBlank() && url != activePageUrl) {
                                                activePageUrl = url
                                                addressInput = url
                                                onUrlChange(url)
                                                detectedStreams.clear()
                                            }
                                            canGoBack = view?.canGoBack() == true
                                            canGoForward = view?.canGoForward() == true
                                        }

                                        override fun onReceivedError(
                                            view: WebView?,
                                            request: WebResourceRequest?,
                                            error: android.webkit.WebResourceError?
                                        ) {
                                            super.onReceivedError(view, request, error)
                                            val failingUrl = request?.url?.toString() ?: return
                                            if (request.isForMainFrame && failingUrl.startsWith("https://", true)) {
                                                val fallback = "http://" + failingUrl.removePrefix("https://").removePrefix("HTTPS://")
                                                val isLocalOrBdix = Regex("""^https?://(10\.|172\.(1[6-9]|2\d|3[01])\.|192\.168\.|103\.|.*(bdix|ftp|circle|dhakaflix|sam|icc|nagordola|discovery|roarzone))""", RegexOption.IGNORE_CASE)
                                                    .containsMatchIn(failingUrl)
                                                if (isLocalOrBdix) {
                                                    view?.post { view.loadUrl(fallback) }
                                                }
                                            }
                                        }

                                        override fun shouldInterceptRequest(
                                            view: WebView?,
                                            request: WebResourceRequest?
                                        ): android.webkit.WebResourceResponse? {
                                            val reqUrl = request?.url?.toString()
                                            if (!reqUrl.isNullOrBlank() && directFileRegex.containsMatchIn(reqUrl)) {
                                                val fileLabel = reqUrl.substringAfterLast('/').substringBefore('?')
                                                    .ifBlank { "Detected Media Stream" }
                                                view?.post { recordDetectedUrl(reqUrl, fileLabel) }
                                            }
                                            return super.shouldInterceptRequest(view, request)
                                        }

                                        override fun onPageFinished(view: WebView?, url: String?) {
                                            isLoading = false
                                            canGoBack = view?.canGoBack() == true
                                            canGoForward = view?.canGoForward() == true

                                            // Lightweight DOM scan for <video>, <source>, <audio> tags
                                            view?.evaluateJavascript(
                                                """
                                                (function(){
                                                    var out = [];
                                                    document.querySelectorAll('video, source, audio').forEach(function(el){
                                                        if(el.src && el.src.startsWith('http')) out.push(el.src);
                                                    });
                                                    return JSON.stringify(out.slice(0, 10));
                                                })();
                                                """.trimIndent()
                                            ) { rawJson ->
                                                runCatching {
                                                    val arr = org.json.JSONArray(rawJson)
                                                    for (i in 0 until arr.length()) {
                                                        val u = arr.optString(i)
                                                        if (u.startsWith("http")) {
                                                            val lbl = u.substringAfterLast('/').substringBefore('?')
                                                                .ifBlank { "HTML5 Stream" }
                                                            recordDetectedUrl(u, lbl)
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    webViewRef = this
                                    if (activePageUrl.isNotBlank()) {
                                        loadUrl(activePageUrl)
                                    }
                                }
                            } catch (t: Throwable) {
                                webViewError = t.message ?: "System WebView is unavailable on this device."
                                FrameLayout(ctx)
                            }
                        },
                        modifier = Modifier.fillMaxSize()
                    )
                }
            }
        }

        // Floating Download Action Button whenever on an active web page
        if (activePageUrl.isNotBlank()) {
            val detectedCount = detectedStreams.size + if (isVideoPage) 1 else 0
            ExtendedFloatingActionButton(
                onClick = { showMediaSheet = true },
                icon = { Icon(Icons.Default.Download, contentDescription = null) },
                text = {
                    Text(
                        if (detectedCount > 0) "Download ($detectedCount)" else "Grab Media"
                    )
                },
                containerColor = if (detectedCount > 0) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.secondaryContainer
                },
                contentColor = if (detectedCount > 0) {
                    MaterialTheme.colorScheme.onPrimary
                } else {
                    MaterialTheme.colorScheme.onSecondaryContainer
                },
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(16.dp)
                    .testTag("browser_download_fab")
            )
        }
    }

    if (showMediaSheet) {
        ModalBottomSheet(onDismissRequest = { showMediaSheet = false }) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp)
                    .padding(bottom = 24.dp)
                    .navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text(
                    text = pageTitle.ifBlank { "Download from Browser" },
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                // Quality Selector inside Browser Sheet
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Quality.entries.forEach { q ->
                        FilterChip(
                            selected = options.quality == q,
                            onClick = { onSelectQuality(q) },
                            label = { Text(q.label) }
                        )
                    }
                }

                Button(
                    onClick = {
                        showMediaSheet = false
                        onExtractPageMedia(activePageUrl)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("browser_download_current_page")
                ) {
                    Icon(
                        imageVector = if (options.quality.isAudioOnly) Icons.Default.MusicNote else Icons.Default.Download,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Download This Page (${options.quality.label})")
                }

                if (detectedStreams.isNotEmpty()) {
                    HorizontalDivider()
                    Text(
                        text = "Detected Streams (${detectedStreams.size})",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(detectedStreams) { item ->
                            Surface(
                                shape = MaterialTheme.shapes.medium,
                                color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable {
                                        showMediaSheet = false
                                        val cookie = runCatching {
                                            CookieManager.getInstance().getCookie(item.url)
                                        }.getOrNull()
                                        onInterceptDownload(
                                            item.url,
                                            item.label,
                                            activePageUrl,
                                            webViewRef?.settings?.userAgentString,
                                            cookie
                                        )
                                    }
                            ) {
                                Row(
                                    modifier = Modifier.padding(12.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = item.label,
                                            style = MaterialTheme.typography.bodyMedium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = item.url,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Icon(
                                        imageVector = Icons.Default.Download,
                                        contentDescription = "Download stream",
                                        tint = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun resolveBrowserInput(raw: String): String {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return ""
    return when {
        trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true) -> trimmed
        Regex("""^\d{1,3}(\.\d{1,3}){3}(:\d+)?(/.*)?$""").matches(trimmed) -> "http://$trimmed"
        Regex("""^[a-zA-Z0-9.-]+\.[a-zA-Z]{2,}(/.*)?$""").matches(trimmed) -> "https://$trimmed"
        else -> "https://www.google.com/search?q=${URLEncoder.encode(trimmed, "UTF-8")}"
    }
}
