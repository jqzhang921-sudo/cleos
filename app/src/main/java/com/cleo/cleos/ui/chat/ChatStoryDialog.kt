package com.cleo.cleos.ui.chat

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.LoreActivation
import com.cleo.cleos.data.RoleplayScene
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

@Composable
internal fun ChatStoryDialog(
    state: ChatUiState,
    draft: String,
    loreAvailable: Boolean,
    onDismiss: () -> Unit,
    preview: suspend (String, String) -> LoreActivation.Result?,
    save: suspend (Boolean, Boolean, RoleplayScene) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var auto by rememberSaveable(state.conversationId) { mutableStateOf(state.autoLore) }
    var roleplay by rememberSaveable(state.conversationId) { mutableStateOf(state.roleplay) }
    var location by rememberSaveable(state.conversationId) { mutableStateOf(state.scene.location) }
    var relationship by rememberSaveable(state.conversationId) { mutableStateOf(state.scene.relationship) }
    var progress by rememberSaveable(state.conversationId) { mutableStateOf(state.scene.progress) }
    var result by remember { mutableStateOf<LoreActivation.Result?>(null) }
    var loading by remember { mutableStateOf(false) }
    var saving by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text("角色扮演与世界书") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SceneSwitch("角色扮演", roleplay) { roleplay = it; result = null }
                if (roleplay) {
                    Text("地点、关系和剧情进度只供这段对话使用。", fontSize = 13.sp)
                    SceneField("场景地点", location, RoleplayScene.LOCATION_MAX) { location = it; result = null }
                    SceneField("角色关系", relationship, RoleplayScene.RELATIONSHIP_MAX) { relationship = it }
                    SceneField("剧情进度", progress, RoleplayScene.PROGRESS_MAX, lines = 3) { progress = it }
                }
                SceneSwitch("自动带入世界书", auto) { auto = it; result = null }
                if (auto) {
                    Text("回复前匹配最近 ${LoreActivation.DEPTH} 条文字消息和场景地点，也会带入常驻设定。", fontSize = 13.sp)
                    if (loreAvailable) TextButton(enabled = !loading, onClick = {
                        scope.launch {
                            loading = true
                            error = null
                            try { result = preview(draft, location.takeIf { roleplay }.orEmpty()) }
                            catch (e: CancellationException) { throw e }
                            catch (_: Exception) { error = "读取设定失败，请再试" }
                            finally { loading = false }
                        }
                    }) { Text(if (loading) "正在匹配…" else "预览下一轮命中") }
                    else Text("请先开启这位 TA 的「查设定」工具。", fontSize = 13.sp)
                    result?.let { matches ->
                        if (matches.included.isEmpty()) Text("目前没有带入的设定", fontSize = 13.sp)
                        for ((match) in matches.included) {
                            val reason = match.keyword?.let { "命中「$it」" } ?: "常驻"
                            val extra = match.secondary.joinToString("、").takeIf { it.isNotEmpty() }?.let { " · 辅助词 $it" }.orEmpty()
                            Text("${match.entry.title} · $reason$extra", fontSize = 13.sp)
                        }
                        if (matches.overBudget.isNotEmpty()) {
                            Text("${matches.overBudget.size} 条命中超出本轮篇幅上限", fontSize = 12.sp)
                        }
                    }
                }
                error?.let { Text(it, fontSize = 13.sp) }
            }
        },
        confirmButton = {
            TextButton(enabled = !saving && !state.replying, onClick = {
                scope.launch {
                    saving = true
                    error = null
                    try {
                        save(auto, roleplay, RoleplayScene(location, relationship, progress))
                        onDismiss()
                    } catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "设置没有保存，请再试" }
                    finally { saving = false }
                }
            }) { Text(if (saving) "正在保存…" else "保存") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text("取消") } },
    )
}

@Composable
private fun SceneSwitch(label: String, checked: Boolean, change: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().toggleable(checked, role = Role.Switch, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(label, Modifier.weight(1f), fontWeight = FontWeight.Medium)
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun SceneField(label: String, value: String, limit: Int, lines: Int = 1, change: (String) -> Unit) {
    OutlinedTextField(value, { change(it.take(limit)) }, label = { Text(label) }, minLines = lines,
        modifier = Modifier.fillMaxWidth())
}
