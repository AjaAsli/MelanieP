package com.melanie.ecosystem.core.network

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.Environment
import android.os.IBinder
import android.provider.MediaStore
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.melanie.ecosystem.MainActivity
import com.melanie.ecosystem.MelanieApplication
import com.melanie.ecosystem.R
import com.melanie.ecosystem.core.common.FormatUtils
import com.melanie.ecosystem.core.common.ProtocolConstants
import com.melanie.ecosystem.core.database.ActivityEventEntity
import com.melanie.ecosystem.core.database.PairedDeviceEntity
import com.melanie.ecosystem.core.database.TransferRecordEntity
import com.melanie.ecosystem.core.security.SecurityPureCrypto
import com.melanie.ecosystem.domain.ActiveTransferItem
import com.melanie.ecosystem.domain.IncomingTransferPrompt
import com.melanie.ecosystem.domain.PairingApprovalRequest
import com.melanie.ecosystem.domain.RemoteRingAlert
import com.melanie.ecosystem.domain.TransferDirection
import com.melanie.ecosystem.domain.TransferState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.ServerSocket
import java.net.Socket
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap

class EcosystemServerService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var serverSocket: ServerSocket? = null
    private var acceptJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannels()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_RINGING) {
            stopRinging()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopServerInternal()
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(SERVICE_NOTIFICATION_ID, buildServiceNotification(ProtocolConstants.DEFAULT_SERVER_PORT))
        startServerIfNeeded()
        return START_STICKY
    }

    override fun onDestroy() {
        stopServerInternal()
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startServerIfNeeded() {
        if (acceptJob?.isActive == true) return
        val container = (application as MelanieApplication).container

        acceptJob = serviceScope.launch {
            val settings = container.preferences.getCurrentSettings()
            val desiredPort = settings.serverPort
            val boundSocket = runCatching { ServerSocket(desiredPort) }.getOrElse {
                runCatching { ServerSocket(0) }.getOrNull()
            }

            if (boundSocket == null) {
                _isRunning.value = false
                stopSelf()
                return@launch
            }

            serverSocket = boundSocket
            val actualPort = boundSocket.localPort
            _activePort.value = actualPort
            _isRunning.value = true

            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(SERVICE_NOTIFICATION_ID, buildServiceNotification(actualPort))

            val hw = container.deviceInfoProvider.getHardwareInfo()
            val deviceName = settings.customDeviceName.ifBlank { hw.defaultDeviceName }
            if (settings.nsdEnabled) {
                container.nsdDiscoveryManager.registerService(deviceName, actualPort)
            }

            while (isActive && !boundSocket.isClosed) {
                val clientSocket = runCatching { boundSocket.accept() }.getOrNull() ?: break
                launch {
                    handleClientConnection(clientSocket)
                }
            }
        }
    }

    private fun stopServerInternal() {
        val container = (application as? MelanieApplication)?.container
        container?.nsdDiscoveryManager?.unregisterService()
        runCatching { serverSocket?.close() }
        serverSocket = null
        acceptJob?.cancel()
        acceptJob = null
        _isRunning.value = false
        stopRinging()
    }

    private suspend fun handleClientConnection(socket: Socket) {
        val container = (application as MelanieApplication).container
        socket.use { sock ->
            sock.soTimeout = ProtocolConstants.SOCKET_READ_TIMEOUT_MS
            val input = DataInputStream(BufferedInputStream(sock.getInputStream()))
            val output = DataOutputStream(BufferedOutputStream(sock.getOutputStream()))

            val firstFrame = runCatching { ProtocolFrame.readFrom(input) }.getOrElse { return }
            when (firstFrame.type) {
                ProtocolConstants.TYPE_PAIR_HELLO -> handleIncomingPairing(firstFrame.payload, sock, input, output)
                ProtocolConstants.TYPE_PING -> handleAuthenticatedPing(firstFrame.payload, output)
                ProtocolConstants.TYPE_FILE_OFFER -> handleIncomingFileTransfer(firstFrame.payload, input, output)
                ProtocolConstants.TYPE_CLIPBOARD_PUSH -> handleIncomingClipboard(firstFrame.payload, output)
                ProtocolConstants.TYPE_FINDER_RING -> handleIncomingRing(firstFrame.payload, output)
                else -> ProtocolFrame.writeTo(
                    output,
                    ProtocolConstants.TYPE_ERROR,
                    "Unsupported command".toByteArray(StandardCharsets.UTF_8)
                )
            }
        }
    }

    private suspend fun handleIncomingPairing(
        payloadBytes: ByteArray,
        socket: Socket,
        input: DataInputStream,
        output: DataOutputStream
    ) {
        val container = (application as MelanieApplication).container
        val crypto = container.cryptoManager
        val repo = container.repository

        val hello = runCatching { JSONObject(String(payloadBytes, StandardCharsets.UTF_8)) }.getOrNull()
        if (hello == null) {
            writeError(output, "Malformed pairing payload")
            return
        }

        val peerId = hello.optString("deviceId")
        val peerName = hello.optString("deviceName").ifBlank { "Android Device" }
        val peerMfg = hello.optString("manufacturer", "Android")
        val peerModel = hello.optString("model", "Device")
        val peerIdentityPubB64 = hello.optString("identityPub")
        val peerEphemeralPubB64 = hello.optString("ephemeralPub")
        val nonceA = hello.optString("nonce")
        val token = hello.optString("token")
        val sigAB64 = hello.optString("sig")

        if (!repo.consumeLocalPairingToken(token)) {
            writeError(output, "Invalid or expired pairing token")
            return
        }
        if (!crypto.checkAndRecordNonce(nonceA)) {
            writeError(output, "Replayed nonce detected")
            return
        }

        val peerTranscript = "PAIR_HELLO|$peerId|$peerEphemeralPubB64|$nonceA|$token"
            .toByteArray(StandardCharsets.UTF_8)
        val sigABytes = runCatching { Base64.getDecoder().decode(sigAB64) }.getOrNull()
        if (sigABytes == null || !crypto.verifyPeerSignature(peerIdentityPubB64, peerTranscript, sigABytes)) {
            writeError(output, "Invalid peer signature")
            return
        }

        val peerEphemeralPub = runCatching { SecurityPureCrypto.decodeEcPublicKey(peerEphemeralPubB64) }.getOrNull()
        val peerIdentityPub = runCatching { SecurityPureCrypto.decodeEcPublicKey(peerIdentityPubB64) }.getOrNull()
        if (peerEphemeralPub == null || peerIdentityPub == null) {
            writeError(output, "Invalid peer EC public key")
            return
        }

        val localEphemeralKp = crypto.generateEphemeralEcKeyPair()
        val localEphemeralPubB64 = SecurityPureCrypto.encodePublicKeyBase64(localEphemeralKp.public)
        val localId = crypto.getLocalDeviceId()
        val localIdentityPubB64 = crypto.getIdentityPublicKeyBase64()
        val nonceB = crypto.generateRandomTokenHex(16)

        val respTranscript = "PAIR_RESP|$localId|$localEphemeralPubB64|$nonceB|$nonceA|$token"
            .toByteArray(StandardCharsets.UTF_8)
        val sigB = Base64.getEncoder().encodeToString(crypto.signWithIdentity(respTranscript))

        val respJson = JSONObject().apply {
            put("deviceId", localId)
            put("identityPub", localIdentityPubB64)
            put("ephemeralPub", localEphemeralPubB64)
            put("nonce", nonceB)
            put("sig", sigB)
        }.toString().toByteArray(StandardCharsets.UTF_8)

        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_PAIR_RESPONSE, respJson)

        val sharedSecret = crypto.computeEcdhSharedSecret(localEphemeralKp.private, peerEphemeralPub)
        val salt = SecurityPureCrypto.sha256Hex((nonceA + nonceB).toByteArray(StandardCharsets.UTF_8))
            .toByteArray(StandardCharsets.UTF_8)
        val sessionKey = crypto.deriveSessionKey(sharedSecret, salt)

        val sasCode = crypto.computeSasCode(
            ephemeralPub1 = localEphemeralKp.public.encoded,
            ephemeralPub2 = peerEphemeralPub.encoded,
            identityPub1 = crypto.getIdentityPublicKey().encoded,
            identityPub2 = peerIdentityPub.encoded
        )

        val peerHost = socket.inetAddress.hostAddress ?: "unknown"
        val decisionDeferred = CompletableDeferred<Boolean>()
        _pendingPairingRequest.value = PairingApprovalRequest(
            peerDeviceId = peerId,
            peerDeviceName = peerName,
            peerManufacturer = peerMfg,
            peerModel = peerModel,
            peerHost = peerHost,
            sasCode = sasCode,
            decision = decisionDeferred
        )

        val localApproved = withTimeoutOrNull(60_000L) { decisionDeferred.await() } ?: false
        _pendingPairingRequest.value = null

        val confirmFrame = runCatching { ProtocolFrame.readFrom(input) }.getOrNull()
        if (confirmFrame == null || confirmFrame.type != ProtocolConstants.TYPE_PAIR_CONFIRM) {
            writeError(output, "Missing pairing confirmation")
            return
        }

        val confirmJson = runCatching {
            val decrypted = crypto.decryptTransport(sessionKey, confirmFrame.payload)
            JSONObject(String(decrypted, StandardCharsets.UTF_8))
        }.getOrNull()

        val peerApproved = confirmJson?.optBoolean("approved", false) == true
        val peerSas = confirmJson?.optString("sas").orEmpty()
        if (!localApproved || !peerApproved || peerSas != sasCode) {
            writeError(output, "Pairing declined or SAS mismatch")
            return
        }

        val now = System.currentTimeMillis()
        val entity = PairedDeviceEntity(
            deviceId = peerId,
            deviceName = peerName,
            manufacturer = peerMfg,
            model = peerModel,
            lastHost = peerHost,
            lastPort = ProtocolConstants.DEFAULT_SERVER_PORT,
            identityPublicKeyBase64 = peerIdentityPubB64,
            pairedAtMillis = now,
            lastSeenMillis = now,
            isClipboardTarget = true
        )
        container.preferences.saveEncryptedPeerSharedSecret(peerId, sessionKey, crypto)
        container.pairedDeviceDao.upsert(entity)
        container.activityEventDao.insert(
            ActivityEventEntity(
                category = "PAIRING",
                title = "Paired with $peerName",
                detail = "SAS $sasCode confirmed",
                timestampMillis = now
            )
        )
        container.activityEventDao.trimOld()

        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_ACK, "OK".toByteArray(StandardCharsets.UTF_8))
    }

    private suspend fun decryptAuthenticatedEnvelope(
        payloadBytes: ByteArray
    ): Pair<PairedDeviceEntity, ByteArray>? {
        val container = (application as MelanieApplication).container
        val crypto = container.cryptoManager
        val envelope = runCatching { JSONObject(String(payloadBytes, StandardCharsets.UTF_8)) }.getOrNull()
            ?: return null
        val senderId = envelope.optString("senderId")
        val cipherB64 = envelope.optString("cipher")
        if (senderId.isBlank() || cipherB64.isBlank()) return null

        val peer = container.pairedDeviceDao.getById(senderId) ?: return null
        val sessionKey = container.preferences.getDecryptedPeerSharedSecret(senderId, crypto) ?: return null
        val encrypted = runCatching { Base64.getDecoder().decode(cipherB64) }.getOrNull() ?: return null
        val plaintext = runCatching { crypto.decryptTransport(sessionKey, encrypted) }.getOrNull() ?: return null
        return peer to plaintext
    }

    private suspend fun handleAuthenticatedPing(payloadBytes: ByteArray, output: DataOutputStream) {
        val auth = decryptAuthenticatedEnvelope(payloadBytes)
        if (auth == null) {
            writeError(output, "Authentication failed")
            return
        }
        val (peer, _) = auth
        val container = (application as MelanieApplication).container
        container.pairedDeviceDao.updateEndpoint(
            peer.deviceId,
            peer.lastHost,
            peer.lastPort,
            System.currentTimeMillis()
        )
        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_PONG, "PONG".toByteArray(StandardCharsets.UTF_8))
    }

    private suspend fun handleIncomingFileTransfer(
        offerEnvelopeBytes: ByteArray,
        input: DataInputStream,
        output: DataOutputStream
    ) {
        val container = (application as MelanieApplication).container
        val crypto = container.cryptoManager
        val auth = decryptAuthenticatedEnvelope(offerEnvelopeBytes)
        if (auth == null) {
            writeError(output, "Unauthorized file transfer offer")
            return
        }
        val (peer, offerBytes) = auth
        val sessionKey = container.preferences.getDecryptedPeerSharedSecret(peer.deviceId, crypto)
        if (sessionKey == null) {
            writeError(output, "Missing session key")
            return
        }

        val offerJson = runCatching { JSONObject(String(offerBytes, StandardCharsets.UTF_8)) }.getOrNull()
        if (offerJson == null) {
            writeError(output, "Malformed file offer")
            return
        }

        val transferId = offerJson.optString("transferId")
        val safeFileName = FormatUtils.sanitizeFileName(offerJson.optString("fileName"))
        val fileSize = offerJson.optLong("fileSize", 0L).coerceAtLeast(0L)
        val mimeType = offerJson.optString("mimeType", "application/octet-stream")
        val expectedSha256 = offerJson.optString("sha256")

        val settings = container.preferences.getCurrentSettings()
        val approved = if (settings.requireIncomingTransferApproval) {
            val decision = CompletableDeferred<Boolean>()
            _pendingTransferPrompt.value = IncomingTransferPrompt(
                transferId = transferId,
                peerDeviceName = peer.deviceName,
                fileName = safeFileName,
                fileSizeBytes = fileSize,
                decision = decision
            )
            val result = withTimeoutOrNull(60_000L) { decision.await() } ?: false
            _pendingTransferPrompt.value = null
            result
        } else {
            true
        }

        if (!approved) {
            val rejectMsg = crypto.encryptTransport(sessionKey, "Declined by user".toByteArray(StandardCharsets.UTF_8))
            ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_FILE_REJECT, rejectMsg)
            return
        }

        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_FILE_ACCEPT, "ACCEPT".toByteArray(StandardCharsets.UTF_8))
        cancelledIncomingTransfers.remove(transferId)

        upsertIncomingItem(
            ActiveTransferItem(
                transferId = transferId,
                peerDeviceId = peer.deviceId,
                peerDeviceName = peer.deviceName,
                fileName = safeFileName,
                mimeType = mimeType,
                sourceUri = null,
                totalBytes = fileSize,
                transferredBytes = 0L,
                speedBytesPerSec = 0L,
                etaSeconds = 0L,
                direction = TransferDirection.INCOMING,
                state = TransferState.IN_PROGRESS
            )
        )

        val tempFile = File(cacheDir, "incoming_${transferId.take(12)}.tmp")
        val digest = MessageDigest.getInstance("SHA-256")
        val startTime = System.currentTimeMillis()
        var receivedBytes = 0L
        var chunkIndex = 0

        try {
            FileOutputStream(tempFile).use { fos ->
                val bufferedOut = BufferedOutputStream(fos, ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
                loop@ while (true) {
                    if (cancelledIncomingTransfers.contains(transferId)) {
                        throw IllegalStateException("Cancelled by receiver")
                    }
                    val frame = ProtocolFrame.readFrom(input)
                    when (frame.type) {
                        ProtocolConstants.TYPE_FILE_CHUNK -> {
                            val aad = "$transferId:$chunkIndex".toByteArray(StandardCharsets.UTF_8)
                            val plainChunk = crypto.decryptTransport(sessionKey, frame.payload, aad)
                            bufferedOut.write(plainChunk)
                            digest.update(plainChunk)
                            receivedBytes += plainChunk.size
                            chunkIndex++

                            val elapsedSec = ((System.currentTimeMillis() - startTime).coerceAtLeast(1L)) / 1000.0
                            val speed = (receivedBytes / elapsedSec).toLong()
                            val remaining = (fileSize - receivedBytes).coerceAtLeast(0L)
                            val eta = if (speed > 0L) remaining / speed else 0L
                            updateIncomingItem(transferId) {
                                it.copy(
                                    transferredBytes = receivedBytes,
                                    speedBytesPerSec = speed,
                                    etaSeconds = eta
                                )
                            }
                        }

                        ProtocolConstants.TYPE_FILE_COMPLETE -> {
                            bufferedOut.flush()
                            val completeBytes = crypto.decryptTransport(sessionKey, frame.payload)
                            val completeJson = JSONObject(String(completeBytes, StandardCharsets.UTF_8))
                            val senderSha = completeJson.optString("sha256")
                            val computedSha = digest.digest().joinToString("") { "%02x".format(it) }

                            if (computedSha != expectedSha256 || (senderSha.isNotBlank() && computedSha != senderSha)) {
                                throw IllegalStateException("SHA-256 integrity verification failed")
                            }
                            break@loop
                        }

                        ProtocolConstants.TYPE_FILE_CANCEL -> {
                            throw IllegalStateException("Cancelled by sender")
                        }

                        else -> throw IllegalStateException("Unexpected frame during transfer: ${frame.type}")
                    }
                }
            }

            val savedPath = saveTempFileToDownloads(tempFile, safeFileName, mimeType)
            updateIncomingItem(transferId) {
                it.copy(transferredBytes = receivedBytes, state = TransferState.COMPLETED, etaSeconds = 0L)
            }

            val now = System.currentTimeMillis()
            container.transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    peerDeviceId = peer.deviceId,
                    peerDeviceName = peer.deviceName,
                    fileName = safeFileName,
                    fileSizeBytes = receivedBytes,
                    direction = "INCOMING",
                    status = "COMPLETED",
                    sha256Hex = expectedSha256,
                    savedLocation = savedPath,
                    errorMessage = null,
                    timestampMillis = now
                )
            )
            container.activityEventDao.insert(
                ActivityEventEntity(
                    category = "TRANSFER",
                    title = "Received $safeFileName",
                    detail = "From ${peer.deviceName} -> $savedPath",
                    timestampMillis = now
                )
            )
            container.activityEventDao.trimOld()
            ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_ACK, "SAVED".toByteArray(StandardCharsets.UTF_8))
        } catch (e: Exception) {
            val msg = e.message ?: "Transfer failed"
            updateIncomingItem(transferId) {
                it.copy(
                    state = if (msg.contains("Cancel", ignoreCase = true)) TransferState.CANCELLED else TransferState.FAILED,
                    errorMessage = msg
                )
            }
            container.transferRecordDao.upsert(
                TransferRecordEntity(
                    transferId = transferId,
                    peerDeviceId = peer.deviceId,
                    peerDeviceName = peer.deviceName,
                    fileName = safeFileName,
                    fileSizeBytes = fileSize,
                    direction = "INCOMING",
                    status = if (msg.contains("Cancel", ignoreCase = true)) "CANCELLED" else "FAILED",
                    sha256Hex = expectedSha256,
                    savedLocation = null,
                    errorMessage = msg,
                    timestampMillis = System.currentTimeMillis()
                )
            )
            writeError(output, msg)
        } finally {
            if (tempFile.exists()) {
                tempFile.delete()
            }
        }
    }

    private fun saveTempFileToDownloads(tempFile: File, fileName: String, mimeType: String): String {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = contentResolver
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                put(MediaStore.Downloads.MIME_TYPE, mimeType)
                put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/MelanieEcosystem")
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("MediaStore failed to allocate Downloads entry")

            resolver.openOutputStream(uri)?.use { out ->
                FileInputStream(tempFile).use { input ->
                    input.copyTo(out, ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
                }
            } ?: throw IllegalStateException("Unable to write to MediaStore destination")

            values.clear()
            values.put(MediaStore.Downloads.IS_PENDING, 0)
            resolver.update(uri, values, null, null)
            return "Downloads/MelanieEcosystem/$fileName"
        } else {
            @Suppress("DEPRECATION")
            val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
            val targetDir = File(downloadsDir, "MelanieEcosystem")
            if (!targetDir.exists()) targetDir.mkdirs()

            var destFile = File(targetDir, fileName)
            if (destFile.exists()) {
                val base = fileName.substringBeforeLast('.', fileName)
                val ext = fileName.substringAfterLast('.', "")
                val suffix = System.currentTimeMillis()
                val uniqueName = if (ext.isNotBlank() && base != fileName) "${base}_$suffix.$ext" else "${fileName}_$suffix"
                destFile = File(targetDir, uniqueName)
            }
            FileInputStream(tempFile).use { input ->
                FileOutputStream(destFile).use { out ->
                    input.copyTo(out, ProtocolConstants.FILE_CHUNK_SIZE_BYTES)
                }
            }
            return "Downloads/MelanieEcosystem/${destFile.name}"
        }
    }

    private suspend fun handleIncomingClipboard(payloadBytes: ByteArray, output: DataOutputStream) {
        val container = (application as MelanieApplication).container
        val settings = container.preferences.getCurrentSettings()
        if (!settings.clipboardSyncEnabled) {
            writeError(output, "Clipboard sync disabled on receiver")
            return
        }
        val auth = decryptAuthenticatedEnvelope(payloadBytes)
        if (auth == null) {
            writeError(output, "Unauthorized clipboard push")
            return
        }
        val (peer, plainBytes) = auth
        val json = runCatching { JSONObject(String(plainBytes, StandardCharsets.UTF_8)) }.getOrNull()
        val text = json?.optString("text")
        val sha256 = json?.optString("sha256")
        if (text == null || sha256.isNullOrBlank()) {
            writeError(output, "Invalid clipboard payload")
            return
        }
        container.clipboardSyncManager.applyIncomingClipboard(peer.deviceName, text, sha256)
        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_ACK, "APPLIED".toByteArray(StandardCharsets.UTF_8))
    }

    private suspend fun handleIncomingRing(payloadBytes: ByteArray, output: DataOutputStream) {
        val container = (application as MelanieApplication).container
        val settings = container.preferences.getCurrentSettings()
        if (!settings.allowRemoteRing) {
            writeError(output, "Remote finder ring disabled in settings")
            return
        }
        val auth = decryptAuthenticatedEnvelope(payloadBytes)
        if (auth == null) {
            writeError(output, "Unauthorized ring request")
            return
        }
        val (peer, plainBytes) = auth
        val requesterName = runCatching {
            JSONObject(String(plainBytes, StandardCharsets.UTF_8)).optString("requesterName")
        }.getOrNull().orEmpty().ifBlank { peer.deviceName }

        triggerRingAlert(requesterName)
        container.activityEventDao.insert(
            ActivityEventEntity(
                category = "FINDER",
                title = "Finder Alert",
                detail = "$requesterName rang this device",
                timestampMillis = System.currentTimeMillis()
            )
        )
        container.activityEventDao.trimOld()
        ProtocolFrame.writeTo(output, ProtocolConstants.TYPE_ACK, "RINGING".toByteArray(StandardCharsets.UTF_8))
    }

    private fun triggerRingAlert(requesterName: String) {
        _activeRingAlert.value = RemoteRingAlert(requesterName, System.currentTimeMillis())

        val ringUri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        runCatching {
            activeRingtone?.stop()
            activeRingtone = RingtoneManager.getRingtone(applicationContext, ringUri)?.apply {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    isLooping = true
                }
                audioAttributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
                play()
            }
        }

        val stopIntent = Intent(this, EcosystemServerService::class.java).apply {
            action = ACTION_STOP_RINGING
        }
        val stopPending = PendingIntent.getService(
            this,
            201,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val openAppPending = PendingIntent.getActivity(
            this,
            202,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val notification = NotificationCompat.Builder(this, ALERT_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Device Finder Alert")
            .setContentText("$requesterName is ringing this device")
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setContentIntent(openAppPending)
            .addAction(0, "Stop Ringing", stopPending)
            .setOngoing(true)
            .build()

        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(RING_NOTIFICATION_ID, notification)
    }

    private fun writeError(output: DataOutputStream, message: String) {
        runCatching {
            ProtocolFrame.writeTo(
                output,
                ProtocolConstants.TYPE_ERROR,
                message.toByteArray(StandardCharsets.UTF_8)
            )
        }
    }

    private fun createNotificationChannels() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val serviceChannel = NotificationChannel(
            SERVICE_CHANNEL_ID,
            getString(R.string.notification_channel_service),
            NotificationManager.IMPORTANCE_LOW
        )
        val alertChannel = NotificationChannel(
            ALERT_CHANNEL_ID,
            getString(R.string.notification_channel_transfers),
            NotificationManager.IMPORTANCE_HIGH
        )
        nm.createNotificationChannel(serviceChannel)
        nm.createNotificationChannel(alertChannel)
    }

    private fun buildServiceNotification(port: Int): Notification {
        val openPending = PendingIntent.getActivity(
            this,
            100,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, SERVICE_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(getString(R.string.app_name))
            .setContentText("Local ecosystem active on TCP port $port")
            .setContentIntent(openPending)
            .setOngoing(true)
            .build()
    }

    private fun upsertIncomingItem(item: ActiveTransferItem) {
        _incomingTransfers.update { current ->
            val mutable = current.toMutableList()
            val idx = mutable.indexOfFirst { it.transferId == item.transferId }
            if (idx >= 0) mutable[idx] = item else mutable.add(0, item)
            mutable
        }
    }

    private fun updateIncomingItem(
        transferId: String,
        transform: (ActiveTransferItem) -> ActiveTransferItem
    ) {
        _incomingTransfers.update { current ->
            current.map { if (it.transferId == transferId) transform(it) else it }
        }
    }

    companion object {
        private const val SERVICE_CHANNEL_ID = "melanie_service_channel"
        private const val ALERT_CHANNEL_ID = "melanie_alerts_channel"
        private const val SERVICE_NOTIFICATION_ID = 1001
        private const val RING_NOTIFICATION_ID = 1002
        private const val ACTION_STOP_SERVICE = "com.melanie.ecosystem.STOP_SERVICE"
        private const val ACTION_STOP_RINGING = "com.melanie.ecosystem.STOP_RINGING"

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        private val _activePort = MutableStateFlow(ProtocolConstants.DEFAULT_SERVER_PORT)
        val activePort: StateFlow<Int> = _activePort.asStateFlow()

        private val _pendingPairingRequest = MutableStateFlow<PairingApprovalRequest?>(null)
        val pendingPairingRequest: StateFlow<PairingApprovalRequest?> = _pendingPairingRequest.asStateFlow()

        private val _pendingTransferPrompt = MutableStateFlow<IncomingTransferPrompt?>(null)
        val pendingTransferPrompt: StateFlow<IncomingTransferPrompt?> = _pendingTransferPrompt.asStateFlow()

        private val _activeRingAlert = MutableStateFlow<RemoteRingAlert?>(null)
        val activeRingAlert: StateFlow<RemoteRingAlert?> = _activeRingAlert.asStateFlow()

        private val _incomingTransfers = MutableStateFlow<List<ActiveTransferItem>>(emptyList())
        val incomingTransfers: StateFlow<List<ActiveTransferItem>> = _incomingTransfers.asStateFlow()

        private val cancelledIncomingTransfers = ConcurrentHashMap.newKeySet<String>()

        @Volatile
        private var activeRingtone: Ringtone? = null

        fun start(context: Context) {
            val intent = Intent(context, EcosystemServerService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, EcosystemServerService::class.java).apply {
                action = ACTION_STOP_SERVICE
            }
            context.startService(intent)
        }

        fun cancelIncomingTransfer(transferId: String) {
            cancelledIncomingTransfers.add(transferId)
        }

        fun stopRinging(context: Context? = null) {
            runCatching { activeRingtone?.stop() }
            activeRingtone = null
            _activeRingAlert.value = null
            context?.let {
                val nm = it.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                nm?.cancel(RING_NOTIFICATION_ID)
            }
        }
    }
}
