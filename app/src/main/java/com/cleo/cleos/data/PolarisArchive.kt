package com.cleo.cleos.data

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.CRC32
import java.util.zip.ZipFile
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/** Reads the published Polaris chat export fields without importing its settings or assets. */
internal object PolarisArchive {
    private const val CHAT_PATH = "stores/chat.json"
    private const val MANIFEST_LIMIT = 64 * 1024
    private const val CHAT_LIMIT = 32 * 1024 * 1024
    private val internalOrigins = setOf("tool-runtime", "trigger-runtime", "system-note")

    fun readIfPresent(file: File): List<ImportedChat>? {
        val zip = try { ZipFile(file) }
        catch (_: IOException) { return null }
        catch (_: SecurityException) { return null }
        return zip.use { readIfPresent(it) }
    }

    fun readIfPresent(zip: ZipFile): List<ImportedChat>? {
        val manifest = try { zip.readJson("manifest.json", MANIFEST_LIMIT) }
        catch (_: ImportException) { return null }
        if (manifest?.text("format") != "polaris-export") return null
        if ((manifest["version"] as? JsonPrimitive)?.intOrNull != 1 ||
            (manifest["stores"] as? JsonObject)?.text("chat") != CHAT_PATH) {
            throw ImportException("这个 Polaris 备份的版本暂不支持，请导出 V1 ZIP 或单聊 JSON")
        }
        val store = zip.readJson(CHAT_PATH, CHAT_LIMIT) ?: malformed()
        val conversations = store["conversations"] as? JsonArray ?: malformed()
        val seen = HashSet<String>()
        val result = conversations.mapNotNull { value ->
            val conversation = value as? JsonObject ?: malformed()
            val id = conversation.text("id")?.takeIf { it.isNotBlank() } ?: malformed()
            if (!seen.add(id)) malformed()
            if (conversation.text("kind") == "group" || conversation["group"] is JsonObject) {
                return@mapNotNull null
            }
            readChat(conversation, id)
        }
        return result.ifEmpty { noChats() }
    }

    fun readSingleIfPresent(value: JsonObject): ImportedChat? {
        val id = value.text("conversationId")?.takeIf { it.isNotBlank() } ?: return null
        if (value.text("exportedAt").isNullOrBlank() || value["title"] !is JsonPrimitive || "messages" !in value) {
            return null
        }
        return readChat(value, id) ?: noChats()
    }

    fun isMarkdownExport(text: String): Boolean {
        val lines = text.lineSequence().take(4).toList()
        return lines.firstOrNull()?.trimEnd() == "# Polaris 聊天记录" &&
            lines.any { it.startsWith("- 导出范围：") }
    }

    private fun readChat(conversation: JsonObject, id: String): ImportedChat? {
        val rows = conversation["messages"] as? JsonArray ?: malformed()
        val messages = rows.mapNotNull { row ->
            val message = row as? JsonObject ?: malformed()
            val role = message.text("role") ?: malformed()
            val content = message.text("content") ?: malformed()
            if ((role != "user" && role != "assistant") || content.isBlank() ||
                message.text("origin") in internalOrigins ||
                message["toolInvocation"] is JsonObject) return@mapNotNull null
            val timestamp = (message["timestamp"] as? JsonPrimitive)?.longOrNull ?: 0L
            ImportedMessage(role == "user", content, timestamp)
        }
        if (messages.isEmpty()) return null
        val title = conversation.text("title").orEmpty().ifBlank { "Polaris 对话" }
        return ImportedChat(title, messages, "polaris:${WorldReading.fingerprint(id)}")
    }

    private fun ZipFile.readJson(path: String, limit: Int): JsonObject? {
        val entry = getEntry(path) ?: return null
        if (entry.isDirectory || entry.size !in 1..limit.toLong()) {
            if (path == CHAT_PATH && entry.size > limit) {
                throw ImportException("这份 Polaris 备份的聊天部分超过 32 MB，可以改用单聊 JSON 分次导入")
            }
            malformed()
        }
        return try {
            val output = ByteArrayOutputStream(minOf(entry.size.toInt(), 128 * 1024))
            val size = getInputStream(entry).use { it.copyToBounded(output, limit.toLong()) }
            val bytes = output.toByteArray()
            if (size != entry.size || CRC32().apply { update(bytes) }.value != entry.crc) malformed()
            Json.parseToJsonElement(bytes.decodeToString(throwOnInvalidSequence = true)) as? JsonObject ?: malformed()
        } catch (_: IOException) { malformed() }
        catch (_: IllegalArgumentException) { malformed() }
    }

    private fun JsonObject.text(key: String): String? =
        (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun malformed(): Nothing = throw ImportException("Polaris 导出文件中的聊天数据不完整或格式不正确，请重新导出")
    private fun noChats(): Nothing = throw ImportException("这份 Polaris 导出里没有可导入的私聊文字")
}
