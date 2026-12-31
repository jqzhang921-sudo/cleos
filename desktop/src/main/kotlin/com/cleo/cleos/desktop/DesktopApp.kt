package com.cleo.cleos.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.key.*
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.datatransfer.Transferable
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal val LocalMediaRoot = staticCompositionLocalOf<Path> { Path.of(".") }

@Composable
fun DesktopApp(
    vm: DesktopController,
    libraryName: String = "我的空间",
    chooseLibrary: (() -> Unit)? = null,
    importBackup: (() -> Unit)? = null,
    receivePhone: (() -> Unit)? = null,
    desktopBackup: (() -> Unit)? = null,
    chooseImages: (suspend () -> List<Path>)? = null,
    clipboard: (() -> Transferable?)? = null,
) {
    val chooseSingleImage: (suspend () -> Path?)? = remember(chooseImages) {
        chooseImages?.let { picker -> suspend { picker().firstOrNull() } }
    }
    CompositionLocalProvider(LocalMediaRoot provides vm.store.directory, LocalAudioPlayback provides vm.audio) {
        CleosDesktopTheme(modeId = vm.uiPrefs.themeMode) {
            val colors = LocalCleosColors.current
            var configure by remember { mutableStateOf<DesktopTa?>(null) }
            var newTa by remember { mutableStateOf(false) }
            var newGroup by remember { mutableStateOf(false) }
            var renameTarget by remember { mutableStateOf<Conversation?>(null) }
            var deleteTaTarget by remember { mutableStateOf<DesktopTa?>(null) }
            var commandPalette by remember { mutableStateOf(false) }
            var userProfileDialog by remember { mutableStateOf(false) }
            var showTools by remember { mutableStateOf(false) }
            var toolSheet by remember { mutableStateOf(false) }
            var destination by remember { mutableStateOf(DesktopDestination.Chats) }
            var pendingLocateMessageId by remember { mutableStateOf<String?>(null) }
            val pageStates = rememberSaveableStateHolder()
            val notebookCache = remember(vm.store.directory) { PhoneNotebookCache() }
            val keepsCache = remember(vm.store.directory) { PhoneKeepsCache() }
            val chatScrolls = remember { mutableMapOf<String, LazyListState>() }
            val chat = vm.selected
            var detailSheet by remember(chat.id) { mutableStateOf(false) }
            var highlighted by remember(chat.id) { mutableStateOf<String?>(null) }
            var selectionMode by remember(chat.id) { mutableStateOf(false) }
            var selectedMessageIds by remember(chat.id) { mutableStateOf(emptySet<String>()) }
            val scroll = remember(chat.id) { chatScrolls.getOrPut(chat.id) { LazyListState(chat.messages.lastIndex.coerceAtLeast(0)) } }
            val nearEnd by remember(scroll) { derivedStateOf { !scroll.canScrollForward } }
            val searchFocusRequester = remember { FocusRequester() }

            LaunchedEffect(chat.id, chat.messages.size, chat.messages.lastOrNull()?.text?.length, chat.messages.lastOrNull()?.reasoning?.length) {
                if (destination == DesktopDestination.Chats && nearEnd && chat.messages.isNotEmpty() && pendingLocateMessageId == null) {
                    scroll.scrollToItem(chat.messages.lastIndex)
                }
            }

            LaunchedEffect(chat.id, pendingLocateMessageId, destination) {
                val targetId = pendingLocateMessageId ?: return@LaunchedEffect
                if (destination != DesktopDestination.Chats) return@LaunchedEffect
                val index = chat.messages.indexOfFirst { it.id == targetId }
                pendingLocateMessageId = null
                if (index >= 0) {
                    scroll.scrollToItem(index)
                    highlighted = targetId
                }
            }

            val members = chat.memberIds.mapNotNull { id -> vm.data.companions.find { it.id == id } }
            val imageScope = rememberCoroutineScope()

            fun locate(messageId: String) {
                toolSheet = false
                imageScope.launch {
                    if (vm.selected.id != chat.id) return@launch
                    val index = vm.selected.messages.indexOfFirst { it.id == messageId }
                    if (index >= 0) {
                        scroll.scrollToItem(index)
                        highlighted = messageId
                    }
                }
            }
            LaunchedEffect(highlighted) {
                if (highlighted != null) {
                    delay(2400)
                    highlighted = null
                }
            }
            fun offerImage(offer: ImageOffer) {
                imageScope.launch { vm.attachOffer(offer, chat.id) }
            }
            fun pasteImage(showMissing: Boolean): Boolean {
                if (clipboard == null) return false
                return try {
                    val offer = clipboard()?.let(::readImageOffer)
                    if (offer == null) {
                        if (showMissing) vm.imageInputProblem("剪贴板里没有图片，可以先复制截图或 PNG/JPEG 文件。")
                        false
                    } else {
                        if (vm.busyThread != null || vm.mediaBusy || chat.readOnly) {
                            vm.imageInputProblem("请等当前操作完成后再粘贴图片。")
                        } else {
                            offerImage(offer)
                        }
                        true
                    }
                } catch (e: Exception) {
                    vm.imageInputProblem((e as? TextFailure)?.message ?: "剪贴板暂时无法读取，请稍后再试。")
                    true
                }
            }

            BoxWithConstraints(
                Modifier
                    .fillMaxSize()
                    .background(colors.workspaceBg),
            ) {
                val wide = maxWidth >= 1200.dp
                val compact = maxWidth < 980.dp
                fun navigate(target: DesktopDestination) {
                    detailSheet = false
                    toolSheet = false
                    destination = target
                }

                Row(
                    Modifier
                        .fillMaxSize()
                        .onPreviewKeyEvent { ev ->
                            if (ev.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                            val ready = vm.busyThread == null && !vm.mediaBusy
                            when {
                                ev.key == Key.Escape -> {
                                    when {
                                        commandPalette -> { commandPalette = false; true }
                                        detailSheet -> { detailSheet = false; true }
                                        toolSheet -> { toolSheet = false; true }
                                        showTools -> { showTools = false; true }
                                        else -> false
                                    }
                                }
                                ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && ev.key == Key.K -> {
                                    if (!vm.mediaBusy) commandPalette = true
                                    true
                                }
                                ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && ev.key == Key.F && destination == DesktopDestination.Chats -> {
                                    if (wide) {
                                        showTools = true
                                        imageScope.launch { delay(60); runCatching { searchFocusRequester.requestFocus() } }
                                    } else {
                                        toolSheet = true
                                    }
                                    true
                                }
                                ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && ev.key == Key.Comma && ready -> {
                                    detailSheet = false; toolSheet = false; destination = DesktopDestination.Settings; true
                                }
                                ev.isCtrlPressed && !ev.isAltPressed && !ev.isShiftPressed && ev.key == Key.N && ready -> {
                                    newTa = true; true
                                }
                                else -> false
                            }
                        },
                ) {
                    NavigationRail(
                        vm = vm,
                        modifier = Modifier.width(if (compact) 56.dp else 62.dp).fillMaxHeight(),
                        libraryName = libraryName,
                        chooseLibrary = chooseLibrary,
                        destination = destination,
                        navigate = ::navigate,
                        openProfile = { userProfileDialog = true },
                    )
                    HairlineVerticalDivider()

                    pageStates.SaveableStateProvider(destination.name) {
                        when (destination) {
                            DesktopDestination.Chats -> {
                                val sidebarWidth = if (compact) 194.dp else vm.uiPrefs.sidebarWidth.dp.coerceIn(196.dp, 360.dp)
                                Sidebar(
                                    vm = vm,
                                    modifier = Modifier.width(sidebarWidth).fillMaxHeight(),
                                    add = { newTa = true },
                                    group = { newGroup = true },
                                    openPalette = { commandPalette = true },
                                    libraryName = libraryName,
                                    chooseLibrary = chooseLibrary,
                                    openDetails = { c ->
                                        vm.select(c.id)
                                        detailSheet = true
                                    },
                                    renameGroup = { c -> renameTarget = c },
                                )
                                if (compact) {
                                    HairlineVerticalDivider()
                                } else {
                                    VerticalPaneSplitter(onDragDp = vm::adjustSidebarWidth)
                                }

                                Column(Modifier.weight(1f).fillMaxHeight().background(colors.workspaceBg)) {
                                    ChatHeader(
                                        title = vm.data.title(chat),
                                        members = members,
                                        group = chat.group,
                                        tools = wide && showTools,
                                        details = { detailSheet = true },
                                        configureModel = if (!chat.group && members.isNotEmpty() && vm.busyThread == null && !vm.mediaBusy) {
                                            { configure = members.first() }
                                        } else null,
                                        toggle = { if (wide) showTools = !showTools else toolSheet = true },
                                    )
                                    HairlineHorizontalDivider()

                                    ImageDropArea(
                                        vm.busyThread == null && !vm.mediaBusy && !chat.readOnly,
                                        ::offerImage,
                                        vm::imageInputProblem,
                                        Modifier.weight(1f).fillMaxWidth(),
                                    ) {
                                        Column(Modifier.fillMaxSize()) {
                                            val scope = rememberCoroutineScope()
                                            Box(Modifier.weight(1f).fillMaxWidth()) {
                                                if (chat.messages.isEmpty()) {
                                                    EmptyChat(members.firstOrNull()) { configure = members.firstOrNull() }
                                                } else {
                                                    LazyColumn(
                                                        state = scroll,
                                                        modifier = Modifier.fillMaxSize().testTag("聊天消息列表"),
                                                        contentPadding = PaddingValues(horizontal = 24.dp, vertical = 18.dp),
                                                        verticalArrangement = Arrangement.spacedBy(16.dp),
                                                        horizontalAlignment = Alignment.CenterHorizontally,
                                                    ) {
                                                        itemsIndexed(chat.messages, key = { _, m -> m.id }) { index, message ->
                                                            val prevAt = if (index > 0) chat.messages[index - 1].at else null
                                                            val showDateHeader = shouldShowDateHeader(prevAt, message.at)
                                                            Column(
                                                                Modifier
                                                                    .widthIn(max = 840.dp)
                                                                    .fillMaxWidth()
                                                                    .testTag("消息-${message.id}"),
                                                            ) {
                                                                if (showDateHeader) {
                                                                    DateDividerChip(message.at)
                                                                }
                                                                Box(
                                                                    Modifier
                                                                        .fillMaxWidth()
                                                                        .background(
                                                                            if (message.id == highlighted) colors.accentSoft else Color.Transparent,
                                                                            RoundedCornerShape(12.dp),
                                                                        )
                                                                        .padding(vertical = 2.dp),
                                                                ) {
                                                                    MessageRow(
                                                                        m = message,
                                                                        data = vm.data,
                                                                        chat = chat,
                                                                        selectionMode = selectionMode,
                                                                        selected = message.id in selectedMessageIds,
                                                                        onToggleSelect = {
                                                                            selectedMessageIds = if (message.id in selectedMessageIds) {
                                                                                selectedMessageIds - message.id
                                                                            } else {
                                                                                selectedMessageIds + message.id
                                                                            }
                                                                        },
                                                                        onEnterMultiSelect = {
                                                                            selectionMode = true
                                                                            selectedMessageIds = setOf(message.id)
                                                                        },
                                                                        onFavoriteSingle = {
                                                                            vm.favoriteMessages(chat.id, listOf(message.id))
                                                                        },
                                                                        retryable = message.mobileLetterId == null &&
                                                                            message.id == chat.messages.lastOrNull()?.id &&
                                                                            vm.busyThread == null &&
                                                                            !chat.readOnly,
                                                                        retry = { vm.retry(message.id) },
                                                                        delete = if (!chat.readOnly && vm.busyThread == null && !vm.mediaBusy) {
                                                                            { vm.deleteMessage(chat.id, message.id) }
                                                                        } else null,
                                                                        userAvatar = if (!chat.group) members.firstOrNull()?.userAvatar ?: vm.data.userAvatar else vm.data.userAvatar,
                                                                    )
                                                                }
                                                            }
                                                        }
                                                    }
                                                    ThinVerticalScrollbar(scroll)
                                                }

                                                if (chat.messages.isNotEmpty() && !nearEnd) {
                                                    Surface(
                                                        onClick = { scope.launch { scroll.animateScrollToItem(chat.messages.lastIndex) } },
                                                        modifier = Modifier.align(Alignment.BottomCenter).padding(12.dp).pointerHoverIcon(HandCursor),
                                                        shape = RoundedCornerShape(16.dp),
                                                        color = colors.cardBg,
                                                        border = BorderStroke(1.dp, colors.borderStrong),
                                                        shadowElevation = 2.dp,
                                                    ) {
                                                        Text(
                                                            "↓  最新消息",
                                                            fontSize = 12.sp,
                                                            color = colors.ink,
                                                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                                        )
                                                    }
                                                }
                                            }

                                            if (vm.notice.isNotEmpty()) {
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .background(colors.noticeBg)
                                                        .border(1.dp, colors.noticeBorder)
                                                        .padding(horizontal = 20.dp, vertical = 8.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    Text(vm.notice, Modifier.weight(1f), color = colors.noticeInk, fontSize = 12.sp)
                                                    TextButton(vm::clearNotice, contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)) {
                                                        Text("知道了", fontSize = 12.sp)
                                                    }
                                                }
                                            }

                                            if (vm.busyThread != null) {
                                                Row(
                                                    Modifier
                                                        .widthIn(max = 840.dp)
                                                        .fillMaxWidth()
                                                        .align(Alignment.CenterHorizontally)
                                                        .padding(horizontal = 24.dp, vertical = 6.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                ) {
                                                    CircularProgressIndicator(Modifier.size(12.dp), strokeWidth = 1.6.dp, color = colors.accent)
                                                    Spacer(Modifier.width(8.dp))
                                                    Text(
                                                        if (vm.busyThread == chat.id) "${vm.activeTa ?: "TA"} 正在回复…" else "另一段对话正在回复…",
                                                        color = colors.muted,
                                                        fontSize = 12.sp,
                                                    )
                                                }
                                            }

                                            if (selectionMode) {
                                                Row(
                                                    Modifier
                                                        .fillMaxWidth()
                                                        .background(colors.sidebarBg)
                                                        .border(1.dp, colors.border)
                                                        .padding(horizontal = 24.dp, vertical = 12.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                                                ) {
                                                    Text(
                                                        "已选择 ${selectedMessageIds.size} 条消息",
                                                        fontSize = 13.sp,
                                                        fontWeight = FontWeight.Medium,
                                                        color = colors.ink,
                                                        modifier = Modifier.weight(1f),
                                                    )
                                                    Button(
                                                        onClick = {
                                                            vm.favoriteMessages(chat.id, selectedMessageIds.toList())
                                                            selectionMode = false
                                                            selectedMessageIds = emptySet()
                                                        },
                                                        enabled = selectedMessageIds.isNotEmpty(),
                                                        shape = RoundedCornerShape(8.dp),
                                                        modifier = Modifier.semantics { contentDescription = "合并收藏所选消息" },
                                                    ) {
                                                        Text("合并收藏 (${selectedMessageIds.size})", fontSize = 12.sp)
                                                    }
                                                    if (!chat.readOnly && vm.busyThread == null && !vm.mediaBusy) {
                                                        OutlinedButton(
                                                            onClick = {
                                                                selectedMessageIds.forEach { mid -> vm.deleteMessage(chat.id, mid) }
                                                                selectionMode = false
                                                                selectedMessageIds = emptySet()
                                                            },
                                                            enabled = selectedMessageIds.isNotEmpty(),
                                                            shape = RoundedCornerShape(8.dp),
                                                        ) {
                                                            Text("删除所选", fontSize = 12.sp, color = colors.error)
                                                        }
                                                    }
                                                    TextButton(
                                                        onClick = { selectionMode = false; selectedMessageIds = emptySet() },
                                                        shape = RoundedCornerShape(8.dp),
                                                    ) {
                                                        Text("完成", fontSize = 12.sp)
                                                    }
                                                }
                                            } else if (chat.readOnly) {
                                                Box(
                                                    Modifier.fillMaxWidth().background(colors.sidebarBg).padding(vertical = 14.dp, horizontal = 24.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    Text("只读历史 · 已离开的成员不会重新加入", color = colors.muted, fontSize = 12.sp)
                                                }
                                            } else {
                                                Box(
                                                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
                                                    contentAlignment = Alignment.Center,
                                                ) {
                                                    key(chat.id) {
                                                        Composer(
                                                            vm = vm,
                                                            groupMembers = if (chat.group) members else emptyList(),
                                                            text = chat.draft,
                                                            change = vm::draft,
                                                            busy = vm.busyThread != null,
                                                            send = vm::send,
                                                            stop = vm::stop,
                                                            images = chat.draftImages,
                                                            adding = vm.mediaBusy,
                                                            attach = {
                                                                if (chooseImages != null) scope.launch {
                                                                    try {
                                                                        vm.attachImages(chooseImages())
                                                                    } catch (e: CancellationException) {
                                                                        throw e
                                                                    } catch (_: Exception) {
                                                                        vm.imagePickerFailed()
                                                                    }
                                                                }
                                                            },
                                                            remove = vm::removeDraftImage,
                                                            visionNames = members.filter { it.endpoint.supportsImages }.joinToString("、") { it.name },
                                                            paste = { pasteImage(it) },
                                                            canPaste = clipboard != null,
                                                            modifier = Modifier.widthIn(max = 840.dp).fillMaxWidth(),
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }

                                if (wide && showTools) {
                                    HairlineVerticalDivider()
                                    Column(Modifier.width(300.dp).fillMaxHeight().background(colors.inspectorBg)) {
                                        ConversationTools(vm.data, chat, Modifier.fillMaxSize(), ::locate, searchFocusRequester)
                                    }
                                }
                            }
                            DesktopDestination.Settings -> {
                                DesktopSettingsPage(
                                    vm = vm,
                                    libraryName = libraryName,
                                    receivePhone = receivePhone,
                                    importBackup = importBackup,
                                    desktopBackup = desktopBackup,
                                    openProfile = { userProfileDialog = true },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                ) {
                                    navigate(DesktopDestination.Chats)
                                }
                            }
                            DesktopDestination.Letters, DesktopDestination.Favorites -> {
                                PhoneKeepsPage(
                                    vm = vm,
                                    libraryName = libraryName,
                                    favorites = destination == DesktopDestination.Favorites,
                                    cache = keepsCache,
                                    onJumpMessage = { targetChatId, messageId ->
                                        destination = DesktopDestination.Chats
                                        vm.select(targetChatId)
                                        pendingLocateMessageId = messageId
                                    },
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                ) { navigate(DesktopDestination.Chats) }
                            }
                            DesktopDestination.Diary, DesktopDestination.Todos -> {
                                PhoneNotebookPage(
                                    vm = vm,
                                    libraryName = libraryName,
                                    todos = destination == DesktopDestination.Todos,
                                    cache = notebookCache,
                                    chooseImages = chooseImages,
                                    modifier = Modifier.weight(1f).fillMaxHeight(),
                                ) { navigate(DesktopDestination.Chats) }
                            }
                        }
                    }
                }

                if (!wide && toolSheet) {
                    Dialog(onDismissRequest = { toolSheet = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Surface(
                            Modifier
                                .width((maxWidth - 64.dp).coerceIn(320.dp, 400.dp))
                                .height((maxHeight - 64.dp).coerceIn(360.dp, 700.dp)),
                            shape = RoundedCornerShape(14.dp),
                            color = colors.workspaceBg,
                            border = BorderStroke(1.dp, colors.border),
                            shadowElevation = 12.dp,
                        ) {
                            Column {
                                Row(
                                    Modifier.fillMaxWidth().height(48.dp).padding(start = 18.dp, end = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("当前对话", Modifier.weight(1f), color = colors.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                                    TextButton({ toolSheet = false }) { Text("关闭常用", fontSize = 12.sp) }
                                }
                                HairlineHorizontalDivider()
                                ConversationTools(vm.data, chat, Modifier.weight(1f).fillMaxWidth(), ::locate)
                            }
                        }
                    }
                }

                if (detailSheet) {
                    Dialog(onDismissRequest = { detailSheet = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
                        Surface(
                            Modifier
                                .width((maxWidth - 64.dp).coerceIn(340.dp, 540.dp))
                                .height((maxHeight - 64.dp).coerceIn(360.dp, 720.dp)),
                            shape = RoundedCornerShape(14.dp),
                            color = colors.workspaceBg,
                            border = BorderStroke(1.dp, colors.border),
                            shadowElevation = 12.dp,
                        ) {
                            Column {
                                Row(
                                    Modifier.fillMaxWidth().height(50.dp).padding(start = 20.dp, end = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text("对话资料", Modifier.weight(1f), color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                                    TextButton({ detailSheet = false }) { Text("关闭资料", fontSize = 12.sp) }
                                }
                                HairlineHorizontalDivider()
                                Details(
                                    vm = vm,
                                    members = members,
                                    chooseSingleImage = chooseSingleImage,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    configure = { configure = it },
                                    requestDeleteTa = if (vm.data.companions.size > 1 && !chat.group) {
                                        { deleteTaTarget = it }
                                    } else null,
                                )
                            }
                        }
                    }
                }
            }

            if (commandPalette) {
                CommandPaletteDialog(
                    vm = vm,
                    onDismiss = { commandPalette = false },
                    onJumpConversation = { targetChatId ->
                        detailSheet = false; toolSheet = false
                        destination = DesktopDestination.Chats
                        vm.select(targetChatId)
                    },
                    onJumpMessage = { targetChatId, messageId ->
                        detailSheet = false; toolSheet = false
                        destination = DesktopDestination.Chats
                        vm.select(targetChatId)
                        pendingLocateMessageId = messageId
                    },
                    onNewTa = { newTa = true },
                    onNewGroup = { newGroup = true },
                    onOpenSettings = { detailSheet = false; toolSheet = false; destination = DesktopDestination.Settings },
                    onOpenProfile = { userProfileDialog = true },
                )
            }

            if (userProfileDialog) {
                UserProfileDialog(vm, chooseSingleImage) { userProfileDialog = false }
            }

            if (newTa) {
                NameDialog("认识一位 TA", "TA 的名字", "", { newTa = false }) { name ->
                    configure = vm.addCompanion(name)
                    newTa = false
                }
            }
            renameTarget?.let { targetGroup ->
                NameDialog("重命名群聊", "群名", targetGroup.title, { renameTarget = null }) { name ->
                    vm.select(targetGroup.id)
                    vm.renameGroup(name)
                    renameTarget = null
                }
            }
            deleteTaTarget?.let { targetTa ->
                AlertDialog(
                    onDismissRequest = { deleteTaTarget = null },
                    shape = RoundedCornerShape(14.dp),
                    containerColor = colors.workspaceBg,
                    title = { Text("删除角色「${targetTa.name}」？", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
                    text = {
                        Text(
                            "这会移除与 ${targetTa.name} 的私聊记录；群聊中的历史发言会保留署名。操作不可撤销，建议先导出电脑备份。",
                            fontSize = 13.sp,
                            lineHeight = 20.sp,
                            color = colors.muted,
                        )
                    },
                    confirmButton = {
                        Button(
                            onClick = {
                                val targetId = targetTa.id
                                deleteTaTarget = null
                                detailSheet = false
                                vm.deleteCompanion(targetId)
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = colors.error, contentColor = Color.White),
                            shape = RoundedCornerShape(8.dp),
                        ) { Text("确认删除") }
                    },
                    dismissButton = {
                        TextButton({ deleteTaTarget = null }, shape = RoundedCornerShape(8.dp)) { Text("取消") }
                    },
                )
            }
            if (newGroup) {
                GroupDialog(vm.data.companions, { newGroup = false }) { name, ids ->
                    if (vm.createGroup(name, ids)) newGroup = false
                }
            }
            configure?.let { ta ->
                val freshTa = vm.data.companions.find { it.id == ta.id } ?: ta
                ModelDialog(
                    vm = vm,
                    ta = freshTa,
                    hasKey = vm.hasKey(freshTa),
                    chooseSingleImage = chooseSingleImage,
                    dismiss = { configure = null },
                ) { updated, key, remove ->
                    if (vm.configure(updated, key, remove)) configure = null
                }
            }
        }
    }
}

private fun shouldShowDateHeader(previousMillis: Long?, currentMillis: Long): Boolean {
    if (previousMillis == null) return true
    val zone = ZoneId.systemDefault()
    val prevDay = Instant.ofEpochMilli(previousMillis).atZone(zone).toLocalDate()
    val currDay = Instant.ofEpochMilli(currentMillis).atZone(zone).toLocalDate()
    return prevDay != currDay
}

@Composable
private fun DateDividerChip(millis: Long) {
    val colors = LocalCleosColors.current
    val zone = ZoneId.systemDefault()
    val date = Instant.ofEpochMilli(millis).atZone(zone).toLocalDate()
    val today = LocalDate.now(zone)
    val label = when (date) {
        today -> "今天"
        today.minusDays(1) -> "昨天"
        else -> if (date.year == today.year) {
            DateTimeFormatter.ofPattern("M月d日").format(date)
        } else {
            DateTimeFormatter.ofPattern("yyyy年M月d日").format(date)
        }
    }
    Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
        Text(
            label,
            fontSize = 11.sp,
            color = colors.subtle,
            modifier = Modifier
                .clip(RoundedCornerShape(10.dp))
                .background(colors.cardBg)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        )
    }
}

private fun formatShortTimestamp(millis: Long): String {
    val zone = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(millis).atZone(zone)
    val today = LocalDate.now(zone)
    return if (dt.toLocalDate() == today) {
        DateTimeFormatter.ofPattern("HH:mm").format(dt)
    } else {
        DateTimeFormatter.ofPattern("MM-dd").format(dt)
    }
}

@Composable
private fun Avatar(ta: DesktopTa?, size: Int = 38, group: Boolean = false, file: String? = ta?.avatar, fallback: String = "我") {
    val colors = LocalCleosColors.current
    val image = if (!group) rememberMedia(LocalMediaRoot.current, file) else null
    val toneColor = colors.avatarTones[(ta?.tone ?: 0).mod(colors.avatarTones.size)]
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(toneColor)
            .border(1.dp, colors.border, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (image != null) {
            Image(image, "头像", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Text(
                if (group) "✦" else ta?.name?.take(1) ?: fallback.take(1),
                color = colors.accent,
                fontSize = (size * 0.38f).sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun NavigationRail(
    vm: DesktopController,
    modifier: Modifier,
    libraryName: String,
    chooseLibrary: (() -> Unit)?,
    destination: DesktopDestination,
    navigate: (DesktopDestination) -> Unit,
    openProfile: () -> Unit,
) {
    val colors = LocalCleosColors.current
    var personalMenu by remember { mutableStateOf(false) }
    val ready = vm.busyThread == null && !vm.mediaBusy

    Column(
        modifier.background(colors.railBg).padding(horizontal = 6.dp, vertical = 10.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(
            Modifier
                .padding(bottom = 8.dp, top = 2.dp)
                .size(32.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accent),
            contentAlignment = Alignment.Center,
        ) {
            Text("C", color = colors.onAccent, fontSize = 17.sp, fontWeight = FontWeight.Bold)
        }

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            listOf(
                DesktopDestination.Chats,
                DesktopDestination.Diary,
                DesktopDestination.Todos,
                DesktopDestination.Letters,
                DesktopDestination.Favorites,
            ).forEach { target ->
                NavigationButton(
                    target = target,
                    selected = destination == target,
                    enabled = ready || target == DesktopDestination.Chats,
                ) { navigate(target) }
            }
        }

        val toggleInteraction = remember { MutableInteractionSource() }
        val toggleHovered by toggleInteraction.collectIsHoveredAsState()
        Box(
            Modifier
                .size(36.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(if (toggleHovered) colors.hoverBg else Color.Transparent)
                .hoverable(toggleInteraction)
                .pointerHoverIcon(HandCursor)
                .clickable {
                    vm.setThemeMode(if (colors.isDark) DesktopThemeMode.Light else DesktopThemeMode.Dark)
                }
                .semantics { contentDescription = "切换深浅主题" },
            contentAlignment = Alignment.Center,
        ) {
            ThemeGlyph(isDark = colors.isDark, color = colors.muted, sizeDp = 17.dp)
        }

        NavigationButton(
            target = DesktopDestination.Settings,
            selected = destination == DesktopDestination.Settings,
            enabled = ready,
        ) { navigate(DesktopDestination.Settings) }

        Box {
            val meInteraction = remember { MutableInteractionSource() }
            val meHovered by meInteraction.collectIsHoveredAsState()
            Column(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(if (meHovered && ready) colors.hoverBg else Color.Transparent)
                    .hoverable(meInteraction)
                    .then(if (ready) Modifier.pointerHoverIcon(HandCursor) else Modifier)
                    .clickable(enabled = ready, onClickLabel = "打开个人菜单") { personalMenu = true }
                    .semantics(mergeDescendants = true) { contentDescription = "个人菜单" }
                    .padding(vertical = 6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Avatar(null, 26, file = vm.data.userAvatar, fallback = vm.data.userName)
                Text("我", fontSize = 10.sp, color = colors.muted)
            }
            DropdownMenu(
                expanded = personalMenu,
                onDismissRequest = { personalMenu = false },
                modifier = Modifier.width(230.dp),
                shape = RoundedCornerShape(10.dp),
                containerColor = colors.workspaceBg,
            ) {
                Column(Modifier.padding(horizontal = 14.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(vm.data.userName.ifBlank { "我" }, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                    Text(libraryName, fontSize = 11.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                HorizontalDivider(color = colors.border)
                DropdownMenuItem(
                    text = { Text("个人资料", fontSize = 13.sp) },
                    onClick = { personalMenu = false; openProfile() },
                    modifier = Modifier.semantics { contentDescription = "个人资料菜单" },
                )
                DropdownMenuItem(
                    text = { Text("设置", fontSize = 13.sp) },
                    onClick = { personalMenu = false; navigate(DesktopDestination.Settings) },
                    modifier = Modifier.semantics { contentDescription = "个人菜单设置" },
                )
                if (chooseLibrary != null) {
                    DropdownMenuItem(
                        text = { Text("切换资料库", fontSize = 13.sp) },
                        onClick = { personalMenu = false; chooseLibrary() },
                        modifier = Modifier.semantics { contentDescription = "切换资料库" },
                    )
                }
            }
        }
    }
}

@Composable
private fun NavigationButton(
    target: DesktopDestination,
    selected: Boolean,
    enabled: Boolean,
    click: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val fg = when {
        !enabled -> colors.muted.copy(alpha = 0.38f)
        selected -> colors.accent
        hovered -> colors.ink
        else -> colors.muted
    }
    val bg = when {
        selected -> colors.selectedBg
        hovered && enabled -> colors.hoverBg
        else -> Color.Transparent
    }

    Box(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .hoverable(interaction)
            .then(if (enabled) Modifier.pointerHoverIcon(HandCursor) else Modifier)
            .selectable(selected, enabled = enabled, role = Role.Tab, onClick = click)
            .semantics(mergeDescendants = true) { contentDescription = "${target.label}导航" },
    ) {
        if (selected) {
            Box(
                Modifier
                    .align(Alignment.CenterStart)
                    .width(3.dp)
                    .height(20.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(colors.accent),
            )
        }
        Column(
            Modifier.fillMaxWidth().padding(vertical = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            NavigationGlyph(target, fg, sizeDp = 19.dp)
            Text(
                target.label,
                fontSize = 10.sp,
                color = fg,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
            )
        }
    }
}

@Composable
private fun Sidebar(
    vm: DesktopController,
    modifier: Modifier,
    add: () -> Unit,
    group: () -> Unit,
    openPalette: () -> Unit,
    libraryName: String,
    chooseLibrary: (() -> Unit)?,
    openDetails: (Conversation) -> Unit,
    renameGroup: (Conversation) -> Unit,
) {
    val colors = LocalCleosColors.current
    var search by rememberSaveable { mutableStateOf("") }
    var onlyGroups by rememberSaveable { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val ready = vm.busyThread == null && !vm.mediaBusy

    Column(modifier.background(colors.sidebarBg)) {
        Row(
            Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Column(Modifier.weight(1f)) {
                Text("Cleos", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                Text(
                    libraryName,
                    fontSize = 10.5.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (chooseLibrary != null && ready) {
                        Modifier.pointerHoverIcon(HandCursor).clickable { chooseLibrary() }
                    } else Modifier,
                )
            }
            Box(
                Modifier
                    .height(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(colors.workspaceBg)
                    .border(1.dp, colors.border, RoundedCornerShape(7.dp))
                    .then(if (!vm.mediaBusy) Modifier.pointerHoverIcon(HandCursor).clickable(onClick = openPalette) else Modifier)
                    .semantics { contentDescription = "全局快速跳转" }
                    .padding(horizontal = 7.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text("Ctrl+K", fontSize = 10.sp, fontFamily = FontFamily.Monospace, color = colors.muted)
            }
            Box(
                Modifier
                    .size(28.dp)
                    .clip(RoundedCornerShape(7.dp))
                    .background(colors.workspaceBg)
                    .border(1.dp, colors.border, RoundedCornerShape(7.dp))
                    .then(if (ready) Modifier.pointerHoverIcon(HandCursor).clickable(onClick = add) else Modifier)
                    .semantics { contentDescription = "添加 TA" },
                contentAlignment = Alignment.Center,
            ) {
                Text("＋", fontSize = 15.sp, color = if (ready) colors.ink else colors.subtle)
            }
        }
        HairlineHorizontalDivider()

        Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 10.dp, vertical = 10.dp)) {
            OutlinedTextField(
                value = search,
                onValueChange = { search = it },
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索对话" },
                placeholder = { Text("搜索 TA 或群聊", fontSize = 12.sp, color = colors.subtle) },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
                trailingIcon = if (search.isNotEmpty()) {
                    {
                        Text(
                            "×",
                            fontSize = 14.sp,
                            color = colors.muted,
                            modifier = Modifier.pointerHoverIcon(HandCursor).clickable { search = "" }.padding(4.dp),
                        )
                    }
                } else null,
            )

            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SegmentPill("全部", !onlyGroups) { onlyGroups = false }
                SegmentPill("群聊", onlyGroups) { onlyGroups = true }
            }

            val filtered = vm.data.conversations
                .sortedByDescending { it.pinned }
                .filter { (!onlyGroups || it.group) && vm.data.title(it).contains(search, ignoreCase = true) }

            Box(Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    items(filtered, key = { it.id }) { c ->
                        val selected = c.id == vm.selected.id
                        val ta = vm.data.companions.find { it.id == c.memberIds.firstOrNull() }
                        val interaction = remember { MutableInteractionSource() }
                        val hovered by interaction.collectIsHoveredAsState()
                        val rowBg = when {
                            selected -> colors.selectedBg
                            hovered -> colors.hoverBg
                            else -> Color.Transparent
                        }
                        val lastMsg = c.messages.lastOrNull()
                        val snippet = lastMsg?.let {
                            if (it.mobileLetterId != null) vm.data.letterFor(c, it)?.title?.ifBlank { "一封信" } ?: "手机信件"
                            else if (it.text.isBlank()) "回复未完成"
                            else it.text.replace('\n', ' ')
                        } ?: if (c.group) "${c.memberIds.size} 位 TA · 一起聊聊" else "从一句问候开始"

                        val contextItems = buildList {
                            if (ready) {
                                add(ContextMenuItem(if (c.pinned) "取消置顶" else "置顶对话") { vm.togglePinConversation(c.id) })
                            }
                            add(ContextMenuItem("查看对话资料") { openDetails(c) })
                            if (c.group && !c.readOnly && ready) {
                                add(ContextMenuItem("重命名群聊") { renameGroup(c) })
                            }
                            if (!c.readOnly && c.messages.isNotEmpty() && ready) {
                                add(ContextMenuItem("清空对话消息") { vm.clearConversation(c.id) })
                            }
                            if (vm.data.conversations.size > 1 && ready) {
                                add(ContextMenuItem("删除此会话") { vm.deleteConversation(c.id) })
                            }
                        }

                        ContextMenuArea(items = { contextItems }) {
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(rowBg)
                                    .hoverable(interaction)
                                    .pointerHoverIcon(HandCursor)
                                    .clickable { vm.select(c.id) }
                                    .padding(horizontal = 10.dp, vertical = 9.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Avatar(ta, 34, c.group)
                                Spacer(Modifier.width(10.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        Text(
                                            vm.data.title(c),
                                            color = colors.ink,
                                            fontSize = 13.5.sp,
                                            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (c.pinned) {
                                            Text(
                                                "置顶",
                                                color = colors.accent,
                                                fontSize = 9.5.sp,
                                                fontWeight = FontWeight.Medium,
                                                modifier = Modifier
                                                    .clip(RoundedCornerShape(4.dp))
                                                    .background(colors.accentSoft)
                                                    .padding(horizontal = 4.dp, vertical = 1.dp),
                                            )
                                        }
                                        if (lastMsg != null) {
                                            Text(
                                                formatShortTimestamp(lastMsg.at),
                                                color = colors.subtle,
                                                fontSize = 10.sp,
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(2.dp))
                                    Text(
                                        snippet,
                                        color = colors.muted,
                                        fontSize = 11.5.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                ThinVerticalScrollbar(listState)
            }

            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = group,
                modifier = Modifier.fillMaxWidth().pointerHoverIcon(HandCursor),
                enabled = vm.data.companions.size >= 2 && vm.busyThread == null,
                border = BorderStroke(1.dp, colors.border),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(vertical = 8.dp),
            ) {
                Text("＋  发起群聊", fontSize = 12.sp)
            }
        }
    }
}

@Composable
private fun ChatHeader(
    title: String,
    members: List<DesktopTa>,
    group: Boolean,
    tools: Boolean,
    details: () -> Unit,
    configureModel: (() -> Unit)?,
    toggle: () -> Unit,
) {
    val colors = LocalCleosColors.current
    Row(
        Modifier
            .fillMaxWidth()
            .height(52.dp)
            .background(colors.workspaceBg)
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val headerInteraction = remember { MutableInteractionSource() }
        val headerHovered by headerInteraction.collectIsHoveredAsState()
        Row(
            Modifier
                .weight(1f)
                .clip(RoundedCornerShape(8.dp))
                .background(if (headerHovered) colors.hoverBg else Color.Transparent)
                .hoverable(headerInteraction)
                .pointerHoverIcon(HandCursor)
                .clickable(onClickLabel = "查看对话资料", onClick = details)
                .semantics { contentDescription = "查看对话资料" }
                .padding(horizontal = 8.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Avatar(members.firstOrNull(), size = 32, group = group)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f, fill = false)) {
                Text(
                    title,
                    color = colors.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val subtitle = if (group) "${members.size} 位 TA · 轮流回复" else members.firstOrNull()?.endpoint?.model.orEmpty()
                if (subtitle.isNotBlank()) {
                    Text(subtitle, color = colors.muted, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        if (configureModel != null) {
            TextButton(
                onClick = configureModel,
                shape = RoundedCornerShape(7.dp),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                modifier = Modifier.pointerHoverIcon(HandCursor),
            ) {
                Text("模型设置", fontSize = 12.sp, color = colors.muted)
            }
            Spacer(Modifier.width(4.dp))
        }

        TextButton(
            onClick = toggle,
            shape = RoundedCornerShape(7.dp),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
            modifier = Modifier.pointerHoverIcon(HandCursor).semantics { contentDescription = "常用功能" },
        ) {
            Text(if (tools) "收起常用 ›" else "常用 ‹", fontSize = 12.sp)
        }
    }
}

@Composable
private fun EmptyChat(ta: DesktopTa?, configure: () -> Unit) {
    val colors = LocalCleosColors.current
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val short = maxHeight < 420.dp
        Column(
            Modifier
                .fillMaxSize()
                .padding(horizontal = if (short) 20.dp else 40.dp, vertical = if (short) 16.dp else 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            if (!short) {
                Avatar(ta, 60)
                Spacer(Modifier.height(18.dp))
            }
            Text(
                "在大一点的世界里，继续聊天。",
                color = colors.ink,
                fontSize = if (short) 16.sp else 19.sp,
                fontWeight = FontWeight.SemiBold,
            )
            Spacer(Modifier.height(8.dp))
            Text("配置好兼容接口与模型后，即可开始对话。", color = colors.muted, fontSize = 13.sp)
            Spacer(Modifier.height(if (short) 12.dp else 20.dp))
            Button(
                onClick = configure,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.pointerHoverIcon(HandCursor),
            ) {
                Text("配置 TA 的模型", fontSize = 13.sp)
            }
            Spacer(Modifier.height(10.dp))
            Text("从左下角个人菜单或设置中可导入手机备份", color = colors.subtle, fontSize = 11.5.sp)
        }
    }
}

@Composable
private fun MessageRow(
    m: Message,
    data: DesktopData,
    chat: Conversation,
    selectionMode: Boolean = false,
    selected: Boolean = false,
    onToggleSelect: (() -> Unit)? = null,
    onEnterMultiSelect: (() -> Unit)? = null,
    onFavoriteSingle: (() -> Unit)? = null,
    retryable: Boolean,
    retry: () -> Unit,
    delete: (() -> Unit)?,
    userAvatar: String?,
) {
    val colors = LocalCleosColors.current
    if (m.notice) {
        Box(Modifier.fillMaxWidth().padding(vertical = 6.dp), contentAlignment = Alignment.Center) {
            Text(m.text, color = colors.muted, fontSize = 11.5.sp)
        }
        return
    }
    val user = m.speakerId == Message.USER
    val ta = data.companions.find { it.id == m.speakerId }
    val clipboard = LocalClipboardManager.current
    var thought by rememberSaveable(m.id) { mutableStateOf(false) }

    val menuItems = buildList {
        if (m.text.isNotEmpty()) {
            add(ContextMenuItem("复制正文") { clipboard.setText(AnnotatedString(m.text)) })
        }
        if (onFavoriteSingle != null) {
            add(ContextMenuItem("收藏此条消息") { onFavoriteSingle() })
        }
        if (onEnterMultiSelect != null && !selectionMode) {
            add(ContextMenuItem("多选合并收藏 / 整理") { onEnterMultiSelect() })
        }
        if (retryable) {
            add(ContextMenuItem("重新生成回复") { retry() })
        }
        if (delete != null) {
            add(ContextMenuItem("删除此条消息") { delete() })
        }
    }

    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = if (user) Arrangement.End else Arrangement.Start,
        verticalAlignment = Alignment.Top,
    ) {
        if (selectionMode && onToggleSelect != null) {
            Checkbox(
                checked = selected,
                onCheckedChange = { onToggleSelect() },
                modifier = Modifier.padding(end = 8.dp, top = 4.dp).semantics { contentDescription = "勾选消息 ${m.id}" },
            )
            if (user) Spacer(Modifier.weight(1f))
        }
        if (!user) {
            Avatar(ta, 30, file = m.speakerAvatar ?: ta?.avatar, fallback = m.speakerName.ifBlank { "TA" })
            Spacer(Modifier.width(10.dp))
        }
        Column(
            Modifier.widthIn(max = 620.dp).fillMaxWidth(if (user) 0.86f else 0.92f),
            horizontalAlignment = if (user) Alignment.End else Alignment.Start,
        ) {
            Row(
                Modifier.padding(horizontal = 2.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    if (user) data.userName else m.speakerName.ifBlank { ta?.name ?: "TA" },
                    color = colors.muted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                )
                Text(
                    DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(m.at).atZone(ZoneId.systemDefault())),
                    color = colors.subtle,
                    fontSize = 10.sp,
                )
            }

            val letter = data.letterFor(chat, m)
            if (letter != null) {
                MobileLetterCard(letter)
            } else if (m.mobileLetterId != null) {
                Text("手机信件暂不可用", color = colors.muted, fontSize = 12.sp)
            } else {
                ContextMenuArea(items = { menuItems }) {
                    Column(
                        Modifier
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (user) colors.userBubble else colors.aiBubble)
                            .border(1.dp, if (user) colors.userBubbleBorder else colors.aiBubbleBorder, RoundedCornerShape(12.dp))
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                    ) {
                        if (m.reasoning.isNotEmpty()) {
                            Box(
                                Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .pointerHoverIcon(HandCursor)
                                    .clickable { thought = !thought }
                                    .padding(vertical = 2.dp),
                            ) {
                                Text(
                                    if (thought) "✦  收起思考  ⌃" else "✦  思考  ⌄",
                                    color = colors.muted,
                                    fontSize = 11.5.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                            if (thought) {
                                SelectionContainer {
                                    Text(
                                        m.reasoning,
                                        color = colors.muted,
                                        fontSize = 12.sp,
                                        lineHeight = 19.sp,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(top = 4.dp, bottom = 8.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(colors.workspaceBg.copy(alpha = 0.65f))
                                            .padding(10.dp),
                                    )
                                }
                            }
                        }
                        if (m.text.isNotEmpty()) {
                            ChatMarkdownText(m.text, color = colors.ink, fontSize = 14.sp, lineHeight = 22.sp)
                        } else if (m.status == "streaming") {
                            Text("···", color = colors.muted, fontSize = 18.sp)
                        }
                        m.attachments.forEach { attachment ->
                            Spacer(Modifier.height(8.dp))
                            AttachmentView(LocalMediaRoot.current, attachment)
                        }
                        if (m.error.isNotEmpty()) {
                            Text(m.error, color = colors.error, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
                            if (retryable) {
                                TextButton(retry, contentPadding = PaddingValues(0.dp)) {
                                    Text("再试一次", fontSize = 12.sp)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (user) {
            Spacer(Modifier.width(10.dp))
            Avatar(null, 30, file = userAvatar, fallback = data.userName)
        }
    }
}

@Composable
private fun Composer(
    vm: DesktopController,
    groupMembers: List<DesktopTa>,
    text: String,
    change: (String) -> Unit,
    busy: Boolean,
    send: () -> Unit,
    stop: () -> Unit,
    images: List<Attachment>,
    adding: Boolean,
    attach: () -> Unit,
    remove: (String) -> Unit,
    visionNames: String,
    paste: (Boolean) -> Boolean,
    canPaste: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = LocalCleosColors.current
    var input by remember { mutableStateOf(TextFieldValue(text, TextRange(text.length))) }
    val enterGate = remember { ComposerEnterGate() }
    val interaction = remember { MutableInteractionSource() }
    val focused by interaction.collectIsFocusedAsState()
    if (input.text != text) input = TextFieldValue(text, TextRange(text.length))

    Column(
        modifier
            .heightIn(max = 310.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(colors.inputBg)
            .border(1.dp, if (focused) colors.accent else colors.borderStrong, RoundedCornerShape(12.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // Group @ mention selector bar
        if (groupMembers.isNotEmpty()) {
            val activeMentions = vm.selectedMentions
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(bottom = 4.dp)
                    .horizontalScroll(rememberScrollState()),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text("点名：", fontSize = 11.sp, color = colors.subtle)
                SegmentPill(
                    label = "全部轮流",
                    selected = activeMentions.isEmpty(),
                    modifier = Modifier.semantics { contentDescription = "群聊全部轮流回复" },
                ) { vm.clearMentions() }
                groupMembers.forEach { member ->
                    val chosen = member.id in activeMentions
                    SegmentPill(
                        label = "@${member.name}",
                        selected = chosen,
                        modifier = Modifier.semantics { contentDescription = "点名 ${member.name}" },
                    ) { vm.toggleMention(member.id) }
                }
            }
        }

        // Compact scrollable draft attachments / voice strip
        if (vm.recorder.state.active || vm.selected.draftVoice != null || images.isNotEmpty()) {
            Column(
                Modifier
                    .weight(1f, fill = false)
                    .heightIn(max = 140.dp)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                VoiceDraftView(vm)
                if (images.isNotEmpty()) {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.padding(bottom = 4.dp),
                    ) {
                        items(images, key = { it.file }) { image ->
                            Row(
                                Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.cardBg)
                                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                    .padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                val bitmap = rememberMedia(LocalMediaRoot.current, image.file)
                                if (bitmap != null) {
                                    Image(
                                        bitmap,
                                        "待发送图片",
                                        Modifier.size(44.dp).clip(RoundedCornerShape(6.dp)),
                                        contentScale = ContentScale.Crop,
                                    )
                                }
                                TextButton(
                                    onClick = { remove(image.file) },
                                    enabled = !busy && !adding,
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                                ) {
                                    Text("移除图片", fontSize = 11.sp)
                                }
                            }
                        }
                    }
                    Text(
                        if (visionNames.isBlank()) "请先在模型设置中开启看图功能。"
                        else "图片将发送给：$visionNames",
                        fontSize = 10.5.sp,
                        color = colors.muted,
                        modifier = Modifier.padding(bottom = 4.dp),
                    )
                }
            }
        }

        OutlinedTextField(
            value = input,
            onValueChange = { input = it; change(it.text) },
            interactionSource = interaction,
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 52.dp, max = 132.dp)
                .semantics { contentDescription = "输入消息" }
                .onPreviewKeyEvent {
                    if (it.key == Key.V && it.isCtrlPressed && !it.isAltPressed && !it.isShiftPressed && it.type == KeyEventType.KeyDown) {
                        return@onPreviewKeyEvent paste(false)
                    }
                    if (it.key != Key.Enter && it.key != Key.NumPadEnter) return@onPreviewKeyEvent false
                    if (it.type == KeyEventType.KeyUp) {
                        enterGate.release()
                        return@onPreviewKeyEvent false
                    }
                    if (it.type != KeyEventType.KeyDown) return@onPreviewKeyEvent false
                    when (enterGate.press(input.composition != null, it.isShiftPressed, it.isAltPressed, it.isMetaPressed, busy || adding)) {
                        EnterAction.Pass -> false
                        EnterAction.Consume -> true
                        EnterAction.Send -> {
                            send()
                            true
                        }
                    }
                },
            placeholder = { Text("说点什么…", color = colors.subtle, fontSize = 13.5.sp) },
            textStyle = LocalTextStyle.current.copy(fontSize = 13.5.sp, lineHeight = 20.sp, color = colors.ink),
            maxLines = 5,
            colors = OutlinedTextFieldDefaults.colors(
                unfocusedBorderColor = Color.Transparent,
                focusedBorderColor = Color.Transparent,
                focusedContainerColor = Color.Transparent,
                unfocusedContainerColor = Color.Transparent,
            ),
        )

        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            ComposerToolPill(if (vm.addingImages) "添加中…" else "＋ 图片", enabled = !busy && !adding && images.size < 4, onClick = attach)
            if (canPaste) {
                ComposerToolPill("粘贴图片", enabled = !busy && !adding && images.size < 4) { paste(true) }
            }
            if (vm.selected.draftVoice == null && !vm.recorder.state.active) {
                ComposerToolPill("录音", enabled = !busy && !adding, onClick = vm::startRecording)
            }
            Spacer(Modifier.weight(1f))
            Text("Enter 发送  ·  Shift + Enter 换行", color = colors.subtle, fontSize = 10.5.sp)
            Spacer(Modifier.width(8.dp))
            Button(
                onClick = if (busy) stop else send,
                enabled = busy || (!adding && (text.isNotBlank() || images.isNotEmpty() || vm.selected.draftVoice != null)),
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 7.dp),
                modifier = Modifier.defaultMinSize(minHeight = 32.dp).pointerHoverIcon(HandCursor),
            ) {
                Text(if (busy) "■  停止" else "发送  ↑", fontSize = 12.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}

@Composable
private fun ComposerToolPill(label: String, enabled: Boolean, onClick: () -> Unit) {
    val colors = LocalCleosColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (hovered && enabled) colors.hoverBg else Color.Transparent)
            .hoverable(interaction)
            .then(if (enabled) Modifier.pointerHoverIcon(HandCursor).clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 8.dp, vertical = 5.dp),
    ) {
        Text(label, fontSize = 11.5.sp, color = if (enabled) colors.muted else colors.subtle.copy(alpha = 0.5f))
    }
}

@Composable
private fun Details(
    vm: DesktopController,
    members: List<DesktopTa>,
    chooseSingleImage: (suspend () -> Path?)?,
    modifier: Modifier,
    configure: (DesktopTa) -> Unit,
    requestDeleteTa: ((DesktopTa) -> Unit)? = null,
) {
    val colors = LocalCleosColors.current
    val scope = rememberCoroutineScope()
    var recordsTaId by remember { mutableStateOf<String?>(null) }
    var editingGroupRecords by remember { mutableStateOf(false) }
    var croppingTa by remember { mutableStateOf<Pair<DesktopTa, Path>?>(null) }
    val scroll = rememberScrollState()
    val ready = vm.busyThread == null && !vm.mediaBusy

    Box(modifier) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(20.dp)) {
            members.forEach { ta ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Avatar(ta, 44)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(ta.name, color = colors.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            if (vm.hasKey(ta)) "${ta.endpoint.model} · 已配置密钥" else "尚未配置 API Key",
                            color = colors.muted,
                            fontSize = 11.5.sp,
                        )
                    }
                    if (chooseSingleImage != null && ready) {
                        OutlinedButton(
                            onClick = {
                                scope.launch {
                                    val picked = runCatching { chooseSingleImage() }.getOrNull()
                                    if (picked != null) croppingTa = ta to picked
                                }
                            },
                            shape = RoundedCornerShape(7.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            modifier = Modifier.semantics { contentDescription = "更换 ${ta.name} 头像" },
                        ) {
                            Text("更换头像", fontSize = 11.5.sp)
                        }
                    }
                }
                if (ta.avatar != null && ready) {
                    TextButton(
                        onClick = { vm.updateCompanionAvatar(ta.id, null) },
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("恢复默认文字头像", fontSize = 11.sp, color = colors.muted)
                    }
                }
                Spacer(Modifier.height(10.dp))
                Text(
                    ta.persona.ifBlank { "还没有写下 TA 的设定，可以在角色配置中添加。" },
                    color = colors.muted,
                    fontSize = 12.5.sp,
                    lineHeight = 20.sp,
                    maxLines = 5,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(
                        onClick = { configure(ta) },
                        enabled = ready,
                        contentPadding = PaddingValues(0.dp),
                    ) {
                        Text("角色与模型设置  ↗", fontSize = 12.sp)
                    }
                    if (!vm.selected.group) {
                        val prefix = if (vm.data.importOrigin != null) "手机记忆" else "记忆"
                        TextButton(
                            onClick = { recordsTaId = ta.id },
                            contentPadding = PaddingValues(0.dp),
                            modifier = Modifier.semantics { contentDescription = "管理记忆与设定" },
                        ) {
                            Text("$prefix ${ta.memories.size} · 设定 ${ta.lore.size}", fontSize = 12.sp)
                        }
                    }
                    if (requestDeleteTa != null && ready) {
                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { requestDeleteTa(ta) },
                            contentPadding = PaddingValues(0.dp),
                        ) {
                            Text("删除角色", fontSize = 12.sp, color = colors.error)
                        }
                    }
                }
                Spacer(Modifier.height(14.dp))
                HairlineHorizontalDivider()
                Spacer(Modifier.height(16.dp))
            }

            if (vm.selected.group) {
                TextButton(
                    onClick = { editingGroupRecords = true },
                    contentPadding = PaddingValues(0.dp),
                    modifier = Modifier.semantics { contentDescription = "管理群内共同记录" },
                ) {
                    Text("群内共同记录 ${vm.selected.sharedNotes.size}", fontSize = 12.sp)
                }
                Spacer(Modifier.height(12.dp))
            }

            val ta = members.firstOrNull()
            if (ta != null) {
                var notes by remember(ta.id, ta.notes) { mutableStateOf(ta.notes) }
                Text("留给 ${ta.name} 的笔记", color = colors.ink, fontWeight = FontWeight.SemiBold, fontSize = 13.5.sp)
                Spacer(Modifier.height(4.dp))
                Text("保存后会在你们的聊天上下文中提供给 TA。", color = colors.muted, fontSize = 11.5.sp)
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp, max = 220.dp).semantics { contentDescription = "给 TA 的笔记" },
                    placeholder = { Text("写下想让 TA 记住的事…", fontSize = 12.5.sp) },
                    shape = RoundedCornerShape(8.dp),
                    maxLines = 8,
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp, lineHeight = 19.sp),
                )
                Spacer(Modifier.height(8.dp))
                Button(
                    onClick = { vm.notes(ta.id, notes) },
                    enabled = notes != ta.notes && vm.busyThread == null,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.align(Alignment.End),
                ) {
                    Text("保存笔记", fontSize = 12.sp)
                }
            }

            Spacer(Modifier.height(20.dp))
            vm.data.importOrigin?.let { origin ->
                Text("已从手机备份导入 · 原始备份完整保留", color = colors.subtle, fontSize = 11.sp)
                if (origin.missingMedia.isNotEmpty()) {
                    Text("${origin.missingMedia.size} 个附件在原备份中缺失", color = colors.subtle, fontSize = 11.sp)
                }
            }
        }
        ThinVerticalScrollbar(scroll)
    }

    croppingTa?.let { (targetTa, path) ->
        AvatarCropDialog(
            title = "裁剪 ${targetTa.name} 的头像",
            sourcePath = path,
            onDismiss = { croppingTa = null },
            onConfirmBytes = { bytes ->
                val stored = withContextSafeStore(vm.store.directory, bytes)
                if (stored != null) vm.updateCompanionAvatar(targetTa.id, stored)
                croppingTa = null
            },
        )
    }
    recordsTaId?.let { targetId ->
        val liveTa = vm.data.companions.find { it.id == targetId }
        if (liveTa != null) {
            CompanionRecordsDialog(
                title = if (vm.data.importOrigin != null) "手机保留的记录" else "${liveTa.name} · 记忆与世界书设定",
                memories = liveTa.memories,
                lore = liveTa.lore,
                readOnly = !ready,
                onSaveMemories = { vm.updateCompanionMemories(liveTa.id, it) },
                onSaveLore = { vm.updateCompanionLore(liveTa.id, it) },
                dismiss = { recordsTaId = null },
            )
        } else {
            recordsTaId = null
        }
    }
    if (editingGroupRecords) {
        val liveGroup = vm.selected
        CompanionRecordsDialog(
            title = "群内共同记录",
            memories = liveGroup.sharedNotes,
            lore = emptyList(),
            isGroupNotes = true,
            readOnly = liveGroup.readOnly || !ready,
            onSaveMemories = { vm.updateGroupSharedNotes(liveGroup.id, it) },
            dismiss = { editingGroupRecords = false },
        )
    }
}

@Composable
private fun ConversationTools(
    data: DesktopData,
    chat: Conversation,
    modifier: Modifier,
    locate: (String) -> Unit,
    focusRequester: FocusRequester? = null,
) {
    val colors = LocalCleosColors.current
    var query by rememberSaveable(chat.id) { mutableStateOf("") }
    var hits by remember(chat.id, query) { mutableStateOf(emptyList<ChatSearchHit>()) }
    var searching by remember(chat.id, query) { mutableStateOf(query.isNotBlank()) }
    val media = remember(chat.id, chat.messages) { recentConversationMedia(chat) }
    val listState = rememberLazyListState()

    LaunchedEffect(chat.id, query, chat.messages) {
        if (query.isNotBlank()) {
            searching = true
            delay(150)
            val context = currentCoroutineContext()
            hits = withContext(Dispatchers.Default) { searchConversation(chat, query, data = data) { context.ensureActive() } }
        }
        searching = false
    }

    Column(modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("常用", color = colors.ink, fontSize = 14.5.sp, fontWeight = FontWeight.SemiBold)
        OutlinedTextField(
            value = query,
            onValueChange = { query = it.take(200) },
            modifier = Modifier
                .fillMaxWidth()
                .then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier)
                .semantics { contentDescription = "搜索当前聊天记录" },
            placeholder = { Text("查找聊天记录…", fontSize = 12.sp) },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
            trailingIcon = if (query.isNotEmpty()) {
                {
                    TextButton({ query = "" }, contentPadding = PaddingValues(4.dp)) {
                        Text("清除", fontSize = 11.sp)
                    }
                }
            } else null,
        )

        Box(Modifier.weight(1f).fillMaxWidth()) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (query.isNotBlank()) {
                    item {
                        Text(
                            if (searching) "正在查找…" else "最近 ${hits.size} 条匹配 · 点击定位",
                            fontSize = 11.sp,
                            color = colors.muted,
                        )
                    }
                    if (!searching && hits.isEmpty()) {
                        item { Text("这段对话里没有找到。", fontSize = 12.sp, color = colors.muted) }
                    }
                    items(hits, key = { it.message.id }) { hit ->
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.workspaceBg)
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .pointerHoverIcon(HandCursor)
                                .clickable { locate(hit.message.id) }
                                .testTag("搜索结果-${hit.message.id}")
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(messageMeta(data, hit.message), fontSize = 10.5.sp, color = colors.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(hit.excerpt, fontSize = 12.sp, lineHeight = 18.sp, color = colors.ink, maxLines = 4, overflow = TextOverflow.Ellipsis)
                        }
                    }
                } else {
                    item { Text("最近附件", fontSize = 12.5.sp, color = colors.ink, fontWeight = FontWeight.Medium) }
                    item { Text("点击定位到原消息查看图片或播放录音。", fontSize = 11.sp, color = colors.muted) }
                    if (media.isEmpty()) {
                        item { Text("这段对话还没有图片或录音。", fontSize = 12.sp, color = colors.muted) }
                    }
                    items(media) { entry ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.workspaceBg)
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .pointerHoverIcon(HandCursor)
                                .clickable { locate(entry.message.id) }
                                .testTag("附件定位-${entry.message.id}-${entry.attachment.file}")
                                .padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            val bitmap = if (entry.attachment.kind == "image") rememberMedia(LocalMediaRoot.current, entry.attachment.file) else null
                            Box(
                                Modifier.size(42.dp).clip(RoundedCornerShape(6.dp)).background(colors.accentSoft),
                                contentAlignment = Alignment.Center,
                            ) {
                                if (bitmap != null) {
                                    Image(bitmap, "附件缩略图", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                                } else {
                                    Text(if (entry.attachment.kind == "audio") "音" else "图", fontSize = 13.sp, color = colors.accent)
                                }
                            }
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(if (entry.attachment.kind == "audio") "录音" else "图片", fontSize = 12.sp, color = colors.ink)
                                Text(messageMeta(data, entry.message), fontSize = 10.5.sp, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                            Text("›", color = colors.subtle)
                        }
                    }
                    if (media.size == 24) {
                        item { Text("最近 24 项 · 更早附件可在聊天中查看", fontSize = 10.5.sp, color = colors.subtle) }
                    }
                }
            }
            ThinVerticalScrollbar(listState)
        }

        OutlinedButton(
            onClick = { chat.messages.lastOrNull()?.let { locate(it.id) } },
            modifier = Modifier.fillMaxWidth(),
            enabled = chat.messages.isNotEmpty(),
            shape = RoundedCornerShape(8.dp),
            border = BorderStroke(1.dp, colors.border),
        ) {
            Text("↓  回到最新消息", fontSize = 12.sp)
        }
    }
}

private fun messageMeta(data: DesktopData, message: Message): String {
    val name = if (message.speakerId == Message.USER) data.userName else message.speakerName.ifBlank { data.companions.find { it.id == message.speakerId }?.name ?: "TA" }
    val date = DateTimeFormatter.ofPattern("MM-dd HH:mm").format(Instant.ofEpochMilli(message.at).atZone(ZoneId.systemDefault()))
    return "$name · $date"
}

@Composable
private fun NameDialog(title: String, label: String, initial: String = "", dismiss: () -> Unit, save: (String) -> Unit) {
    val colors = LocalCleosColors.current
    var name by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = dismiss,
        shape = RoundedCornerShape(14.dp),
        containerColor = colors.workspaceBg,
        title = { Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            OutlinedTextField(
                name,
                { name = it },
                label = { Text(label) },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button({ save(name) }, enabled = name.isNotBlank(), shape = RoundedCornerShape(8.dp)) { Text("确认") }
        },
        dismissButton = {
            TextButton(dismiss, shape = RoundedCornerShape(8.dp)) { Text("取消") }
        },
    )
}

@Composable
private fun GroupDialog(tas: List<DesktopTa>, dismiss: () -> Unit, save: (String, List<String>) -> Unit) {
    val colors = LocalCleosColors.current
    var name by remember { mutableStateOf("") }
    var ids by remember { mutableStateOf(emptyList<String>()) }
    AlertDialog(
        onDismissRequest = dismiss,
        shape = RoundedCornerShape(14.dp),
        containerColor = colors.workspaceBg,
        title = { Text("发起群聊", fontSize = 17.sp, fontWeight = FontWeight.SemiBold) },
        text = {
            Column(Modifier.width(360.dp)) {
                OutlinedTextField(
                    name,
                    { name = it },
                    label = { Text("群名") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "选择 2–4 位 TA，各自使用自己的设定和模型。",
                    color = colors.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(vertical = 12.dp),
                )
                Column(Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState())) {
                    tas.forEach { ta ->
                        Row(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .clickable { ids = if (ta.id in ids) ids - ta.id else if (ids.size < 4) ids + ta.id else ids }
                                .padding(vertical = 4.dp, horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(ta.id in ids, null)
                            Spacer(Modifier.width(6.dp))
                            Avatar(ta, 28)
                            Spacer(Modifier.width(10.dp))
                            Text(ta.name, fontSize = 13.5.sp)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button({ save(name, ids) }, enabled = ids.size in 2..4, shape = RoundedCornerShape(8.dp)) { Text("创建群聊") }
        },
        dismissButton = {
            TextButton(dismiss, shape = RoundedCornerShape(8.dp)) { Text("取消") }
        },
    )
}

@Composable
private fun ModelDialog(
    vm: DesktopController,
    ta: DesktopTa,
    hasKey: Boolean,
    chooseSingleImage: (suspend () -> Path?)?,
    dismiss: () -> Unit,
    save: (DesktopTa, String, Boolean) -> Unit,
) {
    val colors = LocalCleosColors.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(ta.name) }
    var persona by remember { mutableStateOf(ta.persona) }
    var avatarFile by remember { mutableStateOf(ta.avatar) }
    var cropPath by remember { mutableStateOf<Path?>(null) }
    var url by remember { mutableStateOf(ta.endpoint.baseUrl) }
    var model by remember { mutableStateOf(ta.endpoint.model) }
    var key by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf(false) }
    var http by remember { mutableStateOf(ta.endpoint.allowHttp) }
    var confirmHttp by remember { mutableStateOf(false) }
    var vision by remember { mutableStateOf(ta.endpoint.supportsImages) }
    var deepThinking by remember { mutableStateOf(ta.deepThinking) }
    var contextLimit by remember { mutableIntStateOf(ta.contextLimit) }

    // Live endpoint probe & model fetch states
    var testing by remember { mutableStateOf(false) }
    var probeStatus by remember { mutableStateOf("") }
    var probeOk by remember { mutableStateOf(false) }
    var loadingModels by remember { mutableStateOf(false) }
    var fetchedModels by remember { mutableStateOf<List<String>>(emptyList()) }
    var fetchedFromDocs by remember { mutableStateOf(false) }
    var modelSearch by remember { mutableStateOf("") }
    var savingPresetDialog by remember { mutableStateOf(false) }

    val matchedPreset = BuiltinProviderPresets.find { keyAddress(it.baseUrl) == keyAddress(url) }
    val currentEndpoint = Endpoint(url.trim(), model.trim(), http, vision)

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(590.dp).heightIn(max = 780.dp),
            shape = RoundedCornerShape(14.dp),
            color = colors.workspaceBg,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 14.dp,
        ) {
            Column(Modifier.padding(24.dp)) {
                Text("角色与模型", fontSize = 19.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                Text(
                    "配置角色资料、连接测试、拉取可用模型列表与对话偏好。",
                    color = colors.muted,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(top = 4.dp, bottom = 14.dp),
                )

                Column(
                    Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // Avatar + Name row
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Box(
                            Modifier
                                .then(
                                    if (chooseSingleImage != null) {
                                        Modifier.pointerHoverIcon(HandCursor).clickable {
                                            scope.launch {
                                                val picked = runCatching { chooseSingleImage() }.getOrNull()
                                                if (picked != null) cropPath = picked
                                            }
                                        }
                                    } else Modifier,
                                )
                                .semantics { contentDescription = "角色头像预览" },
                        ) {
                            Avatar(ta.copy(name = name, avatar = avatarFile), size = 48, file = avatarFile)
                        }
                        OutlinedTextField(
                            name,
                            { name = it },
                            label = { Text("TA 的名字") },
                            singleLine = true,
                            shape = RoundedCornerShape(8.dp),
                            modifier = Modifier.weight(1f),
                        )
                    }

                    OutlinedTextField(
                        persona,
                        { persona = it },
                        label = { Text("角色设定") },
                        minLines = 2,
                        maxLines = 4,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Saved user presets if any
                    if (vm.data.savedEndpoints.isNotEmpty()) {
                        Text("我的常用方案", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = colors.muted)
                        Row(
                            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            vm.data.savedEndpoints.forEach { saved ->
                                val active = keyAddress(saved.endpoint.baseUrl) == keyAddress(url) && saved.endpoint.model == model.trim()
                                Row(
                                    Modifier
                                        .clip(RoundedCornerShape(7.dp))
                                        .background(if (active) colors.selectedBg else colors.cardBg)
                                        .border(1.dp, if (active) colors.accent.copy(alpha = 0.45f) else colors.border, RoundedCornerShape(7.dp))
                                        .padding(start = 10.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    Text(
                                        saved.label,
                                        fontSize = 11.5.sp,
                                        color = if (active) colors.accent else colors.ink,
                                        modifier = Modifier.pointerHoverIcon(HandCursor).clickable {
                                            url = saved.endpoint.baseUrl
                                            model = saved.endpoint.model
                                            vision = saved.endpoint.supportsImages
                                            http = saved.endpoint.allowHttp
                                            probeStatus = ""
                                        },
                                    )
                                    Text(
                                        "×",
                                        fontSize = 12.sp,
                                        color = colors.subtle,
                                        modifier = Modifier.pointerHoverIcon(HandCursor).clickable { vm.deleteEndpointPreset(saved.id) },
                                    )
                                }
                            }
                        }
                    }

                    // Builtin provider presets
                    Text("常用服务商快捷填入", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = colors.muted)
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        BuiltinProviderPresets.forEach { preset ->
                            val selected = matchedPreset?.name == preset.name
                            SegmentPill(preset.name, selected) {
                                url = preset.baseUrl
                                model = preset.models.first()
                                vision = preset.supportsVisionByDefault
                                if (!preset.allowHttpByDefault) http = false
                                fetchedModels = emptyList()
                                probeStatus = ""
                            }
                        }
                    }

                    OutlinedTextField(
                        url,
                        { url = it; vision = false; probeStatus = ""; fetchedModels = emptyList() },
                        label = { Text("接口地址") },
                        placeholder = { Text("https://…/v1") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        model,
                        { model = it; vision = false; probeStatus = "" },
                        label = { Text("模型名") },
                        singleLine = true,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    if (matchedPreset != null && matchedPreset.models.size > 1 && fetchedModels.isEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("推荐模型：", fontSize = 11.sp, color = colors.subtle)
                            matchedPreset.models.forEach { candidate ->
                                SegmentPill(candidate, model.trim() == candidate) { model = candidate }
                            }
                        }
                    }

                    OutlinedTextField(
                        key,
                        { key = it; remove = false; probeStatus = "" },
                        label = { Text(if (hasKey) "API Key（留空保留已存 Key）" else "API Key") },
                        singleLine = true,
                        visualTransformation = PasswordVisualTransformation(),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    )

                    // Connection test + Fetch models + Save preset toolbar
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                testing = true; probeStatus = ""
                                scope.launch {
                                    try {
                                        val ms = vm.probeEndpoint(currentEndpoint, key)
                                        probeOk = true
                                        probeStatus = "✓ 连接可用 · $ms ms"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        probeOk = false
                                        probeStatus = (e as? TextFailure)?.message ?: "连接测试未通过，请检查地址、模型或 Key。"
                                    } finally {
                                        testing = false
                                    }
                                }
                            },
                            enabled = !testing && !loadingModels && url.isNotBlank() && model.isNotBlank(),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.semantics { contentDescription = "测试模型连接" },
                        ) {
                            Text(if (testing) "测试中…" else "测试连接", fontSize = 12.sp)
                        }

                        OutlinedButton(
                            onClick = {
                                loadingModels = true; probeStatus = ""
                                scope.launch {
                                    try {
                                        val result = vm.listEndpointModels(currentEndpoint, key)
                                        fetchedModels = result.models
                                        fetchedFromDocs = result.fromDocsFallback
                                        modelSearch = ""
                                        probeOk = true
                                        probeStatus = if (result.fromDocsFallback) "智谱接口不直接列模型，已提供文档常用模型" else "✓ 已获取 ${result.models.size} 个可用模型"
                                    } catch (e: CancellationException) {
                                        throw e
                                    } catch (e: Exception) {
                                        probeOk = false
                                        probeStatus = (e as? TextFailure)?.message ?: "未能拉取模型列表，可直接手动填写模型名。"
                                    } finally {
                                        loadingModels = false
                                    }
                                }
                            },
                            enabled = !testing && !loadingModels && url.isNotBlank(),
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                            modifier = Modifier.semantics { contentDescription = "拉取模型列表" },
                        ) {
                            Text(if (loadingModels) "拉取中…" else "拉取模型列表", fontSize = 12.sp)
                        }

                        Spacer(Modifier.weight(1f))
                        TextButton(
                            onClick = { savingPresetDialog = true },
                            enabled = url.isNotBlank() && model.isNotBlank(),
                            shape = RoundedCornerShape(8.dp),
                        ) {
                            Text("存为常用方案", fontSize = 12.sp)
                        }
                    }

                    if (probeStatus.isNotBlank()) {
                        Text(
                            probeStatus,
                            fontSize = 11.5.sp,
                            color = if (probeOk) colors.accent else colors.error,
                        )
                    }

                    // Searchable fetched models picker
                    if (fetchedModels.isNotEmpty()) {
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.cardBg)
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (fetchedModels.size > 6) {
                                OutlinedTextField(
                                    value = modelSearch,
                                    onValueChange = { modelSearch = it },
                                    placeholder = { Text("筛选模型名称…", fontSize = 11.5.sp) },
                                    singleLine = true,
                                    shape = RoundedCornerShape(6.dp),
                                    textStyle = LocalTextStyle.current.copy(fontSize = 12.sp),
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                            val visibleModels = fetchedModels.filter { modelSearch.isBlank() || it.contains(modelSearch, ignoreCase = true) }.take(30)
                            Row(
                                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                visibleModels.forEach { candidate ->
                                    SegmentPill(candidate, model.trim() == candidate) { model = candidate }
                                }
                            }
                        }
                    }

                    Text(
                        "Key 由 Windows DPAPI 加密保存在本机，同一接口地址共用；输入框不会回显已有 Key。",
                        color = colors.muted,
                        fontSize = 11.sp,
                        lineHeight = 17.sp,
                    )

                    HairlineHorizontalDivider()

                    // Conversation & model capabilities
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.weight(1f)) {
                            Text("开启深度思考", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                            Text("向支持思考控制的模型请求先思考再回答（不支持的接口会自动降级）", fontSize = 11.sp, color = colors.muted)
                        }
                        Switch(deepThinking, { deepThinking = it }, modifier = Modifier.semantics { contentDescription = "开启深度思考" })
                    }

                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween, modifier = Modifier.fillMaxWidth()) {
                        Text("上下文携带消息数", fontSize = 12.5.sp, fontWeight = FontWeight.Medium, color = colors.ink)
                        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                            listOf(20, 40, 60, 120).forEach { count ->
                                SegmentPill("${count}条", contextLimit == count) { contextLimit = count }
                            }
                        }
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(vision, { vision = it }, modifier = Modifier.semantics { contentDescription = "模型支持看图" })
                        Spacer(Modifier.width(10.dp))
                        Text("这个模型支持看图", fontSize = 12.5.sp, color = colors.ink)
                    }
                    Text(
                        "默认关闭；开启后最近聊天中的用户图片会随请求发送给此接口（最多 8 张）。",
                        fontSize = 11.sp,
                        color = colors.muted,
                    )
                    if (hasKey) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(remove, { remove = it })
                            Text("移除这个地址保存的 Key", fontSize = 12.sp, color = colors.ink)
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(http, { if (it) confirmHttp = true else http = false })
                        Spacer(Modifier.width(10.dp))
                        Text("允许这个接口使用 HTTP", fontSize = 12.5.sp, color = colors.ink)
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(dismiss, shape = RoundedCornerShape(8.dp)) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            save(
                                ta.copy(
                                    name = name.trim(),
                                    persona = persona,
                                    avatar = avatarFile,
                                    endpoint = Endpoint(url.trim(), model.trim(), http, vision),
                                    deepThinking = deepThinking,
                                    contextLimit = contextLimit,
                                ),
                                key,
                                remove,
                            )
                        },
                        enabled = name.isNotBlank() && url.isNotBlank() && model.isNotBlank(),
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("保存配置")
                    }
                }
            }
        }
    }

    if (savingPresetDialog) {
        NameDialog("保存为常用方案", "方案名称（如：主力 DeepSeek）", model.trim(), { savingPresetDialog = false }) { label ->
            if (key.isNotBlank()) vm.configure(ta, key, false)
            vm.saveEndpointPreset(label, currentEndpoint)
            savingPresetDialog = false
        }
    }

    cropPath?.let { path ->
        AvatarCropDialog(
            title = "裁剪角色头像",
            sourcePath = path,
            onDismiss = { cropPath = null },
            onConfirmBytes = { bytes ->
                val stored = withContextSafeStore(vm.store.directory, bytes)
                if (stored != null) avatarFile = stored
                cropPath = null
            },
        )
    }

    if (confirmHttp) {
        AlertDialog(
            onDismissRequest = { confirmHttp = false },
            shape = RoundedCornerShape(14.dp),
            containerColor = colors.workspaceBg,
            title = { Text("允许明文连接？") },
            text = { Text("HTTP 不加密，网络中的其他人可能看到聊天和 API Key。仅在你信任的本地服务或网络环境使用。") },
            confirmButton = { TextButton({ http = true; confirmHttp = false }) { Text("了解，允许") } },
            dismissButton = { TextButton({ confirmHttp = false }) { Text("取消") } },
        )
    }
}
