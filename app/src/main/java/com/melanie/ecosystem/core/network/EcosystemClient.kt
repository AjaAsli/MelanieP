package com.melanie.ecosystem.core.network

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.melanie.ecosystem.core.common.DeviceInfoProvider
import com.melanie.ecosystem.core.common.FormatUtils
import com.melanie.ecosystem.core.common.ProtocolConstants
import com.melanie.ecosystem.core.database.ActivityEventDao
import com.melanie.ecosystem.core.database.ActivityEventEntity
import com.melanie.ecosystem.core.database.PairedDeviceDao
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.core.database.TransferRecordDao
import com.melanie.ecosystem.core.database.TransferRecordEntity
import com.melanie.ecosystem.core.datastore.EcosystemPreferences
import com.melanie.ecosystem.core.security.CryptoManager
import com.melanie.ecosystem.core.security.PairingPayload
import com.melanie.ecosystem.core.security.SecurityPureCrypto
import com.melanie.ecosystem.domain.ActiveTransferItem
import com.melanie.ecosystem.domain.TransferDirection
import com.melanie.ecosystem.domain.TransferState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

class EcosystemClient(
    private val context: Context,
    private val deviceInfoProvider: DeviceInfoProvider,
    private val cryptoManager: CryptoManager,
    private val preferences: EcosystemPreferences,
    private val pairedDeviceDao: PairedDeviceDao,
    private val transferRecordDao: TransferRecordDao,
    private val activityEventDao: ActivityEventDao
) {
    private val _activeTransfers = MutableStateFlow<List<ActiveTransferItem>>(emptyList())
    val activeTransfers: StateFlow<List<ActiveTransferItem>> = _activeTransfers.asStateFlow()

    private val cancelledTransfers = ConcurrentHashMap.newKeySet<String>()

    fun cancelTransfer(transferId: String) {
        cancelledTransfers.add(transferId)
        updateTransferItem(transferId) {
            it.copy(state = TransferState.CANCELLED, errorMessage = "Cancelled by user")
        }
    }

    suspend fun pairWithPayload(
        payload: PairingPayload,
        onConfirmSas: suspend (sasCode: String, peerName: String) -> Boolean
    ): Result<PairedDeviceEntity> = withContext(Dispatchers.IO) {
        runCatching {
            require(!payload.isExpired()) { "Pairing code has expired. Generate a fresh QR code." }
            val localId = cryptoManager.getLocalDeviceId()
            require(payload.deviceId != localId) { "Cannot pair a device with itself." }

            val hw = deviceInfoProvider.getHardwareInfo()
            val settings = preferences.getCurrentSettings()
            val localName = settings.customDeviceName.ifBlank { hw.defaultDeviceName }
            val localIdentityPubB64 = cryptoManager.getIdentityPublicKeyBase64()

            val ephemeralKp = cryptoManager.generateEphemeralEcKeyPair()
            val ephemeralPubB64 = SecurityPureCrypto.encodePublicKeyBase64(ephemeralKp.public)
            val nonceA = cryptoManager.generateRandomTokenHex(16)

            val signedTranscript = (
                "PAIR_HELLO|" +
                    "$localId|$ephemeralPubB64|$nonceA|${payload.pairingToken}"
                ).toByteArray(StandardCharsets.UTF_8)
            val sigA = Base64.getEncoder().encodeToString(cryptoManager.signWithIdentity(signedTranscript))

            val helloJson = JSONObject().apply {
                put("deviceId", localId)
                put("deviceName", localName)
                put("manufacturer", hw.manufacturer)
                put("model", hw.model)
                put("identityPub", localIdentityPubB64)
                put("ephemeralPub", ephemeralPubB64)
                put("nonce", nonceA)
                put("token", payload.pairingToken)
                put("sig", sigA)
            }

            openSocket(payload.host, payload.port).use { socket ->
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

                ProtocolFrame.writeTo(
                    output,
                    ProtocolConstants.TYPE_PAIR_HELLO,
                    helloJson.toString().toByteArray(StandardCharsets.UTF_8)
                )

                val responseFrame = ProtocolFrame.readFrom(input)
                if (responseFrame.type == ProtocolConstants.TYPE_ERROR) {
                    val err = String(responseFrame.payload, StandardCharsets.UTF_8)
                    throw IllegalStateException("Peer rejected pairing: $err")
                }
                require(responseFrame.type == ProtocolConstants.TYPE_PAIR_RESPONSE) {
                    "Unexpected pairing response frame"
                }

                val respJson = JSONObject(String(responseFrame.payload, StandardCharsets.UTF_8))
                val peerId = respJson.getString("deviceId")
                val peerIdentityPubB64 = respJson.getString("identityPub")
                val peerEphemeralPubB64 = respJson.getString("ephemeralPub")
                val nonceB = respJson.getString("nonce")
                val sigB64 = respJson.getString("sig")

                require(peerId == payload.deviceId) { "Peer device ID mismatch" }
                require(peerIdentityPubB64 == payload.identityPublicKeyBase64) { "Peer identity key mismatch" }
                require(cryptoManager.checkAndRecordNonce(nonceB)) { "Replayed peer nonce detected" }

                val peerTranscript = (
                    "PAIR_RESP|" +
                        "$peerId|$peerEphemeralPubB64|$nonceB|$nonceA|${payload.pairingToken}"
                    ).toByteArray(StandardCharsets.UTF_8)
                val sigBytes = Base64.getDecoder().decode(sigB64)
                require(cryptoManager.verifyPeerSignature(peerIdentityPubB64, peerTranscript, sigBytes)) {
                    "Invalid peer ECDSA signature"
                }

                val peerEphemeralPub = SecurityPureCrypto.decodeEcPublicKey(peerEphemeralPubB64)
                val sharedSecret = cryptoManager.computeEcdhSharedSecret(ephemeralKp.private, peerEphemeralPub)
                val salt = SecurityPureCrypto.sha256Hex(
                    (nonceA + nonceB).toByteArray(StandardCharsets.UTF_8)
                ).toByteArray(StandardCharsets.UTF_8)
                val sessionKey = cryptoManager.deriveSessionKey(sharedSecret, salt)

                val sasCode = cryptoManager.computeSasCode(
                    ephemeralPub1 = ephemeralKp.public.encoded,
                    ephemeralPub2 = peerEphemeralPub.encoded,
                    identityPub1 = cryptoManager.getIdentityPublicKey().encoded,
                    identityPub2 = SecurityPureCrypto.decodeEcPublicKey(peerIdentityPubB64).encoded
                )

                val confirmed = onConfirmSas(sasCode, payload.deviceName)
                val confirmJson = JSONObject().apply {
                    put("approved", confirmed)
                    put("sas", sasCode)
                }.toString().toByteArray(StandardCharsets.UTF_8)

                val encryptedConfirm = cryptoManager.encryptTransport(sessionKey, confirmJson)
                ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_PAIR_CONFIRM, encryptedConfirm)

                if (!confirmed) {
                    throw IllegalStateException("SAS verification declined by user")
                }

                val ackFrame = ProtocolFrame.readFrom(input)
                if (ackFrame.type == ProtocolConstants.TYPE_ERROR) {
                    throw IllegalStateException(String(ackFrame.payload, StandardCharsets.UTF_8))
                }
                require(ackFrame.type == ProtocolConstants.TYPE_ACK) { "Pairing not confirmed by peer" }

                val now = System.currentTimeMillis()
                val entity = PairedDeviceEntity(
                    deviceId = payload.deviceId,
                    deviceName = payload.deviceName,
                    manufacturer = payload.manufacturer,
                    model = payload.model,
                    lastHost = payload.host,
                    lastPort = payload.port,
                    identityPublicKeyBase64 = payload.identityPublicKeyBase64,
                    pairedAtMillis = now,
                    lastSeenMillis = now,
                    isClipboardTarget = true
                )
                preferences.saveEncryptedPeerSharedSecret(entity.deviceId, sessionKey, cryptoManager)
                pairedDeviceDao.upsert(entity)
                activityEventDao.insert(
                    ActivityEventEntity(
                        category = "PAIRING",
                        title = "Paired with ${entity.deviceName}",
                        detail = "SAS $sasCode verified over local network",
                        timestampMillis = now
                    )
                )
                activityEventDao.trimOld()
                entity
            }
        }
    }

    suspend fun pingDevice(peer: PairedDeviceEntity): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionKey = requireSessionKey(peer.deviceId)
            val started = System.currentTimeMillis()
            openSocket(peer.lastHost, peer.lastPort).use { socket ->
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                sendAuthenticatedEnvelope(output, peer.deviceId, sessionKey, ProtocolConstants.TYPE_PING, "PING".toByteArray())
                val resp = ProtocolFrame.readFrom(input)
                if (resp.type == ProtocolConstants.TYPE_ERROR) {
                    throw IllegalStateException(String(resp.payload, StandardCharsets.UTF_8))
                }
                require(resp.type == ProtocolConstants.TYPE_PONG) { "Unexpected response to ping" }
                val elapsed = System.currentTimeMillis() - started
                pairedDeviceDao.updateEndpoint(peer.deviceId, peer.lastHost, peer.lastPort, System.currentTimeMillis())
                "Reachable (${elapsed}ms)"
            }
        }
    }

    suspend fun sendFileToPeer(
        peer: PairedDeviceEntity,
        uri: Uri,
        existingTransferId: String? = null
    ) = withContext(Dispatchers.IO) {
        val transferId = existingTransferId ?: UUID.randomUUID().toString()
        cancelledTransfers.remove(transferId)

        val meta = queryUriMetadata(uri)
        val sanitizedName = FormatUtils.sanitizeFileName(meta.fileName)

        upsertTransferItem(
            ActiveTransferItem(
                transferId = transferId,
                peerDeviceId = peer.deviceId,
                peerDeviceName = peer.deviceName,
                fileName = sanitizedName,
                mimeType = meta.mimeType,
                sourceUri = uri,
                totalBytes = meta.sizeBytes,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                direction = TransferDirection.OUTGOING,
                state = TransferState.PREPARING
            )
        )

        var computedSha256: String? = null
        try {
            val sessionKey = requireSessionKey(peer.deviceId)
            val (actualSize, sha256Hex) = computeUriSizeAndSha256(uri)
            computedSha256 = sha256Hex

            if (cancelledTransfers.contains(transferId)) {
                throw CancellationException("Cancelled")
            }

            updateTransferItem(transferId) {
                it.copy(totalBytes = actualSize, state = TransferState.WAITING_APPROVAL)
            }

            openSocket(peer.lastHost, peer.lastPort).use { socket ->
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))

                val offerJson = JSONObject().apply {
                    put("transferId", transferId)
                    put("fileName", sanitizedName)
                    put("fileSize", actualSize)
                    put("mimeType", meta.mimeType)
                    put("sha256", sha256Hex)
                }.toString().toByteArray(StandardCharsets.UTF_8)

                sendAuthenticatedEnvelope(output, peer.deviceId, sessionKey, ProtocolConstants.TYPE_FILE_OFFER, offerJson)

                val decisionFrame = ProtocolFrame.readFrom(input)
                if (decisionFrame.type == ProtocolConstants.TYPE_FILE_REJECT || decisionFrame.type == ProtocolConstants.TYPE_ERROR) {
                    val reason = runCatching {
                        String(cryptoManager.decryptTransport(sessionKey, decisionFrame.payload), StandardCharsets.UTF_8)
                    }.getOrElse { String(decisionFrame.payload, StandardCharsets.UTF_8) }
                    throw IllegalStateException(reason.ifBlank { "Transfer declined by ${peer.deviceName}" })
                }
                require(decisionFrame.type == ProtocolConstants.TYPE_FILE_ACCEPT) {
                    "Peer did not accept file transfer"
                }

                updateTransferItem(transferId) { it.copy(state = TransferState.IN_PROGRESS) }

                val startTime = System.currentTimeMillis()
                var sentBytes = 0L
                val buffer = ByteArray(ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
                var chunkIndex = 0

                context.contentResolver.openInputStream(uri)?.use { rawStream ->
                    val stream = BufferedInputStream(rawStream, ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
                    while (true) {
                        if (cancelledTransfers.contains(transferId)) {
                            sendAuthenticatedEnvelope(
                                output,
                                peer.deviceId,
                                sessionKey,
                                ProtocolConstants.TYPE_FILE_CANCEL,
                                transferId.toByteArray(StandardCharsets.UTF_8)
                            )
                            throw CancellationException("Transfer cancelled")
                        }
                        val read = stream.read(buffer)
                        if (read <= 0) break
                        val chunkData = if (read == buffer.size) buffer else buffer.copyOf(read)
                        val aad = "$transferId:$chunkIndex".toByteArray(StandardCharsets.UTF_8)
                        val encryptedChunk = cryptoManager.encryptTransport(sessionKey, chunkData, aad)
                        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_FILE_CHUNK, encryptedChunk)

                        sentBytes += read
                        chunkIndex++
                        val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                        val speed = (sentBytes / elapsedSec).toLong()
                        val remaining = (actualSize - sentBytes).coerceAtLeast(0L)
                        val eta = if (speed > 0L) remaining / speed else 0L

                        updateTransferItem(transferId) {
                            it.copy(
                                transferredBytes = sentBytes,
                                speedBytesPerSec = speed,
                                etaSeconds = eta
                            )
                        }
                    }
                } ?: throw IllegalStateException("Unable to open selected file stream")

                val completePayload = JSONObject().apply {
                    put("transferId", transferId)
                    put("sha256", sha256Hex)
                    put("chunks", chunkIndex)
                }.toString().toByteArray(StandardCharsets.UTF_8)
                val encryptedComplete = cryptoManager.encryptTransport(sessionKey, completePayload)
                ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_FILE_COMPLETE, encryptedComplete)

                val finalAck = ProtocolFrame.readFrom(input)
                if (finalAck.type == ProtocolConstants.TYPE_ERROR) {
                    throw IllegalStateException(String(finalAck.payload, StandardCharsets.UTF_8))
                }
                require(finalAck.type == ProtocolConstants.TYPE_ACK) { "Missing final integrity acknowledgement" }

                updateTransferItem(transferId) {
                    it.copy(
                        transferredBytes = actualSize,
                        state = TransferState.COMPLETED,
                        etaSeconds = 0L
                    )
                }

                val now = System.currentTimeMillis()
                transferRecordDao.upsert(
                    TransferRecordEntity(
                        transferId = transferId,
                        peerDeviceId = peer.deviceId,
                        peerDeviceName = peer.deviceName,
                        fileName = sanitizedName,
                        fileSizeBytes = actualSize,
                        direction = "OUTGOING",
                        status = "COMPLETED",
                        sha256Hex = sha256Hex,
                        savedLocation = null,
                        errorMessage = null,
                        timestampMillis = now
                    )
                )
                activityEventDao.insert(
                    ActivityEventEntity(
                        category = "TRANSFER",
                        title = "Sent $sanitizedName",
                        detail = "To ${peer.deviceName} (${FormatUtils.formatBytes(actualSize)})",
                        timestampMillis = now
                    )
                )
                activityEventDao.trimOld()
            }
        } catch (ce: CancellationException) {
            updateTransferItem(transferId) {
                it.copy(state = TransferState.CANCELLED, errorMessage = "Cancelled")
            }
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    peerDeviceId = peer.deviceId,
                    peerDeviceName = peer.deviceName,
                    fileName = sanitizedName,
                    fileSizeBytes = meta.sizeBytes,
                    direction = "OUTGOING",
                    status = "CANCELLED",
                    sha256Hex = computedSha256,
                    savedLocation = null,
                    errorMessage = "Cancelled by user",
                    timestampMillis = System.currentTimeMillis()
                )
            )
        } catch (e: Exception) {
            val msg = e.message ?: "Transfer failed"
            updateTransferItem(transferId) {
                it.copy(state = TransferState.FAILED, errorMessage = msg)
            }
            transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    peerDeviceId = peer.deviceId,
                    peerDeviceName = peer.deviceName,
                    fileName = sanitizedName,
                    fileSizeBytes = meta.sizeBytes,
                    direction = "OUTGOING",
                    status = "FAILED",
                    sha256Hex = computedSha256,
                    savedLocation = null,
                    errorMessage = msg,
                    timestampMillis = System.currentTimeMillis()
                )
            )
        }
    }

    suspend fun sendClipboardText(
        peer: PairedDeviceEntity,
        text: String,
        sha256Hex: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionKey = requireSessionKey(peer.deviceId)
            val payload = JSONObject().apply {
                put("text", text)
                put("sha256", sha256Hex)
                put("ts", System.currentTimeMillis())
            }.toString().toByteArray(StandardCharsets.UTF_8)

            openSocket(peer.lastHost, peer.lastPort).use { socket ->
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                sendAuthenticatedEnvelope(output, peer.deviceId, sessionKey, ProtocolConstants.TYPE_CLIPBOARD_PUSH, payload)
                val ack = ProtocolFrame.readFrom(input)
                if (ack.type == ProtocolConstants.TYPE_ERROR) {
                    throw IllegalStateException(String(ack.payload, StandardCharsets.UTF_8))
                }
                require(ack.type == ProtocolConstants.TYPE_ACK) { "Clipboard push not acknowledged" }
            }
        }
    }

    suspend fun sendRingRequest(peer: PairedDeviceEntity): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            val sessionKey = requireSessionKey(peer.deviceId)
            val settings = preferences.getCurrentSettings()
            val hw = deviceInfoProvider.getHardwareInfo()
            val requesterName = settings.customDeviceName.ifBlank { hw.defaultDeviceName }
            val payload = JSONObject().apply {
                put("requesterName", requesterName)
                put("ts", System.currentTimeMillis())
            }.toString().toByteArray(StandardCharsets.UTF_8)

            openSocket(peer.lastHost, peer.lastPort).use { socket ->
                val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
                val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
                sendAuthenticatedEnvelope(output, peer.deviceId, sessionKey, ProtocolConstants.TYPE_FINDER_RING, payload)
                val resp = ProtocolFrame.readFrom(input)
                if (resp.type == ProtocolConstants.TYPE_ERROR) {
                    throw IllegalStateException(String(resp.payload, StandardCharsets.UTF_8))
                }
                require(resp.type == ProtocolConstants.TYPE_ACK) { "Device did not acknowledge ring alert" }
                activityEventDao.insert(
                    ActivityEventEntity(
                        category = "FINDER",
                        title = "Rang ${peer.deviceName}",
                        detail = "Remote finder alert triggered",
                        timestampMillis = System.currentTimeMillis()
                    )
                )
                activityEventDao.trimOld()
                "Ring alert triggered on ${peer.deviceName}"
            }
        }
    }

    private suspend fun requireSessionKey(peerDeviceId: String): ByteArray {
        return preferences.getDecryptedPeerSharedSecret(peerDeviceId, cryptoManager)
            ?: throw IllegalStateException("Missing session key for device. Please re-pair.")
    }

    private fun sendAuthenticatedEnvelope(
        output: DataOutputStream,
        targetPeerId: String,
        sessionKey: ByteArray,
        frameType: Byte,
        innerPlaintext: ByteArray
    ) {
        val localId = cryptoManager.getLocalDeviceId()
        val encrypted = cryptoManager.encryptTransport(sessionKey, innerPlaintext)
        val envelope = JSONObject().apply {
            put("senderId", localId)
            put("targetId", targetPeerId)
            put("cipher", Base64.getEncoder().encodeToString(encrypted))
        }.toString().toByteArray(StandardCharsets.UTF_8)
        ProtocolFrame.writeTo(output, frameType, envelope)
    }

    private fun openSocket(host: String, port: Int): Socket {
        return Socket().apply {
            connect(InetSocketAddress(host, port), ProtocolConstants.SOCKET_CONNECT_TIMEOUT_MS)
            soTimeout = ProtocolConstants.SOCKET_READ_TIMEOUT_MS
        }
    }

    private data class UriMetadata(val fileName: String, val sizeBytes: Long, val mimeType: String)

    private fun queryUriMetadata(uri: Uri): UriMetadata {
        var name = "file_${System.currentTimeMillis()}"
        var size = 0L
        context.contentResolver.query(uri, null, null, null, null)?.use { cursor ->
            if (cursor.moveToFirst()) {
                val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (nameIdx >= 0) name = cursor.getString(nameIdx) ?: name
                if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) size = cursor.getLong(sizeIdx)
            }
        }
        val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
        return UriMetadata(name, size, mime)
    }

    private fun computeUriSizeAndSha256(uri: Uri): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
        var total = 0L
        context.contentResolver.openInputStream(uri)?.use { raw ->
            val input = BufferedInputStream(raw, ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
                total += read
            }
        } ?: throw IllegalStateException("Cannot read selected file")
        val hex = digest.digest().joinToString("") { "%02x".format(it) }
        return total to hex
    }

    private fun upsertTransferItem(item: ActiveTransferItem) {
        _activeTransfers.update { current ->
            val mutable = current.toMutableList()
            val idx = mutable.indexOfFirst { it.transferId == item.transferId }
            if (idx >= 0) mutable[idx] = item else mutable.add(0, item)
            mutable
        }
    }

    private fun updateTransferItem(
        transferId: String,
        transform: (ActiveTransferItem) -> ActiveTransferItem
    ) {
        _activeTransfers.update { current ->
            current.map { if (it.transferId == transferId) transform(it) else it }
        }
    }
}
