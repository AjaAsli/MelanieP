package com.melanie.ecosystem.core.database

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface ActivityEventDao {

    @Query("SELECT * FROM activity_events ORDER BY timestampMillis DESC LIMIT 30")
    fun observeRecent(): Flow<List<ActivityEventEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(event: ActivityEventEntity)

    @Query("DELETE FROM activity_events WHERE id NOT IN (SELECT id FROM activity_events ORDER BY timestampMillis DESC LIMIT 50)")
    suspend fun trimOld()
}
