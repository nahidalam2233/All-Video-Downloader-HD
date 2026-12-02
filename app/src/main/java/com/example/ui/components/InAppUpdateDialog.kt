package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.BuildConfig
import com.example.data.update.UpdateCheckState

@Composable
fun InAppUpdateDialog(
    updateState: UpdateCheckState,
    updateSource: String,
    autoCheckUpdates: Boolean,
    onToggleAutoCheck: () -> Unit,
    onSaveAndCheck: (String) -> Unit,
    onOpenUrl: (String) -> Unit,
    onOpenApkPure: () -> Unit,
    onOpenPlayStore: () -> Unit,
    onDismiss: () -> Unit
) {
    var sourceField by remember(updateSource) { mutableStateOf(updateSource) }

    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Default.SystemUpdate,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(text = "In-App Update")
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Surface(
                    shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text(
                                text = "Installed Version",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Text(
                                text = "v${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})",
                                style = MaterialTheme.typography.titleSmall
                            )
                        }
                        if (updateState is UpdateCheckState.UpToDate) {
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Up to date",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }
                }

                when (updateState) {
                    UpdateCheckState.Checking -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
                            Text("Checking for latest release…", style = MaterialTheme.typography.bodySmall)
                        }
                    }

                    is UpdateCheckState.Available -> {
                        Surface(
                            shape = MaterialTheme.shapes.medium,
                            color = MaterialTheme.colorScheme.primaryContainer,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                Text(
                                    text = "Update Available: v${updateState.info.latestVersion}",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Text(
                                    text = updateState.info.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onPrimaryContainer
                                )
                                Spacer(modifier = Modifier.height(2.dp))
                                Button(
                                    onClick = { onOpenUrl(updateState.info.releaseUrl) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .testTag("open_update_release_button")
                                ) {
                                    Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, modifier = Modifier.size(18.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Update Now")
                                }
                            }
                        }
                    }

                    is UpdateCheckState.UpToDate -> {
                        val repoLabel = updateState.resolvedRepo.ifBlank {
                            updateSource.ifBlank { BuildConfig.DEFAULT_UPDATE_REPO }
                        }
                        Text(
                            text = if (repoLabel.isNotBlank()) {
                                "Up to date (v${updateState.currentVersion}) • Auto-synced with GitHub: $repoLabel"
                            } else {
                                "You are on v${updateState.currentVersion}. Set your GitHub repo (owner/repo) below to auto-sync new pushes & releases."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    is UpdateCheckState.Error -> {
                        Text(
                            text = updateState.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    UpdateCheckState.Idle -> Unit
                }

                OutlinedTextField(
                    value = sourceField,
                    onValueChange = { sourceField = it },
                    label = { Text("GitHub Repo or Release JSON URL") },
                    placeholder = { Text("Auto-detects GitHub repo or enter owner/repo") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("update_source_input")
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text(
                        text = "Auto-sync & push notify on GitHub updates",
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.weight(1f)
                    )
                    Switch(
                        checked = autoCheckUpdates,
                        onCheckedChange = { onToggleAutoCheck() },
                        modifier = Modifier.testTag("auto_check_updates_switch")
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onOpenApkPure,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("APKPure", maxLines = 1)
                    }
                    OutlinedButton(
                        onClick = onOpenPlayStore,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("Play Store", maxLines = 1)
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSaveAndCheck(sourceField) },
                modifier = Modifier.testTag("check_updates_now_button")
            ) {
                Text("Check Now")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Close")
            }
        }
    )
}
