package com.melanie.ecosystem.core.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.PublicKey
import java.security.spec.ECGenParameterSpec
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

class CryptoManager {

    private val replayCache = ReplayNonceCache()

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    @Synchronized
    fun ensureIdentityKeyPair(): KeyPair {
        val existingEntry = keyStore.getEntry(IDENTITY_KEY_ALIAS, null) as? KeyStore.PrivateKeyEntry
        if (existingEntry != null) {
            return KeyPair(existingEntry.certificate.publicKey, existingEntry.privateKey)
        }
        val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            IDENTITY_KEY_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
            .setDigests(KeyProperties.DIGEST_SHA256)
            .build()
        kpg.initialize(spec)
        return kpg.generateKeyPair()
    }

    @Synchronized
    private fun ensureStorageSecretKey(): SecretKey {
        val existing = keyStore.getKey(STORAGE_KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing
        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            STORAGE_KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    fun getIdentityPublicKey(): PublicKey = ensureIdentityKeyPair().public

    fun getIdentityPublicKeyBase64(): String =
        SecurityPureCrypto.encodePublicKeyBase64(getIdentityPublicKey())

    fun getLocalDeviceId(): String {
        val pubBytes = getIdentityPublicKey().encoded
        return SecurityPureCrypto.sha256Hex(pubBytes).take(24)
    }

    fun signWithIdentity(data: ByteArray): ByteArray {
        val privateKey = ensureIdentityKeyPair().private
        return SecurityPureCrypto.signEcdsa(privateKey, data)
    }

    fun verifyPeerSignature(peerPublicKeyBase64: String, data: ByteArray, signature: ByteArray): Boolean {
        val pub = runCatching { SecurityPureCrypto.decodeEcPublicKey(peerPublicKeyBase64) }.getOrNull()
            ?: return false
        return SecurityPureCrypto.verifyEcdsa(pub, data, signature)
    }

    fun generateEphemeralEcKeyPair(): KeyPair = SecurityPureCrypto.generateEphemeralEcKeyPair()

    fun computeEcdhSharedSecret(privateKey: PrivateKey, peerPublicKey: PublicKey): ByteArray =
        SecurityPureCrypto.computeEcdhSharedSecret(privateKey, peerPublicKey)

    fun deriveSessionKey(sharedSecret: ByteArray, salt: ByteArray): ByteArray =
        SecurityPureCrypto.deriveSessionKeyBytes(sharedSecret, salt)

    fun computeSasCode(
        ephemeralPub1: ByteArray,
        ephemeralPub2: ByteArray,
        identityPub1: ByteArray,
        identityPub2: ByteArray
    ): String = SecurityPureCrypto.computeSasCode(ephemeralPub1, ephemeralPub2, identityPub1, identityPub2)

    fun encryptTransport(sessionKey: ByteArray, plaintext: ByteArray, aad: ByteArray? = null): ByteArray =
        SecurityPureCrypto.encryptAesGcm(sessionKey, plaintext, aad)

    fun decryptTransport(sessionKey: ByteArray, ivAndCiphertext: ByteArray, aad: ByteArray? = null): ByteArray =
        SecurityPureCrypto.decryptAesGcm(sessionKey, ivAndCiphertext, aad)

    fun encryptSecretForStorage(secretBytes: ByteArray): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, ensureStorageSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(secretBytes)
        val combined = byteArrayOf(iv.size.toByte()) + iv + ciphertext
        return Base64.getEncoder().encodeToString(combined)
    }

    fun decryptSecretFromStorage(encoded: String): ByteArray? {
        return runCatching {
            val raw = Base64.getDecoder().decode(encoded)
            val ivLen = raw[0].toInt() and 0xFF
            require(ivLen in 12..16 && raw.size > ivLen + 17)
            val iv = raw.copyOfRange(1, 1 + ivLen)
            val ciphertext = raw.copyOfRange(1 + ivLen, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, ensureStorageSecretKey(), GCMParameterSpec(128, iv))
            cipher.doFinal(ciphertext)
        }.getOrNull()
    }

    fun checkAndRecordNonce(nonce: String): Boolean = replayCache.checkAndRecord(nonce)

    fun sha256Hex(data: ByteArray): String = SecurityPureCrypto.sha256Hex(data)

    fun generateRandomTokenHex(byteLength: Int): String = SecurityPureCrypto.generateRandomTokenHex(byteLength)

    companion object {
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val IDENTITY_KEY_ALIAS = "melanie_ecosystem_identity_ec_v1"
        private const val STORAGE_KEY_ALIAS = "melanie_ecosystem_storage_aes_v1"
    }
}
