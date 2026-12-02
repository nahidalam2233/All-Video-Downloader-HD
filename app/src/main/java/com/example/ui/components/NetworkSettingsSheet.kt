package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CallMerge
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Lan
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.network.NetworkSummary
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkSettingsSheet(
    networkSummary: NetworkSummary,
    bdixMode: Boolean,
    networkMerge: Boolean,
    mergeThreads: Int,
    speedLimitMb: Int,
    onToggleBdix: () -> Unit,
    onToggleMerge: () -> Unit,
    onChangeThreads: (Int) -> Unit,
    onChangeSpeedLimit: (Int) -> Unit,
    onRefreshNetwork: () -> Unit,
    onClearFinished: () -> Unit,
    onOpenUpdateDialog: () -> Unit = {},
    onDismiss: () -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
                .navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(10.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Network & Engine Settings",
                        style = MaterialTheme.typography.titleLarge
                    )
                    Text(
                        text = networkSummary.label +
                            if (networkSummary.downstreamMbps > 0) " • ~${networkSummary.downstreamMbps} Mbps link" else "",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                IconButton(
                    onClick = onRefreshNetwork,
                    modifier = Modifier.testTag("refresh_network_button")
                ) {
                    Icon(Icons.Default.Refresh, contentDescription = "Refresh network status")
                }
            }

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                InterfaceStatusChip("Wi-Fi", networkSummary.wifiConnected)
                InterfaceStatusChip("Mobile Data", networkSummary.cellularConnected)
                InterfaceStatusChip("LAN", networkSummary.ethernetConnected)
            }

            HorizontalDivider()

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Lan,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("BDIX Mode", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Locks direct downloads to Wi-Fi/LAN ISP peering, preventing VPN or Cellular fallback.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = bdixMode,
                    onCheckedChange = { onToggleBdix() },
                    modifier = Modifier.testTag("sheet_bdix_switch")
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.CallMerge,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text("Network Merge", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Splits downloads across Wi-Fi & Cellular interfaces simultaneously using parallel segments.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Switch(
                    checked = networkMerge,
                    onCheckedChange = { onToggleMerge() },
                    modifier = Modifier.testTag("sheet_merge_switch")
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Connections per network", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "$mergeThreads threads",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = mergeThreads.toFloat(),
                    onValueChange = { onChangeThreads(it.roundToInt()) },
                    valueRange = 2f..8f,
                    steps = 5,
                    modifier = Modifier.testTag("threads_slider")
                )
            }

            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speed Limit", style = MaterialTheme.typography.titleSmall)
                    Text(
                        if (speedLimitMb <= 0) "Unlimited" else "$speedLimitMb MB/s",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
                Slider(
                    value = speedLimitMb.toFloat(),
                    onValueChange = { onChangeSpeedLimit(it.roundToInt()) },
                    valueRange = 0f..20f,
                    steps = 19,
                    modifier = Modifier.testTag("speed_limit_slider")
                )
            }

            OutlinedButton(
                onClick = {
                    onDismiss()
                    onOpenUpdateDialog()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("sheet_app_updates_button")
            ) {
                Icon(Icons.Default.SystemUpdate, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("App Updates (v${BuildConfig.VERSION_NAME})")
            }

            OutlinedButton(
                onClick = {
                    onClearFinished()
                    onDismiss()
                },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("clear_finished_button")
            ) {
                Icon(Icons.Default.DeleteSweep, contentDescription = null)
                Spacer(modifier = Modifier.width(8.dp))
                Text("Clear Completed & Cancelled History")
            }

            Spacer(modifier = Modifier.height(4.dp))
        }
    }
}

@Composable
private fun InterfaceStatusChip(label: String, active: Boolean) {
    Surface(
        shape = MaterialTheme.shapes.small,
        color = if (active) {
            MaterialTheme.colorScheme.primaryContainer
        } else {
            MaterialTheme.colorScheme.surfaceVariant
        },
        contentColor = if (active) {
            MaterialTheme.colorScheme.onPrimaryContainer
        } else {
            MaterialTheme.colorScheme.onSurfaceVariant
        }
    ) {
        Text(
            text = if (active) "$label: ON" else "$label: OFF",
            style = MaterialTheme.typography.labelSmall,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp)
        )
    }
}
