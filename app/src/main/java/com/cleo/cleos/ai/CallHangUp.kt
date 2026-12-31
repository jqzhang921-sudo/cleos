package com.cleo.cleos.ai

import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

internal object CallHangUp {
    const val NAME = "end_voice_call"
    const val FAREWELL = "那我先挂了，回头聊。"
    const val SPEAK_AND_END = "请用一句自然的语音道别，然后结束这通电话。"
    private const val PURPOSE = "在一对一通话里，你确实想离开或这一通电话已经聊完时，主动结束通话。只在合适时使用。"
    const val NATIVE_DESCRIPTION = "$PURPOSE 调用后按工具结果说一句告别。"

    val spec = ToolSpec(
        name = NAME,
        groups = emptySet(),
        action = "挂断通话",
        description = "$PURPOSE 先把告别说在回复正文，再单独调用这个工具。",
        parameters = buildJsonObject { put("type", "object"); putJsonObject("properties") {} },
    )

    fun requested(call: ToolCall): Boolean =
        call.name == NAME && ToolArgs.parse(call.arguments)?.isEmpty() == true
}
