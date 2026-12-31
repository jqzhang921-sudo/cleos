package com.cleo.cleos.qa

import android.os.Build
import android.os.Bundle
import android.content.Intent
import androidx.activity.ComponentActivity
import androidx.lifecycle.lifecycleScope
import androidx.room.Room
import androidx.room.withTransaction
import com.cleo.cleos.CleosApp
import com.cleo.cleos.MainActivity
import com.cleo.cleos.Notifier
import com.cleo.cleos.ai.SavingsTools
import com.cleo.cleos.ai.ToolCall
import com.cleo.cleos.ai.ToolSpecs
import com.cleo.cleos.data.Savings
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.data.Wallet
import com.cleo.cleos.data.WalletCard
import com.cleo.cleos.data.WalletCoins
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.ConversationEntity
import com.cleo.cleos.data.db.MessageEntity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.time.YearMonth

class SavingsQaActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        check(Build.HARDWARE in setOf("ranchu", "goldfish") && applicationInfo.flags and 2 != 0)
        if (intent.getBooleanExtra("show_gifts", false)) {
            lifecycleScope.launch { openGiftChat() }
            return
        }
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            val report = try { JSONObject().put("ok", true).put("checks", JSONArray(exercise())) }
                catch (e: Exception) { JSONObject().put("ok", false).put("error", e.stackTraceToString()) }
            File(filesDir, "savings-qa.json").writeText(report.toString(2))
            withContext(Dispatchers.Main) { finish() }
        }
    }

    private suspend fun openGiftChat() {
        val c = (application as CleosApp).container
        val now = System.currentTimeMillis()
        val draft = CompanionEntity(name = "红包测试", apiBaseUrl = "", apiModel = "", createdAt = now)
        val ta = draft.copy(id = c.db.companions().insert(draft))
        val chat = c.db.conversations().insert(
            ConversationEntity(title = "红包测试", companionId = ta.id, createdAt = now, updatedAt = now),
        )
        suspend fun say(content: String): MessageEntity {
            val row = MessageEntity(conversationId = chat, role = "user", content = content, createdAt = System.currentTimeMillis())
            return row.copy(id = c.db.messages().insert(row))
        }
        c.wallet.sendGift(chat, ta.id, UUID.randomUUID().toString(), 8)
        c.wallet.prepareChat(ta, say("收下这个红包"), story = false)
        c.wallet.prepareChat(ta, say("发我 5 枚虚拟币红包"), story = false)
        c.wallet.sendGift(chat, ta.id, UUID.randomUUID().toString(), 3)
        startActivity(Intent(this, MainActivity::class.java).putExtra(Notifier.EXTRA_CONVERSATION, chat))
        finish()
    }

    private suspend fun exercise(): List<String> = coroutineScope {
        val db = Room.inMemoryDatabaseBuilder(applicationContext, AppDatabase::class.java).build()
        val restored = Room.inMemoryDatabaseBuilder(applicationContext, AppDatabase::class.java).build()
        val wallet = Savings(db)
        val owner = CompanionEntity(id = 1, name = "Synthetic TA", apiBaseUrl = "", apiModel = "", createdAt = 10)
        val other = owner.copy(id = 2, createdAt = 12)
        val checks = mutableListOf<String>()
        fun id() = UUID.randomUUID().toString()
        try {
            db.companions().insert(owner)
            db.companions().insert(other)
            val account = id()
            wallet.save(owner.id, owner.createdAt, account, false, "旅行", 10_000, null)
            val deposit = id()
            repeat(2) { wallet.record(owner.id, owner.createdAt, account, deposit, 3_005, "示例") }
            check(db.savings().balance(account) == 3_005L && db.savings().allEntries().size == 1)
            checks += "repeated operation records one deposit with an exact cent balance"
            val outcomes = List(2) {
                async { runCatching { wallet.record(owner.id, owner.createdAt, account, id(), -2_000, "") }.isSuccess }
            }.awaitAll()
            check(outcomes.count { it } == 1 && db.savings().balance(account) == 1_005L)
            checks += "concurrent withdrawals cannot overdraw the same account"
            check(db.savings().observe(other.id).first().isEmpty())
            check(runCatching { wallet.record(other.id, other.createdAt, account, id(), 100, "") }.isFailure)
            check(runCatching { wallet.record(owner.id, 11, account, id(), 100, "") }.isFailure)
            checks += "the ledger is scoped to the original TA"
            wallet.archive(owner.id, owner.createdAt, account)
            val replacement = id()
            wallet.save(owner.id, owner.createdAt, replacement, false, "下一个目标", null, null)
            check(db.savings().observe(owner.id).first().map { it.balanceCents } == listOf(0L, 1_005L))
            check(runCatching { wallet.record(owner.id, owner.createdAt, account, id(), 100, "") }.isFailure)
            checks += "archiving preserves the statement and a new goal starts with its own balance"
            val accounts = db.savings().allAccounts()
            val entries = db.savings().allEntries()
            SavingsRules.validateBackup(setOf(owner.id, other.id), accounts, entries)
            restored.withTransaction {
                restored.companions().insert(owner)
                restored.companions().insert(other)
                restored.savings().restoreAccounts(accounts)
                restored.savings().restoreEntries(entries)
            }
            check(restored.savings().allAccounts() == accounts && restored.savings().allEntries() == entries)
            check(restored.savings().balance(account) == 1_005L)
            checks += "restored ledger rows retain order, attribution, and balances"
            val third = id()
            wallet.save(owner.id, owner.createdAt, third, false, "书房", 8_000, null)
            check(db.savings().active(owner.id).map { it.id }.toSet() == setOf(third, replacement))
            val chat = db.conversations().insert(ConversationEntity(title = "Synthetic wallet chat", companionId = owner.id,
                createdAt = 1, updatedAt = 1))
            suspend fun say(text: String): MessageEntity {
                val row = MessageEntity(conversationId = chat, role = "user", content = text, createdAt = System.currentTimeMillis())
                return row.copy(id = db.messages().insert(row))
            }
            val together = Wallet(db, wallet)
            val request = say("今天给书房存了 20")
            repeat(2) { check(together.prepareChat(owner, request, false)?.contains("待确认") == true) }
            val proposal = db.messages().forFavorite(chat).single { WalletCard.decode(it.content)?.kind == "savings" }
            check(db.savings().balance(third) == 0L)
            repeat(2) { together.confirmSavings(proposal.id, chat, owner.id, third) }
            check(db.savings().balance(third) == 2_000L && db.savings().balance(replacement) == 0L)
            val operation = checkNotNull(WalletCard.decode(proposal.content)).operation
            val depositRow = checkNotNull(db.savings().entry(operation))
            val correction = id()
            repeat(2) { wallet.correct(owner.id, owner.createdAt, depositRow.id, correction, 1_500, "示例更正") }
            check(db.savings().balance(third) == 1_500L && db.savings().corrections(third, depositRow.id) == -500L)
            checks += "multiple cards isolate entries, chat confirmations are idempotent and corrections preserve the original"
            val sent = id()
            repeat(2) { together.sendGift(chat, owner.id, sent, 8) }
            val claim = say("收下这个红包")
            repeat(2) { together.prepareChat(owner, claim, false) }
            check(db.wallet().gift(sent)?.status == WalletCoins.CLAIMED)
            val asked = say("发我 5 枚虚拟币红包")
            repeat(2) { together.prepareChat(owner, asked, false) }
            val incoming = db.wallet().gifts(owner.id).single { it.fromTa }
            repeat(2) { together.settleGift(chat, owner.id, incoming.id, claim = true) }
            val gifts = db.wallet().gifts(owner.id)
            check(gifts.size == 2 && WalletCoins.balance(gifts, false) == 97 && WalletCoins.balance(gifts, true) == 103)
            check(db.savings().balance(third) == 1_500L)
            checks += "both sides can send and claim gifts once without changing savings"
            val month = YearMonth.now()
            together.saveReceiptNote(owner.id, owner.createdAt, month, "这个月一起攒下了一点。")
            val receipt = together.receipt(owner.id, month)
            check(receipt.userMessages == 3 && receipt.deposits == 5_005L && receipt.withdrawals == 2_000L &&
                receipt.adjustments == -500L && receipt.net == 2_505L && receipt.note.isNotBlank())
            checks += "monthly receipt uses real chat rows and signed ledger totals"
            val firstApplication = say("你想给自己开卡吗？")
            val parallel = List(2) {
                async { together.requestPersonalCard(owner, firstApplication, "留声机") }
            }.awaitAll()
            check(parallel.count { "申请已发到聊天里" in it } == 1 && parallel.count { "本轮已发出" in it } == 1) { parallel }
            val declined = db.messages().forFavorite(chat).single { it.note == WalletCard.PERSONAL_PENDING }
            check(db.savings().personal(owner.id) == null)
            check(runCatching { together.decidePersonalCard(declined.id, chat, other.id, true) }.isFailure)
            together.decidePersonalCard(declined.id, chat, owner.id, false)
            together.decidePersonalCard(declined.id, chat, owner.id, true)
            check(db.savings().personal(owner.id) == null)
            check("婉拒" in together.requestPersonalCard(owner, firstApplication, "新的名字"))
            val newApplication = say("再申请一次吧")
            together.requestPersonalCard(owner, newApplication, "留声机")
            val pending = db.messages().forFavorite(chat).single { it.note == WalletCard.PERSONAL_PENDING }
            List(2) { async { together.decidePersonalCard(pending.id, chat, owner.id, true) } }.awaitAll()
            val personal = checkNotNull(db.savings().personal(owner.id))
            check(personal.personal && personal.title == "留声机" && db.savings().balance(personal.id) == 0L)
            check("已有" in together.requestPersonalCard(owner, say("再开一张"), null))
            check(runCatching { together.confirmSavings(proposal.id, chat, owner.id, personal.id) }.isFailure)
            wallet.save(owner.id, owner.createdAt, personal.id, true, "唱片", null, null)
            wallet.record(owner.id, owner.createdAt, personal.id, id(), 4_000, "")
            check(db.savings().personal(owner.id)?.title == "唱片")
            check(together.receipt(owner.id, month).net == receipt.net)
            wallet.archive(owner.id, owner.createdAt, personal.id)
            check("已开立过" in together.requestPersonalCard(owner, newApplication, null))
            check(db.savings().personal(owner.id) == null && db.savings().balance(personal.id) == 4_000L)
            checks += "TA personal card requires the correct user approval, supports decline and reapply, and keeps ledgers separate"
            val tools = SavingsTools(wallet, owner)
            val cards = JSONObject(tools.run(ToolCall("cards", ToolSpecs.listSavingsCards.name, "{}")).result)
                .getJSONArray("cards")
            val byId = (0 until cards.length()).map(cards::getJSONObject).associateBy { it.getString("card_id") }
            check(byId.getValue(account).getBoolean("archived") && byId.getValue(account).getString("target_yuan") == "100.00")
            check(byId.getValue(personal.id).getString("name") == "唱片" && byId.getValue(personal.id).getString("kind") == "personal")
            val statement = ToolCall("entries", ToolSpecs.readSavingsEntries.name, """{"card_id":"$third","limit":1}""")
            val adjustments = JSONObject(tools.run(statement).result)
            val latest = adjustments.getJSONArray("entries").getJSONObject(0)
            check(latest.getString("type") == "correction" && latest.getString("amount_yuan") == "-5.00")
            check(latest.getString("corrects_id") == depositRow.id.toString() && latest.getString("note") == "示例更正")
            val before = adjustments.getString("next_before_id")
            val original = JSONObject(tools.run(statement.copy(arguments = """{"card_id":"$third","before_id":"$before"}""")).result)
            check(original.getJSONArray("entries").getJSONObject(0).getString("corrected_amount_yuan") == "15.00")
            check(!original.has("next_before_id") && db.savings().balance(third) == 1_500L)
            check(SavingsTools(wallet, other).run(statement).result == "当前私聊没有这张卡片。")
            check(runCatching { SavingsTools(wallet, owner.copy(createdAt = 11)).run(statement) }.isFailure)
            checks += "wallet tools list archived and personal cards, paginate corrections, and keep reads scoped to this TA"
            checks
        } finally {
            db.close()
            restored.close()
        }
    }
}
