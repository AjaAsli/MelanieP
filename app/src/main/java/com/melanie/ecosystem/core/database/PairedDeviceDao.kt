package com.melanie.ecosystem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PairedDeviceDao {

    @Query("SELECT * FROM paired_devices ORDER BY lastSeenAtMillis DESC")
    fun observeAll(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices ORDER BY lastSeenAtMillis DESC")
    suspend fun getAll(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getById(deviceId: String): PairedDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: PairedDeviceEntity)

    @Query("UPDATE paired_devices SET lastKnownHost = :host, lastKnownPort = :port, lastSeenAtMillis = :seenAt WHERE deviceId = :deviceId")
    suspend fun updateEndpoint(deviceId: String, host: String, port: Int, seenAt: Long)

    @Query("UPDATE paired_devices SET clipboardSyncTarget = :enabled WHERE deviceId = :deviceId")
    suspend fun setClipboardTarget(deviceId: String, enabled: Boolean)

    @Query("DELETE FROM paired_devices WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)
}
