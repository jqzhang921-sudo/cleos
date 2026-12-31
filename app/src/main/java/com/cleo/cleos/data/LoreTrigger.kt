package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

@Serializable
enum class LoreCondition(val label: String) {
    ANY("包含任意辅助词"),
    ALL("包含全部辅助词"),
    NONE("排除任意辅助词"),
    NOT_ALL("排除辅助词全部出现"),
}

@Serializable
data class LoreTrigger(
    val constant: Boolean = false,
    val secondary: List<String> = emptyList(),
    val condition: LoreCondition? = null,
    val caseSensitive: Boolean = false,
    val wholeWords: Boolean = false,
    val priority: Int = 0,
    val literalKeys: Boolean = true,
) {
    fun encode(): String = Json.encodeToString(this)

    companion object {
        val DEFAULT = LoreTrigger()
        fun decode(raw: String?): LoreTrigger = raw?.takeIf { it.length <= 16_000 }?.let {
            runCatching { Json.decodeFromString<LoreTrigger>(it) }.getOrNull()
        } ?: DEFAULT
    }
}
