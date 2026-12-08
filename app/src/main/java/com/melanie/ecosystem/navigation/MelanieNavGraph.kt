package com.melanie.ecosystem.navigation

import android.content.Context
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Devices
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.outlined.Devices
import androidx.compose.material.icons.outlined.Headphones
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.SwapHoriz
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavDestination.Companion.hierarchy
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.melanie.ecosystem.core.common.FormatUtils
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.di.AppContainer
import com.melanie.ecosystem.feature.bluetooth.AccessoriesScreen
import com.melanie.ecosystem.feature.bluetooth.BluetoothViewModel
import com.melanie.ecosystem.feature.dashboard.DashboardScreen
import com.melanie.ecosystem.feature.dashboard.DashboardViewModel
import com.melanie.ecosystem.feature.devices.DevicesScreen
import com.melanie.ecosystem.feature.devices.DevicesViewModel
import com.melanie.ecosystem.feature.finder.DeviceFinderDialog
import com.melanie.ecosystem.feature.finder.FinderViewModel
import com.melanie.ecosystem.feature.pairing.PairingScreen
import com.melanie.ecosystem.feature.pairing.PairingViewModel
import com.melanie.ecosystem.feature.settings.SettingsScreen
import com.melanie.ecosystem.feature.settings.SettingsViewModel
import com.melanie.ecosystem.feature.sharing.SharingScreen
import com.melanie.ecosystem.feature.sharing.SharingViewModel
import kotlinx.coroutines.launch

enum class PrimaryDestination(
    val route: String,
    val label: String,
    val selectedIcon: ImageVector,
    val unselectedIcon: ImageVector
) {
    HOME("home", "Home", Icons.Filled.Home, Icons.Outlined.Home),
    DEVICES("devices", "Devices", Icons.Filled.Devices, Icons.Outlined.Devices),
    SHARE("share", "Share", Icons.Filled.SwapHoriz, Icons.Outlined.SwapHoriz),
    ACCESSORIES("accessories", "Accessories", Icons.Filled.Headphones, Icons.Outlined.Headphones),
    SETTINGS("settings", "Settings", Icons.Filled.Settings, Icons.Outlined.Settings)
}

private const val ROUTE_PAIRING = "pairing"

@Composable
fun MelanieMainApp(
    appContext: Context,
    container: AppContainer
) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val coroutineScope = rememberCoroutineScope()
    var showFinderDialog by remember { mutableStateOf(false) }

    val pendingPairing by EcosystemServerService.pendingPairingRequest.collectAsStateWithLifecycle()
    val pendingTransfer by EcosystemServerService.pendingTransferPrompt.collectAsStateWithLifecycle()
    val activeRing by EcosystemServerService.activeRingAlert.collectAsStateWithLifecycle()

    val showMessage: (String) -> Unit = { msg ->
        coroutineScope.launch {
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navigatePrimary: (String) -> Unit = { route ->
        navController.navigate(route) {
            popUpTo(navController.graph.findStartDestination().id) {
                saveState = true
            }
            launchSingleTop = true
            restoreState = true
        }
    }

    // Global Pairing Approval Dialog
    pendingPairing?.let { req ->
        AlertDialog(
            onDismissRequest = { req.decision.complete(false) },
            title = { Text("Approve Device Pairing?") },
            text = {
                Text(
                    text = "${req.peerDeviceName} (${req.peerManufacturer} ${req.peerModel}) at ${req.peerHost} " +
                        "wants to pair with this device.\n\n" +
                        "Security Verification Code: ${req.sasCode}\n\n" +
                        "Confirm this 6-digit code matches the other device before approving.",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = { req.decision.complete(true) }) {
                    Text("Approve")
                }
            },
            dismissButton = {
                TextButton(onClick = { req.decision.complete(false) }) {
                    Text("Decline")
                }
            }
        )
    }

    // Global Incoming File Approval Dialog
    pendingTransfer?.let { offer ->
        AlertDialog(
            onDismissRequest = { offer.decision.complete(false) },
            title = { Text("Incoming File Transfer") },
            text = {
                Text(
                    text = "${offer.peerDeviceName} wants to send:\n" +
                        "${offer.fileName} (${FormatUtils.formatBytes(offer.fileSizeBytes)})",
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                Button(onClick = { offer.decision.complete(true) }) {
                    Text("Accept")
                }
            },
            dismissButton = {
                TextButton(onClick = { offer.decision.complete(false) }) {
                    Text("Decline")
                }
            }
        )
    }

    // Global Remote Ring Alert Dialog
    activeRing?.let { ring ->
        AlertDialog(
            onDismissRequest = { EcosystemServerService.stopRinging(appContext) },
            title = {
                Text(
                    text = "Device Finder Alert",
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = "${ring.requesterDeviceName} triggered a ring alert on this device.",
                    style = MaterialTheme.typography.bodyLarge
                )
            },
            confirmButton = {
                Button(onClick = { EcosystemServerService.stopRinging(appContext) }) {
                    Text("Stop Ringing")
                }
            }
        )
    }

    if (showFinderDialog) {
        val finderVm: FinderViewModel = viewModel(factory = FinderViewModel.Factory(container))
        DeviceFinderDialog(
            viewModel = finderVm,
            onDismiss = { showFinderDialog = false }
        )
    }

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentDestination = navBackStackEntry?.destination
    val isPrimaryRoute = PrimaryDestination.entries.any { dest ->
        currentDestination?.hierarchy?.any { it.route == dest.route } == true
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val useNavigationRail = maxWidth >= 600.dp

        Scaffold(
            snackbarHost = { SnackbarHost(snackbarHostState) },
            bottomBar = {
                if (!useNavigationRail && isPrimaryRoute) {
                    NavigationBar {
                        PrimaryDestination.entries.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            NavigationBarItem(
                                selected = selected,
                                onClick = { navigatePrimary(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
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
                if (useNavigationRail && isPrimaryRoute) {
                    NavigationRail {
                        PrimaryDestination.entries.forEach { dest ->
                            val selected = currentDestination?.hierarchy?.any { it.route == dest.route } == true
                            NavigationRailItem(
                                selected = selected,
                                onClick = { navigatePrimary(dest.route) },
                                icon = {
                                    Icon(
                                        imageVector = if (selected) dest.selectedIcon else dest.unselectedIcon,
                                        contentDescription = dest.label
                                    )
                                },
                                label = { Text(dest.label) }
                            )
                        }
                    }
                }

                NavHost(
                    navController = navController,
                    startDestination = PrimaryDestination.HOME.route,
                    modifier = Modifier.weight(1f)
                ) {
                    composable(PrimaryDestination.HOME.route) {
                        val vm: DashboardViewModel = viewModel(
                            factory = DashboardViewModel.Factory(appContext, container)
                        )
                        DashboardScreen(
                            viewModel = vm,
                            onNavigateToDevices = { navigatePrimary(PrimaryDestination.DEVICES.route) },
                            onNavigateToPairing = { navController.navigate(ROUTE_PAIRING) },
                            onNavigateToShare = { navigatePrimary(PrimaryDestination.SHARE.route) },
                            onNavigateToAccessories = { navigatePrimary(PrimaryDestination.ACCESSORIES.route) },
                            onNavigateToSettings = { navigatePrimary(PrimaryDestination.SETTINGS.route) },
                            onOpenDeviceFinder = { showFinderDialog = true },
                            onShowSnackbar = showMessage
                        )
                    }

                    composable(PrimaryDestination.DEVICES.route) {
                        val vm: DevicesViewModel = viewModel(
                            factory = DevicesViewModel.Factory(container)
                        )
                        DevicesScreen(
                            viewModel = vm,
                            onOpenPairing = { navController.navigate(ROUTE_PAIRING) },
                            onOpenFinder = { showFinderDialog = true },
                            onShowSnackbar = showMessage
                        )
                    }

                    composable(PrimaryDestination.SHARE.route) {
                        val vm: SharingViewModel = viewModel(
                            factory = SharingViewModel.Factory(container)
                        )
                        SharingScreen(
                            viewModel = vm,
                            onOpenPairing = { navController.navigate(ROUTE_PAIRING) },
                            onShowSnackbar = showMessage
                        )
                    }

                    composable(PrimaryDestination.ACCESSORIES.route) {
                        val vm: BluetoothViewModel = viewModel(
                            factory = BluetoothViewModel.Factory(appContext)
                        )
                        AccessoriesScreen(viewModel = vm)
                    }

                    composable(PrimaryDestination.SETTINGS.route) {
                        val vm: SettingsViewModel = viewModel(
                            factory = SettingsViewModel.Factory(appContext, container)
                        )
                        SettingsScreen(
                            viewModel = vm,
                            onShowSnackbar = showMessage
                        )
                    }

                    composable(ROUTE_PAIRING) {
                        val vm: PairingViewModel = viewModel(
                            factory = PairingViewModel.Factory(container)
                        )
                        PairingScreen(
                            viewModel = vm,
                            onNavigateBack = { navController.popBackStack() },
                            onShowSnackbar = showMessage
                        )
                    }
                }
            }
        }
    }
}
