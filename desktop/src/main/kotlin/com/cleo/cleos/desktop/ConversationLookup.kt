package com.cleo.cleos.desktop

internal data class ChatSearchHit(val message: Message, val excerpt: String)
internal data class ChatMediaHit(val message: Message, val attachment: Attachment)
internal data class GlobalMessageHit(
    val conversationId: String,
    val conversationTitle: String,
    val message: Message,
    val speakerLabel: String,
    val excerpt: String,
)

/** Only the selected conversation's visible body is searched; thoughts and other stores stay out. */
internal fun searchConversation(
    chat: Conversation,
    query: String,
    limit: Int = 50,
    data: DesktopData? = null,
    checkpoint: () -> Unit = {},
): List<ChatSearchHit> {
    val needle = query.trim()
    if (needle.isEmpty() || limit <= 0) return emptyList()
    return buildList {
        for (message in chat.messages.asReversed()) {
            checkpoint()
            if (message.notice) continue
            val text = if (message.mobileLetterId == null) message.text else data?.visibleText(chat, message).orEmpty()
            val match = text.indexOf(needle, ignoreCase = true)
            if (match < 0) continue
            val start = (match - 35).coerceAtLeast(0)
            val end = (start + 180).coerceAtMost(text.length)
            val excerpt = (if (start > 0) "…" else "") + text.substring(start, end).replace('\n', ' ').replace('\r', ' ') + (if (end < text.length) "…" else "")
            add(ChatSearchHit(message, excerpt))
            if (size >= limit.coerceAtMost(100)) break
        }
    }
}

/** Searches visible messages across all conversations in the current library for Ctrl+K quick jump. */
internal fun searchAllConversations(
    data: DesktopData,
    query: String,
    limit: Int = 30,
    checkpoint: () -> Unit = {},
): List<GlobalMessageHit> {
    val needle = query.trim()
    if (needle.isEmpty() || limit <= 0) return emptyList()
    val capped = limit.coerceAtMost(80)
    return buildList {
        val orderedChats = data.conversations.sortedByDescending { it.pinned }
        for (chat in orderedChats) {
            val chatTitle = data.title(chat)
            for (message in chat.messages.asReversed()) {
                checkpoint()
                if (message.notice) continue
                val text = if (message.mobileLetterId == null) message.text else data.visibleText(chat, message)
                val match = text.indexOf(needle, ignoreCase = true)
                if (match < 0) continue
                val start = (match - 28).coerceAtLeast(0)
                val end = (start + 140).coerceAtMost(text.length)
                val excerpt = (if (start > 0) "…" else "") + text.substring(start, end).replace('\n', ' ').replace('\r', ' ') + (if (end < text.length) "…" else "")
                val speaker = if (message.speakerId == Message.USER) {
                    data.userName.ifBlank { "我" }
                } else {
                    message.speakerName.ifBlank { data.companions.find { it.id == message.speakerId }?.name ?: "TA" }
                }
                add(GlobalMessageHit(chat.id, chatTitle, message, speaker, excerpt))
                if (size >= capped) return@buildList
            }
        }
    }
}

internal fun recentConversationMedia(chat: Conversation, limit: Int = 24): List<ChatMediaHit> {
    if (limit <= 0) return emptyList()
    return chat.messages.asReversed().asSequence().filterNot { it.notice }
        .flatMap { message -> message.attachments.asReversed().asSequence().filter { it.kind == "image" || it.kind == "audio" }.map { ChatMediaHit(message, it) } }
        .take(limit.coerceAtMost(100)).toList()
}
