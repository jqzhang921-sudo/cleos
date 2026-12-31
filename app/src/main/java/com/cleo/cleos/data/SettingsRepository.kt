package com.cleo.cleos.data

import android.content.Context
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.cleo.cleos.ai.Greeting
import com.cleo.cleos.ai.ReplyWhen
import com.cleo.cleos.ai.Speech
import com.cleo.cleos.ai.ToolGroup
import com.cleo.cleos.glass.GlassPart
import com.cleo.cleos.glass.GlassTuning
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json

enum class GlassMode { Auto, Light, Dark }

/**
 * Settings for the whole app and for the person. Each TA's own (name, persona, model,
 * avatar) lives in their CompanionEntity.
 */
data class AppSettings(
    val photoLibrary: PhotoLibrary = PhotoLibrary.Openverse,
    val imageGeneration: ImageGenerationSettings = ImageGenerationSettings(),
    val memoryEmbedding: MemoryEmbeddingSettings = MemoryEmbeddingSettings(),
    /** Per-TA opt-in for gallery photos in their own feed posts. */
    val feedPhotoTas: Set<Long> = emptySet(),
    val feedInterests: String = "",
    val feedRssUrl: String = "",
    val feedNewsSources: String = "",
    val feedCover: String? = null,
    val feedBackground: String? = null,
    val feedShade: Int = 60,
    val feedBio: String = "",
    val userName: String = "",
    /** How many recent messages go to the model with each turn. */
    val historySize: Int = 40,
    /** File name inside ImageStore, or null for the built-in wallpaper. */
    val wallpaper: String? = null,
    val wallpaperSound: Boolean = false,
    val glassMode: GlassMode = GlassMode.Auto,
    val glassAutoTint: Boolean = true,
    /** Wallpaper analysis, cached so startup doesn't decode the image to pick colours. */
    val wallpaperDark: Boolean? = null,
    val wallpaperHue: Float? = null,
    val wallpaperChroma: Float? = null,
    val wallpaperTrough: Float? = null,
    val wallpaperPeak: Float? = null,
    /** Glass the user tuned in the glass lab and applied, per part. */
    val glassTuning: Map<GlassPart, GlassTuning> = emptyMap(),
    /**
     * What the model may do. Reading the person's diary starts off: it is the one tool
     * that hands the model something private, so it waits to be asked for. So do location and
     * the calendar, which need a permission asked for when their switch is turned on.
     */
    val tools: Set<ToolGroup> = setOf(
        ToolGroup.Messages,
        ToolGroup.Todos,
        ToolGroup.AiDiary,
        ToolGroup.Secrets,
        ToolGroup.Avatar,
        ToolGroup.Weather,
        ToolGroup.Letters,
        ToolGroup.WalletGifts,
        ToolGroup.Memory,
        ToolGroup.Lore,
        ToolGroup.Alarm,
        ToolGroup.Stickers,
        ToolGroup.Pat,
        ToolGroup.Feed,
        ToolGroup.FeedActions,
    ),
    /** Where "今天天气怎么样" means, when the model isn't told a city. */
    val weatherCity: String = "",
    /** A file name inside ImageStore, or null for the lettered circle. */
    val userAvatar: String? = null,
    /** Device-local opt-in: full-screen intent can also show an incoming-call page while locked. */
    val persistentIncomingAlerts: Boolean = false,
    /** Avatars beside the bubbles in the chat. */
    val chatAvatars: Boolean = true,
    /** Beside every bubble, the way WeChat does; otherwise once for several in a row from one side. */
    val avatarEachMessage: Boolean = false,
    val squareChatAvatars: Boolean = false,
    val chatRemarks: Map<String, String> = emptyMap(),
    /** How big the chat's text is, in sp (ChatType.SIZES). */
    val chatTextSize: Int = 15,
    val stickerSizeDp: Int = 120,
    val inspirationEnabled: Boolean = true,
    /** Voice transcripts start collapsed unless the person prefers reading alongside audio. */
    val expandVoiceText: Boolean = false,
    /** Whether the TA's thinking shows as a card in the chat ("想了 12 秒"). Purely how it is drawn. */
    val showThought: Boolean = true,
    /** Optional usage labels and details; recording and billing are unaffected. */
    val showTokenUsage: Boolean = false,
    val hideChatModelName: Boolean = false,
    val enterToSend: Boolean = false,
    val deepSeekWebSearch: Boolean = false,
    val autoTranslateMessages: Boolean = false,
    val messageTranslationLanguage: String = MessageTranslationRules.DEFAULT_LANGUAGE,
    val messageRichText: Boolean = true,
    val messageColors: Boolean = false,
    val answerExplanationModels: Set<String> = emptySet(),
    /** 拍一拍 (Pats): the verb's one character, what follows the TA's name, and whether the phone buzzes. */
    val patVerb: String = Pats.VERB,
    val patSuffix: String = "",
    val patBuzz: Boolean = true,
    /** The colour of the person's own bubbles (ARGB), still glass; null follows the wallpaper. */
    val myBubble: Int? = null,
    val myBubbleTheme: String = "glass",
    val bubblePaddingX: Int = 10,
    val bubblePaddingY: Int = 6,
    val toolLimitEnabled: Boolean = true,
    val toolRounds: Int = 10,
    val plainReplies: Boolean = false,
    val messageSpacing: Int = BubbleSpacing.DEFAULT,
    val bubblePresets: List<BubblePreset> = emptyList(),
    val bubbleDecoration: BubbleDecoration = BubbleDecoration(),
    val bubbleBackgrounds: Map<String, BubbleBackground> = emptyMap(),
    /** Each TA can use a different theme; keys are companion ids, preserved by backups. */
    val taBubbleThemes: Map<String, String> = emptyMap(),
    val quietListening: Map<String, Int> = emptyMap(),
    val playlists: Map<String, List<SharedSong>> = emptyMap(),
    /** The notification permission was asked for once already; after that it is theirs to change in settings. */
    val notificationsAsked: Boolean = false,
    /** When a letter's reply should come, as picked the last time one was sent. */
    val letterReply: ReplyWhen = ReplyWhen.Hours,
    /** The least time, in days, between two letters a TA writes of their own. */
    val holidayLetters: Map<String, HolidayPlan> = emptyMap(),
    val letterEveryDays: Int = 5,
    val defaultEnvelopeTheme: String = "ink-white",
    val customEnvelopeThemes: List<EnvelopeSnapshot> = emptyList(),
    val aiEnvelopeChoice: Boolean = false,
    /** Where voice messages are turned into text (an OpenAI-shaped /audio/transcriptions), and with which model. */
    val voiceBaseUrl: String = "",
    val nativeMultimodal: Set<String> = emptySet(),
    val videoOptions: Set<String> = emptySet(),
    val voiceModel: String = "",
    /** The TA's voice messages: which service makes them (a VoiceService key; empty for none yet). */
    val speechEngine: String = "",
    /** The voice picked on each service that has a list (VoiceService key to voice id); none picked is its first. */
    val speechVoices: Map<String, String> = emptyMap(),
    /** MiniMax's international site rather than the mainland's: each has its own keys. */
    val minimaxGlobal: Boolean = false,
    /** VoiceService.Other, any OpenAI-shaped /audio/speech: its address, model and voice. */
    val speechBaseUrl: String = "",
    val speechModel: String = "",
    val speechVoice: String = "",
    val elevenVoice: String = "",
    val elevenModel: String = "",
    /** The TA's voice messages played beside the ear when headphones are on (EarVoice). */
    val earVoice: Boolean = true,
)

/**
 * The one TA there was before there could be several, as the settings kept them. Read once,
 * to make that TA's CompanionEntity; nothing writes these keys any more.
 */
data class LegacyTa(
    val name: String,
    val persona: String,
    val baseUrl: String,
    val model: String,
    val avatar: String?,
    val avatarEmoji: String?,
    val knownSince: Long?,
)

/** [models]: for a service whose API lists none, the ones it is known to have, to pick from. */
data class ApiPreset(val name: String, val baseUrl: String, val defaultModel: String, val models: List<String> = emptyList())

/** Starting points only; the settings screen can list what an endpoint really serves. */
object ApiPresets {
    val DeepSeek = ApiPreset("DeepSeek", "https://api.deepseek.com", "deepseek-v4-flash")
    val all = listOf(
        DeepSeek,
        ApiPreset("Gemini", com.cleo.cleos.ai.NativeModel.GEMINI_BASE, com.cleo.cleos.ai.NativeModel.GEMINI_CHAT),
        ApiPreset("千问 · 新加坡", com.cleo.cleos.ai.QwenCloud.SINGAPORE, com.cleo.cleos.ai.NativeModel.QWEN_CHAT),
        ApiPreset("千问 · 北京", com.cleo.cleos.ai.QwenCloud.BEIJING, com.cleo.cleos.ai.NativeModel.QWEN_CHAT),
        // GLM-5.3-Flash: cheap (a tenth of GLM-5.3), and it sees pictures, which the chat sends.
        // Its API has no list of models; these are the chat ones its docs name (2026-10).
        ApiPreset(
            "智谱",
            "https://open.bigmodel.cn/api/paas/v4",
            "glm-5.3-flash",
            models = listOf(
                "glm-5.3", "glm-5.3-flash", "glm-5.3-flashx", "glm-5.2", "glm-5.1", "glm-5", "glm-5-turbo",
                "glm-4.7", "glm-4.7-flashx", "glm-4.7-flash", "glm-4.6", "glm-4.6v", "glm-4.6v-flash", "glm-4.5-air", "glm-4.5-flash",
            ),
        ),
        ApiPreset("OpenAI", "https://api.openai.com/v1", "gpt-4o-mini"),
        ApiPreset("硅基流动", "https://api.siliconflow.cn/v1", "deepseek-ai/DeepSeek-V3"),
        ApiPreset("Kimi", "https://api.moonshot.cn/v1", "moonshot-v1-8k"),
        ApiPreset("OpenRouter", "https://openrouter.ai/api/v1", "openai/gpt-4o-mini"),
    )

    /** The preset whose address [baseUrl] is, if any. */
    fun at(baseUrl: String): ApiPreset? = all.firstOrNull { it.baseUrl == baseUrl.trim().trimEnd('/') }
}

private val Context.settingsStore by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private fun chatVisionKey(owner: Long, createdAt: Long) = stringPreferencesKey("chat_vision:$owner:$createdAt")

    fun chatVision(owner: Long, createdAt: Long): Flow<ChatVisionSettings> =
        context.settingsStore.data.map { ChatVisionSettings.decode(it[chatVisionKey(owner, createdAt)]) }

    suspend fun setChatVision(owner: Long, createdAt: Long, config: ChatVisionSettings) {
        context.settingsStore.edit { it[chatVisionKey(owner, createdAt)] = config.encode() }
    }

    private object Keys {
        // The one TA of before (see LegacyTa).
        val apiBaseUrl = stringPreferencesKey("api_base_url")
        val apiModel = stringPreferencesKey("api_model")
        val aiName = stringPreferencesKey("ai_name")
        val persona = stringPreferencesKey("persona")
        val aiAvatar = stringPreferencesKey("ai_avatar")
        val aiAvatarEmoji = stringPreferencesKey("ai_avatar_emoji")
        val knownSince = longPreferencesKey("known_since")

        val userName = stringPreferencesKey("user_name")
        val historySize = intPreferencesKey("history_size")
        val wallpaperSound = booleanPreferencesKey("wallpaper_sound")
        val wallpaper = stringPreferencesKey("wallpaper")
        val glassMode = stringPreferencesKey("glass_mode")
        val glassAutoTint = booleanPreferencesKey("glass_auto_tint")
        val wallpaperDark = stringPreferencesKey("wallpaper_dark")
        val wallpaperHue = floatPreferencesKey("wallpaper_hue")
        val wallpaperChroma = floatPreferencesKey("wallpaper_chroma")
        val wallpaperTrough = floatPreferencesKey("wallpaper_trough")
        val wallpaperPeak = floatPreferencesKey("wallpaper_peak")
        val glassTuning = stringPreferencesKey("glass_tuning")
        val tools = stringPreferencesKey("tools")
        val photoLibrary = stringPreferencesKey("photo_library")
        val imageGeneration = stringPreferencesKey("image_generation")
        val memoryEmbedding = stringPreferencesKey("memory_embedding")
        val feedPhotoTas = stringPreferencesKey("feed_photo_tas")
        val weatherCity = stringPreferencesKey("weather_city")
        val userAvatar = stringPreferencesKey("user_avatar")
        val persistentIncomingAlerts = booleanPreferencesKey("persistent_incoming_alerts")
        val chatAvatars = booleanPreferencesKey("chat_avatars")
        val squareChatAvatars = booleanPreferencesKey("square_chat_avatars")
        val chatRemarks = stringPreferencesKey("chat_remarks")
        val avatarEachMessage = booleanPreferencesKey("avatar_each_message")
        val chatTextSize = intPreferencesKey("chat_text_size")
        val stickerSizeDp = intPreferencesKey("sticker_size_dp")
        val inspirationEnabled = booleanPreferencesKey("inspiration_enabled")
        val expandVoiceText = booleanPreferencesKey("expand_voice_text")
        val showThought = booleanPreferencesKey("show_thought")
        val showTokenUsage = booleanPreferencesKey("show_token_usage")
        val hideChatModelName = booleanPreferencesKey("hide_chat_model_name")
        val enterToSend = booleanPreferencesKey("enter_to_send")
        val deepSeekWebSearch = booleanPreferencesKey("deepseek_web_search")
        val autoTranslateMessages = booleanPreferencesKey("auto_translate_messages")
        val messageTranslationLanguage = stringPreferencesKey("message_translation_language")
        val messageRichText = booleanPreferencesKey("message_rich_text")
        val messageColors = booleanPreferencesKey("message_colors")
        val answerExplanationModels = stringSetPreferencesKey("answer_explanation_models")
        val patVerb = stringPreferencesKey("pat_verb")
        val patSuffix = stringPreferencesKey("pat_suffix")
        val patBuzz = booleanPreferencesKey("pat_buzz")
        val feedInterests = stringPreferencesKey("feed_interests")
        val feedRssUrl = stringPreferencesKey("feed_rss_url")
        val feedNewsSources = stringPreferencesKey("feed_news_sources")
        val feedCover = stringPreferencesKey("feed_cover")
        val feedBackground = stringPreferencesKey("feed_background")
        val feedShade = intPreferencesKey("feed_shade")
        val feedBio = stringPreferencesKey("feed_bio")
        val myBubble = intPreferencesKey("my_bubble")
        val myBubbleTheme = stringPreferencesKey("my_bubble_theme")
        val bubblePaddingX = intPreferencesKey("bubble_padding_x")
        val bubblePaddingY = intPreferencesKey("bubble_padding_y")
        val toolLimitEnabled = booleanPreferencesKey("tool_limit_enabled")
        val toolRounds = intPreferencesKey("tool_rounds")
        val plainReplies = booleanPreferencesKey("plain_replies")
        val messageSpacing = intPreferencesKey("message_spacing")
        val bubblePresets = stringPreferencesKey("bubble_presets")
        val bubbleDecoration = stringPreferencesKey("bubble_decoration")
        val bubbleBackgrounds = stringPreferencesKey("bubble_backgrounds")
        val taBubbleThemes = stringPreferencesKey("ta_bubble_themes")
        val quietListening = stringPreferencesKey("quiet_listening_v1")
        val playlists = stringPreferencesKey("shared_playlists")
        val notificationsAsked = booleanPreferencesKey("notifications_asked")
        val letterReply = stringPreferencesKey("letter_reply")
        val holidayLetters = stringPreferencesKey("holiday_letters_v1")
        val letterEveryDays = intPreferencesKey("letter_every_days")
        val defaultEnvelopeTheme = stringPreferencesKey("default_envelope_theme")
        val customEnvelopeThemes = stringPreferencesKey("custom_envelope_themes")
        val aiEnvelopeChoice = booleanPreferencesKey("ai_envelope_choice")
        val voiceBaseUrl = stringPreferencesKey("voice_base_url")
        val nativeMultimodal = stringSetPreferencesKey("native_multimodal_tas")
        val videoOptions = stringSetPreferencesKey("video_options")
        val voiceModel = stringPreferencesKey("voice_model")
        val speechEngine = stringPreferencesKey("speech_engine")
        val speechBaseUrl = stringPreferencesKey("speech_base_url")
        val speechModel = stringPreferencesKey("speech_model")
        val speechVoice = stringPreferencesKey("speech_voice")
        val elevenVoice = stringPreferencesKey("eleven_voice")
        val elevenModel = stringPreferencesKey("eleven_model")
        val speechVoices = stringPreferencesKey("speech_voices")
        val minimaxGlobal = booleanPreferencesKey("minimax_global")
        val earVoice = booleanPreferencesKey("ear_voice")
        val currentConversation = stringPreferencesKey("current_conversation")
        val previousConversation = longPreferencesKey("previous_conversation")
        val conversationSwitchedAt = longPreferencesKey("conversation_switched_at")
        val currentGroup = longPreferencesKey("current_group")
        val currentCompanion = longPreferencesKey("current_companion")
        val morningGreeted = longPreferencesKey("morning_greeted")
        val nightGreeted = longPreferencesKey("night_greeted")
    }

    // Device-local presentation only; changing this never rewrites todo records.
    private val todoCalendarKey = booleanPreferencesKey("todo_calendar_view")
    val todoCalendar: Flow<Boolean> = context.settingsStore.data.map { it[todoCalendarKey] ?: false }
    suspend fun setTodoCalendar(enabled: Boolean) {
        context.settingsStore.edit { it[todoCalendarKey] = enabled }
    }

    private val homeCompanionOrderKey = stringPreferencesKey("home_companion_order")
    internal val homeCompanionOrder: Flow<List<Long>> = context.settingsStore.data.map { prefs ->
        prefs[homeCompanionOrderKey].orEmpty().split(',').mapNotNull { it.toLongOrNull()?.takeIf { id -> id > 0 } }.distinct()
    }
    internal suspend fun setHomeCompanionOrder(order: List<Long>) {
        context.settingsStore.edit { it[homeCompanionOrderKey] = order.distinct().joinToString(",") }
    }

    private val ticketColorKey = stringPreferencesKey("wallet_ticket_color")
    val ticketColor: Flow<String> = context.settingsStore.data.map { it[ticketColorKey] ?: "auto" }
    suspend fun setTicketColor(value: String) {
        context.settingsStore.edit { it[ticketColorKey] = value }
    }

    private val walletCardOnlyKey = booleanPreferencesKey("wallet_card_only")
    val walletCardOnly: Flow<Boolean> = context.settingsStore.data.map { it[walletCardOnlyKey] ?: false }
    suspend fun toggleWalletCardOnly() {
        context.settingsStore.edit { it[walletCardOnlyKey] = !(it[walletCardOnlyKey] ?: false) }
    }

    val settings: Flow<AppSettings> = context.settingsStore.data.map { it.toSettings() }

    suspend fun current(): AppSettings = settings.first()

    private fun Preferences.toSettings(): AppSettings {
        val d = AppSettings()
        // Before each voice service had its own place, "api" stood for all the OpenAI-shaped ones.
        val (speechEngine, speechVoices) = Speech.migrate(
            this[Keys.speechEngine] ?: d.speechEngine,
            this[Keys.speechBaseUrl].orEmpty(),
            this[Keys.speechVoice].orEmpty(),
            decodeVoices(this[Keys.speechVoices]),
        )
        return AppSettings(
            feedInterests = this[Keys.feedInterests].orEmpty(),
            feedRssUrl = this[Keys.feedRssUrl].orEmpty(),
            feedNewsSources = this[Keys.feedNewsSources].orEmpty(),
            feedCover = this[Keys.feedCover],
            feedBackground = this[Keys.feedBackground],
            feedShade = (this[Keys.feedShade] ?: 60).coerceIn(0, 95),
            feedBio = this[Keys.feedBio].orEmpty(),
            userName = this[Keys.userName] ?: d.userName,
            historySize = this[Keys.historySize] ?: d.historySize,
            wallpaper = this[Keys.wallpaper],
            wallpaperSound = this[Keys.wallpaperSound] ?: false,
            glassMode = this[Keys.glassMode]?.let { runCatching { GlassMode.valueOf(it) }.getOrNull() } ?: d.glassMode,
            glassAutoTint = this[Keys.glassAutoTint] ?: d.glassAutoTint,
            wallpaperDark = this[Keys.wallpaperDark]?.toBooleanStrictOrNull(),
            wallpaperHue = this[Keys.wallpaperHue],
            wallpaperChroma = this[Keys.wallpaperChroma],
            wallpaperTrough = this[Keys.wallpaperTrough],
            wallpaperPeak = this[Keys.wallpaperPeak],
            glassTuning = decodeTuning(this[Keys.glassTuning]),
            tools = this[Keys.tools]?.let(::decodeTools) ?: d.tools,
            photoLibrary = PhotoLibrary.decode(this[Keys.photoLibrary]),
            imageGeneration = ImageGenerationSettings.decode(this[Keys.imageGeneration]),
            memoryEmbedding = MemoryEmbeddingSettings.decode(this[Keys.memoryEmbedding]),
            feedPhotoTas = decodeFeedPhotoTas(this[Keys.feedPhotoTas]),
            weatherCity = this[Keys.weatherCity] ?: d.weatherCity,
            userAvatar = this[Keys.userAvatar],
            persistentIncomingAlerts = this[Keys.persistentIncomingAlerts] ?: d.persistentIncomingAlerts,
            chatAvatars = this[Keys.chatAvatars] ?: d.chatAvatars,
            squareChatAvatars = this[Keys.squareChatAvatars] ?: false,
            chatRemarks = runCatching { tuningJson.decodeFromString<Map<String, String>>(this[Keys.chatRemarks] ?: "{}") }.getOrDefault(emptyMap()),
            avatarEachMessage = this[Keys.avatarEachMessage] ?: d.avatarEachMessage,
            chatTextSize = this[Keys.chatTextSize] ?: d.chatTextSize,
            stickerSizeDp = (this[Keys.stickerSizeDp] ?: d.stickerSizeDp).coerceIn(48, 160),
            inspirationEnabled = this[Keys.inspirationEnabled] ?: d.inspirationEnabled,
            expandVoiceText = this[Keys.expandVoiceText] ?: d.expandVoiceText,
            showThought = this[Keys.showThought] ?: d.showThought,
            showTokenUsage = this[Keys.showTokenUsage] ?: d.showTokenUsage,
            hideChatModelName = this[Keys.hideChatModelName] ?: d.hideChatModelName,
            enterToSend = this[Keys.enterToSend] ?: d.enterToSend,
            deepSeekWebSearch = this[Keys.deepSeekWebSearch] ?: d.deepSeekWebSearch,
            autoTranslateMessages = this[Keys.autoTranslateMessages] ?: d.autoTranslateMessages,
            messageTranslationLanguage = MessageTranslationRules.language(this[Keys.messageTranslationLanguage]),
            messageRichText = this[Keys.messageRichText] ?: d.messageRichText,
            messageColors = this[Keys.messageColors] ?: d.messageColors,
            answerExplanationModels = this[Keys.answerExplanationModels] ?: d.answerExplanationModels,
            patVerb = this[Keys.patVerb]?.takeIf { it.isNotBlank() } ?: d.patVerb,
            patSuffix = this[Keys.patSuffix] ?: d.patSuffix,
            patBuzz = this[Keys.patBuzz] ?: d.patBuzz,
            myBubble = this[Keys.myBubble],
            myBubbleTheme = this[Keys.myBubbleTheme] ?: "glass",
            bubblePaddingX = (this[Keys.bubblePaddingX] ?: 10).coerceIn(6, 24),
            bubblePaddingY = (this[Keys.bubblePaddingY] ?: 6).coerceIn(4, 16),
            toolLimitEnabled = this[Keys.toolLimitEnabled] ?: d.toolLimitEnabled,
            toolRounds = (this[Keys.toolRounds] ?: d.toolRounds).coerceIn(1, 50),
            plainReplies = this[Keys.plainReplies] ?: false,
            messageSpacing = BubbleSpacing.normalized(this[Keys.messageSpacing] ?: BubbleSpacing.DEFAULT),
            bubblePresets = runCatching { tuningJson.decodeFromString<List<BubblePreset>>(this[Keys.bubblePresets] ?: "[]").distinctBy { it.id }.take(50).map { it.normalized() } }.getOrDefault(emptyList()),
            bubbleDecoration = runCatching { tuningJson.decodeFromString<BubbleDecoration>(this[Keys.bubbleDecoration] ?: "{}").normalized() }.getOrDefault(BubbleDecoration()),
            bubbleBackgrounds = runCatching { tuningJson.decodeFromString<Map<String, BubbleBackground>>(this[Keys.bubbleBackgrounds] ?: "{}").mapValues { it.value.normalized() } }.getOrDefault(emptyMap()),
            taBubbleThemes = decodeVoices(this[Keys.taBubbleThemes]),
            quietListening = runCatching { tuningJson.decodeFromString<Map<String, Int>>(this[Keys.quietListening] ?: "{}") }.getOrDefault(emptyMap()),
            playlists = runCatching { tuningJson.decodeFromString<Map<String, List<SharedSong>>>(this[Keys.playlists] ?: "{}") }.getOrDefault(emptyMap()),
            notificationsAsked = this[Keys.notificationsAsked] ?: d.notificationsAsked,
            letterReply = ReplyWhen.of(this[Keys.letterReply]),
            holidayLetters = this[Keys.holidayLetters]?.let { raw ->
                runCatching { tuningJson.decodeFromString<Map<String, HolidayPlan>>(raw) }.getOrNull()
            }.orEmpty(),
            letterEveryDays = this[Keys.letterEveryDays] ?: d.letterEveryDays,
            defaultEnvelopeTheme = this[Keys.defaultEnvelopeTheme] ?: d.defaultEnvelopeTheme,
            customEnvelopeThemes = runCatching { EnvelopeThemes.custom(tuningJson.decodeFromString<List<EnvelopeSnapshot>>(this[Keys.customEnvelopeThemes] ?: "[]")) }.getOrDefault(emptyList()),
            aiEnvelopeChoice = this[Keys.aiEnvelopeChoice] ?: false,
            voiceBaseUrl = this[Keys.voiceBaseUrl] ?: d.voiceBaseUrl,
            nativeMultimodal = this[Keys.nativeMultimodal] ?: d.nativeMultimodal,
            videoOptions = this[Keys.videoOptions] ?: d.videoOptions,
            voiceModel = this[Keys.voiceModel] ?: d.voiceModel,
            speechEngine = speechEngine,
            speechVoices = speechVoices,
            minimaxGlobal = this[Keys.minimaxGlobal] ?: d.minimaxGlobal,
            speechBaseUrl = this[Keys.speechBaseUrl] ?: d.speechBaseUrl,
            speechModel = this[Keys.speechModel] ?: d.speechModel,
            speechVoice = this[Keys.speechVoice] ?: d.speechVoice,
            elevenVoice = this[Keys.elevenVoice] ?: d.elevenVoice,
            elevenModel = this[Keys.elevenModel] ?: d.elevenModel,
            earVoice = this[Keys.earVoice] ?: d.earVoice,
        )
    }

    suspend fun update(transform: (AppSettings) -> AppSettings) {
        context.settingsStore.edit { prefs ->
            val next = transform(prefs.toSettings())
            prefs[Keys.userName] = next.userName
            prefs[Keys.historySize] = next.historySize
            prefs[Keys.glassMode] = next.glassMode.name
            prefs[Keys.glassAutoTint] = next.glassAutoTint
            prefs[Keys.wallpaperSound] = next.wallpaperSound
            if (next.wallpaper != null) prefs[Keys.wallpaper] = next.wallpaper else prefs.remove(Keys.wallpaper)
            if (next.wallpaperDark != null) prefs[Keys.wallpaperDark] = next.wallpaperDark.toString() else prefs.remove(Keys.wallpaperDark)
            if (next.wallpaperHue != null) prefs[Keys.wallpaperHue] = next.wallpaperHue else prefs.remove(Keys.wallpaperHue)
            if (next.wallpaperChroma != null) prefs[Keys.wallpaperChroma] = next.wallpaperChroma else prefs.remove(Keys.wallpaperChroma)
            if (next.wallpaperTrough != null) prefs[Keys.wallpaperTrough] = next.wallpaperTrough else prefs.remove(Keys.wallpaperTrough)
            if (next.wallpaperPeak != null) prefs[Keys.wallpaperPeak] = next.wallpaperPeak else prefs.remove(Keys.wallpaperPeak)
            if (next.glassTuning.isNotEmpty()) prefs[Keys.glassTuning] = encodeTuning(next.glassTuning) else prefs.remove(Keys.glassTuning)
            // Always written, even when empty: "none" must not read back as "never set".
            prefs[Keys.tools] = encodeTools(next.tools)
            prefs[Keys.photoLibrary] = next.photoLibrary.name
            prefs[Keys.imageGeneration] = next.imageGeneration.encode()
            prefs[Keys.memoryEmbedding] = next.memoryEmbedding.encode()
            prefs[Keys.feedPhotoTas] = tuningJson.encodeToString(next.feedPhotoTas.filter { it > 0 }.sorted())
            prefs[Keys.weatherCity] = next.weatherCity
            if (next.userAvatar != null) prefs[Keys.userAvatar] = next.userAvatar else prefs.remove(Keys.userAvatar)
            prefs[Keys.persistentIncomingAlerts] = next.persistentIncomingAlerts
            prefs[Keys.chatAvatars] = next.chatAvatars
            prefs[Keys.avatarEachMessage] = next.avatarEachMessage
            prefs[Keys.squareChatAvatars] = next.squareChatAvatars
            prefs[Keys.chatRemarks] = tuningJson.encodeToString(next.chatRemarks)
            prefs[Keys.chatTextSize] = next.chatTextSize
            prefs[Keys.stickerSizeDp] = next.stickerSizeDp.coerceIn(48, 160)
            prefs[Keys.inspirationEnabled] = next.inspirationEnabled
            prefs[Keys.myBubbleTheme] = next.myBubbleTheme
            prefs[Keys.bubblePaddingX] = next.bubblePaddingX.coerceIn(6, 24)
            prefs[Keys.bubblePaddingY] = next.bubblePaddingY.coerceIn(4, 16)
            prefs[Keys.toolLimitEnabled] = next.toolLimitEnabled
            prefs[Keys.toolRounds] = next.toolRounds.coerceIn(1, 50)
            prefs[Keys.plainReplies] = next.plainReplies
            prefs[Keys.messageSpacing] = BubbleSpacing.normalized(next.messageSpacing)
            prefs[Keys.bubblePresets] = tuningJson.encodeToString(next.bubblePresets.distinctBy { it.id }.take(50).map { it.normalized() })
            prefs[Keys.bubbleDecoration] = tuningJson.encodeToString(next.bubbleDecoration.normalized())
            prefs[Keys.bubbleBackgrounds] = tuningJson.encodeToString(next.bubbleBackgrounds.mapValues { it.value.normalized() })
            prefs[Keys.taBubbleThemes] = encodeVoices(next.taBubbleThemes)
            prefs[Keys.quietListening] = tuningJson.encodeToString(next.quietListening)
            prefs[Keys.playlists] = tuningJson.encodeToString(next.playlists)
            prefs[Keys.expandVoiceText] = next.expandVoiceText
            prefs[Keys.showThought] = next.showThought
            prefs[Keys.showTokenUsage] = next.showTokenUsage
            prefs[Keys.hideChatModelName] = next.hideChatModelName
            prefs[Keys.enterToSend] = next.enterToSend
            prefs[Keys.deepSeekWebSearch] = next.deepSeekWebSearch
            prefs[Keys.autoTranslateMessages] = next.autoTranslateMessages
            prefs[Keys.messageTranslationLanguage] = MessageTranslationRules.language(next.messageTranslationLanguage)
            prefs[Keys.messageRichText] = next.messageRichText
            prefs[Keys.messageColors] = next.messageColors
            prefs[Keys.answerExplanationModels] = next.answerExplanationModels
            prefs[Keys.patVerb] = next.patVerb
            prefs[Keys.patSuffix] = next.patSuffix
            prefs[Keys.patBuzz] = next.patBuzz
            prefs[Keys.feedInterests] = next.feedInterests.take(300)
            prefs[Keys.feedRssUrl] = next.feedRssUrl.take(2000)
            prefs[Keys.feedNewsSources] = next.feedNewsSources.take(200)
            if (next.feedBackground != null) prefs[Keys.feedBackground] = next.feedBackground else prefs.remove(Keys.feedBackground)
            prefs[Keys.feedShade] = next.feedShade.coerceIn(0, 95)
            if (next.feedCover != null) prefs[Keys.feedCover] = next.feedCover else prefs.remove(Keys.feedCover)
            prefs[Keys.feedBio] = next.feedBio.take(120)
            if (next.myBubble != null) prefs[Keys.myBubble] = next.myBubble else prefs.remove(Keys.myBubble)
            prefs[Keys.notificationsAsked] = next.notificationsAsked
            prefs[Keys.letterReply] = next.letterReply.key
            prefs[Keys.holidayLetters] = tuningJson.encodeToString(next.holidayLetters)
            prefs[Keys.letterEveryDays] = next.letterEveryDays
            prefs[Keys.defaultEnvelopeTheme] = next.defaultEnvelopeTheme.take(100)
            prefs[Keys.customEnvelopeThemes] = tuningJson.encodeToString(EnvelopeThemes.custom(next.customEnvelopeThemes))
            prefs[Keys.aiEnvelopeChoice] = next.aiEnvelopeChoice
            prefs[Keys.voiceBaseUrl] = next.voiceBaseUrl
            prefs[Keys.nativeMultimodal] = next.nativeMultimodal
            prefs[Keys.videoOptions] = next.videoOptions
            prefs[Keys.voiceModel] = next.voiceModel
            prefs[Keys.speechEngine] = next.speechEngine
            prefs[Keys.speechVoices] = encodeVoices(next.speechVoices)
            prefs[Keys.minimaxGlobal] = next.minimaxGlobal
            prefs[Keys.speechBaseUrl] = next.speechBaseUrl
            prefs[Keys.speechModel] = next.speechModel
            prefs[Keys.speechVoice] = next.speechVoice
            prefs[Keys.elevenVoice] = next.elevenVoice
            prefs[Keys.elevenModel] = next.elevenModel
            prefs[Keys.earVoice] = next.earVoice
            // The MCP tool that could make the voice, gone with it.
            for (name in listOf("speech_mcp_server", "speech_mcp_tool", "speech_mcp_text_param", "speech_mcp_args")) {
                prefs.remove(stringPreferencesKey(name))
            }
        }
    }

    suspend fun legacyTa(): LegacyTa {
        val p = context.settingsStore.data.first()
        return LegacyTa(
            name = p[Keys.aiName].orEmpty(),
            persona = p[Keys.persona].orEmpty(),
            baseUrl = p[Keys.apiBaseUrl] ?: ApiPresets.DeepSeek.baseUrl,
            model = p[Keys.apiModel] ?: ApiPresets.DeepSeek.defaultModel,
            avatar = p[Keys.aiAvatar],
            avatarEmoji = p[Keys.aiAvatarEmoji],
            knownSince = p[Keys.knownSince],
        )
    }

    /** The TA being talked to; null before there has been a choice (the first one then). */
    val currentCompanion: Flow<Long?> = context.settingsStore.data.map { it[Keys.currentCompanion] }

    suspend fun setCurrentCompanion(id: Long) {
        context.settingsStore.edit { it[Keys.currentCompanion] = id }
    }

    suspend fun setGlassTuning(part: GlassPart, tuning: GlassTuning?) = update {
        it.copy(glassTuning = if (tuning == null) it.glassTuning - part else it.glassTuning + (part to tuning))
    }

    val currentConversation: Flow<Long?> =
        context.settingsStore.data.map { it[Keys.currentConversation]?.toLongOrNull() }

    val currentGroup: Flow<Long?> = context.settingsStore.data.map { it[Keys.currentGroup] }
    suspend fun setCurrentGroup(id: Long?) {
        context.settingsStore.edit { if (id == null) it.remove(Keys.currentGroup) else it[Keys.currentGroup] = id }
    }

    data class ConversationSwitch(val previousId: Long, val switchedAt: Long)

    suspend fun switchInto(id: Long): ConversationSwitch? {
        val prefs = context.settingsStore.data.first()
        if (prefs[Keys.currentConversation]?.toLongOrNull() != id) return null
        val previous = prefs[Keys.previousConversation] ?: return null
        val at = prefs[Keys.conversationSwitchedAt] ?: return null
        return ConversationSwitch(previous, at)
    }

    suspend fun setCurrentConversation(id: Long?) {
        context.settingsStore.edit { prefs ->
            val previous = prefs[Keys.currentConversation]?.toLongOrNull()
            if (id == null) {
                prefs.remove(Keys.currentConversation)
                prefs.remove(Keys.previousConversation)
                prefs.remove(Keys.conversationSwitchedAt)
            } else if (id != previous) {
                prefs[Keys.currentConversation] = id.toString()
                if (previous != null) {
                    prefs[Keys.previousConversation] = previous
                    prefs[Keys.conversationSwitchedAt] = System.currentTimeMillis()
                }
            }
        }
    }

    /** The last day (an epoch day, counted as RoutineRules.dayOf counts them) whose [greeting] is over, said or not. */
    suspend fun greetedOn(greeting: Greeting): Long? = context.settingsStore.data.first()[greetedKey(greeting)]

    suspend fun setGreetedOn(greeting: Greeting, day: Long) {
        context.settingsStore.edit { it[greetedKey(greeting)] = day }
    }

    private fun greetedKey(greeting: Greeting) = if (greeting == Greeting.Morning) Keys.morningGreeted else Keys.nightGreeted
}

private val tuningJson = Json { ignoreUnknownKeys = true }

internal fun decodeFeedPhotoTas(raw: String?): Set<Long> =
    if (raw.isNullOrBlank()) emptySet() else runCatching {
        tuningJson.decodeFromString<List<Long>>(raw).filter { it > 0 }.toSet()
    }.getOrDefault(emptySet())

/** The voice picked on each service, as JSON: {"minimax": "female-shaonv", …}. */
internal fun encodeVoices(voices: Map<String, String>): String = tuningJson.encodeToString(voices)

internal fun decodeVoices(raw: String?): Map<String, String> =
    if (raw.isNullOrBlank()) emptyMap() else runCatching { tuningJson.decodeFromString<Map<String, String>>(raw) }.getOrDefault(emptyMap())

// Stored by enum name, so a part removed in some later version is skipped, not an error.
internal fun encodeTuning(map: Map<GlassPart, GlassTuning>): String =
    tuningJson.encodeToString(map.mapKeys { it.key.name })

/**
 * Every group's choice is written out, on or off. Written as a list of the groups that are
 * on, a group added in a later version would read as switched off; this way it gets its
 * own default until the person decides.
 */
internal fun encodeTools(tools: Set<ToolGroup>): String =
    ToolGroup.entries.joinToString(",") { "${it.name}:${if (it in tools) "on" else "off"}" }

/** 0.3.0 wrote only the names of the groups that were on, and knew only these three. */
private val GROUPS_IN_0_3 = setOf(ToolGroup.Todos, ToolGroup.Diary, ToolGroup.Weather)

/** By name, like the tuning: a group removed in a later version is skipped. */
internal fun decodeTools(raw: String): Set<ToolGroup> {
    fun group(name: String) = ToolGroup.entries.firstOrNull { it.name == name.trim() }
    val defaults = AppSettings().tools
    if (':' !in raw) {
        val on = raw.split(',').mapNotNull(::group).toSet()
        return on + (defaults - GROUPS_IN_0_3)
    }
    val chosen = raw.split(',').mapNotNull { part ->
        val bits = part.split(':')
        if (bits.size != 2) return@mapNotNull null
        group(bits[0])?.let { it to (bits[1].trim() == "on") }
    }.toMap()
    return ToolGroup.entries.filter { chosen[it] ?: (it in defaults) }.toSet()
}

internal fun decodeTuning(raw: String?): Map<GlassPart, GlassTuning> {
    if (raw.isNullOrBlank()) return emptyMap()
    val byName = runCatching { tuningJson.decodeFromString<Map<String, GlassTuning>>(raw) }.getOrDefault(emptyMap())
    return byName.mapNotNull { (name, t) -> GlassPart.entries.firstOrNull { it.name == name }?.let { it to t } }.toMap()
}
