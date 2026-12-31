package com.cleo.cleos.ai

import com.cleo.cleos.summon.Snapshot
import org.junit.Assert.*
import org.junit.Test

class SummonTest {
    private val now = 9000000L
    private val app = AppUseEvent(now - 5000, AppUseEvent.Kind.Resume, "reader")
    private fun recent(vararg events: AppUseEvent) = recentPackage(listOf(app, *events), now, "self")

    @Test fun ignoreShadeAndEventsAfterTap() {
        assertEquals("reader", recent(app.copy(at = now, packageName = "com.android.systemui"),
            app.copy(at = now + 1, packageName = "self")))
    }
    @Test fun noStaleOrLockedContext() {
        assertNull(recent(app.copy(kind = AppUseEvent.Kind.Lock)))
        assertNull(recent(app.copy(kind = AppUseEvent.Kind.Off)))
        assertNull(recent(app.copy(packageName = "self")))
        assertNull(recentPackage(listOf(app), now + 1800000L, "self"))
    }
    @Test fun privateReadingsDoNotBecomeMessages() {
        val shot = Snapshot("电量 39%", "今天 13 分钟", "测试应用")
        assertEquals(7, shot.mask)
        assertFalse(shot.allowed(emptySet(), true))
        assertFalse(shot.allowed(ToolGroup.entries.toSet(), false))
        assertTrue(shot.allowed(ToolGroup.entries.toSet(), true))
        val original = listOf(ApiMessage("user", "昨天的聊天"))
        val request = Prompt.withWake(original, shot.instruction(), summoned = true)
        assertTrue(request.last().content.contains("电量 39%"))
        assertEquals("昨天的聊天", original.last().content)
        assertFalse(Snapshot.summary(shot.mask).contains("39%"))
        assertFalse(Snapshot.summary(shot.mask).contains("测试应用"))
        assertEquals(0, Snapshot().mask)
        assertTrue(Snapshot().allowed(emptySet(), false))
    }

    @Test fun screenShareOnlyKeepsCategory() {
        val secret = "preview-only-123"
        assertTrue(Snapshot.framePrompt(secret).contains(secret))
        assertFalse(Snapshot.summary(Snapshot.FRAME).contains(secret))
        assertFalse(Snapshot().instruction().contains(secret))
        val marker = com.cleo.cleos.data.db.MessageEntity(conversationId=1,createdAt=123,role="note",
            content="summon:8",note=Snapshot.FRAME_TITLE)
        assertTrue(Snapshot.marker(marker))
        assertFalse(Snapshot.marker(marker.copy(content="summon:9")))
        assertFalse(Snapshot.marker(marker.copy(role="user")))
    }

    @Test fun oneVisibleMarkerAndNoUserBubble() {
        val marker = com.cleo.cleos.data.db.MessageEntity(id=1, conversationId=1, createdAt=123,
            role="note", content="summon:3", note=Snapshot.TITLE)
        val answer = marker.copy(id=2, role="assistant", content="嗯？", note=null, proactive=true)
        val rows = com.cleo.cleos.ui.chat.buildRows(listOf(marker, answer))
        assertFalse(rows.any { it is com.cleo.cleos.ui.chat.ChatRow.Woke })
        assertEquals(listOf("assistant", "note"), rows.filterIsInstance<com.cleo.cleos.ui.chat.ChatRow.Message>().map { it.message.role })
    }
}
