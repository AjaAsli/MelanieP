package com.melanie.ecosystem.domain

import android.net.Uri
import kotlinx.coroutines.CompletableDeferred

data class DiscoveredDevice(
    val serviceName: String,
    val deviceId: String?,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val host: String,
    val port: Int,
    val isAlreadyPaired: Boolean
)

data class PairingApprovalRequest(
    val peerDeviceId: String,
    val peerDeviceName: String,
    val peerManufacturer: String,
    val peerModel: String,
    val peerHost: String,
    val sasCode: String,
    val decision: CompletableDeferred<Boolean>
)

data class IncomingTransferPrompt(
    val transferId: String,
    val peerDeviceName: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val decision: CompletableDeferred<Boolean>
)

data class RemoteRingAlert(
    val requesterDeviceName: String,
    val receivedAtMillis: Long
)

enum class TransferDirection {
    OUTGOING, INCOMING
}

enum class TransferState {
    PREPARING,
    WAITING_APPROVAL,
    IN_PROGRESS,
    COMPLETED,
    FAILED,
    CANCELLED
}

data class ActiveTransferItem(
    val transferId: String,
    val peerDeviceId: String,
    val peerDeviceName: String,
    val fileName: String,
    val mimeType: String,
    val sourceUri: Uri?,
    val totalBytes: Long,
    val transferredBytes: Long,
    val speedBytesPerSec: Long,
    val etaSeconds: Long,
    val direction: TransferDirection,
    val state: TransferState,
    val errorMessage: String? = null
) {
    val progressFraction: Float
        get() = if (totalBytes > 0L) (transferredBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
}

data class BluetoothAccessoryItem(
    val address: String,
    val name: String,
    val categoryLabel: String,
    val isConnected: Boolean,
    val batteryPercent: Int?, // null = unavailable / not reported by accessory (distinct from 0%)
    val supportedProfiles: List<String>
)

data class ClipboardSyncState(
    val lastTextPreview: String?,
    val lastDirection: String?, // "Sent" or "Received"
    val lastPeerName: String?,
    val lastSyncedAtMillis: Long?,
    val statusMessage: String
)
