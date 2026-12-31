package com.cleo.cleos.ai

import kotlinx.coroutines.flow.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class GroupBrevityTest {
    @Test fun shortPreferenceHonorsDetailedRequests() {
        assertTrue(GroupBrevity.requested("平时只说短句", "在吗"))
        assertTrue(GroupBrevity.requested("", "简短回答"))
        assertFalse(GroupBrevity.requested("简短回复", "请详细讲解步骤"))
        assertFalse(GroupBrevity.requested("不要用短句", "在吗"))
        assertFalse(GroupBrevity.requested("", "下午好"))
    }

    @Test fun endsStreamAfterTwoSentencesWithoutAskingAgain() = runBlocking {
        var finished = false
        val source = flow<ChatEvent> {
            try {
                emit(ChatEvent.Delta("好呀！"))
                emit(ChatEvent.Delta("！一起去吧。再多说一点。"))
                fail("stream should stop early")
            } finally { finished = true }
        }
        val result = GroupBrevity.limit(source).toList().filterIsInstance<ChatEvent.Delta>()
        assertEquals("好呀！！一起去吧。", result.joinToString("") { it.text })
        assertTrue(finished)
    }

    @Test fun toolArgumentsAreNotTreatedAsReplySentences() = runBlocking {
        val event = ChatEvent.ToolCalls(listOf(ToolCall("id", "get_weather", """{"city":"一。二。"}""")))
        assertEquals(event, GroupBrevity.limit(flowOf(event)).single())
    }
}
