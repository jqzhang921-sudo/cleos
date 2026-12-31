package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.ChatVisionSettings
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

@Composable
internal fun ChatVisionSection(companionId: Long) {
    val c = appContainer()
    val companions by c.companions.all.collectAsStateWithLifecycle(emptyList())
    val ta = companions.firstOrNull { it.id == companionId } ?: return
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val saved by remember(ta.id, ta.createdAt) { c.settings.chatVision(ta.id, ta.createdAt) }
        .collectAsStateWithLifecycle(ChatVisionSettings())
    var expanded by remember(ta.id, ta.createdAt) { mutableStateOf(false) }
    var draft by remember(ta.id, ta.createdAt) { mutableStateOf(ChatVisionSettings()) }
    var key by remember(ta.id, ta.createdAt) { mutableStateOf("") }
    var busy by remember(ta.id, ta.createdAt) { mutableStateOf(false) }
    var result by remember(ta.id, ta.createdAt) { mutableStateOf<String?>(null) }
    LaunchedEffect(ta.id, ta.createdAt, saved) { draft = saved }

    ExpandableHint(
        "启用后，这位 TA 的私聊图片和随图文字会先交给识图模型。TA 读到的是识图结果，用原来的聊天模型回复。",
        color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp,
    )
    Chip(if (saved.enabled) "已启用 · ${saved.model}" else "配置识图模型", selected = saved.enabled) { expanded = !expanded }
    if (!expanded) return
    val address = draft.address()
    val name = draft.secretName()
    val available = remember(address, name) {
        if (address == null || name == null) flowOf(false) else
            combine(c.secrets.secret(name), c.secrets.hasKey(address)) { dedicated, shared -> !dedicated.isNullOrBlank() || shared }
    }
    val hasKey by available.collectAsStateWithLifecycle(false)

    Field("识图接口地址", draft.baseUrl, onChange = {
        val previous = draft.address()
        draft = draft.copy(baseUrl = it)
        if (previous != draft.address()) key = ""
        result = null
    }, keyboardType = KeyboardType.Uri)
    HttpPermissionControl(draft.baseUrl)
    Field("支持图片输入的模型", draft.model, onChange = { draft = draft.copy(model = it); result = null })
    SecretKeyField(key, { key = it; result = null }, hasKey, name.orEmpty(), label = "识图 API Key")
    ExpandableHint("留空时可使用这个地址已经保存的 Key。", color = palette.contentSecondary, fontSize = 12.sp)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Chip(if (busy) "正在保存…" else "保存并启用", selected = false) {
            if (!busy) {
                val config = draft.copy(enabled = true, baseUrl = draft.baseUrl.trim(), model = draft.model.trim())
                val credential = key.trim()
                busy = true
                scope.launch {
                    try {
                        require(config.valid()) { "请填有效的接口地址和识图模型" }
                        val base = requireNotNull(config.address())
                        val secret = requireNotNull(config.secretName())
                        check(c.db.companions().get(ta.id)?.createdAt == ta.createdAt) { "TA 已变化，请重新配置" }
                        if (credential.isNotEmpty()) {
                            require(credential.length <= 2_048 && inspectKeyDraft(credential).warning == null) { "请检查识图 API Key" }
                            c.secrets.setSecret(secret, credential)
                        }
                        require(!c.secrets.secret(secret).first().isNullOrBlank() || !c.secrets.key(base).isNullOrBlank()) { "请先保存识图 API Key" }
                        c.settings.setChatVision(ta.id, ta.createdAt, config)
                        key = ""
                        result = "识图模型已启用"
                    } catch (e: CancellationException) { throw e }
                    catch (e: IllegalArgumentException) { result = e.message }
                    catch (_: Exception) { result = "识图设置未能保存" }
                    finally { busy = false }
                }
            }
        }
        if (saved.enabled) Chip("关闭", selected = false) {
            if (!busy) {
                busy = true
                scope.launch {
                    try {
                        c.settings.setChatVision(ta.id, ta.createdAt, saved.copy(enabled = false))
                        result = "已关闭独立识图"
                    } catch (e: CancellationException) { throw e }
                    catch (_: Exception) { result = "识图设置未能保存" }
                    finally { busy = false }
                }
            }
        }
    }
    result?.let { Text(it, color = palette.contentSecondary, fontSize = 13.sp) }
}
