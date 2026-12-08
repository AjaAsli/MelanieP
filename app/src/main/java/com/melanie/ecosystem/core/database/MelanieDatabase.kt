package com.melanie.ecosystem.core.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        PairedDeviceEntity::class,
        TransferRecordEntity::class,
        ActivityEventEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class MelanieDatabase : RoomDatabase() {
    abstract fun pairedDeviceDao(): PairedDeviceDao
    abstract fun transferRecordDao(): TransferRecordDao
    abstract fun activityEventDao(): ActivityEventDao

    companion object {
        @Volatile
        private var INSTANCE: MelanieDatabase? = null

        fun getInstance(context: Context): MelanieDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    MelanieDatabase::class.java,
                    "melanie_ecosystem.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
