package com.cleo.cleos.ai

import com.cleo.cleos.data.LoreCondition
import com.cleo.cleos.data.LoreKeys
import com.cleo.cleos.data.LoreTrigger
import com.cleo.cleos.data.StickerText
import com.cleo.cleos.data.db.LoreEntity
import com.cleo.cleos.data.db.MessageEntity
import java.text.Normalizer
import java.util.Locale

/** Deterministic local selection shared by prompt construction and the chat preview. */
internal object LoreActivation {
    const val DEPTH = 6
    const val BUDGET = 2_400
    private const val ENTRY_LIMIT = 1_000
    private const val SCAN_LIMIT = 3_000
    private val regexKey = Regex("^/.+/[a-z]*$", RegexOption.IGNORE_CASE)

    data class Match(val entry: LoreEntity, val keyword: String?, val secondary: List<String>, val newestIndex: Int)
    data class Included(val match: Match, val text: String)
    data class Result(val included: List<Included>, val overBudget: List<Match>) {
        fun forPrompt(): String? = included.takeIf { it.isNotEmpty() }?.joinToString(
            separator = "\n\n",
            prefix = "【本轮世界书】\n以下是当前对话的背景资料。按需要参考其中的事实与规则。\n\n",
        ) { it.text }
    }

    fun select(lore: List<LoreEntity>, history: List<MessageEntity>, location: String = "", budget: Int = BUDGET): Result {
        val messages = history.asReversed().asSequence()
            .filter { it.role in setOf("user", "assistant") && it.note == null && it.error == null &&
                it.call == null && it.letterId == null && it.feedShare == null && it.content.isNotBlank() }
            .map { StickerText.without(it.content) }
            .filter(String::isNotBlank)
        val scanned = (messages.take(DEPTH) + sequenceOf(location).filter(String::isNotBlank))
            .map { normalized(it.takeLast(SCAN_LIMIT)) }.toList()
        val folded = scanned.map { it.lowercase(Locale.ROOT) }
        val matches = lore.asSequence().filter { it.enabled && it.content.isNotBlank() }.mapNotNull { entry ->
            val rules = LoreTrigger.decode(entry.activation)
            val match = match(entry, rules, if (rules.caseSensitive) scanned else folded) ?: return@mapNotNull null
            match to rules
        }.sortedWith(compareByDescending<Pair<Match, LoreTrigger>> { it.second.constant }
            .thenByDescending { it.second.priority }
            .thenByDescending { it.first.entry.position }
            .thenBy { it.first.newestIndex }
            .thenBy { it.first.entry.id })
        val included = ArrayList<Included>()
        val omitted = ArrayList<Match>()
        var remaining = budget
        for ((match) in matches) {
            val e = match.entry
            val body = e.content.take(ENTRY_LIMIT).trimEnd().let {
                if (it.lastOrNull()?.isHighSurrogate() == true) it.dropLast(1) else it
            }
            val text = buildString {
                append("【#").append(e.id).append(' ').append(e.title).append("】\n").append(body)
                if (body.length < e.content.length && e.content.drop(body.length).isNotBlank()) append("…")
            }
            val cost = text.length + if (included.isEmpty()) 0 else 2
            if (cost > remaining) omitted += match
            else {
                included += Included(match, text)
                remaining -= cost
            }
        }
        return Result(included, omitted)
    }

    private fun match(entry: LoreEntity, rules: LoreTrigger, scanned: List<String>): Match? {
        if (rules.constant) return Match(entry, null, emptyList(), 0)
        if (!rules.literalKeys) return null
        fun index(key: String): Int {
            if (regexKey.matches(key)) return -1
            val literal = normalized(key.trim()).let { if (rules.caseSensitive) it else it.lowercase(Locale.ROOT) }
            return scanned.indexOfFirst { matches(it, literal, rules.wholeWords) }
        }
        val primary = LoreKeys.decode(entry.keys).mapNotNull { key ->
            index(key).takeIf { it >= 0 }?.let { key to it }
        }.minByOrNull { it.second } ?: return null
        val secondary = rules.secondary.filter { index(it) >= 0 }
        val allowed = if (rules.secondary.isEmpty()) true else when (rules.condition) {
            null -> true
            LoreCondition.ANY -> secondary.isNotEmpty()
            LoreCondition.ALL -> secondary.size == rules.secondary.size
            LoreCondition.NONE -> secondary.isEmpty()
            LoreCondition.NOT_ALL -> secondary.size != rules.secondary.size
        }
        return Match(entry, primary.first, secondary, primary.second).takeIf { allowed }
    }

    private fun normalized(value: String) = Normalizer.normalize(value, Normalizer.Form.NFKC)

    private fun matches(text: String, word: String, whole: Boolean): Boolean {
        if (word.isBlank()) return false
        if (!whole) return text.contains(word)
        fun Char?.wordPart() = this == '_' || this?.isLetterOrDigit() == true
        var from = 0
        while (true) {
            val start = text.indexOf(word, from)
            if (start < 0) return false
            if (!text.getOrNull(start - 1).wordPart() && !text.getOrNull(start + word.length).wordPart()) return true
            from = start + 1
        }
    }
}
