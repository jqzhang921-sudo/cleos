package com.cleo.cleos.ai

import com.cleo.cleos.data.ThoughtSource
import com.cleo.cleos.data.addressOf
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow

internal object AnswerExplanation {
    private const val OPEN = "<cleos_explanation>"
    private const val CLOSE = "</cleos_explanation>"
    private const val MAX_PREFIX = 2048

    fun modelKey(baseUrl: String, model: String): String? {
        val name = model.trim()
        if (baseUrl.isBlank() || name.isEmpty()) return null
        val address = addressOf(baseUrl)
        return "${address.length}:$address$name"
    }

    fun request(messages: List<ApiMessage>): List<ApiMessage> {
        val instruction = """
            If useful, start your visible reply with $OPEN, a brief public explanation of the answer's key reasons, evidence or assumptions, then $CLOSE. Use the reply language. Do not provide private reasoning or invent tool use.
            After the closing tag, write your normal reply. If sending the reply via send_message, put only the explanation block in plain output and send the reply through the tool as usual. Skip the explanation on tool steps that do not deliver a reply to the user.
        """.trimIndent()
        val index = messages.indexOfFirst { it.role == "system" || it.role == "developer" }
        if (index < 0) return listOf(ApiMessage("system", instruction)) + messages
        return messages.toMutableList().apply {
            val system = this[index]
            this[index] = system.copy(content = system.content + "\n\n" + instruction)
        }
    }

    fun extract(events: Flow<ChatEvent>): Flow<ChatEvent> = flow {
        val pending = StringBuilder()
        var decided = false
        var skipSeparator = false

        fun flush(): ChatEvent.Delta? {
            decided = true
            val text = pending.toString()
            pending.clear()
            return text.takeIf(String::isNotEmpty)?.let { ChatEvent.Delta(it) }
        }

        events.catch {
            flush()?.let { prefix -> emit(prefix) }
            throw it
        }.collect { event ->
            when {
                event is ChatEvent.ToolCalls -> {
                    flush()?.let { emit(it) }
                    emit(event)
                }
                event !is ChatEvent.Delta -> emit(event)
                decided -> {
                    val text = if (skipSeparator) event.text.trimStart() else event.text
                    if (text.isNotEmpty()) {
                        skipSeparator = false
                        emit(ChatEvent.Delta(text))
                    }
                }
                else -> {
                    val previousLength = pending.length
                    pending.append(event.text)
                    val start = pending.indexOfFirst { !it.isWhitespace() }
                    val prefix = if (start < 0) "" else pending.substring(start, minOf(start + OPEN.length, pending.length))
                    when {
                        !OPEN.startsWith(prefix) -> flush()?.let { emit(it) }
                        prefix == OPEN -> {
                            val bodyStart = start + OPEN.length
                            val end = pending.indexOf(CLOSE, maxOf(bodyStart, previousLength - CLOSE.length + 1))
                            if (end in bodyStart..MAX_PREFIX) {
                                val explanation = pending.substring(bodyStart, end).trim()
                                val answer = pending.substring(end + CLOSE.length).trimStart()
                                pending.clear()
                                decided = true
                                skipSeparator = answer.isEmpty()
                                if (explanation.isNotEmpty()) {
                                    emit(ChatEvent.Reasoning(explanation, sendBack = false, source = ThoughtSource.AnswerExplanation))
                                }
                                if (answer.isNotEmpty()) emit(ChatEvent.Delta(answer))
                            } else if (pending.length > MAX_PREFIX + CLOSE.length) flush()?.let { emit(it) }
                        }
                        pending.length > MAX_PREFIX -> flush()?.let { emit(it) }
                    }
                }
            }
        }
        flush()?.let { emit(it) }
    }
}
