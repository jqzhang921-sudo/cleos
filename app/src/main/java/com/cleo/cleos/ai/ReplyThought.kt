package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.MessageThought
import com.cleo.cleos.data.ThoughtSource
import kotlin.time.TimeSource

internal fun ApiEndpoint.forChatReply(settings: AppSettings, deepThinking: Boolean, explain: Boolean): ApiEndpoint {
    val key = AnswerExplanation.modelKey(baseUrl, model)
    val explanation = explain && key != null && key in settings.answerExplanationModels
    return copy(requestSummary = deepThinking || explanation, answerExplanation = explanation)
}

/** The display keeps one source per reply step. Provider-specific replay is accumulated separately. */
internal class ReplyThought(private val showThinking: Boolean, private val showExplanation: Boolean) {
    private val buffer = StringBuilder()
    private var startedAt: TimeSource.Monotonic.ValueTimeMark? = null
    var source: ThoughtSource = ThoughtSource.Thinking
        private set
    var ms: Long? = null
        private set

    val text get() = buffer.toString()

    fun receive(event: ChatEvent.Reasoning): Boolean {
        val visible = when (event.source) {
            ThoughtSource.Thinking -> showThinking
            ThoughtSource.ProviderSummary -> showThinking || showExplanation
            ThoughtSource.AnswerExplanation -> showExplanation
        }
        if (!visible || event.text.isEmpty()) return false
        if (event.source != source) {
            if (event.text.isBlank() || (buffer.isNotBlank() && event.source.priority < source.priority)) return false
            buffer.clear()
            startedAt = null
            ms = null
            source = event.source
        }
        if (startedAt == null && source == ThoughtSource.Thinking) startedAt = TimeSource.Monotonic.markNow()
        buffer.append(event.text)
        return true
    }

    fun finishTiming() {
        if (ms == null) ms = startedAt?.elapsedNow()?.inWholeMilliseconds
    }

    fun snapshot(): MessageThought? = text.trim().takeIf(String::isNotEmpty)?.let {
        finishTiming()
        MessageThought(it, ms ?: 0L, source)
    }

    private val ThoughtSource.priority: Int
        get() = when (this) {
            ThoughtSource.AnswerExplanation -> 0
            ThoughtSource.Thinking -> 1
            ThoughtSource.ProviderSummary -> 2
        }
}
