package com.cleo.cleos.ai

import com.cleo.cleos.data.AppSettings

/** One budget per reply. Retries and concurrent calls in the same response don't consume extra rounds. */
internal class ToolRoundBudget(settings: AppSettings) {
    private val limit = if (settings.toolLimitEnabled) settings.toolRounds.coerceIn(1, 50) else SAFETY_LIMIT
    private val recent = ArrayDeque<List<Pair<String, String>>>()
    var rounds = 0
        private set
    var finishing = false
        private set

    fun finish() { finishing = true }

    fun record(calls: List<ToolCall>) {
        rounds++
        // Ignore changing call IDs. Catch A-A-A and A-B-A-B-A-B with bounded history.
        recent.addLast(calls.map { it.name to it.arguments })
        if (recent.size > 6) recent.removeFirst()
        if (rounds >= limit || (1..2).any { period ->
                recent.size >= 3 * period && (0 until period * 2).all { i ->
                    recent[recent.lastIndex - i] == recent[recent.lastIndex - i - period]
                }
            }) finish()
    }

    fun specs(offered: List<ToolSpec>) = if (finishing) emptyList() else offered

    fun messages(input: List<ApiMessage>): List<ApiMessage> {
        if (!finishing) return input
        // Keep the tool request and its results together. This instruction is never saved.
        val first = input.firstOrNull()
        return if (first?.role == "system") listOf(first.copy(content = first.content + "\n" + WRAP_UP)) + input.drop(1)
        else listOf(ApiMessage("system", WRAP_UP)) + input
    }

    companion object {
        const val SAFETY_LIMIT = 100
        private const val WRAP_UP = "本次工具阶段已结束。请只用普通文字根据已有结果简短回复，说明未完成的部分，不再调用工具，不假称成功。原任务允许保持沉默时仍可按原规则跳过。"
    }
}
