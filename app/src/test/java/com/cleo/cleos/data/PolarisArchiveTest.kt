package com.cleo.cleos.data

import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PolarisArchiveTest {
    @get:Rule val temp = TemporaryFolder()

    @Test fun zipReadsDirectChatsAndUsesTheSameIdentityAsSingleExport() {
        val single = ForeignFile.read("""{
            "conversationId":"alpha","title":"第一段","exportedAt":"2026-11-29T02:00:00.000Z","messages":$dialogue
        }""").chats.single()
        val archive = requireNotNull(readZip("""{"conversations":[
            {"id":"alpha","title":"第一段","kind":"direct","messages":$dialogue},
            {"id":"beta","title":"第二段","messages":$dialogue},
            {"id":"group","title":"群聊","kind":"group","messages":$dialogue}
        ]}"""))
        assertEquals(listOf("第一段", "第二段"), archive.map { it.title })
        assertEquals(single, archive.first())
        assertEquals(listOf(ImportedMessage(true, "下雨了", 1720000000001),
            ImportedMessage(false, "我带了伞", 1720000000002)), single.messages)
        assertTrue(single.sourceKey.orEmpty().startsWith("polaris:"))
    }

    @Test fun zipSkipsInternalRowsAndRejectsInvalidRecognizedFiles() {
        val conversations = """{"conversations":[{"id":"alpha","messages":[
            {"role":"assistant","content":"工具结果","origin":"tool-runtime"},
            {"role":"assistant","content":"工具动作","toolInvocation":{"id":"x"}},
            {"role":"user","content":"正文"}
        ]}]}"""
        assertEquals(listOf(ImportedMessage(true, "正文", 0)),
            requireNotNull(readZip(conversations)).single().messages)
        assertThrows(ImportException::class.java) { readZip(conversations, version = 2) }
        assertThrows(ImportException::class.java) { readZip(null) }
        assertThrows(ImportException::class.java) { readZip("""{"conversations":[{}]}""") }
        assertNull(readZip(conversations, format = "other"))
    }

    @Test fun markdownArchiveIsNotImportedAsMemories() {
        val error = assertThrows(ImportException::class.java) {
            ForeignFile.read("# Polaris 聊天记录\n\n- 导出范围：全部直聊\n\n## 1. 第一段\n")
        }
        assertTrue(error.message.orEmpty().contains("Polaris"))
    }

    private val dialogue = """[
        {"id":"s","role":"system","content":"系统说明","timestamp":1720000000000},
        {"id":"u","role":"user","content":"下雨了","timestamp":1720000000001},
        {"id":"a","role":"assistant","content":"我带了伞","timestamp":1720000000002,"assistantName":"小雨"}
    ]"""

    private fun readZip(chat: String?, version: Int = 1, format: String = "polaris-export"): List<ImportedChat>? {
        val file = temp.newFile()
        val entries = mutableMapOf(
            "runtime.json" to """{"unused":"ignored"}""",
            "manifest.json" to """{"format":"$format","version":$version,"stores":{"chat":"stores/chat.json"}}""",
        )
        if (chat != null) entries["stores/chat.json"] = chat
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, body) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(body.encodeToByteArray())
                zip.closeEntry()
            }
        }
        return PolarisArchive.readIfPresent(file)
    }
}
