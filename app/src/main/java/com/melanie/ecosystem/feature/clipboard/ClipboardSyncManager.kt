package com.melanie.ecosystem.feature.clipboard

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.melanie.ecosystem.core.database.ActivityEventDao
import com.melanie.ecosystem.core.database.ActivityEventEntity
import com.melanie.ecosystem.core.database.PairedDeviceDao
import com.melanie.ecosystem.core.datastore.EcosystemPreferences
import com.melanie.ecosystem.core.network.EcosystemClient
import com.melanie.ecosystem.core.security.CryptoManager
import com.melanie.ecosystem.domain.ClipboardSyncState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.nio.charset.StandardCharsets

class ClipboardSyncManager(
    private val context: Context,
    private val cryptoManager: CryptoManager,
    private val preferences: EcosystemPreferences,
    private val pairedDeviceDao: PairedDeviceDao,
    private val activityEventDao: ActivityEventDao,
    private val client: EcosystemClient
) {
    private val clipboardManager =
        context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager

    @Volatile
    private var lastSyncedHash: String? = null

    private val _state = MutableStateFlow(
        ClipboardSyncState(
            lastTextPreview = null,
            lastDirection = null,
            lastPeerName = null,
            lastSyncedAtMillis = null,
            statusMessage = "Tap Push Clipboard while app is in foreground"
        )
    )
    val state: StateFlow<ClipboardSyncState> = _state.asStateFlow()

    /**
     * Explicitly initiated by the user while the app is in foreground (Android 10+ compliant).
     */
    suspend fun pushCurrentClipboardToTrustedPeers(): Result<Int> = withContext(Dispatchers.Main) {
        val settings = preferences.getCurrentSettings()
        if (!settings.clipboardSyncEnabled) {
            return@withContext Result.failure(IllegalStateException("Clipboard synchronization is disabled in Settings"))
        }

        val clip = clipboardManager?.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context)?.toString()?.trim().orEmpty()
        } else {
            ""
        }

        if (text.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Clipboard is empty or contains no text"))
        }

        val sha256 = cryptoManager.sha256Hex(text.toByteArray(StandardCharsets.UTF_8))
        val targets = withContext(Dispatchers.IO) {
            pairedDeviceDao.getAll().filter { it.isClipboardTarget }
        }
        if (targets.isEmpty()) {
            return@withContext Result.failure(IllegalStateException("No paired devices enabled for clipboard sync"))
        }

        lastSyncedHash = sha256
        var successCount = 0
        var lastPeer = ""
        withContext(Dispatchers.IO) {
            for (peer in targets) {
                val res = client.sendClipboardText(peer, text, sha256)
                if (res.isSuccess) {
                    successCount++
                    lastPeer = peer.deviceName
                }
            }
            if (successCount > 0) {
                val now = System.currentTimeMillis()
                activityEventDao.insert(
                    ActivityEventEntity(
                        category = "CLIPBOARD",
                        title = "Pushed clipboard to $successCount device(s)",
                        detail = "${text.take(40)}${if (text.length > 40) "..." else ""}",
                        timestampMillis = now
                    )
                )
                activityEventDao.trimOld()
            }
        }

        if (successCount == 0) {
            return@withContext Result.failure(IllegalStateException("Could not reach any paired clipboard target"))
        }

        _state.value = ClipboardSyncState(
            lastTextPreview = text.take(80),
            lastDirection = "Sent",
            lastPeerName = if (successCount == 1) lastPeer else "$successCount devices",
            lastSyncedAtMillis = System.currentTimeMillis(),
            statusMessage = "Sent to $successCount trusted device(s)"
        )
        Result.success(successCount)
    }

    suspend fun applyIncomingClipboard(peerName: String, text: String, sha256Hex: String) {
        val computedHash = cryptoManager.sha256Hex(text.toByteArray(StandardCharsets.UTF_8))
        if (computedHash != sha256Hex) return
        if (computedHash == lastSyncedHash) {
            // Loop prevention: ignore identical content just synced
            return
        }
        lastSyncedHash = computedHash

        withContext(Dispatchers.Main) {
            clipboardManager?.setPrimaryClip(ClipData.newPlainText("Melanie Ecosystem", text))
        }

        val now = System.currentTimeMillis()
        _state.value = ClipboardSyncState(
            lastTextPreview = text.take(80),
            lastDirection = "Received",
            lastPeerName = peerName,
            lastSyncedAtMillis = now,
            statusMessage = "Updated from $peerName"
        )
        withContext(Dispatchers.IO) {
            activityEventDao.insert(
                ActivityEventEntity(
                    category = "CLIPBOARD",
                    title = "Clipboard from $peerName",
                    detail = "${text.take(40)}${if (text.length > 40) "..." else ""}",
                    timestampMillis = now
                )
            )
            activityEventDao.trimOld()
        }
    }
}
