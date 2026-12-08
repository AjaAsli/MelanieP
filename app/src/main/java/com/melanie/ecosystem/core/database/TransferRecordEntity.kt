package com.melanie.ecosystem.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "transfer_records")
data class TransferRecordEntity(
    @PrimaryKey
    val transferId: String,
    val peerDeviceId: String,
    val peerDeviceName: String,
    val fileName: String,
    val mimeType: String,
    val fileSizeBytes: Long,
    val direction: String, // "OUTGOING" or "INCOMING"
    val status: String,    // "COMPLETED", "FAILED", "CANCELLED"
    val localUriOrPath: String?,
    val errorMessage: String?,
    val timestampMillis: Long
)
