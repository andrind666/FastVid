package com.fast.vid.data

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [ProjectEntity::class, ProjectSegmentEntity::class],
    version = 1,
    exportSchema = false,
)
abstract class FastVidDatabase : RoomDatabase() {
    abstract fun projectDao(): ProjectDao

    companion object {
        private const val DB_NAME = "fastvid.db"

        @Volatile
        private var instance: FastVidDatabase? = null

        fun getInstance(context: Context): FastVidDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    FastVidDatabase::class.java,
                    DB_NAME,
                ).build().also { instance = it }
            }
        }
    }
}
