package com.melanie.ecosystem.core.network

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.nio.charset.StandardCharsets

object EcosystemProtocol {
    const val SERVICE_TYPE = "_melanie._tcp."
    const val DEFAULT_PORT = 47621
    const val PROTOCOL_VERSION = 1
    const val FILE_CHUNK_SIZE = 64 * 1024 // 64 KB chunks for low RAM usage
    const val MAX_CONTROL_FRAME_BYTES = 256 * 1024 // 256 KB max JSON control frame
    const val MAX_ENCRYPTED_FRAME_BYTES = 2 * 1024 * 1024 // 2 MB max frame

    private val MAGIC = byteArrayOf('M'.code.toByte(), 'E'.code.toByte(), 'L'.code.toByte(), '1'.code.toByte())

    // Unencrypted handshake frames (authenticated via ECDSA signatures + ECDH)
    const val TYPE_PAIR_REQUEST: Byte = 0x01
    const val TYPE_PAIR_RESPONSE: Byte = 0x02
    const val TYPE_AUTH_HELLO: Byte = 0x10
    const val TYPE_AUTH_ACK: Byte = 0x11

    // AES-256-GCM encrypted session frames
    const val TYPE_PING: Byte = 0x20
    const val TYPE_PONG: Byte = 0x21
    const val TYPE_FILE_OFFER: Byte = 0x30
    const val TYPE_FILE_ACCEPT: Byte = 0x31
    const val TYPE_FILE_CHUNK: Byte = 0x32
    const val TYPE_FILE_COMPLETE: Byte = 0x33
    const val TYPE_CLIPBOARD_PUSH: Byte = 0x40
    const val TYPE_FIND_RING: Byte = 0x50
    const val TYPE_FIND_ACK: Byte = 0x51

    data class RawFrame(
        val type: Byte,
        val payload: ByteArray
    )

    @Synchronized
    fun writeFrame(out: DataOutputStream, type: Byte, payload: ByteArray) {
        out.write(MAGIC)
        out.writeByte(type.toInt())
        out.writeInt(payload.size)
        if (payload.isNotEmpty()) {
            out.write(payload)
        }
        out.flush()
    }

    fun writeJsonFrame(out: DataOutputStream, type: Byte, json: String) {
        writeFrame(out, type, json.toByteArray(StandardCharsets.UTF_8))
    }

    fun readFrame(input: DataInputStream, maxBytes: Int = MAX_ENCRYPTED_FRAME_BYTES): RawFrame {
        val magicBuf = ByteArray(4)
        try {
            input.readFully(magicBuf)
        } catch (e: EOFException) {
            throw e
        }
        if (!magicBuf.contentEquals(MAGIC)) {
            throw IllegalStateException("Invalid Melanie protocol magic header")
        }
        val type = input.readByte()
        val length = input.readInt()
        if (length < 0 || length > maxBytes) {
            throw IllegalStateException("Invalid frame payload length: $length")
        }
        val payload = ByteArray(length)
        if (length > 0) {
            input.readFully(payload)
        }
        return RawFrame(type = type, payload = payload)
    }
}
