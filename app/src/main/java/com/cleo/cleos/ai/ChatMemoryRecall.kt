package com.cleo.cleos.ai

import com.cleo.cleos.data.ChatSearch
import com.cleo.cleos.data.MemoryDetails
import com.cleo.cleos.data.MemoryRules
import com.cleo.cleos.data.MemoryEmbeddingSettings
import com.cleo.cleos.data.SettingsRepository
import com.cleo.cleos.data.StickerText
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.MemoryEntity
import com.cleo.cleos.data.db.MessageDao
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalDate
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import kotlin.math.sqrt

internal data class RecalledMemory(val topics: List<MemoryEntity>, val context: String = "")

/** Retrieval for user-initiated private replies. Old messages are fetched live. */
internal class ChatMemoryRecall(
    private val messages: MessageDao,
    private val switchInto: suspend (Long) -> SettingsRepository.ConversationSwitch?,
    private val embeddings: MemoryEmbeddings?,
) {
    suspend fun retrieve(
        conversation: ConversationEntity,
        history: List<MessageEntity>,
        memories: List<MemoryEntity>,
        embedding: MemoryEmbeddingSettings,
        now: ZonedDateTime,
    ): RecalledMemory = withContext(Dispatchers.Default) {
        val user = history.lastOrNull { it.role == "user" }?.takeIf { it.note == null && it.letterId == null }
        val query = user?.content.orEmpty().trim().take(480)
        val terms = MemoryRecallRanking.terms(query)
        val anchors = MemoryRecallRanking.anchors(memories, now.toLocalDate())
        val saved = memories.filterNot { memory -> anchors.any { it.id == memory.id } }
        val indexed = saved.sortedByDescending { it.updatedAt }.take(75)
        val vectors = if (terms.isNotEmpty() && !MemoryRecallRanking.dateOnly(query)) {
            embeddings?.scores(embedding, conversation.companionId, query, indexed.map { "${it.name}\n${it.summary}" })
                ?.let { indexed.map { memory -> memory.id }.zip(it).toMap() }
        } else null
        val topics = anchors + MemoryRecallRanking.related(saved, terms, vectors.orEmpty())
        if (user == null || query.isEmpty()) return@withContext RecalledMemory(topics)
        val change = switchInto(conversation.id)
        val switched = if (change != null && MemoryRecallRanking.useHandoff(change.switchedAt, user.createdAt, history, query)) {
            messages.switchContext(conversation.companionId, change.previousId, user.createdAt, 6).asReversed()
        } else emptyList()
        val visible = (history + switched).mapTo(HashSet()) { it.id }
        val recentWindow = MemoryRecallRanking.recentWindow(change?.switchedAt ?: conversation.createdAt, user.createdAt, history) &&
            !MemoryRecallRanking.startsFresh(query) && MemoryRecallRanking.hasTopic(query)
        val recalled = recall(conversation, user, query, visible, now, recentWindow)
        val sections = listOfNotNull(
            contextRows("打开这个对话前在另一窗口说过的话", switched, now, 190),
            contextRows("与这轮话题相关的旧聊天", recalled, now, 225),
        )
        RecalledMemory(topics, sections.joinToString("\n"))
    }

    private suspend fun recall(
        conversation: ConversationEntity,
        user: MessageEntity,
        query: String,
        visible: Set<Long>,
        now: ZonedDateTime,
        recentWindow: Boolean,
    ): List<MessageEntity> {
        val owner = conversation.companionId
        val day = MemoryRecallRanking.referenceDay(query, Instant.ofEpochMilli(user.createdAt).atZone(now.zone).toLocalDate())
        val otherWindows = day == null && !MemoryRecallRanking.referencesHistory(query)
        if (otherWindows && !recentWindow) return emptyList()
        val from = day?.atStartOfDay(now.zone)?.toInstant()?.toEpochMilli() ?: Long.MIN_VALUE
        val until = minOf(user.createdAt, day?.plusDays(1)?.atStartOfDay(now.zone)?.toInstant()?.toEpochMilli() ?: Long.MAX_VALUE)
        val matching = MemoryRecallRanking.lookupTerms(query).flatMap { term ->
            val pattern = ChatSearch.pattern(term)
            if (otherWindows) messages.recallOtherWindows(owner, conversation.id, pattern, until, 16)
            else messages.recall(owner, pattern, from, until, null, 24)
        }
        val candidates = if (day != null) matching + messages.recall(owner, ChatSearch.pattern(""), from, until, null, 24)
            else matching
        val terms = MemoryRecallRanking.terms(query)
        return candidates.asSequence().distinctBy { it.id }
            .filter { it.id !in visible && it.call == null && it.feedShare == null && it.content.isNotBlank() }
            .map { row -> row to MemoryRecallRanking.similarity(terms, MemoryRecallRanking.terms(row.content.take(1_000))) }
            .filter { (_, score) -> day != null || score >= if (otherWindows) 0.18 else 0.12 }
            .sortedWith(compareByDescending<Pair<MessageEntity, Double>> { it.second }
                .thenByDescending { it.first.createdAt }.thenByDescending { it.first.id })
            .take(4).map { it.first }.toList()
            .sortedWith(compareBy<MessageEntity> { it.createdAt }.thenBy { it.id })
    }

    private fun contextRows(label: String, rows: List<MessageEntity>, now: ZonedDateTime, length: Int): String? {
        if (rows.isEmpty()) return null
        val data = buildJsonArray {
            for (row in rows) add(buildJsonObject {
                put("时间", Instant.ofEpochMilli(row.createdAt).atZone(now.zone).format(DateTimeFormatter.ofPattern("uuuu-MM-dd HH:mm")))
                put("说话人", if (row.role == "user") "对方" else "你")
                put("原话", ChatSearch.snippet(StickerText.plain(row.content), "", length).text)
            })
        }
        return "$label（历史摘录，仅用来核对内容与时间）\n$data"
    }
}

internal object MemoryRecallRanking {
    private val isoDate = Regex("""(?<!\d)\d{4}-\d{2}-\d{2}(?!\d)""")
    private val historyWords = Regex("""昨天|昨晚|前天|上次|之前|以前|当时|说过|聊过|约好|记得|还记不记得|接着聊|继续说|上个(?:对话|窗口)|\b(?:yesterday|last time|remember|earlier)\b""", RegexOption.IGNORE_CASE)
    private val switchWords = Regex("""上个(?:对话|窗口)|刚才(?:那|说|聊|的)|接着聊|继续说|last (?:chat|conversation)""", RegexOption.IGNORE_CASE)
    private val continuation = Regex("""后来呢|然后呢|接下来呢|接着呢|继续|刚刚|那(?:后来|然后)|(?:那个|那件事)呢""")
    private val greeting = Regex("""^[\s，。！!？?]*(?:你好|嗨|哈喽|早安|晚安|早上好|晚上好|在吗|hi|hello)[\s，。！!？?]*$""", RegexOption.IGNORE_CASE)
    private val newTopicWords = Regex("""换个话题|开个新话题|从头聊|重新开始|别接着聊|不聊刚才的|new topic|fresh start""", RegexOption.IGNORE_CASE)
    private val genericReference = Regex("""(?:那|这)(?:一)?件事(?:呢|怎么样)?|那(?:个)?事""")
    private val lexemes = Regex("""\p{IsHan}+|[\p{L}\p{N}]+""")
    private val filler = setOf("那个", "那件", "件事", "什么", "怎么", "告诉", "给我", "帮我", "我们", "你们", "你的", "我的", "的是", "这件", "还是", "好吗",
        "the", "and", "what", "you", "was", "did", "that", "about", "this")

    fun referencesHistory(text: String) = historyWords.containsMatchIn(text)

    fun referenceDay(text: String, today: LocalDate): LocalDate? {
        isoDate.find(text)?.value?.let { date -> runCatching { LocalDate.parse(date) }.getOrNull()?.let { return it } }
        return when {
            "前天" in text -> today.minusDays(2)
            "昨天" in text || "昨晚" in text || Regex("""\byesterday\b""", RegexOption.IGNORE_CASE).containsMatchIn(text) -> today.minusDays(1)
            else -> null
        }
    }

    fun dateOnly(text: String): Boolean = referenceDay(text, LocalDate.of(2000, 1, 1)) != null && terms(text).size < 3

    fun terms(text: String): Set<String> = lookupTerms(text, limit = 96).toSet()

    fun lookupTerms(text: String, limit: Int = 6): List<String> {
        val cleaned = genericReference.replace(historyWords.replace(isoDate.replace(MemoryRules.normalize(text), " "), " "), " ")
        return lexemes.findAll(cleaned).flatMap { match ->
            val word = match.value
            if (Character.UnicodeScript.of(word.codePointAt(0)) == Character.UnicodeScript.HAN)
                (word.windowed(3).asSequence() + word.windowed(2).asSequence())
            else sequenceOf(word).filter { it.length in 2..35 }
        }.filterNot { it in filler }.distinct().take(limit).toList()
    }

    fun similarity(query: Set<String>, document: Set<String>): Double {
        if (query.isEmpty() || document.isEmpty()) return 0.0
        return query.count { it in document } / sqrt(query.size.toDouble() * document.size)
    }

    fun anchors(memories: List<MemoryEntity>, day: LocalDate): List<MemoryEntity> =
        memories.asSequence().filter {
            it.pinned || (it.kind in setOf("profile", "rapport") && it.temporalState == "current" &&
                (it.validFromDay == null || it.validFromDay <= day.toEpochDay()) &&
                (it.validUntilDay == null || it.validUntilDay >= day.toEpochDay()))
        }.sortedWith(compareByDescending<MemoryEntity> { it.pinned }.thenByDescending { it.updatedAt })
            .take(6).toList()

    fun related(memories: List<MemoryEntity>, query: Set<String>, semantic: Map<Long, Double>): List<MemoryEntity> =
        memories.asSequence().mapNotNull { memory ->
            val details = MemoryDetails.decode(memory.details).takeLast(8).joinToString(" ") { it.take(100) }
            val literal = maxOf(similarity(query, terms(memory.name)), similarity(query, terms(memory.summary)), 0.8 * similarity(query, terms(details)))
            val meaning = semantic[memory.id]?.takeIf { it >= 0.48 } ?: 0.0
            if (literal >= 0.16 || meaning > 0) memory to (literal + meaning * 0.6) else null
        }.sortedWith(compareByDescending<Pair<MemoryEntity, Double>> { it.second }.thenByDescending { it.first.updatedAt })
            .take(6).map { it.first }.toList()

    fun useHandoff(switchedAt: Long, sentAt: Long, history: List<MessageEntity>, query: String): Boolean {
        val elapsed = sentAt - switchedAt
        if (elapsed !in 0..(24 * 60 * 60 * 1000L) || startsFresh(query)) return false
        return switchWords.containsMatchIn(query) ||
            (recentWindow(switchedAt, sentAt, history) &&
                (continuation.containsMatchIn(query) || genericReference.containsMatchIn(query)))
    }

    fun startsFresh(query: String): Boolean = newTopicWords.containsMatchIn(query)

    fun hasTopic(query: String): Boolean = !greeting.matches(query)

    fun recentWindow(openedAt: Long, sentAt: Long, history: List<MessageEntity>): Boolean =
        sentAt - openedAt in 0..(30 * 60 * 1000L) &&
            history.count { it.role == "user" && it.note == null && it.createdAt >= openedAt } <= 2
}
