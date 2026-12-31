package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.FeedVisitStateEntity
import org.junit.Assert.*
import org.junit.Test

class ChatToolPlanTest {
    private val enabled = AppSettings().tools - ToolGroup.Stickers - ToolGroup.WalletGifts
    private fun row(text: String) = MessageEntity(conversationId = 1, createdAt = 3, role = "user", content = text)

    @Test fun ordinaryTurnKeepsPersonalToolsAndCutsDefinitions() {
        val start = ChatToolPlan.initial(enabled, listOf(row("晚安，今天很开心")))
        assertTrue(start.containsAll(setOf(ToolGroup.Messages, ToolGroup.Memory, ToolGroup.AiDiary, ToolGroup.Pat)))
        assertFalse(ToolGroup.Feed in start)
        val directory = checkNotNull(ChatToolPlan.directory(enabled - start))
        val before = ToolSpecs.offered(enabled)
        val after = ToolSpecs.offered(start) + directory
        assertTrue(after.any { it.name == "write_diary" })
        assertTrue(after.size < before.size)
        assertTrue(after.sumOf { it.description.length + it.parameters.toString().length } <
            before.sumOf { it.description.length + it.parameters.toString().length })
        println("default specs " + before.size + " -> " + after.size)
    }

    @Test fun contextAndFollowUpSelectPacks() {
        val start = ChatToolPlan.initial(enabled, listOf(row("看看朋友圈，明天下雨吗"), row("那后天呢")))
        assertTrue(start.containsAll(setOf(ToolGroup.Weather, ToolGroup.Feed, ToolGroup.FeedActions)))
        assertFalse(ToolGroup.Location in start)
        assertTrue(ToolGroup.Todos in ChatToolPlan.initial(enabled, listOf(row("帮我记个待办"))))
    }

    @Test fun loadingIsBoundedByPermissions() {
        assertTrue(ChatToolPlan.load(emptySet(), "social,device").isEmpty())
        assertEquals(setOf(ToolGroup.Weather), ChatToolPlan.load(setOf(ToolGroup.Weather), "nearby,device,other"))
        assertNull(ChatToolPlan.directory(emptySet()))
        assertFalse(ChatToolPlan.directory(setOf(ToolGroup.Weather))!!.description.contains("位置"))
        assertFalse(ToolGroup.AiDiary in ChatToolPlan.initial(enabled - ToolGroup.AiDiary, listOf(row("写日记"))))
    }

    @Test fun givesOccasionalHintsAndNeverNagsAfterWritingToday() {
        assertEquals("", ChatToolPlan.diaryHint(0, true, null))
        assertEquals("", ChatToolPlan.diaryHint(5, false, 12))
        assertTrue(ChatToolPlan.diaryHint(5, false, 13).contains("5 天"))
        assertTrue(ChatToolPlan.diaryHint(null, true, null).contains("write_diary"))
    }

    @Test fun dailyPostSharedWithFeedVisit() {
        val prior = FeedVisitStateEntity(2, 1234, 10, 3, 1)
        assertNull(ChatToolPlan.claimPost(prior, 10))
        val next = checkNotNull(ChatToolPlan.claimPost(prior, 11))
        assertEquals(prior.copy(attemptDay = 11, attempts = 0), next)
        assertNull(ChatToolPlan.claimPost(next, 11))
        assertEquals(3, ChatToolPlan.claimPost(prior.copy(posts = 0), 10)!!.attempts)
    }
}
