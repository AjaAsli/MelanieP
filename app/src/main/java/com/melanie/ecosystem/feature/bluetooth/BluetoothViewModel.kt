package com.melanie.ecosystem.feature.bluetooth

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.melanie.ecosystem.core.common.PermissionUtils
import com.melanie.ecosystem.domain.BluetoothAccessoryItem
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class BluetoothUiState(
    val hasPermission: Boolean = false,
    val isBluetoothAvailable: Boolean = true,
    val isBluetoothEnabled: Boolean = false,
    val accessories: List<BluetoothAccessoryItem> = emptyList()
)

class BluetoothViewModel(
    private val appContext: Context
) : ViewModel() {

    private val bluetoothManager =
        appContext.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val adapter: BluetoothAdapter? = bluetoothManager?.adapter

    private val _uiState = MutableStateFlow(BluetoothUiState())
    val uiState: StateFlow<BluetoothUiState> = _uiState.asStateFlow()

    init {
        refresh()
    }

    @SuppressLint("MissingPermission")
    fun refresh() {
        val currentAdapter = adapter
        if (currentAdapter == null) {
            _uiState.value = BluetoothUiState(
                hasPermission = PermissionUtils.hasBluetoothConnectPermission(appContext),
                isBluetoothAvailable = false,
                isBluetoothEnabled = false,
                accessories = emptyList()
            )
            return
        }

        val permitted = PermissionUtils.hasBluetoothConnectPermission(appContext)
        if (!permitted) {
            _uiState.value = BluetoothUiState(
                hasPermission = false,
                isBluetoothAvailable = true,
                isBluetoothEnabled = currentAdapter.isEnabled,
                accessories = emptyList()
            )
            return
        }

        if (!currentAdapter.isEnabled) {
            _uiState.value = BluetoothUiState(
                hasPermission = true,
                isBluetoothAvailable = true,
                isBluetoothEnabled = false,
                accessories = emptyList()
            )
            return
        }

        val connectedA2dp = runCatching {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.A2DP).orEmpty()
        }.getOrDefault(emptyList()).map { it.address }.toSet()

        val connectedHeadset = runCatching {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.HEADSET).orEmpty()
        }.getOrDefault(emptyList()).map { it.address }.toSet()

        val connectedGatt = runCatching {
            bluetoothManager?.getConnectedDevices(BluetoothProfile.GATT).orEmpty()
        }.getOrDefault(emptyList()).map { it.address }.toSet()

        val bonded = runCatching { currentAdapter.bondedDevices.orEmpty() }.getOrDefault(emptySet())
        val items = bonded.map { device ->
            val profiles = mutableListOf<String>()
            if (device.address in connectedA2dp) profiles.add("Audio (A2DP)")
            if (device.address in connectedHeadset) profiles.add("Call (HFP)")
            if (device.address in connectedGatt) profiles.add("BLE / GATT")

            val isConnected = profiles.isNotEmpty() || isDeviceConnectedReflective(device)
            val battery = if (isConnected) readBatteryLevelIfSupported(device) else null

            BluetoothAccessoryItem(
                address = device.address,
                name = device.name?.takeIf { it.isNotBlank() } ?: device.address,
                categoryLabel = classifyDevice(device),
                isConnected = isConnected,
                batteryPercent = battery,
                supportedProfiles = profiles
            )
        }.sortedByDescending { it.isConnected }

        _uiState.value = BluetoothUiState(
            hasPermission = true,
            isBluetoothAvailable = true,
            isBluetoothEnabled = true,
            accessories = items
        )
    }

    @SuppressLint("MissingPermission")
    private fun classifyDevice(device: BluetoothDevice): String {
        val major = device.bluetoothClass?.majorDeviceClass
        val deviceClass = device.bluetoothClass?.deviceClass
        return when {
            deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HEADPHONES -> "Headphones"
            deviceClass == BluetoothClass.Device.AUDIO_VIDEO_WEARABLE_HEADSET ||
                deviceClass == BluetoothClass.Device.AUDIO_VIDEO_HANDSFREE -> "Earbuds / Headset"
            major == BluetoothClass.Device.Major.WEARABLE -> "Smartwatch / Wearable"
            major == BluetoothClass.Device.Major.AUDIO_VIDEO -> "Audio Accessory"
            major == BluetoothClass.Device.Major.PERIPHERAL -> "Peripheral"
            else -> "Bluetooth Device"
        }
    }

    private fun isDeviceConnectedReflective(device: BluetoothDevice): Boolean {
        return runCatching {
            val method = device.javaClass.getMethod("isConnected")
            method.invoke(device) as? Boolean ?: false
        }.getOrDefault(false)
    }

    /**
     * Returns 0..100 only when Android genuinely exposes a battery level; otherwise null.
     */
    private fun readBatteryLevelIfSupported(device: BluetoothDevice): Int? {
        return runCatching {
            val method = device.javaClass.getMethod("getBatteryLevel")
            val level = method.invoke(device) as? Int ?: -1
            if (level in 0..100) level else null
        }.getOrNull()
    }

    class Factory(private val appContext: Context) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return BluetoothViewModel(appContext.applicationContext) as T
        }
    }
}
