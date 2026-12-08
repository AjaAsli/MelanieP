package com.melanie.ecosystem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface TransferRecordDao {

    @Query("SELECT * FROM transfer_records ORDER BY timestampMillis DESC LIMIT 100")
    fun observeRecent(): Flow<List<TransferRecordEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(record: TransferRecordEntity)

    @Query("DELETE FROM transfer_records")
    suspend fun clearAll()
}
