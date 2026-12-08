package com.melanie.ecosystem.feature.devices

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.di.AppContainer
import com.melanie.ecosystem.domain.DiscoveredDevice
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class DevicesUiState(
    val pairedDevices: List<PairedDeviceEntity> = emptyList(),
    val discoveredDevices: List<DiscoveredDevice> = emptyList(),
    val isDiscovering: Boolean = false,
    val discoveryStatus: String = "Ready"
)

class DevicesViewModel(
    private val container: AppContainer
) : ViewModel() {

    val uiState: StateFlow<DevicesUiState> = combine(
        container.repository.pairedDevicesFlow,
        container.nsdDiscoveryManager.discoveredDevices,
        container.nsdDiscoveryManager.isDiscovering,
        container.nsdDiscoveryManager.statusMessage
    ) { paired, discovered, scanning, status ->
        DevicesUiState(
            pairedDevices = paired,
            discoveredDevices = discovered,
            isDiscovering = scanning,
            discoveryStatus = status
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DevicesUiState()
    )

    fun startDiscovery() {
        viewModelScope.launch {
            val settings = container.preferences.getCurrentSettings()
            if (!settings.nsdEnabled) {
                return@launch
            }
            container.nsdDiscoveryManager.startDiscovery()
        }
    }

    fun stopDiscovery() {
        container.nsdDiscoveryManager.stopDiscovery()
    }

    fun pingDevice(device: PairedDeviceEntity, onResult: (String) -> Unit) {
        viewModelScope.launch {
            val result = container.repository.checkDeviceReachability(device)
            onResult(result.getOrElse { "Unreachable: ${it.message ?: "Timed out"}" })
        }
    }

    fun toggleClipboardTarget(device: PairedDeviceEntity, enabled: Boolean) {
        viewModelScope.launch {
            container.repository.setDeviceClipboardTarget(device.deviceId, enabled)
        }
    }

    fun removePairedDevice(deviceId: String, onDone: () -> Unit) {
        viewModelScope.launch {
            container.repository.removePairedDevice(deviceId)
            onDone()
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DevicesViewModel(container) as T
        }
    }
}
