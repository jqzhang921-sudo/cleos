package com.cleo.cleos.data

import androidx.room.withTransaction
import com.cleo.cleos.data.db.AppDatabase
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.WalletGiftEntity
import com.cleo.cleos.data.db.WalletReceiptNote
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.time.YearMonth
import java.time.ZoneId
import java.util.UUID

@Serializable
internal data class WalletCard(val kind: String, val operation: String, val cents: Long = 0, val target: String = "", val cancelled: Boolean = false) {
    fun encode() = PREFIX + Json.encodeToString(this)
    companion object {
        const val PREFIX = "wallet-card:"
        const val INCOMING_GIFT = "发给 TA 的虚拟红包"
        const val PERSONAL = "personal-card"
        const val PERSONAL_PENDING = "TA 个人卡待确认"
        const val PERSONAL_APPROVED = "TA 个人卡已开立"
        const val PERSONAL_DECLINED = "TA 个人卡申请已婉拒"
        val personalLabels = listOf(PERSONAL_PENDING, PERSONAL_APPROVED, PERSONAL_DECLINED)
        fun decode(raw: String): WalletCard? = if (!raw.startsWith(PREFIX)) null else
            runCatching { Json.decodeFromString<WalletCard>(raw.removePrefix(PREFIX)) }.getOrNull()?.takeIf { SavingsRules.validId(it.operation) }

        fun isIncomingGift(row: MessageEntity): Boolean =
            row.role == "note" && row.note == INCOMING_GIFT && decode(row.content)?.kind == "gift"
    }
}

internal object WalletRequests {
    private const val END = """(?:人民币|元|块)?[。！! ]*$"""
    private val savings = Regex("""^(?:今天|刚刚|刚才)?\s*(?:给([^，。？！\n]{1,40}?))?(存入了?|存了|取出了?|取了)\s*([0-9]{1,8}(?:[.．][0-9]{1,2})?)\s*""" + END)
    private val giftFromTa = Regex("""^(?:请|你|帮我|能不能)?\s*(?:发给我|给我发|发我|给我一个)\s*(?:一个)?\s*([0-9]{1,3})\s*(?:枚|个)?(?:虚拟币|玩乐币|币)?(?:的)?红包[吧。！! ]*$""")
    private val claimByTa = Regex("""^(?:请|你)?\s*(?:领取|收下|收了)(?:我发给你的|我发的|这个|这份|我的)?红包[吧。！! ]*$""")
    private val personalCard = Regex("""^(?:请|你可以)?\s*申请开(?:一)?张(?:你)?自己(?:的)?(?:个人)?卡[吧。！! ]*$""")

    fun savings(text: String): Pair<Long, String>? {
        val match = savings.matchEntire(text.trim()) ?: return null
        val cents = SavingsRules.parseCents(match.groupValues[3]) ?: return null
        val amount = if (match.groupValues[2].startsWith("取")) -cents else cents
        return amount to match.groupValues[1].trim()
    }

    fun giftFromTa(text: String): Int? = giftFromTa.matchEntire(text.trim())?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
    fun claimByTa(text: String) = claimByTa.matches(text.trim())

    fun personalCard(text: String) = personalCard.matches(text.trim())

    fun personalCardAnchor(anchor: MessageEntity?) = anchor?.takeIf {
        it.role == "user" && it.content.isNotBlank() && it.images == null && it.audio == null && it.call == null &&
            it.note == null && it.error == null && it.letterId == null && it.feedShare == null
    }
}

internal object WalletCoins {
    const val START = 100
    const val PENDING = "pending"
    const val CLAIMED = "claimed"
    const val RETURNED = "returned"

    fun balance(gifts: List<WalletGiftEntity>, ta: Boolean): Int = START + gifts.sumOf {
        when {
            it.status == RETURNED -> 0
            it.fromTa == ta -> -it.coins
            it.status == CLAIMED -> it.coins
            else -> 0
        }
    }

    fun validate(owners: Set<Long>, gifts: List<WalletGiftEntity>, notes: List<WalletReceiptNote>) {
        require(gifts.map { it.id }.toSet().size == gifts.size && gifts.all {
            it.owner in owners && SavingsRules.validId(it.id) && it.conversationId > 0 && it.createdAt > 0 &&
                it.coins in 1..START * 2 && it.status in setOf(PENDING, CLAIMED, RETURNED)
        }) { "备份中的红包记录无效。" }
        require(gifts.groupBy { it.owner }.values.all { balance(it, false) in 0..START * 2 && balance(it, true) in 0..START * 2 }) { "备份中的虚拟币余额无效。" }
        require(notes.map { it.owner to it.month }.toSet().size == notes.size && notes.all {
            it.owner in owners && it.text.isNotBlank() && it.text.length <= 280 &&
                runCatching { YearMonth.parse(it.month).toString() == it.month }.getOrDefault(false)
        }) { "备份中的月度小票寄语无效。" }
    }
}

internal data class ChatGifts(val balance: Int, val latestIncoming: WalletGiftEntity?)

internal class Wallet(private val db: AppDatabase, private val savings: Savings) {
    private suspend fun ownerOf(conversation: Long, owner: Long) {
        check(db.conversations().get(conversation)?.companionId == owner) { "这段私聊已变化。" }
    }

    private fun anchorOperation(anchor: MessageEntity, kind: String) =
        UUID.nameUUIDFromBytes("wallet:$kind:${anchor.conversationId}:${anchor.id}".encodeToByteArray()).toString()

    private suspend fun addCard(conversation: Long, card: WalletCard, label: String, at: Long = System.currentTimeMillis()) {
        val body = card.encode()
        if (!db.messages().containsWalletCard(conversation, body)) {
            db.messages().insert(MessageEntity(conversationId = conversation, role = "note", content = body,
                createdAt = at, note = label))
        }
    }

    suspend fun prepareChat(ta: CompanionEntity, anchor: MessageEntity?, story: Boolean): String? {
        if (anchor == null || anchor.role != "user" || anchor.call != null || anchor.letterId != null ||
            anchor.audio != null || anchor.note != null || anchor.error != null || anchor.feedShare != null) return null
        val savingsRequest = if (story) null else WalletRequests.savings(anchor.content)
        val gift = WalletRequests.giftFromTa(anchor.content)
        val claim = WalletRequests.claimByTa(anchor.content)
        if (savingsRequest == null && gift == null && !claim) return null
        return db.withTransaction {
            ownerOf(anchor.conversationId, ta.id)
            check(db.companions().get(ta.id)?.createdAt == ta.createdAt)
            when {
                savingsRequest != null -> {
                    val operation = anchorOperation(anchor, "savings")
                    val card = WalletCard("savings", operation, savingsRequest.first, savingsRequest.second)
                    if (db.savings().entry(operation) == null && !db.messages().containsWalletCard(anchor.conversationId, card.copy(cancelled = true).encode())) {
                        addCard(anchor.conversationId, card, "共同存钱待确认")
                    }
                    "Cleos 已提供一张共同存钱待确认卡。对方点确认后才会入账。"
                }
                gift != null -> sendTaGiftLocked(ta, anchor, gift)
                else -> claimTaGiftLocked(ta, anchor, chatGifts(anchor.conversationId, ta.id).latestIncoming)
            }
        }
    }

    suspend fun chatGifts(conversation: Long, owner: Long): ChatGifts {
        val gifts = db.wallet().gifts(owner)
        return ChatGifts(WalletCoins.balance(gifts, true), gifts.lastOrNull {
            it.conversationId == conversation && !it.fromTa && it.status == WalletCoins.PENDING
        })
    }

    suspend fun sendTaGift(ta: CompanionEntity, anchor: MessageEntity, coins: Int): String = db.withTransaction {
        if (!validGiftTurn(ta, anchor)) return@withTransaction "这段私聊已变化，本次未发红包。"
        sendTaGiftLocked(ta, anchor, coins)
    }

    suspend fun claimTaGift(ta: CompanionEntity, anchor: MessageEntity, recipientGift: String): String = db.withTransaction {
        if (!validGiftTurn(ta, anchor)) return@withTransaction "这段私聊已变化，本次未领取红包。"
        claimTaGiftLocked(ta, anchor, db.wallet().gift(recipientGift))
    }

    private suspend fun validGiftTurn(ta: CompanionEntity, anchor: MessageEntity): Boolean {
        val conversation = db.conversations().get(anchor.conversationId)
        val original = db.messages().get(anchor.id)
        return conversation?.companionId == ta.id && !conversation.roleplay &&
            db.companions().get(ta.id)?.createdAt == ta.createdAt &&
            original?.conversationId == anchor.conversationId && original.createdAt == anchor.createdAt &&
            (original.role == "user" || WalletCard.isIncomingGift(original))
    }

    private suspend fun sendTaGiftLocked(ta: CompanionEntity, anchor: MessageEntity, coins: Int): String {
        val operation = anchorOperation(anchor, "gift")
        val existing = db.wallet().gift(operation)
        if (existing != null) return "这一轮已发出一份 ${existing.coins} 枚虚拟币红包。"
        if (coins !in 1..(2 * WalletCoins.START)) return "红包金额需要是有效的虚拟币整数。"
        if (coins > WalletCoins.balance(db.wallet().gifts(ta.id), true)) return "虚拟币余额不足，本次未发出红包。"
        sendGiftLocked(anchor.conversationId, ta.id, operation, coins, fromTa = true)
        return "已发出一份 $coins 枚虚拟币红包，对方可以在卡片上领取。"
    }

    private suspend fun claimTaGiftLocked(ta: CompanionEntity, anchor: MessageEntity, gift: WalletGiftEntity?): String {
        val conversation = anchor.conversationId
        val card = WalletCard("claim", anchorOperation(anchor, "claim"))
        if (db.messages().containsWalletCard(conversation, card.encode())) return "这一轮已领取过红包。"
        if (gift == null) return "这段聊天当前没有待 TA 领取的红包。"
        if (gift.owner != ta.id || gift.conversationId != conversation ||
            gift.fromTa || gift.status != WalletCoins.PENDING
        ) return "这份红包当前已无法领取。"
        db.wallet().update(gift.copy(status = WalletCoins.CLAIMED))
        addCard(conversation, card, "TA 领取了虚拟红包")
        return "已领取对方的红包，收到 ${gift.coins} 枚虚拟币。"
    }

    suspend fun personalCardStatus(owner: Long): String? = when {
        db.savings().personal(owner) != null -> "TA 已有一张启用的个人虚拟卡。"
        db.messages().hasPendingWalletApplication(owner, WalletCard.PERSONAL_PENDING) -> "TA 有一份个人卡申请等待用户确认。"
        else -> null
    }

    suspend fun requestPersonalCard(ta: CompanionEntity, anchor: MessageEntity, proposedTitle: String?): String = db.withTransaction {
        ownerOf(anchor.conversationId, ta.id)
        check(db.conversations().get(anchor.conversationId)?.roleplay == false &&
            db.companions().get(ta.id)?.createdAt == ta.createdAt &&
            WalletRequests.personalCardAnchor(db.messages().get(anchor.id))?.conversationId == anchor.conversationId) {
            "这段私聊已变化，请重新申请。"
        }
        val operation = anchorOperation(anchor, WalletCard.PERSONAL)
        val previous = db.messages().walletApplication(anchor.conversationId, WalletCard.personalLabels, operation)
        if (previous != null) return@withTransaction when (previous.note) {
            WalletCard.PERSONAL_APPROVED -> "这份申请已获同意，个人卡已开立过。"
            WalletCard.PERSONAL_DECLINED -> "这份申请已经被婉拒。"
            else -> "本轮已发出一份个人卡申请，正在等待用户确认。"
        }
        personalCardStatus(ta.id)?.let { return@withTransaction it }
        val title = proposedTitle.orEmpty().trim().ifEmpty { "TA 的个人卡" }
        require(title.length <= SavingsRules.MAX_TITLE && title.none { it.isISOControl() }) { "卡名需要是 1–40 字的一行文字。" }
        addCard(anchor.conversationId, WalletCard(WalletCard.PERSONAL, operation, target = title), WalletCard.PERSONAL_PENDING)
        "个人卡申请已发到聊天里。需要用户点同意才会开立。"
    }

    suspend fun decidePersonalCard(row: Long, conversation: Long, owner: Long, approve: Boolean) = db.withTransaction {
        ownerOf(conversation, owner)
        check(db.conversations().get(conversation)?.roleplay == false) { "只能在普通私聊处理开卡申请。" }
        val message = checkNotNull(db.messages().get(row))
        val card = checkNotNull(WalletCard.decode(message.content))
        check(message.conversationId == conversation && message.role == "note" && card.kind == WalletCard.PERSONAL &&
            message.note in WalletCard.personalLabels) { "开卡申请已变化。" }
        if (message.note != WalletCard.PERSONAL_PENDING) return@withTransaction
        if (approve) {
            val ta = checkNotNull(db.companions().get(owner))
            savings.openPersonal(owner, ta.createdAt, card.operation, card.target)
        }
        db.messages().updateWalletApplication(row, card.copy(cancelled = !approve).encode(),
            if (approve) WalletCard.PERSONAL_APPROVED else WalletCard.PERSONAL_DECLINED)
    }

    suspend fun sendGift(conversation: Long, owner: Long, operation: String, coins: Int, at: Long = System.currentTimeMillis()) = db.withTransaction {
        ownerOf(conversation, owner)
        val fresh = sendGiftLocked(conversation, owner, operation, coins, fromTa = false, at = at)
        if (fresh) db.conversations().touch(conversation, at)
        fresh
    }

    private suspend fun sendGiftLocked(
        conversation: Long, owner: Long, operation: String, coins: Int, fromTa: Boolean, at: Long = System.currentTimeMillis(),
    ): Boolean {
        require(SavingsRules.validId(operation) && coins in 1..WalletCoins.START * 2) { "请输入有效的虚拟币数量。" }
        val previous = db.wallet().gift(operation)
        if (previous == null) {
            check(coins <= WalletCoins.balance(db.wallet().gifts(owner), fromTa)) { "虚拟币余额不足。" }
            db.wallet().insert(WalletGiftEntity(operation, owner, conversation, fromTa, coins, at))
        } else check(previous.owner == owner && previous.conversationId == conversation && previous.fromTa == fromTa && previous.coins == coins)
        addCard(conversation, WalletCard("gift", operation), if (fromTa) "虚拟红包" else WalletCard.INCOMING_GIFT,
            previous?.createdAt ?: at)
        return previous == null
    }

    suspend fun settleGift(conversation: Long, owner: Long, id: String, claim: Boolean) = db.withTransaction {
        ownerOf(conversation, owner)
        val gift = checkNotNull(db.wallet().gift(id))
        check(gift.owner == owner && gift.conversationId == conversation && (!claim || gift.fromTa))
        if (gift.status == WalletCoins.PENDING) db.wallet().update(gift.copy(status = if (claim) WalletCoins.CLAIMED else WalletCoins.RETURNED))
    }

    suspend fun confirmSavings(row: Long, conversation: Long, owner: Long, account: String) = db.withTransaction {
        ownerOf(conversation, owner)
        val note = checkNotNull(db.messages().get(row))
        val card = checkNotNull(WalletCard.decode(note.content))
        check(note.conversationId == conversation && note.role == "note" && card.kind == "savings" && !card.cancelled) { "这张记账卡已变化。" }
        val ta = checkNotNull(db.companions().get(owner))
        check(db.savings().account(account)?.personal == false) { "请选择一张共同卡。" }
        savings.record(owner, ta.createdAt, account, card.operation, card.cents, "来自聊天记账卡")
    }

    suspend fun cancelSavings(row: Long, conversation: Long, owner: Long) = db.withTransaction {
        ownerOf(conversation, owner)
        val note = checkNotNull(db.messages().get(row))
        val card = checkNotNull(WalletCard.decode(note.content))
        check(note.conversationId == conversation && note.role == "note" && card.kind == "savings")
        if (db.savings().entry(card.operation) == null) db.messages().setContent(row, card.copy(cancelled = true).encode())
    }

    suspend fun receipt(
        owner: Long,
        month: YearMonth,
        zone: ZoneId = ZoneId.systemDefault(),
        expectedCreatedAt: Long? = null,
        prices: Map<Pair<String, String>, TokenPrice> = emptyMap(),
    ): WalletMonth = db.withTransaction {
        if (expectedCreatedAt != null) check(db.companions().get(owner)?.createdAt == expectedCreatedAt)
        val from = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val until = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val rows = db.messages().walletMonth(owner, from, until)
        val spoken = rows.filter { it.call == null && (it.role == "assistant" || it.role == "user") &&
            (it.content.isNotBlank() || it.images != null || it.audio != null) }
        val calls = rows.filter { it.role == "call" }.mapNotNull { CallRecords.decode(it.content)?.talkedMs }.filter { it > 0 }
        val movements = db.savings().between(owner, from, until)
        val usages = rows.asSequence().filter { it.role == "assistant" }.mapNotNull { MessageUsages.decode(it.usage) }
        val costs = MonthlyChatCosts.sum(usages, prices)
        WalletMonth(month.toString(), spoken.count { it.role == "user" }, spoken.count { it.role == "assistant" },
            rows.filter { it.call == null }.sumOf { MessageImages.decode(it.images).size }, spoken.count { it.audio != null },
            calls.size, calls.sum(), movements.filter { it.correctsId == null && it.amountCents > 0 }.sumOf { it.amountCents },
            -movements.filter { it.correctsId == null && it.amountCents < 0 }.sumOf { it.amountCents },
            movements.filter { it.correctsId != null }.sumOf { it.amountCents }, db.wallet().receiptNote(owner, month.toString())?.text.orEmpty(),
            chatCosts = costs)
    }

    suspend fun saveReceiptNote(owner: Long, createdAt: Long, month: YearMonth, text: String) = db.withTransaction {
        check(db.companions().get(owner)?.createdAt == createdAt)
        require(text.isNotBlank() && text.length <= 280)
        db.wallet().save(WalletReceiptNote(owner, month.toString(), text))
    }
}

internal data class WalletMonth(
    val month: String, val userMessages: Int, val taMessages: Int, val photos: Int, val voiceMessages: Int, val callCount: Int,
    val callMs: Long, val deposits: Long, val withdrawals: Long, val adjustments: Long, val note: String,
    val chatCosts: MonthlyChatCosts = MonthlyChatCosts(),
) {
    val net get() = deposits - withdrawals + adjustments
}
