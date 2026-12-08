package com.melanie.ecosystem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface PairedDeviceDao {
    @Query("SELECT * FROM paired_devices ORDER BY lastSeenMillis DESC")
    fun observeAll(): Flow<List<PairedDeviceEntity>>

    @Query("SELECT * FROM paired_devices ORDER BY lastSeenMillis DESC")
    suspend fun getAll(): List<PairedDeviceEntity>

    @Query("SELECT * FROM paired_devices WHERE deviceId = :deviceId LIMIT 1")
    suspend fun getById(deviceId: String): PairedDeviceEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(device: PairedDeviceEntity)

    @Query("UPDATE paired_devices SET lastHost = :host, lastPort = :port, lastSeenMillis = :lastSeenMillis WHERE deviceId = :deviceId")
    suspend fun updateEndpoint(deviceId: String, host: String, port: Int, lastSeenMillis: Long)

    @Query("UPDATE paired_devices SET isClipboardTarget = :enabled WHERE deviceId = :deviceId")
    suspend fun setClipboardTarget(deviceId: String, enabled: Boolean)

    @Query("DELETE FROM paired_devices WHERE deviceId = :deviceId")
    suspend fun deleteById(deviceId: String)
}

@Dao
interface TransferRecordDao {
    @Query("SELECT * FROM transfer_records ORDER BY timestampMillis DESC LIMIT 100")
    fun observeRecent(): Flow<List<TransferRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: TransferRecordEntity)

    @Query("DELETE FROM transfer_records")
    suspend fun clearAll()
}

@Dao
interface ActivityEventDao {
    @Query("SELECT * FROM activity_events ORDER BY timestampMillis DESC LIMIT 50")
    fun observeRecent(): Flow<List<ActivityEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: ActivityEventEntity)

    @Query("DELETE FROM activity_events WHERE id NOT IN (SELECT id FROM activity_events ORDER BY timestampMillis DESC LIMIT 100)")
    suspend fun trimOld()
}
