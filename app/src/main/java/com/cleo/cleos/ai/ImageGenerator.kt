package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.ImageGenerationSettings
import com.cleo.cleos.data.ImageService
import com.cleo.cleos.data.SecretStore
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.network.EndpointTransport
import com.cleo.cleos.network.EndpointTransportException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okio.BufferedSink
import java.io.IOException
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.Base64
import java.util.Locale
import java.util.concurrent.TimeUnit

data class GeneratedImage(val bytes: ByteArray, val mime: String, val service: ImageService)

class ImageGenerator(
    http: OkHttpClient,
    private val secrets: SecretStore,
    private val allowHttp: suspend (String) -> Boolean,
) {
    private val generation = http.newBuilder().followRedirects(false).retryOnConnectionFailure(false)
        .callTimeout(180, TimeUnit.SECONDS).build()
    // Download signed CDN URLs without the API key and without inheriting the API connection.
    private val downloads = OkHttpClient.Builder().proxy(Proxy.NO_PROXY)
        .dns { host -> Dns.SYSTEM.lookup(host).also {
            if (it.isEmpty() || it.any { address -> !ImageGenerationWire.publicAddress(address) }) {
                throw UnknownHostException("Non-public image destination")
            }
        } }
        .followRedirects(false).callTimeout(25, TimeUnit.SECONDS).build()

    suspend fun generate(config: ImageGenerationSettings, prompt: String): GeneratedImage {
        val url = config.endpoint()?.takeIf { config.valid() }
            ?: throw ToolFailure("请先在「设置 → 能做的事 → AI 生图」保存有效的接口地址和模型。", "生图接口未配置")
        val key = config.secretName()?.let { secrets.secret(it).first() }
            ?.takeIf(String::isNotBlank) ?: throw ToolFailure("请先在设置里保存生图服务的 API Key。", "生图缺少 Key")
        val body = ImageGenerationWire.body(config, prompt).toString().toRequestBody(JSON)
        val request = Request.Builder().url(url)
            .header("Authorization", "Bearer $key")
            .header("Accept", "application/json")
            .post(object : RequestBody() {
                override fun contentType() = body.contentType()
                override fun contentLength() = body.contentLength()
                override fun writeTo(sink: BufferedSink) = body.writeTo(sink)
                override fun isOneShot() = true
            })
            .build()
        var downloading = false
        return try {
            val ready = EndpointTransport.prepare(request, config.baseUrl, allowHttp(config.baseUrl))
            val payload = generation.fetch(ready) { response ->
                if (!response.isSuccessful) {
                    val error = try { response.peekBody(4_096).string() } catch (_: IOException) { "" }
                    throw ImageGenerationWire.failure(response.code, error)
                }
                ImageGenerationWire.payload(bounded(response, MAX_RESPONSE).toString(Charsets.UTF_8))
            }
            val bytes = when (payload) {
                is ImageGenerationWire.Payload.Inline -> payload.bytes
                is ImageGenerationWire.Payload.Remote -> {
                    downloading = true
                    downloads.fetch(Request.Builder().url(payload.url)
                        .header("Accept", "image/png, image/jpeg, image/webp").build()) { response ->
                        if (!response.isSuccessful) {
                            throw ToolFailure("生图服务已返回图片链接，下载时返回 HTTP ${response.code}。", "图片下载失败")
                        }
                        bounded(response, MAX_BYTES)
                    }
                }
            }
            GeneratedImage(bytes, ImageGenerationWire.mime(bytes), config.service)
        } catch (e: CancellationException) { throw e }
        catch (e: ToolFailure) { throw e }
        catch (e: EndpointTransportException) { throw ToolFailure(e.message.orEmpty(), "生图连接未授权") }
        catch (_: IOException) {
            if (downloading) throw ToolFailure("生图服务已返回图片链接，但下载连接中断或超时。", "图片下载连接失败")
            throw ToolFailure("连接生图服务时中断或超时，未收到生图结果。", "生图连接失败")
        }
        catch (_: IllegalArgumentException) {
            if (downloading) throw ToolFailure("返回的图片无法读取或太大，未能发到聊天。", "下载的图片无法读取")
            throw ToolFailure("生图接口没有返回可显示的图片。", "图片响应无法读取")
        }
    }

    private fun bounded(response: Response, limit: Int): ByteArray {
        val source = response.body.source()
        require(response.body.contentLength() <= limit && !source.request(limit.toLong() + 1))
        return source.readByteArray().also { require(it.isNotEmpty()) }
    }

    companion object {
        const val MAX_BYTES = 8 * 1024 * 1024
        private const val MAX_RESPONSE = ((MAX_BYTES + 2) / 3 * 4) + 192 * 1024
        private val JSON = "application/json".toMediaType()
    }
}

internal object ImageGenerationWire {
    const val MAX_PROMPT = 2_000

    fun failure(status: Int, body: String): ToolFailure {
        val root = runCatching { Json.parseToJsonElement(body) as? JsonObject }.getOrNull()
        val error = root?.get("error") as? JsonObject ?: root
        val code = (error?.get("code") as? JsonPrimitive)?.content.orEmpty()
        val message = (error?.get("message") as? JsonPrimitive)?.content.orEmpty()
        // Use fixed messages because the provider response can echo credentials or private context.
        val reason = when {
            status in 400..499 && code in setOf("model_not_found", "ModelNotFound", "InvalidEndpointOrModel.NotFound") ->
                "服务商找不到当前生图模型，或此 Key 无权调用。请核对该平台的模型 ID 和权限。"
            status in 400..599 && code in setOf("no_available_channel", "channel_not_found") ->
                "服务商当前没有可用的生图渠道。请在该平台确认这个模型的生图渠道。"
            status == 404 && (code in setOf("endpoint_not_found", "route_not_found", "unknown_request_url") ||
                message.startsWith("Invalid URL (", ignoreCase = true) || body.trim() == "404 page not found") ->
                "服务商返回生图路径不存在。请核对该平台支持的生图 API 路径。"
            status == 401 && (code == "invalid_api_key" || message.startsWith("Invalid token", ignoreCase = true) ||
                message.startsWith("无效的令牌")) ->
                "服务商提示 API 令牌无效。请在生图设置里保存该平台签发的有效 API Key。"
            status == 404 -> "服务商未标明是生图路径找不到，还是该模型在这条生图接口上不可用。请核对该平台的生图接口和模型权限。"
            status == 400 || status == 422 -> "请核对接口地址和生图模型。"
            status == 401 || status == 403 -> "请核对生图服务的 Key 和模型权限。"
            status == 402 -> "请检查生图服务的账户余额。"
            status == 429 -> "请检查生图服务的额度或稍后再试。"
            else -> "可以稍后再发一次生图请求。"
        }
        return ToolFailure("生图接口返回 HTTP $status。$reason", "生图请求失败（$status）")
    }

    sealed interface Payload {
        data class Inline(val bytes: ByteArray) : Payload
        data class Remote(val url: HttpUrl) : Payload
    }

    fun body(config: ImageGenerationSettings, prompt: String): JsonObject = buildJsonObject {
        require(prompt.isNotBlank() && prompt.length <= MAX_PROMPT)
        put("model", config.model.trim())
        put("prompt", prompt)
        when (config.service) {
            ImageService.OpenAI -> {
                put("size", "1024x1024")
                put("n", 1)
            }
            ImageService.SiliconFlow -> put("image_size", "1024x1024")
            ImageService.Volcengine -> {
                put("size", "2048x2048")
                put("response_format", "url")
            }
        }
    }

    fun payload(raw: String): Payload {
        val root = Json.parseToJsonElement(raw) as? JsonObject ?: throw IllegalArgumentException()
        val row = listOf("data", "images").firstNotNullOfOrNull { key ->
            (root[key] as? JsonArray)?.firstOrNull() as? JsonObject
        } ?: throw IllegalArgumentException()
        fun text(key: String) = (row[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
        val encoded = text("b64_json")?.takeIf(String::isNotBlank)
        if (encoded != null) {
            require(encoded.length <= ((ImageGenerator.MAX_BYTES + 2) / 3 * 4))
            return Payload.Inline(Base64.getDecoder().decode(encoded).also { require(it.size in 1..ImageGenerator.MAX_BYTES) })
        }
        return Payload.Remote(requireNotNull(text("url")?.let(::publicUrl)))
    }

    private fun publicUrl(raw: String): HttpUrl? = raw.takeIf { it.length <= 4_096 }
        ?.toHttpUrlOrNull()?.takeIf { url ->
            url.isHttps && url.port == 443 && url.username.isEmpty() && url.password.isEmpty() && url.fragment == null &&
                '.' in url.host && ':' !in url.host && !url.host.all { it.isDigit() || it == '.' }
        }

    fun publicAddress(address: InetAddress): Boolean {
        if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isLinkLocalAddress ||
            address.isSiteLocalAddress || address.isMulticastAddress) return false
        val bytes = address.address
        val first = bytes[0].toInt() and 255
        val second = bytes[1].toInt() and 255
        if (bytes.size == 16) return first in 32..63 && !(first == 32 && second == 2)
        return first in 1..223 && !(first == 100 && second in 64..127) &&
            !(first == 198 && second in 18..19) && !(first == 192 && second == 0)
    }

    fun mime(bytes: ByteArray): String = when {
        bytes.size >= 8 && bytes.copyOfRange(0, 8).contentEquals(byteArrayOf(-119, 80, 78, 71, 13, 10, 26, 10)) -> "image/png"
        bytes.size >= 3 && bytes[0] == (-1).toByte() && bytes[1] == (-40).toByte() && bytes[2] == (-1).toByte() -> "image/jpeg"
        bytes.size >= 12 && bytes.decodeToString(0, 4) == "RIFF" && bytes.decodeToString(8, 12) == "WEBP" -> "image/webp"
        else -> throw IllegalArgumentException()
    }
}

/** Tracks the first tool result across the model's follow-up calls for one private reply. */
internal class ImageGenerationTurn(val requested: Boolean) {
    private var firstResult: String? = null
    fun complete(result: String) {
        firstResult = result
    }

    fun rejection(offered: AppSettings, current: AppSettings, hasRoom: Boolean): ToolOutcome? {
        firstResult?.let {
            return ToolOutcome("本轮已经处理过画图请求，未再次提交。请根据第一次的结果回应。\n$it", "画图 · 未重复提交")
        }
        return when {
            ToolGroup.GenerateImage !in current.tools ->
                ToolOutcome("AI 生图开关已关闭。请在设置里开启后，发一条新的画图请求。", "画图没成：生图已关闭")
            current.imageGeneration != offered.imageGeneration ->
                ToolOutcome("回复期间生图配置已更新。请发一条新的画图请求，使用刚保存的配置。", "画图没成：配置已变更")
            !requested ->
                ToolOutcome("这条消息没有明确要求画图。请发一条新的画图请求。", "画图没成：缺少画图请求")
            ToolGroup.GenerateImage !in offered.tools ->
                ToolOutcome("当前回复未启用生图工具。请发一条新的画图请求。", "画图没成：本轮工具不可用")
            !hasRoom ->
                ToolOutcome("本轮图片已到上限。请发一条新的画图请求。", "画图没成：已达图片上限")
            else -> null
        }
    }
}

internal object ImageGenerationIntent {
    private val requestCn = Regex("^(?:我想让你|我想请你|我想要你|可不可以|能不能|麻烦你|请你|可以|现在|帮我|给我|替我|那|好|嗯|请|你|能|再|先|，|,|\\s){0,8}" +
        "(?:画(?:出|一张|一幅|一只|一个|一版|一下|张|幅|个|点)|(?:生成|做|制作|生)(?:一|1)?(?:张|幅|个)?[^。！？!?]{0,100}(?:图|画|插画|海报|头像|壁纸|封面))")
    private val requestEn = Regex("^(?:(?:please|can you|could you|would you)\\s+){0,2}(?:draw|paint)\\s+\\S|" +
        "^(?:(?:please|can you|could you|would you)\\s+){0,2}(?:generate|create|make)\\b.{0,80}\\b(?:image|illustration|picture|poster|wallpaper|avatar)\\b")

    fun requested(message: MessageEntity?): Boolean {
        val m = message?.takeIf { it.role == "user" && it.call == null && it.letterId == null && it.feedShare == null && it.note == null }
            ?: return false
        val text = m.content.trim().lowercase(Locale.ROOT)
        return text.length in 3..2_500 && !text.contains("```") &&
            (requestCn.containsMatchIn(text) || requestEn.containsMatchIn(text))
    }
}
