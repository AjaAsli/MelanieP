package com.melanie.ecosystem.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "paired_devices")
data class PairedDeviceEntity(
    @PrimaryKey val deviceId: String,
    val deviceName: String,
    val manufacturer: String,
    val model: String,
    val lastHost: String,
    val lastPort: Int,
    val identityPublicKeyBase64: String,
    val pairedAtMillis: Long,
    val lastSeenMillis: Long,
    val isClipboardTarget: Boolean = true
)

@Entity(tableName = "transfer_records")
data class TransferRecordEntity(
    @PrimaryKey val transferId: String,
    val peerDeviceId: String,
    val peerDeviceName: String,
    val fileName: String,
    val fileSizeBytes: Long,
    val direction: String, // "OUTGOING" or "INCOMING"
    val status: String, // "COMPLETED", "FAILED", "CANCELLED"
    val sha256Hex: String?,
    val savedLocation: String?,
    val errorMessage: String?,
    val timestampMillis: Long
)

@Entity(tableName = "activity_events")
data class ActivityEventEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val category: String,
    val title: String,
    val detail: String,
    val timestampMillis: Long
)
