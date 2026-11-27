package com.smdaf.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [
        LibraryVideoEntity::class,
        FavoriteCategoryEntity::class,
        SearchHistoryEntity::class,
        PlaybackProgressEntity::class,
        PageStateSnapshotEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class SmdafDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun playbackProgressDao(): PlaybackProgressDao
    abstract fun pageStateSnapshotDao(): PageStateSnapshotDao

    companion object {
        const val DATABASE_NAME = "smdaf.db"

        fun create(context: Context): SmdafDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SmdafDatabase::class.java,
                DATABASE_NAME,
            ).build()
    }
}
