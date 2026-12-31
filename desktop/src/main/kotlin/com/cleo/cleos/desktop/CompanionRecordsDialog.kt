package com.cleo.cleos.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

@Composable
internal fun CompanionRecordsDialog(
    title: String,
    memories: List<ImportedMemory>,
    lore: List<ImportedLore>,
    isGroupNotes: Boolean = false,
    readOnly: Boolean = false,
    onSaveMemories: ((List<ImportedMemory>) -> Unit)? = null,
    onSaveLore: ((List<ImportedLore>) -> Unit)? = null,
    dismiss: () -> Unit,
) {
    val colors = LocalCleosColors.current
    var query by remember { mutableStateOf("") }
    val scroll = rememberScrollState()

    // Memory editor state (-1 = closed, -2 = adding new, >=0 = editing index)
    var editingMemoryIndex by remember { mutableIntStateOf(-1) }
    var memTitle by remember { mutableStateOf("") }
    var memSummary by remember { mutableStateOf("") }
    var memDetails by remember { mutableStateOf("") }
    var memPinned by remember { mutableStateOf(false) }

    // Lore editor state (-1 = closed, -2 = adding new, >=0 = editing index)
    var editingLoreIndex by remember { mutableIntStateOf(-1) }
    var loreTitle by remember { mutableStateOf("") }
    var loreKeys by remember { mutableStateOf("") }
    var loreContent by remember { mutableStateOf("") }
    var loreEnabled by remember { mutableStateOf(true) }

    val canEditMemories = !readOnly && onSaveMemories != null
    val canEditLore = !readOnly && !isGroupNotes && onSaveLore != null

    fun startAddMemory() {
        editingMemoryIndex = -2
        memTitle = ""; memSummary = ""; memDetails = ""; memPinned = false
    }

    fun startEditMemory(idx: Int, item: ImportedMemory) {
        editingMemoryIndex = idx
        memTitle = item.title
        memSummary = item.summary
        memDetails = item.details.joinToString("\n")
        memPinned = item.pinned
    }

    fun startAddLore() {
        editingLoreIndex = -2
        loreTitle = ""; loreKeys = ""; loreContent = ""; loreEnabled = true
    }

    fun startEditLore(idx: Int, item: ImportedLore) {
        editingLoreIndex = idx
        loreTitle = item.title
        loreKeys = item.keys.joinToString(", ")
        loreContent = item.content
        loreEnabled = item.enabled
    }

    Dialog(onDismissRequest = dismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(620.dp).heightIn(min = 380.dp, max = 740.dp),
            shape = RoundedCornerShape(14.dp),
            color = colors.workspaceBg,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 16.dp,
        ) {
            Column(Modifier.padding(22.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(title, fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                        Text(
                            if (isGroupNotes) "群成员在回复时会共同参考这些记录。"
                            else "记忆摘要随每次对话带入；设定在聊天提及对应关键词时自动带入。",
                            color = colors.muted,
                            fontSize = 12.sp,
                        )
                    }
                    TextButton(dismiss, shape = RoundedCornerShape(8.dp)) {
                        Text("关闭记录", fontSize = 12.5.sp)
                    }
                }

                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it.take(120) },
                    placeholder = { Text("搜索标题、摘要或关键词…", fontSize = 12.sp) },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    textStyle = LocalTextStyle.current.copy(fontSize = 12.5.sp),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "搜索记忆与设定" },
                )
                Spacer(Modifier.height(12.dp))
                HairlineHorizontalDivider()

                Box(Modifier.weight(1f, fill = false).heightIn(max = 520.dp).fillMaxWidth()) {
                    Column(
                        Modifier.fillMaxWidth().verticalScroll(scroll).padding(vertical = 12.dp, horizontal = 2.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // --- Memories / Shared Notes Section ---
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                if (isGroupNotes) "群内共同记录 (${memories.size})" else "记忆 (${memories.size})",
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                color = colors.ink,
                                modifier = Modifier.weight(1f),
                            )
                            if (canEditMemories && editingMemoryIndex == -1) {
                                OutlinedButton(
                                    onClick = ::startAddMemory,
                                    shape = RoundedCornerShape(7.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                    modifier = Modifier.semantics { contentDescription = if (isGroupNotes) "新增共同记录" else "新增记忆" },
                                ) {
                                    Text(if (isGroupNotes) "＋ 新增共同记录" else "＋ 新增记忆", fontSize = 11.5.sp)
                                }
                            }
                        }

                        if (editingMemoryIndex != -1 && canEditMemories) {
                            Column(
                                Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(colors.cardBg)
                                    .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    if (editingMemoryIndex == -2) "新增记录" else "编辑记录",
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                )
                                OutlinedTextField(
                                    value = memTitle,
                                    onValueChange = { memTitle = it.take(200) },
                                    label = { Text("标题（如：饮食偏好 / 近期计划）") },
                                    singleLine = true,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "记忆标题输入" },
                                )
                                OutlinedTextField(
                                    value = memSummary,
                                    onValueChange = { memSummary = it.take(4000) },
                                    label = { Text("核心摘要") },
                                    minLines = 2,
                                    maxLines = 4,
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "记忆摘要输入" },
                                )
                                if (!isGroupNotes) {
                                    OutlinedTextField(
                                        value = memDetails,
                                        onValueChange = { memDetails = it.take(8000) },
                                        label = { Text("补充细节（可选，每行一条）") },
                                        minLines = 2,
                                        maxLines = 4,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(memPinned, { memPinned = it })
                                        Text("置顶这条记忆（优先置于上下文顶部）", fontSize = 12.sp, color = colors.ink)
                                    }
                                }
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    TextButton({ editingMemoryIndex = -1 }, shape = RoundedCornerShape(7.dp)) { Text("取消") }
                                    Spacer(Modifier.width(6.dp))
                                    Button(
                                        onClick = {
                                            val newItem = ImportedMemory(
                                                title = memTitle.trim(),
                                                summary = memSummary.trim(),
                                                details = memDetails.lines().map { it.trim() }.filter(String::isNotBlank),
                                                pinned = memPinned,
                                            )
                                            val next = if (editingMemoryIndex == -2) {
                                                listOf(newItem) + memories
                                            } else {
                                                memories.mapIndexed { idx, old -> if (idx == editingMemoryIndex) newItem else old }
                                            }
                                            onSaveMemories?.invoke(next)
                                            editingMemoryIndex = -1
                                        },
                                        enabled = memTitle.isNotBlank() || memSummary.isNotBlank(),
                                        shape = RoundedCornerShape(7.dp),
                                        modifier = Modifier.semantics { contentDescription = "保存记忆按钮" },
                                    ) {
                                        Text("保存")
                                    }
                                }
                            }
                        }

                        val filteredMemories = memories.mapIndexedNotNull { index, m ->
                            val hay = "${m.title} ${m.summary} ${m.details.joinToString(" ")}"
                            if (query.isBlank() || hay.contains(query, ignoreCase = true)) index to m else null
                        }
                        if (filteredMemories.isEmpty()) {
                            Text(
                                if (memories.isEmpty()) "还没有记录，可点击右上角新增。" else "没有匹配的记录。",
                                fontSize = 12.5.sp,
                                color = colors.muted,
                            )
                        } else {
                            filteredMemories.forEach { (idx, m) ->
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(colors.sidebarBg)
                                        .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                        .padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(5.dp),
                                ) {
                                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(
                                            (if (m.pinned) "置顶 · " else "") + m.title,
                                            fontSize = 13.5.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            color = colors.ink,
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (canEditMemories) {
                                            if (!isGroupNotes) {
                                                MiniRecordAction(if (m.pinned) "取消置顶" else "置顶") {
                                                    onSaveMemories?.invoke(memories.mapIndexed { i, it -> if (i == idx) it.copy(pinned = !it.pinned) else it })
                                                }
                                            }
                                            MiniRecordAction("编辑") { startEditMemory(idx, m) }
                                            MiniRecordAction("删除", danger = true) {
                                                onSaveMemories?.invoke(memories.filterIndexed { i, _ -> i != idx })
                                            }
                                        }
                                    }
                                    SelectionContainer {
                                        Text(
                                            (listOf(m.summary) + m.details).filter(String::isNotBlank).joinToString("\n"),
                                            fontSize = 12.5.sp,
                                            lineHeight = 19.sp,
                                            color = colors.ink,
                                        )
                                    }
                                }
                            }
                        }

                        // --- Worldbook Lore Section ---
                        if (!isGroupNotes) {
                            HairlineHorizontalDivider()
                            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                Text(
                                    "世界书设定 (${lore.size})",
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    color = colors.ink,
                                    modifier = Modifier.weight(1f),
                                )
                                if (canEditLore && editingLoreIndex == -1) {
                                    OutlinedButton(
                                        onClick = ::startAddLore,
                                        shape = RoundedCornerShape(7.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                        modifier = Modifier.semantics { contentDescription = "新增设定" },
                                    ) {
                                        Text("＋ 新增设定", fontSize = 11.5.sp)
                                    }
                                }
                            }

                            if (editingLoreIndex != -1 && canEditLore) {
                                Column(
                                    Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(colors.cardBg)
                                        .border(1.dp, colors.accent.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                                        .padding(14.dp),
                                    verticalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Text(
                                        if (editingLoreIndex == -2) "新增世界书设定" else "编辑世界书设定",
                                        fontSize = 13.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        color = colors.ink,
                                    )
                                    OutlinedTextField(
                                        value = loreTitle,
                                        onValueChange = { loreTitle = it.take(200) },
                                        label = { Text("设定标题（如：旧城咖啡馆）") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "设定标题输入" },
                                    )
                                    OutlinedTextField(
                                        value = loreKeys,
                                        onValueChange = { loreKeys = it.take(400) },
                                        label = { Text("触发关键词（用逗号分隔，如：咖啡馆, 旧城）") },
                                        singleLine = true,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "设定关键词输入" },
                                    )
                                    OutlinedTextField(
                                        value = loreContent,
                                        onValueChange = { loreContent = it.take(16000) },
                                        label = { Text("设定正文") },
                                        minLines = 3,
                                        maxLines = 6,
                                        shape = RoundedCornerShape(8.dp),
                                        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "设定正文输入" },
                                    )
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Checkbox(loreEnabled, { loreEnabled = it })
                                        Text("启用此设定", fontSize = 12.sp, color = colors.ink)
                                    }
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        TextButton({ editingLoreIndex = -1 }, shape = RoundedCornerShape(7.dp)) { Text("取消") }
                                        Spacer(Modifier.width(6.dp))
                                        Button(
                                            onClick = {
                                                val parsedKeys = loreKeys.split(',', '，', '、', ';', '；')
                                                    .map { it.trim() }
                                                    .filter(String::isNotBlank)
                                                val newLore = ImportedLore(
                                                    title = loreTitle.trim(),
                                                    content = loreContent.trim(),
                                                    keys = parsedKeys,
                                                    enabled = loreEnabled,
                                                )
                                                val next = if (editingLoreIndex == -2) {
                                                    listOf(newLore) + lore
                                                } else {
                                                    lore.mapIndexed { idx, old -> if (idx == editingLoreIndex) newLore else old }
                                                }
                                                onSaveLore?.invoke(next)
                                                editingLoreIndex = -1
                                            },
                                            enabled = loreTitle.isNotBlank() && loreContent.isNotBlank() && loreKeys.isNotBlank(),
                                            shape = RoundedCornerShape(7.dp),
                                            modifier = Modifier.semantics { contentDescription = "保存设定按钮" },
                                        ) {
                                            Text("保存")
                                        }
                                    }
                                }
                            }

                            val filteredLore = lore.mapIndexedNotNull { index, item ->
                                val hay = "${item.title} ${item.content} ${item.keys.joinToString(" ")}"
                                if (query.isBlank() || hay.contains(query, ignoreCase = true)) index to item else null
                            }
                            if (filteredLore.isEmpty()) {
                                Text(
                                    if (lore.isEmpty()) "还没有世界书设定，可点击右上角新增。" else "没有匹配的设定条目。",
                                    fontSize = 12.5.sp,
                                    color = colors.muted,
                                )
                            } else {
                                filteredLore.forEach { (idx, entry) ->
                                    Column(
                                        Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(colors.sidebarBg)
                                            .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                                            .padding(12.dp),
                                        verticalArrangement = Arrangement.spacedBy(5.dp),
                                    ) {
                                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                            Text(
                                                entry.title + if (!entry.enabled) "（未启用）" else "",
                                                fontSize = 13.5.sp,
                                                fontWeight = FontWeight.SemiBold,
                                                color = if (entry.enabled) colors.ink else colors.muted,
                                                modifier = Modifier.weight(1f),
                                            )
                                            if (canEditLore) {
                                                MiniRecordAction(if (entry.enabled) "停用" else "启用") {
                                                    onSaveLore?.invoke(lore.mapIndexed { i, it -> if (i == idx) it.copy(enabled = !it.enabled) else it })
                                                }
                                                MiniRecordAction("编辑") { startEditLore(idx, entry) }
                                                MiniRecordAction("删除", danger = true) {
                                                    onSaveLore?.invoke(lore.filterIndexed { i, _ -> i != idx })
                                                }
                                            }
                                        }
                                        if (entry.keys.isNotEmpty()) {
                                            Text("触发词：${entry.keys.joinToString("、")}", fontSize = 11.sp, color = colors.accent)
                                        }
                                        SelectionContainer {
                                            Text(entry.content, fontSize = 12.5.sp, lineHeight = 19.sp, color = colors.ink)
                                        }
                                    }
                                }
                            }
                        }
                    }
                    ThinVerticalScrollbar(scroll)
                }
            }
        }
    }
}

@Composable
private fun MiniRecordAction(label: String, danger: Boolean = false, onClick: () -> Unit) {
    val colors = LocalCleosColors.current
    Text(
        label,
        fontSize = 11.sp,
        color = if (danger) colors.error else colors.muted,
        modifier = Modifier
            .clip(RoundedCornerShape(5.dp))
            .pointerHoverIcon(HandCursor)
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 2.dp),
    )
}
