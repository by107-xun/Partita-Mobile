package com.partita.phone

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NoteSyncModelTest {

    @Test
    fun detectsSensitiveContentForLocalOnlyEscalation() {
        assertTrue(NoteSyncModel.containsSensitiveContent("", "门禁密码是 884210"))
        assertTrue(NoteSyncModel.containsSensitiveContent("接口密钥", "sk-1234567890abcdef"))
        assertFalse(NoteSyncModel.containsSensitiveContent("午后待办", "两点给老周发季度报告"))
    }

    @Test
    fun lwwPrefersNewerTimestampThenHigherRevThenBrainOnTie() {
        val local = NoteRecord(id = "n1", body = "旧版", updatedAt = 2000L, rev = 2)
        assertFalse(NoteSyncModel.shouldAcceptRemote(local, local.copy(updatedAt = 1500L, rev = 5)))
        assertTrue(NoteSyncModel.shouldAcceptRemote(local, local.copy(updatedAt = 2500L, rev = 1)))
        assertTrue(NoteSyncModel.shouldAcceptRemote(local, local.copy(updatedAt = 2000L, rev = 3)))
        assertFalse(NoteSyncModel.shouldAcceptRemote(local, local.copy(updatedAt = 2000L, rev = 1)))
        assertTrue(NoteSyncModel.shouldAcceptRemote(local, local.copy(updatedAt = 2000L, rev = 2, deleted = true)))
    }

    @Test
    fun widgetDisplayTitleShowsTitleOnlyAndChecklistBadge() {
        val n1 = NoteRecord(id = "a", title = "周会清单", body = "- [ ] 第一项\n- [x] 第二项", updatedAt = 100L)
        assertEquals("周会清单", NoteSyncModel.displayTitle(n1))
        assertEquals("☐ 1/2", NoteSyncModel.checklistBadge(n1.body))

        val n2 = NoteRecord(id = "b", title = "", body = "- [x] 整理实验数据并核对所有表格字段信息超过二十六个字", updatedAt = 200L)
        assertTrue(NoteSyncModel.displayTitle(n2, 16).length <= 16)
        assertFalse(NoteSyncModel.displayTitle(n2).startsWith("- [x]"))
        assertEquals("☑", NoteSyncModel.checklistBadge(n2.body))
    }

    @Test
    fun widgetSortPutsPinnedFirstAndExcludesDeletedOrArchived() {
        val list = listOf(
            NoteRecord(id = "1", title = "普通旧", updatedAt = 100L),
            NoteRecord(id = "2", title = "已删", updatedAt = 900L, deleted = true),
            NoteRecord(id = "3", title = "已归档", updatedAt = 800L, archived = true),
            NoteRecord(id = "4", title = "置顶旧", updatedAt = 50L, pinned = true),
            NoteRecord(id = "5", title = "普通新", updatedAt = 500L),
        )
        val sorted = NoteSyncModel.sortActiveForWidget(list)
        assertEquals(listOf("4", "5", "1"), sorted.map { it.id })
    }
}
