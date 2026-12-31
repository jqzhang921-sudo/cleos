package com.cleo.cleos.ui.settings

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.cleo.cleos.AppContainer
import com.cleo.cleos.ai.ChatException
import com.cleo.cleos.ai.Habits
import com.cleo.cleos.ai.ToolGroup
import android.media.MediaPlayer
import com.cleo.cleos.ai.Speech
import com.cleo.cleos.ai.SpeechException
import com.cleo.cleos.ai.Voice
import com.cleo.cleos.ai.VoiceOption
import com.cleo.cleos.ai.VoiceService
import kotlinx.coroutines.CancellationException
import java.io.File
import com.cleo.cleos.ai.VoicePreset
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.data.McpServer
import com.cleo.cleos.data.Companions
import com.cleo.cleos.data.GlassMode
import com.cleo.cleos.data.ImportException
import com.cleo.cleos.data.ImageGenerationSettings
import com.cleo.cleos.data.MessageTranslationRules
import com.cleo.cleos.data.Pats
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.LaterEntity
import com.cleo.cleos.data.db.LoreEntity
import com.cleo.cleos.data.db.WakeEntity
import com.cleo.cleos.ui.wallpaper.WallpaperAnalyzer
import com.cleo.cleos.ui.wallpaper.StudioPaper
import com.cleo.cleos.ui.wallpaper.importMotion
import com.cleo.cleos.ui.wallpaper.motionFile
import com.cleo.cleos.data.BubblePreset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

const val PERSONA_LIMIT = Companions.PERSONA_LIMIT

/**
 * Text fields are edited locally and written back after a short pause (and once more
 * on leaving), so typing does not hit the disk on every keystroke. The API key is the
 * exception: it is only ever written, encrypted, and never read back into a field.
 *
 * The model and the TA's name belong to the TA that was current when the screen opened (or
 * the one just imported); the rest is the person's and the app's. The persona is shown here
 * but written on its own page (PersonaScreen), which saves it.
 */
class SettingsViewModel(private val c: AppContainer) : ViewModel() {
    val desktopTransfer = PhoneMigration(viewModelScope,c.backup::withTransferBackup)
    var companionId by mutableLongStateOf(0L)
        private set
    var companionCount by mutableIntStateOf(1)
        private set
    private var deleted = false
    private var companionCreatedAt = 0L

    /** The TA's model, as edited. */
    val chat = EndpointFields(c, viewModelScope)
    internal val chatGptAccount get() = c.chatGptAccount
    internal val chatGptResponses get() = c.chatGptResponses
    internal val chatGptUsage get() = c.chatGptUsage

    /** The model the TA has for words that are heard (CompanionEntity.spokenModelOn), and whether it is on. */
    val spoken = EndpointFields(c, viewModelScope, spoken = true)
    var spokenOn by mutableStateOf(false)
    var chatRemark by mutableStateOf("")
    var aiName by mutableStateOf("")
    var userName by mutableStateOf("")

    /** The TA's persona as saved, kept up to date: PersonaScreen writes it, never this. */
    var persona by mutableStateOf("")
        private set
    var replyWaitSeconds by mutableStateOf(3)
    var messageStyle by mutableStateOf(com.cleo.cleos.data.MessageStyle.Natural.id)
        private set
    var messageStyleSaving by mutableStateOf(false)
        private set
    var messageStyleError by mutableStateOf<String?>(null)
        private set
    var followUpEnabled by mutableStateOf(false)
    var followUpDelaySeconds by mutableStateOf(60)
    var freeTopicEnabled by mutableStateOf(false)
    var incomingCallsEnabled by mutableStateOf(false)
        private set
    var incomingCallMode by mutableStateOf(com.cleo.cleos.ai.IncomingCallRules.LIMITED)
        private set
    var instantLetterMode by mutableStateOf("requested")
        private set
    var incomingCallIntervalMinutes by mutableIntStateOf(com.cleo.cleos.ai.IncomingCallRules.DEFAULT_INTERVAL_MINUTES)
        private set
    var incomingCallDailyMax by mutableIntStateOf(com.cleo.cleos.ai.IncomingCallRules.DAILY_MAX)
        private set
    var freeTopicLevel by mutableStateOf(1)
    var freeTopicQuietOn by mutableStateOf(true)
    var freeTopicQuietStart by mutableStateOf(1380)
    var freeTopicQuietEnd by mutableStateOf(480)
        private set
    var deepThinking by mutableStateOf(false)
        private set
    var proactive by mutableStateOf(true)
        private set
    var proactiveWithoutReply by mutableStateOf(false)
        private set

    /** The person's usual day as the greetings read it (ai/Routine.kt); null until worked out. */
    var habits by mutableStateOf<Habits?>(null)
        private set
    var historySize by mutableIntStateOf(40)
    var weatherCity by mutableStateOf("")
    var voiceBaseUrl by mutableStateOf("")
    var voiceModel by mutableStateOf("")
    var voiceKeyInput by mutableStateOf("")
    var voiceTesting by mutableStateOf(false)
        private set
    var voiceResult by mutableStateOf<String?>(null)
        private set
    var photoTesting by mutableStateOf(false)
        private set
    var photoResult by mutableStateOf<String?>(null)
        private set
    var photoSelectionSaving by mutableStateOf(false)
        private set

    internal suspend fun saveImageGeneration(config: ImageGenerationSettings, key: String): Boolean {
        require(config.valid()) { "请填写有效的接口地址和生图模型" }
        val normalized = config.copy(baseUrl = requireNotNull(config.root()).toString().trimEnd('/'), model = config.model.trim())
        val name = requireNotNull(normalized.secretName())
        val credential = key.trim()
        if (credential.isNotEmpty()) {
            require(credential.length <= 2_048 && inspectKeyDraft(credential).warning == null) { "请检查生图 API Key 是否完整" }
            c.secrets.setSecret(name, credential)
        }
        c.settings.update { it.copy(imageGeneration = normalized) }
        return c.secrets.secret(name).first()?.isNotBlank() == true
    }

    fun setPhotoLibrary(library: com.cleo.cleos.data.PhotoLibrary) {
        if (photoTesting || photoSelectionSaving) return
        photoSelectionSaving = true
        photoResult = null
        viewModelScope.launch {
            try { c.settings.update { it.copy(photoLibrary = library) }
            } catch (e: CancellationException) { throw e
            } catch (_: Exception) { photoResult = "图库选择未保存，请重试。"
            } finally { photoSelectionSaving = false }
        }
    }

    fun testPhotos() {
        if (photoTesting || photoSelectionSaving) return
        photoTesting = true
        photoResult = null
        viewModelScope.launch {
            try {
                val source = c.photoSource.forLibrary(c.settings.current().photoLibrary)
                photoResult = com.cleo.cleos.ai.PhotoCheck.run(source, progress = { photoResult = it }) { photo ->
                    withContext(kotlinx.coroutines.NonCancellable) {
                        val stored = c.images.import(photo.bytes, photo.mime, com.cleo.cleos.ai.McpImages.MAX_EDGE)
                        try { stored.width to stored.height } finally { c.images.delete(listOf(stored.file)) }
                    }
                }
                c.toolDiagnostics.record("event=photo_test_ok")
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) {
                c.toolDiagnostics.record("event=photo_test_failed failed=true reason=${(e.cause ?: e).javaClass.simpleName}")
                val failure = e as? com.cleo.cleos.ai.ToolFailure ?: com.cleo.cleos.ai.PhotoFailures.of(e)
                photoResult = "测试未通过：${failure.note}"
            } finally { photoTesting = false }
        }
    }
    /** The service the TA's voice comes from; null while none is picked. */
    var voiceService by mutableStateOf<VoiceService?>(null)
        private set

    /** The voice picked on each service with a list, by VoiceService key. */
    val speechVoices = mutableStateMapOf<String, String>()
    var minimaxGlobal by mutableStateOf(false)
    var speechBaseUrl by mutableStateOf("")
    var speechModel by mutableStateOf("")
    var speechVoice by mutableStateOf("")
    var elevenVoice by mutableStateOf("")
    var elevenModel by mutableStateOf("")
    var speechKeyInput by mutableStateOf("")

    /** Every voice the picked service has for this account, while the list of them is open. */
    var listedVoices by mutableStateOf<List<VoiceOption>?>(null)
        private set
    var listingVoices by mutableStateOf(false)
        private set
    var listProblem by mutableStateOf<String?>(null)
        private set
    var speechBusy by mutableStateOf(false)
        private set
    var speechResult by mutableStateOf<String?>(null)
        private set
    private var speechPlayer: MediaPlayer? = null
    var loaded by mutableStateOf(false)
        private set

    var wallpaperBusy by mutableStateOf(false)
        private set
    var wallpaperError by mutableStateOf<String?>(null)
        private set

    val settings: StateFlow<AppSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** What came of this TA's last note coming due (ai/Later.kt), for the line under its switch. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val lastWake: StateFlow<WakeEntity?> = snapshotFlow { companionId }
        .flatMapLatest { c.db.wakes().observeLatest(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val nextFreeTopic: StateFlow<Long?> = snapshotFlow { companionId }
        .flatMapLatest { c.db.freeTopics().observeNextAt(it) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val wakeActivity: StateFlow<List<com.cleo.cleos.data.db.WakeActivityEntity>> = snapshotFlow { companionId }
        .flatMapLatest { c.db.wakeActivities().observe(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** What this TA has noted and is waiting on: how many, and when the first comes due. Not what. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val waiting: StateFlow<List<LaterEntity>> = snapshotFlow { companionId }
        .flatMapLatest { c.db.later().observeFor(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** This TA's 设定, for what the list of groups says; the 设定 page reads them itself. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val lore: StateFlow<List<LoreEntity>> = snapshotFlow { companionId }
        .flatMapLatest { c.db.lore().observeFor(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** The address the voice service's key is filed under (Speech.keyAddress), as the fields stand. */
    private fun speechKeyAddress(): String {
        val service = voiceService ?: return ""
        return Speech.keyAddress(AppSettings(minimaxGlobal = minimaxGlobal, speechBaseUrl = speechBaseUrl), service)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    val hasSpeechKey: StateFlow<Boolean> = snapshotFlow { speechKeyAddress() }
        .flatMapLatest { c.secrets.hasKey(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)

    /** Whether the transcription service's address has a key yet: filed by address, like the chat keys. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val hasVoiceKey: StateFlow<Boolean> = snapshotFlow { voiceBaseUrl }
        .flatMapLatest { c.secrets.hasKey(it) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, false)
    val mcpServers: StateFlow<List<McpServer>> = c.mcp.servers.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    /** Every TA: the one being edited is shown with its picture, and another can be picked. */
    val companions: StateFlow<List<CompanionEntity>> = c.companions.all.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    init {
        viewModelScope.launch {
            c.companions.all.collect { all ->
                companionCount = all.size
                all.firstOrNull { it.id == companionId }?.let { persona = it.persona }
            }
        }
        viewModelScope.launch { habits = c.later.habits() }
        viewModelScope.launch {
            val s = c.settings.current()
            load(c.companions.current())
            userName = s.userName
            historySize = s.historySize
            weatherCity = s.weatherCity
            voiceBaseUrl = s.voiceBaseUrl
            voiceModel = s.voiceModel
            voiceService = VoiceService.of(s.speechEngine)
            speechVoices.putAll(s.speechVoices)
            minimaxGlobal = s.minimaxGlobal
            speechBaseUrl = s.speechBaseUrl
            speechModel = s.speechModel
            speechVoice = s.speechVoice
            elevenVoice = s.elevenVoice
            elevenModel = s.elevenModel
            loaded = true
            watch()
        }
    }

    @OptIn(FlowPreview::class)
    private suspend fun watch() {
        snapshotFlow {
            listOf(
                spokenOn,
                aiName, chatRemark, userName, historySize, weatherCity, voiceBaseUrl, voiceModel,
                voiceService, speechVoices.toMap(), minimaxGlobal, speechBaseUrl, speechModel, speechVoice, elevenVoice, elevenModel,
            )
        }
            .drop(1)
            .debounce(500)
            .collect { persist() }
    }

    /** Which TA the fields edit. Everything is set in one go, with nothing in between. */
    private suspend fun load(ta: CompanionEntity) {
        chatRemark = c.settings.current().chatRemarks[com.cleo.cleos.data.ChatNames.key(ta)].orEmpty()
        companionId = ta.id
        companionCreatedAt = ta.createdAt
        chat.load(ta.apiBaseUrl, ta.apiModel, ta.id)
        spokenOn = ta.spokenModelOn
        spoken.load(ta.spokenApiBaseUrl, ta.spokenApiModel, ta.id)
        aiName = ta.name
        persona = ta.persona
        replyWaitSeconds = com.cleo.cleos.ai.ReplyWaitRules.seconds(ta.replyWaitSeconds)
        messageStyle = com.cleo.cleos.data.MessageStyle.of(ta.messageStyle).id
        messageStyleSaving = false
        messageStyleError = null
        followUpEnabled = ta.followUpEnabled
        followUpDelaySeconds = com.cleo.cleos.ai.FollowUpRules.seconds(ta.followUpDelaySeconds)
        freeTopicEnabled = ta.freeTopicEnabled
        incomingCallsEnabled = ta.incomingCallsEnabled
        incomingCallMode = com.cleo.cleos.ai.IncomingCallRules.mode(ta.incomingCallMode)
        instantLetterMode = com.cleo.cleos.ai.InstantLetterRules.mode(ta.instantLetterMode)
        incomingCallIntervalMinutes = com.cleo.cleos.ai.IncomingCallRules.intervalMinutes(ta.incomingCallIntervalMinutes)
        incomingCallDailyMax = com.cleo.cleos.ai.IncomingCallRules.dailyMax(ta.incomingCallDailyMax)
        freeTopicLevel = com.cleo.cleos.ai.FreeTopicRules.level(ta.freeTopicLevel).id
        freeTopicQuietOn = ta.freeTopicQuietOn
        freeTopicQuietStart = com.cleo.cleos.ai.FreeTopicRules.minute(ta.freeTopicQuietStart, 1380)
        freeTopicQuietEnd = com.cleo.cleos.ai.FreeTopicRules.minute(ta.freeTopicQuietEnd, 480)
        deepThinking = ta.deepThinking
        proactive = ta.proactive
        proactiveWithoutReply = ta.proactiveWithoutReply
    }

    private suspend fun persist() {
        if (!loaded || deleted) return
        // Read before suspending: the fields can be loaded with another TA meanwhile (an
        // import), and the old TA must not get the new one's values.
        val id = companionId
        val heardOn = spokenOn
        val name = aiName.trim()
        val remarkKey = com.cleo.cleos.data.ChatNames.key(id, companionCreatedAt)
        val remark = chatRemark
        val user = userName.trim()
        val history = historySize
        val city = weatherCity.trim()
        val voiceUrl = voiceBaseUrl.trim()
        val voiceM = voiceModel.trim()
        // Not the persona: written on its own page, it must not be put back as it was when this one opened.
        c.companions.update(id) {
            it.copy(name = name, spokenModelOn = heardOn)
        }
        val speech = speechSettings()
        c.settings.update {
            speech(it.copy(chatRemarks = com.cleo.cleos.data.ChatNames.update(it.chatRemarks, remarkKey, remark),
                userName = user, historySize = history, weatherCity = city, voiceBaseUrl = voiceUrl, voiceModel = voiceM))
        }
    }

    /**
     * The settings of another TA, who also becomes the one being talked to (as picking them on the
     * home page does). What was typed for this one is saved first, a key left unsaved included.
     */
    fun switchCompanion(id: Long) {
        if (id == companionId) return
        viewModelScope.launch {
            persist()
            c.companions.select(id)
            load(c.companions.current())
        }
    }

    /** A picture cropped on the profile page; it replaces an emoji the TA picked for itself. */
    fun setAvatar(picture: Bitmap) {
        val id = companionId
        c.appScope.launch { c.companions.setAvatar(id, c.images.save(picture, prefix = "avatar-"), emoji = null) }
    }

    /** Back to the first letter of the name. */
    fun clearAvatar() {
        val id = companionId
        c.appScope.launch { c.companions.setAvatar(id, null, emoji = null) }
    }

    fun setChatTextSize(size: Int) {
        viewModelScope.launch { c.settings.update { it.copy(chatTextSize = size) } }
    }

    fun setChatAvatars(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(chatAvatars = on) } }
    }

    fun setSquareChatAvatars(square: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(squareChatAvatars = square) } }
    }

    fun setAvatarEachMessage(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(avatarEachMessage = on) } }
    }

    /** 拍一拍: the verb, what follows the TA's name, and the buzz — what the chat's dialog edits too. */
    fun setPat(verb: String, suffix: String, buzz: Boolean) {
        viewModelScope.launch {
            c.settings.update {
                it.copy(patVerb = Pats.cleanVerb(verb), patSuffix = Pats.cleanSuffix(suffix), patBuzz = buzz)
            }
        }
    }

    fun setPatBuzz(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(patBuzz = on) } }
    }

    /** Removes this TA with their conversations and diary; [then] leaves the screen. */
    fun deleteCompanion(then: () -> Unit) {
        deleted = true
        val id = companionId
        viewModelScope.launch {
            c.chat.stopRepliesOf(id)
            c.worldWritingScheduler.forget(id)
            c.worldReading.forget(id)
            c.worldOutsideScheduler.forget(id)
            c.worldTopicScheduler.forget(id)
            c.worldOutside.forget(id)
            c.worldPictureScheduler.forget(id)
            c.worldPictures.forget(id)
            c.worldAlbumScheduler.forget(id)
            c.worldAlbumGallery.forget(id)
            c.worldAlbum.forget(id)
            c.companions.delete(id)
            runCatching { c.coach.forget(id) }
            then()
        }
    }

    /** The voice fields as they are now, to lay over settings (read before anything suspends). */
    private fun speechSettings(): (AppSettings) -> AppSettings {
        val engine = voiceService?.key.orEmpty()
        val voices = speechVoices.toMap().mapValues { it.value.trim() }.filterValues { it.isNotEmpty() }
        val global = minimaxGlobal
        val url = speechBaseUrl.trim()
        val m = speechModel.trim()
        val voice = speechVoice.trim()
        val eVoice = elevenVoice.trim()
        val eModel = elevenModel.trim()
        return {
            it.copy(
                speechEngine = engine,
                speechVoices = voices,
                minimaxGlobal = global,
                speechBaseUrl = url,
                speechModel = m,
                speechVoice = voice,
                elevenVoice = eVoice,
                elevenModel = eModel,
            )
        }
    }

    fun pickService(service: VoiceService) {
        voiceService = service
        speechKeyInput = ""
        speechResult = null
        listProblem = null
    }

    /** The voice [service] speaks in: ElevenLabs' and the hand-filled service's are fields of their own. */
    fun voiceOf(service: VoiceService): String = when (service) {
        VoiceService.ElevenLabs -> elevenVoice
        VoiceService.Other -> speechVoice
        else -> speechVoices[service.key] ?: Speech.builtIn(service).first().id
    }

    fun pickVoice(service: VoiceService, id: String) {
        when (service) {
            VoiceService.ElevenLabs -> elevenVoice = id
            VoiceService.Other -> speechVoice = id
            else -> speechVoices[service.key] = id
        }
        speechResult = null
    }

    fun setMinimaxSite(global: Boolean) {
        minimaxGlobal = global
        speechKeyInput = ""
        speechResult = null
    }

    /** Asks the service for every voice it has for this account, and opens the list of them. */
    fun listVoices() {
        val service = voiceService ?: return
        if (listingVoices) return
        listingVoices = true
        listProblem = null
        val s = speechSettings()(settings.value)
        viewModelScope.launch {
            try {
                val found = c.speaker.voices(s, service)
                if (found.isEmpty()) listProblem = "没列出音色来" else listedVoices = found
            } catch (e: CancellationException) {
                throw e
            } catch (e: SpeechException) {
                listProblem = e.message
            } finally {
                listingVoices = false
            }
        }
    }

    fun closeVoiceList() {
        listedVoices = null
    }

    fun saveSpeechKey() {
        val url = speechKeyAddress().trim()
        val key = speechKeyInput.trim()
        if (url.isEmpty() || key.isEmpty()) return
        viewModelScope.launch {
            c.secrets.setKey(url, key)
            speechKeyInput = ""
        }
    }

    /** Says a sentence with the voice as set up on screen, saved or not, and plays it. */
    fun previewSpeech() {
        if (speechBusy) return
        speechBusy = true
        speechResult = null
        val s = speechSettings()(settings.value)
        viewModelScope.launch {
            speechResult = try {
                val clip = c.speaker.speak(s, Speech.SAMPLE)
                // Heard the way the TA's messages will be: beside the ear, on headphones.
                val ear = if (settings.value.earVoice && c.ear.headphones()) c.ear.prepared(clip.file) else null
                play(c.images.file(clip.file), ear)
                "能用，正在放（${Voice.duration(clip.ms)}${if (ear != null) "，戴着耳机，在耳边" else ""}）。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                "没成：${e.message ?: e.javaClass.simpleName}"
            }
            speechBusy = false
        }
    }

    /** Plays a try-out ([ear], what was made of it for the ear, when there is that), then throws both away. */
    private fun play(file: File, ear: File? = null) {
        speechPlayer?.release()
        val p = MediaPlayer()
        fun gone() {
            file.delete()
            if (ear != null) c.ear.forget(file.name)
        }
        runCatching {
            p.setDataSource((ear ?: file).path)
            p.setOnCompletionListener {
                it.release()
                if (speechPlayer === it) speechPlayer = null
                gone()
            }
            p.prepare()
            p.start()
            speechPlayer = p
        }.onFailure {
            p.release()
            gone()
            throw it
        }
    }

    fun applyVoicePreset(p: VoicePreset) {
        if (voiceBaseUrl != p.baseUrl) voiceKeyInput = ""
        voiceBaseUrl = p.baseUrl
        voiceModel = p.model
        voiceResult = null
    }

    fun saveVoiceKey() {
        val url = voiceBaseUrl.trim()
        val key = voiceKeyInput.trim()
        if (url.isEmpty() || key.isEmpty()) return
        viewModelScope.launch {
            c.secrets.setKey(url, key)
            voiceKeyInput = ""
        }
    }

    /** Sends a second of silence: a service that answers at all is set up right. */
    fun testVoice() {
        if (voiceTesting || voiceBaseUrl.isBlank()) return
        voiceTesting = true
        voiceResult = null
        viewModelScope.launch {
            val probe = c.images.file("voice_probe.wav")
            voiceResult = try {
                withContext(Dispatchers.IO) { probe.writeBytes(Voice.silence()) }
                c.transcriber.transcribe(voiceBaseUrl, voiceModel, probe)
                "能用。（试的是一秒静音，所以没转出字来。）"
            } catch (e: ChatException) {
                "没成：${e.message}"
            } finally {
                withContext(Dispatchers.IO) { probe.delete() }
            }
            voiceTesting = false
        }
    }

    fun setMcpEnabled(id: String, on: Boolean) {
        viewModelScope.launch { c.mcp.servers.setEnabled(id, on) }
    }

    /** Takes effect at once, like the tool switches. */
    fun chooseMessageStyle(value: String) {
        if (!loaded || deleted || messageStyleSaving || !com.cleo.cleos.data.MessageStyle.valid(value) || value == messageStyle) return
        val id = companionId; val stamp = companionCreatedAt; val old = messageStyle
        messageStyle = value; messageStyleSaving = true; messageStyleError = null
        // The selection survives leaving this page; the captured identity cannot write to another TA.
        c.appScope.launch {
            try { c.companions.setMessageStyle(id, stamp, value) }
            catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                if (companionId == id && companionCreatedAt == stamp) {
                    messageStyle = old
                    messageStyleError = "没有保存消息发送偏好，请重新打开后重试"
                }
            } finally {
                if (companionId == id && companionCreatedAt == stamp) messageStyleSaving = false
            }
        }
    }

    fun setReplyWait(seconds: Int) {
        val value = com.cleo.cleos.ai.ReplyWaitRules.seconds(seconds)
        replyWaitSeconds = value
        val id = companionId
        viewModelScope.launch { c.companions.update(id) { it.copy(replyWaitSeconds = value) } }
    }

    fun setFollowUp(on: Boolean) {
        followUpEnabled = on
        val id = companionId
        viewModelScope.launch {
            c.companions.update(id) { it.copy(followUpEnabled = on) }
            if (!on) c.followUps.cancelFor(id)
        }
    }

    fun setFollowUpDelay(seconds: Int) {
        val value = com.cleo.cleos.ai.FollowUpRules.seconds(seconds)
        followUpDelaySeconds = value
        val id = companionId
        viewModelScope.launch { c.companions.update(id) { it.copy(followUpDelaySeconds = value) } }
    }

    fun setFreeTopic(on: Boolean) {
        freeTopicEnabled = on
        changeFreeTopic { it.copy(freeTopicEnabled = on) }
    }
    fun setIncomingCalls(on: Boolean) {
        incomingCallsEnabled=on
        changeFreeTopic { it.copy(incomingCallsEnabled=on) }
    }

    fun chooseIncomingCallInterval(minutes: Int) {
        val value = com.cleo.cleos.ai.IncomingCallRules.intervalMinutes(minutes)
        incomingCallIntervalMinutes = value
        changeIncomingLimit { it.copy(incomingCallIntervalMinutes = value) }
    }

    fun chooseIncomingCallMode(raw: String) {
        val value = com.cleo.cleos.ai.IncomingCallRules.mode(raw)
        incomingCallMode = value
        changeIncomingLimit { it.copy(incomingCallMode = value) }
    }

    fun chooseInstantLetterMode(raw: String) {
        val value = com.cleo.cleos.ai.InstantLetterRules.mode(raw)
        instantLetterMode = value
        if (!loaded || deleted) return
        val id = companionId
        c.appScope.launch { c.companions.update(id) { it.copy(instantLetterMode = value) } }
    }

    fun chooseIncomingCallDailyMax(count: Int) {
        val value = com.cleo.cleos.ai.IncomingCallRules.dailyMax(count)
        incomingCallDailyMax = value
        changeIncomingLimit { it.copy(incomingCallDailyMax = value) }
    }

    // Frequency changes keep the existing consideration schedule and durable call ledger.
    private fun changeIncomingLimit(transform: (CompanionEntity) -> CompanionEntity) {
        if (!loaded || deleted) return
        val id = companionId
        c.appScope.launch {
            c.companions.update(id, transform)
            c.incomingCalls.refresh()
        }
    }

    fun chooseFreeTopicLevel(level: Int) {
        freeTopicLevel = com.cleo.cleos.ai.FreeTopicRules.level(level).id
        val value = freeTopicLevel
        changeFreeTopic { it.copy(freeTopicLevel = value) }
    }

    fun setFreeTopicQuiet(on: Boolean) {
        freeTopicQuietOn = on
        changeFreeTopic { it.copy(freeTopicQuietOn = on) }
    }

    fun setFreeTopicTime(start: Boolean, minutes: Int) {
        val value = com.cleo.cleos.ai.FreeTopicRules.minute(minutes, if (start) 1380 else 480)
        if (start) freeTopicQuietStart = value else freeTopicQuietEnd = value
        changeFreeTopic { if (start) it.copy(freeTopicQuietStart = value) else it.copy(freeTopicQuietEnd = value) }
    }

    private fun changeFreeTopic(transform: (com.cleo.cleos.data.db.CompanionEntity) -> com.cleo.cleos.data.db.CompanionEntity) {
        val id = companionId
        viewModelScope.launch {
            c.companions.update(id, transform)
            c.freeTopics.configure(id)
            c.incomingCalls.refresh()
        }
    }

    fun setThinking(on: Boolean) {
        deepThinking = on
        val id = companionId
        viewModelScope.launch { c.companions.update(id) { it.copy(deepThinking = on) } }
    }

    /** Off, what the TA noted goes unsaid: each note, when it comes due, finds the switch off and is dropped. */
    fun setReachOut(on: Boolean) {
        proactive = on
        val id = companionId
        viewModelScope.launch { c.companions.update(id) { it.copy(proactive = on) } }
    }

    fun chooseProactiveWithoutReply(on: Boolean) {
        proactiveWithoutReply = on
        val id = companionId
        viewModelScope.launch { c.companions.update(id) { it.copy(proactiveWithoutReply = on) } }
    }

    /** Whether notifications can reach the person at all (the app's switch, and on Android 13 the permission). */
    fun notificationsAllowed(): Boolean = c.notifier.allowed()

    fun messageNotificationsAllowed(): Boolean = c.notifier.messagesAllowed()

    /** The permission is being asked for here: the app asks only once (see MainActivity). */
    fun markNotificationsAsked() {
        viewModelScope.launch { c.settings.update { it.copy(notificationsAsked = true) } }
    }

    fun setTool(group: ToolGroup, on: Boolean) {
        viewModelScope.launch {
            c.settings.update { it.copy(tools = if (on) it.tools + group else it.tools - group) }
        }
    }

    fun setQuietListening(key: String, minutes: Int) {
        viewModelScope.launch {
            c.settings.update { s ->
                s.copy(quietListening = if (minutes == 0) s.quietListening - key else s.quietListening + (key to minutes))
            }
        }
    }

    fun setLetterEveryDays(days: Int) {
        viewModelScope.launch { c.settings.update { it.copy(letterEveryDays = days) } }
    }

    var bubbleImageBusy by mutableStateOf(false)
        private set
    var bubbleImageError by mutableStateOf<String?>(null)
        private set
    fun importBubbleComponent(bitmap: android.graphics.Bitmap, target: String) {
        if (target == "face" || target == "star") { importBubbleImage(bitmap, target == "face"); return }
        if (bubbleImageBusy) return
        bubbleImageBusy = true
        bubbleImageError = null
        viewModelScope.launch {
            try {
                val file = c.images.save(bitmap, prefix = "bubble-")
                c.settings.update { settings -> settings.copy(bubbleDecoration = settings.bubbleDecoration.copy(
                    components = settings.bubbleDecoration.components.map { if (it.id == target) it.copy(image = file, emoji = "", enabled = true, shape = "original") else it })) }
            } catch (e: Exception) { bubbleImageError = "这张图读不出来，请换一张试试。" }
            finally { bubbleImageBusy = false }
        }
    }

    fun importBubbleImage(bitmap: android.graphics.Bitmap, face: Boolean) {
        if (bubbleImageBusy) return
        bubbleImageBusy = true
        bubbleImageError = null
        viewModelScope.launch {
            try {
                val file = c.images.save(bitmap, prefix = "bubble-")
                c.settings.update {
                    val d = it.bubbleDecoration
                    it.copy(bubbleDecoration = (if (face) d.copy(faceImage = file, faceEmoji = "", faceEnabled = true, faceShape = "original")
                        else d.copy(starImage = file, starEmoji = "", starsEnabled = true, starSize = 24, starShape = "original")).normalized())
                }
            } catch (e: Exception) { bubbleImageError = "这张图读不出来，请换一张试试。" }
            finally { bubbleImageBusy = false }
        }
    }

    fun setWallpaper(uri: Uri) = changePaper { c.images.import(uri, maxEdge = 2560, prefix = "wallpaper-").file }

    internal fun useStudioPaper(paper: StudioPaper) = changePaper(paper) {
        val bitmap = paper.render()
        try { c.images.save(bitmap, "wallpaper-") } finally { bitmap.recycle() }
    }

    fun useVideo(photo: Boolean = false, open: () -> java.io.InputStream?) = changePaper { c.images.importMotion(photo, open) }

    fun wallpaperAudio(sound: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(wallpaperSound = sound) } }
    }

    private suspend fun releasePaper(name: String?) {
        if (name == null || !name.matches(Regex("(wallpaper|motion)-[a-fA-F0-9-]+[.](jpg|png)"))) return
        val latest = c.settings.current()
        if (latest.wallpaper == name || latest.bubblePresets.any { it.look?.file == name } ||
            previousBubblePreset?.second?.look?.file == name) return
        withContext(Dispatchers.IO) {
            c.images.delete(listOf(name))
            if (name.startsWith("motion-")) c.images.motionFile(name).delete()
        }
    }

    private fun changePaper(paper: StudioPaper? = null, create: suspend () -> String?) {
        if (wallpaperBusy) return
        val id = companionId
        wallpaperBusy = true
        wallpaperError = null
        viewModelScope.launch {
            var newFile: String? = null
            try {
                val file = withContext(Dispatchers.IO) { create() }
                newFile = file
                val tone = withContext(Dispatchers.IO) { file?.let { c.images.thumbnail(it) }?.let { WallpaperAnalyzer.analyze(it) } }
                val old = previousBubblePreset?.second?.look?.file
                c.settings.update { before ->
                    previousBubblePreset = id to BubblePreset.capture(before, id, "切换前", full = true)
                    val base = if (paper == null) before else paper.preset().apply(before,id)
                    base.copy(wallpaper = file, wallpaperSound = false, wallpaperDark = tone?.dark,
                        glassMode = if (paper == null) before.glassMode else GlassMode.Auto,
                        wallpaperHue = tone?.hue, wallpaperChroma = tone?.chroma,
                        wallpaperTrough = tone?.trough, wallpaperPeak = tone?.peak)
                }
                releasePaper(old)
            } catch (e: Exception) {
                wallpaperError = "更换失败，${e.message ?: "请换一个文件"}"
                releasePaper(newFile)
            } finally { wallpaperBusy = false }
        }
    }

    fun resetWallpaper() = changePaper { null }

    fun setGlassMode(mode: GlassMode) {
        viewModelScope.launch { c.settings.update { it.copy(glassMode = mode) } }
    }

    /** The colour of the person's own bubbles (ARGB); null follows the wallpaper. */
    fun setMyBubble(argb: Int?) {
        viewModelScope.launch { c.settings.update { it.copy(myBubble = argb) } }
    }

    var bubblePresetBusy by mutableStateOf(false)
        private set
    var bubblePresetMessage by mutableStateOf<String?>(null)
        private set
    var canUndoLook by mutableStateOf(false)
        private set
    private var previousBubblePreset: Pair<Long, com.cleo.cleos.data.BubblePreset>? = null
        set(value) {
            field = value
            canUndoLook = value != null
        }

    fun saveBubblePreset(name: String, full: Boolean = false) {
        val id = companionId
        viewModelScope.launch {
            c.settings.update {
                if (it.bubblePresets.size >= 50) { bubblePresetMessage = "最多保存 50 套方案，请先删除不用的方案。"; it }
                else { bubblePresetMessage = "已保存方案。"; it.copy(bubblePresets = it.bubblePresets + com.cleo.cleos.data.BubblePreset.capture(it, id, name, full)) }
            }
        }
    }
    fun applyBubblePreset(preset: com.cleo.cleos.data.BubblePreset) {
        val id = companionId
        viewModelScope.launch {
            val old = previousBubblePreset?.second?.look?.file
            c.settings.update {
                previousBubblePreset = id to BubblePreset.capture(it, id, "切换前", full = preset.look != null)
                bubblePresetMessage = "已使用「${preset.name}」，可撤回这次切换。"
                preset.apply(it, id)
            }
            releasePaper(old)
        }
    }
    fun undoBubblePreset() {
        val previous = previousBubblePreset ?: return
        viewModelScope.launch {
            val old = c.settings.current().wallpaper
            c.settings.update { previous.second.apply(it, previous.first) }
            releasePaper(old)
        }
        previousBubblePreset = null
        bubblePresetMessage = "已恢复切换前的外观。"
    }
    fun deleteBubblePreset(id: String) {
        viewModelScope.launch {
            val old = c.settings.current().bubblePresets.find { it.id == id }?.look?.file
            c.settings.update { it.copy(bubblePresets = it.bubblePresets.filter { preset -> preset.id != id }) }
            releasePaper(old)
        }
    }
    fun exportBubblePreset(id: String, open: () -> java.io.OutputStream?) {
        if (bubblePresetBusy) return
        bubblePresetBusy = true; bubblePresetMessage = null
        viewModelScope.launch {
            try {
                val preset = settings.value.bubblePresets.find { it.id == id } ?: error("方案已删除。")
                withContext(Dispatchers.IO) { val stream = open() ?: error("无法创建文件。")
                    stream.use { com.cleo.cleos.data.BubblePackage(c.images).export(preset, it) } }
                bubblePresetMessage = "方案已导出。"
            } catch (e: Exception) { bubblePresetMessage = "导出失败：${e.message ?: "请重试"}" }
            finally { bubblePresetBusy = false }
        }
    }
    fun importBubblePreset(full: Boolean = false, open: () -> java.io.InputStream?) {
        if (bubblePresetBusy) return
        if (settings.value.bubblePresets.size >= 50) { bubblePresetMessage = "最多保存 50 套方案，请先删除不用的方案。"; return }
        bubblePresetBusy = true; bubblePresetMessage = null
        viewModelScope.launch {
            try {
                val preset = withContext(Dispatchers.IO) { val stream = open() ?: error("无法打开文件。")
                    stream.use { com.cleo.cleos.data.BubblePackage(c.images).import(it, full) } }
                c.settings.update { it.copy(bubblePresets = it.bubblePresets + preset) }
                bubblePresetMessage = "已导入「${preset.name}」，点使用即可切换。"
            } catch (e: Exception) { bubblePresetMessage = "导入失败：${e.message ?: "文件无法读取"}" }
            finally { bubblePresetBusy = false }
        }
    }

    fun setBubbleTheme(mine: Boolean, theme: String) {
        val id = companionId.toString()
        val chosen = com.cleo.cleos.ui.chat.BubbleThemes.valid(theme)
        viewModelScope.launch {
            c.settings.update { if (mine) it.copy(myBubbleTheme = chosen)
                else it.copy(taBubbleThemes = it.taBubbleThemes + (id to chosen)) }
        }
    }

    fun setBubblePadding(horizontal: Int, vertical: Int) {
        viewModelScope.launch { c.settings.update { it.copy(bubblePaddingX = horizontal.coerceIn(6, 24), bubblePaddingY = vertical.coerceIn(4, 16)) } }
    }

    fun setToolLimitEnabled(enabled: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(toolLimitEnabled = enabled) } }
    }

    fun setToolRounds(value: Int) {
        viewModelScope.launch { c.settings.update { it.copy(toolRounds = value.coerceIn(1, 50)) } }
    }

    fun setPlainReplies(enabled: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(plainReplies = enabled) } }
    }

    fun setMessageSpacing(value: Int) {
        viewModelScope.launch { c.settings.update { it.copy(messageSpacing = com.cleo.cleos.data.BubbleSpacing.normalized(value)) } }
    }

    fun setBubbleDecoration(value: com.cleo.cleos.data.BubbleDecoration) {
        viewModelScope.launch { c.settings.update { it.copy(bubbleDecoration = value.normalized()) } }
    }

    fun setBubbleBackground(mine: Boolean, theme: String, value: com.cleo.cleos.data.BubbleBackground?) {
        val key = com.cleo.cleos.data.BubbleBackground.key(mine, companionId, theme)
        viewModelScope.launch { c.settings.update { it.copy(bubbleBackgrounds = if (value == null) it.bubbleBackgrounds - key else it.bubbleBackgrounds + (key to value.normalized())) } }
    }

    /** The TA's voice messages beside the ear on headphones (EarVoice). */
    fun setEarVoice(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(earVoice = on) } }
    }

    fun setExpandVoiceText(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(expandVoiceText = on) } }
    }

    /** Whether the TA's thinking shows as a card in the chat. Only the drawing changes. */
    fun setInspiration(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(inspirationEnabled = on) } }
    }

    fun setShowThought(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(showThought = on) } }
    }

    fun setMessageRichText(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(messageRichText = on) } }
    }
    internal val nativeMultimodalKey: String
        get() = com.cleo.cleos.ai.NativeModel.key(companionId, companionCreatedAt)

    internal fun changeVideoPlan(change: (com.cleo.cleos.ai.VideoPlan) -> com.cleo.cleos.ai.VideoPlan) {
        if (companionId == 0L) return
        val key = nativeMultimodalKey
        viewModelScope.launch {
            c.settings.update {
                val plan = com.cleo.cleos.ai.VideoPlan.read(it.videoOptions, key)
                it.copy(videoOptions = change(plan).save(it.videoOptions, key))
            }
        }
    }

    internal fun setNativeMultimodal(on: Boolean) {
        val key = nativeMultimodalKey
        if (companionId == 0L) return
        viewModelScope.launch {
            c.settings.update { it.copy(nativeMultimodal = if (on) it.nativeMultimodal + key else it.nativeMultimodal - key) }
        }
    }

    internal fun setAnswerExplanation(key: String, on: Boolean) {
        viewModelScope.launch {
            c.settings.update {
                val models = it.answerExplanationModels
                it.copy(answerExplanationModels = if (on) models + key else models - key)
            }
        }
    }

    fun setMessageColors(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(messageColors = on) } }
    }
    fun setShowTokenUsage(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(showTokenUsage = on) } }
    }

    fun setHideChatModelName(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(hideChatModelName = on) } }
    }

    fun setEnterToSend(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(enterToSend = on) } }
    }

    fun setAutoTranslateMessages(on: Boolean) {
        viewModelScope.launch { c.settings.update { it.copy(autoTranslateMessages = on) } }
    }

    fun setMessageTranslationLanguage(language: String) {
        viewModelScope.launch {
            c.settings.update { it.copy(messageTranslationLanguage = MessageTranslationRules.language(language)) }
        }
    }

    var backupBusy by mutableStateOf(false)
        private set
    var backupMessage by mutableStateOf<String?>(null)
        private set
    var canUndoRestore by mutableStateOf(c.backup.hasSnapshot)
        private set

    fun exportBackup(uri: Uri) = runBackup("导出了") { c.backup.export(uri) }

    // A reply still running would write into conversations that are about to be replaced.
    fun restoreBackup(uri: Uri) = runBackup("恢复了") {
        c.incomingCalls.pause()
        c.groupChat.stopAll()
        try {
            c.translations.pause(); c.chat.stopAll(); c.feedVisits.stopAll(); c.worldWritingScheduler.stopAll(); c.worldReading.stopAll(); c.worldAlbumScheduler.stopAll(); c.worldPictureScheduler.stopAll(); c.worldOutsideScheduler.stopAll(); c.worldTopicScheduler.stopAll(); c.world.stopAll(); c.worldOutside.stopAll(); c.worldPictures.stopAll(); c.worldAlbum.stopAll()
            c.backup.restore(uri)
        } finally { c.translations.resume(); c.incomingCalls.resume(); c.groupChat.resume(); c.freeTopics.restore(); c.feedVisits.restore(); c.worldWritingScheduler.restore(); c.worldReading.restore(); c.worldAlbumScheduler.restore(); c.worldPictureScheduler.restore(); c.worldOutside.resume(); c.worldPictures.resume(); c.worldAlbum.resume(); c.worldOutsideScheduler.restore(); c.worldTopicScheduler.restore() }
    }

    fun undoRestore() = runBackup("撤销了，回到恢复前：") {
        c.incomingCalls.pause()
        c.groupChat.stopAll()
        try {
            c.translations.pause(); c.chat.stopAll(); c.feedVisits.stopAll(); c.worldWritingScheduler.stopAll(); c.worldReading.stopAll(); c.worldAlbumScheduler.stopAll(); c.worldPictureScheduler.stopAll(); c.worldOutsideScheduler.stopAll(); c.worldTopicScheduler.stopAll(); c.world.stopAll(); c.worldOutside.stopAll(); c.worldPictures.stopAll(); c.worldAlbum.stopAll()
            c.backup.undoRestore()
        } finally { c.translations.resume(); c.incomingCalls.resume(); c.groupChat.resume(); c.freeTopics.restore(); c.feedVisits.restore(); c.worldWritingScheduler.restore(); c.worldReading.restore(); c.worldAlbumScheduler.restore(); c.worldPictureScheduler.restore(); c.worldOutside.resume(); c.worldPictures.resume(); c.worldAlbum.resume(); c.worldOutsideScheduler.restore(); c.worldTopicScheduler.restore() }
    }

    /** Import progress and status, shared with the other foreign file picker. */
    var memoryBusy by mutableStateOf(false)
        private set
    var memoryMessage by mutableStateOf<String?>(null)
        private set
    internal var deepSeekPreview by mutableStateOf<com.cleo.cleos.data.DeepSeekPreview?>(null)
        private set

    internal fun previewDeepSeek(uri: Uri) {
        if (memoryBusy || backupBusy || desktopTransfer.busy || companionId <= 0L) return
        val owner = companionId
        val name = aiName.ifBlank { "当前 TA" }
        memoryBusy = true
        memoryMessage = "正在读取 DeepSeek 会话索引…"
        viewModelScope.launch {
            try {
                deepSeekPreview = c.deepSeekImports.preview(uri, owner, name)
                memoryMessage = null
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: ImportException) { memoryMessage = e.message }
            catch (_: Exception) { memoryMessage = "无法打开这份 DeepSeek 导出包" }
            finally { memoryBusy = false }
        }
    }

    internal fun closeDeepSeekPreview() { deepSeekPreview = null }

    internal fun importDeepSeek(selected: Set<String>, includeImages: Boolean, suggestMemories: Boolean) {
        val preview = deepSeekPreview ?: return
        if (memoryBusy || backupBusy || desktopTransfer.busy || selected.isEmpty()) return
        deepSeekPreview = null
        memoryBusy = true
        memoryMessage = "正在打开 DeepSeek 导出包…"
        viewModelScope.launch {
            try {
                val result = c.deepSeekImports.run(preview, selected, includeImages) { processed, total ->
                    withContext(Dispatchers.Main.immediate) { memoryMessage = "正在导入 DeepSeek · $processed / $total 段" }
                }
                val sources = preview.sessions.filter { it.id in selected }.map { it.sourceKey }
                val summary = if (result.sessions == 0 && result.skipped == selected.size) "选中的会话已导入。" else result.summary()
                memoryMessage = if (!suggestMemories) summary else {
                    memoryMessage = "$summary 正在提取记忆建议…"
                    val outcome = try {
                        val count = c.deepSeekMemory.suggest(preview.companionId, sources)
                        if (count == 0) "没有可新添的记忆建议。" else "已生成 $count 条记忆建议，可到「记忆 → 整理与改动」查看。"
                    } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                    catch (e: IllegalArgumentException) { "记忆提取未完成。 ${e.message.orEmpty()}" }
                    catch (e: IllegalStateException) { "记忆提取未完成。 ${e.message.orEmpty()}" }
                    catch (_: Exception) { "记忆提取未完成，可以重新选择这些会话再试。" }
                    "$summary $outcome"
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: ImportException) { memoryMessage = e.message }
            catch (_: Exception) { memoryMessage = "导入中断。已经导入的会话会保留，再选这份文件可以接着导入" }
            finally { memoryBusy = false }
        }
    }

    /**
     * Brings a file from another app in: a 角色卡 (one TA each, and everything else in the file
     * goes to the first of them), a world book, a memory store, a chat log — any of the four, or
     * several at once. Nothing already here is touched: a memory of the same name only gets the
     * details it was missing, a 设定 entry that is already there is left be, and a memory whose
     * kind is full goes to 设定 rather than nowhere.
     */
    fun importMemoryFile(uri: Uri) {
        if (memoryBusy || backupBusy || desktopTransfer.busy) return
        val id = companionId
        if (id <= 0L) return
        memoryBusy = true
        memoryMessage = null
        viewModelScope.launch {
            try {
                val r = c.imports.import(uri, id)
                memoryMessage = r.said()
                // A 角色卡 makes a TA (a file of cards, one each) and switches to the first:
                // the fields here follow, so what is typed next is about the one just imported.
                r.newTaId?.let { made ->
                    persist()
                    c.companions.select(made)
                    load(c.companions.current())
                }
            } catch (e: ImportException) {
                memoryMessage = e.message
            } catch (e: Exception) {
                memoryMessage = "出错了：${e.message ?: e.javaClass.simpleName}"
            } finally {
                memoryBusy = false
            }
        }
    }

    // App scope: a restore half done because the screen was closed is the worst outcome.
    private fun runBackup(done: String, action: suspend () -> Any) {
        if (backupBusy || memoryBusy || desktopTransfer.busy) return
        backupBusy = true
        backupMessage = null
        c.appScope.launch {
            val message = try {
                "$done ${action()}"
            } catch (e: Exception) {
                (e as? com.cleo.cleos.data.BackupException)?.message ?: "出错了：${e.message ?: e.javaClass.simpleName}"
            }
            withContext(Dispatchers.Main) {
                backupMessage = message
                backupBusy = false
                canUndoRestore = c.backup.hasSnapshot
            }
        }
    }

    override fun onCleared() {
        val old = previousBubblePreset?.second?.look?.file
        previousBubblePreset = null
        if (old != null) c.appScope.launch { releasePaper(old) }
        desktopTransfer.cancel()
        speechPlayer?.release()
        speechPlayer = null
        c.appScope.launch {
            persist()
        }
    }
}
