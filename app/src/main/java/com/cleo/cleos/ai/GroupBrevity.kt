package com.cleo.cleos.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.transformWhile

/** Stop collecting at a sentence boundary only for explicit short-reply preferences. */
internal object GroupBrevity {
    private val brief = Regex("用短句|只说短句|说短句|简短回复|回复简短|回复要简短|简短回答|长话短说|简短一点|简短点|一句话回答|只说一句|说话简短|少说点|不要长篇")
    private val full = Regex("详细|展开|完整|长文|长篇小说|代码|清单|逐条|步骤|长信|解释一下|不要简短|别用短句|不要用短句|不用短句")
    fun requested(persona: String, query: String): Boolean =
        !full.containsMatchIn(query) && (brief.containsMatchIn(query) ||
            (brief.containsMatchIn(persona) && !Regex("别用短句|不要用短句|不用短句|不要简短").containsMatchIn(persona)))

    fun limit(source: Flow<ChatEvent>): Flow<ChatEvent> {
        var length = 0
        var sentences = 0
        var inEnding = false
        return source.transformWhile { event ->
            if (event is ChatEvent.Delta) {
                for ((index, ch) in event.text.withIndex()) {
                    length++
                    val ending = ch in "。！？!?\n"
                    if (ending && !inEnding) sentences++
                    inEnding = ending
                    if ((ending && (sentences >= 2 || length >= 60)) ||
                        (length >= 100 && ch in "，、；, ")) {
                        var end = index + 1
                        while (end < event.text.length && event.text[end] in "。！？!?”’」』）") end++
                        emit(ChatEvent.Delta(event.text.substring(0, end).trimEnd('，', '、', '；', ',', ' ')))
                        return@transformWhile false
                    }
                }
            }
            emit(event)
            true
        }
    }
}
