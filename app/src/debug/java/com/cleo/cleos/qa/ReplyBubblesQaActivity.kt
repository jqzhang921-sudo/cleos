package com.cleo.cleos.qa

import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.room.Room
import com.cleo.cleos.CleosApp
import com.cleo.cleos.ai.ChatClient
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.ai.Recaps
import com.cleo.cleos.ai.ToolGroup
import com.cleo.cleos.ai.ToolSpecs
import com.cleo.cleos.data.Companions
import com.cleo.cleos.data.MessageStyle
import com.cleo.cleos.data.WalletCard
import com.cleo.cleos.data.WalletCoins
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.ConversationEntity
import kotlinx.coroutines.*
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/** Exercises the ordinary private-chat pipeline against an in-process fake model. */
class ReplyBubblesQaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && applicationInfo.flags and 2 != 0)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val result = try {
                JSONObject().put("ok", true).put("checks", JSONArray(exercise()))
            } catch (e: Exception) {
                JSONObject().put("ok", false).put("error", e.stackTraceToString())
            }
            File(filesDir, "reply-bubbles-qa.json").writeText(result.toString(2))
            withContext(Dispatchers.Main) { finish() }
        }
    }

    private suspend fun exercise(): List<String> {
        val c = (application as CleosApp).container
        val db = Room.inMemoryDatabaseBuilder(applicationContext, AppDatabase::class.java).build()
        val base = "https://reply-bubbles-qa.invalid/v1"
        val first = "我今天大概六点半以后就有空了。"
        val second = "你想在车站碰面还是直接去那家店？"
        val whole = "$first\n\n$second"
        val mode = AtomicReference("plain")
        val requests = AtomicInteger()
        val owner = CompanionEntity(id = 991405, name = "分条测试", apiBaseUrl = base, apiModel = "synthetic-chat",
            createdAt = 1, messageStyle = MessageStyle.Separate.id, replyWaitSeconds = 0)
        val previous = c.settings.current().tools
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            check(chain.request().url.host == "reply-bubbles-qa.invalid")
            val request = requests.incrementAndGet()
            val delta = JSONObject()
            val toolTexts = when (mode.get()) {
                "one_tool" -> listOf(whole)
                "two_tools" -> listOf(first, second)
                else -> emptyList()
            }
            val personal = mode.get() == "personal"
            val requestBody = Buffer().also { chain.request().body?.writeTo(it) }.readUtf8()
            val body = JSONObject(requestBody)
            val tools = body.optJSONArray("tools") ?: JSONArray()
            val toolNames = (0 until tools.length()).map { tools.getJSONObject(it).getJSONObject("function").getString("name") }
            val gift = when (mode.get()) {
                "send_gift" -> ToolSpecs.sendVirtualGift.name
                "claim_gift" -> ToolSpecs.claimVirtualGift.name
                else -> null
            }
            val giftCallPrefix = "qa-${mode.get()}"
            val askForGift = gift != null && !requestBody.contains("\"tool_call_id\":\"$giftCallPrefix-0\"")
            val askForCard = personal && !requestBody.contains("个人卡申请已发到聊天里")
            if (mode.get() == "wallet_disabled") {
                check(ToolSpecs.sendVirtualGift.name !in toolNames && ToolSpecs.claimVirtualGift.name !in toolNames)
            }
            if (askForGift) {
                check(gift in toolNames)
                val claim = gift == ToolSpecs.claimVirtualGift.name
                if (claim) {
                    check("我给你发了一份虚拟红包" in requestBody)
                    check("红包有 8 枚" in requestBody)
                }
                val arguments = if (claim) "{}" else """{"coins":5}"""
                // Repeat the tool call with different provider IDs to exercise wallet idempotence.
                delta.put("tool_calls", JSONArray(List(2) { index ->
                    JSONObject().put("index", index).put("id", "$giftCallPrefix-$index").put("type", "function")
                        .put("function", JSONObject().put("name", gift).put("arguments", arguments))
                }))
            } else if (askForCard) {
                val spec = ToolSpecs.requestPersonalCard.name
                check(spec in toolNames)
                delta.put("tool_calls", JSONArray().put(JSONObject().put("index", 0).put("id", "qa-personal").put("type", "function")
                    .put("function", JSONObject().put("name", spec).put("arguments", JSONObject().put("title", "唱片基金").toString()))))
            } else if (toolTexts.isEmpty()) delta.put("content", if (personal) "开卡申请发过去了。" else whole)
            else delta.put("tool_calls", JSONArray(toolTexts.mapIndexed { index, words ->
                JSONObject().put("index", index).put("id", "qa-$request-$index").put("type", "function")
                    .put("function", JSONObject().put("name", "send_message")
                        .put("arguments", JSONObject().put("text", words).toString()))
            }))
            val finish = if (toolTexts.isEmpty() && !askForCard && !askForGift) "stop" else "tool_calls"
            val event = JSONObject().put("choices", JSONArray().put(JSONObject().put("delta", delta).put("finish_reason", finish)))
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("data: $event\n\ndata: [DONE]\n\n".toResponseBody("text/event-stream".toMediaType())).build()
        }.build()
        val client = ChatClient(http, diagnostic = {})
        val jobs = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val companions = Companions(db, c.settings, c.secrets, c.images)
        val repo = ChatRepository(db, c.settings, c.secrets, client, c.tools, c.images, companions,
            Recaps(db, c.settings, c.secrets, client, jobs), c.mcp, c.transcriber, c.speaker, jobs)
        val checks = mutableListOf<String>()
        suspend fun checkTurn(label: String, input: String, responseMode: String, expected: List<String>) {
            val id = db.conversations().insert(ConversationEntity(title = label, companionId = owner.id, createdAt = 1, updatedAt = 1))
            val before = requests.get()
            mode.set(responseMode)
            check(repo.send(id, input))
            withTimeout(15_000) {
                while (repo.busy(id) || db.messages().forFavorite(id).none { it.role == "assistant" }) delay(50)
            }
            val rows = db.messages().forFavorite(id).filter { it.role == "assistant" }
            check(rows.map { it.content } == expected && rows.none { it.error != null } && requests.get() == before + 1) {
                "$label: replies=${rows.map { it.content to it.error }}, requests=${requests.get() - before}"
            }
            checks += label
        }
        try {
            c.settings.update { it.copy(tools = it.tools + ToolGroup.Messages + ToolGroup.WalletGifts) }
            c.secrets.setKey(base, "SYNTHETIC_ONLY")
            db.companions().insert(owner)
            checkTurn("Plain reply becomes two saved messages with one model request", "你今天几点有空？", "plain", listOf(first, second))
            checkTurn("Explicit request for one message wins", "这次完整说，别分条。", "plain", listOf(whole))
            checkTurn("One native send can use the fallback", "你今天几点有空？", "one_tool", listOf(first, second))
            checkTurn("Multiple native sends keep their original messages", "你今天几点有空？", "two_tools", listOf(first, second))
            val cards = db.conversations().insert(ConversationEntity(title = "个人卡", companionId = owner.id, createdAt = 1, updatedAt = 1))
            mode.set("personal")
            val before = requests.get()
            check(repo.send(cards, "如果你也想有一张记唱片开销的卡，你想叫它什么？"))
            withTimeout(15_000) {
                while (repo.busy(cards) || db.messages().forFavorite(cards).none { it.role == "assistant" && it.content.isNotBlank() }) delay(50)
            }
            val application = db.messages().forFavorite(cards).single { it.note == WalletCard.PERSONAL_PENDING }
            check(WalletCard.decode(application.content)?.target == "唱片基金" && requests.get() == before + 2)
            check(db.savings().personal(owner.id) == null)
            checks += "The private chat model proposes a named personal card and gets a verified pending result"

            val giftsChat = db.conversations().insert(ConversationEntity(title = "红包", companionId = owner.id, createdAt = 1, updatedAt = 1))
            suspend fun completeGiftTurn() = withTimeout(15_000) {
                while (repo.busy(giftsChat) || db.messages().forFavorite(giftsChat).none { it.role == "assistant" }) delay(50)
            }
            mode.set("send_gift")
            val beforeSend = requests.get()
            check(repo.send(giftsChat, "今天终于通过考试啦！"))
            completeGiftTurn()
            val outgoing = db.wallet().gifts(owner.id).single()
            check(outgoing.fromTa && outgoing.coins == 5 && outgoing.status == WalletCoins.PENDING && requests.get() == beforeSend + 2)
            check(db.messages().forFavorite(giftsChat).count { WalletCard.decode(it.content)?.kind == "gift" } == 1)
            checks += "A natural private reply sends exactly one TA gift even when the model calls twice"

            mode.set("claim_gift")
            val beforeClaim = requests.get()
            val incoming = UUID.randomUUID().toString()
            repo.sendGift(giftsChat, owner.id, incoming, 8)
            completeGiftTurn()
            val giftRows = db.messages().forFavorite(giftsChat)
            val gifts = db.wallet().gifts(owner.id)
            check(gifts.size == 2 && gifts.single { it.id == incoming }.status == WalletCoins.CLAIMED)
            check(WalletCoins.balance(gifts, true) == 103 && WalletCoins.balance(gifts, false) == 92)
            check(giftRows.count { WalletCard.decode(it.content)?.kind == "claim" } == 1 &&
                giftRows.count { it.role == "user" } == 1 && requests.get() == beforeClaim + 2)
            checks += "Sending the card alone lets TA claim it once and records the correct balances"

            c.settings.update { it.copy(tools = it.tools - ToolGroup.Messages - ToolGroup.WalletGifts) }
            checkTurn("Turning off these abilities removes split messages and the automatic gift tools", "你今天几点有空？", "wallet_disabled", listOf(whole))
            val noReply = requests.get()
            val disabledGift = UUID.randomUUID().toString()
            repo.sendGift(giftsChat, owner.id, disabledGift, 2)
            check(!repo.busy(giftsChat) && requests.get() == noReply && db.wallet().gift(disabledGift)?.status == WalletCoins.PENDING)
            return checks
        } finally {
            repo.stopAll()
            jobs.cancel()
            c.settings.update { it.copy(tools = previous) }
            c.secrets.setKey(base, null)
            db.close()
            http.dispatcher.executorService.shutdownNow()
            http.connectionPool.evictAll()
        }
    }
}
