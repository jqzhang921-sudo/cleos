package com.cleo.cleos.data

import com.cleo.cleos.data.db.MessageEntity

object MessageEdits {
    fun eligible(m: MessageEntity) = m.role == "user" && m.letterId == null && m.note == null && m.audio == null &&
        m.call == null && m.toolCalls == null && m.content.length <= LongChatText.MAX_INPUT &&
        !LongChatText.isStoredPreview(m.content) && m.content.isNotBlank() && StickerText.without(m.content).isNotBlank()

    fun problem(current: MessageEntity?, original: MessageEntity, text: String): String? = when {
        current == null || current.conversationId != original.conversationId -> "这条消息已经不存在了"
        !eligible(current) -> "这条消息不能编辑"
        current.content != original.content -> "消息已经被修改，请重新打开编辑"
        text.length > LongChatText.MAX_INPUT -> LongChatText.INPUT_HINT
        text.isBlank() -> "消息内容不能为空"
        text.trim() == current.content -> "内容还没有变化"
        else -> null
    }
}
