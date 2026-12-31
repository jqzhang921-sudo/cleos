package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class ChatVisionSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "",
    val model: String = "",
) {
    fun address(): String? {
        val url = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
        if (url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
        return url.toString().trimEnd('/').removeSuffix("/chat/completions")
    }

    fun valid() = address() != null && model.trim().length in 1..180 && model.none(Char::isISOControl)
    fun secretName(): String? = address()?.let { "chat-vision:$it" }
    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(raw: String?): ChatVisionSettings = raw?.let {
            runCatching { Json.decodeFromString<ChatVisionSettings>(it) }.getOrNull()
        } ?: ChatVisionSettings()
    }
}
