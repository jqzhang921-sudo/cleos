package com.cleo.cleos.data

import com.cleo.cleos.data.db.MessageDao
import java.io.ByteArrayOutputStream

/** Bound ordinary reads before Android copies the row into its SQLite cursor. */
internal object LongChatText {
    const val MAX_INPUT = 32_000
    const val MAX_ROW_TEXT_BYTES = 128 * 1024
    const val PREVIEW_CHARS = 4_000
    const val STORED_PREVIEW = "…（长消息预览，长按可导出全文）"
    const val INPUT_HINT = "单条消息最多 32000 字符，可以分开发，或通过「＋ → 文件」发送。"

    fun isStoredPreview(text: String): Boolean = text.endsWith("\n$STORED_PREVIEW")

    fun preview(text: String): String {
        if (text.length <= PREVIEW_CHARS || isStoredPreview(text)) return text
        val last = PREVIEW_CHARS - if (text[PREVIEW_CHARS - 1].isHighSurrogate() && text[PREVIEW_CHARS].isLowSurrogate()) 1 else 0
        return text.take(last) + "\n" + STORED_PREVIEW
    }

    /** Byte slices preserve Unicode and embedded NULs without fetching an oversized row. */
    suspend fun readOriginal(messages: MessageDao, id: Long): String? {
        val bytes = ByteArrayOutputStream()
        while (true) {
            val part = messages.contentBytes(id, bytes.size() + 1, MAX_ROW_TEXT_BYTES) ?: return null
            bytes.write(part)
            if (part.size < MAX_ROW_TEXT_BYTES) return bytes.toString(Charsets.UTF_8.name())
        }
    }
}
