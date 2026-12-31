package com.cleo.cleos.ui.chat

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.ChatCompatibility
import com.cleo.cleos.ai.ChatRepository
import com.cleo.cleos.glass.LocalGlassPalette

/** Local hints only. Never send diagnostic contents to another API. */
internal fun chatErrorHint(raw: String): String? {
    val message = raw.lowercase()
    fun has(vararg phrases: String) = phrases.any { it in message }
    return when {
        ChatCompatibility.requiresThinking(message) -> "这个接口要求开启深度思考，开启后再试。"
        ChatCompatibility.requiresMinimumThinkingBudget(message) -> "思考预算至少需要 1024 个 token。"
        has("context_length_exceeded", "maximum context length", "context window", "too many tokens") ->
            "内容可能太长，试试减少携带的消息或拆分文件。"
        has("insufficient_quota", "insufficient balance", "余额不足") -> "请检查服务商账户的余额或可用额度。"
        has("invalid_api_key", "incorrect api key", "（401）") -> "密钥可能无效或已过期，请核对 API Key。"
        has("（403）", "permission denied") -> "当前账号可能没有这个模型的使用权限。"
        has("（404）", "model_not_found") -> "请核对接口地址和模型名称。"
        has("（413）", "payload too large") -> "附件可能太大，请压缩或分开发送。"
        has("（429）", "rate limit", "请求太频繁") -> "可能请求过快或额度不足，稍后再试。"
        has("does not support image", "image input is not supported", "unsupported image") ->
            "模型可能不支持图片，可配置私聊识图模型。"
        has("timeout", "timed out", "failed to connect") -> "连接可能超时了，请检查网络或稍后重试。"
        has("（400）", "invalid_request_error") -> "接口没有接受这次请求，可能有参数或附件不兼容。"
        has("服务那边出错了", "bad gateway", "service unavailable") -> "服务可能暂时不可用，稍后再试。"
        else -> null
    }
}

@Composable
internal fun ChatErrorLabel(raw: String, modifier: Modifier = Modifier) {
    val palette = LocalGlassPalette.current
    val hint = remember(raw) { chatErrorHint(raw) }
    if (hint == null) {
        Text(raw, modifier, color = if (raw == ChatRepository.STOPPED) palette.contentSecondary else palette.error,
            fontSize = 13.sp, lineHeight = 18.sp)
        return
    }
    var expanded by remember(raw) { mutableStateOf(false) }
    val title = remember(raw) {
        val code = Regex("（[45][0-9]{2}）").find(raw.lineSequence().first())?.value.orEmpty()
        "请求失败" + code
    }
    Column(modifier) {
        Column(Modifier.clickable(onClickLabel = if (expanded) "收起原文" else "查看原文",
            onClick = { expanded = !expanded })) {
            Text(title + if (expanded) "  ▴" else "  ▾", color = palette.error, fontSize = 13.sp, lineHeight = 18.sp)
            Text(hint, color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
        if (expanded) SelectionContainer {
            Text(raw, Modifier.heightIn(max = 160.dp).verticalScroll(rememberScrollState()),
                color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
        }
    }
}
