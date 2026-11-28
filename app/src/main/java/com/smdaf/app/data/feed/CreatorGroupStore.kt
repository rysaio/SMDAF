package com.smdaf.app.data.feed

import androidx.compose.runtime.Immutable
import androidx.room.withTransaction
import com.smdaf.app.data.local.CreatorGroupEntity
import com.smdaf.app.data.local.CreatorGroupMemberEntity
import com.smdaf.app.data.local.SmdafDatabase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.update

/** 关注页手动创建的聚合 UP 分类领域模型。 */
@Immutable
data class CreatorGroup(
    val id: Long,
    val name: String,
    val memberMids: List<Long> = emptyList(),
    val sortOrder: Int = 0,
)

/** 聚合 UP 分类持久化契约：生产由 Room 驱动，JVM 单测由内存实现驱动。 */
interface CreatorGroupStore {
    val groups: Flow<List<CreatorGroup>>

    suspend fun createGroup(name: String, initialMemberMids: List<Long> = emptyList()): Long?
    suspend fun renameGroup(groupId: Long, newName: String): Boolean
    suspend fun deleteGroup(groupId: Long)
    suspend fun toggleMember(groupId: Long, creatorMid: Long)
    suspend fun setMembers(groupId: Long, memberMids: Collection<Long>)
}

class RoomCreatorGroupStore(
    private val database: SmdafDatabase,
    private val nowMs: () -> Long = System::currentTimeMillis,
) : CreatorGroupStore {
    private val dao = database.creatorGroupDao()

    override val groups: Flow<List<CreatorGroup>> = combine(
        dao.observeGroups(),
        dao.observeMembers(),
    ) { entities, members ->
        val membersByGroup = members.groupBy({ it.groupId }, { it.creatorMid })
        entities.map { entity ->
            CreatorGroup(
                id = entity.id,
                name = entity.name,
                memberMids = membersByGroup[entity.id].orEmpty(),
                sortOrder = entity.sortOrder,
            )
        }
    }.distinctUntilChanged()

    override suspend fun createGroup(name: String, initialMemberMids: List<Long>): Long? {
        val normalized = normalizeGroupName(name) ?: return null
        return database.withTransaction {
            val existing = dao.findByName(normalized)
            if (existing != null) return@withTransaction existing.id
            val nextSort = (dao.maxSortOrder() ?: -1) + 1
            val insertedId = dao.insertGroup(
                CreatorGroupEntity(
                    name = normalized,
                    sortOrder = nextSort,
                    createdAtEpochMillis = nowMs(),
                ),
            )
            val validMids = initialMemberMids.filter { it > 0L }.distinct()
            if (validMids.isNotEmpty()) {
                dao.insertMembers(validMids.map { CreatorGroupMemberEntity(insertedId, it) })
            }
            insertedId
        }
    }

    override suspend fun renameGroup(groupId: Long, newName: String): Boolean {
        if (groupId <= 0L) return false
        val normalized = normalizeGroupName(newName) ?: return false
        return database.withTransaction {
            val existing = dao.findByName(normalized)
            if (existing != null && existing.id != groupId) return@withTransaction false
            dao.updateGroupName(groupId, normalized)
            true
        }
    }

    override suspend fun deleteGroup(groupId: Long) {
        if (groupId <= 0L) return
        dao.deleteGroup(groupId)
    }

    override suspend fun toggleMember(groupId: Long, creatorMid: Long) {
        if (groupId <= 0L || creatorMid <= 0L) return
        database.withTransaction {
            if (dao.hasMember(groupId, creatorMid)) {
                dao.deleteMember(groupId, creatorMid)
            } else {
                dao.insertMember(CreatorGroupMemberEntity(groupId, creatorMid))
            }
        }
    }

    override suspend fun setMembers(groupId: Long, memberMids: Collection<Long>) {
        if (groupId <= 0L) return
        val validMids = memberMids.filter { it > 0L }.distinct()
        database.withTransaction {
            dao.deleteMembersByGroup(groupId)
            if (validMids.isNotEmpty()) {
                dao.insertMembers(validMids.map { CreatorGroupMemberEntity(groupId, it) })
            }
        }
    }
}

class InMemoryCreatorGroupStore(
    initialGroups: List<CreatorGroup> = emptyList(),
) : CreatorGroupStore {
    private var nextId = (initialGroups.maxOfOrNull { it.id } ?: 0L) + 1L
    private val state = MutableStateFlow(initialGroups.sortedWith(compareBy({ it.sortOrder }, { it.id })))
    override val groups: Flow<List<CreatorGroup>> = state.asStateFlow()

    override suspend fun createGroup(name: String, initialMemberMids: List<Long>): Long? {
        val normalized = normalizeGroupName(name) ?: return null
        val existing = state.value.firstOrNull { it.name == normalized }
        if (existing != null) return existing.id
        val id = nextId++
        val nextSort = (state.value.maxOfOrNull { it.sortOrder } ?: -1) + 1
        val created = CreatorGroup(
            id = id,
            name = normalized,
            memberMids = initialMemberMids.filter { it > 0L }.distinct(),
            sortOrder = nextSort,
        )
        state.update { it + created }
        return id
    }

    override suspend fun renameGroup(groupId: Long, newName: String): Boolean {
        val normalized = normalizeGroupName(newName) ?: return false
        if (state.value.any { it.name == normalized && it.id != groupId }) return false
        var updated = false
        state.update { list ->
            list.map { group ->
                if (group.id == groupId) {
                    updated = true
                    group.copy(name = normalized)
                } else {
                    group
                }
            }
        }
        return updated
    }

    override suspend fun deleteGroup(groupId: Long) {
        state.update { list -> list.filterNot { it.id == groupId } }
    }

    override suspend fun toggleMember(groupId: Long, creatorMid: Long) {
        if (creatorMid <= 0L) return
        state.update { list ->
            list.map { group ->
                if (group.id != groupId) {
                    group
                } else {
                    val updatedMembers = if (creatorMid in group.memberMids) {
                        group.memberMids.filterNot { it == creatorMid }
                    } else {
                        group.memberMids + creatorMid
                    }
                    group.copy(memberMids = updatedMembers)
                }
            }
        }
    }

    override suspend fun setMembers(groupId: Long, memberMids: Collection<Long>) {
        val valid = memberMids.filter { it > 0L }.distinct()
        state.update { list ->
            list.map { group ->
                if (group.id == groupId) group.copy(memberMids = valid) else group
            }
        }
    }
}

internal fun normalizeGroupName(raw: String): String? {
    val trimmed = raw.trim()
    if (trimmed.isBlank()) return null
    return trimmed.take(24)
}
