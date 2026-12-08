package com.melanie.ecosystem.feature.settings

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.melanie.ecosystem.core.common.HardwareInfo
import com.melanie.ecosystem.core.common.PermissionStatusItem
import com.melanie.ecosystem.core.common.PermissionUtils
import com.melanie.ecosystem.core.datastore.ThemeMode
import com.melanie.ecosystem.core.datastore.UserSettings
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SettingsUiState(
    val settings: UserSettings = UserSettings(),
    val hardwareInfo: HardwareInfo,
    val permissions: List<PermissionStatusItem> = emptyList()
)

class SettingsViewModel(
    private val appContext: Context,
    private val container: AppContainer
) : ViewModel() {

    private val permissionsFlow = MutableStateFlow(PermissionUtils.inspectAllRelevantPermissions(appContext))

    val uiState: StateFlow<SettingsUiState> = combine(
        container.preferences.settingsFlow,
        permissionsFlow
    ) { settings, perms ->
        SettingsUiState(
            settings = settings,
            hardwareInfo = container.deviceInfoProvider.getHardwareInfo(),
            permissions = perms
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SettingsUiState(
            settings = UserSettings(),
            hardwareInfo = container.deviceInfoProvider.getHardwareInfo(),
            permissions = permissionsFlow.value
        )
    )

    fun refreshPermissions() {
        permissionsFlow.value = PermissionUtils.inspectAllRelevantPermissions(appContext)
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { container.preferences.setThemeMode(mode) }
    }

    fun setDynamicColor(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setDynamicColor(enabled) }
    }

    fun setCustomDeviceName(name: String) {
        viewModelScope.launch {
            container.preferences.setCustomDeviceName(name)
            if (EcosystemServerService.isRunning.value) {
                val hw = container.deviceInfoProvider.getHardwareInfo()
                val effective = name.trim().ifBlank { hw.defaultDeviceName }
                container.nsdDiscoveryManager.registerService(effective, EcosystemServerService.activePort.value)
            }
        }
    }

    fun setAutoStartServer(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setAutoStartServer(enabled) }
    }

    fun setNsdEnabled(enabled: Boolean) {
        viewModelScope.launch {
            container.preferences.setNsdEnabled(enabled)
            if (!enabled) {
                container.nsdDiscoveryManager.stopDiscovery()
                container.nsdDiscoveryManager.unregisterService()
            } else if (EcosystemServerService.isRunning.value) {
                val settings = container.preferences.getCurrentSettings()
                val hw = container.deviceInfoProvider.getHardwareInfo()
                val name = settings.customDeviceName.ifBlank { hw.defaultDeviceName }
                container.nsdDiscoveryManager.registerService(name, EcosystemServerService.activePort.value)
            }
        }
    }

    fun setRequireTransferApproval(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setRequireIncomingTransferApproval(enabled) }
    }

    fun setClipboardSyncEnabled(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setClipboardSyncEnabled(enabled) }
    }

    fun setAllowRemoteRing(enabled: Boolean) {
        viewModelScope.launch { container.preferences.setAllowRemoteRing(enabled) }
    }

    fun clearTransferHistory(onDone: () -> Unit) {
        viewModelScope.launch {
            container.repository.clearTransferHistory()
            onDone()
        }
    }

    class Factory(
        private val appContext: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SettingsViewModel(appContext.applicationContext, container) as T
        }
    }
}
