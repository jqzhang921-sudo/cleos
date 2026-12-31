package com.cleo.cleos.ai

import com.cleo.cleos.data.ChatGifts
import com.cleo.cleos.data.Wallet
import com.cleo.cleos.data.WalletRequests
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.MessageEntity

internal class ChatGiftTools(
    private val wallet: Wallet,
    private val ta: CompanionEntity,
    private val anchor: MessageEntity,
    gifts: ChatGifts,
) {
    private val incoming = gifts.latestIncoming?.takeUnless { WalletRequests.claimByTa(anchor.content) }
    private val canSend = gifts.balance > 0 && WalletRequests.giftFromTa(anchor.content) == null

    val specs = listOfNotNull(
        ToolSpecs.sendVirtualGift.takeIf { canSend },
        ToolSpecs.claimVirtualGift.takeIf { incoming != null },
    )

    val prompt = buildString {
        if (canSend) append("你可用的虚拟币余额是 ${gifts.balance} 枚。")
        incoming?.let { append("对方最新一份待你领取的虚拟红包有 ${it.coins} 枚。") }
    }.ifEmpty { null }

    suspend fun run(call: ToolCall): ToolOutcome {
        val result = when (call.name) {
            ToolSpecs.sendVirtualGift.name -> {
                val coins = ToolArgs.int(ToolArgs.parse(call.arguments)?.get("coins"))
                when {
                    !canSend -> "本轮无法发红包。"
                    coins == null -> "请填写正整数虚拟币枚数。"
                    else -> wallet.sendTaGift(ta, anchor, coins)
                }
            }
            ToolSpecs.claimVirtualGift.name -> incoming?.let { wallet.claimTaGift(ta, anchor, it.id) }
                ?: "本轮没有待领取的红包。"
            else -> "没有这个红包工具。"
        }
        return ToolOutcome(result, "")
    }
}
