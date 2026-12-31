package com.cleo.cleos.ai

import com.cleo.cleos.data.Savings
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.data.db.SavingsSummary
import kotlinx.serialization.json.*
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal class SavingsTools(private val savings: Savings, private val owner: CompanionEntity) {
    suspend fun run(call: ToolCall): ToolOutcome {
        val args = ToolArgs.parse(call.arguments) ?: return failed("参数格式有误。")
        val limit = ToolArgs.int(args["limit"]) ?: 8
        if (limit !in 1..15 || ("limit" in args && ToolArgs.int(args["limit"]) == null)) return failed("每页限 1–15 条。")
        val result = when (call.name) {
            ToolSpecs.listSavingsCards.name -> {
                val offset = ToolArgs.int(args["offset"]) ?: 0
                if (offset < 0 || ("offset" in args && ToolArgs.int(args["offset"]) == null)) return failed("分页位置无效。")
                val cards = savings.cards(owner.id, owner.createdAt, limit + 1, offset)
                buildJsonObject {
                    putJsonArray("cards") { cards.take(limit).forEach { add(card(it)) } }
                    if (cards.size > limit) put("next_offset", offset + limit)
                }
            }
            ToolSpecs.readSavingsEntries.name -> {
                val id = ToolArgs.text(args, "card_id")?.trim().orEmpty()
                if (!SavingsRules.validId(id)) return failed("请先查询卡片，使用结果里的卡片编号。")
                val before = ToolArgs.id(args["before_id"])
                if ("before_id" in args && (before == null || before <= 0)) return failed("分页编号无效。")
                val statement = savings.statement(owner.id, owner.createdAt, id, before, limit + 1)
                    ?: return failed("当前私聊没有这张卡片。")
                val page = statement.entries.take(limit)
                buildJsonObject {
                    put("card", card(statement.card))
                    putJsonArray("entries") {
                        page.forEach { row ->
                            add(buildJsonObject {
                                put("id", row.id.toString())
                                put("type", if (row.correctsId != null) "correction" else if (row.amountCents > 0) "deposit" else "withdrawal")
                                put("amount_yuan", SavingsRules.format(row.amountCents))
                                put("recorded_at", time(row.createdAt))
                                put("note", row.note)
                                row.correctsId?.let { put("corrects_id", it.toString()) }
                                statement.correctedAmounts[row.id]?.takeIf { it != row.amountCents }?.let {
                                    put("corrected_amount_yuan", SavingsRules.format(it))
                                }
                            })
                        }
                    }
                    if (statement.entries.size > limit) put("next_before_id", page.last().id.toString())
                }
            }
            else -> return failed("没有这个钱包工具。")
        }
        return ToolOutcome(result.toString(), "")
    }

    private fun card(summary: SavingsSummary) = buildJsonObject {
        val account = summary.account
        put("card_id", account.id)
        put("name", account.title)
        put("kind", if (account.personal) "personal" else "shared")
        put("balance_yuan", SavingsRules.format(summary.balanceCents))
        put("target_yuan", account.targetCents?.let { JsonPrimitive(SavingsRules.format(it)) } ?: JsonNull)
        put("target_date", account.targetDay?.let { JsonPrimitive(LocalDate.ofEpochDay(it).toString()) } ?: JsonNull)
        put("archived", account.closedAt != null)
        account.closedAt?.let { put("archived_at", time(it)) }
    }

    private fun time(millis: Long): String =
        Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toOffsetDateTime().toString()

    private fun failed(message: String) = ToolOutcome(message, "查钱包没成：$message")
}
