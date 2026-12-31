package com.cleo.cleos.ui.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.ai.FreeTopicRules

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun QuietTimeButton(start: Boolean, value: Int, enabled: Boolean = true, save: (Int) -> Unit) {
    var open by rememberSaveable { mutableStateOf(false) }
    val label = if (start) "开始" else "结束"
    TextButton(onClick = { open = true }, enabled = enabled) {
        Text("$label ${FreeTopicRules.time(value)}")
    }
    if (!open) return
    val time = rememberTimePickerState(value / 60, value % 60, is24Hour = true)
    var keyboard by rememberSaveable { mutableStateOf(false) }
    val colors = MaterialTheme.colorScheme
    Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            modifier = Modifier.imePadding().padding(12.dp).widthIn(max = 380.dp).fillMaxWidth(),
            shape = RoundedCornerShape(30.dp),
            color = colors.surfaceContainerHigh,
            border = BorderStroke(1.dp, lerp(colors.surface, colors.primary, .14f)),
        ) {
            Column(Modifier.verticalScroll(rememberScrollState()).padding(vertical = 12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("免打扰 · $label", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    TextButton(onClick = { keyboard = !keyboard }) { Text(if (keyboard) "表盘" else "数字输入") }
                }
                Spacer(Modifier.height(12.dp))
                if (keyboard) TimeInput(state = time) else TimePicker(state = time)
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.End)) {
                    TextButton(onClick = { open = false }) { Text("取消", color = colors.onSurface) }
                    Button(onClick = {
                        open = false
                        save(time.hour * 60 + time.minute)
                    }, enabled = enabled) { Text("确定") }
                }
            }
        }
    }
}
