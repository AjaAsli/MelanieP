package com.melanie.ecosystem.feature.pairing

import android.graphics.Bitmap
import android.graphics.Color
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.melanie.ecosystem.core.security.PairingPayload
import com.melanie.ecosystem.di.AppContainer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class OutgoingSasConfirmation(
    val peerName: String,
    val sasCode: String,
    val decision: CompletableDeferred<Boolean>
)

data class PairingUiState(
    val pairingJson: String? = null,
    val qrBitmap: Bitmap? = null,
    val expiresAtMillis: Long? = null,
    val isGenerating: Boolean = false,
    val isPairing: Boolean = false,
    val isScannerOpen: Boolean = false,
    val statusMessage: String? = null,
    val errorMessage: String? = null,
    val sasConfirmation: OutgoingSasConfirmation? = null
)

class PairingViewModel(
    private val container: AppContainer
) : ViewModel() {

    private val _uiState = MutableStateFlow(PairingUiState())
    val uiState: StateFlow<PairingUiState> = _uiState.asStateFlow()

    init {
        generatePairingCode()
    }

    fun generatePairingCode() {
        viewModelScope.launch {
            _uiState.update { it.copy(isGenerating = true, errorMessage = null) }
            val result = container.repository.generateLocalPairingPayload()
            result.onSuccess { payload ->
                val json = payload.toJsonString()
                val bitmap = withContext(Dispatchers.Default) {
                    renderQrBitmap(json, 560)
                }
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        pairingJson = json,
                        qrBitmap = bitmap,
                        expiresAtMillis = payload.createdAtMillis + PairingPayload.PAIRING_EXPIRATION_MS,
                        statusMessage = "QR code ready (valid for 5 minutes) at ${payload.host}:${payload.port}"
                    )
                }
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isGenerating = false,
                        errorMessage = err.message ?: "Unable to generate pairing code"
                    )
                }
            }
        }
    }

    fun setScannerOpen(open: Boolean) {
        _uiState.update { it.copy(isScannerOpen = open, errorMessage = null) }
    }

    fun pairWithRawPayload(rawJson: String, onPairedSuccess: (String) -> Unit) {
        if (_uiState.value.isPairing) return
        val parsed = PairingPayload.fromJsonString(rawJson)
        if (parsed.isFailure) {
            _uiState.update {
                it.copy(errorMessage = parsed.exceptionOrNull()?.message ?: "Invalid pairing JSON")
            }
            return
        }
        val payload = parsed.getOrThrow()
        if (payload.isExpired()) {
            _uiState.update { it.copy(errorMessage = "Pairing code is expired. Generate a new code.") }
            return
        }

        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    isPairing = true,
                    isScannerOpen = false,
                    errorMessage = null,
                    statusMessage = "Connecting to ${payload.deviceName} (${payload.host}:${payload.port})..."
                )
            }

            val result = container.client.pairWithPayload(payload) { sas, peerName ->
                val deferred = CompletableDeferred<Boolean>()
                _uiState.update {
                    it.copy(sasConfirmation = OutgoingSasConfirmation(peerName, sas, deferred))
                }
                val approved = deferred.await()
                _uiState.update { it.copy(sasConfirmation = null) }
                approved
            }

            result.onSuccess { entity ->
                _uiState.update {
                    it.copy(
                        isPairing = false,
                        statusMessage = "Successfully paired with ${entity.deviceName}"
                    )
                }
                onPairedSuccess(entity.deviceName)
            }.onFailure { err ->
                _uiState.update {
                    it.copy(
                        isPairing = false,
                        sasConfirmation = null,
                        errorMessage = err.message ?: "Pairing failed"
                    )
                }
            }
        }
    }

    private fun renderQrBitmap(content: String, sizePx: Int): Bitmap {
        val hints = mapOf(EncodeHintType.MARGIN to 1)
        val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
        val pixels = IntArray(sizePx * sizePx)
        for (y in 0 until sizePx) {
            val offset = y * sizePx
            for (x in 0 until sizePx) {
                pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
            }
        }
        return Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888).apply {
            setPixels(pixels, 0, sizePx, 0, 0, sizePx, sizePx)
        }
    }

    class Factory(private val container: AppContainer) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return PairingViewModel(container) as T
        }
    }
}
