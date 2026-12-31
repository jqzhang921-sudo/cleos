package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.MemoryEmbeddingSettings
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun MemoryEmbeddingSection(saved: MemoryEmbeddingSettings) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    var editing by remember { mutableStateOf(false) }
    var draft by remember { mutableStateOf(saved) }
    var key by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(saved) { draft = saved }
    TextButton(onClick = { editing = !editing }) {
        Text(if (saved.enabled) "语义检索 · 已开启" else "语义检索 · 可选")
    }
    if (!editing) return
    val secretName = draft.secretName()
    val available = remember(secretName) {
        secretName?.let { name -> c.secrets.secret(name).map { !it.isNullOrBlank() } } ?: flowOf(false)
    }
    val hasKey by available.collectAsStateWithLifecycle(false)
    Under {
        ExpandableHint("启用后，普通私聊会把当前话题的简短文本和这位 TA 的话题摘要发给这个接口计算向量，可能产生接口用量。查询失败时继续用本机的日期和关键词检索。")
        Field("向量接口地址（HTTPS）", draft.baseUrl, onChange = {
            val previous = draft.secretName()
            draft = draft.copy(baseUrl = it)
            if (previous != draft.secretName()) key = ""
            status = null
        }, keyboardType = KeyboardType.Uri)
        Field("向量模型", draft.model, onChange = { draft = draft.copy(model = it); status = null })
        SecretKeyField(key, { key = it; status = null }, hasKey, secretName.orEmpty(), label = "向量 API Key")
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            TextButton(enabled = !saving, onClick = {
                val config = draft.copy(enabled = true, baseUrl = draft.baseUrl.trim(), model = draft.model.trim())
                val credential = key.trim()
                scope.launch {
                    saving = true
                    try {
                        val name = requireNotNull(config.secretName()) { "请填写有效的 HTTPS 地址和向量模型" }
                        if (credential.isNotEmpty()) {
                            require(credential.length <= 2_048 && inspectKeyDraft(credential).warning == null) { "请检查向量 API Key 是否完整" }
                            c.secrets.setSecret(name, credential)
                        }
                        require(!c.secrets.secret(name).first().isNullOrBlank()) { "请先填写这个接口的 API Key" }
                        c.settings.update { it.copy(memoryEmbedding = config) }
                        key = ""
                        status = "语义检索配置已保存"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IllegalArgumentException) {
                        status = e.message
                    } catch (_: Exception) {
                        status = "语义检索配置保存失败"
                    } finally {
                        saving = false
                    }
                }
            }) { Text(if (saved.enabled) "保存设置" else "保存并启用") }
            if (saved.enabled) TextButton(enabled = !saving, onClick = {
                scope.launch {
                    saving = true
                    try {
                        c.settings.update { it.copy(memoryEmbedding = it.memoryEmbedding.copy(enabled = false)) }
                        status = "已切回本机检索"
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        status = "语义检索设置未能保存"
                    } finally {
                        saving = false
                    }
                }
            }) { Text("关闭") }
        }
        status?.let { Text(it) }
    }
}
