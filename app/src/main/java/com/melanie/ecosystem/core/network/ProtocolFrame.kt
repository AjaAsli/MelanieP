package com.melanie.ecosystem.core.network

import com.melanie.ecosystem.core.common.ProtocolConstants
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.charset.StandardCharsets

class ProtocolException(message: String) : IOException(message)

data class ProtocolFrame(
    val type: Byte,
    val payload: ByteArray
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is ProtocolFrame) return false
        return type == other.type && payload.contentEquals(other.payload)
    }

    override fun hashCode(): Int {
        var result = type.toInt()
        result = 31 * result + payload.contentHashCode()
        return result
    }

    companion object {
        private val MAGIC_BYTES = ProtocolConstants.MAGIC_HEADER.toByteArray(StandardCharsets.US_ASCII)

        fun writeTo(output: DataOutputStream, type: Byte, payload: ByteArray) {
            if (payload.size > ProtocolConstants.MAX_FRAME_SIZE_BYTES) {
                throw ProtocolException("Outgoing frame exceeds maximum allowed size: ${payload.size}")
            }
            output.write(MAGIC_BYTES)
            output.writeByte(ProtocolConstants.PROTOCOL_VERSION.toInt())
            output.writeByte(type.toInt())
            output.writeInt(payload.size)
            if (payload.isNotEmpty()) {
                output.write(payload)
            }
            output.flush()
        }

        fun readFrom(input: DataInputStream): ProtocolFrame {
            val magic = ByteArray(4)
            try {
                input.readFully(magic)
            } catch (e: EOFException) {
                throw ProtocolException("Connection closed before frame header")
            }
            if (!magic.contentEquals(MAGIC_BYTES)) {
                throw ProtocolException("Invalid protocol magic header")
            }
            val version = input.readByte()
            if (version != ProtocolConstants.PROTOCOL_VERSION) {
                throw ProtocolException("Unsupported protocol version: $version")
            }
            val type = input.readByte()
            val length = input.readInt()
            if (length < 0 || length > ProtocolConstants.MAX_FRAME_SIZE_BYTES) {
                throw ProtocolException("Invalid or oversized frame length: $length")
            }
            val payload = ByteArray(length)
            if (length > 0) {
                input.readFully(payload)
            }
            return ProtocolFrame(type = type, payload = payload)
        }
    }
}
