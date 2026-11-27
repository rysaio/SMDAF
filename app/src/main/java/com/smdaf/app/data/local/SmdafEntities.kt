package com.smdaf.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import com.smdaf.app.domain.LibraryVideo

object LibraryListType {
    const val HISTORY = "history"
    const val FAVORITE = "favorite"
    const val LIKED = "liked"
}

@Entity(
    tableName = "library_videos",
    primaryKeys = ["list_type", "bvid"],
    indices = [Index(value = ["list_type", "viewed_at_epoch_millis"])],
)
data class LibraryVideoEntity(
    @ColumnInfo(name = "list_type")
    val listType: String,
    @ColumnInfo(name = "bvid")
    val bvid: String,
    @ColumnInfo(name = "title")
    val title: String,
    @ColumnInfo(name = "creator_name")
    val creatorName: String,
    @ColumnInfo(name = "creator_id")
    val creatorId: Long,
    @ColumnInfo(name = "cover_url")
    val coverUrl: String,
    @ColumnInfo(name = "duration_text")
    val durationText: String = "",
    @ColumnInfo(name = "viewed_at_epoch_millis")
    val viewedAtEpochMillis: Long = 0L,
    @ColumnInfo(name = "category")
    val category: String = "",
)

fun LibraryVideoEntity.toDomain(): LibraryVideo = LibraryVideo(
    bvid = bvid,
    title = title,
    creatorName = creatorName,
    creatorId = creatorId,
    coverUrl = coverUrl,
    durationText = durationText,
    viewedAtEpochMillis = viewedAtEpochMillis,
    category = category,
)

fun LibraryVideo.toEntity(
    listType: String,
    viewedAtEpochMillis: Long = this.viewedAtEpochMillis,
    category: String = this.category,
): LibraryVideoEntity = LibraryVideoEntity(
    listType = listType,
    bvid = bvid,
    title = title,
    creatorName = creatorName,
    creatorId = creatorId,
    coverUrl = coverUrl,
    durationText = durationText,
    viewedAtEpochMillis = viewedAtEpochMillis,
    category = category,
)

@Entity(tableName = "favorite_categories")
data class FavoriteCategoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "created_at_epoch_millis")
    val createdAtEpochMillis: Long,
)

@Entity(tableName = "search_history")
data class SearchHistoryEntity(
    @PrimaryKey
    @ColumnInfo(name = "query")
    val query: String,
    @ColumnInfo(name = "searched_at_epoch_millis")
    val searchedAtEpochMillis: Long,
)

/** 预留表：断点续播进度记录（当前仅建表与 DAO，后续播放器功能直接接入）。 */
@Entity(
    tableName = "playback_progress",
    indices = [Index(value = ["updated_at_epoch_millis"])],
)
data class PlaybackProgressEntity(
    @PrimaryKey
    @ColumnInfo(name = "bvid")
    val bvid: String,
    @ColumnInfo(name = "cid")
    val cid: Long,
    @ColumnInfo(name = "position_ms")
    val positionMs: Long,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long,
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long,
)

/** 预留表：页面状态暂存与首屏冷启动快照（当前仅建表与 DAO，后续页面直接接入）。 */
@Entity(
    tableName = "page_state_snapshots",
    indices = [Index(value = ["expires_at_epoch_millis"])],
)
data class PageStateSnapshotEntity(
    @PrimaryKey
    @ColumnInfo(name = "snapshot_key")
    val snapshotKey: String,
    @ColumnInfo(name = "payload_json")
    val payloadJson: String,
    @ColumnInfo(name = "schema_version")
    val schemaVersion: Int,
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long,
    @ColumnInfo(name = "expires_at_epoch_millis")
    val expiresAtEpochMillis: Long? = null,
)
