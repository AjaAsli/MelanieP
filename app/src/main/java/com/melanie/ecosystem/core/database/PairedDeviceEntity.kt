package com.melanie.ecosystem.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "paired_devices")
data class PairedDeviceEntity(
    @PrimaryKey
    val deviceId: String,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val lastKnownHost: String,
    val lastKnownPort: Int,
    val identityPublicKeyBase64: String,
    val pairedAtMillis: Long,
    val lastSeenAtMillis: Long,
    val clipboardSyncTarget: Boolean = true
)
