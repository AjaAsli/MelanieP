package com.melanie.ecosystem.core.datastore

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.melanie.ecosystem.core.common.ProtocolConstants
import com.melanie.ecosystem.core.security.CryptoManager
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "melanie_ecosystem_prefs")

enum class ThemeMode {
    SYSTEM, LIGHT, DARK
}

data class UserSettings(
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = true,
    val customDeviceName: String = "",
    val autoStartServer: Boolean = true,
    val nsdEnabled: Boolean = true,
    val requireIncomingTransferApproval: Boolean = true,
    val clipboardSyncEnabled: Boolean = true,
    val allowRemoteRing: Boolean = true,
    val serverPort: Int = ProtocolConstants.DEFAULT_SERVER_PORT
)

class EcosystemPreferences(private val context: Context) {

    private object Keys {
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val DYNAMIC_COLOR = booleanPreferencesKey("dynamic_color")
        val CUSTOM_DEVICE_NAME = stringPreferencesKey("custom_device_name")
        val AUTO_START_SERVER = booleanPreferencesKey("auto_start_server")
        val NSD_ENABLED = booleanPreferencesKey("nsd_enabled")
        val REQUIRE_TRANSFER_APPROVAL = booleanPreferencesKey("require_transfer_approval")
        val CLIPBOARD_SYNC_ENABLED = booleanPreferencesKey("clipboard_sync_enabled")
        val ALLOW_REMOTE_RING = booleanPreferencesKey("allow_remote_ring")
        val SERVER_PORT = intPreferencesKey("server_port")
    }

    val settingsFlow: Flow<UserSettings> = context.dataStore.data.map { prefs ->
        val mode = prefs[Keys.THEME_MODE]?.let {
            runCatching { ThemeMode.valueOf(it) }.getOrNull()
        } ?: ThemeMode.SYSTEM

        UserSettings(
            themeMode = mode,
            dynamicColor = prefs[Keys.DYNAMIC_COLOR] ?: true,
            customDeviceName = prefs[Keys.CUSTOM_DEVICE_NAME].orEmpty(),
            autoStartServer = prefs[Keys.AUTO_START_SERVER] ?: true,
            nsdEnabled = prefs[Keys.NSD_ENABLED] ?: true,
            requireIncomingTransferApproval = prefs[Keys.REQUIRE_TRANSFER_APPROVAL] ?: true,
            clipboardSyncEnabled = prefs[Keys.CLIPBOARD_SYNC_ENABLED] ?: true,
            allowRemoteRing = prefs[Keys.ALLOW_REMOTE_RING] ?: true,
            serverPort = prefs[Keys.SERVER_PORT] ?: ProtocolConstants.DEFAULT_SERVER_PORT
        )
    }

    suspend fun getCurrentSettings(): UserSettings = settingsFlow.first()

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    suspend fun setDynamicColor(enabled: Boolean) {
        context.dataStore.edit { it[Keys.DYNAMIC_COLOR] = enabled }
    }

    suspend fun setCustomDeviceName(name: String) {
        context.dataStore.edit { it[Keys.CUSTOM_DEVICE_NAME] = name.trim().take(48) }
    }

    suspend fun setAutoStartServer(enabled: Boolean) {
        context.dataStore.edit { it[Keys.AUTO_START_SERVER] = enabled }
    }

    suspend fun setNsdEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.NSD_ENABLED] = enabled }
    }

    suspend fun setRequireIncomingTransferApproval(enabled: Boolean) {
        context.dataStore.edit { it[Keys.REQUIRE_TRANSFER_APPROVAL] = enabled }
    }

    suspend fun setClipboardSyncEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.CLIPBOARD_SYNC_ENABLED] = enabled }
    }

    suspend fun setAllowRemoteRing(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ALLOW_REMOTE_RING] = enabled }
    }

    suspend fun saveEncryptedPeerSharedSecret(
        deviceId: String,
        sessionKey: ByteArray,
        cryptoManager: CryptoManager
    ) {
        val encrypted = cryptoManager.encryptSecretForStorage(sessionKey)
        val key = stringPreferencesKey("peer_secret_$deviceId")
        context.dataStore.edit { it[key] = encrypted }
    }

    suspend fun getDecryptedPeerSharedSecret(
        deviceId: String,
        cryptoManager: CryptoManager
    ): ByteArray? {
        val key = stringPreferencesKey("peer_secret_$deviceId")
        val encoded = context.dataStore.data.first()[key] ?: return null
        return cryptoManager.decryptSecretFromStorage(encoded)
    }

    suspend fun removeEncryptedPeerSharedSecret(deviceId: String) {
        val key = stringPreferencesKey("peer_secret_$deviceId")
        context.dataStore.edit { it.remove(key) }
    }
}
