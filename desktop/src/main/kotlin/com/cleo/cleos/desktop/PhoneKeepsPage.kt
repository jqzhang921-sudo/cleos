package com.cleo.cleos.desktop

import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class PhoneKeepsCache {
    var value by mutableStateOf<PhoneKeeps?>(null)
    var loading by mutableStateOf(true)
    var failure by mutableStateOf("")
    var loaded = false
}

private sealed interface UnifiedFavoriteItem {
    val key: String
    val owner: KeptOwner
    val at: Long
    val title: String
    val note: String
    val partCount: Int
    fun matches(q: String): Boolean

    data class Desktop(val item: DesktopFavoriteItem) : UnifiedFavoriteItem {
        override val key = "desktop-${item.id}"
        override val owner = KeptOwner("desktop-${item.companionId.ifBlank { item.companionName }}", item.companionName)
        override val at = item.createdAt
        override val title = item.parts.firstOrNull()?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: "留下的对话"
        override val note = item.note
        override val partCount = item.parts.size
        override fun matches(q: String) = q.isBlank() || note.contains(q, true) || owner.name.contains(q, true) ||
            item.parts.any { it.text.contains(q, true) || it.speakerName.contains(q, true) }
    }

    data class Phone(val item: KeptFavorite) : UnifiedFavoriteItem {
        override val key = "phone-${item.id}"
        override val owner = item.owner
        override val at = item.at
        override val title = item.title
        override val note = item.note
        override val partCount = item.parts.size
        override fun matches(q: String) = item.matches(q)
    }
}

private sealed interface UnifiedLetterItem {
    val key: String
    val owner: KeptOwner
    val mine: Boolean
    val draft: Boolean
    val unread: Boolean
    val at: Long
    val title: String
    val text: String
    val isInstantPhone: Boolean
    fun matches(q: String): Boolean

    data class Desktop(val item: DesktopLetterItem) : UnifiedLetterItem {
        override val key = "desktop-${item.id}"
        override val owner = KeptOwner("desktop-${item.companionId}", item.companionName)
        override val mine = item.mine
        override val draft = item.draft
        override val unread = item.unread
        override val at = item.at
        override val title = item.title.ifBlank { item.text.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(80) ?: "一封信" }
        override val text = item.text
        override val isInstantPhone = false
        override fun matches(q: String) = q.isBlank() || title.contains(q, true) || text.contains(q, true) || owner.name.contains(q, true)
    }

    data class Phone(val item: KeptLetter) : UnifiedLetterItem {
        override val key = "phone-${item.id}"
        override val owner = item.owner
        override val mine = item.mine
        override val draft = item.draft
        override val unread = item.unread
        override val at = item.at
        override val title = item.title
        override val text = item.text
        override val isInstantPhone = item.instant != null
        override fun matches(q: String) = item.matches(q)
    }
}

@Composable
internal fun PhoneKeepsPage(
    vm: DesktopController,
    libraryName: String,
    favorites: Boolean,
    cache: PhoneKeepsCache,
    onJumpMessage: ((conversationId: String, messageId: String) -> Unit)? = null,
    modifier: Modifier = Modifier,
    back: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val root = vm.store.directory
    val data = vm.data
    var query by rememberSaveable { mutableStateOf("") }
    var ownerKey by rememberSaveable { mutableStateOf("") }
    var letterFilter by rememberSaveable { mutableStateOf(0) }
    var sourceFilter by rememberSaveable { mutableStateOf(0) }
    var selectedKey by rememberSaveable { mutableStateOf<String?>(null) }
    var ownerMenu by remember { mutableStateOf(false) }

    // Desktop letter composer state
    var composingLetter by remember(favorites) { mutableStateOf(false) }
    var editingDraftLetter by remember(favorites) { mutableStateOf<DesktopLetterItem?>(null) }

    val listState = rememberLazyListState()
    val player = LocalAudioPlayback.current

    DisposableEffect(selectedKey, query, ownerKey) { onDispose { player?.stop() } }

    LaunchedEffect(root, cache) {
        if (cache.loaded) return@LaunchedEffect
        cache.loading = true
        try {
            cache.value = withContext(Dispatchers.IO) { readPhoneKeeps(root, data) }
            cache.loaded = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            cache.failure = (e as? ImportFailure)?.message ?: "手机归档暂时无法浏览，聊天资料未更改。"
            cache.loaded = true
        } finally {
            cache.loading = false
        }
    }

    val keeps = cache.value
    val hasAnyContent = keeps != null ||
        (favorites && data.desktopFavorites.isNotEmpty()) ||
        (!favorites && (data.desktopLetters.isNotEmpty() || composingLetter))

    BoxWithConstraints(modifier.fillMaxSize().background(colors.workspaceBg)) {
        val splitView = maxWidth >= 860.dp

        Column(Modifier.fillMaxSize()) {
            // Top header bar
            Row(
                Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (favorites) "收藏" else "信件",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (keeps != null) "$libraryName · 电脑记录 + 手机快照" else "$libraryName · 电脑本地记录",
                    fontSize = 11.sp,
                    color = colors.muted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .clip(RoundedCornerShape(6.dp))
                        .background(colors.cardBg)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Spacer(Modifier.weight(1f))
                if (!favorites) {
                    Button(
                        onClick = { editingDraftLetter = null; composingLetter = true },
                        enabled = !vm.sendingLetter,
                        shape = RoundedCornerShape(8.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                        modifier = Modifier
                            .defaultMinSize(minHeight = 32.dp)
                            .pointerHoverIcon(HandCursor)
                            .semantics { contentDescription = "写信按钮" },
                    ) {
                        Text(if (vm.sendingLetter) "正在等回信…" else "＋ 写一封信", fontSize = 12.sp)
                    }
                    Spacer(Modifier.width(8.dp))
                }
                TextButton(back, shape = RoundedCornerShape(8.dp)) {
                    Text("返回聊天", fontSize = 12.sp)
                }
            }
            HairlineHorizontalDivider()

            when {
                cache.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                }
                cache.failure.isNotBlank() && !hasAnyContent -> Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp)) {
                    Text(cache.failure, color = colors.error, fontSize = 13.sp)
                }
                !hasAnyContent -> EmptyArchiveGuide(
                    message = if (favorites) {
                        "还没有收藏记录。在聊天消息上右键选择「收藏此条消息」，或从「设置 → 数据与备份」导入手机备份。"
                    } else {
                        "这份资料库还没有手机信件与收藏。可以点击右上角「＋ 写一封信」给 TA 寄信，或从设置导入手机备份。"
                    },
                    actionLabel = if (!favorites) "＋ 给 TA 写第一封信" else null,
                    onAction = if (!favorites) { { editingDraftLetter = null; composingLetter = true } } else null,
                )
                else -> {
                    val allFavorites = remember(data.desktopFavorites, keeps) {
                        val d = data.desktopFavorites.map { UnifiedFavoriteItem.Desktop(it) }
                        val p = keeps?.favorites.orEmpty().map { UnifiedFavoriteItem.Phone(it) }
                        (d + p).sortedByDescending { it.at }
                    }
                    val allLetters = remember(data.desktopLetters, keeps) {
                        val d = data.desktopLetters.map { UnifiedLetterItem.Desktop(it) }
                        val p = keeps?.letters.orEmpty().map { UnifiedLetterItem.Phone(it) }
                        (d + p).sortedByDescending { it.at }
                    }
                    val owners = remember(allFavorites, allLetters, favorites) {
                        (if (favorites) allFavorites.map { it.owner } else allLetters.map { it.owner })
                            .distinctBy { it.key }
                            .sortedBy { it.name }
                    }
                    val skipped = if (favorites) keeps?.skippedFavorites ?: 0 else keeps?.skippedLetters ?: 0

                    @Composable
                    fun FilterToolbar() {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(
                                value = query,
                                onValueChange = { query = it.take(500) },
                                modifier = Modifier.weight(1f).semantics { contentDescription = if (favorites) "搜索收藏" else "搜索信件" },
                                placeholder = { Text("搜索当前分类…", fontSize = 12.5.sp) },
                                singleLine = true,
                                shape = RoundedCornerShape(8.dp),
                                textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
                            )
                            Box {
                                OutlinedButton(
                                    onClick = { ownerMenu = true },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    modifier = Modifier.widthIn(max = 150.dp).semantics { contentDescription = if (favorites) "收藏 TA 筛选" else "信件 TA 筛选" },
                                ) {
                                    Text(
                                        owners.find { it.key == ownerKey }?.name ?: "全部 TA",
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                DropdownMenu(ownerMenu, { ownerMenu = false }, modifier = Modifier.heightIn(max = 280.dp)) {
                                    DropdownMenuItem(
                                        text = { Text("全部 TA") },
                                        onClick = { ownerKey = ""; selectedKey = null; ownerMenu = false },
                                        modifier = Modifier.semantics { contentDescription = "筛选全部 TA" },
                                    )
                                    owners.forEach { owner ->
                                        DropdownMenuItem(
                                            text = { Text(owner.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                                            onClick = { ownerKey = owner.key; selectedKey = null; ownerMenu = false },
                                            modifier = Modifier.semantics { contentDescription = "筛选 TA ${owner.key}" },
                                        )
                                    }
                                }
                            }
                        }
                        if (!favorites) {
                            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf("全部", "收到的", "寄出的", "草稿").forEachIndexed { index, label ->
                                    SegmentPill(label, letterFilter == index) { letterFilter = index; selectedKey = null; composingLetter = false }
                                }
                            }
                            if (keeps != null) {
                                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("全部信件", "回忆信件", "即时信件").forEachIndexed { index, label ->
                                        SegmentPill(label, sourceFilter == index) { sourceFilter = index; selectedKey = null }
                                    }
                                }
                            }
                        }
                        if (keeps != null) {
                            Text("含手机备份快照（${keptDate(keeps.exportedAt)}）", fontSize = 11.sp, color = colors.subtle)
                        }
                        if (skipped > 0) {
                            Text("$skipped 条记录格式异常，未显示；完整记录仍在原始归档。", fontSize = 11.sp, color = colors.error)
                        }
                    }

                    if (favorites) {
                        val rows = remember(allFavorites, query, ownerKey) {
                            allFavorites.filter { (ownerKey.isBlank() || it.owner.key == ownerKey) && it.matches(query) }
                        }
                        val selected = rows.find { it.key == selectedKey }

                        if (splitView) {
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                Column(
                                    Modifier.width(320.dp).fillMaxHeight().background(colors.sidebarBg).padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterToolbar()
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (rows.isEmpty()) item { Text("当前分类没有匹配的收藏。", fontSize = 12.5.sp, color = colors.muted, modifier = Modifier.padding(8.dp)) }
                                            items(rows, key = { it.key }) { entry ->
                                                val isSelected = entry.key == selectedKey
                                                val sourceBadge = if (entry is UnifiedFavoriteItem.Desktop) "电脑收藏" else "手机快照"
                                                val rawSnippet = when (entry) {
                                                    is UnifiedFavoriteItem.Desktop -> entry.note.ifBlank { entry.item.parts.joinToString(" ") { it.text } }
                                                    is UnifiedFavoriteItem.Phone -> entry.note.ifBlank { entry.item.parts.joinToString(" ") { it.instant?.let { l -> "信件 · ${l.title.ifBlank { "一封信" }}" } ?: it.text } }
                                                }
                                                KeepCard(
                                                    title = entry.title,
                                                    meta = "${entry.owner.name} · ${keptDate(entry.at)} · ${entry.partCount} 条消息 · $sourceBadge",
                                                    excerpt = if (isSelected) "" else rawSnippet.replace('\n', ' ').take(100),
                                                    selected = isSelected,
                                                ) { selectedKey = entry.key }
                                            }
                                        }
                                        ThinVerticalScrollbar(listState)
                                    }
                                }
                                HairlineVerticalDivider()
                                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
                                    when (selected) {
                                        null -> ReaderPlaceholder("从左侧选择一条收藏查看对话片段")
                                        is UnifiedFavoriteItem.Desktop -> DesktopFavoriteBody(
                                            vm = vm,
                                            entry = selected.item,
                                            onJumpMessage = onJumpMessage,
                                            onDeleted = { selectedKey = null },
                                            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        )
                                        is UnifiedFavoriteItem.Phone -> KeptFavoriteBody(root, selected.item, Modifier.widthIn(max = 680.dp).fillMaxSize())
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterToolbar()
                                if (selected != null) {
                                    TextButton({ selectedKey = null }) { Text("‹ 返回收藏列表") }
                                    when (selected) {
                                        is UnifiedFavoriteItem.Desktop -> DesktopFavoriteBody(vm, selected.item, onJumpMessage, { selectedKey = null }, Modifier.weight(1f))
                                        is UnifiedFavoriteItem.Phone -> KeptFavoriteBody(root, selected.item, Modifier.weight(1f))
                                    }
                                } else {
                                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (rows.isEmpty()) item { Text("当前分类没有匹配的收藏。", fontSize = 13.sp, color = colors.muted) }
                                        items(rows, key = { it.key }) { entry ->
                                            KeepCard(
                                                title = entry.title,
                                                meta = "${entry.owner.name} · ${keptDate(entry.at)} · ${entry.partCount} 条消息",
                                                excerpt = entry.note.take(120),
                                                selected = false,
                                            ) { selectedKey = entry.key }
                                        }
                                    }
                                }
                            }
                        }
                    } else {
                        val rows = remember(allLetters, query, ownerKey, letterFilter, sourceFilter) {
                            allLetters.filter {
                                (ownerKey.isBlank() || it.owner.key == ownerKey) &&
                                    it.matches(query) &&
                                    (when (sourceFilter) { 1 -> !it.isInstantPhone; 2 -> it.isInstantPhone; else -> true }) &&
                                    when (letterFilter) { 1 -> !it.mine; 2 -> it.mine && !it.draft; 3 -> it.draft; else -> true }
                            }
                        }
                        val selected = rows.find { it.key == selectedKey }

                        if (splitView) {
                            Row(Modifier.weight(1f).fillMaxWidth()) {
                                Column(
                                    Modifier.width(320.dp).fillMaxHeight().background(colors.sidebarBg).padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    FilterToolbar()
                                    Box(Modifier.weight(1f).fillMaxWidth()) {
                                        LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                            if (rows.isEmpty()) item { Text("当前分类没有匹配的信件。", fontSize = 12.5.sp, color = colors.muted, modifier = Modifier.padding(8.dp)) }
                                            items(rows, key = { it.key }) { entry ->
                                                val isSelected = !composingLetter && entry.key == selectedKey
                                                val previewLine = entry.text.substringAfter('\n', "").trim().replace('\n', ' ').take(100)
                                                KeepCard(
                                                    title = entry.title,
                                                    meta = "${unifiedLetterMeta(entry)} · ${keptDate(entry.at)}",
                                                    excerpt = if (isSelected) "" else previewLine,
                                                    selected = isSelected,
                                                ) {
                                                    composingLetter = false
                                                    selectedKey = entry.key
                                                    if (entry is UnifiedLetterItem.Desktop && entry.item.unread) {
                                                        vm.markDesktopLetterRead(entry.item.id)
                                                    }
                                                }
                                            }
                                        }
                                        ThinVerticalScrollbar(listState)
                                    }
                                }
                                HairlineVerticalDivider()
                                Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
                                    when {
                                        composingLetter -> DesktopLetterComposer(
                                            vm = vm,
                                            initialDraft = editingDraftLetter,
                                            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                            onClose = { composingLetter = false; editingDraftLetter = null },
                                            onSavedOrSent = { opened ->
                                                composingLetter = false
                                                editingDraftLetter = null
                                                letterFilter = 0
                                                selectedKey = "desktop-${opened.id}"
                                            },
                                        )
                                        selected == null -> ReaderPlaceholder("从左侧选择一封信阅读，或点击右上角「＋ 写一封信」")
                                        selected is UnifiedLetterItem.Desktop -> DesktopLetterDetailPane(
                                            item = selected.item,
                                            modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                            onEditDraft = if (selected.item.draft) {
                                                { editingDraftLetter = selected.item; composingLetter = true }
                                            } else null,
                                            onDelete = {
                                                vm.deleteDesktopLetter(selected.item.id)
                                                selectedKey = null
                                            },
                                        )
                                        selected is UnifiedLetterItem.Phone -> LetterDetailPane(selected.item, Modifier.widthIn(max = 680.dp).fillMaxSize())
                                    }
                                }
                            }
                        } else {
                            Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (composingLetter) {
                                    DesktopLetterComposer(
                                        vm = vm,
                                        initialDraft = editingDraftLetter,
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        onClose = { composingLetter = false; editingDraftLetter = null },
                                        onSavedOrSent = { opened ->
                                            composingLetter = false
                                            editingDraftLetter = null
                                            letterFilter = 0
                                            selectedKey = "desktop-${opened.id}"
                                        },
                                    )
                                } else if (selected != null) {
                                    FilterToolbar()
                                    TextButton({ selectedKey = null }) { Text("‹ 返回信件列表") }
                                    when (selected) {
                                        is UnifiedLetterItem.Desktop -> DesktopLetterDetailPane(
                                            item = selected.item,
                                            modifier = Modifier.weight(1f).fillMaxWidth(),
                                            onEditDraft = if (selected.item.draft) { { editingDraftLetter = selected.item; composingLetter = true } } else null,
                                            onDelete = { vm.deleteDesktopLetter(selected.item.id); selectedKey = null },
                                        )
                                        is UnifiedLetterItem.Phone -> LetterDetailPane(selected.item, Modifier.weight(1f).fillMaxWidth())
                                    }
                                } else {
                                    FilterToolbar()
                                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (rows.isEmpty()) item { Text("当前分类没有匹配的信件。", fontSize = 13.sp, color = colors.muted) }
                                        items(rows, key = { it.key }) { entry ->
                                            KeepCard(
                                                title = entry.title,
                                                meta = "${unifiedLetterMeta(entry)} · ${keptDate(entry.at)}",
                                                excerpt = entry.text.take(140),
                                                selected = false,
                                            ) {
                                                selectedKey = entry.key
                                                if (entry is UnifiedLetterItem.Desktop && entry.item.unread) vm.markDesktopLetterRead(entry.item.id)
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DesktopFavoriteBody(
    vm: DesktopController,
    entry: DesktopFavoriteItem,
    onJumpMessage: ((String, String) -> Unit)?,
    onDeleted: () -> Unit,
    modifier: Modifier,
) {
    val colors = LocalCleosColors.current
    val listState = rememberLazyListState()
    var noteInput by remember(entry.id, entry.note) { mutableStateOf(entry.note) }
    val sourceStillExists = remember(vm.data.conversations, entry.sourceConversationId, entry.sourceMessageId) {
        val cid = entry.sourceConversationId ?: return@remember false
        val mid = entry.sourceMessageId ?: return@remember false
        vm.data.conversations.find { it.id == cid }?.messages?.any { it.id == mid } == true
    }

    key(entry.id) {
        Box(modifier) {
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${entry.companionName} · 收藏于 ${keptDate(entry.createdAt)} · 电脑收藏",
                            fontSize = 12.sp,
                            color = colors.muted,
                            modifier = Modifier.weight(1f),
                        )
                        if (sourceStillExists && onJumpMessage != null && entry.sourceConversationId != null && entry.sourceMessageId != null) {
                            OutlinedButton(
                                onClick = { onJumpMessage(entry.sourceConversationId, entry.sourceMessageId) },
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                modifier = Modifier.semantics { contentDescription = "定位原聊天消息" },
                            ) {
                                Text("定位原消息  ↗", fontSize = 11.5.sp)
                            }
                        }
                        TextButton(
                            onClick = {
                                if (vm.deleteDesktopFavorite(entry.id)) onDeleted()
                            },
                            shape = RoundedCornerShape(7.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("取消收藏", fontSize = 11.5.sp, color = colors.error)
                        }
                    }
                }

                // Editable note box
                item {
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(colors.cardBg)
                            .border(1.dp, colors.border, RoundedCornerShape(10.dp))
                            .padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = noteInput,
                            onValueChange = { noteInput = it.take(20_000) },
                            label = { Text("收藏备注（留给自己看的感想或索引）") },
                            minLines = 1,
                            maxLines = 4,
                            shape = RoundedCornerShape(8.dp),
                            textStyle = LocalTextStyle.current.copy(fontSize = 13.sp, lineHeight = 20.sp),
                            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "收藏备注输入" },
                        )
                        if (noteInput != entry.note) {
                            Button(
                                onClick = { vm.updateDesktopFavoriteNote(entry.id, noteInput) },
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 4.dp),
                                modifier = Modifier.align(Alignment.End).semantics { contentDescription = "保存收藏备注" },
                            ) {
                                Text("保存备注", fontSize = 11.5.sp)
                            }
                        }
                    }
                }

                item { HairlineHorizontalDivider() }

                items(entry.parts) { part ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (part.gapBefore) Text("··· 中间有未收藏的消息 ···", fontSize = 11.sp, color = colors.subtle)
                        Text("${part.speakerName} · ${keptDate(part.at)}", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = colors.muted)
                        Column(
                            Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (part.mine) colors.userBubble else colors.aiBubble)
                                .border(1.dp, if (part.mine) colors.userBubbleBorder else colors.aiBubbleBorder, RoundedCornerShape(10.dp))
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            if (part.text.isNotBlank()) {
                                SelectionContainer { Text(part.text, fontSize = 14.sp, lineHeight = 23.sp, color = colors.ink) }
                            }
                            part.attachments.forEach { AttachmentView(vm.store.directory, it) }
                        }
                    }
                }
            }
            ThinVerticalScrollbar(listState)
        }
    }
}

@Composable
private fun DesktopLetterComposer(
    vm: DesktopController,
    initialDraft: DesktopLetterItem?,
    modifier: Modifier,
    onClose: () -> Unit,
    onSavedOrSent: (DesktopLetterItem) -> Unit,
) {
    val colors = LocalCleosColors.current
    val companions = vm.data.companions
    var recipientId by remember(initialDraft) {
        mutableStateOf(initialDraft?.companionId ?: vm.selected.memberIds.firstOrNull() ?: companions.first().id)
    }
    var title by remember(initialDraft) { mutableStateOf(initialDraft?.title.orEmpty()) }
    var body by remember(initialDraft) { mutableStateOf(initialDraft?.text.orEmpty()) }
    var statusError by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                if (initialDraft == null) "给 TA 写一封信" else "编辑信件草稿",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            TextButton(onClose, enabled = !vm.sendingLetter, shape = RoundedCornerShape(8.dp)) { Text("取消") }
            OutlinedButton(
                onClick = {
                    val draft = vm.saveLetterDraft(initialDraft?.id, recipientId, title, body)
                    if (draft != null) onSavedOrSent(draft) else statusError = "请先填写标题或信件正文。"
                },
                enabled = !vm.sendingLetter && (title.isNotBlank() || body.isNotBlank()),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.semantics { contentDescription = "保存信件草稿" },
            ) {
                Text("存为信件草稿", fontSize = 12.sp)
            }
            Button(
                onClick = {
                    statusError = ""
                    vm.sendDesktopLetter(initialDraft?.id, recipientId, title, body) { sent, reply, err ->
                        if (err.isNotBlank()) statusError = err
                        val targetToOpen = reply ?: sent
                        if (targetToOpen != null && err.isBlank()) onSavedOrSent(targetToOpen)
                    }
                },
                enabled = !vm.sendingLetter && body.isNotBlank(),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.semantics { contentDescription = "寄出信件" },
            ) {
                Text(if (vm.sendingLetter) "正在等 TA 回信…" else "寄出信件", fontSize = 12.sp)
            }
        }
        HairlineHorizontalDivider()

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Text("收信人：", fontSize = 12.5.sp, color = colors.muted)
                companions.forEach { ta ->
                    SegmentPill(ta.name, recipientId == ta.id) { recipientId = ta.id }
                }
            }
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(150); statusError = "" },
                label = { Text("信件标题（可选）") },
                singleLine = true,
                enabled = !vm.sendingLetter,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "信件标题输入" },
            )
            OutlinedTextField(
                value = body,
                onValueChange = { body = it.take(100_000); statusError = "" },
                label = { Text("展信佳…（写下平时聊天没来得及慢慢说的话）") },
                minLines = 10,
                enabled = !vm.sendingLetter,
                shape = RoundedCornerShape(10.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 14.5.sp, lineHeight = 25.sp, fontFamily = FontFamily.Serif),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "信件正文输入" },
            )
            if (vm.sendingLetter) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                    Text("信已寄出，正在等待 TA 写回信…", fontSize = 12.sp, color = colors.accent)
                }
            }
            if (statusError.isNotBlank()) {
                Text(statusError, fontSize = 12.sp, color = colors.error)
            }
        }
    }
}

@Composable
private fun DesktopLetterDetailPane(
    item: DesktopLetterItem,
    modifier: Modifier,
    onEditDraft: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val listState = rememberLazyListState()
    key(item.id, item.at) {
        Box(modifier) {
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            when {
                                item.draft -> "写给 ${item.companionName} · 电脑草稿"
                                item.mine -> "寄给 ${item.companionName} · 电脑信件"
                                else -> "来自 ${item.companionName} · 电脑回信"
                            },
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium,
                            color = colors.accent,
                            modifier = Modifier
                                .clip(RoundedCornerShape(5.dp))
                                .background(colors.accentSoft)
                                .padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                        Text(keptDate(item.at), fontSize = 12.sp, color = colors.muted, modifier = Modifier.weight(1f))
                        if (onEditDraft != null) {
                            OutlinedButton(
                                onClick = onEditDraft,
                                shape = RoundedCornerShape(7.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Text("继续写 / 寄出", fontSize = 11.5.sp)
                            }
                        }
                        TextButton(
                            onClick = onDelete,
                            shape = RoundedCornerShape(7.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) {
                            Text("删除", fontSize = 11.5.sp, color = colors.error)
                        }
                    }
                }
                if (item.title.isNotBlank()) {
                    item {
                        SelectionContainer {
                            Text(item.title, fontSize = 20.sp, fontFamily = FontFamily.Serif, fontWeight = FontWeight.SemiBold, color = colors.ink)
                        }
                    }
                }
                item { HairlineHorizontalDivider() }
                item {
                    Surface(
                        Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(12.dp),
                        color = colors.cardBg.copy(alpha = 0.65f),
                        border = BorderStroke(1.dp, colors.border),
                    ) {
                        SelectionContainer {
                            Text(
                                item.text.ifBlank { "这封信没有正文。" },
                                fontSize = 15.sp,
                                lineHeight = 28.sp,
                                fontFamily = FontFamily.Serif,
                                color = colors.ink,
                                modifier = Modifier.padding(22.dp),
                            )
                        }
                    }
                }
            }
            ThinVerticalScrollbar(listState)
        }
    }
}

@Composable
private fun LetterDetailPane(selected: KeptLetter, modifier: Modifier) {
    val colors = LocalCleosColors.current
    if (selected.instant != null) {
        MobileLetterReading(selected.instant, modifier)
    } else {
        val listState = rememberLazyListState()
        key(selected.id) {
            Box(modifier) {
                LazyColumn(
                    Modifier.fillMaxSize().padding(end = 10.dp),
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                letterMeta(selected),
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Medium,
                                color = colors.accent,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(5.dp))
                                    .background(colors.accentSoft)
                                    .padding(horizontal = 8.dp, vertical = 3.dp),
                            )
                            Text("${keptDate(selected.at)} · 手机快照", fontSize = 12.sp, color = colors.muted)
                        }
                    }
                    item { HairlineHorizontalDivider() }
                    item {
                        SelectionContainer {
                            Text(selected.text.ifBlank { "这封信没有正文。" }, fontSize = 15.sp, lineHeight = 27.sp, color = colors.ink)
                        }
                    }
                    if (selected.limited) item { KeepLimited() }
                }
                ThinVerticalScrollbar(listState)
            }
        }
    }
}

private fun unifiedLetterMeta(entry: UnifiedLetterItem) = when (entry) {
    is UnifiedLetterItem.Desktop -> when {
        entry.draft -> "写给 ${entry.owner.name} · 草稿"
        entry.mine -> "寄给 ${entry.owner.name} · 电脑信件"
        else -> "来自 ${entry.owner.name}" + if (entry.unread) " · 未读新信" else " · 电脑回信"
    }
    is UnifiedLetterItem.Phone -> letterMeta(entry.item)
}

private fun letterMeta(entry: KeptLetter) = when {
    entry.draft -> "写给 ${entry.owner.name} · 草稿"
    entry.mine -> "寄给 ${entry.owner.name}"
    else -> "来自 ${entry.owner.name}" + if (entry.unread) " · 备份时未读" else ""
}

private fun keptDate(at: Long) = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
    .format(Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault()))

@Composable
private fun KeepLimited() {
    val colors = LocalCleosColors.current
    Text("内容较长，当前只显示部分；完整原文仍在手机归档中。", fontSize = 12.sp, color = colors.muted)
}

@Composable
private fun KeepCard(title: String, meta: String, excerpt: String, selected: Boolean, open: () -> Unit) {
    val colors = LocalCleosColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> colors.selectedBg
        hovered -> colors.hoverBg
        else -> colors.workspaceBg
    }

    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.4f) else colors.border, RoundedCornerShape(8.dp))
            .hoverable(interaction)
            .pointerHoverIcon(HandCursor)
            .clickable(onClick = open)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            title,
            fontSize = 13.5.sp,
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = colors.ink,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Text(meta, fontSize = 11.sp, color = colors.muted)
        if (excerpt.isNotBlank()) {
            Text(excerpt, fontSize = 12.sp, lineHeight = 18.sp, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun KeptFavoriteBody(root: Path, entry: KeptFavorite, modifier: Modifier) {
    val colors = LocalCleosColors.current
    val listState = rememberLazyListState()
    key(entry.id) {
        Box(modifier) {
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item { Text("${entry.owner.name} · 收藏于 ${keptDate(entry.at)} · 手机快照", fontSize = 12.sp, color = colors.muted) }
                if (entry.note.isNotBlank()) {
                    item {
                        SelectionContainer {
                            Text(
                                "备注：${entry.note}",
                                fontSize = 13.5.sp,
                                lineHeight = 22.sp,
                                color = colors.ink,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.cardBg)
                                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                    .padding(12.dp),
                            )
                        }
                    }
                }
                item { HairlineHorizontalDivider() }
                items(entry.parts) { part ->
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        if (part.gapBefore) Text("··· 中间有未收藏的消息 ···", fontSize = 11.sp, color = colors.subtle)
                        Text("${part.name} · ${keptDate(part.at)}", fontSize = 11.5.sp, fontWeight = FontWeight.Medium, color = colors.muted)
                        if (part.instant != null) {
                            MobileLetterCard(part.instant)
                        } else {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(if (part.mine) colors.userBubble else colors.aiBubble)
                                    .border(1.dp, if (part.mine) colors.userBubbleBorder else colors.aiBubbleBorder, RoundedCornerShape(10.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (part.text.isNotBlank()) {
                                    SelectionContainer { Text(part.text, fontSize = 14.sp, lineHeight = 23.sp, color = colors.ink) }
                                }
                                part.attachments.forEach { AttachmentView(root, it) }
                            }
                        }
                    }
                }
                if (entry.limited) item { KeepLimited() }
            }
            ThinVerticalScrollbar(listState)
        }
    }
}
