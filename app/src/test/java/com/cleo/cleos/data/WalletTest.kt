package com.cleo.cleos.data

import com.cleo.cleos.data.db.WalletGiftEntity
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class WalletTest {
    @Test fun explicitChatRequestsReadExactAmountsAndIgnoreQuotedExamples() {
        assertEquals(2_005L to "旅行", WalletRequests.savings("今天给旅行存了 20.05 元"))
        assertEquals(-200L to "", WalletRequests.savings("取出了2块。"))
        assertNull(WalletRequests.savings("如果我存了20可以吗？"))
        assertNull(WalletRequests.savings("「今天给旅行存了20」"))
        assertEquals(5, WalletRequests.giftFromTa("发我 5 枚虚拟币红包"))
        assertTrue(WalletRequests.claimByTa("请收下这个红包"))
    }

    @Test fun virtualBalancesKeepReservedAndReturnedGiftsSeparateFromSavings() {
        val gift = WalletGiftEntity(UUID.randomUUID().toString(), 1L, 1L, false, 6, 1L)
        assertEquals(94, WalletCoins.balance(listOf(gift), false))
        assertEquals(100, WalletCoins.balance(listOf(gift), true))
        assertEquals(106, WalletCoins.balance(listOf(gift.copy(status = WalletCoins.CLAIMED)), true))
        assertEquals(100, WalletCoins.balance(listOf(gift.copy(status = WalletCoins.RETURNED)), false))
        assertTrue(runCatching { WalletCoins.validate(setOf(1L), listOf(gift.copy(coins = 101)), emptyList()) }.isFailure)
    }

    @Test fun monthlyChatCostsKeepReportedAndEstimatedAmountsInTheirOriginalCurrency() {
        val yuan = TokenPrice(TokenCurrency.CNY, "2", "4", cacheRead = "1")
        val usd = TokenPrice(TokenCurrency.USD, "3", "5")
        val prices = mapOf(("yuan" to "same-model") to yuan, ("usd" to "same-model") to usd)
        val estimated = MessageUsage(steps = listOf(UsageStep(1000, 100, cached = 500)), model = "same-model", pricingEndpoint = "yuan")
        val reported = estimated.copy(steps = listOf(UsageStep(1000, 100, reportedCostUsd = "0.00002")))
        val result = MonthlyChatCosts.sum(sequenceOf(
            estimated, estimated, estimated.copy(pricingEndpoint = "usd"), reported,
            reported.copy(steps = listOf(UsageStep(100, 10, reportedCostUsd = "0"))),
            estimated.copy(pricingEndpoint = null), MessageUsage(),
        ), prices)

        assertEquals(1, result.unpricedReplies)
        assertEquals(listOf("$0.00002", "¥0.0038", "$0.0035"), result.totals.map { it.display() })
        assertEquals(listOf(true, false, false), result.totals.map { it.reported })
    }

    @Test fun monthWithoutRecordedUsageHasNoZeroCharge() {
        assertEquals(MonthlyChatCosts(), MonthlyChatCosts.sum(sequenceOf(MessageUsage()), emptyMap()))
        val free = MessageUsage(steps = listOf(UsageStep(100, 10, reportedCostUsd = "0")))
        assertEquals("$0", MonthlyChatCosts.sum(sequenceOf(free), emptyMap()).totals.single().display())
    }
}
