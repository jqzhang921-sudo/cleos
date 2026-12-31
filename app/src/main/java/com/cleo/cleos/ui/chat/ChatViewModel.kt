package com.cleo.cleos.ui.chat

import com.cleo.cleos.ai.realtimeUrl
import com.cleo.cleos.ai.Voice
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.CHATGPT_ROUTE
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.Recap
import com.cleo.cleos.data.MessageAudio
import com.cleo.cleos.ai.Prompt
import com.cleo.cleos.ai.Speech
import com.cleo.cleos.ai.StreamingReply
import com.cleo.cleos.data.renderPdfPages
import com.cleo.cleos.data.MessageImage
import com.cleo.cleos.data.MessageQuote
import com.cleo.cleos.data.MessageQuotes
import com.cleo.cleos.data.Pats
import com.cleo.cleos.data.RoleplayScene
import com.cleo.cleos.data.PickedSticker
import com.cleo.cleos.data.PickedImageTooLarge
import com.cleo.cleos.data.StickerException
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.StickerEntity
import java.io.FileNotFoundException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class PreparedChat internal constructor(
    internal val rows: List<ChatRow>,
    internal val calls: Set<Long>,
    internal val lastPat: MessageEntity?,
)

data class ChatUiState(
    val conversationId: Long? = null,
    val messages: List<MessageEntity> = emptyList(),
    val versions: List<com.cleo.cleos.data.db.ChatVersionEntity> = emptyList(),
    /** What to draw live below the stored messages; text already stored is blanked out. */
    val streaming: StreamingReply? = null,
    /** A reply is under way here (the stop button), including while its tools run. */
    val replying: Boolean = false,
    val hasApiKey: Boolean = true,
    val usesChatGpt: Boolean = false,
    val callModelReady: Boolean = true,
    /** The TA this conversation is with. */
    val companionId: Long = 0,
    val aiName: String = "",
    val userName: String = "",
    val aiAvatar: String? = null,
    val aiAvatarEmoji: String? = null,
    val userAvatar: String? = null,
    val chatAvatars: Boolean = false,
    val avatarEachMessage: Boolean = false,
    /** How big the chat's text is (ChatType). */
    val chatTextSize: Int = ChatType.DEFAULT,
    /** 拍一拍 (Pats): the verb, what follows the TA's name, and whether the phone buzzes. */
    val patVerb: String = Pats.VERB,
    val patSuffix: String = "",
    val patBuzz: Boolean = true,
    val model: String = "",
    val canSearchWeb: Boolean = false,
    /** What the TA keeps of the messages no longer sent verbatim. */
    val recap: String? = null,
    /** The last message folded into [recap]: its time and id. */
    val recapUntil: Pair<Long, Long>? = null,
    val autoLore: Boolean = false,
    val roleplay: Boolean = false,
    val scene: RoleplayScene = RoleplayScene.EMPTY,
    /** Voice messages being turned into text. */
    val transcribing: Set<Long> = emptySet(),
    /** A transcription service is set up, so the microphone can be used. */
    val voiceReady: Boolean = false,
    val videoHint: String = "",
    val largeVideoHint: String = "",
    val nativeMediaReady: Boolean = false,
    val nativeCallReady: Boolean = false,
    /** The TA has a voice (TA 的声音), so it can talk on the phone. */
    val speechReady: Boolean = false,
    val loaded: Boolean = false,
    val prepared: PreparedChat? = null,
)

/** A sticker in the naming dialog: a picture just picked, or one already in the collection. */
sealed interface StickerDraft {
    data class New(val picked: PickedSticker) : StickerDraft

    data class Edit(val sticker: StickerEntity) : StickerDraft
}

class ChatViewModel(private val c: AppContainer) : ViewModel() {
    private val conversationId = MutableStateFlow<Long?>(null)

    private fun modelConnection(url: String) = if (url == CHATGPT_ROUTE) {
        c.chatGptAccount.profiles.map { it.active?.hasPlan == true }
    } else c.secrets.hasKey(url)

    init {
        // The conversation shown is always the current TA's: switching TA opens their latest.
        viewModelScope.launch {
            combine(c.settings.currentConversation, c.companions.current.map { it.id }.distinctUntilChanged()) { remembered, ta ->
                remembered to ta
            }.collect { (remembered, ta) ->
                val id = c.chat.resolveConversation(remembered, ta)
                if (id != remembered) c.settings.setCurrentConversation(id)
                // A quote belongs to the conversation it was picked in, and typing to the one it was typed in.
                conversationId.value?.takeIf { it != id }?.let {
                    quoting = null
                    c.chat.typing(it, false)
                }
                conversationId.value = id
            }
        }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val state: StateFlow<ChatUiState> = conversationId.filterNotNull().flatMapLatest { id ->
        // The TA of the conversation on screen. Right after a switch that is still the
        // previous TA, until their latest conversation has been found.
        // This cache belongs to one collection of one conversation. Streaming updates reuse it.
        var previousMessages: List<MessageEntity>? = null
        var previousOptions: Triple<Pair<Long, Long>?, Boolean, Pair<Boolean, Boolean>>? = null
        var prepared: PreparedChat? = null
        val here = combine(c.db.conversations().observe(id), c.companions.all) { conversation, list ->
            (list.firstOrNull { it.id == conversation?.companionId } ?: list.firstOrNull())?.let { conversation to it }
        }.filterNotNull()
        combine(
            combine(c.db.messages().observe(id), c.db.chatVersions().observe(id)) { messages, versions -> messages to versions },
            combine(c.chat.streaming, c.chat.transcribing, c.chat.revising) { streaming, transcribing, revising ->
                Triple(streaming, transcribing, revising)
            },
            here,
            here.map { (_, ta) -> ta.apiBaseUrl to ta.modelFor(heard = true).baseUrl }.distinctUntilChanged().flatMapLatest { (chat, call) ->
                val chatReady = modelConnection(chat)
                if (chat == call) chatReady.map { it to it }
                else combine(chatReady, modelConnection(call)) { textReady, callReady -> textReady to callReady }
            },
            c.settings.settings.flatMapLatest { settings ->
                c.secrets.hasKey(settings.voiceBaseUrl).map { settings to it }
            },
        ) { (messages, versions), (streaming, transcribing, revising), (conversation, ta), (hasKey, callReady), (s, voiceKey) ->
            val recap = conversation?.let { cv -> cv.recapUntilAt?.let { it to (cv.recapUntilId ?: Long.MAX_VALUE) } }
            val options = Triple(recap, s.avatarEachMessage, s.showThought to s.plainReplies)
            if (previousMessages !== messages || previousOptions != options) {
                prepared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                    PreparedChat(buildRows(messages, recap, s.avatarEachMessage, s.showThought, plain = s.plainReplies),
                        messages.mapNotNullTo(HashSet()) { it.call }, messages.lastOrNull { it.role == "pat" })
                }
                previousMessages = messages
                previousOptions = options
            }
            val live = streaming[id]
            // Once the stored copy of the live text is in the list, the live one steps
            // aside: all of it when the reply is over, only the text while tools still run.
            val stored = live?.savedId != null && messages.asReversed().any { it.id == live.savedId }
            val videoPlan = com.cleo.cleos.ai.VideoPlan.read(s.videoOptions, com.cleo.cleos.ai.NativeModel.key(ta.id, ta.createdAt))
            val nativeVideo = com.cleo.cleos.ai.NativeModel.forTa(s, ta) != null
            ChatUiState(
                conversationId = id,
                messages = messages,
                prepared = prepared,
                versions = versions,
                streaming = when {
                    live == null -> null
                    stored && live.finished -> null
                    stored -> live.copy(text = "")
                    else -> live
                },
                replying = (live != null && !live.finished) || id in revising,
                hasApiKey = hasKey,
                usesChatGpt = ta.apiBaseUrl == CHATGPT_ROUTE,
                callModelReady = callReady,
                companionId = ta.id,
                aiName = com.cleo.cleos.data.ChatNames.display(s, ta),
                userName = s.userName,
                aiAvatar = ta.avatar,
                aiAvatarEmoji = ta.avatarEmoji,
                userAvatar = com.cleo.cleos.data.UserAvatars.effective(s,ta),
                chatAvatars = s.chatAvatars,
                avatarEachMessage = s.avatarEachMessage,
                chatTextSize = s.chatTextSize,
                patVerb = s.patVerb,
                patSuffix = s.patSuffix,
                patBuzz = s.patBuzz,
                model = ta.apiModel,
                canSearchWeb = com.cleo.cleos.ai.DeepSeekWebSearch.available(ta.apiBaseUrl, ta.apiModel),
                recap = conversation?.recap,
                autoLore = conversation?.autoLore == true,
                roleplay = conversation?.roleplay == true,
                scene = RoleplayScene.decode(conversation?.scene),
                recapUntil = recap,
                transcribing = transcribing,
                voiceReady = Voice.ready(s) && voiceKey,
                videoHint = videoPlan.hint(nativeVideo, Voice.ready(s)),
                largeVideoHint = videoPlan.hint(nativeVideo, Voice.ready(s), com.cleo.cleos.data.CHAT_VIDEO_LIMIT.toLong()),
                nativeMediaReady = hasKey && com.cleo.cleos.ai.NativeModel.forTa(s, ta) != null,
                nativeCallReady = hasKey && com.cleo.cleos.ai.NativeModel.forTa(s, ta)?.realtimeUrl(ta.apiBaseUrl) != null,
                speechReady = Speech.ready(com.cleo.cleos.ai.TaVoices.effective(s, ta)),
                loaded = true,
            )
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), ChatUiState())

    /** Pictures picked for the next message, already copied into the app's storage. */
    private val pickedById = androidx.compose.runtime.mutableStateMapOf<Long, List<MessageImage>>()
    private val draftPages = androidx.compose.runtime.mutableStateMapOf<Long, List<MessageImage>>()
    private fun attachmentsFor(id: Long?) = pickedById[id].orEmpty() + draftPages[id].orEmpty()
    val attachments get() = attachmentsFor(conversationId.value)
    private val documents = androidx.compose.runtime.mutableStateMapOf<Long, com.cleo.cleos.data.MessageDocument>()
    internal val attachedDocument get() = conversationId.value?.let(documents::get)
    var attaching by mutableStateOf(false)
        private set
    var attachmentProblem by mutableStateOf<String?>(null)
        private set

    fun attachDocument(context: android.content.Context, uri: Uri) {
        val id = conversationId.value ?: return
        if (attaching || documents.containsKey(id)) return
        attachmentProblem = null
        attaching = true
        val slots = (Prompt.MAX_IMAGES - pickedById[id].orEmpty().size).coerceAtLeast(0)
        viewModelScope.launch {
            val pages = mutableListOf<MessageImage>()
            var warning: String? = null
            try {
                val body = com.cleo.cleos.data.WorldDocumentImport.readForChat(context, uri) { file, visual ->
                    try {
                        c.images.renderPdfPages(file, visual.take(slots), pages)
                        if (visual.size > pages.size) warning = "图文页共 ${visual.size} 页，本次仅附 ${pages.size} 页图，其他页只有提取的文字。"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { warning = "部分页图无法生成，请检查下方附件，公式可能不完整。" }
                }
                documents[id] = com.cleo.cleos.data.MessageDocument.from(body)
                draftPages[id] = pages.toList()
                if (conversationId.value == id) attachmentProblem = warning
            } catch (e: CancellationException) {
                throw e
            } catch (_: SecurityException) {
                attachmentProblem = "读不到附件，可以先保存到手机再选择。"
            } catch (e: Exception) {
                attachmentProblem = when (e) {
                    is IllegalArgumentException, is IllegalStateException -> e.message ?: "这个文件无法读取。"
                    else -> "这个文件无法读取，可以另存为 PDF、DOCX 或 TXT 再试。"
                }
            } finally {
                if (id !in documents) c.images.delete(pages.map { it.file })
                attaching = false
            }
        }
    }

    fun detachDocument() {
        val id = conversationId.value ?: return
        documents.remove(id)
        val files = draftPages.remove(id).orEmpty().map { it.file }
        c.appScope.launch { c.images.delete(files) }
        attachmentProblem = null
    }

    fun attachDoodle(target: Long, image: MessageImage): Boolean {
        if (target != conversationId.value || attaching || attachmentsFor(target).size >= Prompt.MAX_IMAGES) return false
        pickedById[target] = pickedById[target].orEmpty() + image
        attachmentProblem = null
        return true
    }

    fun attach(uris: List<Uri>, target: Long? = conversationId.value, cleanup: () -> Unit = {}) {
        if (uris.isEmpty() || attaching || target == null || target != conversationId.value) {
            cleanup()
            if (uris.isNotEmpty()) attachmentProblem = "正在处理附件或对话已切换，请重新选择"
            return
        }
        attachmentProblem = null
        attaching = true
        viewModelScope.launch {
            val remaining = (Prompt.MAX_IMAGES - attachmentsFor(target).size).coerceAtLeast(0)
            val problems = linkedSetOf<String>()
            if (uris.size > remaining) problems += "每条消息最多 ${Prompt.MAX_IMAGES} 张，超出的图片未添加"
            try {
                for (uri in uris.take(remaining)) {
                    try {
                        if (c.images.mediaType(uri)?.startsWith("video/") == true) {
                            require(attachmentsFor(target).none { it.videoFile != null }) { "每条消息只支持一个视频" }
                            pickedById[target] = pickedById[target].orEmpty() + c.images.importChatVideo(uri)
                        } else {
                            val image = c.images.importChatPicture(uri, maxEdge = 2048, prefix = "chat-")
                            pickedById[target] = pickedById[target].orEmpty() + MessageImage(image.file, image.width, image.height)
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        problems += when (e) {
                            is PickedImageTooLarge -> "图片尺寸过大，请先缩小再选择"
                            is ImageDecoder.DecodeException -> "图片无法解码，可以另存为 JPG 或 PNG 再试"
                            is FileNotFoundException, is SecurityException -> "读不到附件，请保存到手机后再选择"
                            is IllegalArgumentException -> e.message ?: "附件格式不支持"
                            else -> "有附件没能添加，请检查存储空间后重试"
                        }
                    }
                }
                attachmentProblem = problems.joinToString("。").ifEmpty { null }
            } finally {
                attaching = false
                cleanup()
            }
        }
    }

    fun dismissAttachmentProblem() { attachmentProblem = null }

    fun detach(image: MessageImage) {
        val id = conversationId.value ?: return
        val picked = pickedById[id].orEmpty()
        if (image in picked) {
            pickedById[id] = picked - image
        } else {
            val pages = draftPages[id] ?: return
            if (image !in pages) return
            draftPages[id] = pages - image
            attachmentProblem = null
        }
        c.appScope.launch { c.images.delete(image.localFiles()) }
    }

    /** The message the next one answers, picked with 引用; shown above the input until it goes or is dropped. */
    var quoting by mutableStateOf<MessageQuote?>(null)
        private set

    fun quote(message: MessageEntity) {
        quoting = MessageQuotes.of(message)
    }

    internal fun acceptAlbumQuote(draft: ChatRepository.AlbumReplyDraft): Boolean {
        if (conversationId.value != draft.conversationId || !c.chat.albumReplyDraft.compareAndSet(draft, null)) return false
        quoting = draft.quote
        return true
    }

    fun unquote() {
        quoting = null
    }

    /** Whether something is being written in the input: the TA waits for it, a while. */
    fun typing(now: Boolean, processingMedia: Boolean = false) {
        conversationId.value?.let { c.chat.typing(it, now, processingMedia) }
    }

    // Quick replies must never consume the composer draft, its quote, or pending attachments.
    internal fun answerChoice(source: MessageEntity, title: String, label: String): Boolean {
        val id = conversationId.value ?: return false
        if (source.conversationId != id || source.role != "assistant") return false
        return c.chat.send(id, label, quote = MessageQuote(source.id, source.role, title))
    }

    /** False when nothing went out: the text and pictures stay where they are. */
    fun send(text: String, diaryRequestId: Long? = null, feedShare: com.cleo.cleos.data.FeedShare? = null): Boolean {
        if (attaching) return false
        val id = conversationId.value ?: return false
        if (!c.chat.send(id, text, attachments.toList(), quoting, diaryRequestId, feedShare,
                document = documents[id])) return false
        documents.remove(id)
        draftPages.remove(id)
        pickedById.remove(id)
        attachmentProblem = null
        quoting = null
        return true
    }

    /**
     * A sticker from the drawer, at once, on its own, the way chat apps send them: with the quote
     * waiting if there is one, while typed words and picked pictures stay for the next message.
     */
    fun sendSticker(sticker: StickerEntity): Boolean {
        val id = conversationId.value ?: return false
        if (!c.chat.sendSticker(id, sticker.name, quoting)) return false
        quoting = null
        return true
    }

    /** This explicit client action grants one requested letter; it leaves unsent text/photos alone. */
    fun requestLetter(): Boolean {
        val id = conversationId.value ?: return false
        return c.chat.send(id, "给我写一封信吧。", letterRequested = true)
    }

    /** 拍一拍: pats the TA ([ai]) or the person themself. A line in the chat, and no answer. */
    fun pat(ai: Boolean) {
        val s = state.value
        val id = s.conversationId ?: return
        c.chat.pat(id, if (ai) Pats.AI else Pats.ME, s.patVerb, s.patSuffix)
    }

    fun savePat(verb: String, suffix: String, buzz: Boolean) {
        viewModelScope.launch {
            c.settings.update { it.copy(patVerb = Pats.cleanVerb(verb), patSuffix = Pats.cleanSuffix(suffix), patBuzz = buzz) }
        }
    }

    /** Puts [emoji] on one of the TA's messages, or takes it off again. */
    fun react(messageId: Long, emoji: String) = c.chat.react(messageId, emoji)

    /** A sticker being named (one just picked) or renamed; null when none is. */
    var stickerDraft by mutableStateOf<StickerDraft?>(null)
        private set

    /** What is wrong with the name tried last, shown in the dialog. */
    var stickerProblem by mutableStateOf<String?>(null)
        private set

    /** A picture from the gallery to become a sticker: copied in, then named ([saveSticker]). */
    fun pickSticker(uri: Uri, onFail: (String) -> Unit) {
        viewModelScope.launch {
            try {
                val picked = c.stickers.import(uri)
                stickerProblem = null
                stickerDraft = StickerDraft.New(picked)
            } catch (e: StickerException) {
                onFail(e.message ?: "这张图用不了")
            }
        }
    }

    fun renameSticker(sticker: StickerEntity) {
        stickerProblem = null
        stickerDraft = StickerDraft.Edit(sticker)
    }

    fun saveSticker(name: String, description: String) {
        val draft = stickerDraft ?: return
        viewModelScope.launch {
            val problem = when (draft) {
                is StickerDraft.New -> c.stickers.add(draft.picked, name, description)
                is StickerDraft.Edit -> c.stickers.edit(draft.sticker.id, name, description)
            }
            stickerProblem = problem
            if (problem == null && stickerDraft == draft) stickerDraft = null
        }
    }

    /** The dialog closed without saving: a picture picked for it goes again. */
    fun dropStickerDraft() {
        (stickerDraft as? StickerDraft.New)?.let { c.stickers.discard(it.picked) }
        stickerDraft = null
        stickerProblem = null
    }

    fun deleteSticker(sticker: StickerEntity) {
        viewModelScope.launch { c.stickers.delete(sticker.id) }
    }

    override fun onCleared() {
        conversationId.value?.let { c.chat.typing(it, false) }
        // Picked but never sent: nothing will ever point at these files.
        val unsent = (pickedById.values.flatten() + draftPages.values.flatten()).flatMap { it.localFiles() }
        if (unsent.isNotEmpty()) c.appScope.launch { c.images.delete(unsent) }
        (stickerDraft as? StickerDraft.New)?.let { c.stickers.discard(it.picked) }
    }

    fun stop() {
        conversationId.value?.let { c.chat.stop(it) }
    }

    fun retry(messageId: Long, done: (String?) -> Unit) {
        conversationId.value?.let { id -> c.chat.retry(id, messageId) { problem ->
            viewModelScope.launch { if (conversationId.value == id) done(problem) }
        } }
    }

    fun editMessage(message: MessageEntity, text: String, done: (String?) -> Unit) {
        if (conversationId.value != message.conversationId) { done("已切换聊天，请重新打开编辑"); return }
        c.chat.editMessage(message, text) { problem -> viewModelScope.launch { done(problem) } }
    }

    fun switchVersion(from: Long, to: Long, done: (String?) -> Unit) {
        conversationId.value?.let { id -> c.chat.switchVersion(id, from, to) { problem ->
            viewModelScope.launch { if (conversationId.value == id) done(problem) }
        } }
    }

    fun delete(messageId: Long) = c.chat.deleteMessage(messageId)

    /** Sends a recording, with the quote waiting if there is one. Without a conversation it is thrown away, and false. */
    fun sendVoice(clip: MessageAudio): Boolean {
        val id = state.value.conversationId
        if (id == null) {
            c.images.delete(listOf(clip.file))
            return false
        }
        c.chat.sendVoice(id, clip, quoting)
        quoting = null
        return true
    }

    /** Rings the TA of this conversation; its screen comes up by itself (CleosNavHost). */
    fun call() {
        state.value.conversationId?.let { c.calls.start(it) }
    }

    fun retryVoice(messageId: Long, answerAfter: Boolean = true) {
        val id = state.value.conversationId ?: return
        c.chat.retryVoice(id, messageId, answerAfter)
    }

    /** The person's answer to a card asking whether the TA may use an outside service's tool. */
    fun answerAsk(answer: ChatRepository.Answer) {
        val id = state.value.conversationId ?: return
        c.chat.answer(id, answer)
    }

    /** The person's own version of the recap. Emptied, the TA keeps nothing of what came before. */
    fun saveRecap(text: String) {
        val id = state.value.conversationId ?: return
        viewModelScope.launch { c.db.conversations().editRecap(id, text.trim().take(Recap.MAX_STORED).ifEmpty { null }) }
    }

    fun answerSecret(requestMessageId: Long, grant: Boolean) {
        conversationId.value?.let { c.chat.answerSecretRequest(it, requestMessageId, grant) }
    }

    /** An empty conversation is reused instead of stacking up blank ones. */
    fun newConversation() {
        viewModelScope.launch {
            if (state.value.messages.isEmpty() && conversationId.value != null) return@launch
            c.settings.setCurrentConversation(c.chat.newConversation(c.companions.current.first().id))
        }
    }

    internal suspend fun previewLore(id: Long, draft: String, location: String) = c.chat.previewLore(id, draft, location)

    internal suspend fun saveScene(id: Long, owner: Long, autoLore: Boolean, roleplay: Boolean, scene: RoleplayScene) {
        check(conversationId.value == id) { "会话已切换，请重新打开设置" }
        check(!c.chat.busy(id)) { "这段对话还在回复或通话，稍后再保存" }
        check(c.db.conversations().setScene(id, owner, autoLore, roleplay, scene.encode()) == 1) { "这段对话已移除" }
        if (roleplay) c.chat.cancelFollowUp(id)
    }

    fun switchTo(companionId: Long) {
        viewModelScope.launch { c.companions.select(companionId) }
    }

    /** A new TA, chosen right away; [then] opens their settings to name them and pick a model. */
    fun addCompanion(then: () -> Unit) {
        viewModelScope.launch {
            c.companions.add()
            then()
        }
    }
}
