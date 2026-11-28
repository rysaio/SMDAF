package com.smdaf.app.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface CreatorGroupDao {
    @Query("SELECT * FROM creator_groups ORDER BY sort_order ASC, id ASC")
    fun observeGroups(): Flow<List<CreatorGroupEntity>>

    @Query("SELECT * FROM creator_group_members ORDER BY group_id ASC, creator_mid ASC")
    fun observeMembers(): Flow<List<CreatorGroupMemberEntity>>

    @Query("SELECT * FROM creator_groups WHERE name = :name LIMIT 1")
    suspend fun findByName(name: String): CreatorGroupEntity?

    @Query("SELECT MAX(sort_order) FROM creator_groups")
    suspend fun maxSortOrder(): Int?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun insertGroup(entity: CreatorGroupEntity): Long

    @Query("UPDATE creator_groups SET name = :name WHERE id = :groupId")
    suspend fun updateGroupName(groupId: Long, name: String)

    @Query("DELETE FROM creator_groups WHERE id = :groupId")
    suspend fun deleteGroup(groupId: Long)

    @Query("SELECT EXISTS(SELECT 1 FROM creator_group_members WHERE group_id = :groupId AND creator_mid = :creatorMid)")
    suspend fun hasMember(groupId: Long, creatorMid: Long): Boolean

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMember(entity: CreatorGroupMemberEntity)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertMembers(entities: List<CreatorGroupMemberEntity>)

    @Query("DELETE FROM creator_group_members WHERE group_id = :groupId AND creator_mid = :creatorMid")
    suspend fun deleteMember(groupId: Long, creatorMid: Long)

    @Query("DELETE FROM creator_group_members WHERE group_id = :groupId")
    suspend fun deleteMembersByGroup(groupId: Long)
}
