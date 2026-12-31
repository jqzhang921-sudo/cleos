package com.cleo.cleos

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.os.PowerManager
import androidx.room.Room
import androidx.room.withTransaction
import com.cleo.cleos.ai.CHATGPT_ROUTE
import com.cleo.cleos.ai.AiSelfAvatar
import com.cleo.cleos.ai.Calls
import com.cleo.cleos.ai.ChatClient
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.EarVoice
import com.cleo.cleos.ai.Glance
import com.cleo.cleos.ai.Later
import com.cleo.cleos.ai.Letters
import com.cleo.cleos.ai.Listening
import com.cleo.cleos.ai.Lyrics
import com.cleo.cleos.ai.PersonaMemory
import com.cleo.cleos.ai.PhoneCalendar
import com.cleo.cleos.ai.PhoneClock
import com.cleo.cleos.ai.PhoneLocation
import com.cleo.cleos.ai.PhoneMusic
import com.cleo.cleos.data.saveSong
import com.cleo.cleos.ai.McpClient
import com.cleo.cleos.ai.McpHub
import com.cleo.cleos.ai.Recaps
import com.cleo.cleos.ai.OpenMeteo
import com.cleo.cleos.ai.SecretRequests
import com.cleo.cleos.ai.Speaker
import com.cleo.cleos.ai.ToolBox
import com.cleo.cleos.ai.Transcriber
import com.cleo.cleos.data.BackupService
import com.cleo.cleos.data.Companions
import com.cleo.cleos.data.ForeignImport
import com.cleo.cleos.data.ImageStore
import com.cleo.cleos.data.McpServers
import com.cleo.cleos.data.SecretStore
import com.cleo.cleos.data.SettingsRepository
import com.cleo.cleos.data.Stickers
import com.cleo.cleos.data.db.AppDatabase
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class CleosApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        // Before anything that could fail: a crash while the rest is set up is kept too.
        CrashLog.install(this)
        container = AppContainer(this)
        container.notifier.channels()
    }
}

/** Where a tapped notification leads: MainActivity reads it from the intent, the screens follow. */
sealed interface Opening {
    data class Chat(val conversationId: Long) : Opening

    data class Diary(val id: Long) : Opening
    data class Letter(val id: Long) : Opening
    data class Focus(val taskId: Long? = null) : Opening
}

/** Hand-made dependency wiring; the app is small enough not to need a DI framework. */
class AppContainer(context: Context) {
    /**
     * Outlives any screen: saves and replies started here finish even if the user leaves.
     *
     * Nothing out here may take the app down with it. Without a handler of its own, an exception
     * from any of these jobs goes to the thread's own and closes the app — which is how the rarest
     * thing in this file became the loudest: a wake that outlived its TA failed on the row it was
     * writing and killed the process. A background job that fails now is written down instead
     * (CrashLog.note, shown in 关于), and only that job is let go of.
     */
    val appScope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, error -> CrashLog.note(context, error) },
    )

    val db: AppDatabase = Room.databaseBuilder(context, AppDatabase::class.java, "cleos.db")
        .addMigrations(com.cleo.cleos.data.db.ConversationImportMigration)
        .build()
    internal val savings = com.cleo.cleos.data.Savings(db)
    internal val wallet = com.cleo.cleos.data.Wallet(db, savings)
    val focus = com.cleo.cleos.focus.FocusRepository(context, db)
    val settings = SettingsRepository(context)
    val secrets = SecretStore(context)
    val httpPermissions = com.cleo.cleos.data.HttpPermissions(secrets)
    val modelProfiles = com.cleo.cleos.data.ModelProfiles(secrets)
    val images = ImageStore(context)
    val feed = com.cleo.cleos.data.FeedRepository(db, images)

    private val http = com.cleo.cleos.network.EndpointTransport.clientBuilder()
        .connectTimeout(20, TimeUnit.SECONDS)
        // Reasoning models can think for a long time before the first visible token.
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    private val chatGptHttp = okhttp3.OkHttpClient.Builder()
        .dns(com.cleo.cleos.ai.ChatGptDns())
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .retryOnConnectionFailure(false)
        .build()
    internal val chatGptAccount = com.cleo.cleos.ai.ChatGptAccount(secrets, chatGptHttp)
    internal val chatGptUsage = com.cleo.cleos.data.ChatGptUsage(secrets)
    internal val chatGptResponses = com.cleo.cleos.ai.ChatGptResponses(chatGptAccount, chatGptHttp, chatGptUsage)

    private val version = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() ?: "0"

    internal val updates = Updates(context, http, version)

    val companions = Companions(db, settings, secrets, images)
    val coach = com.cleo.cleos.focus.AppCoach(context.applicationContext, appScope) { visible }
    val toolDiagnostics = com.cleo.cleos.diagnostics.ToolDiagnostics(context)
    val chatClient = ChatClient(http, chatGpt = chatGptResponses, diagnostic = { toolDiagnostics.record(it) }, prepare = { request, url ->
        com.cleo.cleos.network.EndpointTransport.prepare(request, url, httpPermissions.allowed(url))
    })
    val focusCompanion by lazy { com.cleo.cleos.focus.FocusCompanion(db, secrets::key, secrets::revision,
        com.cleo.cleos.ai.FocusCompanionReader(chatClient), appScope) }
    val feedNews = com.cleo.cleos.ai.FeedNews(http.newBuilder().callTimeout(18, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).build())
    val photoSource = com.cleo.cleos.ai.PhotoLibraries(
        com.cleo.cleos.ai.OpenversePhotos(http, version) { toolDiagnostics.record(it) },
        com.cleo.cleos.ai.WordPressPhotos(http, version) { toolDiagnostics.record(it) },
    ) { settings.current().photoLibrary }
    val feedAi = com.cleo.cleos.ai.FeedAi(db, settings, secrets, chatClient, feedNews, feed, images, photoSource)
    private val calendar = PhoneCalendar(context)

    /** What the phone is playing, and its words: the chat's 一起听 bar, a reply's line about it, music_control. */
    val music = PhoneMusic(context)
    val lyrics = Lyrics(http, "Cleos/$version (${Releases.url(Releases.HOSTS.first())})", appScope)
    // Typed: its note_for_later reaches [later], which is made further down from what uses this.
    val memoryStore = com.cleo.cleos.data.MemoryStore(db)
    val memoryOrganizer by lazy { com.cleo.cleos.ai.MemoryOrganizer(db,memoryStore,settings,secrets,chatClient) }
    internal val deepSeekMemory by lazy {
        com.cleo.cleos.ai.DeepSeekMemory(db, memoryStore, settings, secrets, chatClient)
    }
    val tools: ToolBox = ToolBox(
        db.todos(),
        db.diary(),
        OpenMeteo(http),
        requests = { id -> db.messages().requestsBy(id).mapNotNull { SecretRequests.decode(it.content) } },
        avatar = AiSelfAvatar(db, images, companions),
        letters = { id -> db.letters().allFor(id) },
        memories = db.memories(),
        memoryHistory = com.cleo.cleos.ai.MemoryHistory(db.messages(), db.conversations()),
        memoryStore = memoryStore,
        lore = db.lore(),
        location = PhoneLocation(context, http),
        later = { later },
        alarms = PhoneClock(context) { visible },
        calendar = calendar,
        music = music,
        readPlaylist = { id -> settings.current().playlists[id.toString()].orEmpty() },
        saveTrack = { id, song, note -> settings.update { it.saveSong(id, song, note, fromTa = true) } },
        patBack = { id, suffix -> chat.patBack(id, suffix) },
        reactBack = { conversation, message, emoji, remove -> chat.reactBack(conversation, message, emoji, remove) },
        planVisit = { conversation, minutes -> freeTopics.propose(conversation, minutes) },
        feed = com.cleo.cleos.ai.FeedBook(db.feed()) { id -> db.companions().get(id)?.name },
        feedActions = com.cleo.cleos.ai.FeedActions(db.feed(), { id -> db.companions().get(id) != null },
            { action -> db.withTransaction { action() } }),
        photos = com.cleo.cleos.ai.PhotoBook(photoSource, diagnostic = { toolDiagnostics.record(it) }),
        imageGenerator = com.cleo.cleos.ai.ImageGenerator(http, secrets) { httpPermissions.allowed(it) },
        requestCall = { conversation,ta,reason -> incomingCalls.request(conversation,ta,reason).id },
        phoneStatus = com.cleo.cleos.ai.GuardedPhoneStatus(com.cleo.cleos.ai.PhoneStatusReader(context)) { settings.current().tools },
        worldRecall = { args, ta, publicOnly -> db.withTransaction {
            if (com.cleo.cleos.ai.ToolGroup.WorldRecall !in settings.current().tools)
                throw com.cleo.cleos.ai.ToolFailure("回想世界已关闭，没有查询记录。", "设置里关着")
            com.cleo.cleos.ai.WorldRecall(db.world()).read(args, ta, publicOnly)
        } },
    )
    val recaps = Recaps(db, settings, secrets, chatClient, appScope)
    val mcp = McpHub(
        McpServers(secrets),
        McpClient(http, version, prepare = { request, server ->
            com.cleo.cleos.network.EndpointTransport.prepare(request, server.url, httpPermissions.allowed(server.url, server.id))
        }),
        diagnostic = { toolDiagnostics.record(it) },
        permitted = { server -> com.cleo.cleos.network.EndpointTransport.httpOrigin(server.url) == null || httpPermissions.allowed(server.url, server.id) },
    )
    val transcriber = Transcriber(http, secrets)
    val translations by lazy {
        com.cleo.cleos.data.MessageTranslations(
            db,
            endpointFor = { url, model -> chatClient.endpoint(url, model, secrets) },
            connectionRevision = { url ->
                if (url == CHATGPT_ROUTE) chatGptAccount.readyProfileId().orEmpty() else secrets.revision(url)
            },
            translator = com.cleo.cleos.ai.MessageTranslator(chatClient),
            scope = appScope,
            privateBusy = { chat.busy(it) || chat.isTyping(it) },
        )
    }
    val speaker = Speaker(images, http, secrets)

    /** The TA's voice messages beside the ear, on headphones. */
    val ear = EarVoice(context, images)
    val wakeActivities = com.cleo.cleos.ai.WakeActivities(db) { com.cleo.cleos.ai.WakeRecovery.exits(context) }
    val chat: ChatRepository = ChatRepository(
        db, settings, secrets, chatClient, tools, images, companions, recaps, mcp, transcriber, speaker, appScope,
        // A reply finished where the person isn't looking (they left, or went to another page): as a notification.
        replied = { ta, conversationId, said ->
            if (!(visible && chatOnScreen == conversationId)) notifier.messages(ta, conversationId, said)
            if (said.none { it.letterId != null }) followUps.plan(ta, conversationId, said)
            freeTopics.replied(conversationId)
        },
        interrupted = { followUps.cancel(it); freeTopics.interrupt(it); feedVisits.interrupt(it); incomingCalls.cancelForConversation(it) },
        activities = wakeActivities,
        listening = { Listening(music, lyrics).line() },
        memoryEmbeddings = com.cleo.cleos.ai.MemoryEmbeddings(http, secrets),
        sharedAlbum = { worldAlbum },
        albumGalleryAllowed = { worldAlbumGallery.automaticAllowed(it) },
        linkedAlbum = { worldAlbumGallery },
        coach = coach,
    )
    val stickers = Stickers(context, db, images)
    val groupChat = com.cleo.cleos.ai.GroupChatRepository(db, settings, secrets, chatClient, images, appScope,
        groupTools = com.cleo.cleos.ai.GroupTools(tools) { settings.current() },
        diagnostic = { toolDiagnostics.record(it) }, transcribeVoice = transcriber::transcribe,
        synthesizeVoice = speaker::sound,
        storeVoice = { words, bytes, mime, prefix -> speaker.store(words, bytes, mime, prefix) }) { id ->
        db.conversations().idsFor(id).any { chat.busy(it) || chat.isTyping(it) }
    }
    val favorites = com.cleo.cleos.data.Favorites(db, settings, images)
    val backup = BackupService(context, db, settings, images, beforeReplace = { worldAlbumGallery.clear() })
    val imports = ForeignImport(context, db, companions)
    internal val deepSeekImports = com.cleo.cleos.data.DeepSeekImport(context, db, images)
    val notifier = Notifier(context, images)

    /** Phone calls with a TA. */
    val calls = Calls(context, db, chat, companions, settings, transcriber, speaker, appScope,
        diagnostic={toolDiagnostics.record(it)},
        nativeHttp = http.newBuilder().followRedirects(false).followSslRedirects(false).build())
    val groupCalls = com.cleo.cleos.ai.GroupCalls(context, db, groupChat, chat, settings, secrets, transcriber, speaker, appScope,
        diagnostic = { toolDiagnostics.record(it) })
    val world: com.cleo.cleos.data.WorldLibrary by lazy {
        com.cleo.cleos.data.WorldLibrary(db, secrets, com.cleo.cleos.ai.WorldReader(chatClient, diagnostic = { toolDiagnostics.record(it) }), appScope, occupied = { id ->
            calls.state.value?.phase?.let { it != com.cleo.cleos.ai.CallPhase.Ended } == true ||
                groupCalls.state.value?.phase?.let { it != com.cleo.cleos.ai.CallPhase.Ended } == true ||
                groupChat.busyMember(id) || db.conversations().idsFor(id).any { chat.busy(it) || chat.isTyping(it) }
        }, diagnostic = { toolDiagnostics.record(it) },
            beforeArticleDelete = { ta, article -> worldPictures.beforeArticleDelete(ta, article) },
            readingMemories = { id -> if (com.cleo.cleos.ai.ToolGroup.Memory in settings.current().tools) db.memories().allFor(id) else emptyList() },
            beforeOutsideDelete = { ta, articles -> worldPictures.stopArticles(ta, articles) },
            discardFile = { companions.discardAvatar(it) }, picturePixels = { picture ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    if (images.validWorldPicture(images.file(picture.file), picture.width, picture.height, picture.sha256)) images.dataUrl(picture.file, 960) else null
                }
            }, galleryCandidates = { ta -> worldAlbumGallery.candidates(ta) },
            albumAutomaticAccess = { photo -> worldAlbumGallery.automaticAllowed(photo) }, albumPixels = { photo ->
                kotlinx.coroutines.withContext(Dispatchers.IO) {
                    if (images.validWorldPicture(images.file(photo.file), photo.width, photo.height, photo.sha256)) images.dataUrl(photo.file, 960) else null
                }
            })
    }
    val worldWritingScheduler by lazy {
        com.cleo.cleos.data.WorldWritingScheduler(context, db, secrets, world, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldReading by lazy {
        com.cleo.cleos.data.WorldReadingScheduler(context, db, world, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldOutside by lazy { com.cleo.cleos.data.WorldOutsideLibrary(db, com.cleo.cleos.data.WorldOutside(), appScope) }
    val worldPictures: com.cleo.cleos.data.WorldPictures by lazy { com.cleo.cleos.data.WorldPictures(db, images, appScope, discard = { companions.discardAvatar(it) }, beforeRemove = { ta, article -> world.stopPicture(ta, article) }) }
    val worldAlbum by lazy { com.cleo.cleos.data.WorldAlbum(db, images, beforeChange = { ta, photo -> world.stopAlbum(ta, photo) }, discard = { companions.discardAvatar(it) }) }
    val worldAlbumGallery by lazy { com.cleo.cleos.data.WorldAlbumGallery(context, db, worldAlbum, stop = { id -> world.stopAlbumBackground(id) }) }
    val worldPictureScheduler by lazy { com.cleo.cleos.data.WorldPictureScheduler(context, db, secrets, world, worldPictures, appScope, diagnostic = { toolDiagnostics.record(it) }) }
    val worldAlbumScheduler by lazy { com.cleo.cleos.data.WorldAlbumScheduler(context, db, secrets, world, appScope, diagnostic = { toolDiagnostics.record(it) }) }
    val worldOutsideScheduler by lazy {
        com.cleo.cleos.data.WorldOutsideScheduler(context, db, world, worldOutside, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val worldTopicScheduler by lazy {
        com.cleo.cleos.data.WorldTopicScheduler(context, db, world, worldOutside, appScope, diagnostic = { toolDiagnostics.record(it) })
    }
    val incomingCalls = com.cleo.cleos.ai.IncomingCalls(context,db,settings,secrets,chat,notifier,appScope,
        visible={visible},start={ invitation ->
            settings.setCurrentCompanion(invitation.companionId)
            settings.setCurrentConversation(invitation.conversationId)
            opening.value=Opening.Chat(invitation.conversationId)
            if(visible) calls.startIncoming(invitation) else false
        },stopAccepted=calls::stopIncoming)

    /** Presentation only: audio outlives destinations and Activity recreation. A new session never matches this ID. */
    val minimizedGroupCall = MutableStateFlow<Long?>(null)
    fun showCall() {
        minimizedGroupCall.value = null
        calls.state.value?.takeIf { it.minimized }?.let { calls.setMinimized(it.session, false) }
        if (groupCalls.state.value != null) toolDiagnostics.record("event=group_call_ui route=group_call result=show_requested")
    }
    fun minimizeGroupCall() {
        groupCalls.state.value?.takeIf { it.phase != com.cleo.cleos.ai.CallPhase.Ended }?.let {
            minimizedGroupCall.value = it.session
            toolDiagnostics.record("event=group_call_ui route=group_call result=minimize_requested")
        }
    }

    fun minimizePrivateCall() {
        val call = calls.state.value ?: return
        if (calls.setMinimized(call.session, true)) openConversation(call.conversationId)
    }

    /** Whether the app is on screen (MainActivity, between onStart and onStop). */
    @Volatile
    var visible = false

    /**
     * The conversation whose chat is on screen right now (the chat tab showing, the app in front),
     * else null. Only what arrives there goes without a notification: the app being open is not
     * enough, since on another tab, or in settings, nothing new in the chat is seen.
     */
    @Volatile
    var chatOnScreen: Long? = null

    val later: Later = Later(
        context,
        db,
        chat,
        notifier,
        appScope,
        showing = { id -> visible && chatOnScreen == id },
        companions = companions,
        settings = settings,
        glance = Glance(db, calendar, settings) { PhoneCalendar.allowed(context) },
        activities = wakeActivities,
        inUse = {
            context.getSystemService(PowerManager::class.java)?.isInteractive == true &&
                context.getSystemService(KeyguardManager::class.java)?.isKeyguardLocked != true
        },
    )
    val followUps = com.cleo.cleos.ai.FollowUps(context, db, chat, notifier, appScope, wakeActivities) { id -> visible && chatOnScreen == id }
    val freeTopics = com.cleo.cleos.ai.FreeTopics(context, db, chat, notifier, appScope,
        activities = wakeActivities,
        showing = { id -> visible && chatOnScreen == id },
        onEnabled = { later.wantsNotifications.value = true })
    val quietMusic = com.cleo.cleos.ai.QuietMusic(this, context)

    val letters = Letters(db, settings, secrets, chatClient, appScope, written = { later.letterWritten(it) }, busy = chat::busy)
    val instantLetters = com.cleo.cleos.data.InstantLetters(db, settings)
    val feedVisits = com.cleo.cleos.ai.FeedVisits(context, db, feedAi, chat, appScope, wakeActivities, groupChat::busyMember)

    /** Where a tapped notification leads, until a screen has gone there. */
    val opening = MutableStateFlow<Opening?>(null)

    /** A notification about [conversationId] was tapped: its TA and the conversation become current, then the chat shows. */
    fun openConversation(conversationId: Long) {
        appScope.launch {
            val conversation = db.conversations().get(conversationId) ?: return@launch
            settings.setCurrentCompanion(conversation.companionId)
            settings.setCurrentConversation(conversationId)
            opening.value = Opening.Chat(conversationId)
        }
    }

    fun openLetter(id: Long) {
        opening.value = Opening.Letter(id)
    }

    init {
        appScope.launch { quietMusic.follow() }
        translations.followAutomatic(settings.settings)
        // Also removes a stale timer notification immediately after a backup replaces the DB.
        appScope.launch { focus.active.collect { focus.reconcile() } }
        // The first TA is made from the old settings before anything asks who is being talked to.
        appScope.launch {
            wakeActivities.recover()
            companions.ensure()
            world.initialize()
            favorites.prune()
            // What a TA brought from another app used to sit in their persona; it moves into their memory, once.
            PersonaMemory.migrate(db, System.currentTimeMillis())
            // A call the app was stopped in the middle of ended there.
            incomingCalls.restored()
            chat.closeOpenCalls()
        }
        // Notes still waiting and letters on their way get their background work back, if it was lost.
        later.reconcile()
        appScope.launch {
            settings.settings.map { s -> s.holidayLetters.values.any { it.enabled } }
                .distinctUntilChanged().collect { com.cleo.cleos.ai.HolidayWorker.schedule(context, it) }
        }
        followUps.restore()
        freeTopics.restore()
        feedVisits.restore()
        worldWritingScheduler.restore()
        worldReading.restore()
        worldAlbumScheduler.restore()
        worldPictureScheduler.restore()
        worldOutsideScheduler.restore()
        worldTopicScheduler.restore()
        // A reply under way is what keeps the app running in the background (ReplyKeeper), and this
        // is where that is decided: it goes up the moment one starts — the person is in front then,
        // and the system lets a service start — rather than when they leave, which is the moment
        // these phones freeze the process and the start never lands. It takes itself down again
        // when nothing is being written (ReplyKeeper).
        appScope.launch {
            kotlinx.coroutines.flow.combine(chat.working, groupChat.working) { private, groups -> private.isNotEmpty() || groups.isNotEmpty() }
                .collect { if (it) ReplyKeeper.start(context) }
        }
    }
}
