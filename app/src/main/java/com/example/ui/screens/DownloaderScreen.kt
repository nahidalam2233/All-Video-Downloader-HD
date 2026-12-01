package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.PlaylistPlay
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Subtitles
import androidx.compose.material.icons.filled.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.network.NetworkSummary
import com.example.data.repository.DownloadRepository
import com.example.model.DownloadOptions
import com.example.model.DownloadTask
import com.example.model.Quality
import com.example.ui.components.DownloadTaskCard

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DownloaderScreen(
    tasks: List<DownloadTask>,
    options: DownloadOptions,
    bdix: Boolean,
    merge: Boolean,
    mergeThreads: Int,
    networkSummary: NetworkSummary,
    totalSpeedBps: Long,
    sharedInitialText: String?,
    onConsumeSharedText: () -> Unit,
    onSelectQuality: (Quality) -> Unit,
    onToggleBdix: () -> Unit,
    onToggleMerge: () -> Unit,
    onToggleSubtitles: () -> Unit,
    onTogglePlaylist: () -> Unit,
    onToggleThumb: () -> Unit,
    onStartDownload: (String) -> Unit,
    onPause: (String) -> Unit,
    onResume: (String) -> Unit,
    onCancel: (String) -> Unit,
    onDelete: (String) -> Unit,
    onOpen: (DownloadTask) -> Unit,
    onShare: (DownloadTask) -> Unit,
    modifier: Modifier = Modifier
) {
    var input by rememberSaveable { mutableStateOf("") }
    val clipboard = LocalClipboardManager.current
    val context = LocalContext.current

    LaunchedEffect(sharedInitialText) {
        if (!sharedInitialText.isNullOrBlank()) {
            input = if (input.isBlank()) sharedInitialText else "$input\n$sharedInitialText"
            onConsumeSharedText()
        }
    }

    val detectedUrls = remember(input) { DownloadRepository.parseUrls(input) }
    val activeCount = remember(tasks) { tasks.count { it.status.isActive } }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 680.dp),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Studio Telemetry Banner
            item(key = "hero_banner") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF0B1020))
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(104.dp)
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.img_hero_wave),
                            contentDescription = null,
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Crop,
                            alpha = 0.72f
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .background(
                                    Brush.horizontalGradient(
                                        listOf(
                                            Color(0xE60B1020),
                                            Color(0x990B1020)
                                        )
                                    )
                                )
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Surface(
                                    color = Color(0x3306B6D4),
                                    contentColor = Color(0xFF67E8F9),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Wifi,
                                            contentDescription = null,
                                            modifier = Modifier.size(14.dp)
                                        )
                                        Text(
                                            text = networkSummary.label,
                                            style = MaterialTheme.typography.labelSmall
                                        )
                                    }
                                }
                                Text(
                                    text = if (activeCount > 0) {
                                        "$activeCount active • ${if (merge) "Merged ${networkSummary.activeInterfaceCount.coerceAtLeast(1)}x$mergeThreads" else if (bdix) "BDIX Direct" else "Standard Engine"}"
                                    } else {
                                        "Multi-Thread & BDIX Engine Ready"
                                    },
                                    style = MaterialTheme.typography.titleSmall,
                                    color = Color.White
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = if (totalSpeedBps > 0L) DownloadTask.formatSpeed(totalSpeedBps) else "0.0 MB/s",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color(0xFF67E8F9)
                                )
                                Text(
                                    text = "LIVE SPEED",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = Color(0xFF94A3B8)
                                )
                            }
                        }
                    }
                }
            }

            // URL Input + Controls Card
            item(key = "input_controls") {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = MaterialTheme.shapes.large,
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.surface
                    ),
                    elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
                ) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = input,
                            onValueChange = { input = it },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("url_input"),
                            minLines = 2,
                            maxLines = 4,
                            shape = MaterialTheme.shapes.medium,
                            label = { Text(stringResource(R.string.paste_link_hint)) },
                            placeholder = { Text(stringResource(R.string.paste_link_subhint)) },
                            trailingIcon = {
                                Row {
                                    if (input.isNotEmpty()) {
                                        IconButton(
                                            onClick = { input = "" },
                                            modifier = Modifier.testTag("clear_input_button")
                                        ) {
                                            Icon(
                                                imageVector = Icons.Default.Clear,
                                                contentDescription = stringResource(R.string.action_clear)
                                            )
                                        }
                                    }
                                    IconButton(
                                        onClick = {
                                            val clipText = clipboard.getText()?.text.orEmpty()
                                            if (clipText.isNotBlank()) {
                                                input = if (input.isBlank()) clipText else "$input\n$clipText"
                                            }
                                        },
                                        modifier = Modifier.testTag("paste_button")
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ContentPaste,
                                            contentDescription = stringResource(R.string.action_paste)
                                        )
                                    }
                                }
                            }
                        )

                        AnimatedVisibility(visible = detectedUrls.size > 1) {
                            Text(
                                text = "${detectedUrls.size} links ready for batch download",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }

                        // Quality Selector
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
                                    label = { Text(q.label) },
                                    modifier = Modifier.testTag("quality_chip_${q.name}")
                                )
                            }
                        }

                        // Feature Chips
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            FilterChip(
                                selected = bdix,
                                onClick = onToggleBdix,
                                label = { Text(stringResource(R.string.mode_bdix)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Lan,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("chip_bdix")
                            )
                            FilterChip(
                                selected = merge,
                                onClick = onToggleMerge,
                                label = {
                                    Text(
                                        if (merge) "Network Merge (${mergeThreads}x)"
                                        else stringResource(R.string.mode_merge)
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.CallMerge,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("chip_merge")
                            )
                            FilterChip(
                                selected = options.subtitles,
                                onClick = onToggleSubtitles,
                                label = { Text(stringResource(R.string.opt_subtitles)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Subtitles,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("chip_subtitles")
                            )
                            FilterChip(
                                selected = options.playlist,
                                onClick = onTogglePlaylist,
                                label = { Text(stringResource(R.string.opt_playlist)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Filled.PlaylistPlay,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("chip_playlist")
                            )
                            FilterChip(
                                selected = options.embedThumb,
                                onClick = onToggleThumb,
                                label = { Text(stringResource(R.string.opt_thumbnail)) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = Icons.Default.Image,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp)
                                    )
                                },
                                modifier = Modifier.testTag("chip_thumbnail")
                            )
                        }

                        Button(
                            onClick = {
                                onStartDownload(input)
                                if (detectedUrls.isNotEmpty()) {
                                    input = ""
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .testTag("download_button"),
                            shape = MaterialTheme.shapes.medium,
                            contentPadding = ButtonDefaults.ButtonWithIconContentPadding
                        ) {
                            Icon(Icons.Default.Download, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = if (detectedUrls.size > 1) {
                                    "Download Batch (${detectedUrls.size})"
                                } else {
                                    stringResource(R.string.action_download)
                                },
                                style = MaterialTheme.typography.labelLarge
                            )
                        }
                    }
                }
            }

            if (tasks.isEmpty()) {
                item(key = "empty_state") {
                    EmptyQueueCard()
                }
            } else {
                item(key = "queue_header") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 4.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Download Queue (${tasks.size})",
                            style = MaterialTheme.typography.titleMedium
                        )
                        if (activeCount > 0) {
                            Text(
                                text = "$activeCount running",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                items(tasks, key = { it.id }) { task ->
                    DownloadTaskCard(
                        task = task,
                        modifier = Modifier.animateItem(),
                        onPause = { onPause(task.id) },
                        onResume = { onResume(task.id) },
                        onCancel = { onCancel(task.id) },
                        onDelete = { onDelete(task.id) },
                        onOpen = { onOpen(task) },
                        onShare = { onShare(task) }
                    )
                }
            }

            item { Spacer(modifier = Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun EmptyQueueCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f)
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_empty_downloads),
                contentDescription = null,
                modifier = Modifier
                    .fillMaxWidth(0.72f)
                    .height(150.dp)
                    .clip(MaterialTheme.shapes.medium),
                contentScale = ContentScale.Crop
            )
            Text(
                text = stringResource(R.string.empty_queue_title),
                style = MaterialTheme.typography.titleMedium,
                textAlign = TextAlign.Center
            )
            Text(
                text = stringResource(R.string.empty_queue_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
        }
    }
}
