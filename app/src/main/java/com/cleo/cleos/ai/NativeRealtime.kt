package com.cleo.cleos.ai

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64

internal fun NativeModel.realtimeUrl(base: String): String? = when (this) {
    NativeModel.Gemini -> "https://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContentConstrained"
    NativeModel.Qwen -> (QwenCloud.realtimeHost(base) ?: base.toHttpUrlOrNull()?.host
        ?.takeIf { it.endsWith(".maas.aliyuncs.com") })?.let { "https://$it/api-ws/v1/realtime" }
}

/** Exchanges the user's stored key with the provider; only the temporary token goes on the socket. */
internal suspend fun issueRealtimeToken(http: Call.Factory, provider: NativeModel, endpoint: ApiEndpoint): String {
    check(NativeModel.forChat(endpoint.baseUrl, endpoint.model) == provider)
    val request = Request.Builder()
    val json = "application/json".toMediaType()
    when (provider) {
        NativeModel.Gemini -> request.url("https://generativelanguage.googleapis.com/v1beta/auth_tokens")
            .header("x-goog-api-key", endpoint.apiKey)
            .post("""{"uses":1}""".toRequestBody(json))
        NativeModel.Qwen -> {
            val host = provider.realtimeUrl(endpoint.baseUrl)?.toHttpUrl()?.host
                ?: throw ChatException("实时通话需要千问云新加坡、北京或对应的百炼工作空间地址。")
            request.url("https://$host/api/v1/tokens?expire_in_seconds=1800")
                .header("Authorization", "Bearer ${endpoint.apiKey}")
                .post("".toRequestBody(null))
        }
    }
    val field = if (provider == NativeModel.Gemini) "name" else "token"
    return withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine { continuation ->
            val call = http.newCall(request.build())
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    continuation.resumeWithException(ChatException("暂时无法获取实时通话凭据。"))
                }
                override fun onResponse(call: Call, response: Response) {
                    val token = response.use {
                        if (!it.isSuccessful) null else runCatching {
                            (Json.parseToJsonElement(it.body.string()) as? JsonObject)?.text(field)
                        }.getOrNull()
                    }
                    if (token.isNullOrBlank()) continuation.resumeWithException(
                        ChatException("无法取得实时临时凭据（HTTP ${response.code}），请检查账户权限。"),
                    ) else continuation.resume(token)
                }
            })
        }
    } ?: throw ChatException("获取实时通话凭据超时。")
}

internal sealed interface NativeCallEvent {
    data class Sound(val data: ShortArray) : NativeCallEvent
    data class Heard(val text: String, val final: Boolean) : NativeCallEvent
    data class Said(val text: String, val final: Boolean) : NativeCallEvent
    data class Tools(val calls: List<ToolCall>) : NativeCallEvent
    data object Interrupted : NativeCallEvent
    data object Done : NativeCallEvent
}

private fun JsonObject.text(key: String): String? = (get(key) as? JsonPrimitive)?.contentOrNull
private fun JsonObject.obj(key: String): JsonObject? = get(key) as? JsonObject
private fun JsonObject.flag(key: String) = (get(key) as? JsonPrimitive)?.booleanOrNull == true

/** One native audio session per call. Credentials never appear in reported errors. */
internal class NativeRealtime private constructor(
    private val provider: NativeModel,
    private val incoming: Channel<JsonObject>,
    private val socket: WebSocket,
) : AutoCloseable {
    val supportsText get() = provider == NativeModel.Gemini

    fun sendText(text: String) {
        check(supportsText)
        send(buildJsonObject {
            putJsonObject("clientContent") {
                put("turnComplete", true)
                putJsonArray("turns") {
                    addJsonObject {
                        put("role", "user")
                        putJsonArray("parts") { addJsonObject { put("text", text) } }
                    }
                }
            }
        })
    }

    suspend fun sendAudio(pcm: ShortArray) {
        if (provider == NativeModel.Gemini) send(geminiInput("activityStart", buildJsonObject {}))
        for (i in pcm.indices step 3200) {
            val end = minOf(i + 3200, pcm.size)
            val bytes = ByteBuffer.allocate((end - i) * 2).order(ByteOrder.LITTLE_ENDIAN)
            for (index in i until end) bytes.putShort(pcm[index])
            val payload = Base64.getEncoder().encodeToString(bytes.array())
            send(if (provider == NativeModel.Gemini) geminiInput("audio", buildJsonObject {
                put("mimeType", "audio/pcm;rate=16000")
                put("data", payload)
            }) else buildJsonObject {
                put("type", "input_audio_buffer.append")
                put("audio", payload)
            })
        }
        if (provider == NativeModel.Gemini) {
            send(geminiInput("activityEnd", buildJsonObject {}))
        } else {
            send(type("input_audio_buffer.commit"))
            await("input_audio_buffer.committed")
            send(type("response.create"))
        }
    }

    /** Read the complete turn before accepting the next one, including after local audio is stopped. */
    suspend fun receiveTurn(
        canHangUp: () -> Boolean = { false },
        onTextReply: suspend (String) -> Boolean = { false },
        consume: suspend (NativeCallEvent) -> Unit,
    ): Boolean = withTimeoutOrNull(75_000) {
        var hangUp = false
        var continued = false
        val pendingQwen = linkedMapOf<String, ToolCall>()
        while (true) {
            for (event in nativeCallEvents(provider, receive())) {
                when (event) {
                    is NativeCallEvent.Tools -> if (provider == NativeModel.Gemini) {
                        val accepted = event.calls.firstOrNull { !hangUp && canHangUp() && CallHangUp.requested(it) }
                        val results = event.calls.map { call ->
                            call to callToolResult(call, call == accepted, hangUp || accepted != null, onTextReply)
                        }
                        send(buildJsonObject {
                            putJsonObject("toolResponse") {
                                putJsonArray("functionResponses") {
                                    for ((call, result) in results) addJsonObject {
                                        put("id", call.id)
                                        put("name", call.name)
                                        putJsonObject("response") {
                                            put("result", result)
                                        }
                                    }
                                }
                            }
                        })
                        hangUp = hangUp || accepted != null
                    } else {
                        for (call in event.calls) pendingQwen[call.id] = call
                    }
                    NativeCallEvent.Interrupted -> {
                        hangUp = false
                        pendingQwen.clear()
                        consume(event)
                    }
                    NativeCallEvent.Done -> {
                        if (continued || pendingQwen.isEmpty()) {
                            consume(event)
                            return@withTimeoutOrNull hangUp && canHangUp()
                        }
                        val accepted = pendingQwen.values.firstOrNull { canHangUp() && CallHangUp.requested(it) }
                        for (call in pendingQwen.values) {
                            val result = callToolResult(call, call == accepted, accepted != null, onTextReply)
                            send(buildJsonObject {
                                put("type", "conversation.item.create")
                                putJsonObject("item") {
                                    put("type", "function_call_output")
                                    put("call_id", call.id)
                                    put("output", result)
                                }
                            })
                        }
                        pendingQwen.clear()
                        hangUp = accepted != null
                        continued = true
                        send(type("response.create"))
                    }
                    else -> consume(event)
                }
            }
        }
        @Suppress("UNREACHABLE_CODE")
        false
    } ?: throw ChatException("实时模型等太久没有回话。")

    private suspend fun callToolResult(
        call: ToolCall, hangUp: Boolean, endingCall: Boolean, onTextReply: suspend (String) -> Boolean,
    ): String {
        if (hangUp) return CallHangUp.SPEAK_AND_END
        if (call.name == CallChatReply.NAME) {
            val text = CallChatReply.text(call)
            return if (!endingCall && text != null && onTextReply(text)) "文字已发到聊天框。请结束这轮回复，保留通话。"
            else "当前无法发文字，请用语音继续回复。"
        }
        return "这次没有安排挂断，请正常继续通话。"
    }

    private suspend fun await(type: String) {
        withTimeoutOrNull(15_000) {
            while (true) {
                val event = receive()
                if (event.text("type") == type || type in event) return@withTimeoutOrNull true
            }
            @Suppress("UNREACHABLE_CODE")
            false
        } ?: throw ChatException("实时模型连接超时了。")
    }

    private suspend fun receive(): JsonObject {
        val event = incoming.receive()
        if (event.text("type") == "error" || "error" in event) throw ChatException("实时服务拒绝了请求，请检查模型权限和接口地址。")
        if ("goAway" in event) throw ChatException("实时服务结束了这次连接，请重新拨打。")
        return event
    }

    private fun send(message: JsonObject) {
        if (!socket.send(message.toString())) throw ChatException("实时连接已断开。")
    }

    override fun close() {
        incoming.cancel()
        socket.close(1000, null)
        socket.cancel()
    }

    companion object {
        suspend fun open(
            http: WebSocket.Factory, provider: NativeModel, chatBase: String, token: String, instructions: String,
        ): NativeRealtime {
            val url = provider.realtimeUrl(chatBase)?.toHttpUrl()?.newBuilder()
                ?: throw ChatException("实时通话需要支持实时接口的地址。")
            val request = Request.Builder()
            when (provider) {
                NativeModel.Gemini -> request.header("Authorization", "Token $token")
                NativeModel.Qwen -> {
                    url.addQueryParameter("model", provider.realtimeModel)
                    request.header("Authorization", "Bearer $token")
                }
            }
            val incoming = Channel<JsonObject>(256)
            val socket = http.newWebSocket(request.url(url.build()).build(), object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    val event = runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
                    if (event == null || !incoming.trySend(event).isSuccess) {
                        incoming.close(ChatException("实时服务返回了无法处理的数据。"))
                        webSocket.cancel()
                    }
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) = onMessage(webSocket, bytes.utf8())

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    incoming.close(ChatException("实时连接已关闭。"))
                    webSocket.close(code, null)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val message = when (response?.code) {
                        401, 403 -> "实时接口没有授权，请检查 API Key 和模型权限。"
                        404 -> "实时接口地址或模型名找不到。"
                        429 -> "实时接口额度不足，或请求过于频繁。"
                        else -> "实时服务连接失败。"
                    }
                    incoming.close(ChatException(message))
                }
            })
            val live = NativeRealtime(provider, incoming, socket)
            try {
                if (provider == NativeModel.Qwen) live.await("session.created")
                live.send(nativeCallSetup(provider, instructions))
                live.await(if (provider == NativeModel.Gemini) "setupComplete" else "session.updated")
                return live
            } catch (e: Exception) {
                live.close()
                throw e
            }
        }
    }
}

private fun type(value: String) = buildJsonObject { put("type", value) }
private fun geminiInput(key: String, value: JsonObject) = buildJsonObject {
    putJsonObject("realtimeInput") { put(key, value) }
}

internal fun nativeCallSetup(provider: NativeModel, instructions: String): JsonObject = buildJsonObject {
    if (provider == NativeModel.Gemini) {
        putJsonObject("setup") {
            put("model", "models/${provider.realtimeModel}")
            putJsonObject("generationConfig") { putJsonArray("responseModalities") { add("AUDIO") } }
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", instructions) } }
            }
            putJsonObject("inputAudioTranscription") {}
            putJsonObject("outputAudioTranscription") {}
            putJsonArray("tools") {
                addJsonObject {
                    putJsonArray("functionDeclarations") {
                        addJsonObject {
                            put("name", CallHangUp.NAME)
                            put("description", CallHangUp.NATIVE_DESCRIPTION)
                            put("behavior", "BLOCKING")
                        }
                        addJsonObject {
                            put("name", CallChatReply.NAME)
                            put("description", CallChatReply.spec.description)
                            put("parametersJsonSchema", CallChatReply.spec.parameters)
                            put("behavior", "BLOCKING")
                        }
                    }
                }
            }
            putJsonObject("realtimeInputConfig") {
                putJsonObject("automaticActivityDetection") { put("disabled", true) }
            }
        }
    } else {
        put("type", "session.update")
        putJsonObject("session") {
            putJsonArray("modalities") { add("text"); add("audio") }
            put("instructions", instructions)
            put("input_audio_format", "pcm")
            put("output_audio_format", "pcm")
            put("turn_detection", JsonNull)
            putJsonObject("input_audio_transcription") { put("model", "qwen3-asr-flash-realtime") }
            putJsonArray("tools") {
                for (spec in listOf(CallHangUp.spec, CallChatReply.spec)) addJsonObject {
                    put("type", "function")
                    put("name", spec.name)
                    put("description", if (spec.name == CallHangUp.NAME) CallHangUp.NATIVE_DESCRIPTION else spec.description)
                    put("parameters", spec.parameters)
                }
            }
        }
    }
}

internal fun nativeCallEvents(provider: NativeModel, event: JsonObject): List<NativeCallEvent> = buildList {
    when (provider) {
        NativeModel.Gemini -> {
            val calls = event.obj("toolCall")?.get("functionCalls") as? JsonArray
            val parsed = calls.orEmpty().filterIsInstance<JsonObject>().mapNotNull { call ->
                val id = call.text("id")?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
                val name = call.text("name") ?: return@mapNotNull null
                ToolCall(id, name, call["args"]?.toString().orEmpty())
            }
            if (parsed.isNotEmpty()) add(NativeCallEvent.Tools(parsed))
            val data = event.obj("serverContent") ?: return@buildList
            data.obj("inputTranscription")?.let { item ->
                item.text("text")?.let { add(NativeCallEvent.Heard(it, item.flag("finished"))) }
            }
            data.obj("outputTranscription")?.let { item ->
                item.text("text")?.let { add(NativeCallEvent.Said(it, item.flag("finished"))) }
            }
            val parts = data.obj("modelTurn")?.get("parts") as? JsonArray
            parts.orEmpty().forEach { part ->
                (part as? JsonObject)?.obj("inlineData")?.takeIf { it.text("mimeType")?.startsWith("audio/pcm") == true }
                    ?.text("data")?.let { add(NativeCallEvent.Sound(decodePcm(it))) }
            }
            if (data.flag("interrupted")) add(NativeCallEvent.Interrupted)
            if (data.flag("turnComplete")) add(NativeCallEvent.Done)
        }
        NativeModel.Qwen -> when (event.text("type")) {
            "response.function_call_arguments.done" -> {
                val id = event.text("call_id")?.takeIf { it.isNotBlank() } ?: return@buildList
                val name = event.text("name") ?: return@buildList
                add(NativeCallEvent.Tools(listOf(ToolCall(id, name, event.text("arguments").orEmpty()))))
            }
            "response.audio.delta" -> event.text("delta")?.let { add(NativeCallEvent.Sound(decodePcm(it))) }
            "response.audio_transcript.delta" -> event.text("delta")?.let { add(NativeCallEvent.Said(it, false)) }
            "response.audio_transcript.done" -> event.text("transcript")?.let { add(NativeCallEvent.Said(it, true)) }
            "conversation.item.input_audio_transcription.completed" -> event.text("transcript")?.let {
                add(NativeCallEvent.Heard(it, true))
            }
            "response.done" -> {
                if (event.obj("response")?.text("status") in setOf("failed", "incomplete")) {
                    throw ChatException("实时模型没有完成这轮回答。")
                }
                add(NativeCallEvent.Done)
            }
        }
    }
}

private fun decodePcm(payload: String): ShortArray {
    val data = runCatching { Base64.getDecoder().decode(payload) }.getOrNull()
        ?.takeIf { it.size % 2 == 0 && it.size <= 480_000 }
        ?: throw ChatException("实时模型返回的音频格式不正确。")
    val buffer = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
    return ShortArray(buffer.remaining()).also { buffer.get(it) }
}
