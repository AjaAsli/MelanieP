package com.melanie.ecosystem.feature.settings

import android.os.Build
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melanie.ecosystem.core.datastore.ThemeMode

private const val OPEN_SOURCE_LICENSES_TEXT =
    "Melanie Ecosystem uses the following open-source libraries:\n\n" +
        "1. AndroidX Core, Lifecycle, Activity Compose, Navigation Compose, Room, DataStore, CameraX\n" +
        "   Copyright (C) The Android Open Source Project\n" +
        "   Licensed under the Apache License, Version 2.0.\n\n" +
        "2. Kotlin Standard Library & Kotlinx Coroutines\n" +
        "   Copyright (C) JetBrains s.r.o. and Kotlin Contributors\n" +
        "   Licensed under the Apache License, Version 2.0.\n\n" +
        "3. ZXing (Zebra Crossing) Core\n" +
        "   Copyright (C) ZXing authors\n" +
        "   Licensed under the Apache License, Version 2.0.\n\n" +
        "4. Jetpack Compose & Material Design 3\n" +
        "   Copyright (C) The Android Open Source Project\n" +
        "   Licensed under the Apache License, Version 2.0."

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    viewModel: SettingsViewModel,
    onShowSnackbar: (String) -> Unit
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    var deviceNameInput by remember { mutableStateOf("") }
    var showClearHistoryDialog by remember { mutableStateOf(false) }
    var showLicensesDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.settings.customDeviceName) {
        if (deviceNameInput.isEmpty() && state.settings.customDeviceName.isNotEmpty()) {
            deviceNameInput = state.settings.customDeviceName
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        viewModel.refreshPermissions()
    }

    if (showClearHistoryDialog) {
        AlertDialog(
            onDismissRequest = { showClearHistoryDialog = false },
            title = { Text("Clear Transfer History?") },
            text = { Text("This will permanently remove all recorded incoming and outgoing transfer logs from the local database.") },
            confirmButton = {
                Button(onClick = {
                    showClearHistoryDialog = false
                    viewModel.clearTransferHistory {
                        onShowSnackbar("Transfer history cleared")
                    }
                }) {
                    Text("Clear")
                }
            },
            dismissButton = {
                TextButton(onClick = { showClearHistoryDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }

    if (showLicensesDialog) {
        AlertDialog(
            onDismissRequest = { showLicensesDialog = false },
            title = { Text("Open-Source Licenses") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    Text(
                        text = OPEN_SOURCE_LICENSES_TEXT,
                        style = MaterialTheme.typography.bodySmall
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { showLicensesDialog = false }) {
                    Text("Close")
                }
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings") })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // 1-4. Appearance: Light, Dark, System, Dynamic Color
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Appearance",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            ThemeMode.entries.forEach { mode ->
                                val label = when (mode) {
                                    ThemeMode.SYSTEM -> "System"
                                    ThemeMode.LIGHT -> "Light"
                                    ThemeMode.DARK -> "Dark"
                                }
                                FilterChip(
                                    selected = state.settings.themeMode == mode,
                                    onClick = { viewModel.setThemeMode(mode) },
                                    label = { Text(label) }
                                )
                            }
                        }
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                            SettingToggleRow(
                                title = "Dynamic Color (Material You)",
                                subtitle = "Adapt colors from your wallpaper on Android 12+.",
                                checked = state.settings.dynamicColor,
                                onCheckedChange = viewModel::setDynamicColor
                            )
                        } else {
                            Text(
                                text = "Dynamic Color requires Android 12 or newer.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // 5. Custom Device Name
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Device Identity",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedTextField(
                            value = deviceNameInput,
                            onValueChange = { deviceNameInput = it },
                            label = { Text("Custom Device Name") },
                            placeholder = { Text(state.hardwareInfo.defaultDeviceName) },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                viewModel.setCustomDeviceName(deviceNameInput)
                                onShowSnackbar("Device name saved")
                            }
                        ) {
                            Text("Save Device Name")
                        }
                    }
                }
            }

            // 6-10. Ecosystem Behavior Toggles
            item {
                ElevatedCard(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = "Ecosystem & Security",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        SettingToggleRow(
                            title = "Auto-Start Listener",
                            subtitle = "Start local TCP ecosystem service automatically when app launches.",
                            checked = state.settings.autoStartServer,
                            onCheckedChange = viewModel::setAutoStartServer
                        )
                        SettingToggleRow(
                            title = "NSD Local Discovery",
                            subtitle = "Advertise and scan _melanie._tcp. over local Wi-Fi.",
                            checked = state.settings.nsdEnabled,
                            onCheckedChange = viewModel::setNsdEnabled
                        )
                        SettingToggleRow(
                            title = "Require Transfer Approval",
                            subtitle = "Ask before accepting incoming files from trusted devices.",
                            checked = state.settings.requireIncomingTransferApproval,
                            onCheckedChange = viewModel::setRequireTransferApproval
                        )
                        SettingToggleRow(
                            title = "Clipboard Synchronization",
                            subtitle = "Allow foreground clipboard push and incoming clipboard updates.",
                            checked = state.settings.clipboardSyncEnabled,
                            onCheckedChange = viewModel::setClipboardSyncEnabled
                        )
                        SettingToggleRow(
                            title = "Remote Finder Ring Permission",
                            subtitle = "Allow trusted paired devices to trigger an audible ring alert.",
                            checked = state.settings.allowRemoteRing,
                            onCheckedChange = viewModel::setAllowRemoteRing
                        )
                    }
                }
            }

            // 11. Runtime Permission Status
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
                                text = "Runtime Permissions",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold
                            )
                            OutlinedButton(
                                onClick = {
                                    val missing = state.permissions
                                        .filter { !it.isGranted }
                                        .map { it.permission }
                                    if (missing.isNotEmpty()) {
                                        permissionLauncher.launch(missing.toTypedArray())
                                    } else {
                                        viewModel.refreshPermissions()
                                        onShowSnackbar("All relevant permissions are granted")
                                    }
                                }
                            ) {
                                Text("Request Missing")
                            }
                        }
                        state.permissions.forEach { perm ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(perm.title, fontWeight = FontWeight.Medium)
                                    Text(
                                        text = perm.description,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                Text(
                                    text = if (perm.isGranted) "Granted" else "Denied",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (perm.isGranted) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
                                )
                            }
                        }
                    }
                }
            }

            // 12-14. Transfer History Clearing, Open-Source Licenses, Application Info
            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = "Data & About",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold
                        )
                        OutlinedButton(
                            onClick = { showClearHistoryDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Clear Transfer History")
                        }
                        OutlinedButton(
                            onClick = { showLicensesDialog = true },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("Open-Source Licenses")
                        }
                        Text(
                            text = "Melanie Ecosystem • Version ${state.hardwareInfo.appVersion}\n" +
                                "Device: ${state.hardwareInfo.manufacturer} ${state.hardwareInfo.model}\n" +
                                "OS: ${state.hardwareInfo.androidVersion}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item { Spacer(Modifier.height(16.dp)) }
        }
    }
}

@Composable
private fun SettingToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange
        )
    }
}
