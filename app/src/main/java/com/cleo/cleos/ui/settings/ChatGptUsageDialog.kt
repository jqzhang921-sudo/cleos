package com.cleo.cleos.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.ChatGptProfile
import com.cleo.cleos.data.ChatGptUsage
import com.cleo.cleos.data.ChatGptUsageDay
import java.text.NumberFormat
import java.time.LocalDate

@Composable
internal fun ChatGptUsageDialog(
    usage: ChatGptUsage,
    profile: ChatGptProfile?,
    onClose: () -> Unit,
    onOpenOfficial: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text("ChatGPT 用量与额度") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("本机 Cleos 用量", style = MaterialTheme.typography.titleSmall)
                if (profile == null) {
                    Text("连接 ChatGPT 后，这里会显示本机用量。")
                } else {
                    Text(profile.label, style = MaterialTheme.typography.bodySmall)
                    val flow = remember(usage, profile.id) { usage.days(profile.id) }
                    val days: List<ChatGptUsageDay>? by flow.collectAsStateWithLifecycle(initialValue = null)
                    val today = LocalDate.now().toEpochDay()
                    val recorded = days
                    if (recorded == null) {
                        Text("正在读取用量…")
                    } else {
                        UsagePeriod("今天", recorded.filter { it.day == today })
                        UsagePeriod("近 7 天", recorded.filter { it.day in today - 6..today })
                    }
                }
                Text(
                    "从这个版本开始，统计已完成的模型请求和 OpenAI 返回的 Token 数。套餐剩余额度和账号总用量请看官方页面。",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { TextButton(onClick = onOpenOfficial) { Text("查看官方用量") } },
        dismissButton = { TextButton(onClick = onClose) { Text("关闭") } },
    )
}

@Composable
private fun UsagePeriod(label: String, days: List<ChatGptUsageDay>) {
    val formatter = remember { NumberFormat.getIntegerInstance() }
    val requests = days.sumOf { it.requests }
    val reports = days.sumOf { it.countedRequests }
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("$label · ${formatter.format(requests)} 次请求", style = MaterialTheme.typography.bodyMedium)
        if (reports > 0) {
            val input = formatter.format(days.sumOf { it.input })
            val output = formatter.format(days.sumOf { it.output })
            Text("输入 $input · 输出 $output Token", style = MaterialTheme.typography.bodySmall)
        }
        if (reports < requests) {
            Text("有 ${formatter.format(requests - reports)} 次请求未返回 Token 数。", style = MaterialTheme.typography.bodySmall)
        }
    }
}
