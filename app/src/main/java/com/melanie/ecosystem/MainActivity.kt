package com.melanie.ecosystem

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.melanie.ecosystem.core.common.PermissionUtils
import com.melanie.ecosystem.core.datastore.UserSettings
import com.melanie.ecosystem.core.designsystem.MelanieEcosystemTheme
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.navigation.MelanieMainApp
import kotlinx.coroutines.flow.first

class MainActivity : ComponentActivity() {

    private val initialPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        // Permissions updated; service can still run using local TCP sockets
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        val appContainer = (application as MelanieApplication).container

        setContent {
            val settings by appContainer.preferences.settingsFlow.collectAsStateWithLifecycle(
                initialValue = UserSettings()
            )

            LaunchedEffect(Unit) {
                val perms = PermissionUtils.requiredDiscoveryPermissions()
                if (perms.isNotEmpty()) {
                    initialPermissionLauncher.launch(perms.toTypedArray())
                }
                val currentSettings = appContainer.preferences.settingsFlow.first()
                if (currentSettings.autoStartServer) {
                    EcosystemServerService.start(applicationContext)
                }
            }

            MelanieEcosystemTheme(
                themeMode = settings.themeMode,
                dynamicColor = settings.dynamicColor
            ) {
                MelanieMainApp(
                    appContext = applicationContext,
                    container = appContainer
                )
            }
        }
    }
}
