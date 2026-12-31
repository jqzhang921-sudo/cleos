package com.cleo.cleos.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

@Composable
internal fun DesktopSettingsPage(
    vm: DesktopController,
    libraryName: String,
    receivePhone: (() -> Unit)?,
    importBackup: (() -> Unit)?,
    desktopBackup: (() -> Unit)?,
    openProfile: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
    back: () -> Unit,
) {
    val colors = LocalCleosColors.current
    var voiceSettings by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val currentTheme = DesktopThemeMode.fromId(vm.uiPrefs.themeMode)

    Column(modifier.fillMaxSize().background(colors.workspaceBg)) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(52.dp)
                .padding(horizontal = 20.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("设置", fontSize = 16.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
            Spacer(Modifier.width(10.dp))
            Text(
                libraryName,
                fontSize = 11.sp,
                color = colors.muted,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.cardBg)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
            )
            Spacer(Modifier.weight(1f))
            TextButton(back, shape = RoundedCornerShape(8.dp)) {
                Text("返回聊天", fontSize = 12.sp)
            }
        }
        HairlineHorizontalDivider()

        Box(Modifier.weight(1f).fillMaxWidth()) {
            Column(
                Modifier
                    .fillMaxSize()
                    .verticalScroll(scrollState)
                    .padding(horizontal = 28.dp, vertical = 24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(
                    Modifier.widthIn(max = 680.dp).fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(24.dp),
                ) {
                    // Section 1: Appearance & Personal Profile
                    SettingsSection(
                        title = "外观与个人资料",
                        subtitle = "设置桌面工作台配色以及聊天中显示的我的称呼与头像。",
                    ) {
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text("主题模式", fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                                Text("极简浅色或静谧深色工作台", fontSize = 12.sp, color = colors.muted)
                            }
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.cardBg)
                                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                    .padding(3.dp),
                                horizontalArrangement = Arrangement.spacedBy(2.dp),
                            ) {
                                DesktopThemeMode.entries.forEach { mode ->
                                    val active = currentTheme == mode
                                    Box(
                                        Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(if (active) colors.workspaceBg else androidx.compose.ui.graphics.Color.Transparent)
                                            .then(
                                                if (active) Modifier.border(1.dp, colors.border, RoundedCornerShape(6.dp))
                                                else Modifier,
                                            )
                                            .pointerHoverIcon(HandCursor)
                                            .clickable { vm.setThemeMode(mode) }
                                            .semantics { contentDescription = "主题${mode.label}" }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            mode.label,
                                            fontSize = 12.sp,
                                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                                            color = if (active) colors.ink else colors.muted,
                                        )
                                    }
                                }
                            }
                        }
                        if (openProfile != null) {
                            HairlineHorizontalDivider()
                            SettingsRow(
                                title = "个人资料",
                                detail = "修改在电脑版聊天中显示的我的称呼与本地裁剪头像。",
                                badge = vm.data.userName.ifBlank { "我" },
                                action = openProfile,
                            )
                        }
                    }

                    // Section 2: Data & Backup
                    SettingsSection(
                        title = "数据与备份",
                        subtitle = "当前资料库 · $libraryName。导入后可从左下角个人菜单随时切换资料库。",
                    ) {
                        var hasRow = false
                        if (receivePhone != null) {
                            SettingsRow("扫码接收手机", "手机与电脑连接同一局域网，扫码加密传输整份备份。", "局域网 TLS", receivePhone)
                            hasRow = true
                        }
                        if (importBackup != null) {
                            if (hasRow) HairlineHorizontalDivider()
                            SettingsRow("导入手机备份", "选择手机导出的 ZIP 文件，预览确认后建立独立资料库。", "ZIP 导入", importBackup)
                            hasRow = true
                        }
                        if (desktopBackup != null) {
                            if (hasRow) HairlineHorizontalDivider()
                            SettingsRow("电脑备份", "导出当前电脑资料库，或从已有电脑备份恢复。", "导出 / 恢复", desktopBackup)
                        }
                    }

                    // Section 3: Voice & Services
                    val voiceConfigured = vm.data.transcription.baseUrl.isNotBlank() && vm.data.transcription.model.isNotBlank() && vm.hasVoiceKey()
                    SettingsSection(
                        title = "语音与模型说明",
                        subtitle = "各位 TA 的聊天模型、连接测试与拉取模型列表位于对话顶部的「模型设置」中。",
                    ) {
                        SettingsRow(
                            title = "语音转文字",
                            detail = "配置兼容 /audio/transcriptions 的识别接口、模型与独立加密 Key。录音不会自动上传。",
                            badge = if (voiceConfigured) vm.data.transcription.model else "未配置",
                            action = { voiceSettings = true },
                        )
                    }

                    // Section 4: Shortcuts & About
                    SettingsSection(
                        title = "快捷键与版本",
                        subtitle = "Cleos · 电脑版预览 $DESKTOP_VERSION",
                    ) {
                        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            ShortcutLine("全局快速跳转 / 跨会话搜索", "Ctrl + K")
                            ShortcutLine("发送消息 / 换行", "Enter  /  Shift + Enter")
                            ShortcutLine("查找当前会话记录", "Ctrl + F")
                            ShortcutLine("认识新的 TA", "Ctrl + N")
                            ShortcutLine("打开设置", "Ctrl + ,")
                            ShortcutLine("收起右侧面板或弹窗", "Esc")
                        }
                    }
                }
            }
            ThinVerticalScrollbar(scrollState)
        }
    }
    if (voiceSettings) VoiceSettingsDialog(vm) { voiceSettings = false }
}

@Composable
private fun SettingsSection(
    title: String,
    subtitle: String,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = LocalCleosColors.current
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
        Text(subtitle, fontSize = 12.sp, lineHeight = 18.sp, color = colors.muted)
        Column(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .background(colors.sidebarBg)
                .border(1.dp, colors.border, RoundedCornerShape(10.dp)),
            content = content,
        )
    }
}

@Composable
private fun SettingsRow(
    title: String,
    detail: String,
    badge: String,
    action: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()

    Row(
        Modifier
            .fillMaxWidth()
            .background(if (hovered) colors.hoverBg else androidx.compose.ui.graphics.Color.Transparent)
            .hoverable(interaction)
            .pointerHoverIcon(HandCursor)
            .clickable(onClick = action)
            .semantics { contentDescription = title }
            .padding(horizontal = 16.dp, vertical = 14.dp),
        horizontalArrangement = Arrangement.spacedBy(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, fontSize = 14.sp, fontWeight = FontWeight.Medium, color = colors.ink)
            Text(detail, fontSize = 12.sp, lineHeight = 18.sp, color = colors.muted)
        }
        Text(
            badge,
            fontSize = 11.sp,
            color = colors.muted,
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(colors.workspaceBg)
                .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
        Text("›", fontSize = 18.sp, color = colors.subtle)
    }
}

@Composable
private fun ShortcutLine(label: String, keys: String) {
    val colors = LocalCleosColors.current
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, fontSize = 12.5.sp, color = colors.muted, modifier = Modifier.weight(1f))
        Text(
            keys,
            fontSize = 11.5.sp,
            fontFamily = FontFamily.Monospace,
            color = colors.ink,
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(colors.workspaceBg)
                .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                .padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}
