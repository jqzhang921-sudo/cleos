package com.cleo.cleos.ai

import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.toList
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import kotlinx.serialization.json.*
import okhttp3.Request
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.junit.Assert.*
import org.junit.Test

class NativeMultimodalTest {
    private val qwen = "https://workspace123.cn-beijing.maas.aliyuncs.com/compatible-mode/v1"

    @Test fun onlyOfficialConnectionsCanShareTheirKeyWithRealtime() {
        assertEquals(NativeModel.Gemini, NativeModel.forChat(NativeModel.GEMINI_BASE, NativeModel.GEMINI_CHAT))
        assertEquals(NativeModel.Qwen, NativeModel.forChat(qwen, NativeModel.QWEN_CHAT))
        assertNull(NativeModel.forChat("https://generativelanguage.googleapis.com.invalid/v1beta/openai", NativeModel.GEMINI_CHAT))
        assertNull(NativeModel.forChat(qwen.replace("https:", "http:"), NativeModel.QWEN_CHAT))
        assertNull(NativeModel.forChat(qwen, NativeModel.QWEN_CHAT + "-realtime"))
        assertNull(NativeModel.Qwen.realtimeUrl("https://dashscope.aliyuncs.com/compatible-mode/v1"))
    }

    @Test fun nativeChatKeepsRawAudioAndVideoInTheUserTurn() {
        val audio = NativeModel.Qwen.audio(byteArrayOf(1, 2, 3))
        val video = "data:video/mp4;base64,BAUG"
        val body = requestBody(NativeModel.QWEN_CHAT,
            listOf(ApiMessage("user", "听听看", inputAudio = listOf(audio), inputVideo = listOf(video))), emptyList())
        val parts = body.getValue("messages").jsonArray.single().jsonObject.getValue("content").jsonArray
        assertEquals(listOf("text", "video_url", "input_audio"), parts.map { it.jsonObject.getValue("type").jsonPrimitive.content })
        assertEquals("data:;base64,BAUG", parts[1].jsonObject.getValue("video_url").jsonObject.getValue("url").jsonPrimitive.content)
        assertEquals("data:audio/wav;base64,AQID", parts[2].jsonObject.getValue("input_audio").jsonObject.getValue("data").jsonPrimitive.content)
        val gemini = geminiVideoBody(listOf(ApiMessage("system", "保持简短"),
            ApiMessage("user", "看看", inputAudio = listOf("AQID"), inputVideo = listOf(video))), emptyList())
        val nativeParts = gemini.getValue("contents").jsonArray.single().jsonObject.getValue("parts").jsonArray
        assertEquals(listOf("audio/wav", "video/mp4"), nativeParts.drop(1).map {
            it.jsonObject.getValue("inlineData").jsonObject.getValue("mimeType").jsonPrimitive.content
        })
    }

    @Test fun realtimeSessionsUseSeparateShortLivedCredentials() = runBlocking {
        val requests = java.util.concurrent.CopyOnWriteArrayList<Request>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            requests += request
            val payload = if (request.url.encodedPath.endsWith("auth_tokens")) """{"name":"auth_tokens/test"}"""
                else """{"token":"st-test"}"""
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(payload.toResponseBody()).build()
        }.build()
        val gemini = issueRealtimeToken(http, NativeModel.Gemini,
            ApiEndpoint(NativeModel.GEMINI_BASE, "google-long-term-fake", NativeModel.GEMINI_CHAT))
        val qwenToken = issueRealtimeToken(http, NativeModel.Qwen, ApiEndpoint(qwen, "aliyun-long-term-fake", NativeModel.QWEN_CHAT))
        assertEquals("auth_tokens/test", gemini)
        assertEquals("st-test", qwenToken)
        assertEquals("google-long-term-fake", requests[0].header("x-goog-api-key"))
        assertEquals("Bearer aliyun-long-term-fake", requests[1].header("Authorization"))
        assertNull(requests[0].url.query)
        assertEquals("1800", requests[1].url.queryParameter("expire_in_seconds"))
    }

    @Test fun geminiVideoStreamsTextThroughTheNativeEndpoint() = runBlocking {
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertTrue(request.url.encodedPath.endsWith("gemini-3.8-flash:streamGenerateContent"))
            val wire = okio.Buffer()
            request.body!!.writeTo(wire)
            assertTrue(wire.readUtf8().contains("video/mp4"))
            val data = """data: {"candidates":[{"content":{"parts":[{"text":"看到了。"}]}}]}""" + "\n\n"
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(data.toResponseBody()).build()
        }.build()
        val events = streamGeminiVideo(http, ApiEndpoint(NativeModel.GEMINI_BASE, "fake-only", NativeModel.GEMINI_CHAT),
            listOf(ApiMessage("user", "看看", inputVideo = listOf("data:video/mp4;base64,BAUG"))), emptyList()) {}.toList()
        assertEquals(listOf(ChatEvent.Delta("看到了。")), events)
    }

    @Test fun qwenCallReusesTheWebSocketAcrossAudioTurns() = runBlocking {
        val server = LocalWire(NativeModel.Qwen)
        NativeRealtime.open(server, NativeModel.Qwen, qwen, "test-only", "你是测试角色").use { live ->
            repeat(2) {
                live.sendAudio(shortArrayOf(1, 256, -2))
                val events = mutableListOf<NativeCallEvent>()
                assertFalse(live.receiveTurn { events += it })
                assertEquals("收到。", (events[0] as NativeCallEvent.Said).text)
                assertArrayEquals(shortArrayOf(1, 256, -2), (events[1] as NativeCallEvent.Sound).data)
                assertEquals(NativeCallEvent.Done, events.last())
            }
        }
        assertEquals(1, server.connections)
        assertEquals("Bearer test-only", server.handshake.header("Authorization"))
        assertEquals(NativeModel.Qwen.realtimeModel, server.handshake.url.queryParameter("model"))
        assertEquals(2, server.commits)
        assertTrue(server.closed)
    }

    @Test fun geminiCallSendsActivityBoundariesAndStreamsPcm() = runBlocking {
        val server = LocalWire(NativeModel.Gemini)
        NativeRealtime.open(server, NativeModel.Gemini,
            NativeModel.GEMINI_BASE, "test-only", "你是测试角色").use { live ->
            live.sendAudio(shortArrayOf(1, 256, -2))
            val events = mutableListOf<NativeCallEvent>()
            assertFalse(live.receiveTurn { events += it })
            assertEquals("你好", (events[0] as NativeCallEvent.Heard).text)
            assertEquals("收到。", (events[1] as NativeCallEvent.Said).text)
            assertArrayEquals(shortArrayOf(1, 256, -2), (events[2] as NativeCallEvent.Sound).data)
        }
        assertEquals(listOf("setup", "activityStart", "audio", "activityEnd"), server.sent)
        assertEquals("Token test-only", server.handshake.header("Authorization"))
        assertEquals(1, server.connections)
        assertTrue(server.closed)
    }

    @Test fun realtimeHangUpReceivesAndFinishesTheFarewellBeforeClosing() = runBlocking {
        for (provider in NativeModel.entries) {
            val server = LocalWire(provider, requestHangUp = true)
            val base = if (provider == NativeModel.Gemini) NativeModel.GEMINI_BASE else qwen
            NativeRealtime.open(server, provider, base, "test-only", "你是测试角色").use { live ->
                live.sendAudio(shortArrayOf(1, 256, -2))
                val events = mutableListOf<NativeCallEvent>()
                assertTrue(live.receiveTurn(canHangUp = { true }) { events += it })
                assertEquals(CallHangUp.SPEAK_AND_END, server.toolResult)
                assertEquals("回头聊。", events.filterIsInstance<NativeCallEvent.Said>().single().text)
                assertTrue(events.any { it is NativeCallEvent.Sound })
                assertEquals(NativeCallEvent.Done, events.last())
                assertFalse(server.closed)
            }
            assertTrue(server.closed)
        }
    }

    @Test fun realtimeHangUpDoesNotArmDuringTheOpeningOrAfterInterruption() = runBlocking {
        val server = LocalWire(NativeModel.Gemini, requestHangUp = true)
        NativeRealtime.open(server, NativeModel.Gemini, NativeModel.GEMINI_BASE, "test-only", "你是测试角色").use { live ->
            live.sendAudio(shortArrayOf(1, 256, -2))
            assertFalse(live.receiveTurn(canHangUp = { false }) {})
            assertNotEquals(CallHangUp.SPEAK_AND_END, server.toolResult)
            live.sendAudio(shortArrayOf(1, 256, -2))
            var interrupted = false
            assertFalse(live.receiveTurn(canHangUp = { !interrupted }) {
                if (it is NativeCallEvent.Sound) interrupted = true
            })
            assertEquals(CallHangUp.SPEAK_AND_END, server.toolResult)
        }
    }

    @Test fun geminiAcceptsTypedInputAndReturnsAChatReplyWithoutEndingTheSession() = runBlocking {
        val server = LocalWire(NativeModel.Gemini)
        NativeRealtime.open(server, NativeModel.Gemini, NativeModel.GEMINI_BASE, "test-only", "你是测试角色").use { live ->
            live.sendText("现在不方便讲话")
            val replies = mutableListOf<String>()
            assertFalse(live.receiveTurn(onTextReply = { replies.add(it) }) {})
            assertEquals(listOf("好，我打字。"), replies)
            assertTrue(server.toolResult.orEmpty().contains("文字已发到聊天框"))
            assertFalse(server.closed)
        }
    }

    private class LocalWire(
        private val provider: NativeModel,
        private val requestHangUp: Boolean = false,
    ) : WebSocket.Factory {
        var connections = 0
        var commits = 0
        var closed = false
        var toolResult: String? = null
        val sent = mutableListOf<String>()
        lateinit var handshake: Request

        override fun newWebSocket(request: Request, listener: WebSocketListener): WebSocket {
            handshake = request
            connections++
            val socket = object : WebSocket {
                override fun request() = request
                override fun queueSize() = 0L
                override fun send(bytes: ByteString) = send(bytes.utf8())
                fun event(text: String) { listener.onMessage(this, text) }

                override fun send(text: String): Boolean {
                    val item = Json.parseToJsonElement(text).jsonObject
                    if (provider == NativeModel.Qwen) {
                        when (item.getValue("type").jsonPrimitive.content) {
                            "session.update" -> {
                                val names = item.getValue("session").jsonObject.getValue("tools").jsonArray
                                    .map { it.jsonObject.getValue("name").jsonPrimitive.content }
                                assertEquals(listOf(CallHangUp.NAME, CallChatReply.NAME), names)
                                event("""{"type":"session.updated"}""")
                            }
                            "input_audio_buffer.append" -> assertEquals("AQAAAf7/", item.getValue("audio").jsonPrimitive.content)
                            "input_audio_buffer.commit" -> {
                                commits++
                                event("""{"type":"input_audio_buffer.committed"}""")
                            }
                            "response.create" -> {
                                if (requestHangUp && toolResult == null) {
                                    event("""{"type":"response.function_call_arguments.done","name":"end_voice_call","call_id":"q1","arguments":"{}"}""")
                                } else {
                                    val reply = if (requestHangUp) "回头聊。" else "收到。"
                                    event("""{"type":"response.audio_transcript.delta","delta":"$reply"}""")
                                    event("""{"type":"response.audio.delta","delta":"AQAAAf7/"}""")
                                }
                                event("""{"type":"response.done","response":{"status":"completed"}}""")
                            }
                            "conversation.item.create" -> {
                                val result = item.getValue("item").jsonObject
                                assertEquals("q1", result.getValue("call_id").jsonPrimitive.content)
                                toolResult = result.getValue("output").jsonPrimitive.content
                            }
                        }
                    } else if ("setup" in item) {
                        sent += "setup"
                        val names = item.getValue("setup").jsonObject.getValue("tools").jsonArray.single().jsonObject
                            .getValue("functionDeclarations").jsonArray.map { it.jsonObject.getValue("name").jsonPrimitive.content }
                        assertEquals(listOf(CallHangUp.NAME, CallChatReply.NAME), names)
                        event("""{"setupComplete":{}}""")
                    } else if ("clientContent" in item) {
                        val words = item.getValue("clientContent").jsonObject.getValue("turns").jsonArray.single().jsonObject
                            .getValue("parts").jsonArray.single().jsonObject.getValue("text").jsonPrimitive.content
                        assertEquals("现在不方便讲话", words)
                        event("""{"toolCall":{"functionCalls":[{"id":"g2","name":"send_call_text","args":{"text":"好，我打字。"}}]}}""")
                    } else if ("toolResponse" in item) {
                        val result = item.getValue("toolResponse").jsonObject.getValue("functionResponses").jsonArray.single().jsonObject
                        toolResult = result.getValue("response").jsonObject.getValue("result").jsonPrimitive.content
                        when (result.getValue("id").jsonPrimitive.content) {
                            "g1" -> event("""{"serverContent":{"outputTranscription":{"text":"回头聊。"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQAAAf7/"}}]},"turnComplete":true}}""")
                            "g2" -> event("""{"serverContent":{"turnComplete":true}}""")
                            else -> error("Unexpected tool response")
                        }
                    } else {
                        val input = item.getValue("realtimeInput").jsonObject
                        val name = input.keys.single()
                        sent += name
                        if (name == "audio") assertEquals("AQAAAf7/", input.getValue("audio").jsonObject.getValue("data").jsonPrimitive.content)
                        if (name == "activityEnd") {
                            if (requestHangUp) event("""{"toolCall":{"functionCalls":[{"id":"g1","name":"end_voice_call","args":{}}]}}""")
                            else event("""{"serverContent":{"inputTranscription":{"text":"你好"},"outputTranscription":{"text":"收到。"},"modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"AQAAAf7/"}}]},"turnComplete":true}}""")
                        }
                    }
                    return true
                }

                override fun close(code: Int, reason: String?): Boolean { closed = true; return true }
                override fun cancel() { closed = true }
            }
            if (provider == NativeModel.Qwen) socket.event("""{"type":"session.created"}""")
            return socket
        }
    }
}
