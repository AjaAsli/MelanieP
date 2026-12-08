package com.melanie.ecosystem.core.security

import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.PrivateKey
import java.security.PublicKey
import java.security.SecureRandom
import java.security.Signature
import java.security.spec.ECGenParameterSpec
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

data class PairingPayload(
    val version: Int,
    val deviceId: String,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val host: String,
    val port: Int,
    val identityPublicKeyBase64: String,
    val pairingToken: String,
    val createdAtMillis: Long
) {
    fun toJsonString(): String {
        return JSONObject().apply {
            put("v", version)
            put("id", deviceId)
            put("name", deviceName)
            put("mfg", manufacturer)
            put("model", model)
            put("host", host)
            put("port", port)
            put("pub", identityPublicKeyBase64)
            put("token", pairingToken)
            put("ts", createdAtMillis)
        }.toString()
    }

    fun isExpired(nowMillis: Long = System.currentTimeMillis(), maxAgeMillis: Long = PAIRING_EXPIRATION_MS): Boolean {
        return nowMillis - createdAtMillis > maxAgeMillis || createdAtMillis - nowMillis > 60_000L
    }

    companion object {
        const val PAIRING_EXPIRATION_MS = 5 * 60 * 1000L

        fun fromJsonString(raw: String): Result<PairingPayload> = runCatching {
            val trimmed = raw.trim()
            require(trimmed.startsWith("{") && trimmed.endsWith("}")) { "Malformed pairing JSON" }
            val json = JSONObject(trimmed)
            val version = json.getInt("v")
            require(version == 1) { "Unsupported pairing version: $version" }

            val deviceId = json.getString("id").trim()
            val deviceName = json.getString("name").trim()
            val manufacturer = json.optString("mfg", "Android").trim()
            val model = json.optString("model", "Device").trim()
            val host = json.getString("host").trim()
            val port = json.getInt("port")
            val pubKey = json.getString("pub").trim()
            val token = json.getString("token").trim()
            val ts = json.getLong("ts")

            require(deviceId.isNotBlank()) { "Missing deviceId" }
            require(deviceName.isNotBlank()) { "Missing deviceName" }
            require(host.isNotBlank()) { "Missing host" }
            require(port in 1..65535) { "Invalid port: $port" }
            require(token.length >= 16) { "Invalid pairing token" }
            SecurityPureCrypto.decodeEcPublicKey(pubKey)

            PairingPayload(
                version = version,
                deviceId = deviceId,
                deviceName = deviceName,
                manufacturer = manufacturer,
                model = model,
                host = host,
                port = port,
                identityPublicKeyBase64 = pubKey,
                pairingToken = token,
                createdAtMillis = ts
            )
        }
    }
}

class ReplayNonceCache(private val ttlMillis: Long = 10 * 60 * 1000L) {
    private val seen = ConcurrentHashMap<String, Long>()

    /**
     * Returns true if nonce is fresh and recorded; false if empty or replayed.
     */
    fun checkAndRecord(nonce: String, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (nonce.isBlank()) return false
        seen.entries.removeIf { nowMillis - it.value > ttlMillis }
        val previous = seen.putIfAbsent(nonce, nowMillis)
        return previous == null
    }
}

object SecurityPureCrypto {
    private const val AES_GCM_IV_LENGTH = 12
    private const val AES_GCM_TAG_BITS = 128
    private val secureRandom = SecureRandom()

    fun generateEphemeralEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"), secureRandom)
        return kpg.generateKeyPair()
    }

    fun encodePublicKeyBase64(publicKey: PublicKey): String =
        Base64.getEncoder().encodeToString(publicKey.encoded)

    fun decodeEcPublicKey(base64: String): PublicKey {
        val bytes = Base64.getDecoder().decode(base64)
        require(bytes.size in 40..200) { "Invalid EC public key length" }
        val spec = X509EncodedKeySpec(bytes)
        return KeyFactory.getInstance("EC").generatePublic(spec)
    }

    fun computeEcdhSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray {
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(privateKey)
        agreement.doPhase(peerPublicKey, true)
        return agreement.generateSecret()
    }

    /**
     * RFC 5869 HKDF-SHA256 returning [lengthBytes] key material.
     */
    fun hkdfSha256(
        ikm: ByteArray,
        salt: ByteArray,
        info: ByteArray,
        lengthBytes: Int = 32
    ): ByteArray {
        val effectiveSalt = if (salt.isEmpty()) ByteArray(32) else salt
        val prkMac = Mac.getInstance("HmacSHA256")
        prkMac.init(SecretKeySpec(effectiveSalt, "HmacSHA256"))
        val prk = prkMac.doFinal(ikm)

        val result = ByteArray(lengthBytes)
        var t = ByteArray(0)
        var offset = 0
        var counter = 1
        while (offset < lengthBytes) {
            val expandMac = Mac.getInstance("HmacSHA256")
            expandMac.init(SecretKeySpec(prk, "HmacSHA256"))
            expandMac.update(t)
            expandMac.update(info)
            expandMac.update(counter.toByte())
            t = expandMac.doFinal()
            val toCopy = minOf(t.size, lengthBytes - offset)
            System.arraycopy(t, 0, result, offset, toCopy)
            offset += toCopy
            counter++
        }
        return result
    }

    fun deriveSessionKeyBytes(
        sharedSecret: ByteArray,
        salt: ByteArray,
        contextLabel: String = "MelanieEcosystem-Session-v1"
    ): ByteArray {
        return hkdfSha256(
            ikm = sharedSecret,
            salt = salt,
            info = contextLabel.toByteArray(StandardCharsets.UTF_8),
            lengthBytes = 32
        )
    }

    /**
     * Symmetric 6-digit Short Authentication String (SAS) independent of initiator/responder order.
     */
    fun computeSasCode(
        ephemeralPub1: ByteArray,
        ephemeralPub2: ByteArray,
        identityPub1: ByteArray,
        identityPub2: ByteArray
    ): String {
        val pair1 = ephemeralPub1 + identityPub1
        val pair2 = ephemeralPub2 + identityPub2
        val (first, second) = if (compareBytes(pair1, pair2) <= 0) pair1 to pair2 else pair2 to pair1
        val digest = MessageDigest.getInstance("SHA-256").apply {
            update("MELANIE-SAS-V1".toByteArray(StandardCharsets.UTF_8))
            update(first)
            update(second)
        }.digest()
        val value = ByteBuffer.wrap(digest, 0, 4).int and 0x7FFFFFFF
        return String.format(Locale.US, "%06d", value % 1_000_000)
    }

    fun signEcdsa(privateKey: PrivateKey, data: ByteArray): ByteArray {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(privateKey)
        signature.update(data)
        return signature.sign()
    }

    fun verifyEcdsa(publicKey: PublicKey, data: ByteArray, signatureBytes: ByteArray): Boolean {
        return try {
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initVerify(publicKey)
            signature.update(data)
            signature.verify(signatureBytes)
        } catch (_: Exception) {
            false
        }
    }

    fun encryptAesGcm(keyBytes: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): ByteArray {
        require(keyBytes.size == 32) { "AES-256 key must be 32 bytes" }
        val iv = ByteArray(AES_GCM_IV_LENGTH)
        secureRandom.nextBytes(iv)
        val key: SecretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        val ciphertext = cipher.doFinal(plaintext)
        return iv + ciphertext
    }

    fun decryptAesGcm(keyBytes: ByteArray, ivAndCiphertext: ByteArray, aad: ByteArray? = null): ByteArray {
        require(keyBytes.size == 32) { "AES-256 key must be 32 bytes" }
        require(ivAndCiphertext.size > AES_GCM_IV_LENGTH + 16) { "Ciphertext frame too short" }
        val iv = ivAndCiphertext.copyOfRange(0, AES_GCM_IV_LENGTH)
        val ciphertext = ivAndCiphertext.copyOfRange(AES_GCM_IV_LENGTH, ivAndCiphertext.size)
        val key: SecretKey = SecretKeySpec(keyBytes, "AES")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(AES_GCM_TAG_BITS, iv))
        if (aad != null && aad.isNotEmpty()) {
            cipher.updateAAD(aad)
        }
        return cipher.doFinal(ciphertext)
    }

    fun sha256Hex(data: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(data)
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun generateRandomBytes(length: Int): ByteArray {
        return ByteArray(length).also { secureRandom.nextBytes(it) }
    }

    fun generateRandomTokenHex(byteLength: Int): String {
        return generateRandomBytes(byteLength).joinToString("") { "%02x".format(it) }
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        val min = minOf(a.size, b.size)
        for (i in 0 until min) {
            val cmp = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
            if (cmp != 0) return cmp
        }
        return a.size - b.size
    }
}
