package com.melanie.ecosystem.feature.dashboard

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.melanie.ecosystem.core.common.BatteryTelemetry
import com.melanie.ecosystem.core.common.HardwareInfo
import com.melanie.ecosystem.core.common.LocalNetworkInfo
import com.melanie.ecosystem.core.database.ActivityEventEntity
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

data class DashboardUiState(
    val hardwareInfo: HardwareInfo,
    val battery: BatteryTelemetry,
    val network: LocalNetworkInfo,
    val deviceDisplayName: String,
    val isServiceRunning: Boolean,
    val activePort: Int,
    val pairedCount: Int,
    val recentActivity: List<ActivityEventEntity>
)

class DashboardViewModel(
    private val appContext: Context,
    private val container: AppContainer
) : ViewModel() {

    private val batteryFlow = MutableStateFlow(container.deviceInfoProvider.getBatteryTelemetry())
    private val networkFlow = MutableStateFlow(container.deviceInfoProvider.getLocalNetworkInfo())

    private val batteryReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            batteryFlow.value = container.deviceInfoProvider.getBatteryTelemetry(intent)
            networkFlow.value = container.deviceInfoProvider.getLocalNetworkInfo()
        }
    }

    init {
        appContext.registerReceiver(batteryReceiver, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    }

    val uiState: StateFlow<DashboardUiState> = combine(
        batteryFlow,
        networkFlow,
        container.preferences.settingsFlow,
        EcosystemServerService.isRunning,
        EcosystemServerService.activePort,
        container.repository.pairedDevicesFlow,
        container.repository.recentActivityFlow
    ) { values ->
        val battery = values[0] as BatteryTelemetry
        val network = values[1] as LocalNetworkInfo
        val settings = values[2] as com.melanie.ecosystem.core.datastore.UserSettings
        val running = values[3] as Boolean
        val port = values[4] as Int
        @Suppress("UNCHECKED_CAST")
        val paired = values[5] as List<com.melanie.ecosystem.core.database.PairedDeviceEntity>
        @Suppress("UNCHECKED_CAST")
        val activity = values[6] as List<ActivityEventEntity>

        val hw = container.deviceInfoProvider.getHardwareInfo()
        DashboardUiState(
            hardwareInfo = hw,
            battery = battery,
            network = network,
            deviceDisplayName = settings.customDeviceName.ifBlank { hw.defaultDeviceName },
            isServiceRunning = running,
            activePort = port,
            pairedCount = paired.size,
            recentActivity = activity.take(8)
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = DashboardUiState(
            hardwareInfo = container.deviceInfoProvider.getHardwareInfo(),
            battery = batteryFlow.value,
            network = networkFlow.value,
            deviceDisplayName = container.deviceInfoProvider.getHardwareInfo().defaultDeviceName,
            isServiceRunning = EcosystemServerService.isRunning.value,
            activePort = EcosystemServerService.activePort.value,
            pairedCount = 0,
            recentActivity = emptyList()
        )
    )

    fun refreshTelemetry() {
        batteryFlow.value = container.deviceInfoProvider.getBatteryTelemetry()
        networkFlow.value = container.deviceInfoProvider.getLocalNetworkInfo()
    }

    fun toggleEcosystemService() {
        if (EcosystemServerService.isRunning.value) {
            EcosystemServerService.stop(appContext)
        } else {
            EcosystemServerService.start(appContext)
        }
    }

    override fun onCleared() {
        runCatching { appContext.unregisterReceiver(batteryReceiver) }
        super.onCleared()
    }

    class Factory(
        private val appContext: Context,
        private val container: AppContainer
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return DashboardViewModel(appContext.applicationContext, container) as T
        }
    }
}
