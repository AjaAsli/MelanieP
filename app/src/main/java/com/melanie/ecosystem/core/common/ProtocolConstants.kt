package com.melanie.ecosystem.core.common

object ProtocolConstants {
    const val MAGIC_HEADER = "MEL1"
    const val PROTOCOL_VERSION: Byte = 1
    const val DEFAULT_SERVER_PORT = 45888
    const val NSD_SERVICE_TYPE = "_melanie._tcp."
    const val NSD_DISCOVERY_TIMEOUT_MS = 15_000L

    const val FILE_CHUNK_SIZE_BYTES = 64 * 1024 // 64 KB
    const val MAX_FRAME_SIZE_BYTES = 4 * 1024 * 1024 // 4 MB upper bound for safe allocation
    const val SOCKET_CONNECT_TIMEOUT_MS = 8_000
    const val SOCKET_READ_TIMEOUT_MS = 20_000

    // Frame Message Types
    const val TYPE_PAIR_HELLO: Byte = 0x01
    const val TYPE_PAIR_RESPONSE: Byte = 0x02
    const val TYPE_PAIR_CONFIRM: Byte = 0x03
    const val TYPE_PING: Byte = 0x10
    const val TYPE_PONG: Byte = 0x11
    const val TYPE_FILE_OFFER: Byte = 0x20
    const val TYPE_FILE_ACCEPT: Byte = 0x21
    const val TYPE_FILE_REJECT: Byte = 0x22
    const val TYPE_FILE_CHUNK: Byte = 0x23
    const val TYPE_FILE_COMPLETE: Byte = 0x24
    const val TYPE_FILE_CANCEL: Byte = 0x25
    const val TYPE_CLIPBOARD_PUSH: Byte = 0x30
    const val TYPE_FINDER_RING: Byte = 0x40
    const val TYPE_ACK: Byte = 0x70
    const val TYPE_ERROR: Byte = 0x7F
}
