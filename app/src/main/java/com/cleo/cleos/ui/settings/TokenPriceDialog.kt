package com.cleo.cleos.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.cleo.cleos.data.ModelProfile
import com.cleo.cleos.data.TokenCurrency
import com.cleo.cleos.data.TokenPrice

@Composable
internal fun TokenPriceDialog(profile: ModelProfile, onDismiss: () -> Unit, onSave: (TokenPrice?) -> Unit) {
    val saved = profile.tokenPrice
    var currency by rememberSaveable(profile.id) { mutableStateOf(saved?.currency ?: TokenCurrency.CNY) }
    var input by rememberSaveable(profile.id) { mutableStateOf(saved?.input.orEmpty()) }
    var output by rememberSaveable(profile.id) { mutableStateOf(saved?.output.orEmpty()) }
    var cacheRead by rememberSaveable(profile.id) { mutableStateOf(saved?.cacheRead.orEmpty()) }
    var cacheWrite by rememberSaveable(profile.id) { mutableStateOf(saved?.cacheWrite.orEmpty()) }
    val price = TokenPrice(currency, input.trim(), output.trim(), cacheRead.trim().ifEmpty { null }, cacheWrite.trim().ifEmpty { null })
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Token 单价") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("${profile.name} · 每 100 万 Token")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    TokenCurrency.entries.forEach { option ->
                        Chip(option.label, selected = currency == option) { currency = option }
                    }
                }
                TokenRateField("输入单价", input) { input = it }
                TokenRateField("输出单价", output) { output = it }
                TokenRateField("缓存命中单价（选填）", cacheRead) { cacheRead = it }
                TokenRateField("缓存写入单价（选填）", cacheWrite) { cacheWrite = it }
                Text("缓存命中单价留空时按普通输入计算。接口报告缓存写入时，请填写对应单价。")
                if (saved != null) TextButton(onClick = { onSave(null) }) { Text("清除单价") }
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } },
        confirmButton = { TextButton(enabled = price.valid(), onClick = { onSave(price) }) { Text("保存") } },
    )
}

@Composable
private fun TokenRateField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, { onChange(it.take(24)) }, Modifier.fillMaxWidth(),
        label = { Text(label) }, singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
    )
}
