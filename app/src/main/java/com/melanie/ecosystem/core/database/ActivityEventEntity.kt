package com.melanie.ecosystem.core.database

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "activity_events")
data class ActivityEventEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    val category: String, // "PAIRING", "TRANSFER", "CLIPBOARD", "FINDER", "SYSTEM"
    val title: String,
    val detail: String,
    val timestampMillis: Long
)
