package com.cleo.cleos.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.ToolGroup
import com.cleo.cleos.data.ImageGenerationSettings
import com.cleo.cleos.data.ImageService
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Composable
internal fun ImageGenerationSection(vm: SettingsViewModel, saved: ImageGenerationSettings, enabled: Boolean) {
    ExplainedSwitch(
        "AI 生图",
        "私聊里请 TA 画一张图，生成后直接发到聊天",
        "需要聊天模型支持工具调用，并配置一个生图接口。生图服务会收到画面描述，费用由生图服务计算。",
        enabled,
    ) { vm.setTool(ToolGroup.GenerateImage, it) }
    if (!enabled) return

    val c = appContainer()
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf(saved) }
    var key by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(saved) { draft = saved }
    val secret = draft.secretName()
    val keyState = remember(c, secret) { secret?.let { c.secrets.secret(it).map { value -> !value.isNullOrBlank() } } ?: flowOf(false) }
    val hasKey by keyState.collectAsStateWithLifecycle(false)
    Under {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ImageService.entries.forEach { service ->
                TextButton(enabled = !saving, onClick = {
                    if (draft.service != service) {
                        draft = service.preset()
                        key = ""
                        status = null
                    }
                }) { Text((if (draft.service == service) "✓ " else "") + service.label, color = palette.content) }
            }
        }
        Field("生图接口地址", draft.baseUrl, onChange = {
            val previous = draft.secretName()
            draft = draft.copy(baseUrl = it)
            if (previous != draft.secretName()) key = ""
            status = null
        }, keyboardType = KeyboardType.Uri)
        HttpPermissionControl(draft.baseUrl)
        Field("生图模型", draft.model, onChange = { draft = draft.copy(model = it); status = null })
        SecretKeyField(key, { key = it; status = null }, hasKey, secret.orEmpty(), label = "生图 API Key")
        TextButton(enabled = !saving, onClick = {
            val config = draft
            val credential = key
            scope.launch {
                saving = true
                status = null
                try {
                    val ready = vm.saveImageGeneration(config, credential)
                    key = ""
                    status = if (ready) "生图配置已保存。试着在私聊说「帮我画一张雨夜里的书店」。" else "配置已保存，还需要填写生图 API Key。"
                } catch (e: CancellationException) { throw e }
                catch (e: IllegalArgumentException) { status = e.message ?: "请检查生图配置。" }
                catch (_: Exception) { status = "生图配置未能保存，请重试。" }
                finally { saving = false }
            }
        }) { Text(if (saving) "正在保存…" else "保存生图配置", color = palette.content) }
        status?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp) }
    }
}
