package com.melanie.ecosystem

import com.melanie.ecosystem.core.common.FormatUtils
import com.melanie.ecosystem.core.security.SecurityPureCrypto
import com.melanie.ecosystem.domain.ActiveTransferItem
import com.melanie.ecosystem.domain.TransferDirection
import com.melanie.ecosystem.domain.TransferState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class FormatUtilsAndTransferTest {

    @Test
    fun sanitizeFileNamePreventsTraversalAndControlChars() {
        assertEquals("passwd", FormatUtils.sanitizeFileName("../../etc/passwd"))
        assertEquals("secret.txt", FormatUtils.sanitizeFileName("C:\\Users\\test\\..\\secret.txt"))
        assertEquals("report_2026.pdf", FormatUtils.sanitizeFileName("report\n2026.pdf"))
        assertFalse(FormatUtils.sanitizeFileName("../../../..").contains(".."))
        assertTrue(FormatUtils.sanitizeFileName("   ").startsWith("received_file_"))
    }

    @Test
    fun sha256IntegrityDetectsModification() {
        val original = "File contents for Melanie Ecosystem".toByteArray(StandardCharsets.UTF_8)
        val modified = "File contents for Melanie Ecosistem".toByteArray(StandardCharsets.UTF_8)

        val hash1 = SecurityPureCrypto.sha256Hex(original)
        val hash2 = SecurityPureCrypto.sha256Hex(modified)
        assertNotEquals(hash1, hash2)
        assertEquals(64, hash1.length)
    }

    @Test
    fun transferProgressAndCancelledStateAreAccurate() {
        val item = ActiveTransferItem(
            transferId = "tx-1",
            peerDeviceId = "peer-1",
            peerDeviceName = "Redmi Note",
            fileName = "photo.jpg",
            mimeType = "image/jpeg",
            sourceUri = null,
            totalBytes = 1000L,
            transferredBytes = 250L,
            speedBytesPerSec = 500L,
            etaSeconds = 1L,
            direction = TransferDirection.OUTGOING,
            state = TransferState.CANCELLED,
            errorMessage = "Cancelled by user"
        )
        assertEquals(0.25f, item.progressFraction, 0.001f)
        assertNotEquals(TransferState.COMPLETED, item.state)
    }
}
