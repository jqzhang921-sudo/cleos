package com.cleo.cleos.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * The reply's displayed reasoning, provider summary, or public explanation. It is there
 * for the person to read: it never goes back to the model, nor into a recap.
 */
@Serializable
data class MessageThought(val text: String, val ms: Long, val source: ThoughtSource = ThoughtSource.Thinking)

@Serializable
enum class ThoughtSource { Thinking, ProviderSummary, AnswerExplanation }

object MessageThoughts {
    private val json = Json { ignoreUnknownKeys = true }

    fun encode(thought: MessageThought): String = json.encodeToString(thought)

    fun decode(raw: String?): MessageThought? =
        if (raw.isNullOrBlank()) null else runCatching { json.decodeFromString<MessageThought>(raw) }.getOrNull()
}
