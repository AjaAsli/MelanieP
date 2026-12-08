package com.melanie.ecosystem

import com.melanie.ecosystem.core.security.PairingPayload
import com.melanie.ecosystem.core.security.ReplayNonceCache
import com.melanie.ecosystem.core.security.SecurityPureCrypto
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import javax.crypto.AEADBadTagException

class SecurityPureCryptoTest {

    @Test
    fun aesGcmEncryptDecryptRoundTrip_andRejectWrongKeyOrTamper() {
        val key = SecurityPureCrypto.generateRandomBytes(32)
        val wrongKey = SecurityPureCrypto.generateRandomBytes(32)
        val plaintext = "Melanie Ecosystem Secret Payload".toByteArray(StandardCharsets.UTF_8)
        val aad = "frame-1".toByteArray(StandardCharsets.UTF_8)

        val encrypted = SecurityPureCrypto.encryptAesGcm(key, plaintext, aad)
        val decrypted = SecurityPureCrypto.decryptAesGcm(key, encrypted, aad)
        assertArrayEquals(plaintext, decrypted)

        // Wrong key must fail authentication
        var wrongKeyFailed = false
        try {
            SecurityPureCrypto.decryptAesGcm(wrongKey, encrypted, aad)
        } catch (_: AEADBadTagException) {
            wrongKeyFailed = true
        }
        assertTrue("Expected AEADBadTagException for wrong key", wrongKeyFailed)

        // Modified ciphertext must fail authentication
        val tampered = encrypted.copyOf()
        tampered[tampered.lastIndex] = (tampered[tampered.lastIndex].toInt() xor 0xFF).toByte()
        var tamperFailed = false
        try {
            SecurityPureCrypto.decryptAesGcm(key, tampered, aad)
        } catch (_: AEADBadTagException) {
            tamperFailed = true
        }
        assertTrue("Expected AEADBadTagException for tampered ciphertext", tamperFailed)

        // Wrong AAD must fail authentication
        var aadFailed = false
        try {
            SecurityPureCrypto.decryptAesGcm(key, encrypted, "frame-2".toByteArray(StandardCharsets.UTF_8))
        } catch (_: AEADBadTagException) {
            aadFailed = true
        }
        assertTrue("Expected AEADBadTagException for mismatched AAD", aadFailed)
    }

    @Test
    fun ecdhHkdfAndSasAreSymmetricBetweenPeers() {
        val idA = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val idB = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val ephA = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val ephB = SecurityPureCrypto.generateEphemeralEcKeyPair()

        val secretA = SecurityPureCrypto.computeEcdhSharedSecret(ephA.private, ephB.public)
        val secretB = SecurityPureCrypto.computeEcdhSharedSecret(ephB.private, ephA.public)
        assertArrayEquals(secretA, secretB)

        val salt = "nonceA+nonceB".toByteArray(StandardCharsets.UTF_8)
        val keyA = SecurityPureCrypto.deriveSessionKeyBytes(secretA, salt)
        val keyB = SecurityPureCrypto.deriveSessionKeyBytes(secretB, salt)
        assertEquals(32, keyA.size)
        assertArrayEquals(keyA, keyB)

        val sasA = SecurityPureCrypto.computeSasCode(
            ephA.public.encoded,
            ephB.public.encoded,
            idA.public.encoded,
            idB.public.encoded
        )
        val sasB = SecurityPureCrypto.computeSasCode(
            ephB.public.encoded,
            ephA.public.encoded,
            idB.public.encoded,
            idA.public.encoded
        )
        assertEquals(6, sasA.length)
        assertEquals(sasA, sasB)

        val otherKey = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val mismatchedSas = SecurityPureCrypto.computeSasCode(
            otherKey.public.encoded,
            ephB.public.encoded,
            idA.public.encoded,
            idB.public.encoded
        )
        assertNotEquals(sasA, mismatchedSas)
    }

    @Test
    fun ecdsaSignVerifyAndRejectTamper() {
        val kp = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val message = "PAIR_HELLO|dev1".toByteArray(StandardCharsets.UTF_8)
        val sig = SecurityPureCrypto.signEcdsa(kp.private, message)

        assertTrue(SecurityPureCrypto.verifyEcdsa(kp.public, message, sig))
        assertFalse(SecurityPureCrypto.verifyEcdsa(kp.public, "PAIR_HELLO|dev2".toByteArray(), sig))
    }

    @Test
    fun pairingPayloadSerializationAndExpirationValidation() {
        val kp = SecurityPureCrypto.generateEphemeralEcKeyPair()
        val pubB64 = SecurityPureCrypto.encodePublicKeyBase64(kp.public)
        val now = 1_700_000_000_000L

        val payload = PairingPayload(
            version = 1,
            deviceId = "device-abc-123",
            deviceName = "Pixel 8",
            manufacturer = "Google",
            model = "Pixel 8",
            host = "192.168.1.42",
            port = 45888,
            identityPublicKeyBase64 = pubB64,
            pairingToken = "0123456789abcdef0123456789abcdef",
            createdAtMillis = now
        )

        val json = payload.toJsonString()
        val parsed = PairingPayload.fromJsonString(json)
        assertTrue(parsed.isSuccess)
        assertEquals(payload, parsed.getOrThrow())

        assertFalse(payload.isExpired(now + 60_000L))
        assertTrue(payload.isExpired(now + PairingPayload.PAIRING_EXPIRATION_MS + 1L))

        assertTrue(PairingPayload.fromJsonString("{broken").isFailure)
        assertTrue(PairingPayload.fromJsonString("{\"v\":1,\"id\":\"\",\"port\":45888}").isFailure)
    }

    @Test
    fun replayNonceCacheRejectsDuplicateNonces() {
        val cache = ReplayNonceCache(ttlMillis = 60_000L)
        assertTrue(cache.checkAndRecord("nonce-1", nowMillis = 1000L))
        assertFalse(cache.checkAndRecord("nonce-1", nowMillis = 2000L))
        assertFalse(cache.checkAndRecord("", nowMillis = 2000L))
        assertTrue(cache.checkAndRecord("nonce-2", nowMillis = 2000L))
    }
}
