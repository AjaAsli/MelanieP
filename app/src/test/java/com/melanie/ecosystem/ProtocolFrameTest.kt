package com.melanie.ecosystem

import com.melanie.ecosystem.core.common.ProtocolConstants
import com.melanie.ecosystem.core.network.ProtocolException
import com.melanie.ecosystem.core.network.ProtocolFrame
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.nio.charset.StandardCharsets

class ProtocolFrameTest {

    @Test
    fun serializeAndParseRoundTrip() {
        val baos = ByteArrayOutputStream()
        val payload = "hello melanie".toByteArray(StandardCharsets.UTF_8)
        ProtocolFrame.writeTo(DataOutputStream(baos), ProtocolConstants.TYPE_PING, payload)

        val parsed = ProtocolFrame.readFrom(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        assertEquals(ProtocolConstants.TYPE_PING, parsed.type)
        assertArrayEquals(payload, parsed.payload)
    }

    @Test
    fun rejectsInvalidMagicHeader() {
        val raw = byteArrayOf('B'.code.toByte(), 'A'.code.toByte(), 'D'.code.toByte(), '1'.code.toByte(), 1, 1, 0, 0, 0, 0)
        var failed = false
        try {
            ProtocolFrame.readFrom(DataInputStream(ByteArrayInputStream(raw)))
        } catch (_: ProtocolException) {
            failed = true
        }
        assertTrue(failed)
    }

    @Test
    fun rejectsOversizedFrameBeforeAllocatingMemory() {
        val baos = ByteArrayOutputStream()
        val out = DataOutputStream(baos)
        out.write(ProtocolConstants.MAGIC_HEADER.toByteArray(StandardCharsets.US_ASCII))
        out.writeByte(ProtocolConstants.PROTOCOL_VERSION.toInt())
        out.writeByte(ProtocolConstants.TYPE_FILE_CHUNK.toInt())
        out.writeInt(ProtocolConstants.MAX_FRAME_SIZE_BYTES + 1)
        out.flush()

        var failed = false
        try {
            ProtocolFrame.readFrom(DataInputStream(ByteArrayInputStream(baos.toByteArray())))
        } catch (_: ProtocolException) {
            failed = true
        }
        assertTrue("Expected ProtocolException for oversized frame", failed)
    }

    @Test
    fun rejectsTruncatedStream() {
        val raw = byteArrayOf('M'.code.toByte(), 'E'.code.toByte())
        var failed = false
        try {
            ProtocolFrame.readFrom(DataInputStream(ByteArrayInputStream(raw)))
        } catch (_: ProtocolException) {
            failed = true
        }
        assertTrue(failed)
    }
}
