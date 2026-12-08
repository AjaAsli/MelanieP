package com.melanie.ecosystem.feature.sharing

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.core.database.TransferRecordEntity
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.di.AppContainer
import com.melanie.ecosystem.domain.ActiveTransferItem
import com.melanie.ecosystem.domain.ClipboardSyncState
import com.melanie.ecosystem.domain.TransferDirection
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SharingUiState(
    val pairedDevices: List<PairedDeviceEntity> = emptyList(),
    val selectedPeerId: String? = null,
    val activeTransfers: List<ActiveTransferItem> = emptyList(),
    val transferHistory: List<TransferRecordEntity> = emptyList(),
    val clipboardState: ClipboardSyncState = ClipboardSyncState(null, null, null, null, "Ready")
)

class SharingViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val selectedPeerIdFlow = MutableStateFlow<String?>(null)

    val uiState: StateFlow<SharingUiState> = combine(
        container.repository.pairedDevicesFlow,
        selectedPeerIdFlow,
        container.client.activeTransfers,
        EcosystemServerService.incomingTransfers,
        container.repository.transferHistoryFlow,
        container.clipboardSyncManager.state
    ) { values ->
        @Suppress("UNCHECKED_CAST")
        val paired = values[0] as List<PairedDeviceEntity>
        val selectedId = values[1] as String?
        @Suppress("UNCHECKED_CAST")
        val outgoing = values[2] as List<ActiveTransferItem>
        @Suppress("UNCHECKED_CAST")
        val incoming = values[3] as List<ActiveTransferItem>
        @Suppress("UNCHECKED_CAST")
        val history = values[4] as List<TransferRecordEntity>
        val clipboard = values[5] as ClipboardSyncState

        val effectiveSelected = selectedId?.takeIf { id -> paired.any { it.deviceId == id } }
            ?: paired.firstOrNull()?.deviceId

        SharingUiState(
            pairedDevices = paired,
            selectedPeerId = effectiveSelected,
            activeTransfers = (outgoing + incoming),
            transferHistory = history,
            clipboardState = clipboard
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = SharingUiState()
    )

    fun selectPeer(deviceId: String) {
        selectedPeerIdFlow.value = deviceId
    }

    fun sendFiles(uris: List<Uri>, onMessage: (String) -> Unit) {
        val state = uiState.value
        val peer = state.pairedDevices.firstOrNull { it.deviceId == state.selectedPeerId }
        if (peer == null) {
            onMessage("Pair and select a target device first")
            return
        }
        if (uris.isEmpty()) return

        viewModelScope.launch {
            container.repository.sendFiles(peer, uris)
        }
    }

    fun cancelTransfer(item: ActiveTransferItem) {
        if (item.direction == TransferDirection.OUTGOING) {
            container.client.cancelTransfer(item.transferId)
        } else {
            EcosystemServerService.cancelIncomingTransfer(item.transferId)
        }
    }

    fun retryTransfer(item: ActiveTransferItem, onMessage: (String) -> Unit) {
        val uri = item.sourceUri
        val peer = uiState.value.pairedDevices.firstOrNull { it.deviceId == item.peerDeviceId }
        if (uri == null || peer == null) {
            onMessage("Original file URI or peer is no longer available")
            return
        }
        viewModelScope.launch {
            container.repository.retryTransfer(peer, uri, item.transferId)
        }
    }

    fun pushClipboardNow(onMessage: (String) -> Unit) {
        viewModelScope.launch {
            val res = container.clipboardSyncManager.pushCurrentClipboardToTrustedPeers()
            res.onSuccess { count ->
                onMessage("Clipboard pushed to $count trusted device(s)")
            }.onFailure { err ->
                onMessage(err.message ?: "Clipboard push failed")
            }
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return SharingViewModel(container) as T
        }
    }
}
