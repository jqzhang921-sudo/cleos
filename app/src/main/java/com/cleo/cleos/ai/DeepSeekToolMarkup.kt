package com.cleo.cleos.ai

/**
 * Drops DSML blocks that the server accidentally put in assistant text. Only the API's
 * structured tool calls may execute. Keep at most a partial tag between streaming chunks.
 */
internal class DeepSeekToolMarkup {
    private var pending = ""
    private var closeTags: List<String>? = null
    var detected = false
        private set

    fun feed(chunk: String): String {
        val text = pending + chunk
        val comparable = text.replace('｜', '|')
        val output = StringBuilder()
        pending = ""
        var cursor = 0
        while (cursor < text.length) {
            val start = text.indexOf('<', cursor)
            val closers = closeTags
            if (closers == null) output.append(text, cursor, if (start == -1) text.length else start)
            if (start == -1) break

            val candidates = closers ?: OPEN_TAGS.keys
            val tag = candidates.firstOrNull { comparable.startsWith(it, start) }
            if (tag != null) {
                if (closers == null) detected = true
                closeTags = OPEN_TAGS[tag]
                cursor = start + tag.length
                continue
            }

            val remaining = text.length - start
            if (candidates.any { it.length > remaining && it.regionMatches(0, comparable, start, remaining) }) {
                pending = text.substring(start)
                break
            }
            if (closers == null) output.append('<')
            cursor = start + 1
        }
        return output.toString()
    }

    fun finish(): String {
        val tail = pending
        pending = ""
        // Even a truncated opening tag is identifiable once the DSML marker is complete.
        if (closeTags == null && MARKERS.any { tail.replace('｜', '|').startsWith("<$it") }) {
            detected = true
            return ""
        }
        return if (closeTags == null) tail else ""
    }

    private companion object {
        val MARKERS = listOf("|DSML|", "||DSML||")
        val OPEN_TAGS = buildMap {
            for (name in listOf("function_calls", "tool_calls", "calls")) {
                val tags = MARKERS.flatMap { listOf("$it$name>", "$it $name>") }
                val closers = tags.map { "</$it" }
                tags.forEach { put("<$it", closers) }
            }
        }
    }
}
