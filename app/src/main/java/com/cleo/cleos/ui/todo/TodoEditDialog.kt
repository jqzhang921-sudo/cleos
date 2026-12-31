package com.cleo.cleos.ui.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Event
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.cleo.cleos.data.db.TodoEntity
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Dates
import com.cleo.cleos.ui.common.FrostedBottomSheet
import kotlinx.coroutines.launch
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun TodoEditSheet(
    todo: TodoEntity,
    onDismiss: () -> Unit,
    onSave: (TodoEntity) -> Unit,
    onDelete: (() -> Unit)? = null,
    onFocus: ((TodoEntity) -> Unit)? = null,
    onTitleChange: (String) -> Unit = {},
) {
    val palette = LocalGlassPalette.current
    val sheet = rememberModalBottomSheetState()
    val scope = rememberCoroutineScope()
    val focus = LocalFocusManager.current
    var title by rememberSaveable(todo.id) { mutableStateOf(todo.title) }
    var note by rememberSaveable(todo.id) { mutableStateOf(todo.note) }
    var dueDay by rememberSaveable(todo.id) { mutableStateOf(todo.dueDay) }
    val due = dueDay?.let(LocalDate::ofEpochDay)
    var picking by rememberSaveable(todo.id) { mutableStateOf(false) }
    val field = Modifier.fillMaxWidth().onFocusChanged {
        if (it.isFocused && sheet.hasExpandedState) scope.launch { sheet.expand() }
    }

    fun draft() = todo.copy(title = title.trim(), note = note.trim(), dueDay = dueDay)

    FrostedBottomSheet(
        onDismissRequest = onDismiss,
        contentModifier = Modifier.fillMaxHeight(0.91f),
        sheetState = sheet,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(if (todo.id == 0L) "新建待办" else "编辑待办", Modifier.weight(1f),
                color = palette.content, style = MaterialTheme.typography.titleLarge)
            TextButton(enabled = title.isNotBlank(), onClick = { onSave(draft()) }) { Text("保存") }
            IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, "取消") }
        }
        HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = palette.content.copy(alpha = 0.10f))
        Column(
            Modifier.fillMaxWidth().weight(1f).imePadding()
                .verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it; onTitleChange(it) },
                label = { Text("要做的事") },
                modifier = field,
            )
            OutlinedTextField(
                value = note,
                onValueChange = { note = it },
                label = { Text("备注") },
                minLines = 2,
                maxLines = 5,
                modifier = field,
            )
            FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = {
                    focus.clearFocus()
                    picking = true
                }) {
                    Icon(Icons.Rounded.Event, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(due?.let { Dates.due(it) + " · " + Dates.monthDay(it) } ?: "加个日期")
                }
                if (due != null) TextButton(onClick = { dueDay = null }) { Text("去掉日期") }
            }
            if (onFocus != null) TextButton(enabled = title.isNotBlank(), onClick = { onFocus(draft()) }) {
                Text("为这件事专注")
            }
            if (onDelete != null) TextButton(onClick = onDelete) {
                Text("删除", color = palette.error)
            }
        }
    }

    if (picking) {
        val state = rememberDatePickerState(
            initialSelectedDateMillis = (due ?: Dates.today()).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(),
        )
        DatePickerDialog(
            onDismissRequest = { picking = false },
            confirmButton = {
                TextButton(onClick = {
                    state.selectedDateMillis?.let { dueDay = Instant.ofEpochMilli(it).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay() }
                    picking = false
                }) { Text("确定") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("取消") } },
        ) { DatePicker(state) }
    }
}
