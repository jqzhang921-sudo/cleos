package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.SecretStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import java.io.File
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

/** A service that turns voice into text, as the settings screen offers it. */
data class VoicePreset(val name: String, val baseUrl: String, val model: String)

/** Voice messages: the recording's format, and what a transcription service answers. */
object Voice {
    val presets = listOf(
        VoicePreset("硅基流动", "https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"),
        VoicePreset("智谱", "https://open.bigmodel.cn/api/paas/v4", "glm-asr-2512"),
        VoicePreset("OpenAI", "https://api.openai.com/v1", "whisper-1"),
        VoicePreset("Mossland", "https://api.mosi.cn/v1", "moss-transcribe-1.0"),
        VoicePreset("DeepSeek", Speech.DEEPSEEK_BASE, ""),
        VoicePreset("千问 · 新加坡", QwenCloud.SINGAPORE, QwenCloud.ASR),
        VoicePreset("千问 · 北京", QwenCloud.BEIJING, QwenCloud.ASR),
    )

    /** 16 kHz mono 16-bit: what speech models are trained on, and small enough to send. */
    const val RATE = 16_000

    /** A recording stops by itself here; a minute is a long voice message already. */
    const val MAX_MS = 60_000L

    /** Shorter than this was a tap, not something said. */
    const val MIN_MS = 800L

    private val json = Json { ignoreUnknownKeys = true }

    fun usesDeepSeek(baseUrl: String): Boolean =
        when (baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")) {
            Speech.DEEPSEEK_BASE, "${Speech.DEEPSEEK_BASE}/v1", "${Speech.DEEPSEEK_BASE}/v1/tools/asr" -> true
            else -> false
        }

    fun ready(s: AppSettings): Boolean =
        s.voiceBaseUrl.isNotBlank() && (usesDeepSeek(s.voiceBaseUrl) || s.voiceModel.isNotBlank())

    /** The transcription endpoint for a service's address, given down to /v1 or to the chat URL. */
    fun url(baseUrl: String): String {
        if (usesDeepSeek(baseUrl)) return "${Speech.DEEPSEEK_BASE}/v1/tools/asr"
        return baseUrl.trim().trimEnd('/').removeSuffix("/chat/completions")
            .let { if (it.endsWith("/audio/transcriptions")) it else "$it/audio/transcriptions" }
    }

    internal fun request(to: ApiEndpoint, file: File): Request {
        val model = to.model.trim()
        val qwen = QwenCloud.chatBase(to.baseUrl)
        if (qwen != null) {
            if (!QwenCloud.supportsAsr(qwen, model)) {
                throw ChatException("这个地域或模型不支持录音转文字。请在「发语音」里选千问转写模型。")
            }
            return QwenCloud.asrRequest(qwen, to.apiKey, model, file)
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            if (!usesDeepSeek(to.baseUrl)) addFormDataPart("model", model)
            addFormDataPart("file", file.name, file.asRequestBody("audio/wav".toMediaType()))
        }.build()
        return Request.Builder().url(url(to.baseUrl))
            .header("Authorization", "Bearer ${to.apiKey}")
            .post(body)
            .build()
    }

    /** The text in a transcription answer, `{"text": …}`; null when the answer isn't one. */
    fun text(body: String): String? =
        runCatching {
            val root = json.parseToJsonElement(body) as? JsonObject ?: return null
            if (root["error"] != null && root["error"] !is kotlinx.serialization.json.JsonNull) return null
            fun transcript(obj: JsonObject?) = (obj?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
            transcript(root) ?: transcript(root["data"] as? JsonObject) ?: transcript(root["result"] as? JsonObject)
        }.getOrNull()

    /** The 44-byte header of a WAV file holding [dataBytes] of 16-bit PCM at [rate], mono unless [channels] says. */
    fun wavHeader(dataBytes: Int, rate: Int = RATE, channels: Int = 1): ByteArray =
        ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray())
            putInt(36 + dataBytes)
            put("WAVE".toByteArray())
            put("fmt ".toByteArray())
            putInt(16)
            putShort(1) // PCM
            putShort(channels.toShort())
            putInt(rate)
            putInt(rate * 2 * channels) // bytes a second
            putShort((2 * channels).toShort()) // bytes a frame
            putShort(16) // bits a sample
            put("data".toByteArray())
            putInt(dataBytes)
        }.array()

    /** [ms] of silence as a WAV file: what the settings screen sends to try a service. */
    fun silence(ms: Int = 1000): ByteArray {
        val bytes = RATE * 2 * ms / 1000
        return wavHeader(bytes) + ByteArray(bytes)
    }

    /** How a voice bubble shows its length: 7″, 1′05″. */
    fun duration(ms: Long): String {
        val s = ((ms + 500) / 1000).coerceAtLeast(1)
        return if (s < 60) "$s″" else "${s / 60}′%02d″".format(s % 60)
    }
}

/**
 * Voice to text over /audio/transcriptions or a provider's own ASR API.
 * The key is the one filed for the
 * address, the same way chat keys are: a service used for chat too needs no second key.
 */
class Transcriber(http: OkHttpClient, private val secrets: SecretStore) {
    private val http = http.newBuilder().readTimeout(60, TimeUnit.SECONDS).build()

    /** Given up at once when the caller is cancelled (fetch): a call hung up mid-transcription ends then. */
    suspend fun transcribe(baseUrl: String, model: String, file: File): String = withContext(Dispatchers.IO) {
        if (!file.isFile || file.length() <= 44L) throw ChatException("录音文件缺失或不完整，请重新录制。")
        val key = secrets.key(baseUrl)?.takeIf { it.isNotBlank() }
            ?: throw ChatException("语音转文字的服务还没有填 Key，去设置「发语音」里填上。")
        // The same second try the chat makes, for the same reason: an address copied off a
        // relay's front page can be missing the version segment its API hangs off, and it is
        // the same address the chat is set to (see atRightAddress). The key stays the one
        // filed for the address as typed — that is where it is filed.
        val endpoint = ApiEndpoint(baseUrl, key, model)
        if (Voice.usesDeepSeek(baseUrl) || QwenCloud.chatBase(baseUrl) != null) sendVoiceTo(endpoint, file)
        else atRightAddress(endpoint) { to -> sendVoiceTo(to, file) }
    }

    private suspend fun sendVoiceTo(to: ApiEndpoint, file: File): String {
        return try {
            val request = Voice.request(to, file)
            http.fetch(request) { response ->
                val text = response.body.string()
                if (!response.isSuccessful) {
                    throw ChatException(describe(response.code, text), response.code, wrongEndpoint = noSuchPath(response.code))
                }
                // A page where a transcription should be: the address, not the recording.
                if (QwenCloud.chatBase(to.baseUrl) != null) {
                    QwenCloud.asrText(text, to.model.trim())
                        ?: throw ChatException("千问未返回有效的转写结果，请检查模型或录音后重试。")
                } else {
                    Voice.text(text) ?: throw ChatException("服务回的不是转写结果：${text.take(80)}", wrongEndpoint = true)
                }
            }
        } catch (e: IllegalArgumentException) {
            throw ChatException("语音转文字地址或配置无效，请检查「发语音」设置。")
        } catch (e: IOException) {
            throw ChatException(
                when (e) {
                    is UnknownHostException -> "找不到服务器：检查地址，或者网络是不是断了"
                    is SocketTimeoutException -> "等太久没有回应"
                    else -> "网络出错：${e.message ?: e.javaClass.simpleName}"
                },
            ).apply { initCause(e) }
        }
    }

    private fun describe(code: Int, body: String): String {
        val hint = when (code) {
            401, 403 -> "Key 不对，或者已经失效了"
            402 -> "账户余额不足"
            404 -> "地址或模型名不对（404）"
            429 -> "请求太频繁，或者额度用完了"
            in 500..599 -> "服务那边出错了（$code）"
            else -> "请求失败（$code）"
        }
        val detail = body.trim().take(160)
        return if (detail.isEmpty()) hint else "$hint\n$detail"
    }
}
