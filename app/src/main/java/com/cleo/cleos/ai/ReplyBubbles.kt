package com.cleo.cleos.ai

import com.cleo.cleos.data.MessageStyle
import com.cleo.cleos.data.db.MessageEntity

/** Local fallback for a single completed chat reply. Only split at clear prose boundaries. */
internal object ReplyBubbles {
    private const val MAX_LENGTH = 480
    private const val MAX_BUBBLES = 4
    private val quoted = Regex("""```[\s\S]*?(?:```|$)|`[^`\n]*`|“[^”]*”|「[^」]*」|『[^』]*』|‘[^’]*’|"[^"]*"|(?m)^\s*>.*$""")
    private const val REQUEST_PREFIX = """(?:^|[，,。.!！?？：:\n])\s*(?:(?:这一次|这次|这一轮|这轮|本轮|本次|麻烦你|麻烦|请你|请|你|就|直接|能不能|可以|能|帮我)\s*+){0,8}"""
    private val wholeRequest = Regex(REQUEST_PREFIX + """(?:完整(?:地)?(?:说|发|回复)|(?:别|不要|不用|不必|不)(?:再)?\s*(?:分条|分开|分成\S{0,3}条|拆开|拆成\S{0,3}条)|(?:用|合成|只发|发成|放在|给我)?一(?:整)?条(?:消息)?(?:发|说|回复|写)|(?:只发|只回|只说|发|回|合成)一(?:整)?条(?:消息)?|一(?:整)?条(?:消息)?(?:就好|就行|就够)|(?:一次|一口气|一条)说完)""")
    private val splitRequest = Regex(REQUEST_PREFIX + """(?:分条(?:发|说|回复)?|分开(?:发|说|回复)|分成(?:几|多|[两三四二2-4])条(?:消息)?|一条一条(?:发|说))""")
    private val longFormRequest = Regex(REQUEST_PREFIX + """(?:写|给我写|生成|起草)(?:一篇|一封|一首|一段)(?:[^\n，。！？]{0,15})(?:信|诗|文章|报告|故事|散文|代码|作文|演讲稿|长文)""")
    private val paragraphBreak = Regex("""\r?\n[ \t]*\r?\n(?:[ \t]*\r?\n)*""")
    private val structured = Regex("""(?im)^\s*(?:[#>*+-]\s|#{1,6}(?=\S)|(?:\d+|[一二三四五六七八九十]+)[.)、．）]\s*|[（(](?:\d+|[一二三四五六七八九十]+)[)）]\s*|[-=*]{3,}\s*$|\|)|["“”「」『』《》]|https?://|www\.|\[[^\]\n]+\]|[<>]|~~~|[$\\]|(?<!\w)-{3,}""")
    private val continuation = Regex("""^(?:因为|所以|因此|但是|不过|而且|否则|除非|如果|若是|只要|首先|其次|最后|也就是说|换句话说|总之|综上|接着|然后|例如|比如|譬如|(?:because|so|but|however|therefore|for example|then|finally)\b)""", RegexOption.IGNORE_CASE)
    private val newThought = Regex("""^(?:对了|话说|顺带|顺便|另外|还有件事|那你|那我们|你呢|你想|你觉得|你要不要|要不要|我们要不要|(?:by the way|also|what about you|do you want|would you like|how about)\b)""", RegexOption.IGNORE_CASE)
    private val nextQuestion = Regex("""^[^。！？.!?\n]{5,90}[？?]""")
    private val sentenceEnd = Regex("""[。！？!?]+(?=\s*[\p{L}\p{N}])|[.!?]+(?=\s+[\p{L}])""")
    private val meaningful = Regex("""[\p{L}\p{N}]""")

    fun applies(style: MessageStyle, message: MessageEntity?): Boolean =
        message?.role == "user" && message.audio == null && message.call == null && message.note == null && message.error == null &&
            message.letterId == null && !message.letterRequested && enabled(style, message.content)

    fun enabled(style: MessageStyle, request: String): Boolean {
        val direct = quoted.replace(request, "")
        if (wholeRequest.containsMatchIn(direct) || longFormRequest.containsMatchIn(direct)) return false
        return style == MessageStyle.Separate || splitRequest.containsMatchIn(direct)
    }

    fun split(body: String): List<String> {
        if (body.length !in 26..MAX_LENGTH || body.any { it == '`' || it == '：' || it == '*' } ||
            structured.containsMatchIn(body)) return listOf(body)
        val paragraphs = body.trim().split(paragraphBreak)
        if (paragraphs.any { it.contains('\n') }) return listOf(body)
        val pieces = if (paragraphs.size > 1) paragraphs.map(String::trim) else splitSentences(body)
        if (pieces.size !in 2..MAX_BUBBLES || pieces.any { meaningful.findAll(it).take(5).count() < 5 } ||
            pieces.drop(1).any { continuation.containsMatchIn(it) }) return listOf(body)
        return pieces
    }

    fun splitRow(row: MessageEntity): List<MessageEntity> {
        val parts = split(row.content)
        if (parts.size == 1) return listOf(row)
        return parts.mapIndexed { index, part ->
            row.copy(content = part, thought = row.thought.takeIf { index == 0 },
                reasoning = row.reasoning.takeIf { index == 0 },
                usage = row.usage.takeIf { index == parts.lastIndex },
                webSources = row.webSources.takeIf { index == parts.lastIndex })
        }
    }

    private fun splitSentences(body: String): List<String> {
        val pieces = mutableListOf<String>()
        var start = 0
        for (end in sentenceEnd.findAll(body)) {
            val next = end.range.last + 1
            val part = body.substring(start, next).trim()
            val rest = body.substring(next).trimStart()
            if (part.length < 12 || !(newThought.containsMatchIn(rest) || nextQuestion.containsMatchIn(rest))) continue
            pieces += part
            start = next
        }
        pieces += body.substring(start).trim()
        return pieces
    }
}
