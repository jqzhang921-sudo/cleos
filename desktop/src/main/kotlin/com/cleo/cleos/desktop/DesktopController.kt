package com.cleo.cleos.desktop

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import kotlinx.coroutines.swing.Swing
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.atomic.AtomicBoolean

private val ManagedDesktopImageRegex = Regex("media/desktop-[a-f0-9-]{36}\\.jpg")

class DesktopController(val store: LocalStore, private val vault: KeyVault, private val client: TextClient = TextClient()) {
    var data by mutableStateOf(store.load()); private set
    var uiPrefs by mutableStateOf(loadUiPrefs(store.directory)); private set
    var busyThread by mutableStateOf<String?>(null); private set
    var activeTa by mutableStateOf<String?>(null); private set
    var sendingLetter by mutableStateOf(false); private set
    var notice by mutableStateOf(""); private set
    var addingImages by mutableStateOf(false); private set
    var draftMentions by mutableStateOf<Map<String, List<String>>>(emptyMap()); private set
    internal val audio = AudioPlayback()
    internal var recorder = VoiceRecorder()
    internal var transcriber: VoiceTranscriber = VoiceClient()
    var transcribing by mutableStateOf(false); private set
    private var transcriptionJob: Job? = null
    private var letterJob: Job? = null
    val mediaBusy get() = addingImages || recorder.state.active || transcribing
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Swing)
    private var generation: Job? = null
    private var draftSave: Job? = null
    private var prefsSave: Job? = null
    private var stopped = AtomicBoolean(false)
    private var closed = false
    val selected get() = data.conversations.find { it.id == data.selectedId } ?: data.conversations.first()

    val selectedMentions: List<String> get() = draftMentions[selected.id].orEmpty()

    fun toggleMention(taId: String) {
        val chat = selected
        if (!chat.group || chat.readOnly || taId !in chat.memberIds) return
        val current = draftMentions[chat.id].orEmpty()
        val updated = if (taId in current) current - taId else current + taId
        draftMentions = if (updated.isEmpty()) draftMentions - chat.id else draftMentions + (chat.id to updated)
    }

    fun clearMentions(chatId: String = selected.id) {
        if (chatId in draftMentions) draftMentions = draftMentions - chatId
    }

    fun setThemeMode(mode: DesktopThemeMode) {
        if (closed) return
        val next = uiPrefs.copy(themeMode = mode.id).normalized()
        if (next == uiPrefs) return
        uiPrefs = next
        saveUiPrefs(store.directory, next)
    }

    fun adjustSidebarWidth(deltaDp: Float) {
        if (closed) return
        val next = uiPrefs.copy(sidebarWidth = (uiPrefs.sidebarWidth + deltaDp.toInt()).coerceIn(188, 380)).normalized()
        if (next == uiPrefs) return
        uiPrefs = next
        prefsSave?.cancel()
        prefsSave = scope.launch { delay(300); saveUiPrefs(store.directory, uiPrefs) }
    }

    // Writes are short and serialized on the UI dispatcher. This prototype never overwrites
    // the phone's database; its separate local library is also guarded by an OS file lock.
    private fun save(): Boolean = if (closed) false else try { store.save(data); true } catch (_: Exception) {
        notice = "本地保存失败，请检查资料库所在磁盘；当前窗口的内容仍保留。"; false
    }

    private fun isMediaReferenced(file: String): Boolean {
        if (data.userAvatar == file) return true
        if (data.companions.any { it.avatar == file || it.userAvatar == file }) return true
        if (data.conversations.any { c ->
                c.draftImages.any { it.file == file } ||
                    c.draftVoice?.file == file ||
                    c.messages.any { m -> m.attachments.any { it.file == file } || m.speakerAvatar == file }
            }
        ) return true
        if (data.desktopDiaries.any { d -> d.blocks.any { it.type == "image" && it.file == file } }) return true
        if (data.desktopFavorites.any { f -> f.parts.any { p -> p.attachments.any { it.file == file } } }) return true
        return false
    }

    private fun cleanupUnreferencedDesktopMedia(candidates: Collection<String?>) {
        candidates.filterNotNull().distinct().forEach { file ->
            if (!isMediaReferenced(file)) {
                if (ManagedDesktopImageRegex.matches(file)) {
                    runCatching { localMedia(store.directory, file)?.let { Files.deleteIfExists(it) } }
                } else if (file.startsWith("media/voice-") && file.endsWith(".wav")) {
                    discardVoiceFile(store.directory, file)
                }
            }
        }
    }

    private fun editChat(id: String, change: (Conversation) -> Conversation) {
        data = data.copy(conversations = data.conversations.map { if (it.id == id) change(it) else it })
    }

    fun select(id: String) {
        if (mediaBusy) {
            notice = "请先完成录音、转写或附件处理，再切换对话。"
            return
        }
        if (data.conversations.any { it.id == id }) {
            if (id != data.selectedId) audio.stop()
            data = data.copy(selectedId = id)
            save()
        }
    }

    fun togglePinConversation(chatId: String) {
        if (busyThread != null || mediaBusy) return
        val target = data.conversations.find { it.id == chatId } ?: return
        val before = data
        editChat(chatId) { it.copy(pinned = !target.pinned) }
        if (!save()) data = before
    }

    fun updateUserProfile(name: String, avatarFile: String?): Boolean {
        if (busyThread != null || mediaBusy) return false
        val cleanName = name.trim().take(40).ifBlank { "我" }
        val oldAvatar = data.userAvatar
        val before = data
        data = data.copy(userName = cleanName, userAvatar = avatarFile)
        if (!save()) {
            data = before
            return false
        }
        if (oldAvatar != avatarFile) cleanupUnreferencedDesktopMedia(listOf(oldAvatar))
        return true
    }

    fun updateCompanionAvatar(taId: String, avatarFile: String?): Boolean {
        if (busyThread != null || mediaBusy) return false
        val current = data.companions.find { it.id == taId } ?: return false
        val oldAvatar = current.avatar
        val before = data
        data = data.copy(companions = data.companions.map { if (it.id == taId) it.copy(avatar = avatarFile) else it })
        if (!save()) {
            data = before
            return false
        }
        if (oldAvatar != avatarFile) cleanupUnreferencedDesktopMedia(listOf(oldAvatar))
        return true
    }

    fun updateCompanionMemories(taId: String, memories: List<ImportedMemory>): Boolean {
        if (busyThread != null || mediaBusy) return false
        if (data.companions.none { it.id == taId }) return false
        val sanitized = memories.mapNotNull { m ->
            val t = m.title.trim().take(200)
            val s = m.summary.trim().take(4000)
            if (t.isEmpty() && s.isEmpty()) null
            else m.copy(
                title = t.ifBlank { s.take(24) },
                summary = s.ifBlank { t },
                details = m.details.map { it.trim().take(2000) }.filter(String::isNotBlank).take(30),
                kind = m.kind.trim().take(40),
            )
        }.take(200)
        val before = data
        data = data.copy(companions = data.companions.map { if (it.id == taId) it.copy(memories = sanitized) else it })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun updateCompanionLore(taId: String, lore: List<ImportedLore>): Boolean {
        if (busyThread != null || mediaBusy) return false
        if (data.companions.none { it.id == taId }) return false
        val sanitized = lore.mapNotNull { entry ->
            val t = entry.title.trim().take(200)
            val c = entry.content.trim().take(16000)
            if (t.isEmpty() && c.isEmpty()) null
            else entry.copy(
                title = t.ifBlank { "未命名设定" },
                content = c,
                keys = entry.keys.map { it.trim().take(80) }.filter(String::isNotBlank).distinct().take(30),
            )
        }.take(500)
        val before = data
        data = data.copy(companions = data.companions.map { if (it.id == taId) it.copy(lore = sanitized) else it })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun updateGroupSharedNotes(chatId: String, notes: List<ImportedMemory>): Boolean {
        if (busyThread != null || mediaBusy) return false
        val target = data.conversations.find { it.id == chatId && it.group } ?: return false
        if (target.readOnly) return false
        val sanitized = notes.mapNotNull { m ->
            val t = m.title.trim().take(200)
            val s = m.summary.trim().take(4000)
            if (t.isEmpty() && s.isEmpty()) null
            else m.copy(title = t.ifBlank { s.take(24) }, summary = s.ifBlank { t }, details = emptyList())
        }.take(200)
        val before = data
        editChat(chatId) { it.copy(sharedNotes = sanitized) }
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    // --- Phase 3: Desktop Native Diaries & Todos ---
    suspend fun importDiaryImage(source: Path): String? = withContext(Dispatchers.IO) {
        addLocalImage(store.directory, source).file
    }

    fun saveDesktopDiary(entry: DesktopDiaryEntry): DesktopDiaryEntry? {
        if (closed) return null
        val cleanTitle = entry.title.trim().take(5000).ifBlank { "无标题日记" }
        val cleanBlocks = entry.blocks.mapNotNull { b ->
            when (b.type) {
                "text" -> b.text.take(200_000).takeIf { it.isNotBlank() }?.let { DesktopDiaryBlock("text", text = it) }
                "image" -> b.file.takeIf { it.startsWith("media/") && safeMediaName(it.removePrefix("media/")) }?.let { DesktopDiaryBlock("image", file = it) }
                else -> null
            }
        }.take(500)
        val normalized = entry.copy(title = cleanTitle, blocks = cleanBlocks, updatedAt = System.currentTimeMillis())
        val previous = data.desktopDiaries.find { it.id == normalized.id }
        val oldImages = previous?.blocks?.filter { it.type == "image" }?.map { it.file }.orEmpty()
        val updatedList = (if (previous != null) {
            data.desktopDiaries.map { if (it.id == normalized.id) normalized else it }
        } else {
            listOf(normalized) + data.desktopDiaries
        }).sortedWith(compareByDescending<DesktopDiaryEntry> { it.day }.thenByDescending { it.updatedAt })

        val before = data
        data = data.copy(desktopDiaries = updatedList)
        if (!save()) {
            data = before
            return null
        }
        cleanupUnreferencedDesktopMedia(oldImages)
        return normalized
    }

    fun deleteDesktopDiary(id: String): Boolean {
        val target = data.desktopDiaries.find { it.id == id } ?: return false
        val images = target.blocks.filter { it.type == "image" }.map { it.file }
        val before = data
        data = data.copy(desktopDiaries = data.desktopDiaries.filterNot { it.id == id })
        if (!save()) {
            data = before
            return false
        }
        cleanupUnreferencedDesktopMedia(images)
        return true
    }

    fun saveDesktopTodo(todo: DesktopTodoItem): DesktopTodoItem? {
        if (closed) return null
        val cleanTitle = todo.title.trim().take(5000)
        if (cleanTitle.isEmpty()) return null
        val normalized = todo.copy(title = cleanTitle, note = todo.note.trim().take(100_000))
        val exists = data.desktopTodos.any { it.id == normalized.id }
        val updatedList = if (exists) {
            data.desktopTodos.map { if (it.id == normalized.id) normalized else it }
        } else {
            listOf(normalized) + data.desktopTodos
        }
        val before = data
        data = data.copy(desktopTodos = updatedList)
        if (!save()) {
            data = before
            return null
        }
        return normalized
    }

    fun toggleDesktopTodo(id: String): Boolean {
        val target = data.desktopTodos.find { it.id == id } ?: return false
        val before = data
        data = data.copy(desktopTodos = data.desktopTodos.map { if (it.id == id) it.copy(done = !it.done) else it })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun deleteDesktopTodo(id: String): Boolean {
        if (data.desktopTodos.none { it.id == id }) return false
        val before = data
        data = data.copy(desktopTodos = data.desktopTodos.filterNot { it.id == id })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    // --- Phase 3: Desktop Native Favorites ---
    fun favoriteMessages(chatId: String, messageIds: List<String>, note: String = ""): DesktopFavoriteItem? {
        val chat = data.conversations.find { it.id == chatId } ?: return null
        val wanted = messageIds.toSet()
        if (wanted.isEmpty()) return null
        val parts = mutableListOf<DesktopFavoritePart>()
        var sawSelected = false
        var skippedSinceLast = false
        for (m in chat.messages) {
            if (m.notice) continue
            if (m.id in wanted) {
                val speaker = if (m.speakerId == Message.USER) {
                    data.userName.ifBlank { "我" }
                } else {
                    m.speakerName.ifBlank { data.companions.find { it.id == m.speakerId }?.name ?: "TA" }
                }
                val visibleWords = if (m.mobileLetterId != null) data.visibleText(chat, m) else m.text
                parts += DesktopFavoritePart(
                    speakerName = speaker.take(200),
                    mine = m.speakerId == Message.USER,
                    at = m.at,
                    text = visibleWords.take(200_000),
                    gapBefore = sawSelected && skippedSinceLast,
                    attachments = m.attachments,
                )
                sawSelected = true
                skippedSinceLast = false
            } else if (sawSelected) {
                skippedSinceLast = true
            }
        }
        if (parts.isEmpty()) return null
        val primaryTaId = chat.memberIds.firstOrNull().orEmpty()
        val ownerName = if (chat.group) data.title(chat) else data.companions.find { it.id == primaryTaId }?.name ?: data.title(chat)
        val item = DesktopFavoriteItem(
            companionId = primaryTaId,
            companionName = ownerName,
            note = note.trim().take(20_000),
            parts = parts.take(500),
            sourceConversationId = chat.id,
            sourceMessageId = chat.messages.firstOrNull { it.id in wanted }?.id,
        )
        val before = data
        data = data.copy(desktopFavorites = listOf(item) + data.desktopFavorites)
        if (!save()) {
            data = before
            return null
        }
        notice = if (parts.size == 1) "已加入收藏，可在左侧「收藏」中查看或补充备注。" else "已合并收藏 ${parts.size} 条对话片段。"
        return item
    }

    fun updateDesktopFavoriteNote(id: String, note: String): Boolean {
        if (data.desktopFavorites.none { it.id == id }) return false
        val before = data
        data = data.copy(desktopFavorites = data.desktopFavorites.map { if (it.id == id) it.copy(note = note.trim().take(20_000)) else it })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun deleteDesktopFavorite(id: String): Boolean {
        val target = data.desktopFavorites.find { it.id == id } ?: return false
        val media = target.parts.flatMap { p -> p.attachments.map { it.file } }
        val before = data
        data = data.copy(desktopFavorites = data.desktopFavorites.filterNot { it.id == id })
        if (!save()) {
            data = before
            return false
        }
        cleanupUnreferencedDesktopMedia(media)
        return true
    }

    // --- Phase 3: Desktop Native Letters ---
    fun saveLetterDraft(existingId: String?, companionId: String, title: String, body: String): DesktopLetterItem? {
        val ta = data.companions.find { it.id == companionId } ?: return null
        val cleanTitle = title.trim().take(200)
        val cleanBody = body.trim().take(200_000)
        if (cleanTitle.isEmpty() && cleanBody.isEmpty()) return null
        val item = DesktopLetterItem(
            id = existingId ?: newId(),
            companionId = ta.id,
            companionName = ta.name,
            mine = true,
            draft = true,
            unread = false,
            title = cleanTitle.ifBlank { cleanBody.lineSequence().firstOrNull()?.take(40) ?: "未命名信件草稿" },
            text = cleanBody,
            at = System.currentTimeMillis(),
        )
        val updated = if (existingId != null && data.desktopLetters.any { it.id == existingId }) {
            data.desktopLetters.map { if (it.id == existingId) item else it }
        } else {
            listOf(item) + data.desktopLetters
        }
        val before = data
        data = data.copy(desktopLetters = updated)
        if (!save()) {
            data = before
            return null
        }
        return item
    }

    fun markDesktopLetterRead(id: String) {
        val target = data.desktopLetters.find { it.id == id } ?: return
        if (!target.unread) return
        val before = data
        data = data.copy(desktopLetters = data.desktopLetters.map { if (it.id == id) it.copy(unread = false) else it })
        if (!save()) data = before
    }

    fun deleteDesktopLetter(id: String): Boolean {
        if (data.desktopLetters.none { it.id == id }) return false
        val before = data
        data = data.copy(desktopLetters = data.desktopLetters.filterNot { it.id == id })
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun sendDesktopLetter(
        draftId: String?,
        companionId: String,
        title: String,
        body: String,
        onResult: (sent: DesktopLetterItem?, reply: DesktopLetterItem?, error: String) -> Unit = { _, _, _ -> },
    ) {
        if (sendingLetter || busyThread != null) {
            onResult(null, null, "请等待当前回复或寄信完成后再寄出。")
            return
        }
        val ta = data.companions.find { it.id == companionId }
        if (ta == null) {
            onResult(null, null, "请选择收信的 TA。")
            return
        }
        if (!hasKey(ta) || ta.endpoint.model.isBlank()) {
            onResult(null, null, "请先在「角色与模型设置」中为 ${ta.name} 配置模型和 API Key。")
            return
        }
        val cleanBody = body.trim().take(200_000)
        if (cleanBody.isEmpty()) {
            onResult(null, null, "请先写下信件正文。")
            return
        }
        val cleanTitle = title.trim().take(200).ifBlank { cleanBody.lineSequence().firstOrNull { it.isNotBlank() }?.take(40) ?: "给 ${ta.name} 的信" }
        val outgoing = DesktopLetterItem(
            id = draftId ?: newId(),
            companionId = ta.id,
            companionName = ta.name,
            mine = true,
            draft = false,
            unread = false,
            title = cleanTitle,
            text = cleanBody,
            at = System.currentTimeMillis(),
        )
        val withoutDraft = if (draftId != null) data.desktopLetters.filterNot { it.id == draftId } else data.desktopLetters
        val before = data
        data = data.copy(desktopLetters = listOf(outgoing) + withoutDraft)
        if (!save()) {
            data = before
            onResult(null, null, "信件保存失败，请检查磁盘空间。")
            return
        }

        sendingLetter = true
        letterJob = scope.launch {
            try {
                val promptMessages = buildLetterReplyPrompt(data, ta, cleanTitle, cleanBody)
                val collected = StringBuilder()
                client.stream(ta.endpoint, vault.get(ta.endpoint.baseUrl), promptMessages, store.directory, deepThinking = false)
                    .collect { ev ->
                        if (ev is TextEvent.Text) collected.append(ev.value)
                    }
                val rawReply = collected.toString().trim()
                if (rawReply.isEmpty()) throw TextFailure("${ta.name} 暂时没有写出回信正文，你的去信已保存在信箱中。")
                val lines = rawReply.lines()
                val firstNonBlankIdx = lines.indexOfFirst { it.isNotBlank() }
                val parsedTitle: String
                val parsedBody: String
                if (firstNonBlankIdx >= 0 && lines.drop(firstNonBlankIdx + 1).any { it.isNotBlank() } && lines[firstNonBlankIdx].trim().length <= 60) {
                    parsedTitle = lines[firstNonBlankIdx].trim().removePrefix("标题：").removePrefix("#").trim().ifBlank { "${ta.name} 的回信" }
                    parsedBody = lines.drop(firstNonBlankIdx + 1).joinToString("\n").trim()
                } else {
                    parsedTitle = "${ta.name} 的回信"
                    parsedBody = rawReply
                }
                val replyItem = DesktopLetterItem(
                    companionId = ta.id,
                    companionName = ta.name,
                    mine = false,
                    draft = false,
                    unread = true,
                    title = parsedTitle.take(200),
                    text = parsedBody.take(200_000),
                    at = System.currentTimeMillis(),
                )
                data = data.copy(desktopLetters = listOf(replyItem) + data.desktopLetters)
                save()
                onResult(outgoing, replyItem, "")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errMsg = (e as? TextFailure)?.message ?: "寄信成功，但等待 ${ta.name} 回信时连接中断；去信已保留在信箱。"
                onResult(outgoing, null, errMsg)
            } finally {
                sendingLetter = false
            }
        }
    }

    fun deleteCompanion(taId: String): Boolean {
        if (busyThread != null || mediaBusy || data.companions.size <= 1) return false
        val removed = data.companions.find { it.id == taId } ?: return false
        val remainingCompanions = data.companions.filterNot { it.id == taId }
        if (remainingCompanions.isEmpty()) return false
        val updatedConversations = data.conversations.mapNotNull { c ->
            if (!c.group) {
                if (taId in c.memberIds) null else c
            } else {
                val nextMembers = c.memberIds.filterNot { it == taId }
                val attributedMessages = c.messages.map { m ->
                    if (m.speakerId == taId && m.speakerName.isBlank()) {
                        m.copy(speakerName = removed.name, speakerAvatar = m.speakerAvatar ?: removed.avatar)
                    } else m
                }
                if (nextMembers.size < 2 && attributedMessages.isEmpty()) null
                else c.copy(
                    memberIds = nextMembers,
                    messages = attributedMessages,
                    readOnly = c.readOnly || nextMembers.size < 2,
                )
            }
        }.ifEmpty {
            listOf(Conversation(memberIds = listOf(remainingCompanions.first().id)))
        }
        val nextSelected = if (updatedConversations.any { it.id == data.selectedId }) {
            data.selectedId
        } else {
            updatedConversations.first().id
        }
        val before = data
        audio.stop()
        data = data.copy(
            companions = remainingCompanions,
            conversations = updatedConversations,
            selectedId = nextSelected,
        )
        if (!save()) {
            data = before
            return false
        }
        draftMentions = draftMentions.mapValues { (_, ids) -> ids.filterNot { it == taId } }.filterValues { it.isNotEmpty() }
        cleanupUnreferencedDesktopMedia(listOf(removed.avatar, removed.userAvatar))
        return true
    }

    fun saveEndpointPreset(label: String, endpoint: Endpoint): Boolean {
        val cleanLabel = label.trim().take(60)
        if (cleanLabel.isBlank()) return false
        try {
            chatUrl(endpoint)
            if (endpoint.model.isBlank()) return false
        } catch (_: Exception) {
            return false
        }
        val existing = data.savedEndpoints.find { it.label.equals(cleanLabel, ignoreCase = true) }
        val updatedList = if (existing != null) {
            data.savedEndpoints.map { if (it.id == existing.id) it.copy(label = cleanLabel, endpoint = endpoint) else it }
        } else {
            (data.savedEndpoints + SavedEndpoint(label = cleanLabel, endpoint = endpoint)).takeLast(24)
        }
        val before = data
        data = data.copy(savedEndpoints = updatedList)
        if (!save()) {
            data = before
            return false
        }
        return true
    }

    fun deleteEndpointPreset(id: String) {
        if (data.savedEndpoints.none { it.id == id }) return
        val before = data
        data = data.copy(savedEndpoints = data.savedEndpoints.filterNot { it.id == id })
        if (!save()) data = before
    }

    suspend fun probeEndpoint(endpoint: Endpoint, typedKey: String): Long {
        val effectiveKey = typedKey.trim().ifBlank { runCatching { vault.get(endpoint.baseUrl) }.getOrDefault("") }
        return client.testConnection(endpoint, effectiveKey)
    }

    suspend fun listEndpointModels(endpoint: Endpoint, typedKey: String): ModelListResult {
        val effectiveKey = typedKey.trim().ifBlank { runCatching { vault.get(endpoint.baseUrl) }.getOrDefault("") }
        return client.fetchModels(endpoint, effectiveKey)
    }

    fun draft(text: String) {
        editChat(selected.id) { it.copy(draft = text) }
        draftSave?.cancel(); draftSave = scope.launch { delay(400); save() }
    }
    fun clearNotice() { notice = "" }
    fun imagePickerFailed() { notice = "图片选择窗口暂时无法打开，请稍后重试。" }
    fun imageInputProblem(message: String) { notice = message }
    suspend fun attachImages(paths: List<Path>) = attachOffer(ImageOffer.Files(paths))
    internal suspend fun attachOffer(offer: ImageOffer, conversationId: String = selected.id) {
        if (closed || busyThread != null || mediaBusy || selected.readOnly) return
        if (conversationId != selected.id) { notice = "对话已经切换，请在当前对话里重新添加图片。"; return }
        val id = selected.id
        if (offer.count == 0) return
        if (offer.count + selected.draftImages.size > 4) { notice = "每条消息最多附 4 张图片。"; return }
        addingImages = true
        val added = mutableListOf<Attachment>()
        var committed = false
        try {
            when (offer) {
                is ImageOffer.Files -> for (path in offer.paths) { withContext(Dispatchers.IO) { added += addLocalImage(store.directory, path) } }
                is ImageOffer.Pixels -> withContext(Dispatchers.IO) { added += addRasterImage(store.directory, offer.image) }
            }
            if (!closed) {
                val before = data
                editChat(id) { it.copy(draftImages = it.draftImages + added) }
                if (save()) committed = true else data = before
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            notice = (e as? TextFailure)?.message ?: "图片没有添加成功，原文件未更改。"
        } finally {
            if (!committed) withContext(NonCancellable + Dispatchers.IO) {
                added.forEach { a -> localMedia(store.directory, a.file)?.let { Files.deleteIfExists(it) } }
            }
            addingImages = false
        }
    }

    fun removeDraftImage(file: String) {
        if (mediaBusy || busyThread != null) return
        val before = data
        editChat(selected.id) { it.copy(draftImages = it.draftImages.filterNot { a -> a.file == file }) }
        if (!save()) { data = before; return }
        cleanupUnreferencedDesktopMedia(listOf(file))
    }

    fun addCompanion(name: String): DesktopTa {
        val ta = DesktopTa(name = name.trim().ifBlank { "TA" }, tone = data.companions.size % 5)
        val chat = Conversation(memberIds = listOf(ta.id))
        data = data.copy(companions = data.companions + ta, conversations = data.conversations + chat, selectedId = chat.id)
        save(); return ta
    }

    fun createGroup(name: String, ids: List<String>): Boolean {
        if (busyThread != null || mediaBusy || ids.distinct().size !in 2..4 || ids.any { id -> data.companions.none { it.id == id } }) return false
        val chat = Conversation(title = name.trim().ifBlank { "一起聊聊" }, memberIds = ids.distinct(), group = true)
        data = data.copy(conversations = data.conversations + chat, selectedId = chat.id)
        return save()
    }

    fun deleteMessage(chatId: String, messageId: String) {
        if (busyThread != null || mediaBusy) return
        val target = data.conversations.find { it.id == chatId } ?: return
        val msg = target.messages.find { it.id == messageId } ?: return
        if (target.readOnly) return
        val before = data
        editChat(chatId) { c -> c.copy(messages = c.messages.filterNot { it.id == messageId }) }
        if (!save()) {
            data = before
            return
        }
        cleanupUnreferencedDesktopMedia(msg.attachments.map { it.file })
    }

    fun clearConversation(chatId: String) {
        if (busyThread != null || mediaBusy) return
        val target = data.conversations.find { it.id == chatId } ?: return
        if (target.readOnly || target.messages.isEmpty()) return
        val files = target.messages.flatMap { m -> m.attachments.map { it.file } }
        val before = data
        audio.stop()
        editChat(chatId) { c -> c.copy(messages = emptyList()) }
        if (!save()) {
            data = before
            return
        }
        cleanupUnreferencedDesktopMedia(files)
    }

    fun deleteConversation(chatId: String) {
        if (busyThread != null || mediaBusy || data.conversations.size <= 1) return
        val target = data.conversations.find { it.id == chatId } ?: return
        val remaining = data.conversations.filterNot { it.id == chatId }
        if (remaining.isEmpty()) return
        val nextSelected = if (data.selectedId == chatId) remaining.first().id else data.selectedId
        val files = target.messages.flatMap { m -> m.attachments.map { it.file } } + target.draftImages.map { it.file }
        val before = data
        audio.stop()
        data = data.copy(conversations = remaining, selectedId = nextSelected)
        if (!save()) {
            data = before
            return
        }
        clearMentions(chatId)
        cleanupUnreferencedDesktopMedia(files)
    }

    fun hasKey(ta: DesktopTa): Boolean = runCatching { vault.get(ta.endpoint.baseUrl).isNotBlank() }.getOrDefault(false)

    fun configure(ta: DesktopTa, newKey: String, removeKey: Boolean): Boolean {
        if (busyThread != null || mediaBusy) { notice = "请先完成回复、录音或转写，再修改模型。"; return false }
        val oldAvatar = data.companions.find { it.id == ta.id }?.avatar
        return try {
            chatUrl(ta.endpoint)
            require(ta.endpoint.model.isNotBlank()) { "请填写模型名。" }
            if (newKey.isNotBlank() || removeKey) vault.put(ta.endpoint.baseUrl, if (removeKey) "" else newKey)
            data = data.copy(companions = data.companions.map { if (it.id == ta.id) ta.copy(contextLimit = ta.contextLimit.coerceIn(4, 200)) else it })
            save().also {
                if (it) {
                    notice = ""
                    if (oldAvatar != ta.avatar) cleanupUnreferencedDesktopMedia(listOf(oldAvatar))
                }
            }
        } catch (e: TextFailure) { notice = e.message.orEmpty(); false }
        catch (_: Exception) { notice = "配置未保存，请检查模型名、接口地址或 Windows 密钥存储。"; false }
    }

    fun notes(id: String, text: String) {
        data = data.copy(companions = data.companions.map { if (it.id == id) it.copy(notes = text) else it }); save()
    }

    fun hasVoiceKey() = runCatching { vault.get(voiceKeyAddress(data.transcription.baseUrl)).isNotBlank() }.getOrDefault(false)

    fun configureVoice(settings: TranscriptionSettings, key: String, remove: Boolean): Boolean {
        if (mediaBusy || busyThread != null) return false
        return try {
            transcriptionUrl(settings)
            if (settings.model.isBlank()) throw TextFailure("请填写语音转文字的模型名。")
            if (key.isNotBlank() || remove) vault.put(voiceKeyAddress(settings.baseUrl), if (remove) "" else key.trim())
            val before = data; data = data.copy(transcription = settings)
            if (save()) { notice = ""; true } else { data = before; false }
        } catch (e: TextFailure) { notice = e.message.orEmpty(); false }
        catch (_: Exception) { notice = "语音配置未保存，请检查地址、模型名或密钥存储。"; false }
    }

    fun startRecording() {
        if (closed || busyThread != null || mediaBusy || selected.readOnly || selected.draftVoice != null) return
        audio.stop(); notice = ""; val id = selected.id
        recorder.start(store.directory, id) { draft ->
            if (closed) { draft?.let { discardVoiceFile(store.directory, it.file) }; return@start }
            if (draft == null) { notice = recorder.state.error; return@start }
            val before = data; editChat(id) { it.copy(draftVoice = draft) }
            if (!save()) { data = before; discardVoiceFile(store.directory, draft.file) }
        }
    }

    fun stopRecording(discard: Boolean = false) = recorder.stop(discard)

    fun voiceTranscript(text: String) {
        if (transcribing) return
        editChat(selected.id) { it.copy(draftVoice = it.draftVoice?.copy(transcript = text.take(20000))) }
        draftSave?.cancel(); draftSave = scope.launch { delay(400); save() }
    }

    fun removeVoice() {
        if (mediaBusy || busyThread != null) return
        val file = selected.draftVoice?.file ?: return
        audio.stop(); val before = data; editChat(selected.id) { it.copy(draftVoice = null) }
        if (!save()) { data = before; return }
        cleanupUnreferencedDesktopMedia(listOf(file))
    }

    fun cancelTranscription() { transcriptionJob?.cancel() }

    fun transcribeVoice() {
        if (closed || busyThread != null || mediaBusy || selected.readOnly) return
        val draft = selected.draftVoice ?: return; val id = selected.id; val settings = data.transcription
        val file = localMedia(store.directory, draft.file)
        if (file == null) { notice = "录音文件暂时找不到，文字草稿保留。"; return }
        val key = runCatching { vault.get(voiceKeyAddress(settings.baseUrl)) }.getOrDefault("")
        try {
            transcriptionUrl(settings)
            if (settings.model.isBlank() || key.isBlank()) throw TextFailure("请先到「设置 → 语音转文字」配置接口、模型和 Key。")
        } catch (e: TextFailure) { notice = e.message.orEmpty(); return }
        notice = ""; transcribing = true
        transcriptionJob = scope.launch {
            try {
                val text = transcriber.transcribe(settings, key, file).trim()
                if (text.isBlank() || text.length > 20000) throw TextFailure("转写没有可用文字或超过长度上限，录音草稿保留。")
                if (!closed && data.conversations.find { it.id == id }?.draftVoice?.file == draft.file) {
                    editChat(id) { it.copy(draftVoice = it.draftVoice?.copy(transcript = text)) }; save()
                }
            } catch (e: CancellationException) { if (!closed) notice = "已取消转写，录音草稿保留。"; throw e }
            catch (e: Exception) { notice = (e as? TextFailure)?.message ?: "转写未完成，录音草稿保留，可重试或自行填写。" }
            finally { transcribing = false }
        }
    }

    fun renameGroup(name: String) { editChat(selected.id) { it.copy(title = name.trim().ifBlank { "一起聊聊" }) }; save() }
    fun stop() { stopped.set(true); generation?.cancel() }

    fun send() {
        if (busyThread != null || mediaBusy || (selected.draft.isBlank() && selected.draftImages.isEmpty() && selected.draftVoice == null)) return
        if (selected.readOnly) { notice = "这个群保留为只读历史，已离开的成员不会重新加入。"; return }
        val chat = selected
        if (chat.draftVoice != null && chat.draftVoice.transcript.isNullOrBlank()) {
            notice = "请先转写录音或填写对应文字，再确认发送。"; return
        }
        val allTas = chat.memberIds.mapNotNull { id -> data.companions.find { it.id == id } }
        val explicitMentions = draftMentions[chat.id].orEmpty()
        val combinedText = buildString {
            val mentionPrefix = explicitMentions
                .mapNotNull { id -> allTas.find { it.id == id }?.name }
                .filter { name -> !chat.draft.contains("@$name", ignoreCase = true) }
                .joinToString(" ") { "@$it" }
            val typedPart = listOfNotNull(
                mentionPrefix.takeIf(String::isNotBlank),
                chat.draft.trim().takeIf(String::isNotBlank),
            ).joinToString(" ")
            val finalWords = listOfNotNull(
                typedPart.takeIf(String::isNotBlank),
                chat.draftVoice?.transcript?.trim()?.takeIf(String::isNotBlank),
            ).joinToString("\n")
            append(finalWords)
        }
        val (targets, wasMentioned) = if (chat.group) resolveGroupTargets(allTas, combinedText, explicitMentions) else (allTas to false)

        if (chat.draftImages.isNotEmpty() && targets.none { it.endpoint.supportsImages }) {
            notice = "这段对话的模型尚未开启看图。请在角色与模型设置确认模型支持后开启，或移除图片再发送文字。"; return
        }
        if (targets.any { !hasKey(it) || it.endpoint.model.isBlank() }) {
            notice = "请先为${targets.filter { !hasKey(it) || it.endpoint.model.isBlank() }.joinToString("、") { it.name }}配置模型和 API Key。"
            return
        }
        val before = data
        editChat(chat.id) {
            it.copy(
                draft = "",
                draftImages = emptyList(),
                draftVoice = null,
                messages = it.messages + Message(
                    text = combinedText,
                    attachments = it.draftImages + listOfNotNull(
                        it.draftVoice?.let { voice -> Attachment(voice.file, "audio", "语音 · ${voice.millis / 1000.0} 秒") },
                    ),
                ),
            )
        }
        if (!save()) { data = before; return }
        clearMentions(chat.id)
        val mentionedNames = if (wasMentioned) targets.map { it.name } else emptyList()
        stopped = AtomicBoolean(false); busyThread = chat.id
        generation = scope.launch {
            try { for (ta in targets) { ensureActive(); reply(chat.id, ta, mentionedNames) } }
            finally { withContext(NonCancellable) { activeTa = null; busyThread = null; save() } }
        }
    }

    fun retry(messageId: String) {
        if (busyThread != null || mediaBusy || selected.readOnly) return
        val chat = selected
        val index = chat.messages.indexOfFirst { it.id == messageId }
        if (index < 0 || index != chat.messages.lastIndex) { notice = "目前只支持重试最后一条回复，避免改写后续对话。"; return }
        val old = chat.messages[index]
        if (old.mobileLetterId != null) return
        val ta = data.companions.find { it.id == old.speakerId } ?: return
        if (!hasKey(ta)) { notice = "请先填写这位 TA 的 API Key。"; return }
        stopped = AtomicBoolean(false); busyThread = chat.id
        generation = scope.launch {
            try { reply(chat.id, ta) }
            finally { withContext(NonCancellable) { activeTa = null; busyThread = null; save() } }
        }
    }

    private suspend fun reply(chatId: String, ta: DesktopTa, mentionedNames: List<String> = emptyList()) {
        activeTa = ta.name
        val chat = data.conversations.first { it.id == chatId }
        val messages = prompt(data, chat, ta, mentionedNames)
        val response = Message(speakerId = ta.id, status = "streaming")
        editChat(chatId) { it.copy(messages = it.messages + response) }; save()
        fun update(change: (Message) -> Message) = editChat(chatId) { c -> c.copy(messages = c.messages.map { if (it.id == response.id) change(it) else it }) }
        var lastSave = 0L
        try {
            client.stream(ta.endpoint, vault.get(ta.endpoint.baseUrl), messages, store.directory, deepThinking = ta.deepThinking).collect { event ->
                update { m ->
                    when (event) {
                        is TextEvent.Text -> m.copy(text = m.text + event.value)
                        is TextEvent.Thought -> m.copy(reasoning = m.reasoning + event.value)
                    }
                }
                if (System.currentTimeMillis() - lastSave > 350) { save(); lastSave = System.currentTimeMillis() }
            }
            update { if (it.text.isBlank()) it.copy(status = "error", error = "模型只返回了思考内容，没有收到正文。") else it.copy(status = "complete") }
        } catch (e: CancellationException) {
            update { it.copy(status = "interrupted", error = if (stopped.get()) "已停止，收到的内容已保留。" else "回复中断，收到的内容已保留。") }; throw e
        } catch (e: Exception) {
            val text = when (e) {
                is TextFailure -> e.message.orEmpty()
                is SocketTimeoutException -> "接口等待超时，收到的内容已保留。"
                is UnknownHostException -> "暂时找不到服务器，请检查网络和接口地址。"
                is IOException -> "网络连接中断，收到的内容已保留。"
                else -> "这次回复未能完成，请检查配置后重试。"
            }
            update { it.copy(status = "error", error = text) }
        } finally { save() }
    }

    fun close() {
        stop(); letterJob?.cancel(); recorder.close(); audio.close(); transcriptionJob?.cancel(); draftSave?.cancel(); prefsSave?.cancel()
        save(); closed = true; scope.cancel(); store.close()
    }
}
