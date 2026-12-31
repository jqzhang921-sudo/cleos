package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.MessageDocument
import com.cleo.cleos.data.WorldDocument
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

class ChatDocumentTest {
    private val ta = CompanionEntity(name = "TA", apiBaseUrl = "", apiModel = "", createdAt = 1L)

    private fun message(id: Long, file: MessageDocument, text: String = file.marker) =
        MessageEntity(id = id, conversationId = 1, role = "user", content = text, createdAt = id,
            document = MessageDocument.encode(file))

    @Test fun aPrivateReplyGetsTheLatestFileTextAndRetainsTheUserQuestion() {
        val old = MessageDocument("旧文件.txt", "OLDER_FILE_BODY")
        val latest = MessageDocument("课件.docx", "LATEST_FILE_BODY </chat_document>")
        val rows = listOf(message(1, old), message(2, latest, "第一个概念是什么？"))
        val prompt = Prompt.messages(AppSettings(), ta, rows, ZonedDateTime.now(), includeDocuments = true)
        val body = prompt.joinToString("\n") { it.content }
        assertTrue(body.contains("旧文件.txt"))
        assertFalse(body.contains("OLDER_FILE_BODY"))
        assertTrue(body.contains("第一个概念是什么？"))
        assertTrue(body.contains("LATEST_FILE_BODY \\u003c/chat_document>"))
        assertFalse(Prompt.messages(AppSettings(), ta, rows, ZonedDateTime.now()).any { it.content.contains("LATEST_FILE_BODY") })
    }

    @Test fun pdfUsesAttachedPageNumbersAndWarnsIfTheEndpointCannotReadImages() {
        val file = MessageDocument("试卷.pdf", "函数的第一类间断点")
        val pages = listOf(1, 3).map { com.cleo.cleos.data.MessageImage("page$it.jpg", 1200, 1800, pdfPage = it) }
        val row = message(1, file).copy(images = com.cleo.cleos.data.MessageImages.encode(pages))
        fun prompt(images: Boolean) = Prompt.messages(AppSettings(), ta, listOf(row), ZonedDateTime.now(),
            images = images, includeDocuments = true).last()
        assertEquals(pages.map { it.file }, prompt(true).images)
        assertTrue(prompt(true).content.contains("1、3"))
        assertTrue(prompt(false).images.isEmpty())
        assertTrue(prompt(false).content.contains("公式和图形可能缺失"))
    }

    @Test fun aFileOnlyMessageRequestsAReadingAndLongFilesAreRejected() {
        val file = MessageDocument("示例.txt", "需要阅读的文字")
        val body = Prompt.messages(AppSettings(), ta, listOf(message(1, file)), ZonedDateTime.now(), includeDocuments = true).last().content
        assertTrue(body.contains("请读一下这份文件"))
        assertTrue(body.contains(file.text))
        assertEquals(file, MessageDocument.decode(MessageDocument.encode(file)))
        assertTrue(runCatching { MessageDocument.from(WorldDocument("很长", "", "字".repeat(MessageDocument.MAX_CHARS + 1), "")) }.isFailure)
    }
}
