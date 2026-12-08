package com.melanie.ecosystem.data

import android.net.Uri
import com.melanie.ecosystem.core.common.DeviceInfoProvider
import com.melanie.ecosystem.core.database.ActivityEventDao
import com.melanie.ecosystem.core.database.ActivityEventEntity
import com.melanie.ecosystem.core.database.PairedDeviceDao
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.core.database.TransferRecordDao
import com.melanie.ecosystem.core.database.TransferRecordEntity
import com.melanie.ecosystem.core.datastore.EcosystemPreferences
import com.melanie.ecosystem.core.network.EcosystemClient
import com.melanie.ecosystem.core.network.EcosystemServerService
import com.melanie.ecosystem.core.security.CryptoManager
import com.melanie.ecosystem.core.security.PairingPayload
import kotlinx.coroutines.flow.Flow
import java.util.concurrent.ConcurrentHashMap

class EcosystemRepository(
    private val deviceInfoProvider: DeviceInfoProvider,
    private val cryptoManager: CryptoManager,
    private val preferences: EcosystemPreferences,
    private val pairedDeviceDao: PairedDeviceDao,
    private val transferRecordDao: TransferRecordDao,
    private val activityEventDao: ActivityEventDao,
    private val client: EcosystemClient
) {
    // Active one-time pairing tokens mapped to expiration timestamp (5 minutes)
    private val activeLocalPairingTokens = ConcurrentHashMap<String, Long>()

    val pairedDevicesFlow: Flow<List<PairedDeviceEntity>> = pairedDeviceDao.observeAll()
    val transferHistoryFlow: Flow<List<TransferRecordEntity>> = transferRecordDao.observeRecent()
    val recentActivityFlow: Flow<List<ActivityEventEntity>> = activityEventDao.observeRecent()

    suspend fun generateLocalPairingPayload(): Result<PairingPayload> = runCatching {
        val netInfo = deviceInfoProvider.getLocalNetworkInfo()
        val host = netInfo.primaryIpv4
            ?: throw IllegalStateException("Connect to Wi-Fi or local hotspot before generating a pairing QR code")

        val settings = preferences.getCurrentSettings()
        val hw = deviceInfoProvider.getHardwareInfo()
        val displayName = settings.customDeviceName.ifBlank { hw.defaultDeviceName }
        val port = if (EcosystemServerService.isRunning.value) {
            EcosystemServerService.activePort.value
        } else {
            settings.serverPort
        }

        val token = cryptoManager.generateRandomTokenHex(16)
        val now = System.currentTimeMillis()
        // Prune expired tokens
        activeLocalPairingTokens.entries.removeIf { it.value < now }
        activeLocalPairingTokens[token] = now + 5 * 60 * 1000L

        PairingPayload(
            version = 1,
            deviceId = cryptoManager.getLocalDeviceId(),
            deviceName = displayName,
            manufacturer = hw.manufacturer,
            model = hw.model,
            host = host,
            port = port,
            identityPublicKeyBase64 = cryptoManager.getIdentityPublicKeyBase64(),
            pairingToken = token,
            createdAtMillis = now
        )
    }

    fun consumeLocalPairingToken(token: String): Boolean {
        if (token.isBlank()) return false
        val expiry = activeLocalPairingTokens.remove(token) ?: return false
        return System.currentTimeMillis() <= expiry
    }

    suspend fun removePairedDevice(deviceId: String) {
        val existing = pairedDeviceDao.getById(deviceId)
        pairedDeviceDao.deleteById(deviceId)
        preferences.removeEncryptedPeerSharedSecret(deviceId)
        if (existing != null) {
            activityEventDao.insert(
                ActivityEventEntity(
                    category = "PAIRING",
                    title = "Removed ${existing.deviceName}",
                    detail = "Revoked device trust and cryptographic key",
                    timestampMillis = System.currentTimeMillis()
                )
            )
            activityEventDao.trimOld()
        }
    }

    suspend fun setDeviceClipboardTarget(deviceId: String, enabled: Boolean) {
        pairedDeviceDao.setClipboardTarget(deviceId, enabled)
    }

    suspend fun checkDeviceReachability(device: PairedDeviceEntity): Result<String> {
        return client.pingDevice(device)
    }

    suspend fun sendFiles(
        peer: PairedDeviceEntity,
        uris: List<Uri>
    ) {
        for (uri in uris) {
            client.sendFileToPeer(peer, uri)
        }
    }

    suspend fun retryTransfer(
        peer: PairedDeviceEntity,
        uri: Uri,
        transferId: String
    ) {
        client.sendFileToPeer(peer, uri, existingTransferId = transferId)
    }

    suspend fun ringPairedDevice(peer: PairedDeviceEntity): Result<String> {
        return client.sendRingRequest(peer)
    }

    suspend fun clearTransferHistory() {
        transferRecordDao.clearAll()
    }
}
