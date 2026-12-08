package com.melanie.ecosystem.feature.finder

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.di.AppContainer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class FinderUiState(
    val pairedDevices: List<PairedDeviceEntity> = emptyList(),
    val isSending: Boolean = false,
    val statusMessage: String? = null
)

class FinderViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val isSendingFlow = MutableStateFlow(false)
    private val statusFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<FinderUiState> = combine(
        container.repository.pairedDevicesFlow,
        isSendingFlow,
        statusFlow
    ) { devices, sending, status ->
        FinderUiState(
            pairedDevices = devices,
            isSending = sending,
            statusMessage = status
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = FinderUiState()
    )

    fun ringDevice(device: PairedDeviceEntity) {
        viewModelScope.launch {
            isSendingFlow.value = true
            statusFlow.value = "Sending ring alert to ${device.deviceName}..."
            val result = container.repository.ringPairedDevice(device)
            isSendingFlow.value = false
            statusFlow.value = result.getOrElse {
                "Failed: ${it.message ?: "Device unreachable"}"
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return FinderViewModel(container) as T
        }
    }
}
