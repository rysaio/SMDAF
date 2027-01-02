package com.smdaf.app.data.local

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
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

/** 视频断点续播记录（按 `(bvid, cid)` 复合主键独立记录多 P 各分集进度）。 */
@Entity(
    tableName = "playback_progress",
    primaryKeys = ["bvid", "cid"],
    indices = [Index(value = ["updated_at_epoch_millis"])],
)
data class PlaybackProgressEntity(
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

/** 用户在关注页手动创建的聚合 UP 分类。 */
@Entity(tableName = "creator_groups")
data class CreatorGroupEntity(
    @PrimaryKey(autoGenerate = true)
    @ColumnInfo(name = "id")
    val id: Long = 0L,
    @ColumnInfo(name = "name")
    val name: String,
    @ColumnInfo(name = "sort_order")
    val sortOrder: Int = 0,
    @ColumnInfo(name = "created_at_epoch_millis")
    val createdAtEpochMillis: Long,
)

/** 发现页跨会话曝光、标题去重指纹与本地负反馈账本。 */
@Entity(
    tableName = "discover_exposure_ledger",
    indices = [
        Index(value = ["last_shown_at_sec"]),
        Index(value = ["creator_id", "last_shown_at_sec"]),
    ],
)
data class DiscoverExposureEntity(
    @PrimaryKey
    @ColumnInfo(name = "bvid")
    val bvid: String,
    @ColumnInfo(name = "creator_id")
    val creatorId: Long = 0L,
    @ColumnInfo(name = "canonical_title")
    val canonicalTitle: String = "",
    @ColumnInfo(name = "title_mask")
    val titleMask: Long = 0L,
    @ColumnInfo(name = "topic")
    val topic: String = "",
    @ColumnInfo(name = "first_shown_at_sec")
    val firstShownAtSec: Long = 0L,
    @ColumnInfo(name = "last_shown_at_sec")
    val lastShownAtSec: Long = 0L,
    @ColumnInfo(name = "impression_count")
    val impressionCount: Int = 1,
    /** 0 = 普通曝光，1 = 本地不感兴趣。 */
    @ColumnInfo(name = "feedback_state")
    val feedbackState: Int = 0,
)

/** 发现页本地屏蔽的 UP 主（仅本机生效，不上报 B 站）。 */
@Entity(tableName = "discover_blocked_creators")
data class DiscoverBlockedCreatorEntity(
    @PrimaryKey
    @ColumnInfo(name = "creator_id")
    val creatorId: Long,
    @ColumnInfo(name = "creator_name")
    val creatorName: String = "",
    @ColumnInfo(name = "blocked_at_sec")
    val blockedAtSec: Long = 0L,
)

/** 本机观看完播遥测（与断点续播表解耦，避免播完归零续播位置时丢失完播记录）。 */
@Entity(
    tableName = "watch_telemetry",
    indices = [Index(value = ["updated_at_epoch_millis"])],
)
data class WatchTelemetryEntity(
    @PrimaryKey
    @ColumnInfo(name = "bvid")
    val bvid: String,
    @ColumnInfo(name = "creator_id")
    val creatorId: Long = 0L,
    @ColumnInfo(name = "title")
    val title: String = "",
    @ColumnInfo(name = "max_position_ms")
    val maxPositionMs: Long = 0L,
    @ColumnInfo(name = "duration_ms")
    val durationMs: Long = 0L,
    @ColumnInfo(name = "completed")
    val completed: Boolean = false,
    @ColumnInfo(name = "updated_at_epoch_millis")
    val updatedAtEpochMillis: Long = 0L,
)

/** 聚合 UP 分类与成员 UP（mid）的多对多映射表，删除分类时级联清理成员。 */
@Entity(
    tableName = "creator_group_members",
    primaryKeys = ["group_id", "creator_mid"],
    foreignKeys = [
        ForeignKey(
            entity = CreatorGroupEntity::class,
            parentColumns = ["id"],
            childColumns = ["group_id"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index(value = ["creator_mid"])],
)
data class CreatorGroupMemberEntity(
    @ColumnInfo(name = "group_id")
    val groupId: Long,
    @ColumnInfo(name = "creator_mid")
    val creatorMid: Long,
)

/** 本机视频标签与方向元数据缓存，为端侧图谱与神经排序提供真实标签及横竖屏信号。 */
@Entity(
    tableName = "video_metadata_cache",
    indices = [Index(value = ["updated_at_sec"]), Index(value = ["is_vertical", "updated_at_sec"])],
)
data class VideoMetadataEntity(
    @PrimaryKey
    @ColumnInfo(name = "bvid")
    val bvid: String,
    @ColumnInfo(name = "creator_id")
    val creatorId: Long = 0L,
    @ColumnInfo(name = "creator_name")
    val creatorName: String = "",
    @ColumnInfo(name = "title")
    val title: String = "",
    @ColumnInfo(name = "tname")
    val tname: String = "",
    @ColumnInfo(name = "tags_csv")
    val tagsCsv: String = "",
    @ColumnInfo(name = "tag_ids_csv")
    val tagIdsCsv: String = "",
    @ColumnInfo(name = "is_vertical")
    val isVertical: Boolean = false,
    @ColumnInfo(name = "duration_sec")
    val durationSec: Long = 0L,
    @ColumnInfo(name = "updated_at_sec")
    val updatedAtSec: Long = 0L,
)

/** B 站标签名到 tag_id 的本地映射缓存，减少标签扩散时的重复名称解析请求。 */
@Entity(
    tableName = "tag_id_cache",
    indices = [Index(value = ["updated_at_sec"])],
)
data class TagIdCacheEntity(
    @PrimaryKey
    @ColumnInfo(name = "tag_name")
    val tagName: String,
    @ColumnInfo(name = "tag_id")
    val tagId: Long,
    @ColumnInfo(name = "use_count")
    val useCount: Long = 0L,
    @ColumnInfo(name = "updated_at_sec")
    val updatedAtSec: Long = 0L,
)
