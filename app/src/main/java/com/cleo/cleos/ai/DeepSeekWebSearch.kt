package com.cleo.cleos.ai

import com.cleo.cleos.data.WebSource
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

internal object DeepSeekWebSearch {
    const val MODEL = "deepseek-flash"
    const val TOOL = "deepseek_web_search"

    fun available(baseUrl: String, model: String): Boolean {
        val url = baseUrl.trim().toHttpUrlOrNull() ?: return false
        return url.isHttps && url.host == "api.deepseek.com" && url.port == 443 &&
            url.username.isEmpty() && url.password.isEmpty() && url.query == null && url.fragment == null &&
            url.encodedPath.trimEnd('/').removeSuffix("/chat/completions") in setOf("", "/v1") &&
            model.trim() in setOf(MODEL, "deepseek-v4-flash", "deepseek-v4-flash-vision-exp")
    }

    fun sources(annotations: List<JsonElement>): List<WebSource> =
        annotations.mapNotNull { element ->
            val annotation = element as? JsonObject ?: return@mapNotNull null
            if (annotation.text("type") != "url_citation") return@mapNotNull null
            val citation = annotation["url_citation"] as? JsonObject ?: return@mapNotNull null
            val url = citation.text("url")?.toHttpUrlOrNull() ?: return@mapNotNull null
            if (url.username.isNotEmpty() || url.password.isNotEmpty()) return@mapNotNull null
            WebSource(url.toString(), citation.text("title").orEmpty().trim().ifEmpty { url.host }.take(200))
        }.distinctBy(WebSource::url).take(20)

    private fun JsonObject.text(key: String) = (get(key) as? JsonPrimitive)?.contentOrNull
}

internal fun ApiEndpoint.withWebSearch(enabled: Boolean): ApiEndpoint =
    if (enabled && DeepSeekWebSearch.available(baseUrl, model))
        copy(model = DeepSeekWebSearch.MODEL, deepSeekWebSearch = true)
    else this

data class DeepSeekSearchResult(
    val sources: List<WebSource>,
    val serverCalls: JsonArray?,
    val finalReasoning: String,
)
