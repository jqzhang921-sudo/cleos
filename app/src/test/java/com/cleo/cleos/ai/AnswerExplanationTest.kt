package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.MessageThought
import com.cleo.cleos.data.MessageThoughts
import com.cleo.cleos.data.ThoughtSource
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Test

class AnswerExplanationTest {
    @Test fun extractsSplitPrefixAndLeavesTheAnswerAndToolsInOrder() = runBlocking {
        val deltas = listOf("  <cleos_", "explanation>依据", "清楚</cleos_ex", "planation>", "\n", "正文", " 保留空格")
        val calls = ChatEvent.ToolCalls(listOf(ToolCall("one", "send_message", "{}")))
        val received = AnswerExplanation.extract(flowOf(*(deltas.map { ChatEvent.Delta(it) } + calls).toTypedArray())).toList()
        assertEquals(listOf(
            ChatEvent.Reasoning("依据清楚", sendBack = false, source = ThoughtSource.AnswerExplanation),
            ChatEvent.Delta("正文"), ChatEvent.Delta(" 保留空格"), calls,
        ), received)
    }

    @Test fun malformedOversizedAndInlineTagsStayInTheReply() = runBlocking {
        for (raw in listOf(" <cleos_exp", "<cleos_explanation>unfinished", "正文 <cleos_explanation>例子</cleos_explanation>",
            "<cleos_explanation>" + "段".repeat(2200) + "</cleos_explanation>正文")) {
            val events = AnswerExplanation.extract(flowOf(ChatEvent.Delta(raw))).toList()
            assertEquals(listOf(ChatEvent.Delta(raw)), events)
        }
    }

    @Test fun modelOptInUsesTheSavedAddressAndNeverChangesOriginalMessages() {
        val endpoint = ApiEndpoint("https://example.com/v1", "", "claude-sonnet")
        val key = requireNotNull(AnswerExplanation.modelKey("https://EXAMPLE.com/v1/chat/completions/", endpoint.model))
        val optedIn = AppSettings(answerExplanationModels = setOf(key))
        assertFalse(endpoint.forChatReply(AppSettings(), deepThinking = false, explain = true).answerExplanation)
        assertTrue(endpoint.forChatReply(optedIn, deepThinking = false, explain = true).answerExplanation)
        assertFalse(endpoint.forChatReply(optedIn, deepThinking = true, explain = false).answerExplanation)
        assertFalse(endpoint.copy(baseUrl = "https://other.test/v1")
            .forChatReply(optedIn, deepThinking = false, explain = true).answerExplanation)
        val original = listOf(ApiMessage("system", "人设"), ApiMessage("user", "问题"))
        val sent = AnswerExplanation.request(original)
        assertTrue(sent.first().content.contains("<cleos_explanation>"))
        assertEquals("人设", original.first().content)
        assertEquals(original.last(), sent.last())
    }

    @Test fun readsSummaryFragmentsWithoutRepeatingTheFinalResponseOrLeakingOpaqueReasoning() {
        val stream = listOf(
            """{"type":"response.reasoning_summary_text.delta","item_id":"rs_1","summary_index":0,"delta":"检查"}""",
            """{"type":"response.reasoning_summary_text.done","item_id":"rs_1","summary_index":0,"text":"检查预算"}""",
            """{"type":"response.output_text.delta","delta":"正文"}""",
            """{"type":"response.completed","response":{"output":[{"type":"reasoning","id":"rs_1","summary":[{"type":"summary_text","text":"检查预算"},{"type":"summary_text","text":"核对日期"}],"encrypted_content":"opaque"}]}}""",
        ).joinToString("") { "data: $it\n\n" }
        val summary = StringBuilder()
        val text = StringBuilder()
        readChatGptStream(Buffer().writeUtf8(stream), { summary.append(it) }) { text.append(it) }
        assertEquals("检查预算\n\n核对日期", summary.toString())
        assertEquals("正文", text.toString())
    }

    @Test fun gatewaySummaryIsLabelledAndOldThinkingStillDecodes() {
        val parser = StreamParser()
        val events = parser.feed("""
            {"choices":[{"delta":{"reasoning_content":"legacy","reasoning_details":[
              {"type":"reasoning.encrypted","data":"opaque"},
              {"type":"reasoning.summary","summary":"接口摘要"}],"content":"正文"}}]}
        """.trimIndent())
        val thought = ReplyThought(showThinking = true, showExplanation = true)
        events.filterIsInstance<ChatEvent.Reasoning>().forEach(thought::receive)
        assertFalse(thought.receive(ChatEvent.Reasoning("model explanation", false, ThoughtSource.AnswerExplanation)))
        assertEquals(MessageThought("接口摘要", 0L, ThoughtSource.ProviderSummary), thought.snapshot())
        assertEquals(MessageThought("旧内容", 12), MessageThoughts.decode("""{"text":"旧内容","ms":12}"""))
        assertEquals(thought.snapshot(), MessageThoughts.decode(MessageThoughts.encode(requireNotNull(thought.snapshot()))))
    }

    @Test fun chatGptRejectedSummaryRetriesWithoutRemovingTheOptInExplanation() = runBlocking {
        val requests = mutableListOf<String>()
        val session = object : ChatGptSession {
            override suspend fun readyProfileId() = "fixture"
            override suspend fun <T> withAccess(expectedProfile: String, block: suspend (String) -> T) = block("fixture")
        }
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests.add(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            val rejected = requests.size == 1
            val body = if (rejected) """{"error":{"code":"unsupported_parameter","param":"reasoning.summary"}}"""
                else """data: {"type":"response.output_text.delta","delta":"<cleos_explanation>按预算选择</cleos_explanation>去公园"}""" +
                    "\n\n" + """data: {"type":"response.completed","response":{"output":[]}}""" + "\n\n"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(if (rejected) 400 else 200)
                .message(if (rejected) "Unsupported" else "OK").body(body.toResponseBody()).build()
        }.build()
        val endpoint = ApiEndpoint(CHATGPT_ROUTE, "", "fixture-model", "fixture", requestSummary = true, answerExplanation = true)
        val client = ChatClient(http, chatGpt = ChatGptResponses(session, http))
        val events = client.stream(endpoint, listOf(ApiMessage("user", "去哪里？"))).toList()
        assertEquals(listOf(
            ChatEvent.Reasoning("按预算选择", false, ThoughtSource.AnswerExplanation), ChatEvent.Delta("去公园"),
        ), events)
        assertEquals(2, requests.size)
        val decoded = requests.map { kotlinx.serialization.json.Json.parseToJsonElement(it) as JsonObject }
        assertEquals("auto", (decoded.first()["reasoning"] as JsonObject).string("summary"))
        assertNull(decoded.last()["reasoning"])
        assertTrue(requests.all { "cleos_explanation" in it })
    }
}
