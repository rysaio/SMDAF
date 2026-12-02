package com.smdaf.app.data.feed

import com.smdaf.app.data.local.PageStateSnapshotDao
import com.smdaf.app.data.local.PageStateSnapshotEntity
import com.smdaf.app.domain.FollowedCreator
import com.smdaf.app.domain.SubscriptionVideo
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** 账号隔离的关注流持久化快照，用于冷启动秒开与续载游标衔接。 */
@Serializable
data class FollowingFeedSnapshot(
    val userMid: Long,
    val videos: List<SubscriptionVideo>,
    val followedCreators: List<FollowedCreator> = emptyList(),
    val dynamicHasMore: Boolean = false,
    val dynamicNextOffset: String = "",
    val dynamicNextPage: Int = 2,
    val savedAtEpochMillis: Long,
)

/** 关注流快照读写窄接口，供仓库与 JVM 单测解耦复用。 */
interface FollowingSnapshotStore {
    suspend fun read(userMid: Long, nowMs: Long): FollowingFeedSnapshot?

    suspend fun save(snapshot: FollowingFeedSnapshot, expiresAtMs: Long)

    suspend fun clearUser(userMid: Long)

    suspend fun clearAll()
}

object NoOpFollowingSnapshotStore : FollowingSnapshotStore {
    override suspend fun read(userMid: Long, nowMs: Long): FollowingFeedSnapshot? = null

    override suspend fun save(snapshot: FollowingFeedSnapshot, expiresAtMs: Long) = Unit

    override suspend fun clearUser(userMid: Long) = Unit

    override suspend fun clearAll() = Unit
}

/** 基于 Room `page_state_snapshots` 表的持久化关注流快照实现，含版本校验与损坏自愈。 */
class RoomFollowingSnapshotStore(
    private val dao: PageStateSnapshotDao,
    private val json: Json,
) : FollowingSnapshotStore {
    override suspend fun read(userMid: Long, nowMs: Long): FollowingFeedSnapshot? {
        if (userMid <= 0L) return null
        val key = snapshotKey(userMid)
        val entity = runCatching { dao.get(key) }.getOrNull() ?: return null
        val expired = entity.expiresAtEpochMillis != null && entity.expiresAtEpochMillis <= nowMs
        if (entity.schemaVersion != SCHEMA_VERSION || expired) {
            runCatching { dao.delete(key) }
            return null
        }
        val decoded = runCatching {
            json.decodeFromString<FollowingFeedSnapshot>(entity.payloadJson)
        }.getOrNull()
        if (decoded == null || decoded.userMid != userMid) {
            runCatching { dao.delete(key) }
            return null
        }
        return decoded
    }

    override suspend fun save(snapshot: FollowingFeedSnapshot, expiresAtMs: Long) {
        if (snapshot.userMid <= 0L) return
        val bounded = snapshot.copy(
            videos = snapshot.videos.take(MAX_PERSISTED_VIDEOS),
            followedCreators = snapshot.followedCreators.take(MAX_PERSISTED_CREATORS),
        )
        val payload = runCatching { json.encodeToString(bounded) }.getOrNull() ?: return
        runCatching {
            dao.upsert(
                PageStateSnapshotEntity(
                    snapshotKey = snapshotKey(snapshot.userMid),
                    payloadJson = payload,
                    schemaVersion = SCHEMA_VERSION,
                    updatedAtEpochMillis = bounded.savedAtEpochMillis,
                    expiresAtEpochMillis = expiresAtMs,
                ),
            )
            dao.deleteExpired(bounded.savedAtEpochMillis)
        }
    }

    override suspend fun clearUser(userMid: Long) {
        if (userMid <= 0L) return
        runCatching { dao.delete(snapshotKey(userMid)) }
    }

    override suspend fun clearAll() {
        runCatching { dao.clearAll() }
    }

    companion object {
        const val SCHEMA_VERSION = 1
        const val MAX_PERSISTED_VIDEOS = 90
        const val MAX_PERSISTED_CREATORS = 60

        internal fun snapshotKey(userMid: Long): String = "following_feed:v$SCHEMA_VERSION:$userMid"
    }
}

/** 进程内测试与离线回退用快照存储。 */
class InMemoryFollowingSnapshotStore : FollowingSnapshotStore {
    private data class Entry(val snapshot: FollowingFeedSnapshot, val expiresAtMs: Long)

    private val entries = linkedMapOf<Long, Entry>()

    override suspend fun read(userMid: Long, nowMs: Long): FollowingFeedSnapshot? {
        val entry = entries[userMid] ?: return null
        if (entry.expiresAtMs <= nowMs) {
            entries.remove(userMid)
            return null
        }
        return entry.snapshot
    }

    override suspend fun save(snapshot: FollowingFeedSnapshot, expiresAtMs: Long) {
        if (snapshot.userMid <= 0L) return
        entries[snapshot.userMid] = Entry(
            snapshot = snapshot.copy(
                videos = snapshot.videos.take(RoomFollowingSnapshotStore.MAX_PERSISTED_VIDEOS),
                followedCreators = snapshot.followedCreators.take(RoomFollowingSnapshotStore.MAX_PERSISTED_CREATORS),
            ),
            expiresAtMs = expiresAtMs,
        )
    }

    override suspend fun clearUser(userMid: Long) {
        entries.remove(userMid)
    }

    override suspend fun clearAll() {
        entries.clear()
    }
}
