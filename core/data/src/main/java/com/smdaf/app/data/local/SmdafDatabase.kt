package com.smdaf.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        LibraryVideoEntity::class,
        FavoriteCategoryEntity::class,
        SearchHistoryEntity::class,
        PlaybackProgressEntity::class,
        PageStateSnapshotEntity::class,
        CreatorGroupEntity::class,
        CreatorGroupMemberEntity::class,
    ],
    version = 3,
    exportSchema = true,
)
abstract class SmdafDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun playbackProgressDao(): PlaybackProgressDao
    abstract fun pageStateSnapshotDao(): PageStateSnapshotDao
    abstract fun creatorGroupDao(): CreatorGroupDao

    companion object {
        const val DATABASE_NAME = "smdaf.db"

        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `creator_groups` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `sort_order` INTEGER NOT NULL,
                        `created_at_epoch_millis` INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `creator_group_members` (
                        `group_id` INTEGER NOT NULL,
                        `creator_mid` INTEGER NOT NULL,
                        PRIMARY KEY(`group_id`, `creator_mid`),
                        FOREIGN KEY(`group_id`) REFERENCES `creator_groups`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_creator_group_members_creator_mid`
                    ON `creator_group_members` (`creator_mid`)
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `playback_progress_new` (
                        `bvid` TEXT NOT NULL,
                        `cid` INTEGER NOT NULL,
                        `position_ms` INTEGER NOT NULL,
                        `duration_ms` INTEGER NOT NULL,
                        `updated_at_epoch_millis` INTEGER NOT NULL,
                        PRIMARY KEY(`bvid`, `cid`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    INSERT OR REPLACE INTO `playback_progress_new` (`bvid`, `cid`, `position_ms`, `duration_ms`, `updated_at_epoch_millis`)
                    SELECT `bvid`, `cid`, `position_ms`, `duration_ms`, `updated_at_epoch_millis`
                    FROM `playback_progress`
                    """.trimIndent(),
                )
                db.execSQL("DROP TABLE `playback_progress`")
                db.execSQL("ALTER TABLE `playback_progress_new` RENAME TO `playback_progress`")
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_playback_progress_updated_at_epoch_millis`
                    ON `playback_progress` (`updated_at_epoch_millis`)
                    """.trimIndent(),
                )
            }
        }

        fun create(context: Context): SmdafDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                SmdafDatabase::class.java,
                DATABASE_NAME,
            )
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3)
                .build()
    }
}
