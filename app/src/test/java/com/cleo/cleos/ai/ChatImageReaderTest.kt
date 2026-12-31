package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ChatVisionSettings
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageImages
import com.cleo.cleos.data.MessageQuote
import com.cleo.cleos.data.MessageQuotes
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ChatImageReaderTest {
    private val settings = ChatVisionSettings(true, "https://vision.example/v1", "vision-model")
    private val endpoint = ApiEndpoint(settings.baseUrl, "sample-key", settings.model)
    private val ta = CompanionEntity(id = 7, name = "TA", apiBaseUrl = "https://chat.example/v1", apiModel = "text-only", createdAt = 12)

    @Test fun theVisionModelGetsTheNewPictureAndTheTextModelGetsOnlyItsObservation() = runBlocking {
        val seen = mutableListOf<List<ApiMessage>>()
        val reader = ChatImageReader({ label -> "data:image/jpeg;base64,$label" }) { route, input ->
            assertEquals(endpoint, route)
            seen += input
            flowOf(ChatEvent.Delta("一张写着周五开门的告示"))
        }
        val old = row(1, "user", "以前发的图片", "old.jpg")
        val answer = row(2, "assistant", "以前的答复")
        val current = row(3, "user", "上面写了什么？", "current.jpg")
        val history = listOf(old, answer, current)
        val inspected = reader.describe(ta.id, ta.createdAt, settings, endpoint, history)
        assertNull(inspected.problem)
        assertEquals(setOf(3L), inspected.observations.keys)
        assertEquals(listOf("data:image/jpeg;base64,current.jpg"), seen.single().last().images)
        assertTrue(seen.single().last().content.contains(current.content))
        assertFalse(seen.single().any { it.content.contains(old.content) || it.content.contains(answer.content) })

        val prompt = Prompt.messages(AppSettings(), ta, history, ZonedDateTime.now(), imageObservations = inspected.observations)
        assertTrue(prompt.all { it.images.isEmpty() })
        assertTrue(prompt.last().content.contains("一张写着周五开门的告示"))
        assertTrue(prompt.last().content.contains(current.content))
        val followUp = history + row(4, "assistant", "上面说周五开门") + row(5, "user", "那是几点？")
        assertEquals(inspected.observations, reader.describe(ta.id, ta.createdAt, settings, endpoint, followUp).observations)
        assertEquals(1, seen.size)
    }

    @Test fun aQuoteCanReadAnEarlierPrivateAttachmentButUnrelatedHistoryStaysLocal() = runBlocking {
        val opened = mutableListOf<String>()
        val reader = ChatImageReader({ opened += it; it }) { _, _ -> flowOf(ChatEvent.Delta("旧图是一扇蓝色的门")) }
        val prior = listOf(row(1, "user", "", "unrelated.jpg"), row(2, "user", "", "quoted.jpg"), row(3, "assistant", "嗯"))
        val quote = MessageQuotes.encode(MessageQuote(2, "user", "附图"))
        val result = reader.describe(ta.id, ta.createdAt, settings, endpoint, prior + row(4, "user", "这是什么颜色？").copy(quote = quote))
        assertEquals(listOf("quoted.jpg"), opened)
        assertEquals(setOf(2L), result.observations.keys)
    }

    @Test fun aFailedVisionRequestLeavesAUsefulErrorAndDoesNotInventAnObservation() = runBlocking {
        val provider = """{"error":{"message":"Quota exhausted for Bearer sample-key","code":"insufficient_quota","type":"quota","input":"should stay out"}}"""
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder()
                .request(chain.request())
                .protocol(Protocol.HTTP_1_1)
                .code(429)
                .message("Too Many Requests")
                .header("x-request-id", "req-vision-123")
                .body(provider.toResponseBody())
                .build()
        }.build()
        val client = ChatClient(http, diagnostic = {})
        val reader = ChatImageReader({ it }) { route, input ->
            client.stream(route, input)
        }
        val picture = row(1, "user", "看看这张", "pic.jpg")
        val result = reader.describe(ta.id, ta.createdAt, settings, endpoint, listOf(picture))
        assertTrue(result.observations.isEmpty())
        val issue = checkNotNull(result.problem)
        assertEquals("识图接口返回 HTTP 429。", issue.summary)
        assertTrue(issue.detail.contains("Quota exhausted"))
        assertTrue(issue.detail.contains("insufficient_quota"))
        assertTrue(issue.detail.contains("req-vision-123"))
        assertFalse(issue.detail.contains(endpoint.apiKey))
        assertFalse(issue.detail.contains("should stay out"))
        val notice = row(2, "note", issue.encode()).copy(note = issue.summary)
        assertEquals(issue, ChatImageProblem.fromNote(notice))
        val request = Prompt.messages(AppSettings(), ta, listOf(picture, notice), ZonedDateTime.now(), imageObservations = result.observations)
        assertTrue(request.last().content.contains("你这边看不到图片"))
        assertTrue(request.all { it.images.isEmpty() })
        assertFalse(request.any { it.content.contains("Quota exhausted") })
        assertEquals(settings.secretName(), settings.copy(baseUrl = "https://vision.example/v1/chat/completions").secretName())
        assertFalse(settings.copy(baseUrl = "https://user:secret@vision.example/v1").valid())
    }

    @Test fun oldVisionNoticesCanOpenWithoutInventingAnHttpResponse() {
        val note = row(1, "note", "").copy(note = "识图接口返回 HTTP 429。")
        assertEquals(ChatImageProblem("识图接口返回 HTTP 429。", "这条旧记录只保存了简短提示。"),
            ChatImageProblem.fromNote(note))
        assertNull(ChatImageProblem.fromNote(note.copy(note = "模型工具调用失败")))
        assertNull(ChatImageProblem.fromNote(note.copy(role = "assistant")))
    }

    @Test fun errorPageMarkupIsDiscardedAndTheProviderRequestHeaderTakesPrecedence() {
        assertEquals("请求 ID server-456", chatResponseDetail("<html>gateway error</html>", "server-456"))
        assertEquals("Too many requests\n请求 ID server-456",
            chatResponseDetail("""{"message":"Too many requests","request_id":"body-789"}""", "server-456"))
    }

    private fun row(id: Long, role: String, content: String, file: String? = null): MessageEntity =
        MessageEntity(id = id, conversationId = 1, role = role, content = content, createdAt = id,
            images = file?.let { MessageImages.encode(listOf(MessageImage(it, 64, 64))) })
}
