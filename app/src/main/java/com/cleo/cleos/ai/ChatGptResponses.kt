package com.cleo.cleos.ai

import com.cleo.cleos.data.ChatGptUsage
import com.cleo.cleos.data.MessageUsages
import com.cleo.cleos.data.ThoughtSource
import com.cleo.cleos.data.UsageStep
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.trySendBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSource
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

internal data class ChatGptModel(val slug: String, val name: String)
private const val TOOL_NAMESPACE = "cleos"

internal class ChatGptResponses(
    private val account: ChatGptSession,
    private val http: OkHttpClient,
    private val usage: ChatGptUsage? = null,
) {
    private val rejectsSummary = ConcurrentHashMap.newKeySet<Pair<String, String>>()

    suspend fun readyProfileId(): String? = account.readyProfileId()

    suspend fun models(profileId: String): List<ChatGptModel> = account.withAccess(profileId) { access ->
        val request = request("models", access).build()
        http.fetch(request) { response ->
            if (!response.isSuccessful) throw chatGptFailure(response)
            val root = readChatGptJson(response.body.string())
            val models = root["models"] as? JsonArray ?: throw ChatException("ChatGPT 未返回可读取的模型列表。")
            models.filterIsInstance<JsonObject>().mapNotNull {
                val slug = it.string("slug")?.takeIf(String::isNotBlank)
                if (it.string("visibility") == "list" && slug != null) {
                    ChatGptModel(slug, it.string("display_name")?.takeIf(String::isNotBlank) ?: slug)
                } else null
            }.distinctBy { it.slug }
        }
    }

    fun stream(
        endpoint: ApiEndpoint,
        messages: List<ApiMessage>,
        tools: List<ToolSpec>,
        onUsage: (UsageStep) -> Unit,
    ): Flow<ChatEvent> = channelFlow {
        try {
            val profile = endpoint.chatGptProfileId ?: throw ChatException("请到「模型」连接 ChatGPT。")
            account.withAccess(profile) { access ->
                fun publish(event: ChatEvent) {
                    if (trySendBlocking(event).isFailure) throw IOException("回复已停止")
                }
                suspend fun fetch(requestSummary: Boolean): JsonObject? {
                    val body = chatGptResponseBody(endpoint.model, messages, tools, requestSummary)
                    val request = request("responses", access)
                        .header("Accept", "text/event-stream")
                        .post(body.toString().toRequestBody("application/json".toMediaType()))
                        .build()
                    return http.fetch(request) responseBlock@{ response ->
                        if (requestSummary && response.code in setOf(400, 422) &&
                            chatGptRejectsSummary(response.peekBody(8192).string())) return@responseBlock null
                        if (!response.isSuccessful) throw chatGptFailure(response)
                        readChatGptStream(response.body.source(), onSummary = {
                            publish(ChatEvent.Reasoning(it, sendBack = false, source = ThoughtSource.ProviderSummary))
                        }) { publish(ChatEvent.Delta(it)) }
                    }
                }
                val key = profile to endpoint.model
                val completed = fetch(endpoint.requestSummary && key !in rejectsSummary) ?: run {
                    rejectsSummary.add(key)
                    checkNotNull(fetch(false))
                }
                val counts = MessageUsages.parse(completed["usage"])
                counts?.let(onUsage)
                try {
                    usage?.record(profile, counts)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // A failed local statistics write has no bearing on the model reply.
                }
                val calls = chatGptToolCalls(completed, tools)
                if (calls.isNotEmpty()) send(ChatEvent.ToolCalls(calls))
            }
        } catch (_: IOException) {
            throw ChatException("连接 ChatGPT 时中断，请再试一次。", retryableNetwork = true)
        }
    }

    private fun request(path: String, access: String) = Request.Builder()
        .url("$CHATGPT_RESOURCE/$path")
        .header("Authorization", "Bearer $access")
}

internal fun chatGptResponseBody(
    model: String,
    messages: List<ApiMessage>,
    tools: List<ToolSpec> = emptyList(),
    requestSummary: Boolean = false,
): JsonObject = buildJsonObject {
    put("model", model)
    put("store", false)
    put("stream", true)
    if (requestSummary) put("reasoning", buildJsonObject { put("summary", "auto") })
    if (tools.isNotEmpty()) {
        put("include", JsonArray(listOf(JsonPrimitive("reasoning.encrypted_content"))))
        put("tools", buildJsonArray {
            add(buildJsonObject {
                put("type", "namespace")
                put("name", TOOL_NAMESPACE)
                put("description", "Tools provided by Cleos.")
                put("tools", buildJsonArray {
                    for (tool in tools.distinctBy { it.name }) add(buildJsonObject {
                        put("type", "function")
                        put("name", tool.name)
                        put("description", tool.description)
                        put("parameters", tool.parameters)
                        put("strict", false)
                    })
                })
            })
        })
    }
    put("input", buildJsonArray {
        val pending = mutableSetOf<String>()
        for (message in messages) {
            if (message.role == "tool") {
                if (message.toolCallId != null && pending.remove(message.toolCallId)) add(buildJsonObject {
                    put("type", "function_call_output")
                    put("call_id", message.toolCallId)
                    put("output", message.content)
                })
                continue
            }
            val output = message.toolCalls.firstOrNull()?.chatGptOutput.orEmpty()
            if (output.isNotEmpty()) {
                output.forEach { add(it) }
                pending.addAll(message.toolCalls.map { it.id })
                continue
            }
            if (message.role !in listOf("system", "developer", "user", "assistant")) continue
            val pictures = message.images.filter { it.startsWith("data:image/") }.takeIf { message.role == "user" }.orEmpty()
            if (message.content.isBlank() && pictures.isEmpty()) continue
            add(buildJsonObject {
                put("role", if (message.role == "system") "developer" else message.role)
                if (pictures.isEmpty()) put("content", message.content)
                else put("content", buildJsonArray {
                    if (message.content.isNotBlank()) add(buildJsonObject {
                        put("type", "input_text")
                        put("text", message.content)
                    })
                    for (picture in pictures) add(buildJsonObject {
                        put("type", "input_image")
                        put("image_url", picture)
                        put("detail", "auto")
                    })
                })
            })
        }
    })
}

internal fun readChatGptStream(
    source: BufferedSource,
    onSummary: (String) -> Unit = {},
    onText: (String) -> Unit,
): JsonObject {
    val data = StringBuilder()
    val summaries = ChatGptSummaries(onSummary)
    while (true) {
        val line = source.readUtf8Line() ?: break
        if (line.startsWith("data:")) {
            if (data.isNotEmpty()) data.append('\n')
            data.append(line.removePrefix("data:").removePrefix(" "))
        } else if (line.isEmpty() && data.isNotEmpty()) {
            val payload = data.toString()
            data.clear()
            if (payload == "[DONE]") break
            val event = readChatGptJson(payload)
            when (event.string("type")) {
                "response.output_text.delta", "response.refusal.delta" -> event.string("delta")?.let(onText)
                "response.reasoning_summary_text.delta" -> summaries.event(event, full = false)
                "response.reasoning_summary_text.done" -> summaries.event(event, full = true)
                "response.completed" -> {
                    val response = event["response"] as? JsonObject ?: JsonObject(emptyMap())
                    summaries.complete(response)
                    return response
                }
                "response.incomplete" -> throw ChatException("ChatGPT 的回复未完成。")
                "response.failed", "error" -> {
                    val error = ((event["response"] as? JsonObject)?.get("error") as? JsonObject)
                        ?: (event["error"] as? JsonObject) ?: event
                    throw chatGptFailure(code = error.string("code"), parameter = error.string("param"))
                }
            }
        }
    }
    throw ChatException("ChatGPT 回复连接提前结束，未收到完成确认。")
}

private class ChatGptSummaries(private val emit: (String) -> Unit) {
    private val parts = mutableMapOf<Pair<String, Int>, StringBuilder>()

    fun event(event: JsonObject, full: Boolean) {
        val id = event.string("item_id") ?: return
        val index = (event["summary_index"] as? JsonPrimitive)?.intOrNull ?: return
        val value = event.string(if (full) "text" else "delta") ?: return
        append(id to index, value, full)
    }

    fun complete(response: JsonObject) {
        for (item in (response["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()) {
            if (item.string("type") != "reasoning") continue
            val id = item.string("id") ?: continue
            (item["summary"] as? JsonArray).orEmpty().forEachIndexed { index, part ->
                val summary = part as? JsonObject
                if (summary?.string("type") == "summary_text") summary.string("text")?.let {
                    append(id to index, it, full = true)
                }
            }
        }
    }

    private fun append(key: Pair<String, Int>, value: String, full: Boolean) {
        val previous = parts[key]
        val addition = if (full && previous != null) {
            if (!value.startsWith(previous)) return
            value.substring(previous.length)
        } else value
        if (addition.isEmpty()) return
        if (previous == null) {
            if (parts.isNotEmpty()) emit("\n\n")
            parts[key] = StringBuilder(addition)
        } else previous.append(addition)
        emit(addition)
    }
}

internal fun chatGptRejectsSummary(raw: String): Boolean {
    val root = runCatching { readChatGptJson(raw) }.getOrNull() ?: return false
    val error = root["error"] as? JsonObject ?: root
    val parameter = error.string("param")
    if (parameter == "reasoning.summary") return true
    if (parameter == "reasoning" && error.string("code") in
        setOf("unsupported_parameter", "subscription_sharing_unsupported_capability")) return true
    val message = error.string("message") ?: root.string("detail") ?: return false
    return message.startsWith("Unsupported parameter", ignoreCase = true) &&
        message.contains("reasoning.summary", ignoreCase = true)
}

internal fun chatGptToolCalls(completed: JsonObject, specs: List<ToolSpec>): List<ToolCall> {
    val output = (completed["output"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
    val offered = specs.mapTo(mutableSetOf()) { it.name }
    val ids = mutableSetOf<String>()
    val calls = output.filter { it.string("type") == "function_call" }.map { item ->
        val id = item.string("call_id")?.takeIf { it.isNotBlank() && ids.add(it) }
        val name = item.string("name")
        val namespace = item.string("namespace")
        val args = item.string("arguments")
        if (id == null || name == null || name !in offered ||
            item.string("status") in setOf("in_progress", "incomplete") ||
            namespace != null && namespace != TOOL_NAMESPACE || args == null
        ) throw ChatException("ChatGPT 返回了无效或未开放的工具调用。")
        ToolCall(id, name, args)
    }
    if (calls.isEmpty()) return emptyList()
    val replay = output.filter {
        when (it.string("type")) {
            "function_call" -> true
            "reasoning" -> !it.string("encrypted_content").isNullOrBlank()
            "message" -> it.string("role") == "assistant"
            else -> false
        }
    }
    return listOf(calls.first().copy(chatGptOutput = replay)) + calls.drop(1)
}

private fun readChatGptJson(raw: String): JsonObject =
    (runCatching { Json.parseToJsonElement(raw) }.getOrNull() as? JsonObject)
        ?: throw ChatException("ChatGPT 返回了无法读取的数据。")

private fun chatGptFailure(response: Response): ChatException {
    val raw = runCatching { readChatGptJson(response.peekBody(8192).string()) }.getOrNull()
    val error = raw?.get("error") as? JsonObject
    return chatGptFailure(response.code, error?.string("code"), error?.string("param"))
}

private fun chatGptFailure(status: Int? = null, code: String? = null, parameter: String? = null): ChatException {
    val message = when {
        code == "subscription_sharing_usage_limit_exceeded" -> "已达到 ChatGPT 套餐用量上限，可在「模型」打开「用量与额度」。"
        code == "subscription_sharing_usage_unavailable" -> "当前 ChatGPT 套餐用量暂不可用。"
        status == 401 -> "ChatGPT 登录已失效，请在「模型」重新登录。"
        status == 403 -> "当前账号未授权此 ChatGPT 请求。"
        status == 404 -> "当前账号没有这个模型，请刷新列表重新选择。"
        status == 429 -> "ChatGPT 限制了这次请求，请稍后重试或检查套餐用量。"
        status != null -> "ChatGPT 请求失败（$status）。"
        else -> "ChatGPT 没能完成这次回复。"
    }
    val feature = if (code == "subscription_sharing_unsupported_capability") when {
        parameter?.contains("image") == true -> RequestFeature.Images
        parameter?.startsWith("tools") == true -> RequestFeature.Tools
        else -> null
    } else null
    return ChatException(message, status, rejectedFeature = feature)
}
