package com.cleo.cleos.ai

import com.cleo.cleos.data.MessageStyle
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.*
import org.junit.Test

class ReplyBubblesTest {
    private val line = "我今天大概六点半以后就有空了。"
    private val question = "你想在车站碰面还是直接去那家店？"

    @Test fun aPlainReplyCanSplitAtAParagraphOrANewQuestion() {
        assertEquals(listOf(line, question), ReplyBubbles.split("$line\n\n$question"))
        assertEquals(listOf(line, question), ReplyBubbles.split(line + question))
        val reminder = "对了，出门记得把那把伞带上。"
        assertEquals(listOf(line, reminder), ReplyBubbles.split(line + reminder))
        assertEquals(listOf("I can pick up the groceries tonight.", "What should we cook for dinner?"),
            ReplyBubbles.split("I can pick up the groceries tonight. What should we cook for dinner?"))
    }

    @Test fun briefOrStructuredRepliesKeepTheirOriginalText() {
        val bodies = listOf(
            "好呀。几点见？",
            "我本来想搭六点那趟列车。\n\n但是刚收到通知，说今天这条线路取消了。",
            "这里有几个选项可以考虑。\n\n1. 先去书店找找。\n\n2. 然后去咖啡店坐一会。",
            "你可以用这个命令测试一下。\n\n```kotlin\nprintln(\"你好\")\n```",
            "我记得你那天跟我说过「下一次记得带伞」。\n\n我回去以后想了很久。",
            "我们沿着河边一直走到了日落。".repeat(40) + "\n\n我现在还记得那天的风。",
        )
        for (text in bodies) assertEquals(listOf(text), ReplyBubbles.split(text))
    }

    @Test fun directFormatRequestsOverrideTheStoredPreference() {
        assertTrue(ReplyBubbles.enabled(MessageStyle.Separate, "听说你下班了，晚上有空吗？"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Natural, "听说你下班了，晚上有空吗？"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Complete, "听说你下班了，晚上有空吗？"))
        assertTrue(ReplyBubbles.enabled(MessageStyle.Complete, "这次请分开发，聊聊看。"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Separate, "这次请完整说，别分条。"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Separate, "请只发一条就好。"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Separate, "请写一封很短的道歉信"))
        assertTrue(ReplyBubbles.enabled(MessageStyle.Separate, "原句是：「别分条」。你觉得呢？"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Complete, "原句是：「分开发」。你觉得呢？"))
        assertFalse(ReplyBubbles.enabled(MessageStyle.Complete, "帮我分析这段：\n```\n分开发\n```"))
    }

    @Test fun eachPieceSharesTheTurnWhileThoughtAndUsageAppearOnlyOnce() {
        val row = MessageEntity(conversationId = 1, role = "assistant", content = "$line\n\n$question",
            createdAt = 2, thought = "thought", reasoning = "reasoning", usage = "usage")
        val rows = ReplyBubbles.splitRow(row)
        assertEquals(listOf(line, question), rows.map { it.content })
        assertEquals(listOf(2L, 2L), rows.map { it.createdAt })
        assertEquals(listOf("thought", null), rows.map { it.thought })
        assertEquals(listOf("reasoning", null), rows.map { it.reasoning })
        assertEquals(listOf(null, "usage"), rows.map { it.usage })
    }
}
