package com.cleo.cleos.ai

import com.cleo.cleos.data.MemoryContext
import com.cleo.cleos.data.MemoryRules
import com.cleo.cleos.data.db.MemoryChangeEntity
import com.cleo.cleos.data.db.MemoryEntity
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.*
import org.junit.Test

class DeepSeekMemoryTest {
    private val user = MessageEntity(10, 3, "user", "上个月我在准备高数考试。", 1_700_000_000_000)
    private val assistant = user.copy(id = 11, role = "assistant", content = "好呀，你喜欢打篮球。")

    @Test fun onlyQuotedUserEvidenceCanBecomeAnImportSuggestion() {
        val excerpts = DeepSeekMemory.prepare(listOf(assistant, user))
        val drafts = DeepSeekMemory.parse(
            """{"memories":[
                {"category":"recent","name":"准备考试","summary":"曾准备高数考试。","messageId":10,"quote":"我在准备高数考试"},
                {"category":"interest","name":"打篮球","summary":"喜欢打篮球。","messageId":11,"quote":"你喜欢打篮球"},
                {"category":"interest","name":"打球","summary":"喜欢打球。","messageId":10,"quote":"我很喜欢打球"},
                {"category":"profile","name":"未知会话","summary":"来自其他会话。","messageId":12,"quote":"来自其他会话"}
            ]}""",
            owner = 5, excerpts,
        )
        val draft = drafts.single()
        assertEquals(5L, draft.companionId)
        assertEquals(0L, draft.id)
        assertEquals(MemoryEntity.SOURCE_IMPORT, draft.source)
        assertEquals("past", draft.temporalState)
        assertTrue(MemoryContext.matches(MemoryContext.traces(draft).single(), user))
    }

    @Test fun onlySubmittedExcerptTextCanSupportAQuote() {
        val long = user.copy(content = "字".repeat(1300) + "完全没有发送的文字")
        val excerpts = DeepSeekMemory.prepare(listOf(long))
        assertEquals(1200, excerpts.getValue(user.id).text.length)
        val candidates = DeepSeekMemory.parse(
            """{"memories":[{"category":"profile","name":"假条目","summary":"没有发送的文字。","messageId":10,"quote":"完全没有发送的文字"}]}""",
            owner = 5, excerpts,
        )
        assertTrue(candidates.isEmpty())
    }

    @Test fun unappliedImportSuggestionsRoundTripThroughBackupValidation() {
        val draft = DeepSeekMemory.parse(
            """{"memories":[{"category":"recent","name":"高数","summary":"曾准备高数考试","messageId":10,"quote":"我在准备高数考试"}]}""",
            owner = 5, DeepSeekMemory.prepare(listOf(user)),
        ).single()
        val event = MemoryChangeEntity(
            id = 1, companionId = 5, action = "remember", actor = "organizer", state = "pending",
            createdAt = user.createdAt, afterRows = MemoryRules.encode(listOf(draft)),
        )
        for (state in listOf("pending", "rejected")) {
            MemoryRules.validateBackup(listOf(event.copy(state = state)), emptyList(), setOf(5))
        }
        assertThrows(IllegalArgumentException::class.java) {
            MemoryRules.validateBackup(listOf(event.copy(state = "applied")), emptyList(), setOf(5))
        }
    }
}
