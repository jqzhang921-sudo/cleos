package com.cleo.cleos.ai

/** Only complete, assistant documents are eligible for an opt-in preview. */
internal class Creation(val html: String) : Inspiration {
    companion object {
        const val marker = "【灵感·造物】"
        private val start = Regex("""^(?:<!doctype\s+html\s*>\s*)?<html(?:\s|>)""", RegexOption.IGNORE_CASE)

        // Recover a missing header only for complete, titled pages outside code fences.
        private val document = Regex("""(?im)^[ \t]*(?:<!doctype\s+html\s*>|<html(?=[\s>]))""")
        private val titleTag = Regex("""(?i)<title>\s*([^<>\r\n]{1,36})\s*</title>""")
        private val bodyTag = Regex("""(?i)<body(?:\s[^>]*)?>""")

        fun startIndex(text: String): Int {
            val explicit = text.indexOf(marker)
            if (explicit >= 0) return explicit
            if ('<' !in text || "```" in text || "~~~" in text) return -1
            return document.find(text)?.range?.first ?: -1
        }

        private fun standalone(text: String): Inspiration.Reply? {
            val offset = startIndex(text)
            if (offset < 0) return null
            if (text.take(offset).contains("<!doctype", ignoreCase = true)) return null
            val html = text.substring(offset).trim()
            val opening = start.find(html) ?: return null
            if (!html.endsWith("</html>", true) || html.indexOf("</html>", ignoreCase = true) != html.length - 7 ||
                html.indexOf("<html", opening.range.last + 1, true) >= 0) return null
            val body = bodyTag.find(html) ?: return null
            if (html.lastIndexOf("</body>", ignoreCase = true) <= body.range.last + 1) return null
            val title = titleTag.find(html.take(body.range.first))?.groupValues?.get(1)?.trim() ?: return null
            if (title.isBlank() || title.any { it.isISOControl() }) return null
            return Inspiration.Reply(text.take(offset).trimEnd(), title, Creation(html))
        }

        fun parse(text: String): Inspiration.Reply? {
            if (text.length > 32000) return null
            val at = text.indexOf(marker)
            if (at < 0) return standalone(text)
            if (at != text.lastIndexOf(marker)) return null
            val intro = text.take(at).trimEnd(' ', '\t')
            if (intro.isNotEmpty() && !intro.endsWith('\n')) return null
            val rest = text.drop(at + marker.length)
            val title = rest.substringBefore('\n').trim()
            if (title.length !in 1..36 || title.any { it.isISOControl() }) return null
            var body = rest.substringAfter('\n', "").trim()
            if (body.startsWith("```")) {
                if (body.substringBefore('\n').trim().lowercase() !in listOf("```html", "```") ||
                    !body.endsWith("```")) return null
                body = body.substringAfter('\n').dropLast(3).trim()
            }
            if (!start.containsMatchIn(body) || !body.endsWith("</html>", ignoreCase = true)) return null
            return Inspiration.Reply(intro.trimEnd(), title, Creation(body))
        }
    }
}
