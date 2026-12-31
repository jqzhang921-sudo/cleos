package com.cleo.cleos.data

import com.cleo.cleos.ai.ApiEndpoint
import kotlinx.serialization.Serializable
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest

@Serializable
enum class TokenCurrency(val label: String, val symbol: String) {
    CNY("人民币 ¥", "¥"), USD("美元 $", "$"),
}

/** Prices per million tokens in the selected currency. Decimal strings keep the configured precision. */
@Serializable
data class TokenPrice(
    val currency: TokenCurrency,
    val input: String,
    val output: String,
    val cacheRead: String? = null,
    val cacheWrite: String? = null,
) {
    fun valid(): Boolean = input.validRate() && output.validRate() &&
        (cacheRead?.validRate() ?: true) && (cacheWrite?.validRate() ?: true)

    private fun String.validRate() = matches(rateFormat)

    private companion object {
        val rateFormat = Regex("[0-9]{1,9}(\\.[0-9]{0,12})?|\\.[0-9]{1,12}")
    }
}

internal data class TokenCharge(val amount: BigDecimal, val currency: TokenCurrency, val reported: Boolean) {
    fun display(): String {
        val rounded = amount.setScale(8, RoundingMode.HALF_UP)
        return if (rounded.signum() == 0 && amount.signum() > 0) "<${currency.symbol}0.00000001"
        else "${currency.symbol}${rounded.stripTrailingZeros().toPlainString()}"
    }
}

internal object TokenCosts {
    // Old messages have no key. Avoid pricing an old reply using another provider's rates.
    fun endpointKey(url: String): String? {
        val endpoint = ApiEndpoint(url, "", "").chatUrl.toHttpUrlOrNull() ?: return null
        return MessageDigest.getInstance("SHA-256").digest(endpoint.toString().toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }

    fun pricesFor(profiles: List<ModelProfile>): Map<Pair<String, String>, TokenPrice> = profiles.mapNotNull { profile ->
        val price = profile.tokenPrice ?: return@mapNotNull null
        val endpoint = endpointKey(profile.baseUrl) ?: return@mapNotNull null
        (endpoint to profile.model) to price
    }.toMap()

    fun priceFor(usage: MessageUsage, prices: Map<Pair<String, String>, TokenPrice>): TokenPrice? =
        usage.pricingEndpoint?.let { prices[it to usage.model] }

    fun reportedAmount(text: String?): BigDecimal? = text?.takeIf { it.length <= 40 }?.toBigDecimalOrNull()
        ?.takeIf { it.signum() >= 0 && it.scale() in -12..24 && it.precision() <= 24 }

    fun charge(usage: MessageUsage, price: TokenPrice?): TokenCharge? {
        if (usage.steps.isEmpty()) return null
        val reported = usage.steps.map { reportedAmount(it.reportedCostUsd) }
        if (reported.all { it != null }) {
            return TokenCharge(reported.filterNotNull().fold(BigDecimal.ZERO, BigDecimal::add), TokenCurrency.USD, reported = true)
        }
        if (price == null || !price.valid()) return null
        val input = price.input.toBigDecimal()
        val output = price.output.toBigDecimal()
        val cacheRead = price.cacheRead?.toBigDecimal() ?: input
        val cacheWrite = price.cacheWrite?.toBigDecimal()
        var total = BigDecimal.ZERO
        for (step in usage.steps) {
            val reads = step.cached ?: 0L
            val writes = step.cacheWrite ?: 0L
            if (!step.complete || step.prompt < 0 || step.completion < 0 || reads !in 0..step.prompt ||
                writes !in 0..(step.prompt - reads) || (writes > 0 && cacheWrite == null)) return null
            total += input * (step.prompt - reads - writes).toBigDecimal() + cacheRead * reads.toBigDecimal() +
                (cacheWrite ?: BigDecimal.ZERO) * writes.toBigDecimal() + output * step.completion.toBigDecimal()
        }
        return TokenCharge(total.movePointLeft(6), price.currency, reported = false)
    }
}

internal data class MonthlyChatCosts(
    val totals: List<TokenCharge> = emptyList(),
    val unpricedReplies: Int = 0,
) {
    companion object {
        fun sum(usages: Sequence<MessageUsage>, prices: Map<Pair<String, String>, TokenPrice>): MonthlyChatCosts {
            val totals = mutableMapOf<Pair<Boolean, TokenCurrency>, BigDecimal>()
            var unpriced = 0
            for (usage in usages) {
                if (usage.steps.isEmpty()) continue
                val charge = TokenCosts.charge(usage, TokenCosts.priceFor(usage, prices))
                if (charge == null) {
                    unpriced++
                } else {
                    val key = charge.reported to charge.currency
                    totals[key] = (totals[key] ?: BigDecimal.ZERO) + charge.amount
                }
            }
            val charges = totals.map { (key, amount) -> TokenCharge(amount, key.second, key.first) }
                .sortedWith(compareByDescending<TokenCharge> { it.reported }.thenBy { it.currency })
            return MonthlyChatCosts(charges, unpriced)
        }
    }
}
