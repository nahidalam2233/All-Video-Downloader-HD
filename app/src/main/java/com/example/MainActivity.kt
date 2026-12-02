package com.example

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material.icons.outlined.Download
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Surface
import androidx.compose.material3.TextButton
import androidx.compose.ui.text.style.TextOverflow
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.update.UpdateCheckState
import com.example.service.UpdateNotificationHelper
import com.example.ui.components.InAppMediaPlayerDialog
import com.example.ui.components.InAppUpdateDialog
import com.example.ui.components.NetworkSettingsSheet
import com.example.ui.screens.BrowserScreen
import com.example.ui.screens.DownloaderScreen
import com.example.ui.screens.LibraryScreen
import com.example.ui.theme.AllVideoDownloaderTheme
import com.example.ui.viewmodel.AppDestination
import com.example.ui.viewmodel.MainViewModel

private data class PendingBrowserDownload(
    val url: String,
    val suggestedTitle: String?,
    val referer: String?,
    val userAgent: String?,
    val cookie: String?
)

class MainActivity : ComponentActivity() {
    private val vm: MainViewModel by viewModels()
    private val sharedTextState = mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleIncomingIntent(intent)

        setContent {
            AllVideoDownloaderTheme {
                AllVideoDownloaderApp(
                    vm = vm,
                    sharedText = sharedTextState.value,
                    onConsumeSharedText = { sharedTextState.value = null }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(UpdateNotificationHelper.EXTRA_OPEN_UPDATE_DIALOG, false) == true) {
            vm.openUpdateDialog()
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!shared.isNullOrBlank()) {
                sharedTextState.value = shared
                vm.selectDestination(AppDestination.DOWNLOADER)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AllVideoDownloaderApp(
    vm: MainViewModel,
    sharedText: String?,
    onConsumeSharedText: () -> Unit
) {
    val tasks by vm.tasks.collectAsStateWithLifecycle()
    val completedTasks by vm.completedTasks.collectAsStateWithLifecycle()
    val options by vm.options.collectAsStateWithLifecycle()
    val bdix by vm.bdix.collectAsStateWithLifecycle()
    val merge by vm.merge.collectAsStateWithLifecycle()
    val mergeThreads by vm.mergeThreads.collectAsStateWithLifecycle()
    val speedLimitMb by vm.speedLimitMb.collectAsStateWithLifecycle()
    val networkSummary by vm.networkSummary.collectAsStateWithLifecycle()
    val destination by vm.destination.collectAsStateWithLifecycle()
    val libraryFilter by vm.libraryFilter.collectAsStateWithLifecycle()
    val totalSpeedBps by vm.totalActiveSpeedBps.collectAsStateWithLifecycle()
    val activePlayer by vm.activePlayer.collectAsStateWithLifecycle()
    val browserUrl by vm.browserUrl.collectAsStateWithLifecycle()
    val updateSource by vm.updateSource.collectAsStateWithLifecycle()
    val autoCheckUpdates by vm.autoCheckUpdates.collectAsStateWithLifecycle()
    val updateState by vm.updateState.collectAsStateWithLifecycle()
    val showUpdateDialog by vm.showUpdateDialog.collectAsStateWithLifecycle()
    val updateBannerDismissed by vm.updateBannerDismissed.collectAsStateWithLifecycle()

    LifecycleEventEffect(Lifecycle.Event.ON_START) {
        vm.onAppForegrounded()
    }

    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }
    var showSettingsSheet by remember { mutableStateOf(false) }
    var pendingDownloadInput by remember { mutableStateOf<String?>(null) }
    var pendingBrowserDownload by remember { mutableStateOf<PendingBrowserDownload?>(null) }

    val notificationPermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission()
    ) {
        pendingDownloadInput?.let { text ->
            vm.add(text)
            pendingDownloadInput = null
        }
        pendingBrowserDownload?.let { req ->
            vm.addFromBrowser(req.url, req.suggestedTitle, req.referer, req.userAgent, req.cookie)
            pendingBrowserDownload = null
        }
    }

    val startDownloadWithPermission: (String) -> Unit = { rawInput ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingDownloadInput = rawInput
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.add(rawInput)
        }
    }

    val startBrowserDownloadWithPermission: (
        url: String,
        suggestedTitle: String?,
        referer: String?,
        userAgent: String?,
        cookie: String?
    ) -> Unit = { url, title, referer, ua, cookie ->
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingBrowserDownload = PendingBrowserDownload(url, title, referer, ua, cookie)
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            vm.addFromBrowser(url, title, referer, ua, cookie)
        }
    }

    val activeDownloadCount = remember(tasks) { tasks.count { it.status.isActive } }

    LaunchedEffect(Unit) {
        vm.events.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    if (destination == AppDestination.LIBRARY || (destination == AppDestination.BROWSER && browserUrl.isBlank())) {
        BackHandler {
            vm.selectDestination(AppDestination.DOWNLOADER)
        }
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useRail = maxWidth >= 600.dp

        Scaffold(
            contentWindowInsets = WindowInsets.safeDrawing,
            snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
            topBar = {
                TopAppBar(
                    title = {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            androidx.compose.material3.Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = Color.White,
                                shadowElevation = 1.dp
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.img_avd_logo),
                                    contentDescription = stringResource(R.string.app_name),
                                    modifier = Modifier
                                        .size(width = 44.dp, height = 30.dp)
                                        .padding(3.dp)
                                        .clip(RoundedCornerShape(6.dp)),
                                    contentScale = ContentScale.Fit
                                )
                            }
                            Text(
                                text = stringResource(R.string.topbar_title),
                                style = MaterialTheme.typography.titleMedium
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.background
                    ),
                    actions = {
                        IconButton(
                            onClick = vm::openUpdateDialog,
                            modifier = Modifier.testTag("in_app_update_button")
                        ) {
                            if (updateState is UpdateCheckState.Available) {
                                BadgedBox(badge = { Badge() }) {
                                    Icon(
                                        imageVector = Icons.Default.SystemUpdate,
                                        contentDescription = "App Update Available"
                                    )
                                }
                            } else {
                                Icon(
                                    imageVector = Icons.Default.SystemUpdate,
                                    contentDescription = "Check for App Updates"
                                )
                            }
                        }
                        IconButton(
                            onClick = { showSettingsSheet = true },
                            modifier = Modifier.testTag("network_settings_button")
                        ) {
                            Icon(
                                imageVector = Icons.Default.Tune,
                                contentDescription = "Network & Engine Settings"
                            )
                        }
                    }
                )
            },
            bottomBar = {
                if (!useRail) {
                    NavigationBar {
                        AppDestination.entries.forEach { dest ->
                            val selected = destination == dest
                            NavigationBarItem(
                                selected = selected,
                                onClick = { vm.selectDestination(dest) },
                                modifier = Modifier.testTag("nav_${dest.name}"),
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        activeCount = activeDownloadCount,
                                        completedCount = completedTasks.size
                                    )
                                },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }
            }
        ) { innerPadding ->
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(innerPadding)
            ) {
                if (useRail) {
                    NavigationRail {
                        AppDestination.entries.forEach { dest ->
                            val selected = destination == dest
                            NavigationRailItem(
                                selected = selected,
                                onClick = { vm.selectDestination(dest) },
                                modifier = Modifier.testTag("rail_${dest.name}"),
                                icon = {
                                    DestinationIcon(
                                        dest = dest,
                                        selected = selected,
                                        activeCount = activeDownloadCount,
                                        completedCount = completedTasks.size
                                    )
                                },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }

                Column(modifier = Modifier.weight(1f)) {
                    val available = updateState as? UpdateCheckState.Available
                    if (available != null && !updateBannerDismissed) {
                        Surface(
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 6.dp),
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.SystemUpdate,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = "New GitHub update v${available.info.latestVersion}",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                TextButton(onClick = { vm.openExternalUrl(context, available.info.releaseUrl) }) {
                                    Text("Update")
                                }
                                IconButton(
                                    onClick = vm::dismissUpdateBanner,
                                    modifier = Modifier.size(48.dp)
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Close,
                                        contentDescription = "Dismiss update banner",
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                            }
                        }
                    }

                    when (destination) {
                        AppDestination.DOWNLOADER -> DownloaderScreen(
                            tasks = tasks,
                            options = options,
                            bdix = bdix,
                            merge = merge,
                            mergeThreads = mergeThreads,
                            networkSummary = networkSummary,
                            totalSpeedBps = totalSpeedBps,
                            sharedInitialText = sharedText,
                            onConsumeSharedText = onConsumeSharedText,
                            onSelectQuality = vm::setQuality,
                            onToggleBdix = vm::toggleBdix,
                            onToggleMerge = vm::toggleMerge,
                            onToggleSubtitles = vm::toggleSubtitles,
                            onTogglePlaylist = vm::togglePlaylist,
                            onToggleThumb = vm::toggleEmbedThumb,
                            onStartDownload = startDownloadWithPermission,
                            onPause = vm::pause,
                            onResume = vm::resume,
                            onCancel = vm::cancel,
                            onDelete = vm::delete,
                            onOpen = { vm.openMedia(context, it) },
                            onShare = { vm.shareMedia(context, it) },
                            modifier = Modifier.weight(1f)
                        )

                        AppDestination.BROWSER -> BrowserScreen(
                            currentUrl = browserUrl,
                            options = options,
                            onUrlChange = vm::setBrowserUrl,
                            onSelectQuality = vm::setQuality,
                            onInterceptDownload = startBrowserDownloadWithPermission,
                            onExtractPageMedia = { pageUrl -> startDownloadWithPermission(pageUrl) },
                            modifier = Modifier.weight(1f)
                        )

                        AppDestination.LIBRARY -> LibraryScreen(
                            completedTasks = completedTasks,
                            selectedFilter = libraryFilter,
                            onSelectFilter = vm::selectLibraryFilter,
                            onOpen = { vm.openMedia(context, it) },
                            onShare = { vm.shareMedia(context, it) },
                            onDelete = vm::delete,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }

    if (showSettingsSheet) {
        NetworkSettingsSheet(
            networkSummary = networkSummary,
            bdixMode = bdix,
            networkMerge = merge,
            mergeThreads = mergeThreads,
            speedLimitMb = speedLimitMb,
            onToggleBdix = vm::toggleBdix,
            onToggleMerge = vm::toggleMerge,
            onChangeThreads = vm::setMergeThreads,
            onChangeSpeedLimit = vm::setSpeedLimitMb,
            onRefreshNetwork = vm::refreshNetwork,
            onClearFinished = vm::clearFinished,
            onOpenUpdateDialog = vm::openUpdateDialog,
            onDismiss = { showSettingsSheet = false }
        )
    }

    if (showUpdateDialog) {
        InAppUpdateDialog(
            updateState = updateState,
            updateSource = updateSource,
            autoCheckUpdates = autoCheckUpdates,
            onToggleAutoCheck = vm::toggleAutoCheckUpdates,
            onSaveAndCheck = vm::saveAndCheckUpdates,
            onOpenUrl = { url -> vm.openExternalUrl(context, url) },
            onOpenApkPure = { vm.openApkPure(context) },
            onOpenPlayStore = { vm.openPlayStore(context) },
            onDismiss = vm::dismissUpdateDialog
        )
    }

    activePlayer?.let { (playerTask, playableUri) ->
        InAppMediaPlayerDialog(
            task = playerTask,
            playableUri = playableUri,
            onOpenExternal = { vm.openMediaExternal(context, playerTask) },
            onDismiss = vm::dismissPlayer
        )
    }
}

@Composable
private fun DestinationIcon(
    dest: AppDestination,
    selected: Boolean,
    activeCount: Int,
    completedCount: Int
) {
    val icon = when (dest) {
        AppDestination.DOWNLOADER -> if (selected) Icons.Default.Download else Icons.Outlined.Download
        AppDestination.BROWSER -> if (selected) Icons.Default.Public else Icons.Outlined.Public
        AppDestination.LIBRARY -> if (selected) Icons.Default.Folder else Icons.Outlined.Folder
    }
    val badgeCount = when (dest) {
        AppDestination.DOWNLOADER -> activeCount
        AppDestination.BROWSER -> 0
        AppDestination.LIBRARY -> completedCount
    }
    if (badgeCount > 0) {
        BadgedBox(badge = { Badge { Text(badgeCount.toString()) } }) {
            Icon(icon, contentDescription = dest.label)
        }
    } else {
        Icon(icon, contentDescription = dest.label)
    }
}
