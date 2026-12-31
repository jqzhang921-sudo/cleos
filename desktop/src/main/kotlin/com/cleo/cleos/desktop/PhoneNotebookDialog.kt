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
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal class PhoneNotebookCache {
    var notebook by mutableStateOf<PhoneNotebook?>(null)
    var loading by mutableStateOf(true)
    var failure by mutableStateOf("")
    var loaded = false
}

private sealed interface UnifiedDiaryItem {
    val key: String
    val day: Long
    val title: String
    val author: String
    val secret: Boolean
    val locked: Boolean
    val excerpt: String
    fun matches(q: String): Boolean

    data class Desktop(val entry: DesktopDiaryEntry, override val author: String) : UnifiedDiaryItem {
        override val key = "desktop-${entry.id}"
        override val day = entry.day
        override val title = entry.title
        override val secret = entry.secret
        override val locked = false
        override val excerpt = entry.blocks.filter { it.type == "text" }.joinToString(" ") { it.text }.replace(Regex("\\s+"), " ").take(180)
        override fun matches(q: String) = q.isBlank() || title.contains(q, true) || author.contains(q, true) ||
            entry.blocks.any { it.type == "text" && it.text.contains(q, true) }
    }

    data class Phone(val entry: NotebookDiary) : UnifiedDiaryItem {
        override val key = "phone-${entry.id}"
        override val day = entry.day
        override val title = entry.title
        override val author = entry.author
        override val secret = entry.secret
        override val locked = entry.locked
        override val excerpt = entry.excerpt
        override fun matches(q: String) = entry.matches(q)
    }
}

private sealed interface UnifiedTodoItem {
    val key: String
    val title: String
    val note: String
    val done: Boolean
    val dueDay: Long?
    val isDesktop: Boolean

    data class Desktop(val item: DesktopTodoItem) : UnifiedTodoItem {
        override val key = "desktop-${item.id}"
        override val title = item.title
        override val note = item.note
        override val done = item.done
        override val dueDay = item.dueDay
        override val isDesktop = true
    }

    data class Phone(val item: NotebookTodo) : UnifiedTodoItem {
        override val key = "phone-${item.id}"
        override val title = item.title
        override val note = item.note
        override val done = item.done
        override val dueDay = item.dueDay
        override val isDesktop = false
    }
}

@Composable
internal fun PhoneNotebookPage(
    vm: DesktopController,
    libraryName: String,
    todos: Boolean,
    cache: PhoneNotebookCache,
    chooseImages: (suspend () -> List<Path>)? = null,
    modifier: Modifier = Modifier,
    back: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val root = vm.store.directory
    val data = vm.data
    var diaryTab by rememberSaveable { mutableStateOf(0) }
    val tab = if (todos) 2 else diaryTab
    var query by rememberSaveable(tab) { mutableStateOf("") }
    var selectedDiaryKey by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    var selectedTodoKey by rememberSaveable(tab) { mutableStateOf<String?>(null) }
    var doneFilter by rememberSaveable { mutableStateOf(0) }

    // Editor state
    var editingDiary by remember(todos) { mutableStateOf<DesktopDiaryEntry?>(null) }
    var diaryEditorOpen by remember(todos) { mutableStateOf(false) }
    var editingTodo by remember(todos) { mutableStateOf<DesktopTodoItem?>(null) }
    var todoEditorOpen by remember(todos) { mutableStateOf(false) }

    val listState = rememberLazyListState()

    LaunchedEffect(root, cache) {
        if (cache.loaded) return@LaunchedEffect
        cache.loading = true
        try {
            cache.notebook = withContext(Dispatchers.IO) { readPhoneNotebook(root, data) }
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

    val book = cache.notebook
    val hasAnyContent = book != null || data.desktopDiaries.isNotEmpty() || data.desktopTodos.isNotEmpty() || diaryEditorOpen || todoEditorOpen

    BoxWithConstraints(modifier.fillMaxSize().background(colors.workspaceBg)) {
        val splitView = maxWidth >= 860.dp

        Column(Modifier.fillMaxSize()) {
            // Top bar
            Row(
                Modifier.fillMaxWidth().height(52.dp).padding(horizontal = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (todos) "待办" else "日记",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = colors.ink,
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    if (book != null) "$libraryName · 电脑读写 + 手机快照" else "$libraryName · 电脑本地记录",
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
                Button(
                    onClick = {
                        if (todos) {
                            editingTodo = null
                            todoEditorOpen = true
                        } else {
                            editingDiary = null
                            diaryEditorOpen = true
                        }
                    },
                    shape = RoundedCornerShape(8.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 5.dp),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 32.dp)
                        .pointerHoverIcon(HandCursor)
                        .semantics { contentDescription = if (todos) "新建待办" else "写日记" },
                ) {
                    Text(if (todos) "＋ 新建待办" else "＋ 写日记", fontSize = 12.sp)
                }
                Spacer(Modifier.width(8.dp))
                TextButton(back, shape = RoundedCornerShape(8.dp)) {
                    Text("返回聊天", fontSize = 12.sp)
                }
            }
            HairlineHorizontalDivider()

            when {
                cache.loading -> Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(Modifier.size(26.dp), strokeWidth = 2.dp)
                }
                cache.failure.isNotBlank() && data.desktopDiaries.isEmpty() && data.desktopTodos.isEmpty() -> {
                    Box(Modifier.weight(1f).fillMaxWidth().padding(32.dp)) {
                        Text(cache.failure, color = colors.error, fontSize = 13.sp)
                    }
                }
                !hasAnyContent -> EmptyArchiveGuide(
                    message = "这份资料库还没有手机日记与待办。可以直接点击上方按钮在电脑上写日记、记待办，或从「设置 → 数据与备份」导入手机备份。",
                    actionLabel = if (todos) "＋ 新建第一条待办" else "＋ 写第一篇日记",
                    onAction = {
                        if (todos) { editingTodo = null; todoEditorOpen = true }
                        else { editingDiary = null; diaryEditorOpen = true }
                    },
                )
                todos -> {
                    val mergedTodos = remember(data.desktopTodos, book, query, doneFilter) {
                        val desktopItems = data.desktopTodos.map { UnifiedTodoItem.Desktop(it) }
                        val phoneItems = book?.todos.orEmpty().map { UnifiedTodoItem.Phone(it) }
                        (desktopItems + phoneItems)
                            .filter {
                                (doneFilter == 0 || it.done == (doneFilter == 2)) &&
                                    (query.isBlank() || it.title.contains(query, true) || it.note.contains(query, true))
                            }
                            .sortedWith(compareBy<UnifiedTodoItem> { it.done }.thenBy { it.dueDay ?: Long.MAX_VALUE })
                    }
                    val selected = mergedTodos.firstOrNull { it.key == selectedTodoKey }

                    if (splitView) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            Column(
                                Modifier.width(320.dp).fillMaxHeight().background(colors.sidebarBg).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                NotebookSearchField(query) { query = it }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("全部", "未完成", "已完成").forEachIndexed { i, title ->
                                        SegmentPill(title, doneFilter == i) { doneFilter = i; selectedTodoKey = null }
                                    }
                                }
                                if (book != null) {
                                    val exportedDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                                        .format(Instant.ofEpochMilli(book.exportedAt).atZone(ZoneId.systemDefault()))
                                    Text("含手机快照（备份于 $exportedDate）", fontSize = 11.sp, color = colors.subtle)
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (mergedTodos.isEmpty()) {
                                            item { Text("当前分类没有匹配的待办。", fontSize = 12.5.sp, color = colors.muted, modifier = Modifier.padding(8.dp)) }
                                        }
                                        items(mergedTodos, key = { it.key }) { todo ->
                                            val isSelected = !todoEditorOpen && todo.key == selectedTodoKey
                                            TodoRowCard(
                                                todo = todo,
                                                selected = isSelected,
                                                showExcerpt = !isSelected,
                                                onToggleCheck = if (todo is UnifiedTodoItem.Desktop) {
                                                    { vm.toggleDesktopTodo(todo.item.id) }
                                                } else null,
                                            ) {
                                                todoEditorOpen = false
                                                selectedTodoKey = todo.key
                                            }
                                        }
                                    }
                                    ThinVerticalScrollbar(listState)
                                }
                            }
                            HairlineVerticalDivider()
                            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
                                when {
                                    todoEditorOpen -> TodoEditorPane(
                                        initial = editingTodo,
                                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        onCancel = { todoEditorOpen = false; editingTodo = null },
                                        onSave = { savedItem ->
                                            val stored = vm.saveDesktopTodo(savedItem)
                                            todoEditorOpen = false
                                            editingTodo = null
                                            if (stored != null) selectedTodoKey = "desktop-${stored.id}"
                                        },
                                    )
                                    selected == null -> ReaderPlaceholder("从左侧选择一条待办，或点击右上角「＋ 新建待办」")
                                    else -> TodoDetailView(
                                        selected = selected,
                                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        onToggleDone = if (selected is UnifiedTodoItem.Desktop) {
                                            { vm.toggleDesktopTodo(selected.item.id) }
                                        } else null,
                                        onEdit = if (selected is UnifiedTodoItem.Desktop) {
                                            { editingTodo = selected.item; todoEditorOpen = true }
                                        } else null,
                                        onDelete = if (selected is UnifiedTodoItem.Desktop) {
                                            {
                                                vm.deleteDesktopTodo(selected.item.id)
                                                selectedTodoKey = null
                                            }
                                        } else null,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (todoEditorOpen) {
                                TodoEditorPane(
                                    initial = editingTodo,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    onCancel = { todoEditorOpen = false; editingTodo = null },
                                    onSave = { savedItem ->
                                        val stored = vm.saveDesktopTodo(savedItem)
                                        todoEditorOpen = false
                                        editingTodo = null
                                        if (stored != null) selectedTodoKey = "desktop-${stored.id}"
                                    },
                                )
                            } else if (selected != null) {
                                TextButton({ selectedTodoKey = null }) { Text("‹ 返回待办列表") }
                                TodoDetailView(
                                    selected = selected,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    onToggleDone = if (selected is UnifiedTodoItem.Desktop) { { vm.toggleDesktopTodo(selected.item.id) } } else null,
                                    onEdit = if (selected is UnifiedTodoItem.Desktop) { { editingTodo = selected.item; todoEditorOpen = true } } else null,
                                    onDelete = if (selected is UnifiedTodoItem.Desktop) { { vm.deleteDesktopTodo(selected.item.id); selectedTodoKey = null } } else null,
                                )
                            } else {
                                NotebookSearchField(query) { query = it }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("全部", "未完成", "已完成").forEachIndexed { i, title ->
                                        SegmentPill(title, doneFilter == i) { doneFilter = i; selectedTodoKey = null }
                                    }
                                }
                                LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (mergedTodos.isEmpty()) item { Text("当前分类没有匹配的待办。", fontSize = 13.sp, color = colors.muted) }
                                    items(mergedTodos, key = { it.key }) { todo ->
                                        TodoRowCard(
                                            todo = todo,
                                            selected = false,
                                            showExcerpt = true,
                                            onToggleCheck = if (todo is UnifiedTodoItem.Desktop) { { vm.toggleDesktopTodo(todo.item.id) } } else null,
                                        ) { selectedTodoKey = todo.key }
                                    }
                                }
                            }
                        }
                    }
                }
                else -> {
                    val userAuthor = data.userName.ifBlank { "我" }
                    val mergedDiary = remember(data.desktopDiaries, book, query, tab, userAuthor) {
                        val desktopEntries = data.desktopDiaries.map { UnifiedDiaryItem.Desktop(it, userAuthor) }
                        val phoneEntries = book?.diary.orEmpty().map { UnifiedDiaryItem.Phone(it) }
                        (desktopEntries + phoneEntries)
                            .filter { it.secret == (tab == 1) && it.matches(query) }
                            .sortedByDescending { it.day }
                    }
                    val selected = mergedDiary.firstOrNull { it.key == selectedDiaryKey }

                    if (splitView) {
                        Row(Modifier.weight(1f).fillMaxWidth()) {
                            Column(
                                Modifier.width(320.dp).fillMaxHeight().background(colors.sidebarBg).padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                NotebookSearchField(query) { query = it }
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("日记", "小秘密").forEachIndexed { index, title ->
                                        SegmentPill(
                                            label = title,
                                            selected = tab == index,
                                            modifier = Modifier.semantics { contentDescription = "${title}分类" },
                                        ) { diaryTab = index; diaryEditorOpen = false }
                                    }
                                }
                                if (book != null) {
                                    val exportedDate = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
                                        .format(Instant.ofEpochMilli(book.exportedAt).atZone(ZoneId.systemDefault()))
                                    Text("含手机快照（备份于 $exportedDate）", fontSize = 11.sp, color = colors.subtle)
                                    if (book.skippedDiary + book.skippedTodos > 0) {
                                        Text("${book.skippedDiary} 篇日记、${book.skippedTodos} 条待办格式异常，未显示。", fontSize = 11.sp, color = colors.error)
                                    }
                                }
                                Box(Modifier.weight(1f).fillMaxWidth()) {
                                    LazyColumn(Modifier.fillMaxSize(), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        if (mergedDiary.isEmpty()) {
                                            item { Text("当前分类没有匹配的日记。", fontSize = 12.5.sp, color = colors.muted, modifier = Modifier.padding(8.dp)) }
                                        }
                                        items(mergedDiary, key = { it.key }) { entry ->
                                            val isSelected = !diaryEditorOpen && entry.key == selectedDiaryKey
                                            val badge = if (entry is UnifiedDiaryItem.Desktop) "电脑记录" else "手机快照"
                                            NotebookCard(
                                                title = entry.title,
                                                meta = "${LocalDate.ofEpochDay(entry.day)} · ${entry.author} · $badge" + if (entry.locked) " · 未分享" else "",
                                                excerpt = if (isSelected) "" else entry.excerpt.replace('\n', ' '),
                                                selected = isSelected,
                                            ) {
                                                diaryEditorOpen = false
                                                selectedDiaryKey = entry.key
                                            }
                                        }
                                    }
                                    ThinVerticalScrollbar(listState)
                                }
                            }
                            HairlineVerticalDivider()
                            Box(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 32.dp, vertical = 24.dp), contentAlignment = Alignment.TopCenter) {
                                when {
                                    diaryEditorOpen -> DiaryEditorPane(
                                        vm = vm,
                                        initial = editingDiary,
                                        defaultSecret = tab == 1,
                                        chooseImages = chooseImages,
                                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        onCancel = { diaryEditorOpen = false; editingDiary = null },
                                        onSave = { saved ->
                                            val stored = vm.saveDesktopDiary(saved)
                                            diaryEditorOpen = false
                                            editingDiary = null
                                            if (stored != null) {
                                                diaryTab = if (stored.secret) 1 else 0
                                                selectedDiaryKey = "desktop-${stored.id}"
                                            }
                                        },
                                    )
                                    selected == null -> ReaderPlaceholder("从左侧选择一篇日记阅读，或点击右上角「＋ 写日记」")
                                    selected is UnifiedDiaryItem.Desktop -> DesktopDiaryBody(
                                        root = root,
                                        entry = selected.entry,
                                        author = selected.author,
                                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        showTitle = false,
                                        onEdit = { editingDiary = selected.entry; diaryEditorOpen = true },
                                        onDelete = {
                                            vm.deleteDesktopDiary(selected.entry.id)
                                            selectedDiaryKey = null
                                        },
                                    )
                                    selected is UnifiedDiaryItem.Phone -> NotebookDiaryBody(
                                        root = root,
                                        entry = selected.entry,
                                        modifier = Modifier.widthIn(max = 680.dp).fillMaxSize(),
                                        showDuplicateTitle = false,
                                    )
                                }
                            }
                        }
                    } else {
                        Column(Modifier.weight(1f).fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (diaryEditorOpen) {
                                DiaryEditorPane(
                                    vm = vm,
                                    initial = editingDiary,
                                    defaultSecret = tab == 1,
                                    chooseImages = chooseImages,
                                    modifier = Modifier.weight(1f).fillMaxWidth(),
                                    onCancel = { diaryEditorOpen = false; editingDiary = null },
                                    onSave = { saved ->
                                        val stored = vm.saveDesktopDiary(saved)
                                        diaryEditorOpen = false
                                        editingDiary = null
                                        if (stored != null) {
                                            diaryTab = if (stored.secret) 1 else 0
                                            selectedDiaryKey = "desktop-${stored.id}"
                                        }
                                    },
                                )
                            } else if (selected != null) {
                                TextButton({ selectedDiaryKey = null }) { Text("‹ 返回日记列表") }
                                when (selected) {
                                    is UnifiedDiaryItem.Desktop -> DesktopDiaryBody(
                                        root = root,
                                        entry = selected.entry,
                                        author = selected.author,
                                        modifier = Modifier.weight(1f).fillMaxWidth(),
                                        showTitle = true,
                                        onEdit = { editingDiary = selected.entry; diaryEditorOpen = true },
                                        onDelete = { vm.deleteDesktopDiary(selected.entry.id); selectedDiaryKey = null },
                                    )
                                    is UnifiedDiaryItem.Phone -> NotebookDiaryBody(root, selected.entry, Modifier.weight(1f))
                                }
                            } else {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    listOf("日记", "小秘密").forEachIndexed { index, title ->
                                        SegmentPill(
                                            label = title,
                                            selected = tab == index,
                                            modifier = Modifier.semantics { contentDescription = "${title}分类" },
                                        ) { diaryTab = index }
                                    }
                                }
                                NotebookSearchField(query) { query = it }
                                LazyColumn(Modifier.weight(1f), state = listState, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    if (mergedDiary.isEmpty()) item { Text("当前分类没有匹配的日记。", fontSize = 13.sp, color = colors.muted) }
                                    items(mergedDiary, key = { it.key }) { entry ->
                                        NotebookCard(
                                            title = entry.title,
                                            meta = "${LocalDate.ofEpochDay(entry.day)} · ${entry.author}" + if (entry.locked) " · 未分享" else "",
                                            excerpt = entry.excerpt,
                                            selected = false,
                                        ) { selectedDiaryKey = entry.key }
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
private fun DiaryEditorPane(
    vm: DesktopController,
    initial: DesktopDiaryEntry?,
    defaultSecret: Boolean,
    chooseImages: (suspend () -> List<Path>)?,
    modifier: Modifier,
    onCancel: () -> Unit,
    onSave: (DesktopDiaryEntry) -> Unit,
) {
    val colors = LocalCleosColors.current
    val scope = rememberCoroutineScope()
    val scroll = rememberScrollState()
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var dateText by remember(initial) {
        mutableStateOf(LocalDate.ofEpochDay(initial?.day ?: LocalDate.now().toEpochDay()).toString())
    }
    var secret by remember(initial) { mutableStateOf(initial?.secret ?: defaultSecret) }
    var textContent by remember(initial) {
        mutableStateOf(initial?.blocks?.filter { it.type == "text" }?.joinToString("\n\n") { it.text }.orEmpty())
    }
    var imageFiles by remember(initial) {
        mutableStateOf(initial?.blocks?.filter { it.type == "image" }?.map { it.file }.orEmpty())
    }
    var errorMsg by remember { mutableStateOf("") }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (initial == null) "写新日记" else "编辑日记",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            TextButton(onCancel, shape = RoundedCornerShape(8.dp)) { Text("取消") }
            Spacer(Modifier.width(6.dp))
            Button(
                onClick = {
                    val parsedDate = runCatching { LocalDate.parse(dateText.trim()).toEpochDay() }.getOrNull()
                    if (parsedDate == null) {
                        errorMsg = "日期格式请按 YYYY-MM-DD 填写（如 ${LocalDate.now()}）。"
                        return@Button
                    }
                    val blocks = buildList {
                        if (textContent.isNotBlank()) add(DesktopDiaryBlock("text", text = textContent.trim()))
                        imageFiles.forEach { f -> add(DesktopDiaryBlock("image", file = f)) }
                    }
                    if (title.isBlank() && blocks.isEmpty()) {
                        errorMsg = "请至少填写标题、正文或添加一张图片。"
                        return@Button
                    }
                    onSave(
                        DesktopDiaryEntry(
                            id = initial?.id ?: newId(),
                            day = parsedDate,
                            title = title.trim().ifBlank { LocalDate.ofEpochDay(parsedDate).toString() + " 的日记" },
                            secret = secret,
                            blocks = blocks,
                        ),
                    )
                },
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.semantics { contentDescription = "保存日记按钮" },
            ) {
                Text("保存日记")
            }
        }
        HairlineHorizontalDivider()

        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it.take(300); errorMsg = "" },
                label = { Text("日记标题") },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "日记标题输入" },
            )
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = dateText,
                    onValueChange = { dateText = it.take(16); errorMsg = "" },
                    label = { Text("日期 (YYYY-MM-DD)") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.width(190.dp).semantics { contentDescription = "日记日期输入" },
                )
                SegmentPill("今天", dateText.trim() == LocalDate.now().toString()) { dateText = LocalDate.now().toString() }
                Spacer(Modifier.weight(1f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(secret, { secret = it }, modifier = Modifier.semantics { contentDescription = "日记设为小秘密" })
                    Text("锁进小秘密", fontSize = 12.5.sp, color = colors.ink)
                }
            }

            OutlinedTextField(
                value = textContent,
                onValueChange = { textContent = it.take(180_000); errorMsg = "" },
                label = { Text("写下今天发生的事…") },
                minLines = 9,
                shape = RoundedCornerShape(10.dp),
                textStyle = LocalTextStyle.current.copy(fontSize = 14.sp, lineHeight = 23.sp),
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "日记正文输入" },
            )

            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                if (chooseImages != null) {
                    OutlinedButton(
                        onClick = {
                            scope.launch {
                                try {
                                    val paths = chooseImages()
                                    val added = paths.take((12 - imageFiles.size).coerceAtLeast(0)).mapNotNull { p ->
                                        vm.importDiaryImage(p)
                                    }
                                    imageFiles = imageFiles + added
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    errorMsg = (e as? TextFailure)?.message ?: "添加日记配图失败。"
                                }
                            }
                        },
                        enabled = imageFiles.size < 12,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.semantics { contentDescription = "插入日记图片" },
                    ) {
                        Text("＋ 插入配图 (${imageFiles.size}/12)", fontSize = 12.sp)
                    }
                }
                Text("配图保存在本地资料库，随电脑备份导出。", fontSize = 11.5.sp, color = colors.subtle)
            }

            if (imageFiles.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    imageFiles.forEach { file ->
                        Column(
                            Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(colors.cardBg)
                                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                .padding(6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val bmp = rememberMedia(vm.store.directory, file)
                            if (bmp != null) {
                                Image(bmp, "日记配图预览", Modifier.size(86.dp).clip(RoundedCornerShape(6.dp)), contentScale = ContentScale.Crop)
                            }
                            TextButton(
                                onClick = { imageFiles = imageFiles - file },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text("移除", fontSize = 11.sp, color = colors.error)
                            }
                        }
                    }
                }
            }
            if (errorMsg.isNotBlank()) {
                Text(errorMsg, fontSize = 12.sp, color = colors.error)
            }
        }
    }
}

@Composable
private fun DesktopDiaryBody(
    root: Path,
    entry: DesktopDiaryEntry,
    author: String,
    modifier: Modifier,
    showTitle: Boolean,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val listState = rememberLazyListState()
    var confirmDelete by remember(entry.id) { mutableStateOf(false) }

    key(entry.id, entry.updatedAt) {
        Box(modifier) {
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (showTitle) {
                    item { SelectionContainer { Text(entry.title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = colors.ink) } }
                }
                item {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            "${LocalDate.ofEpochDay(entry.day)} · $author · 电脑记录" + if (entry.secret) " · 小秘密" else "",
                            fontSize = 12.sp,
                            color = colors.muted,
                            modifier = Modifier.weight(1f),
                        )
                        OutlinedButton(
                            onClick = onEdit,
                            shape = RoundedCornerShape(7.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) { Text("编辑日记", fontSize = 11.5.sp) }
                        TextButton(
                            onClick = { confirmDelete = true },
                            shape = RoundedCornerShape(7.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                        ) { Text("删除", fontSize = 11.5.sp, color = colors.error) }
                    }
                }
                item { HairlineHorizontalDivider() }
                items(entry.blocks) { block ->
                    when (block.type) {
                        "text" -> if (block.text.isNotEmpty()) {
                            SelectionContainer { Text(block.text, fontSize = 14.5.sp, lineHeight = 25.sp, color = colors.ink) }
                        }
                        "image" -> AttachmentView(root, Attachment(block.file, label = "日记图片"))
                    }
                }
            }
            ThinVerticalScrollbar(listState)
        }
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            shape = RoundedCornerShape(14.dp),
            containerColor = colors.workspaceBg,
            title = { Text("删除这篇日记？") },
            text = { Text("删除后无法撤销。") },
            confirmButton = {
                Button(
                    onClick = { confirmDelete = false; onDelete() },
                    colors = ButtonDefaults.buttonColors(containerColor = colors.error),
                    shape = RoundedCornerShape(8.dp),
                ) { Text("确认删除") }
            },
            dismissButton = { TextButton({ confirmDelete = false }) { Text("取消") } },
        )
    }
}

@Composable
private fun TodoEditorPane(
    initial: DesktopTodoItem?,
    modifier: Modifier,
    onCancel: () -> Unit,
    onSave: (DesktopTodoItem) -> Unit,
) {
    val colors = LocalCleosColors.current
    var title by remember(initial) { mutableStateOf(initial?.title.orEmpty()) }
    var dueText by remember(initial) {
        mutableStateOf(initial?.dueDay?.let { LocalDate.ofEpochDay(it).toString() }.orEmpty())
    }
    var note by remember(initial) { mutableStateOf(initial?.note.orEmpty()) }
    var done by remember(initial) { mutableStateOf(initial?.done ?: false) }
    var errorMsg by remember { mutableStateOf("") }

    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (initial == null) "新建待办" else "编辑待办",
                fontSize = 18.sp,
                fontWeight = FontWeight.SemiBold,
                color = colors.ink,
                modifier = Modifier.weight(1f),
            )
            TextButton(onCancel, shape = RoundedCornerShape(8.dp)) { Text("取消") }
            Spacer(Modifier.width(6.dp))
            Button(
                onClick = {
                    val parsedDue = if (dueText.isBlank()) null else runCatching { LocalDate.parse(dueText.trim()).toEpochDay() }.getOrElse {
                        errorMsg = "截止日期请按 YYYY-MM-DD 填写，或留空。"
                        return@Button
                    }
                    onSave(
                        DesktopTodoItem(
                            id = initial?.id ?: newId(),
                            title = title.trim(),
                            note = note.trim(),
                            done = done,
                            dueDay = parsedDue,
                            createdAt = initial?.createdAt ?: System.currentTimeMillis(),
                        ),
                    )
                },
                enabled = title.isNotBlank(),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.semantics { contentDescription = "保存待办按钮" },
            ) {
                Text("保存待办")
            }
        }
        HairlineHorizontalDivider()

        OutlinedTextField(
            value = title,
            onValueChange = { title = it.take(500); errorMsg = "" },
            label = { Text("待办事项名称") },
            singleLine = true,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "待办标题输入" },
        )
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = dueText,
                onValueChange = { dueText = it.take(16); errorMsg = "" },
                label = { Text("日期 (可选 YYYY-MM-DD)") },
                singleLine = true,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier.width(210.dp).semantics { contentDescription = "待办日期输入" },
            )
            SegmentPill("今天", dueText.trim() == LocalDate.now().toString()) { dueText = LocalDate.now().toString() }
            SegmentPill("明天", dueText.trim() == LocalDate.now().plusDays(1).toString()) { dueText = LocalDate.now().plusDays(1).toString() }
            if (dueText.isNotBlank()) {
                TextButton({ dueText = "" }) { Text("清除日期", fontSize = 11.5.sp) }
            }
        }
        OutlinedTextField(
            value = note,
            onValueChange = { note = it.take(50_000) },
            label = { Text("备注细节（可选）") },
            minLines = 5,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = "待办备注输入" },
        )
        if (errorMsg.isNotBlank()) {
            Text(errorMsg, fontSize = 12.sp, color = colors.error)
        }
    }
}

@Composable
private fun TodoRowCard(
    todo: UnifiedTodoItem,
    selected: Boolean,
    showExcerpt: Boolean,
    onToggleCheck: (() -> Unit)?,
    open: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val bg = when {
        selected -> colors.selectedBg
        hovered -> colors.hoverBg
        else -> colors.workspaceBg
    }

    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(bg)
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.4f) else colors.border, RoundedCornerShape(8.dp))
            .hoverable(interaction)
            .pointerHoverIcon(HandCursor)
            .clickable(onClick = open)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (onToggleCheck != null) {
            Checkbox(
                checked = todo.done,
                onCheckedChange = { onToggleCheck() },
                modifier = Modifier.size(20.dp).semantics { contentDescription = "切换待办 ${todo.title}" },
            )
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                todo.title,
                fontSize = 13.5.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (todo.done) colors.muted else colors.ink,
                textDecoration = if (todo.done) TextDecoration.LineThrough else TextDecoration.None,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                (if (todo.done) "已完成" else "未完成") + " · " +
                    (todo.dueDay?.let { LocalDate.ofEpochDay(it).toString() } ?: "无日期") +
                    if (todo.isDesktop) " · 电脑待办" else " · 手机快照",
                fontSize = 11.sp,
                color = colors.muted,
            )
            if (showExcerpt && todo.note.isNotBlank()) {
                Text(todo.note.replace('\n', ' ').take(100), fontSize = 12.sp, lineHeight = 18.sp, color = colors.muted, maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun TodoDetailView(
    selected: UnifiedTodoItem,
    modifier: Modifier,
    onToggleDone: (() -> Unit)?,
    onEdit: (() -> Unit)?,
    onDelete: (() -> Unit)?,
) {
    val colors = LocalCleosColors.current
    val scroll = rememberScrollState()
    Box(modifier) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(end = 10.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SelectionContainer(Modifier.weight(1f)) {
                    Text(selected.title, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                }
                if (onToggleDone != null) {
                    OutlinedButton(
                        onClick = onToggleDone,
                        shape = RoundedCornerShape(7.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(if (selected.done) "标为未完成" else "完成打勾", fontSize = 11.5.sp)
                    }
                }
                if (onEdit != null) {
                    OutlinedButton(
                        onClick = onEdit,
                        shape = RoundedCornerShape(7.dp),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                    ) { Text("编辑", fontSize = 11.5.sp) }
                }
                if (onDelete != null) {
                    TextButton(
                        onClick = onDelete,
                        shape = RoundedCornerShape(7.dp),
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
                    ) { Text("删除", fontSize = 11.5.sp, color = colors.error) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    if (selected.done) "已完成" else "未完成",
                    fontSize = 11.5.sp,
                    color = if (selected.done) colors.muted else colors.accent,
                    modifier = Modifier
                        .clip(RoundedCornerShape(5.dp))
                        .background(if (selected.done) colors.cardBg else colors.accentSoft)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                )
                Text(
                    selected.dueDay?.let { "日期：${LocalDate.ofEpochDay(it)}" } ?: "没有指定日期",
                    fontSize = 12.sp,
                    color = colors.muted,
                )
            }
            HairlineHorizontalDivider()
            SelectionContainer {
                Text(selected.note.ifBlank { "没有备注" }, fontSize = 14.sp, lineHeight = 24.sp, color = colors.ink)
            }
            if (selected is UnifiedTodoItem.Phone && selected.item.limited) {
                Text("内容较长，当前只显示部分；完整内容仍在原始手机归档中。", fontSize = 12.sp, color = colors.muted)
            }
        }
        ThinVerticalScrollbar(scroll)
    }
}

@Composable
private fun NotebookSearchField(query: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = query,
        onValueChange = onChange,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索日记与待办" },
        placeholder = { Text("搜索当前分类…", fontSize = 12.5.sp) },
        singleLine = true,
        shape = RoundedCornerShape(8.dp),
        textStyle = LocalTextStyle.current.copy(fontSize = 13.sp),
    )
}

@Composable
internal fun SegmentPill(
    label: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = LocalCleosColors.current
    Box(
        modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (selected) colors.selectedBg else colors.workspaceBg)
            .border(1.dp, if (selected) colors.accent.copy(alpha = 0.45f) else colors.border, RoundedCornerShape(7.dp))
            .pointerHoverIcon(HandCursor)
            .clickable(onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 5.dp),
    ) {
        Text(
            label,
            fontSize = 12.sp,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
            color = if (selected) colors.accent else colors.muted,
        )
    }
}

@Composable
internal fun EmptyArchiveGuide(
    message: String,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null,
) {
    val colors = LocalCleosColors.current
    Box(Modifier.fillMaxSize().padding(36.dp), contentAlignment = Alignment.Center) {
        Column(
            Modifier
                .widthIn(max = 480.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(colors.sidebarBg)
                .border(1.dp, colors.border, RoundedCornerShape(12.dp))
                .padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text("开始记录或导入备份", fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
            Text(message, fontSize = 13.sp, lineHeight = 21.sp, color = colors.muted)
            if (actionLabel != null && onAction != null) {
                Button(
                    onClick = onAction,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.padding(top = 4.dp).pointerHoverIcon(HandCursor),
                ) {
                    Text(actionLabel, fontSize = 12.5.sp)
                }
            }
        }
    }
}

@Composable
internal fun ReaderPlaceholder(prompt: String) {
    val colors = LocalCleosColors.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(prompt, fontSize = 13.sp, color = colors.subtle)
    }
}

@Composable
private fun NotebookCard(title: String, meta: String, excerpt: String, selected: Boolean, open: () -> Unit) {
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
private fun NotebookDiaryBody(root: Path, entry: NotebookDiary, modifier: Modifier, showDuplicateTitle: Boolean = true) {
    val colors = LocalCleosColors.current
    val listState = rememberLazyListState()
    key(entry.id) {
        Box(modifier) {
            LazyColumn(
                Modifier.fillMaxSize().padding(end = 10.dp),
                state = listState,
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                if (showDuplicateTitle) {
                    item { SelectionContainer { Text(entry.title, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, color = colors.ink) } }
                }
                item {
                    Text("${LocalDate.ofEpochDay(entry.day)} · ${entry.author} · 手机快照", fontSize = 12.sp, color = colors.muted)
                }
                item { HairlineHorizontalDivider() }
                if (entry.locked) {
                    item { Text(entry.publicHint.ifBlank { "有些话，暂时想留给自己" }, fontSize = 14.sp, lineHeight = 24.sp, color = colors.ink) }
                    if (entry.sharedExcerpt.isNotBlank()) {
                        item {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(colors.cardBg)
                                    .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("TA 愿意分享的部分", fontSize = 12.sp, fontWeight = FontWeight.Medium, color = colors.accent)
                                SelectionContainer { Text(entry.sharedExcerpt, fontSize = 14.sp, lineHeight = 24.sp, color = colors.ink) }
                            }
                        }
                    }
                    item { Text("其余内容仍是小秘密。请回手机版向 TA 询问；电脑版暂不支持发起请求。", fontSize = 12.sp, lineHeight = 20.sp, color = colors.muted) }
                    if (entry.limited) {
                        item { Text("公开摘录较长，当前只显示部分；完整记录仍在原始手机归档中。", fontSize = 12.sp, color = colors.muted) }
                    }
                } else {
                    items(entry.blocks) { block ->
                        when (block) {
                            is NotebookBlock.Text -> if (block.text.isNotEmpty()) SelectionContainer {
                                Text(block.text, fontSize = 14.5.sp, lineHeight = 25.sp, color = colors.ink)
                            }
                            is NotebookBlock.Picture -> AttachmentView(root, Attachment(block.file, label = "日记图片"))
                            is NotebookBlock.Notice -> Text(block.text, fontSize = 12.sp, color = colors.muted)
                        }
                    }
                    if (entry.limited) {
                        item { Text("内容较长，当前只显示部分；完整内容仍在原始手机归档中。", fontSize = 12.sp, color = colors.muted) }
                    }
                }
            }
            ThinVerticalScrollbar(listState)
        }
    }
}
