package com.cleo.cleos.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

sealed interface TextEvent {
    data class Text(val value: String) : TextEvent
    data class Thought(val value: String) : TextEvent
}

class TextFailure(message: String) : Exception(message)

data class ModelListResult(val models: List<String>, val fromDocsFallback: Boolean = false)

private fun validatedEndpointBase(endpoint: Endpoint): Pair<String, okhttp3.HttpUrl> {
    val base = keyAddress(endpoint.baseUrl)
    val url = base.toHttpUrlOrNull() ?: throw TextFailure("请填写完整的 HTTPS 接口地址。")
    if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) {
        throw TextFailure("接口地址不能包含用户名、密码、查询参数或片段。")
    }
    if (!url.isHttps && !endpoint.allowHttp) {
        throw TextFailure("HTTP 会明文传输聊天和 Key，请在模型设置中明确允许后使用。")
    }
    return base to url
}

fun chatUrl(endpoint: Endpoint): String = "${validatedEndpointBase(endpoint).first}/chat/completions"

fun modelsUrl(endpoint: Endpoint): String = "${validatedEndpointBase(endpoint).first}/models"

private val ZhipuDocumentedModels = listOf(
    "glm-5.3-flash",
    "glm-4.5-flash",
    "glm-4.5",
    "glm-4.5v",
    "glm-z1-flash",
)

fun failureText(status: Int, raw: String): String {
    val code = runCatching {
        Json.parseToJsonElement(raw).jsonObject.let { root ->
            val error = root["error"] as? JsonObject
            (error?.get("code") ?: root["code"])?.jsonPrimitive?.contentOrNull.orEmpty()
        }
    }.getOrDefault("")
    return when {
        code.uppercase() in setOf("INSUFFICIENT_BALANCE", "INSUFFICIENT_QUOTA") || status == 402 -> "账户余额或额度不足，请到接口服务商处查看。"
        status == 401 -> "接口拒绝了 API Key，请检查 Key 是否有效。"
        status == 403 -> "接口拒绝了访问，请检查账户权限。"
        status == 404 -> "没有找到这个接口或模型，请检查接口地址与模型名。"
        status == 429 -> "请求太频繁或额度受限，请稍后重试。"
        status >= 500 -> "接口服务暂时出错（$status），请稍后重试。"
        else -> "接口返回错误（$status），请检查模型配置。"
    }
}

private fun networkFailureText(e: IOException): String = when (e) {
    is SocketTimeoutException -> "连接超时，请检查网络与接口地址。"
    is UnknownHostException -> "找不到服务器，请检查接口域名或网络连接。"
    else -> "网络连接异常，请检查网络或代理设置。"
}

class TextClient(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(90, TimeUnit.SECONDS)
        .callTimeout(180, TimeUnit.SECONDS)
        // Never forward a bearer token to a redirected host or downgraded HTTP endpoint.
        .followRedirects(false)
        .followSslRedirects(false)
        .build(),
) {
    private val refusesThinkingParam = ConcurrentHashMap.newKeySet<String>()

    /**
     * Lists model IDs from `GET /models`. For Zhipu (`bigmodel.cn`), whose API does not list
     * chat models on `/models`, falls back to documented model IDs when `/models` returns 404/empty.
     */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    suspend fun fetchModels(endpoint: Endpoint, key: String): ModelListResult = withContext(Dispatchers.IO) {
        if (key.isBlank()) throw TextFailure("请先填写 API Key（或保留已保存的 Key）再拉取模型列表。")
        val (_, parsedUrl) = validatedEndpointBase(endpoint)
        val url = "${validatedEndpointBase(endpoint).first}/models"
        val isZhipu = parsedUrl.host.endsWith("bigmodel.cn", ignoreCase = true)
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${key.trim()}")
                .header("Accept", "application/json")
                .get()
                .build(),
        )
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (it != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                val raw = response.peekBody(2_000_001).string()
                if (raw.length > 2_000_000) throw TextFailure("模型列表响应过大。")
                if (!response.isSuccessful) {
                    if (isZhipu && response.code in setOf(404, 405)) {
                        return@withContext ModelListResult(ZhipuDocumentedModels, fromDocsFallback = true)
                    }
                    throw TextFailure(failureText(response.code, raw))
                }
                val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    ?: throw TextFailure("该地址返回的不是 JSON，请检查接口基础地址是否正确。")
                val ids = (root["data"] as? JsonArray)
                    ?.mapNotNull { (it as? JsonObject)?.get("id")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
                    ?.distinct()
                    ?.sorted()
                    .orEmpty()
                if (ids.isEmpty()) {
                    if (isZhipu) return@withContext ModelListResult(ZhipuDocumentedModels, fromDocsFallback = true)
                    throw TextFailure("该服务未返回可用模型列表，可直接手动填写模型名称。")
                }
                ModelListResult(ids, fromDocsFallback = false)
            }
        } catch (e: TextFailure) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw TextFailure(networkFailureText(e))
        } finally {
            cancelHandle.dispose()
            call.cancel()
        }
    }

    /**
     * Sends a minimal 1-token chat completion probe and verifies a real `choices` array is returned
     * (catching endpoints that return HTTP 200 with an error body). Returns latency in ms.
     */
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    suspend fun testConnection(endpoint: Endpoint, key: String): Long = withContext(Dispatchers.IO) {
        if (endpoint.model.isBlank()) throw TextFailure("请先填写要测试的模型名。")
        if (key.isBlank()) throw TextFailure("请先填写 API Key。")
        val url = chatUrl(endpoint)
        val payload = buildJsonObject {
            put("model", endpoint.model.trim())
            put("stream", false)
            put("max_tokens", 1)
            putJsonArray("messages") {
                addJsonObject {
                    put("role", "user")
                    put("content", "ping")
                }
            }
        }
        val started = System.nanoTime()
        val call = client.newCall(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${key.trim()}")
                .header("Accept", "application/json")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build(),
        )
        val cancelHandle = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) {
            if (it != null) call.cancel()
        }
        try {
            call.execute().use { response ->
                val raw = response.peekBody(512_001).string()
                if (raw.length > 512_000) throw TextFailure("测试响应异常过大。")
                if (!response.isSuccessful) throw TextFailure(failureText(response.code, raw))
                val root = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull()
                    ?: throw TextFailure("地址能连通，但返回的不是 JSON（可能填成了网页地址）。")
                val choices = root["choices"] as? JsonArray
                if (choices == null || choices.isEmpty()) {
                    throw TextFailure(failureText(400, raw))
                }
                ((System.nanoTime() - started) / 1_000_000L).coerceAtLeast(1L)
            }
        } catch (e: TextFailure) {
            throw e
        } catch (e: IOException) {
            currentCoroutineContext().ensureActive()
            throw TextFailure(networkFailureText(e))
        } finally {
            cancelHandle.dispose()
            call.cancel()
        }
    }

    fun stream(
        endpoint: Endpoint,
        key: String,
        messages: List<WireMessage>,
        mediaRoot: Path? = null,
        deepThinking: Boolean = false,
    ): Flow<TextEvent> = frames(endpoint, key, messages, mediaRoot, deepThinking).map { it.getOrThrow() }

    // Transport failures cross the dispatcher as an ordered value. Throwing directly
    // inside flowOn can discard a final buffered delta before the UI receives it.
    @OptIn(kotlinx.coroutines.InternalCoroutinesApi::class)
    private fun frames(
        endpoint: Endpoint,
        key: String,
        messages: List<WireMessage>,
        mediaRoot: Path?,
        deepThinking: Boolean,
    ): Flow<Result<TextEvent>> = flow {
        suspend fun event(value: TextEvent) { emit(Result.success(value)) }
        if (endpoint.model.isBlank()) throw TextFailure("请先填写模型名。")
        if (key.isBlank()) throw TextFailure("请先在模型设置中填写 API Key。")
        val url = chatUrl(endpoint)
        val routeKey = "$url|${endpoint.model.trim()}"
        val context = currentCoroutineContext()
        val prepared = prepareImages(messages, mediaRoot ?: Path.of("__cleos_no_media__"), endpoint.supportsImages && mediaRoot != null) { context.ensureActive() }

        fun buildBody(includeThinking: Boolean): JsonObject = buildJsonObject {
            put("model", endpoint.model.trim())
            put("stream", true)
            if (includeThinking) {
                putJsonObject("thinking") { put("type", "enabled") }
            }
            putJsonArray("messages") {
                prepared.forEach { m ->
                    addJsonObject {
                        put("role", m.role)
                        if (m.images.isEmpty()) {
                            put("content", m.content)
                        } else {
                            putJsonArray("content") {
                                addJsonObject { put("type", "text"); put("text", m.content.ifBlank { "请看这张图片。" }) }
                                m.images.forEach { imgUrl ->
                                    addJsonObject { put("type", "image_url"); putJsonObject("image_url") { put("url", imgUrl) } }
                                }
                            }
                        }
                    }
                }
            }
        }

        fun newStreamCall(includeThinking: Boolean) = client.newCall(
            Request.Builder()
                .url(url)
                .header("Authorization", "Bearer ${key.trim()}")
                .header("Accept", "text/event-stream, application/json")
                .post(buildBody(includeThinking).toString().toRequestBody("application/json".toMediaType()))
                .build(),
        )

        val tryThinking = deepThinking && routeKey !in refusesThinkingParam
        var activeCall = newStreamCall(tryThinking)
        val cancellation = currentCoroutineContext().job.invokeOnCompletion(onCancelling = true, invokeImmediately = true) { cause ->
            if (cause != null) activeCall.cancel()
        }
        try {
            var response = activeCall.execute()
            if (!response.isSuccessful && tryThinking && response.code in setOf(400, 422)) {
                response.close()
                refusesThinkingParam.add(routeKey)
                currentCoroutineContext().ensureActive()
                activeCall = newStreamCall(false)
                response = activeCall.execute()
            }
            response.use { res ->
                if (!res.isSuccessful) throw TextFailure(failureText(res.code, res.peekBody(8192).string()))
                var completed = false
                var sawContent = false
                val thinking = ThinkingText()
                suspend fun frame(raw: String) {
                    currentCoroutineContext().ensureActive()
                    if (raw.trim() == "[DONE]") { completed = true; return }
                    val root = try { Json.parseToJsonElement(raw).jsonObject } catch (_: Exception) { throw TextFailure("接口返回的数据格式无法识别，已保留收到的内容。") }
                    if (root["error"] != null) throw TextFailure("接口在回复过程中返回错误，已保留收到的内容。")
                    val choice = (root["choices"] as? JsonArray)?.firstOrNull() as? JsonObject ?: return
                    val delta = (choice["delta"] ?: choice["message"]) as? JsonObject ?: JsonObject(emptyMap())
                    val thought = (delta["reasoning_content"] ?: delta["reasoning"]) as? JsonPrimitive
                    thought?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { event(TextEvent.Thought(it)); sawContent = true }
                    (delta["content"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotEmpty() }?.let { text -> thinking.split(text).forEach { event(it) }; sawContent = true }
                    val finish = (choice["finish_reason"] as? JsonPrimitive)?.contentOrNull
                    if (finish == "length") throw TextFailure("回复达到接口长度上限，已保留收到的内容。")
                    if (finish == "tool_calls") throw TextFailure("电脑版原型暂不支持工具调用，请使用文字聊天模型。")
                    if (finish != null && finish != "null") completed = true
                }
                if (res.header("Content-Type").orEmpty().contains("text/event-stream", true)) {
                    val source = res.body.source()
                    val pending = StringBuilder()
                    while (!source.exhausted()) {
                        currentCoroutineContext().ensureActive()
                        val line = source.readUtf8Line() ?: break
                        if (line.isEmpty()) {
                            if (pending.isNotEmpty()) { frame(pending.toString()); pending.setLength(0) }
                            if (completed) break
                        } else if (line.startsWith("data:")) {
                            if (pending.length + line.length > 4_000_000) throw TextFailure("接口返回内容过大。")
                            if (pending.isNotEmpty()) pending.append('\n')
                            pending.append(line.drop(5).trimStart())
                        }
                    }
                    if (pending.isNotEmpty() && !completed) frame(pending.toString())
                } else {
                    val raw = res.peekBody(4_000_001).string()
                    if (raw.length > 4_000_000) throw TextFailure("接口返回内容过大。")
                    frame(raw)
                }
                thinking.finish().forEach { event(it) }
                if (!completed) throw TextFailure("连接提前结束，已保留收到的内容。")
                if (!sawContent) throw TextFailure("模型没有返回文字，请检查模型配置后重试。")
            }
        } catch (e: Exception) {
            // OkHttp may report SocketException when cancellation closes a blocked read.
            // Preserve cancellation so Stop is never displayed as a network failure.
            currentCoroutineContext().ensureActive()
            throw e
        } finally {
            cancellation.dispose()
            activeCall.cancel()
        }
    }.catch { emit(Result.failure(it)) }.flowOn(Dispatchers.IO)
}
