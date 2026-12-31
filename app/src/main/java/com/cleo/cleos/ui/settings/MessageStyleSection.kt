package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.ToolGroup
import com.cleo.cleos.data.MessageStyle
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.SlidingCapsuleTabs
import com.cleo.cleos.ui.common.systemMotionEnabled

@Composable
internal fun MessageStyleSection(vm: SettingsViewModel) {
    val p = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val style = MessageStyle.of(vm.messageStyle)
    Section("消息发送偏好") {
        SlidingCapsuleTabs(
            labels = MessageStyle.entries.map { it.title },
            selectedIndex = style.ordinal,
            motion = systemMotionEnabled(),
            enabled = !vm.messageStyleSaving,
        ) { index ->
            vm.chooseMessageStyle(MessageStyle.entries[index].id)
        }
        Text(style.description, color = p.content, fontSize = 14.sp, lineHeight = 21.sp)
        ExpandableHint("仅对这位 TA 的私聊文字生效，选择后自动保存。你当轮明确说「完整说」「别分条」或「分开发」，TA 会优先按这次要求表达。", color = p.contentSecondary, fontSize = 12.sp, lineHeight = 19.sp)
        ExpandableHint("开启分条发送后，偏好分条或当轮要求分开时，App 会尝试把模型的一条日常回复分成几条。连贯长文、代码和列表会保留在一起。兜底在本机完成，适用于私聊文字。", color = p.contentSecondary, fontSize = 12.sp, lineHeight = 19.sp)
        if (ToolGroup.Messages !in settings.tools) Text("分条发送能力目前关闭；可到「能做的事 → 分条消息与表情回应」开启。当前仍可正常发送完整文字。", color = p.contentSecondary, fontSize = 12.sp, lineHeight = 19.sp)
        if (vm.messageStyleSaving) Text("正在保存…", color = p.contentSecondary, fontSize = 12.sp)
        vm.messageStyleError?.let { Text(it, color = p.error, fontSize = 12.sp) }
    }
}
