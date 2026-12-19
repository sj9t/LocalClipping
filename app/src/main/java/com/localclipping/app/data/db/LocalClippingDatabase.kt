package com.localclipping.app.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        ClipProjectEntity::class,
        SavedClipEntity::class,
        ExportJobEntity::class
    ],
    version = 1,
    exportSchema = true
)
abstract class LocalClippingDatabase : RoomDatabase() {
    abstract fun projectDao(): ClipProjectDao
    abstract fun savedClipDao(): SavedClipDao
    abstract fun exportJobDao(): ExportJobDao

    companion object {
        @Volatile
        private var INSTANCE: LocalClippingDatabase? = null

        fun getInstance(context: Context): LocalClippingDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    LocalClippingDatabase::class.java,
                    "local_clipping.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
