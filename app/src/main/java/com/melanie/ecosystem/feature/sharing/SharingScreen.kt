package com.melanie.ecosystem.feature.sharing

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AttachFile
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ContentPasteGo
import androidx.compose.material.icons.filled.QrCode2
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melanie.ecosystem.core.common.FormatUtils
import com.melanie.ecosystem.domain.TransferDirection
import com.melanie.ecosystem.domain.TransferState

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SharingScreen(
    viewModel: SharingViewModel,
    onOpenPairing: () -> Unit,
    onShowSnackbar: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()

    val filePickerLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.sendFiles(uris, onShowSnackbar)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Share & Clipboard") },
                actions = {
                    IconButton(onClick = onOpenPairing) {
                        Icon(Icons.Default.QrCode2, contentDescription = "Pair Device")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Encrypted File Transfer (AES-256-GCM)",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )

                        if (state.pairedDevices.isEmpty()) {
                            Text(
                                text = "No trusted devices paired. Pair a device first to send encrypted files.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Button(onClick = onOpenPairing) {
                                Text("Pair a Device")
                            }
                        } else {
                            Text(
                                text = "Select Target Device:",
                                style = MaterialTheme.typography.labelLarge
                            )
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                state.pairedDevices.forEach { device ->
                                    FilterChip(
                                        selected = device.deviceId == state.selectedPeerId,
                                        onClick = { viewModel.selectPeer(device.deviceId) },
                                        label = { Text(device.deviceName) }
                                    )
                                }
                            }
                            Button(
                                onClick = { filePickerLauncher.launch(arrayOf("*/*")) },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Icon(Icons.Default.AttachFile, contentDescription = null)
                                Spacer(Modifier.width(8.dp))
                                Text("Select Files to Send")
                            }
                        }
                    }
                }
            }

            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Clipboard Sync",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedButton(
                                enabled = state.pairedDevices.isNotEmpty(),
                                onClick = { viewModel.pushClipboardNow(onShowSnackbar) }
                            ) {
                                Icon(Icons.Default.ContentPasteGo, contentDescription = null)
                                Spacer(Modifier.width(6.dp))
                                Text("Push Now")
                            }
                        }
                        Text(
                            text = state.clipboardState.statusMessage,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        state.clipboardState.lastTextPreview?.let { preview ->
                            Text(
                                text = "${state.clipboardState.lastDirection ?: "Synced"} (${state.clipboardState.lastPeerName.orEmpty()}): \"$preview\"",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }
            }

            if (state.activeTransfers.isNotEmpty()) {
                item {
                    Text(
                        text = "Active Transfers (${state.activeTransfers.size})",
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold
                    )
                }
                items(state.activeTransfers, key = { "${it.direction}_${it.transferId}" }) { item ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(item.fileName, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = "${if (item.direction == TransferDirection.OUTGOING) "To" else "From"} ${item.peerDeviceName} • ${item.state.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                if (item.state == TransferState.IN_PROGRESS || item.state == TransferState.WAITING_APPROVAL) {
                                    IconButton(onClick = { viewModel.cancelTransfer(item) }) {
                                        Icon(Icons.Default.Cancel, contentDescription = "Cancel")
                                    }
                                } else if (item.state == TransferState.FAILED && item.direction == TransferDirection.OUTGOING) {
                                    IconButton(onClick = { viewModel.retryTransfer(item, onShowSnackbar) }) {
                                        Icon(Icons.Default.Refresh, contentDescription = "Retry")
                                    }
                                }
                            }

                            LinearProgressIndicator(
                                progress = { item.progressFraction },
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    text = "${FormatUtils.formatBytes(item.transferredBytes)} / ${FormatUtils.formatBytes(item.totalBytes)}",
                                    style = MaterialTheme.typography.labelSmall
                                )
                                Text(
                                    text = if (item.state == TransferState.IN_PROGRESS) {
                                        "${FormatUtils.formatSpeed(item.speedBytesPerSec)} • ETA ${FormatUtils.formatEta(item.etaSeconds)}"
                                    } else {
                                        item.errorMessage.orEmpty()
                                    },
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (item.state == TransferState.FAILED) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }
            }

            item {
                Text(
                    text = "Transfer History (${state.transferHistory.size})",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }

            if (state.transferHistory.isEmpty()) {
                item {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "No completed or failed transfers recorded yet.",
                            modifier = Modifier.padding(16.dp),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                items(state.transferHistory, key = { it.transferId }) { rec ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(rec.fileName, fontWeight = FontWeight.Medium)
                                Text(
                                    text = rec.status,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (rec.status == "COMPLETED") MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                            Text(
                                text = "${rec.direction} • ${rec.peerDeviceName} • ${FormatUtils.formatBytes(rec.fileSizeBytes)}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            rec.savedLocation?.let { loc ->
                                Text(
                                    text = "Saved: $loc",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.tertiary
                                )
                            }
                            rec.errorMessage?.let { err ->
                                Text(
                                    text = err,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}
