package com.melanie.ecosystem.core.security

import org.json.JSONObject

data class PairingPayload(
    val version: Int = 1,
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
            put("mdl", model)
            put("host", host)
            put("port", port)
            put("pub", identityPublicKeyBase64)
            put("tok", pairingToken)
            put("ts", createdAtMillis)
        }.toString()
    }

    companion object {
        fun fromJsonString(raw: String): Result<PairingPayload> = runCatching {
            val trimmed = raw.trim()
            val obj = JSONObject(trimmed)
            val version = obj.optInt("v", 1)
            require(version == 1) { "Unsupported pairing protocol version: $version" }

            val deviceId = obj.getString("id").trim()
            val deviceName = obj.getString("name").trim()
            val manufacturer = obj.optString("mfg", "Unknown").trim()
            val model = obj.optString("mdl", "Android").trim()
            val host = obj.getString("host").trim()
            val port = obj.getInt("port")
            val pub = obj.getString("pub").trim()
            val token = obj.getString("tok").trim()
            val ts = obj.optLong("ts", 0L)

            require(deviceId.length in 16..128) { "Invalid device ID" }
            require(deviceName.isNotEmpty() && deviceName.length <= 80) { "Invalid device name" }
            require(host.isNotEmpty() && host.length <= 64) { "Invalid host address" }
            require(port in 1024..65535) { "Invalid TCP port" }
            require(pub.isNotEmpty() && pub.length <= 512) { "Invalid public key" }
            require(token.length in 16..128) { "Invalid pairing token" }

            PairingPayload(
                version = version,
                deviceId = deviceId,
                deviceName = deviceName,
                manufacturer = manufacturer,
                model = model,
                host = host,
                port = port,
                identityPublicKeyBase64 = pub,
                pairingToken = token,
                createdAtMillis = ts
            )
        }
    }
}
