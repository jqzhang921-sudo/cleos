package com.cleo.cleos.ai

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

internal object CallChatReply {
    const val NAME = "send_call_text"
    val spec = ToolSpec(
        name = NAME,
        groups = emptySet(),
        action = "在通话中发文字",
        description = "你可以在继续通话的同时，把一句话作为文字发进对方的聊天框。适合对方打字、想安静看回复，或内容需要看清时。" +
            "想开口就用平常的语音回复。想打字就单独调用这个工具。工具参数已经是完整回复，不要再念一遍。",
        parameters = buildJsonObject {
            put("type", "object")
            putJsonObject("properties") {
                putJsonObject("text") { put("type", "string") }
            }
            putJsonArray("required") { add(JsonPrimitive("text")) }
        },
    )

    fun text(call: ToolCall): String? =
        if (call.name != NAME) null
        else (ToolArgs.parse(call.arguments)?.get("text") as? JsonPrimitive)?.takeIf { it.isString }?.content?.trim()
            ?.takeIf { it.isNotEmpty() && it.length <= CallInput.MAX_TEXT }
}
