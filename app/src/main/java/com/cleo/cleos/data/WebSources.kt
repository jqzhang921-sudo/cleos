package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
data class WebSource(val url: String, val title: String)

internal object WebSources {
    fun encode(sources: List<WebSource>): String? =
        sources.takeIf { it.isNotEmpty() }?.let { Json.encodeToString(it) }

    fun decode(raw: String?): List<WebSource> =
        raw?.let { runCatching { Json.decodeFromString<List<WebSource>>(it) }.getOrNull() }.orEmpty()
}
