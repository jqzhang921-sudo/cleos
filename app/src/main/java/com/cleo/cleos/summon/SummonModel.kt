package com.cleo.cleos.summon

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import androidx.compose.runtime.*
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.cleo.cleos.CleosApp
import com.cleo.cleos.ai.*
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.focus.permissionKey
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first

internal class SummonModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as CleosApp).container
    private val prefs = app.getSharedPreferences("summon", Context.MODE_PRIVATE)
    private val phone = PhoneStatusReader(app)
    private val guard = GuardedPhoneStatus(phone) { c.settings.current().tools }
    private val keyguard = app.getSystemService(KeyguardManager::class.java)
    var person by mutableStateOf<CompanionEntity?>(null)
    var chatId by mutableLongStateOf(0)
    var error by mutableStateOf("")
    var ready by mutableStateOf(false)
    var started by mutableStateOf(false)
    var busy by mutableStateOf(false)
    var auto by mutableStateOf(true)
    var basic by mutableStateOf(false)
    var recent by mutableStateOf(false)
    var basicLabel by mutableStateOf("")
    val canBasic get() = basicLabel.isNotEmpty()
    var canRecent by mutableStateOf(false)
    var preview by mutableStateOf<android.graphics.Bitmap?>(null)
    var capturing by mutableStateOf(false)
    var reading by mutableStateOf(false)
    private var observing = false

    fun capture(grant: android.content.Intent) {
        if (busy || capturing) return
        error = ""
        capturing = true
        viewModelScope.launch {
            try {
                val image = ScreenFrameService.take(appContext(), grant)
                if (image == null || keyguard?.isKeyguardLocked == true) fail("没有取得画面，未分享。")
                else preview = image
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("无法获取画面，未分享。") }
            finally { capturing = false }
        }
    }

    fun confirmFrame() { preview?.let { submit(null, it) } }
    var messages by mutableStateOf(emptyList<MessageEntity>())
    val streaming = c.chat.streaming
    private var tap = 0L
    private var initialized = false
    private var cursor = 0L
    var draft by mutableStateOf("")
    private var enabled = emptySet<ToolGroup>()

    fun prepare(quick: Boolean, at: Long) {
        if (initialized) return
        initialized = true
        tap = at
        viewModelScope.launch {
            try {
                val ta = c.companions.current()
                person = ta
                val active = c.settings.currentConversation.first()?.let { c.db.conversations().get(it) }
                val target = active?.takeIf { it.companionId == ta.id && !it.roleplay }
                    ?: c.db.conversations().latestEverydayFor(ta.id)
                    ?: return@launch fail("先去 Cleos 和 TA 开一段日常私聊吧。")
                chatId = target.id
                enabled = c.settings.current().tools
                val access = PhoneStatusReader.usageAllowed(appContext())
                canRecent = access && ToolGroup.PhoneAppUsage in enabled
                basicLabel = listOfNotNull(
                    "电量和充电状态".takeIf { ToolGroup.PhoneBattery in enabled },
                    "今日亮屏时长".takeIf { access && ToolGroup.PhoneUsage in enabled }
                ).joinToString("、")
                val known = prefs.getString("person", "") == ta.permissionKey()
                auto = !known || prefs.getBoolean("auto", false)
                basic = canBasic && (!known || prefs.getBoolean("basic", false))
                recent = canRecent && known && prefs.getBoolean("recent", false)
                ready = true
                val expanded = basic && prefs.getString("basicLabel", "") != basicLabel
                if (quick && known && auto && !expanded && System.currentTimeMillis() - tap in 0..30_000L) call()
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("暂时找不到日常私聊，请稍后再试。") }
        }
    }

    private fun appContext() = getApplication<Application>()
    private fun fail(text: String) { error = text }
    fun save() {
        val ta = person ?: return
        prefs.edit().putString("person", ta.permissionKey()).putBoolean("auto", auto)
            .putBoolean("basic", basic).putString("basicLabel", basicLabel).putBoolean("recent", recent).apply()
    }

    private suspend fun reading(block: suspend () -> String): String = try { block() }
        catch (e: CancellationException) { throw e }
        catch (_: Exception) { "" }

    private suspend fun collect(): Snapshot {
        val battery = if (basic && ToolGroup.PhoneBattery in enabled)
            reading { guard.battery().substringAfter("；").removeSuffix("。") } else ""
        val screen = if (basic && ToolGroup.PhoneUsage in enabled)
            reading { guard.usage().substringAfter("；今日", "").substringBefore("。").let { if (it.isEmpty()) "" else "今日" + it } } else ""
        val app = if (recent && canRecent && ToolGroup.PhoneAppUsage in c.settings.current().tools)
            reading { phone.recentApp(tap) } else ""
        val tools = c.settings.current().tools
        val access = PhoneStatusReader.usageAllowed(appContext())
        return Snapshot(battery.takeIf { ToolGroup.PhoneBattery in tools }.orEmpty(),
            screen.takeIf { access && ToolGroup.PhoneUsage in tools }.orEmpty(),
            app.takeIf { access && ToolGroup.PhoneAppUsage in tools }.orEmpty())
    }

    fun call() = submit(null)
    fun reply(text: String) { if (text.isNotBlank()) submit(text.trim()) }
    private fun submit(text: String?, frame: android.graphics.Bitmap? = null) {
        if (busy || !ready || capturing || (text == null && started && frame == null)) return
        busy = true
        error = ""
        viewModelScope.launch {
            try {
                val ta = person ?: return@launch
                val snapshot = if (frame != null) Snapshot() else if (text == null) collect() else null
                val target = c.db.conversations().get(chatId)
                if (target == null || target.roleplay || target.companionId != ta.id ||
                    c.companions.current().permissionKey() != ta.permissionKey()) {
                    ready = false
                    return@launch fail("私聊已切换，请重新打开「叫 TA」。")
                }
                if (keyguard?.isKeyguardLocked == true) return@launch fail("请先解锁手机。")
                if (c.chat.busy(chatId) || c.chat.isTyping(chatId)) return@launch fail("这段对话还在进行，稍后再试。")
                if (!started) cursor = c.db.messages().summonCursor(chatId)
                if (keyguard?.isKeyguardLocked == true) return@launch fail("请先解锁手机。")
                if (text != null) {
                    if (!c.chat.send(chatId, text)) return@launch fail("没能发出，请再试一次。")
                    if (draft.trim() == text) draft = ""
                    return@launch
                }
                val context = requireNotNull(snapshot)
                val previouslyStarted = started
                if (frame == null) save() else {
                    preview = null
                    reading = true
                }
                started = true
                val id = chatId
                val container = c
                val application = appContext()
                val owner = ta.permissionKey()
                // The reply may arrive after the card is dismissed. Never retain the activity.
                val wake = container.appScope.async {
                    val allowed: suspend () -> Boolean = {
                        val current = container.db.conversations().get(id)
                        current?.roleplay == false && current.companionId == ta.id &&
                            container.companions.current().permissionKey() == owner &&
                            context.allowed(container.settings.current().tools, PhoneStatusReader.usageAllowed(application))
                    }
                    if (frame == null) container.chat.summon(id, context, allowed)
                    else container.chat.summonScreen(id, frame, allowed)
                }
                val outcome = try { wake.await() }
                catch (e: CancellationException) { currentCoroutineContext().ensureActive(); ChatRepository.WakeResult.Busy }
                catch (_: Exception) { ChatRepository.WakeResult.Failed("未能唤醒") }
                if (outcome !is ChatRepository.WakeResult.Sent) {
                    started = previouslyStarted
                    return@launch fail(when (outcome) {
                        ChatRepository.WakeResult.Busy -> "TA 正在忙，请稍后再试。"
                        is ChatRepository.WakeResult.Failed -> if (frame != null)
                            outcome.why.takeIf { it.startsWith("screen:") }?.removePrefix("screen:")
                                ?: "这次没看成，请检查网络或在「模型」中配置支持图片的识图模型。"
                            else "暂时没收到回复，请检查模型和网络后重试。"
                        else -> "TA 这次没有开口，可以再叫一次。"
                    })
                }
                if (!observing) viewModelScope.launch {
                    observing = true
                    c.db.messages().summonMessages(id, cursor).collect { messages = it }
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { fail("暂时没能叫到 TA，请打开私聊查看。") }
            finally { reading = false; busy = false }
        }
    }
}
