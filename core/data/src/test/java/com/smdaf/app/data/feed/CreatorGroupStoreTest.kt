package com.smdaf.app.data.feed

import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CreatorGroupStoreTest {
    @Test
    fun `creates renames toggles members deduplicates names and deletes groups cleanly`() = runTest {
        val store = InMemoryCreatorGroupStore()

        assertNull(store.createGroup("   "))
        val techId = store.createGroup("  科技  ", initialMemberMids = listOf(10L, 10L, 20L, -1L))
        assertNotNull(techId)
        val duplicateId = store.createGroup("科技")
        assertEquals(techId, duplicateId)

        val designId = store.createGroup("设计")
        assertNotNull(designId)

        val afterCreate = store.groups.first()
        assertEquals(listOf("科技", "设计"), afterCreate.map { it.name })
        assertEquals(listOf(10L, 20L), afterCreate[0].memberMids)

        // 重命名：重名拒绝，新名称成功
        assertFalse(store.renameGroup(techId!!, "设计"))
        assertTrue(store.renameGroup(techId, "数码科技"))
        assertEquals("数码科技", store.groups.first().first { it.id == techId }.name)

        // 成员增删与替换
        store.toggleMember(techId, 20L)
        store.toggleMember(techId, 30L)
        assertEquals(listOf(10L, 30L), store.groups.first().first { it.id == techId }.memberMids)

        store.setMembers(designId!!, listOf(40L, 50L, 40L, 0L))
        assertEquals(listOf(40L, 50L), store.groups.first().first { it.id == designId }.memberMids)

        // 删除
        store.deleteGroup(techId)
        assertEquals(listOf(designId), store.groups.first().map { it.id })
    }
}
