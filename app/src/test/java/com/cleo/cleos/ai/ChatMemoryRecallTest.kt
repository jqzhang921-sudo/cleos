package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.MemoryEmbeddingSettings
import com.cleo.cleos.data.SettingsRepository
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.MemoryEntity
import com.cleo.cleos.data.db.MessageDao
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import java.lang.reflect.Proxy
import java.time.ZonedDateTime

class ChatMemoryRecallTest {
    private val now = ZonedDateTime.parse("2026-11-25T10:00:00+08:00[Asia/Shanghai]")
    private val at = now.toInstant().toEpochMilli()

    @Test fun aFreshWindowFindsMatchingOriginalTextWithoutCarryingUnrelatedMessages() = runBlocking {
        val user = message(90, 9, "user", "蓝莓蛋糕要用什么配方", at)
        val hit = message(51, 5, "user", "蓝莓蛋糕要用什么配方：蓝莓、酸奶和低筋面粉", at - 5000)
        val messages = Proxy.newProxyInstance(MessageDao::class.java.classLoader, arrayOf(MessageDao::class.java)) { _, method, args ->
            check(method.name == "recallOtherWindows")
            assertEquals(listOf<Any?>(7L, 9L), args.take(2))
            assertEquals(at, args[3])
            if ("蓝莓" in args[2] as String) listOf(hit) else emptyList<MessageEntity>()
        } as MessageDao
        val recall = ChatMemoryRecall(messages, { SettingsRepository.ConversationSwitch(8, at - 100) }, null)
        val conversation = ConversationEntity(id = 9, title = "新对话", createdAt = at - 100, updatedAt = at, companionId = 7)
        val context = recall.retrieve(conversation, listOf(user), emptyList(), MemoryEmbeddingSettings(), now).context
        assertTrue(context.contains(hit.content))
        assertFalse(context.contains("打开这个对话前在另一窗口说过的话"))
        assertEquals("", recall.retrieve(conversation,
            listOf(user.copy(content = "换个话题，蓝莓蛋糕要用什么配方")), emptyList(), MemoryEmbeddingSettings(), now).context)
    }

    @Test fun theNewWindowCarriesThePreviousWindowAndFindsYesterdayBeyondTheRawWindow() = runBlocking {
        val today = now.toLocalDate().atStartOfDay(now.zone).toInstant().toEpochMilli()
        val yesterday = now.minusDays(1).toInstant().toEpochMilli()
        val user = message(200, 9, "user", "昨天那件事呢", at)
        val visible = message(199, 9, "user", "我今天刚看过这一页", yesterday + 1)
        val currentWindow = Recap.sent((100L..170L).map {
            message(it, 9, "user", "较早的话题", yesterday - 100 + it)
        } + visible + user, 40)
        assertFalse(currentWindow.any { it.id == 101L })
        val previous = message(198, 8, "assistant", "我们下次接着聊这个结尾", at - 2)
        val old = message(101, 9, "user", "取书改到周五下午", yesterday)
        val messages = Proxy.newProxyInstance(MessageDao::class.java.classLoader, arrayOf(MessageDao::class.java)) { _, method, args ->
            when (method.name) {
                "switchContext" -> {
                    assertEquals(listOf<Any?>(7L, 8L, at, 6), args.take(4))
                    listOf(previous)
                }
                "recall" -> {
                    assertEquals(listOf<Any?>(7L, "%%", today - 86_400_000L, today, null, 24), args.take(6))
                    listOf(visible, old)
                }
                else -> error("Unexpected call ${method.name}")
            }
        } as MessageDao
        val recall = ChatMemoryRecall(messages, {
            assertEquals(9L, it)
            SettingsRepository.ConversationSwitch(8, at - 100)
        }, null)
        val conversation = ConversationEntity(id = 9, title = "新对话", createdAt = at - 100, updatedAt = at, companionId = 7)
        val context = recall.retrieve(conversation, currentWindow, emptyList(), MemoryEmbeddingSettings(), now).context
        assertTrue(context.contains(previous.content))
        assertTrue(context.contains(old.content))
        assertTrue(context.contains("2026-11-24"))
        assertFalse(context.contains(visible.content))
        val ta = CompanionEntity(name = "TA", createdAt = 0L, apiBaseUrl = "https://models.example/v1", apiModel = "test")
        val prompt = Prompt.messages(AppSettings(), ta, listOf(user), now, recallContext = context)
        assertEquals(listOf("system", "user"), prompt.map { it.role })
        assertTrue(prompt.last().content.endsWith(user.content))
        assertTrue(prompt.last().content.contains("取书改到周五下午"))
    }

    @Test fun handoffIsBoundedAndRespectsAnExplicitNewTopic() {
        val switched = at - 60_000
        val prior = listOf(message(1, 9, "user", "接着聊", at - 2), message(2, 9, "user", "继续", at - 1))
        assertTrue(MemoryRecallRanking.useHandoff(switched, at, prior, "后来呢"))
        assertFalse(MemoryRecallRanking.useHandoff(switched, at, prior + message(3, 9, "user", "你好", at), "你好"))
        assertFalse(MemoryRecallRanking.useHandoff(switched, at, prior, "换个话题"))
        assertFalse(MemoryRecallRanking.useHandoff(at + 1, at, prior, "上个窗口说什么"))
    }

    @Test fun storageCanGrowWhileOnlyMatchingTopicsReachThePrompt() {
        val pinned = memory(1, "self", "重要的称呼", "叫我小雨").copy(pinned = true)
        val expired = memory(2, "rapport", "旧约定", "暂时别问学习").copy(validUntilDay = now.toLocalDate().minusDays(1).toEpochDay())
        val item = memory(3, "interest", "画册", "打算送她一本画册")
        val unrelated = (4L..75L).map { memory(it, "interest", "食谱$it", "低糖蛋糕") }
        val stored = listOf(pinned, expired, item) + unrelated
        assertEquals(listOf(pinned), MemoryRecallRanking.anchors(stored, now.toLocalDate()))
        assertEquals(listOf(item), MemoryRecallRanking.related(stored, MemoryRecallRanking.terms("我买的画册"), emptyMap()))
        assertEquals(listOf(item), MemoryRecallRanking.related(stored, MemoryRecallRanking.terms("上次那份礼物"), mapOf(3L to 0.81, 4L to 0.1)))
    }

    @Test fun openAiCompatibleVectorsKeepInputOrderAndRejectInvalidConfiguration() {
        val response = """{"data":[{"index":1,"embedding":[0,2]},{"index":0,"embedding":[1,0]}]}"""
        val vectors = MemoryEmbeddings.decode(response, 2)
        assertArrayEquals(floatArrayOf(1f, 0f), vectors.first(), 0f)
        assertEquals(0.0, MemoryEmbeddings.cosine(vectors[0], vectors[1]), 0.0)
        assertEquals(1.0, MemoryEmbeddings.cosine(vectors[0], vectors[0]), 0.0)
        assertThrows(IllegalArgumentException::class.java) { MemoryEmbeddings.decode(response.replace("\"index\":1", "\"index\":0"), 2) }
        assertNull(MemoryEmbeddingSettings(baseUrl = "http://host.test/v1").endpoint())
        assertEquals("https://host.test/v1/embeddings", MemoryEmbeddingSettings(baseUrl = "https://host.test/v1/").endpoint().toString())
    }

    private fun memory(id: Long, kind: String, name: String, summary: String) = MemoryEntity(
        id = id, companionId = 7, kind = kind, name = name, summary = summary, createdAt = at, updatedAt = at,
    )

    private fun message(id: Long, conversation: Long, role: String, text: String, whenSaid: Long) = MessageEntity(
        id = id, conversationId = conversation, role = role, content = text, createdAt = whenSaid,
    )
}
