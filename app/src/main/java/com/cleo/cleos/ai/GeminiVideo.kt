package com.cleo.cleos.ai

import com.cleo.cleos.data.UsageStep
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.launch
import kotlinx.serialization.json.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.UUID

/** Gemini's compatibility endpoint handles audio/images. Video uses native GenerateContent. */
internal fun streamGeminiVideo(
    http: OkHttpClient,
    endpoint: ApiEndpoint,
    messages: List<ApiMessage>,
    tools: List<ToolSpec>,
    onUsage: (UsageStep) -> Unit,
) = callbackFlow<ChatEvent> {
    check(NativeModel.forChat(endpoint.baseUrl, endpoint.model) == NativeModel.Gemini)
    val request = Request.Builder()
        .url("https://generativelanguage.googleapis.com/v1beta/models/${NativeModel.GEMINI_CHAT}:streamGenerateContent?alt=sse")
        .header("x-goog-api-key", endpoint.apiKey)
        .post(geminiVideoBody(messages, tools).toString().toRequestBody("application/json".toMediaType()))
        .build()
    val call = http.newCall(request)
    launch(Dispatchers.IO) {
        try {
            val toolsRead = LinkedHashMap<String, ToolCall>()
            var usage: UsageStep? = null
            var replied = false
            call.execute().use { response ->
                if (!response.isSuccessful) throw ChatException(when (response.code) {
                    401, 403 -> "Gemini 视频接口未授权，请检查 API Key 和模型权限。"
                    413 -> "视频太大，请缩短后再发。"
                    else -> "Gemini 视频请求失败（HTTP ${response.code}）。"
                }, response.code)
                val source = response.body.source()
                while (true) {
                    val line = source.readUtf8Line() ?: break
                    val raw = line.takeIf { it.startsWith("data:") }?.substring(5)?.trim().orEmpty()
                    if (raw.isEmpty()) continue
                    val event = Json.parseToJsonElement(raw).jsonObject
                    val candidate = (event["candidates"] as? JsonArray)?.firstOrNull() as? JsonObject
                    val finish = (candidate?.get("finishReason") as? JsonPrimitive)?.contentOrNull
                    if (finish in setOf("SAFETY", "PROHIBITED_CONTENT", "MALFORMED_FUNCTION_CALL")) {
                        throw ChatException("Gemini 未能完成这条视频消息。")
                    }
                    val parts = (candidate?.get("content") as? JsonObject)?.get("parts") as? JsonArray
                    parts.orEmpty().forEach { rawPart ->
                        val part = rawPart.jsonObject
                        val text = (part["text"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                        val thought = (part["thought"] as? JsonPrimitive)?.booleanOrNull == true
                        if (!thought && text.isNotEmpty()) {
                            replied = true
                            send(ChatEvent.Delta(text))
                        }
                        (part["functionCall"] as? JsonObject)?.let { function ->
                            val name = (function["name"] as? JsonPrimitive)?.contentOrNull ?: return@let
                            val id = (function["id"] as? JsonPrimitive)?.contentOrNull ?: "gemini-${UUID.randomUUID()}"
                            val signature = (part["thoughtSignature"] as? JsonPrimitive)?.contentOrNull
                            toolsRead[id] = ToolCall(id, name, (function["args"] ?: buildJsonObject {}).toString(),
                                googleThoughtSignature = signature ?: toolsRead[id]?.googleThoughtSignature)
                        }
                    }
                    (event["usageMetadata"] as? JsonObject)?.let {
                        fun count(key: String) = (it[key] as? JsonPrimitive)?.longOrNull
                        val prompt = count("promptTokenCount")
                        val completion = count("candidatesTokenCount")
                        val thoughts = count("thoughtsTokenCount")
                        usage = UsageStep(prompt ?: 0, (completion ?: 0) + (thoughts ?: 0),
                            count("cachedContentTokenCount"), thoughts, complete = prompt != null && completion != null)
                    }
                }
            }
            usage?.let(onUsage)
            if (toolsRead.isNotEmpty()) send(ChatEvent.ToolCalls(toolsRead.values.toList()))
            else if (!replied) throw ChatException("Gemini 没有返回视频回复。")
            close()
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (_: IOException) {
            close(ChatException("Gemini 视频连接中断。"))
        } catch (e: ChatException) {
            close(e)
        } catch (_: IllegalArgumentException) {
            close(ChatException("Gemini 视频接口返回了无法读取的内容。"))
        }
    }
    awaitClose { call.cancel() }
}

private fun parseObject(text: String): JsonObject =
    runCatching { Json.parseToJsonElement(text) as? JsonObject }.getOrNull()
        ?: buildJsonObject { put("result", text) }

internal fun geminiVideoBody(messages: List<ApiMessage>, tools: List<ToolSpec>): JsonObject = buildJsonObject {
    val toolNames = messages.flatMap { it.toolCalls }.associateBy { it.id }
    val system = messages.filter { it.role == "system" }.joinToString("\n\n") { it.content }
    if (system.isNotEmpty()) putJsonObject("systemInstruction") {
        putJsonArray("parts") { addJsonObject { put("text", system) } }
    }
    putJsonArray("contents") {
        val pending = mutableListOf<JsonObject>()
        var role = ""
        fun flush() {
            if (pending.isEmpty()) return
            addJsonObject {
                put("role", role)
                put("parts", JsonArray(pending.toList()))
            }
            pending.clear()
        }
        for (message in messages) {
            if (message.role == "system") continue
            val next = if (message.role == "assistant") "model" else "user"
            if (role != next) { flush(); role = next }
            if (message.role == "tool") {
                val tool = toolNames[message.toolCallId] ?: continue
                pending += buildJsonObject {
                    putJsonObject("functionResponse") {
                        if (!tool.id.startsWith("gemini-")) put("id", tool.id)
                        put("name", tool.name)
                        put("response", parseObject(message.content))
                    }
                }
                continue
            }
            if (message.content.isNotEmpty()) pending += buildJsonObject { put("text", message.content) }
            for (image in message.images) pending += inlinePart(image)
            for (audio in message.inputAudio) pending += inlinePart("data:audio/wav;base64,$audio")
            for (video in message.inputVideo) pending += inlinePart(video)
            for (tool in message.toolCalls) pending += buildJsonObject {
                putJsonObject("functionCall") {
                    if (!tool.id.startsWith("gemini-")) put("id", tool.id)
                    put("name", tool.name)
                    put("args", parseObject(tool.arguments))
                }
                // Historical calls from the compatibility surface may not have a saved signature.
                put("thoughtSignature", tool.googleThoughtSignature ?: "skip_thought_signature_validator")
            }
        }
        flush()
    }
    if (tools.isNotEmpty()) putJsonArray("tools") {
        addJsonObject {
            putJsonArray("functionDeclarations") {
                for (tool in tools) addJsonObject {
                    put("name", tool.name)
                    put("description", tool.description)
                    put("parametersJsonSchema", tool.parameters)
                }
            }
        }
    }
}

private fun inlinePart(url: String): JsonObject = buildJsonObject {
    putJsonObject("inlineData") {
        put("mimeType", url.substringAfter("data:").substringBefore(";"))
        put("data", url.substringAfter(','))
    }
}
