package com.cleo.cleos.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal sealed interface PaletteEntry {
    val key: String
    val title: String
    val subtitle: String
    val badge: String

    data class JumpChat(
        val chatId: String,
        override val title: String,
        override val subtitle: String,
        val pinned: Boolean,
        val group: Boolean,
    ) : PaletteEntry {
        override val key = "chat-$chatId"
        override val badge = when {
            pinned -> "置顶对话"
            group -> "群聊"
            else -> "对话"
        }
    }

    data class JumpMessage(val hit: GlobalMessageHit) : PaletteEntry {
        override val key = "msg-${hit.conversationId}-${hit.message.id}"
        override val title = "${hit.conversationTitle} · ${hit.speakerLabel}"
        override val subtitle = hit.excerpt
        override val badge = DateTimeFormatter.ofPattern("MM-dd HH:mm")
            .format(Instant.ofEpochMilli(hit.message.at).atZone(ZoneId.systemDefault()))
    }

    data class QuickAction(
        val id: String,
        override val title: String,
        override val subtitle: String,
        override val badge: String = "快捷操作",
        val run: () -> Unit,
    ) : PaletteEntry {
        override val key = "action-$id"
    }
}

@Composable
internal fun CommandPaletteDialog(
    vm: DesktopController,
    onDismiss: () -> Unit,
    onJumpConversation: (String) -> Unit,
    onJumpMessage: (conversationId: String, messageId: String) -> Unit,
    onNewTa: () -> Unit,
    onNewGroup: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenProfile: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val focusRequester = remember { FocusRequester() }
    val listState = rememberLazyListState()
    var query by remember { mutableStateOf("") }
    var messageHits by remember { mutableStateOf<List<GlobalMessageHit>>(emptyList()) }
    var selectedIndex by remember { mutableIntStateOf(0) }

    LaunchedEffect(Unit) {
        delay(40)
        runCatching { focusRequester.requestFocus() }
    }

    LaunchedEffect(query, vm.data.conversations) {
        val needle = query.trim()
        if (needle.isEmpty()) {
            messageHits = emptyList()
            return@LaunchedEffect
        }
        delay(100)
        val ctx = currentCoroutineContext()
        messageHits = withContext(Dispatchers.Default) {
            searchAllConversations(vm.data, needle, limit = 25) { ctx.ensureActive() }
        }
    }

    val ready = vm.busyThread == null && !vm.mediaBusy
    val allActions = remember(colors.isDark, vm.data.companions.size, ready) {
        buildList {
            if (ready) {
                add(PaletteEntry.QuickAction("new-ta", "认识一位新的 TA", "新建角色并配置专属模型", "Ctrl+N") { onDismiss(); onNewTa() })
                if (vm.data.companions.size >= 2) {
                    add(PaletteEntry.QuickAction("new-group", "发起群聊", "选择 2–4 位 TA 一起对话", "操作") { onDismiss(); onNewGroup() })
                }
                add(PaletteEntry.QuickAction("profile", "个人资料（修改我的称呼与头像）", "自定义在聊天中显示的名字和头像", "资料") { onDismiss(); onOpenProfile() })
                add(PaletteEntry.QuickAction("settings", "打开设置", "外观主题、手机备份导入与语音识别配置", "Ctrl+,") { onDismiss(); onOpenSettings() })
            }
            add(
                PaletteEntry.QuickAction(
                    "theme",
                    if (colors.isDark) "切换为极简浅色主题" else "切换为静谧深色主题",
                    "立即切换工作台配色并自动记忆",
                    "外观",
                ) {
                    vm.setThemeMode(if (colors.isDark) DesktopThemeMode.Light else DesktopThemeMode.Dark)
                    onDismiss()
                },
            )
        }
    }

    val entries: List<PaletteEntry> = remember(query, vm.data, messageHits, allActions) {
        val needle = query.trim()
        val orderedChats = vm.data.conversations.sortedByDescending { it.pinned }
        val matchingChats = orderedChats.filter { c ->
            needle.isEmpty() ||
                vm.data.title(c).contains(needle, ignoreCase = true) ||
                c.memberIds.mapNotNull { id -> vm.data.companions.find { it.id == id }?.name }.any { it.contains(needle, ignoreCase = true) }
        }.map { c ->
            val last = c.messages.lastOrNull()?.text?.replace('\n', ' ')?.take(60).orEmpty()
            PaletteEntry.JumpChat(
                chatId = c.id,
                title = vm.data.title(c),
                subtitle = last.ifBlank { if (c.group) "${c.memberIds.size} 位成员群聊" else "点击切换到此对话" },
                pinned = c.pinned,
                group = c.group,
            )
        }
        val matchingActions = allActions.filter { a ->
            needle.isEmpty() || a.title.contains(needle, ignoreCase = true) || a.subtitle.contains(needle, ignoreCase = true)
        }
        if (needle.isEmpty()) {
            matchingChats + matchingActions
        } else {
            matchingChats + messageHits.map { PaletteEntry.JumpMessage(it) } + matchingActions
        }
    }

    LaunchedEffect(entries.size) {
        selectedIndex = selectedIndex.coerceIn(0, (entries.size - 1).coerceAtLeast(0))
    }

    fun execute(entry: PaletteEntry) {
        when (entry) {
            is PaletteEntry.JumpChat -> {
                onDismiss()
                onJumpConversation(entry.chatId)
            }
            is PaletteEntry.JumpMessage -> {
                onDismiss()
                onJumpMessage(entry.hit.conversationId, entry.hit.message.id)
            }
            is PaletteEntry.QuickAction -> entry.run()
        }
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier
                .width(580.dp)
                .heightIn(min = 280.dp, max = 520.dp)
                .onPreviewKeyEvent { ev ->
                    if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (ev.key) {
                        Key.Escape -> { onDismiss(); true }
                        Key.DirectionDown -> {
                            if (entries.isNotEmpty()) selectedIndex = (selectedIndex + 1) % entries.size
                            true
                        }
                        Key.DirectionUp -> {
                            if (entries.isNotEmpty()) selectedIndex = (selectedIndex - 1 + entries.size) % entries.size
                            true
                        }
                        Key.Enter, Key.NumPadEnter -> {
                            entries.getOrNull(selectedIndex)?.let(::execute)
                            true
                        }
                        else -> false
                    }
                },
            shape = RoundedCornerShape(14.dp),
            color = colors.workspaceBg,
            border = BorderStroke(1.dp, colors.borderStrong),
            shadowElevation = 18.dp,
        ) {
            Column(Modifier.fillMaxWidth()) {
                // Search input header
                Row(
                    Modifier
                        .fillMaxWidth()
                        .height(52.dp)
                        .padding(horizontal = 16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("⌘", fontSize = 14.sp, color = colors.accent, fontWeight = FontWeight.SemiBold)
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it.take(120); selectedIndex = 0 },
                        singleLine = true,
                        textStyle = TextStyle(color = colors.ink, fontSize = 14.sp),
                        cursorBrush = SolidColor(colors.accent),
                        modifier = Modifier
                            .weight(1f)
                            .focusRequester(focusRequester)
                            .semantics { contentDescription = "全局搜索与快速跳转输入框" },
                        decorationBox = { inner ->
                            Box(contentAlignment = Alignment.CenterStart) {
                                if (query.isEmpty()) {
                                    Text("搜索任意 TA、群聊、跨会话聊天记录或快捷操作…", fontSize = 13.5.sp, color = colors.subtle)
                                }
                                inner()
                            }
                        },
                    )
                    Text(
                        "Esc",
                        fontSize = 10.5.sp,
                        fontFamily = FontFamily.Monospace,
                        color = colors.subtle,
                        modifier = Modifier
                            .clip(RoundedCornerShape(5.dp))
                            .background(colors.cardBg)
                            .border(1.dp, colors.border, RoundedCornerShape(5.dp))
                            .padding(horizontal = 6.dp, vertical = 2.dp),
                    )
                }
                HairlineHorizontalDivider()

                Box(Modifier.weight(1f, fill = false).heightIn(max = 410.dp).fillMaxWidth()) {
                    if (entries.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) {
                            Text("没有匹配的会话、聊天记录或命令。", fontSize = 13.sp, color = colors.muted)
                        }
                    } else {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxWidth(),
                            contentPadding = PaddingValues(8.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            itemsIndexed(entries, key = { _, e -> e.key }) { index, entry ->
                                val active = index == selectedIndex
                                val interaction = remember { MutableInteractionSource() }
                                val hovered by interaction.collectIsHoveredAsState()
                                Row(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(
                                            when {
                                                active -> colors.selectedBg
                                                hovered -> colors.hoverBg
                                                else -> Color.Transparent
                                            },
                                        )
                                        .hoverable(interaction)
                                        .pointerHoverIcon(HandCursor)
                                        .clickable { execute(entry) }
                                        .testTag("全局面板项-${entry.key}")
                                        .padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                ) {
                                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            entry.title,
                                            fontSize = 13.sp,
                                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Medium,
                                            color = colors.ink,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        if (entry.subtitle.isNotBlank()) {
                                            Text(
                                                entry.subtitle,
                                                fontSize = 11.5.sp,
                                                color = colors.muted,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }
                                    }
                                    Text(
                                        entry.badge,
                                        fontSize = 10.5.sp,
                                        color = if (active) colors.accent else colors.subtle,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(5.dp))
                                            .background(if (active) colors.workspaceBg else colors.cardBg)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                        ThinVerticalScrollbar(listState)
                    }
                }

                HairlineHorizontalDivider()
                Row(
                    Modifier.fillMaxWidth().background(colors.sidebarBg).padding(horizontal = 14.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("↑↓ 选择", fontSize = 11.sp, color = colors.subtle)
                    Text("Enter 跳转 / 执行", fontSize = 11.sp, color = colors.subtle)
                    Text("搜索范围：当前资料库全部可见对话与快捷操作", fontSize = 11.sp, color = colors.subtle)
                }
            }
        }
    }
}
