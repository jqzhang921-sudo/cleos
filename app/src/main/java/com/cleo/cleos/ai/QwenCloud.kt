package com.cleo.cleos.ai

import kotlinx.serialization.json.*
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File

/** QwenCloud's recorded speech APIs share the chat key, with a different wire format per model family. */
internal object QwenCloud {
    const val SINGAPORE = "https://ap-southeast-1.maas.qwencloudapi.com/compatible-mode/v1"
    const val BEIJING = "https://cn-beijing.maas.qwencloudapi.com/compatible-mode/v1"
    const val ASR = "qwen3-asr-flash"
    const val AUDIO_ASR = "qwen-audio-3.1-asr-flash"
    const val EARLIER_AUDIO_ASR = "qwen-audio-3.0-asr-flash"
    const val TTS = "qwen3-tts-flash"
    const val AUDIO_TTS = "qwen-audio-3.1-tts-flash"
    const val AUDIO_TTS_PLUS = "qwen-audio-3.1-tts-plus"
    const val DEFAULT_VOICE = "Cherry"
    const val AUDIO_DEFAULT_VOICE = "longanhuan_v3.1"

    private val speechRegions = setOf("ap-southeast-1.maas.qwencloudapi.com", "cn-beijing.maas.qwencloudapi.com")
    private const val US = "us-east-1.maas.qwencloudapi.com"
    private const val MULTIMODAL_PATH = "/api/v1/services/aigc/multimodal-generation/generation"
    private const val AUDIO_TTS_PATH = "/api/v1/services/audio/tts/SpeechSynthesizer"
    private val json = "application/json".toMediaType()

    fun chatBase(base: String): HttpUrl? = base.trim().toHttpUrlOrNull()?.takeIf {
        it.isHttps && it.port == 443 && it.username.isEmpty() && it.password.isEmpty() &&
            it.query == null && it.fragment == null && (it.host in speechRegions || it.host == US) &&
            it.encodedPath.trimEnd('/').removeSuffix("/chat/completions") == "/compatible-mode/v1"
    }

    fun realtimeHost(base: String): String? = chatBase(base)?.host?.takeIf { it in speechRegions }

    fun supportsAsr(base: HttpUrl, model: String): Boolean = when (model) {
        ASR -> true
        AUDIO_ASR, EARLIER_AUDIO_ASR -> base.host in speechRegions
        else -> false
    }

    fun supportsTts(base: HttpUrl, model: String): Boolean =
        base.host in speechRegions && model in setOf(TTS, AUDIO_TTS, AUDIO_TTS_PLUS)

    private fun HttpUrl.at(path: String): HttpUrl = newBuilder().encodedPath(path).build()

    fun asrRequest(base: HttpUrl, key: String, model: String, file: File): Request {
        val audio = NativeModel.Qwen.audio(file.readBytes())
        val messages = buildJsonArray {
            addJsonObject {
                put("role", "user")
                putJsonArray("content") {
                    addJsonObject {
                        put("type", "input_audio")
                        putJsonObject("input_audio") { put("data", audio) }
                    }
                }
            }
        }
        val body = buildJsonObject {
            put("model", model)
            if (model == ASR) {
                put("messages", messages)
                put("stream", false)
            } else {
                putJsonObject("input") { put("messages", messages) }
                putJsonObject("parameters") {
                    put("format", "wav")
                    put("sample_rate", Voice.RATE.toString())
                }
            }
        }
        val path = if (model == ASR) "/compatible-mode/v1/chat/completions" else MULTIMODAL_PATH
        return request(base.at(path), key, body)
    }

    fun asrText(body: String, model: String): String? = runCatching {
        val root = Json.parseToJsonElement(body).jsonObject
        val text = if (model == ASR) {
            root["choices"]?.jsonArray?.firstOrNull()?.jsonObject?.get("message")?.jsonObject?.get("content")
        } else {
            root["output"]?.jsonObject?.get("text")
        }
        (text as? JsonPrimitive)?.takeIf { it.isString }?.content
    }.getOrNull()

    fun ttsRequest(base: HttpUrl, key: String, model: String, voice: String, words: String): Request {
        val audioTts = model != TTS
        val body = buildJsonObject {
            put("model", model)
            putJsonObject("input") {
                put("text", words)
                put("voice", voice)
                if (audioTts) {
                    put("format", "wav")
                    put("sample_rate", 24_000)
                }
            }
        }
        return request(base.at(if (audioTts) AUDIO_TTS_PATH else MULTIMODAL_PATH), key, body)
    }

    fun ttsAudioUrl(body: String): HttpUrl? = runCatching {
        val url = Json.parseToJsonElement(body).jsonObject["output"]?.jsonObject
            ?.get("audio")?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull?.toHttpUrlOrNull()
        url?.takeIf { it.username.isEmpty() && it.password.isEmpty() && it.port in listOf(80, 443) }
            ?.newBuilder()?.scheme("https")?.port(443)?.build()
    }.getOrNull()

    private fun request(url: HttpUrl, key: String, body: JsonObject): Request = Request.Builder()
        .url(url)
        .header("Authorization", "Bearer $key")
        .post(body.toString().toRequestBody(json))
        .build()
}
