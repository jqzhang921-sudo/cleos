package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

@Serializable
data class MemoryEmbeddingSettings(
    val enabled: Boolean = false,
    val baseUrl: String = "https://api.openai.com/v1",
    val model: String = "text-embedding-3-small",
) {
    fun endpoint(): HttpUrl? {
        val url = baseUrl.trim().trimEnd('/').toHttpUrlOrNull() ?: return null
        if (!url.isHttps || url.username.isNotEmpty() || url.password.isNotEmpty() || url.query != null || url.fragment != null) return null
        if (model.trim().length !in 1..180 || model.any(Char::isISOControl)) return null
        return if (url.encodedPath.endsWith("/embeddings")) url else url.newBuilder().addPathSegment("embeddings").build()
    }

    fun secretName(): String? = endpoint()?.let { "memory-embedding:$it" }

    fun encode(): String = Json.encodeToString(this)

    companion object {
        fun decode(raw: String?): MemoryEmbeddingSettings =
            raw?.let { runCatching { Json.decodeFromString<MemoryEmbeddingSettings>(it) }.getOrNull() }
                ?: MemoryEmbeddingSettings()
    }
}
