package com.cleo.cleos.data

import android.content.Context
import android.net.Uri
import androidx.room.withTransaction
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.MemoryKinds
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.LoreEntity
import com.cleo.cleos.data.db.MemoryEntity
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.Base64

class ImportException(message: String) : Exception(message)

/** What a memory import brought in: topics added, details added, and topics their kind had no room for. */
data class MemoryImport(
    val added: Int,
    val details: Int,
    /** Their kind was full; they went to 设定 instead (still here, still readable, just not in every prompt). */
    val moved: Int = 0,
)

/** One topic as a foreign file has it: what it is, the line the TA reads, and the details behind it. */
data class ImportedMemory(
    val kind: String,
    val name: String,
    val summary: String,
    val details: List<String>,
    val pinned: Boolean,
    val createdAt: Long,
    val updatedAt: Long,
)

/** One 设定 entry out of a world book: what brings it up, and what is true about it. */
data class ImportedLore(
    val book: String,
    val title: String,
    val keys: List<String>,
    val content: String,
    /** The file's insertion order, so the page shows them the way the book had them. */
    val position: Int,
    /** The file says this one is off; it is kept, and not given to the TA. */
    val enabled: Boolean = true,
    val trigger: LoreTrigger = LoreTrigger.DEFAULT,
)

/** A 角色卡: who another app's character is, as that app wrote them. */
data class ImportedCard(
    val name: String,
    val persona: String,
    /** What they say first, when the card has an opening line. Empty when it hasn't. */
    val greeting: String = "",
)

/** A chat log: what was said with one character. */
data class ImportedChat(val title: String, val messages: List<ImportedMessage>, val sourceKey: String? = null)

/** One line of a chat log. [at]: when it was said, 0 when the file doesn't say. */
data class ImportedMessage(val fromMe: Boolean, val content: String, val at: Long)

/** Everything one file held, by module: what such a file can carry, all four of them or any one. */
data class ForeignExport(
    val cards: List<ImportedCard> = emptyList(),
    val lore: List<ImportedLore> = emptyList(),
    val memories: List<ImportedMemory> = emptyList(),
    val chats: List<ImportedChat> = emptyList(),
) {
    val books: List<String> get() = lore.map { it.book }.filter { it.isNotEmpty() }.distinct()

    /** The one card, when the file has just the one: its opening line, and the name to file under. */
    val card: ImportedCard? get() = cards.firstOrNull()

    /** Nothing in it had any of the four shapes. */
    val empty: Boolean
        get() = cards.isEmpty() && lore.isEmpty() && memories.isEmpty() && chats.none { it.messages.isNotEmpty() }
}

/**
 * Memory as it comes from any file that isn't this app's own backup: a JSON array, a JSON
 * object wrapping one, or plain text / Markdown. Every entry becomes one topic about the
 * person ("profile" unless the file says otherwise); what is already here is matched by name.
 */
object ForeignMemory {
    private val NAME_KEYS = listOf("name", "title", "topic", "key", "label")
    private val SUMMARY_KEYS = listOf("summary", "content", "text", "value", "body", "description", "note", "fact")
    private val DETAIL_KEYS = listOf("details", "items", "notes", "list", "bullets", "tags")
    private val KIND_KEYS = listOf("kind", "category", "type")
    private val WRAPPER_KEYS = listOf("memories", "memory", "facts", "items", "list", "data", "entries")

    /** Reads a third-party memory file. Throws [ImportException] when nothing can be read. */
    fun parse(text: String): List<ImportedMemory> {
        val body = text.trim()
        if (body.isEmpty()) throw ImportException("文件是空的")
        // Only an array or an object is a JSON memory file. Anything else the reader makes of the
        // text — a line of words with no punctuation parses as a bare literal — is plain text.
        val json = runCatching { Json.parseToJsonElement(body) }.getOrNull()
        val items = when (json) {
            is JsonArray, is JsonObject -> fromJson(json)
            else -> fromText(body)
        }
        if (items.isEmpty()) throw ImportException("没读出来记忆：文件里没有能当成记忆的条目")
        return items
    }

    private fun fromJson(root: JsonElement): List<ImportedMemory> {
        val elements: List<JsonElement> = when (root) {
            is JsonArray -> root
            is JsonObject -> WRAPPER_KEYS.firstNotNullOfOrNull { root[it] as? JsonArray } ?: listOf(root)
            else -> emptyList()
        }
        return elements.mapNotNull { element(it) }
    }

    /** One array of entries, for a reader that found them itself (ForeignFile). */
    internal fun entries(list: JsonArray): List<ImportedMemory> = list.mapNotNull { element(it) }

    private fun element(e: JsonElement): ImportedMemory? = when (e) {
        is JsonPrimitive -> e.contentOrNull?.trim()?.takeIf { it.isNotEmpty() && e.isString }?.let { plain(it) }
        is JsonObject -> {
            val name = key(e, NAME_KEYS)
            val summary = key(e, SUMMARY_KEYS)
            val details = strings(DETAIL_KEYS.firstNotNullOfOrNull { e[it] })
            if (name.isNullOrBlank() && summary.isNullOrBlank() && details.isEmpty()) {
                null
            } else {
                topic(
                    kind = key(e, KIND_KEYS)?.let { raw -> MemoryKinds.of(raw) ?: MemoryKinds.of(raw.lowercase()) }?.key ?: "profile",
                    name = name.orEmpty(),
                    summary = summary.orEmpty(),
                    details = details,
                    pinned = (e["pinned"] as? JsonPrimitive)?.booleanOrNull == true,
                )
            }
        }
        else -> null
    }

    private fun key(o: JsonObject, keys: List<String>): String? = keys.firstNotNullOfOrNull { k ->
        (o[k] as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }
    }

    private fun strings(e: JsonElement?): List<String> = when (e) {
        is JsonArray -> e.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.ifEmpty { null } }
        is JsonPrimitive -> listOfNotNull(e.contentOrNull?.trim()?.ifEmpty { null })
        else -> emptyList()
    }

    /** One plain line: "名字: 内容" splits into a name and a summary, anything else is its own. */
    private fun plain(s: String): ImportedMemory {
        val m = SPLIT.find(s.trim())
        val name = m?.groupValues?.get(1)?.trim().orEmpty()
        val summary = m?.groupValues?.get(2)?.trim().orEmpty()
        return topic("profile", name, summary.ifEmpty { name.ifEmpty { s.trim() } })
    }

    /**
     * One topic, cut to what the memory keeps: a name of [MemoryKinds.NAME_MAX], a summary of
     * [MemoryKinds.SUMMARY_MAX], details of [MemoryKinds.DETAILS] at [MemoryKinds.DETAIL_MAX] each.
     * The summary is the one line the TA reads with every message, so what a file's paragraph
     * holds past it is kept as details rather than lost.
     */
    internal fun topic(
        kind: String,
        name: String,
        summary: String,
        details: List<String> = emptyList(),
        pinned: Boolean = false,
    ): ImportedMemory {
        val n = name.trim().take(MemoryKinds.NAME_MAX)
        val whole = summary.trim()
        val s = whole.take(MemoryKinds.SUMMARY_MAX)
        val extra = if (whole.length > MemoryKinds.SUMMARY_MAX) whole.chunked(MemoryKinds.DETAIL_MAX) else emptyList()
        return ImportedMemory(
            kind = kind,
            name = n.ifEmpty { s.take(NAME_FROM_SUMMARY) },
            summary = s.ifEmpty { n },
            details = (extra + details)
                .filter { it.isNotBlank() }
                .map { it.trim().take(MemoryKinds.DETAIL_MAX) }
                .take(MemoryKinds.DETAILS),
            pinned = pinned,
            createdAt = 0L,
            updatedAt = 0L,
        )
    }

    /** Plain text / Markdown: blank lines and bullets split topics, the rest joins into one. */
    private fun fromText(text: String): List<ImportedMemory> {
        val out = mutableListOf<ImportedMemory>()
        val buffer = StringBuilder()
        fun flush() {
            val s = buffer.toString().trim()
            buffer.setLength(0)
            if (s.isNotEmpty()) out += plain(s)
        }
        for (raw in text.lines()) {
            val line = raw.trim()
            if (line.isEmpty()) { flush(); continue }
            val bullet = BULLET.find(line)
            if (bullet != null) {
                flush()
                val t = line.substring(bullet.value.length).trim()
                if (t.isNotEmpty()) out += plain(t)
            } else {
                buffer.appendLine(line.removePrefix("#").trim())
            }
        }
        flush()
        return out
    }

    private const val NAME_FROM_SUMMARY = 12
    private val SPLIT = Regex("^([^:：]{1,24})[:：]\\s*(.+)$")
    private val BULLET = Regex("^(?:[-*+•]|\\d+[.、)])\\s+")
}

/**
 * Reads what another app exported, whatever module it is. A 角色卡 is who a character is; a
 * 世界书 is the world they live in; a 记忆库 is what their app remembers; a 聊天记录 is what
 * was said. One file may hold one of them, or all four one after another.
 *
 * A 角色卡 comes in two shapes and both are read: the 酒馆 one that most apps write and read
 * each other's cards with, and Operit's own, which its card backup is made of — a file holding
 * every card it has, read as one card after another.
 *
 * Anything that is none of the four is read as memory the way it always was, so a plain text
 * or Markdown file of notes still works.
 */
object ForeignFile {
    /** Detect the container from its content, including files with an incorrect MIME type/name. */
    fun read(bytes: ByteArray, mimeType: String? = null): ForeignExport {
        PngCard.json(bytes)?.let { return read(it) }
        if (DocxText.isZip(bytes)) return ForeignExport(memories = ForeignMemory.parse(DocxText.read(bytes)))
        val ole = byteArrayOf(0xd0.toByte(), 0xcf.toByte(), 0x11, 0xe0.toByte(), 0xa1.toByte(), 0xb1.toByte(), 0x1a, 0xe1.toByte())
        if (bytes.size >= ole.size && ole.indices.all { bytes[it] == ole[it] })
            throw ImportException("旧版 DOC 或加密 Word 文档暂不支持，请另存为未加密的 .docx 再导入")
        if (isImage(bytes) || mimeType?.substringBefore(';')?.trim()?.startsWith("image/", ignoreCase = true) == true)
            throw ImportException("这是一张普通图片，没有可导入的角色卡资料。请先提取图片里的文字，复制到设定，或另存为 TXT / DOCX 再导入。只有内嵌角色资料的 PNG 角色卡可以直接导入。")
        return read(bytes.decodeToString())
    }

    /** Check content as well as MIME: gallery providers may label images as generic files. */
    private fun isImage(bytes: ByteArray): Boolean {
        fun signature(offset: Int, vararg expected: Int) = bytes.size >= offset + expected.size &&
            expected.indices.all { (bytes[offset + it].toInt() and 0xff) == expected[it] }
        fun ascii(offset: Int, text: String) = signature(offset, *text.map { it.code }.toIntArray())
        if (signature(0, 0x89, 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a) ||
            signature(0, 0xff, 0xd8, 0xff) || ascii(0, "GIF87a") || ascii(0, "GIF89a") ||
            (ascii(0, "RIFF") && ascii(8, "WEBP")) ||
            signature(0, 0x49, 0x49, 0x2a, 0x00) || signature(0, 0x4d, 0x4d, 0x00, 0x2a) ||
            signature(0, 0x49, 0x49, 0x2b, 0x00) || signature(0, 0x4d, 0x4d, 0x00, 0x2b) ||
            (bytes.size >= 14 && ascii(0, "BM") && signature(6, 0, 0, 0, 0))) return true
        // HEIF/HEIC/AVIF use an ISO media container. Inspect only its bounded file-type box.
        if (!ascii(4, "ftyp") || bytes.size < 16) return false
        val boxSize = (0..3).fold(0L) { size, index -> (size shl 8) or (bytes[index].toLong() and 0xff) }
        if (boxSize < 16) return false
        val end = minOf(boxSize, bytes.size.toLong(), 128L).toInt()
        val brands = listOf("heic", "heix", "hevc", "hevx", "heim", "heis", "hevm", "hevs", "mif1", "msf1", "avif", "avis")
        return brands.any { ascii(8, it) } || (16 until end - 3 step 4).any { offset -> brands.any { ascii(offset, it) } }
    }

    /** The keys only a character card has. A bare "description" is not one: every world book has that. */
    private val CARD_KEYS = listOf(
        "system_prompt", "personality", "scenario", "greeting_message", "first_mes",
        "example_dialogue", "mes_example", "char_persona", "character_book",
    )

    /** What a 酒馆 card writes even when the card itself says little; nothing else has these. */
    private val TAVERN_ONLY = listOf(
        "creator_notes", "alternate_greetings", "character_version", "post_history_instructions",
    )

    /** The keys only Operit's own 角色卡 has, the way its database keeps them. */
    private val OPERIT_KEYS = listOf(
        "characterSetting", "openingStatement", "advancedCustomPrompt", "otherContentChat",
        "otherContentVoice", "chatModelBindingMode", "memoryProfileBindingMode",
    )

    /** What a file of several cards is wrapped in: a whole-app backup of them, or a plainer name. */
    private val CARD_WRAPPERS = listOf("characterCards", "cards")

    /** Throws [ImportException] when the file holds nothing that can be read at all. */
    fun read(text: String): ForeignExport {
        val body = text.removePrefix("\uFEFF").trim()
        if (body.isEmpty()) throw ImportException("文件是空的")
        if (PolarisArchive.isMarkdownExport(body)) {
            throw ImportException("这是 Polaris 的 Markdown 聊天报告。请选择完整备份 ZIP 或单聊 JSON，才能保留消息角色和时间")
        }
        val json = runCatching { Json.parseToJsonElement(body) }.getOrNull()
        (json as? JsonObject)?.let(PolarisArchive::readSingleIfPresent)?.let {
            return ForeignExport(chats = listOf(it))
        }
        // One JSON document: an object is a module, an array is a list of memory entries (as ever).
        // Older Operit exports are a bare array of ChatHistory objects, not memory entries.
        val legacy = json as? JsonArray
        if (legacy != null && legacy.isNotEmpty() && legacy.all { element ->
                val messages = (element as? JsonObject)?.get("messages") as? JsonArray
                messages != null && messages.all { it is JsonObject && text(it["sender"]) != null }
            }) {
            val logs = legacy.mapNotNull { chat(it as JsonObject, operit = true) }
            if (logs.isEmpty()) throw ImportException("这个 Operit 归档里没有可导入的文字聊天")
            return ForeignExport(chats = logs)
        }
        val one = (json as? JsonObject)?.let { module(it, 0) }?.takeIf { !it.empty }
        if (one != null) return one
        // Not one document: a file with several modules in it, one after another.
        val blocks = blocks(body)
        if (blocks.isNotEmpty()) {
            val many = ForeignExport(
                cards = blocks.flatMap { cardBodies(it) }.map(::aCard),
                lore = blocks.flatMap { lore(it) },
                memories = blocks.flatMap { memories(it) },
                chats = blocks.flatMap { chats(it) },
            )
            if (!many.empty) return many
        }
        return try {
            ForeignExport(memories = ForeignMemory.parse(body))
        } catch (e: ImportException) {
            // A file that is none of the four is still read as notes (ForeignMemory does that, and
            // the throw comes from there). When it is not notes either, say what it does hold: that
            // line, sent on, is where reading this kind of file starts.
            throw ImportException(unknown(json) ?: e.message.orEmpty())
        }
    }

    /** What a file that could not be read at all turned out to have in it, by its outermost keys. */
    private fun unknown(json: JsonElement?): String? {
        val keys = (json as? JsonObject)?.keys.orEmpty()
        if (keys.isEmpty()) return null
        return "这个文件里没有能认出来的东西。最外层写着：${keys.take(KEY_HINT).joinToString("、")}"
    }

    /** One object as one module; null when it is none of the four (it is then read as memory). */
    private fun module(o: JsonObject, position: Int): ForeignExport? {
        chats(o).takeIf { it.isNotEmpty() }?.let { return ForeignExport(chats = it) }
        lore(o, position).takeIf { it.isNotEmpty() }?.let { return ForeignExport(lore = it) }
        val cards = cardBodies(o)
        if (cards.isNotEmpty()) {
            // A card is a whole TA. A file of them (Operit backs all of them up into one) is a TA
            // each, and the world book a card carries inside itself comes along with it.
            return ForeignExport(cards = cards.map(::aCard), lore = cards.flatMap(::book))
        }
        memories(o).takeIf { it.isNotEmpty() }?.let { return ForeignExport(memories = it) }
        return null
    }

    /** Operit's current archive holds several conversations and wraps messages in baseMessage. */
    private fun chats(o: JsonObject): List<ImportedChat> {
        if (text(o["archiveType"]) != "operit_chat_archive") return listOfNotNull(chat(o))
        val version = number(o["formatVersion"])
        if (version != 2L)
            throw ImportException("这个 Operit 聊天归档版本暂不支持，请重新导出为 v2 JSON 后再导入")
        val entries = o["chats"] as? JsonArray
            ?: throw ImportException("这个 Operit 归档缺少 chats 会话列表")
        val out = entries.map { element ->
            val entry = element as? JsonObject
                ?: throw ImportException("这个 Operit 归档里有无法读取的会话，请重新导出")
            if (entry["messages"] !is JsonArray)
                throw ImportException("这个 Operit 归档里的会话缺少 messages 消息列表")
            chat(entry, operit = true, wrapped = true)
        }.filterNotNull()
        if (out.isEmpty()) throw ImportException("这个 Operit 归档里没有可导入的文字聊天")
        return out
    }

    private fun chat(o: JsonObject, operit: Boolean = false, wrapped: Boolean = false): ImportedChat? {
        val list = o["messages"] as? JsonArray ?: return null
        val messages = list.mapNotNull { element ->
            if (operit && element !is JsonObject)
                throw ImportException("这个 Operit 归档里有无法读取的消息，请重新导出")
            val raw = element as? JsonObject
                ?: return@mapNotNull (element as? JsonPrimitive)?.contentOrNull?.trim()
                    ?.takeIf { it.isNotEmpty() }?.let { ImportedMessage(fromMe = false, content = it, at = 0L) }
            val e = if (wrapped) raw["baseMessage"] as? JsonObject
                ?: throw ImportException("这个 Operit 归档里的消息缺少 baseMessage 正文，请重新导出") else raw
            // The archive keeps the original answer plus alternatives. Import only the answer
            // the user selected in Operit, using the base message's sender and timestamp.
            val selected = if (wrapped) number(e["selectedVariantIndex"]) ?: 0L else 0L
            val selectedMessage = if (selected > 0L) {
                (raw["variants"] as? JsonArray)?.mapNotNull { it as? JsonObject }
                    ?.firstOrNull { number(it["variantIndex"]) == selected }
                    ?: throw ImportException("这个 Operit 归档缺少已选中的回复版本，请重新导出")
            } else e
            val content = text(selectedMessage["content"]).orEmpty()
            if (content.isEmpty()) return@mapNotNull null
            // What the app itself wrote into the log (its own prompt, a tool's answer) is not a line
            // anyone said.
            val role = text(e[if (operit) "sender" else "role"])?.lowercase().orEmpty()
            if (role == "system" || role == "tool") return@mapNotNull null
            if (operit && role !in listOf("user", "ai", "assistant")) return@mapNotNull null
            ImportedMessage(fromMe = role == "user", content = content, at = number(e["timestamp"]) ?: 0L)
        }
        if (messages.isEmpty()) return null
        return ImportedChat(text(o["title"]).orEmpty(), messages)
    }

    /** The entries of a world book: `entries` holding them, each with the words that bring it up. */
    private fun lore(o: JsonObject, position: Int = 0): List<ImportedLore> {
        val raw = o["entries"] ?: return emptyList()
        val book = text(o["name"]).orEmpty()
        return when (raw) {
            is JsonArray -> raw.mapIndexedNotNull { i, e -> (e as? JsonObject)?.let { entry(it, book, position + i) } }
            // Some books write them as an object keyed by their order ("0", "1", …).
            is JsonObject -> raw.mapNotNull { (k, v) -> (v as? JsonObject)?.let { entry(it, book, k.toIntOrNull() ?: position) } }
            else -> emptyList()
        }
    }

    private fun entry(e: JsonObject, book: String, position: Int): ImportedLore? {
        val content = text(e["content"]).orEmpty()
        if (content.isEmpty()) return null
        val extensions = e["extensions"] as? JsonObject
        fun flag(key: String) = (e[key] as? JsonPrimitive)?.booleanOrNull
        fun extensionFlag(key: String) = (extensions?.get(key) as? JsonPrimitive)?.booleanOrNull
        fun keywords(key: String, fallback: String) = keyList(e[key] ?: e[fallback])
            .map { it.take(LoreKeys.KEY_MAX) }.distinct().take(80)
        val keys = keywords("keys", "key")
        val secondary = keywords("secondary_keys", "keysecondary")
        val constant = flag("constant") == true
        val order = number(e["insertion_order"] ?: e["order"])?.toInt()
        val label = text(e["comment"]) ?: text(e["name"])
        if (keys.isEmpty() && label == null && order == null && !constant) return null
        val title = label ?: keys.firstOrNull() ?: content.take(TITLE_FROM_CONTENT)
        val condition = if (flag("selective") == true) {
            when (number(e["selectiveLogic"] ?: extensions?.get("selectiveLogic"))) {
                1L -> LoreCondition.NOT_ALL
                2L -> LoreCondition.NONE
                3L -> LoreCondition.ALL
                else -> LoreCondition.ANY
            }
        } else null
        return ImportedLore(
            book = book,
            title = title.take(TITLE_MAX),
            keys = keys,
            content = content,
            position = order ?: position,
            enabled = flag("enabled") != false && flag("disable") != true,
            trigger = LoreTrigger(
                constant = constant, secondary = secondary, condition = condition,
                caseSensitive = flag("case_sensitive") ?: flag("caseSensitive") ?: extensionFlag("case_sensitive") ?: false,
                wholeWords = flag("matchWholeWords") ?: extensionFlag("match_whole_words") ?: false,
                priority = number(e["priority"])?.toInt() ?: 0,
                literalKeys = flag("use_regex") != true,
            ),
        )
    }

    /**
     * Every 角色卡 one object holds: a file of them (Operit backs all of its own up into one), or
     * the one. A card is not a book and not a memory: nothing else is read out of the object.
     */
    private fun cardBodies(o: JsonObject): List<JsonObject> {
        val many = CARD_WRAPPERS.firstNotNullOfOrNull { o[it] as? JsonArray }
        if (many != null) return many.mapNotNull { (it as? JsonObject)?.let(::cardBody) }
        return listOfNotNull(cardBody(o))
    }

    /**
     * Where one card's fields sit. Operit writes its own cards with `characterSetting` and
     * `openingStatement` straight down; a 酒馆 card keeps them under `data`, where it also fills
     * in the few keys of its own even for a card that says little.
     */
    private fun cardBody(o: JsonObject): JsonObject? = when {
        isOperitCard(o) || isTavernCard(o) -> o
        else -> (o["data"] as? JsonObject)?.takeIf {
            isOperitCard(it) || isTavernCard(it) || (it["name"] != null && TAVERN_ONLY.any { k -> it[k] != null })
        }
    }

    private fun isTavernCard(o: JsonObject): Boolean = CARD_KEYS.any { o[it] != null }

    private fun isOperitCard(o: JsonObject): Boolean = OPERIT_KEYS.any { o[it] != null }

    /** One card, in whichever of the two shapes it came in. */
    private fun aCard(body: JsonObject): ImportedCard =
        if (isOperitCard(body)) operitCard(body) else tavernCard(body)

    /** A 酒馆 character card, as that app wrote it (Operit exports its own cards this way too). */
    private fun tavernCard(src: JsonObject): ImportedCard {
        val persona = joined(
            listOfNotNull(
                text(src["description"]),
                text(src["personality"])?.let { "性格：$it" },
                text(src["scenario"])?.let { "场景：$it" },
                text(src["system_prompt"]),
                text(src["char_persona"]),
                text(src["example_dialogue"])?.let { "说话的样子（照这个来）：\n$it" },
                text(src["mes_example"])?.let { "说话的样子（照这个来）：\n$it" },
            ),
        )
        return ImportedCard(
            name = text(src["name"]).orEmpty().ifEmpty { text(src["char_name"]).orEmpty() }.take(NAME_MAX),
            persona = persona.take(Companions.PERSONA_LIMIT),
            greeting = text(src["greeting_message"]) ?: text(src["first_mes"]) ?: text(src["greeting"]) ?: "",
        )
    }

    /**
     * Operit's own card, the way its database keeps one: `characterSetting` is the 引导词 it was
     * written with and `openingStatement` the line it opens with; the tags it carries are prompts
     * of their own. What it says about models and bindings is left where it is — that is Operit's
     * business, not this app's.
     */
    private fun operitCard(src: JsonObject): ImportedCard {
        val tags = (src["attachedTags"] as? JsonArray).orEmpty()
            .mapNotNull { (it as? JsonObject)?.let { tag -> text(tag["promptContent"]) } }
        val persona = joined(
            listOfNotNull(
                text(src["description"]),
                text(src["characterSetting"]),
                text(src["advancedCustomPrompt"]),
                text(src["otherContentChat"])?.let { "说话的样子（照这个来）：\n$it" },
            ) + tags,
        )
        return ImportedCard(
            name = text(src["name"]).orEmpty().take(NAME_MAX),
            persona = persona.take(Companions.PERSONA_LIMIT),
            greeting = text(src["openingStatement"]).orEmpty(),
        )
    }

    /** The parts of a persona, one blank line apart; the same words often sit in two fields. */
    private fun joined(parts: List<String>): String = parts
        .fold(mutableListOf<String>()) { kept, part ->
            if (kept.none { it.contains(part) }) kept += part
            kept
        }
        .joinToString("\n\n")

    /** The world book a card carries inside it, when it carries one. */
    private fun book(card: JsonObject): List<ImportedLore> {
        val inner = card["character_book"] as? JsonObject ?: return emptyList()
        val raw = inner["entries"] ?: return emptyList()
        val bookName = text(inner["name"]).orEmpty().ifEmpty { text(card["name"]).orEmpty() }
        return when (raw) {
            is JsonArray -> raw.mapIndexedNotNull { i, e -> (e as? JsonObject)?.let { entry(it, bookName, i) } }
            is JsonObject -> raw.mapNotNull { (k, v) -> (v as? JsonObject)?.let { entry(it, bookName, k.toIntOrNull() ?: 0) } }
            else -> emptyList()
        }
    }

    /** What a 记忆库 holds: the memories, and the person's own idea of themselves beside them. */
    private fun memories(o: JsonObject): List<ImportedMemory> {
        val out = mutableListOf<ImportedMemory>()
        (o["memories"] as? JsonArray)?.let { out += ForeignMemory.entries(it) }
        val profile = o["user_profile"] as? JsonObject
        val persona = profile?.let { text(it["persona"]) }.orEmpty()
        if (persona.isNotEmpty()) out += ForeignMemory.topic("profile", "人设", persona)
        return out
    }

    /**
     * The top-level `{…}` runs of a file that is not one JSON document: an export that holds
     * several modules, one after another. Only used when they are most of the file, so a text
     * file with a stray brace in it stays a text file.
     */
    private fun blocks(text: String): List<JsonObject> {
        val runs = mutableListOf<String>()
        var depth = 0
        var from = -1
        var inString = false
        var escaped = false
        text.forEachIndexed { i, c ->
            if (inString) {
                when {
                    escaped -> escaped = false
                    c == '\\' -> escaped = true
                    c == '"' -> inString = false
                }
                return@forEachIndexed
            }
            when (c) {
                '"' -> inString = true
                '{' -> {
                    if (depth == 0) from = i
                    depth++
                }
                '}' -> {
                    depth--
                    if (depth <= 0 && from >= 0) {
                        runs += text.substring(from, i + 1)
                        from = -1
                        depth = 0
                    }
                }
            }
        }
        val parsed = runs.map { runCatching { Json.parseToJsonElement(it) }.getOrNull() as? JsonObject }
        val kept = parsed.filterNotNull()
        if (kept.isEmpty() || runs.sumOf { it.length } * 3 < text.length * 2) return emptyList()
        return kept
    }

    private fun text(e: JsonElement?): String? =
        (e as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()?.ifEmpty { null }

    private fun number(e: JsonElement?): Long? = (e as? JsonPrimitive)?.contentOrNull?.trim()?.toLongOrNull()

    private fun keyList(e: JsonElement?): List<String> = when (e) {
        is JsonArray -> e.mapNotNull { text(it) }
        is JsonPrimitive -> text(e)?.split(KEY_SPLIT)?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        else -> emptyList()
    }.map { it.take(LoreKeys.KEY_MAX) }.distinct()

    private val KEY_SPLIT = Regex("[、,，;；/|]+")
    private const val NAME_MAX = 40
    private const val TITLE_MAX = 60
    private const val TITLE_FROM_CONTENT = 20

    /** How many of a file's own keys a note about an unreadable one names. */
    private const val KEY_HINT = 6
}

/**
 * A 角色卡 as a picture: 酒馆 cards travel as PNGs with the card's JSON tucked into the file's own
 * text, base64 under the keyword `chara` (the newer `ccv3` carries the same thing). Operit exports
 * its cards this way too, so a card that arrives as an image is read like any other file.
 */
internal object PngCard {
    private val HEADER = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A)
    private val KEYWORDS = setOf("chara", "ccv3")

    /** The JSON this picture carries, or null when it is not a picture with a card in it. */
    fun json(bytes: ByteArray): String? {
        if (bytes.size < HEADER.size || !bytes.copyOfRange(0, HEADER.size).contentEquals(HEADER)) return null
        var at = HEADER.size
        // Chunks, one after another: a length, a name, that many bytes, then a checksum. The
        // checksum is not this app's business — the card is read, not the picture. The length is
        // held as a Long: a picture that says it is two gigabytes long must not wrap round.
        while (at + 12 <= bytes.size) {
            val length = readLength(bytes, at)
            if (length < 0 || at + 12L + length > bytes.size) return null
            val type = String(bytes, at + 4, 4, Charsets.ISO_8859_1)
            if (type == "tEXt") {
                val data = String(bytes, at + 8, length.toInt(), Charsets.ISO_8859_1)
                val split = data.indexOf('\u0000')
                if (split > 0 && data.substring(0, split) in KEYWORDS) return decoded(data.substring(split + 1))
            }
            at += 12 + length.toInt()
        }
        return null
    }

    private fun readLength(bytes: ByteArray, at: Int): Long =
        ((bytes[at].toLong() and 0xFF) shl 24) or
            ((bytes[at + 1].toLong() and 0xFF) shl 16) or
            ((bytes[at + 2].toLong() and 0xFF) shl 8) or
            (bytes[at + 3].toLong() and 0xFF)

    /** base64, on the way these cards are written: whitespace and all. */
    private fun decoded(s: String): String? =
        runCatching { String(Base64.getMimeDecoder().decode(s.trim()), Charsets.UTF_8) }.getOrNull()
}

/**
 * Brings what another app exported into this one: memory into a TA's memory (and, where a kind is
 * full, into 设定 rather than nowhere), a world book into their 设定, a chat log into a conversation
 * of its own, and a character card into a TA of its own — a file of cards into one each — with
 * everything else in that file going to the first of them. Nothing already here is touched.
 */
class ForeignImport(
    context: Context,
    private val db: AppDatabase,
    /** Where a 角色卡 becomes a TA: the same road as "加一个 TA", so their model is already set. */
    private val companions: Companions,
) {
    private val resolver = context.contentResolver
    private val cache = context.cacheDir

    /** What one import made, for the line the page shows. */
    suspend fun import(uri: Uri, companionId: Long): ForeignImportResult = withContext(Dispatchers.IO) {
        val file = readExport(uri)
        val chatbox = file.chats.any { it.sourceKey?.startsWith("chatbox:") == true }
        val polaris = file.chats.any { it.sourceKey?.startsWith("polaris:") == true }
        val now = System.currentTimeMillis()
        var target = companionId
        val made = mutableListOf<Pair<Long, String>>()
        for (card in file.cards) {
            // Each card is the TA; everything else in the file is about them, so they are made
            // first. A whole file of cards (Operit backs all of them up into one) is one TA each,
            // and what else the file holds goes to the first of them.
            val id = companions.add()
            companions.update(id) { it.copy(name = card.name, persona = card.persona) }
            if (made.isEmpty()) target = id
            made += id to card.name
        }
        val memories = if (file.memories.isEmpty()) MemoryImport(0, 0) else merge(file.memories, target, now)
        val lore = addLore(file.lore, target, now)
        // Keep archive conversations separate; never silently discard all but the first.
        val greeting = file.card?.greeting.orEmpty()
        val logs = file.chats.ifEmpty {
            if (greeting.isBlank()) emptyList() else listOf(
                ImportedChat(file.card?.name.orEmpty(), listOf(ImportedMessage(false, greeting, 0L))),
            )
        }
        var title: String? = null
        var written = 0
        var importedChats = 0
        var cut = false
        db.withTransaction {
            val existing = if (logs.any { it.sourceKey != null }) db.conversations().importSources(target).toMutableSet() else null
            for (log in logs) {
                if (log.messages.isEmpty()) continue
                if (log.sourceKey != null && existing?.add(log.sourceKey) == false) continue
                cut = cut || log.messages.size > MAX_MESSAGES
                val kept = log.messages.takeLast(MAX_MESSAGES)
                val logTitle = log.title.trim().ifEmpty {
                    file.card?.name?.takeIf { it.isNotBlank() } ?: ChatRepository.DEFAULT_TITLE
                }
                if (title == null) title = logTitle
                written += writeChat(target, logTitle, kept, now, log.sourceKey)
                importedChats++
            }
        }
        ForeignImportResult(
            newTas = made.map { it.second },
            newTaId = if (made.isEmpty()) null else target,
            memories = memories,
            lore = lore,
            books = file.books,
            chatTitle = title,
            chatMessages = written,
            chatConversations = importedChats,
            chatTruncated = cut,
            chatbox = chatbox,
            polaris = polaris,
        )
    }

    private suspend fun readExport(uri: Uri): ForeignExport {
        val source = resolver.openInputStream(uri) ?: throw ImportException("打不开这个文件")
        source.buffered().use { input ->
            input.mark(4)
            val isZip = DocxText.isZip(ByteArray(4) { input.read().toByte() })
            input.reset()
            if (isZip) return readZipExport(uri, input)
            return ForeignFile.read(readAtMost(input, MAX_BYTES), runCatching { resolver.getType(uri) }.getOrNull())
        }
    }

    private suspend fun readZipExport(uri: Uri, input: InputStream): ForeignExport {
        val descriptor = try { resolver.openFileDescriptor(uri, "r") }
        catch (_: IOException) { null }
        catch (_: SecurityException) { null }
        descriptor?.use {
            PolarisArchive.readIfPresent(File("/proc/self/fd/${it.fd}"))?.let { chats ->
                return ForeignExport(chats = chats)
            }
        }
        // Some document providers only expose a stream. Stage the ZIP on disk so even a
        // large attachment does not need to be read into memory to access stores/chat.json.
        val temp = File.createTempFile("foreign-import-", ".zip", cache)
        try {
            val context = currentCoroutineContext()
            try {
                temp.outputStream().use { input.copyToBounded(it, MAX_STAGED_ZIP, context::ensureActive) }
            } catch (_: ImportException) {
                throw ImportException("ZIP 超过 512 MB，请减少附件或用单聊 JSON 分批导入")
            }
            PolarisArchive.readIfPresent(temp)?.let { return ForeignExport(chats = it) }
            val bytes = temp.inputStream().use { readAtMost(it, MAX_BYTES) }
            ChatboxArchive.readIfPresent(bytes, cache)?.let { return ForeignExport(chats = it) }
            return ForeignFile.read(bytes, runCatching { resolver.getType(uri) }.getOrNull())
        } catch (_: IOException) {
            throw ImportException("读取 ZIP 失败，请检查文件或先保存到手机本地")
        } finally {
            temp.delete()
        }
    }

    /** Memory topics merge into what the TA already has: the same name fills in, a new name is added. */
    private suspend fun merge(imported: List<ImportedMemory>, companionId: Long, now: Long): MemoryImport {
        var added = 0
        var details = 0
        var moved = 0
        db.withTransaction {
            val have = db.memories().allFor(companionId).toMutableList()
            // What a full kind cannot take goes to 设定, which is only a list of titles until the TA
            // looks one up: nothing there costs what a memory would have, and a person who handed
            // over a pile of them gets the pile rather than two thirds of it. The ones already
            // there, by title and text, are left be: importing the same file twice changes nothing.
            val kept = db.lore().allFor(companionId)
            val known = kept.map { it.title.trim() to it.content.trim() }.toMutableSet()
            var position = (kept.filter { it.book == MOVED_BOOK }.maxOfOrNull { it.position } ?: -1) + 1
            for (incoming in imported) {
                val kind = MemoryKinds.resolve(incoming.kind, have)?.key ?: incoming.kind
                val m = incoming.copy(kind = kind)
                val same = have.firstOrNull {
                    it.name.trim() == m.name.trim() &&
                        (it.kind == m.kind || (!MemoryKinds.isCustom(it.kind) && !MemoryKinds.isCustom(m.kind)))
                }
                if (same != null) {
                    val old = MemoryDetails.decode(same.details)
                    val merged = (old + m.details.filter { it !in old }).take(MemoryKinds.DETAILS)
                    if (merged.size > old.size) {
                        // Filling in isn't news: the topic keeps the date it was last noted. A third-party
                        // file says nothing about when it was noted, so there is no newer date to take.
                        db.memories().update(same.copy(details = MemoryDetails.encode(merged)))
                        details += merged.size - old.size
                    }
                    continue
                }
                if (MemoryKinds.of(m.kind) != null && have.count { it.kind == m.kind } < MemoryKinds.PER_KIND) {
                    val entity = m.entity(companionId, now)
                    // Kept in [have] as well, so a file naming the same topic twice makes one.
                    have += entity.copy(id = db.memories().insert(entity))
                    added++
                    continue
                }
                val title = m.name.trim().ifEmpty { m.summary.trim() }.take(TITLE_MAX)
                val body = (listOf(m.summary.trim()) + m.details).filter { it.isNotEmpty() }.joinToString("\n")
                if (body.isEmpty() || !known.add(title to body)) continue
                db.lore().insert(
                    LoreEntity(
                        companionId = companionId,
                        book = MOVED_BOOK,
                        title = title,
                        // No words of its own to bring it up by: the TA finds it by searching
                        // 「记忆」 for what it is about, or by the title in front of it.
                        keys = LoreKeys.encode(emptyList()),
                        content = body.take(CONTENT_MAX),
                        enabled = true,
                        position = position++,
                        source = MemoryEntity.SOURCE_IMPORT,
                        createdAt = now,
                        updatedAt = now,
                    ),
                )
                moved++
            }
        }
        return MemoryImport(added, details, moved)
    }

    /** 设定 entries, skipping the ones already there: importing the same book twice changes nothing. */
    private suspend fun addLore(entries: List<ImportedLore>, companionId: Long, now: Long): Int {
        if (entries.isEmpty()) return 0
        return db.withTransaction {
            val have = db.lore().allFor(companionId).associateBy { it.title.trim() to it.content.trim() }.toMutableMap()
            var added = 0
            for (e in entries) {
                val content = e.content.take(CONTENT_MAX)
                val identity = e.title.trim() to content.trim()
                val prior = have[identity]
                if (prior != null) {
                    // Recover metadata lost by older imports when the original file is imported again.
                    val oldKeys = LoreKeys.decode(prior.keys)
                    if (prior.activation == null && prior.source == MemoryEntity.SOURCE_IMPORT &&
                        prior.book == e.book && (oldKeys == e.keys + e.trigger.secondary || oldKeys == e.keys || oldKeys.isEmpty())) {
                        val updated = prior.copy(keys = LoreKeys.encode(e.keys), position = e.position,
                            enabled = prior.enabled && e.enabled, updatedAt = now, activation = e.trigger.encode())
                        db.lore().update(updated)
                        have[identity] = updated
                    }
                    continue
                }
                val entry = LoreEntity(
                        companionId = companionId,
                        book = e.book,
                        title = e.title,
                        keys = LoreKeys.encode(e.keys),
                        content = content,
                        enabled = e.enabled,
                        position = e.position,
                        source = MemoryEntity.SOURCE_IMPORT,
                        createdAt = now,
                        updatedAt = now,
                        activation = e.trigger.encode(),
                )
                have[identity] = entry.copy(id = db.lore().insert(entry))
                added++
            }
            added
        }
    }

    /** One conversation holding what the log said, in order; returns how many lines went in. */
    private suspend fun writeChat(companionId: Long, title: String, lines: List<ImportedMessage>, now: Long, sourceKey: String?): Int =
        db.withTransaction {
            val known = lines.mapNotNull { it.at.takeIf { at -> at > 0 } }
            val first = (known.firstOrNull() ?: now).coerceAtMost(now)
            val last = (known.lastOrNull() ?: now).coerceAtMost(now)
            val id = db.conversations().insert(
                ConversationEntity(
                    title = title.take(TITLE_MAX),
                    createdAt = minOf(first, last),
                    updatedAt = maxOf(first, last),
                    companionId = companionId,
                    importSource = sourceKey,
                ),
            )
            // A line the file gives no time for goes just after the one before it, so the order holds.
            var previous = minOf(first, last) - 1
            val rows = lines.map { m ->
                val at = if (m.at > 0) m.at.coerceAtMost(now) else previous + 1
                previous = maxOf(previous, at)
                MessageEntity(
                    conversationId = id,
                    role = if (m.fromMe) "user" else "assistant",
                    content = m.content.take(CONTENT_MAX),
                    createdAt = at,
                )
            }
            db.messages().insertAll(rows)
            rows.size
        }

    private fun ImportedMemory.entity(companionId: Long, now: Long) = MemoryEntity(
        companionId = companionId,
        kind = kind,
        name = name,
        summary = summary,
        details = MemoryDetails.encode(details.take(MemoryKinds.DETAILS)),
        pinned = pinned,
        source = MemoryEntity.SOURCE_IMPORT,
        createdAt = createdAt.takeIf { it > 0 } ?: now,
        updatedAt = updatedAt.takeIf { it > 0 } ?: now,
    )

    private fun readAtMost(input: InputStream, max: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val n = input.read(buffer)
            if (n < 0) break
            out.write(buffer, 0, n)
            if (out.size() > max) {
                throw ImportException("文件太大了（超过 ${max / 1024 / 1024} MB），请拆成几个小文件，或另存一份不带图片的文件再导入")
            }
        }
        return out.toByteArray()
    }

    companion object {
        // Text only, even years of memories stay far below this. Old exports with pictures inside
        // ran to hundreds of MB, more than a phone can hold as one JSON tree.
        private const val MAX_BYTES = 32 * 1024 * 1024
        private const val MAX_STAGED_ZIP = 512L * 1024 * 1024

        /** One line of a chat log, and one 设定 entry: past this it is not a line anyone reads. */
        private const val CONTENT_MAX = 20_000

        /** How much of a long chat comes over: the newest of it, which is the part that is still live. */
        private const val MAX_MESSAGES = 2_000

        /** A conversation title is a heading, not a sentence. */
        private const val TITLE_MAX = 60

        /**
         * The 设定 book the memories a full kind could not take go into. A book of their own, so the
         * page groups them and the person can see at a glance what came over this way.
         */
        private const val MOVED_BOOK = "搬来的记忆"
    }
}

/** What one file brought in, module by module, so the page can say what happened. */
data class ForeignImportResult(
    /**
     * The TAs the file's 角色卡 made, by name; empty when it had no card, and a name may be empty
     * when a card has none. Everything else in the file went to the first of them.
     */
    val newTas: List<String> = emptyList(),
    /** That first TA, so the page can follow them. Null when the file had no 角色卡. */
    val newTaId: Long? = null,
    val memories: MemoryImport = MemoryImport(0, 0),
    val lore: Int = 0,
    /** The world books those entries came from. */
    val books: List<String> = emptyList(),
    val chatTitle: String? = null,
    val chatMessages: Int = 0,
    val chatConversations: Int = 0,
    /** The log was longer than one conversation takes, and its beginning was left out. */
    val chatTruncated: Boolean = false,
    val chatbox: Boolean = false,
    val polaris: Boolean = false,
) {
    /** What the person is told afterwards, whichever of the four modules the file had. */
    fun said(): String {
        val parts = mutableListOf<String>()
        val who = newTas.map { it.trim() }
        when {
            newTas.size > 1 -> {
                val named = who.filter { it.isNotEmpty() }
                val list = if (named.isEmpty()) "" else "（${named.take(3).joinToString("、")}" +
                    if (named.size > 3) " 等）" else "）"
                parts += "文件里有 ${newTas.size} 张角色卡，照它们新开了 ${newTas.size} 个 TA$list"
            }
            newTas.size == 1 -> parts += if (who[0].isEmpty()) {
                "文件里有一张角色卡，照它新开了一个 TA（还没起名字）"
            } else {
                "文件里有一张角色卡，照它新开了一个 TA「${who[0]}」"
            }
        }
        if (memories.added > 0 || memories.details > 0) {
            parts += buildString {
                append("记下 ${memories.added} 件事")
                if (memories.details > 0) append("、${memories.details} 条细节")
            }
        }
        if (lore > 0) {
            val named = books.take(2).joinToString("、") { "《$it》" }
            val from = when {
                named.isEmpty() -> ""
                books.size > 2 -> "（$named 等 ${books.size} 本）"
                else -> "（$named）"
            }
            parts += "搬来 $lore 条设定$from"
        }
        if (memories.moved > 0) {
            parts += "还有 ${memories.moved} 条同类满了，放进了「设定」（那边要用才查，随时能删）"
        }
        if (chatMessages > 0) parts += if (chatConversations > 1) {
            "搬来 ${chatConversations} 段对话，共 ${chatMessages} 句聊天"
        } else "接上 ${chatMessages} 句聊天"
        // Nothing to say means everything the file held was already here: it read fine, there was
        // just nothing new in it. (A file that could not be read at all throws instead.)
        if (parts.isEmpty()) return when {
            chatbox -> "这份 Chatbox 备份里的聊天已导入当前 TA。"
            polaris -> "这些 Polaris 对话已导入当前 TA，重复会话已跳过。"
            else -> "这个文件读下来了，里面的东西这边都已经有了，没有新的。"
        }
        val tail = buildString {
            when (newTas.size) {
                1 -> append("，都归他")
                in 2..Int.MAX_VALUE -> append("，别的东西都归第一个")
            }
            if (chatTruncated) append("。聊天太长，只接上了最近的一部分")
            if (chatbox) append("。Chatbox 聊天以文字导入，图片、附件和设置留在原备份里")
            if (polaris) append("。Polaris 私聊文字已导入当前 TA，已导入过的对话会跳过。群聊、附件、角色记忆和设置留在原文件里")
        }
        return parts.joinToString("，") + tail + "。"
    }
}
