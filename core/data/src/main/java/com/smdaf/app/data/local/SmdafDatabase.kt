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
        DiscoverExposureEntity::class,
        DiscoverBlockedCreatorEntity::class,
        WatchTelemetryEntity::class,
        VideoMetadataEntity::class,
        TagIdCacheEntity::class,
    ],
    version = 5,
    exportSchema = true,
)
abstract class SmdafDatabase : RoomDatabase() {
    abstract fun libraryDao(): LibraryDao
    abstract fun playbackProgressDao(): PlaybackProgressDao
    abstract fun pageStateSnapshotDao(): PageStateSnapshotDao
    abstract fun creatorGroupDao(): CreatorGroupDao
    abstract fun discoverLedgerDao(): DiscoverLedgerDao
    abstract fun watchTelemetryDao(): WatchTelemetryDao
    abstract fun videoMetadataDao(): VideoMetadataDao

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

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discover_exposure_ledger` (
                        `bvid` TEXT NOT NULL,
                        `creator_id` INTEGER NOT NULL,
                        `canonical_title` TEXT NOT NULL,
                        `title_mask` INTEGER NOT NULL,
                        `topic` TEXT NOT NULL,
                        `first_shown_at_sec` INTEGER NOT NULL,
                        `last_shown_at_sec` INTEGER NOT NULL,
                        `impression_count` INTEGER NOT NULL,
                        `feedback_state` INTEGER NOT NULL,
                        PRIMARY KEY(`bvid`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_discover_exposure_ledger_last_shown_at_sec`
                    ON `discover_exposure_ledger` (`last_shown_at_sec`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_discover_exposure_ledger_creator_id_last_shown_at_sec`
                    ON `discover_exposure_ledger` (`creator_id`, `last_shown_at_sec`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `discover_blocked_creators` (
                        `creator_id` INTEGER NOT NULL,
                        `creator_name` TEXT NOT NULL,
                        `blocked_at_sec` INTEGER NOT NULL,
                        PRIMARY KEY(`creator_id`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `watch_telemetry` (
                        `bvid` TEXT NOT NULL,
                        `creator_id` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `max_position_ms` INTEGER NOT NULL,
                        `duration_ms` INTEGER NOT NULL,
                        `completed` INTEGER NOT NULL,
                        `updated_at_epoch_millis` INTEGER NOT NULL,
                        PRIMARY KEY(`bvid`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_watch_telemetry_updated_at_epoch_millis`
                    ON `watch_telemetry` (`updated_at_epoch_millis`)
                    """.trimIndent(),
                )
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `video_metadata_cache` (
                        `bvid` TEXT NOT NULL,
                        `creator_id` INTEGER NOT NULL,
                        `creator_name` TEXT NOT NULL,
                        `title` TEXT NOT NULL,
                        `tname` TEXT NOT NULL,
                        `tags_csv` TEXT NOT NULL,
                        `tag_ids_csv` TEXT NOT NULL,
                        `is_vertical` INTEGER NOT NULL,
                        `duration_sec` INTEGER NOT NULL,
                        `updated_at_sec` INTEGER NOT NULL,
                        PRIMARY KEY(`bvid`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_video_metadata_cache_updated_at_sec`
                    ON `video_metadata_cache` (`updated_at_sec`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_video_metadata_cache_is_vertical_updated_at_sec`
                    ON `video_metadata_cache` (`is_vertical`, `updated_at_sec`)
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `tag_id_cache` (
                        `tag_name` TEXT NOT NULL,
                        `tag_id` INTEGER NOT NULL,
                        `use_count` INTEGER NOT NULL,
                        `updated_at_sec` INTEGER NOT NULL,
                        PRIMARY KEY(`tag_name`)
                    )
                    """.trimIndent(),
                )
                db.execSQL(
                    """
                    CREATE INDEX IF NOT EXISTS `index_tag_id_cache_updated_at_sec`
                    ON `tag_id_cache` (`updated_at_sec`)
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
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5)
                .build()
    }
}
