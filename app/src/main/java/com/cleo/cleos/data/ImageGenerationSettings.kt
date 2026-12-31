package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
enum class ImageService(val label: String, val baseUrl: String, val model: String) {
    OpenAI("OpenAI 兼容", "https://api.openai.com/v1", "gpt-image-2.5-flare"),
    SiliconFlow("硅基流动", "https://api.siliconflow.cn/v1", "Kwai-Kolors/Kolors"),
    Volcengine("火山方舟 · 豆包", "https://ark.cn-beijing.volces.com/api/v3", "doubao-seedream-5-5-261028");

    fun preset() = ImageGenerationSettings(this, baseUrl, model)
}

@Serializable
data class ImageGenerationSettings(
    val service: ImageService = ImageService.OpenAI,
    val baseUrl: String = ImageService.OpenAI.baseUrl,
    val model: String = ImageService.OpenAI.model,
) {
    fun root(): HttpUrl? {
        val input = baseUrl.trim().trimEnd('/')
        val url = input.toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
        return if (url.encodedPath.endsWith("/images/generations"))
            input.removeSuffix("/images/generations").toHttpUrlOrNull()
        else url
    }

    fun endpoint(): HttpUrl? = root()?.toString()?.trimEnd('/')?.let { "$it/images/generations".toHttpUrlOrNull() }
    fun secretName(): String? = root()?.let { "image-generation:${service.name}:${it.toString().trimEnd('/')}" }
    fun valid() = root() != null && model.trim().length in 1..180 && model.none(Char::isISOControl)

    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(raw: String?): ImageGenerationSettings = raw?.let {
            runCatching { Json.decodeFromString<ImageGenerationSettings>(it) }.getOrNull()
        } ?: ImageGenerationSettings()
    }
}
