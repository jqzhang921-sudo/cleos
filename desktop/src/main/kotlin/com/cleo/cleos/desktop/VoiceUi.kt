package com.cleo.cleos.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private data class VoiceProviderPreset(val name: String, val baseUrl: String, val model: String)

private val BuiltinVoicePresets = listOf(
    VoiceProviderPreset("硅基流动 SenseVoice", "https://api.siliconflow.cn/v1", "FunAudioLLM/SenseVoiceSmall"),
    VoiceProviderPreset("OpenAI Whisper", "https://api.openai.com/v1", "whisper-1"),
    VoiceProviderPreset("Groq Whisper", "https://api.groq.com/openai/v1", "whisper-large-v3-turbo"),
)

@Composable
internal fun VoiceDraftView(vm: DesktopController) {
    val colors = LocalCleosColors.current
    val recording = vm.recorder.state

    if (recording.active) {
        Row(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.accentSoft)
                .border(1.dp, colors.accent.copy(alpha = 0.25f), RoundedCornerShape(8.dp))
                .padding(horizontal = 12.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.size(8.dp).clip(CircleShape).background(colors.error))
            Text(
                if (recording.finishing) "正在保存录音…" else "正在录音 ${recording.seconds}s / 120s",
                Modifier.weight(1f),
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                color = colors.ink,
            )
            CompactVoiceAction("结束录音", enabled = !recording.finishing, primary = true) { vm.stopRecording() }
            CompactVoiceAction("取消录音", enabled = !recording.finishing) { vm.stopRecording(true) }
        }
    }

    vm.selected.draftVoice?.let { voice ->
        val playingThis = vm.audio.state.file == voice.file && vm.audio.state.playing && !vm.audio.state.paused
        Column(
            Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(colors.cardBg)
                .border(1.dp, colors.border, RoundedCornerShape(8.dp))
                .padding(horizontal = 10.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Text(
                    "待发送语音 · %.1f 秒".format(voice.millis / 1000.0),
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.ink,
                    modifier = Modifier.weight(1f),
                )
                CompactVoiceAction(
                    label = if (playingThis) "暂停试听" else "试听录音",
                    enabled = !vm.transcribing,
                ) { vm.audio.toggle(vm.store.directory, voice.file) }
                CompactVoiceAction(
                    label = if (vm.transcribing) "取消转写" else "转写录音",
                    primary = voice.transcript.isNullOrBlank() && !vm.transcribing,
                ) { if (vm.transcribing) vm.cancelTranscription() else vm.transcribeVoice() }
                CompactVoiceAction(
                    label = "移除录音",
                    enabled = !vm.mediaBusy && vm.busyThread == null,
                ) { vm.removeVoice() }
            }

            if (vm.audio.state.file == voice.file && vm.audio.state.error.isNotBlank()) {
                Text(vm.audio.state.error, fontSize = 11.sp, color = colors.error)
            }

            BasicTextField(
                value = voice.transcript.orEmpty(),
                onValueChange = vm::voiceTranscript,
                enabled = !vm.transcribing,
                textStyle = TextStyle(color = colors.ink, fontSize = 13.sp, lineHeight = 19.sp),
                cursorBrush = SolidColor(colors.accent),
                maxLines = 3,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 32.dp, max = 72.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(colors.inputBg)
                    .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                    .padding(horizontal = 10.dp, vertical = 6.dp)
                    .semantics { contentDescription = "语音转写文字" },
                decorationBox = { inner ->
                    Box(contentAlignment = Alignment.CenterStart) {
                        if (voice.transcript.isNullOrEmpty()) {
                            Text(
                                if (vm.transcribing) "正在转写录音，原音频保留在本地…"
                                else "点击「转写录音」生成文字，或直接在此填写语音对应的文字…",
                                fontSize = 12.sp,
                                color = colors.subtle,
                            )
                        }
                        inner()
                    }
                },
            )
        }
    }
}

@Composable
private fun CompactVoiceAction(
    label: String,
    enabled: Boolean = true,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val bg = when {
        !enabled -> colors.border.copy(alpha = 0.35f)
        primary -> colors.accent
        else -> colors.inputBg
    }
    val fg = when {
        !enabled -> colors.subtle
        primary -> colors.onAccent
        else -> colors.ink
    }
    Box(
        Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(bg)
            .border(1.dp, if (primary && enabled) colors.accent else colors.border, RoundedCornerShape(6.dp))
            .then(if (enabled) Modifier.pointerHoverIcon(HandCursor).clickable(onClick = onClick) else Modifier)
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, fontSize = 11.sp, color = fg, fontWeight = if (primary) FontWeight.Medium else FontWeight.Normal)
    }
}

@Composable
internal fun VoiceSettingsDialog(vm: DesktopController, close: () -> Unit) {
    val colors = LocalCleosColors.current
    val saved = vm.data.transcription
    var base by remember { mutableStateOf(saved.baseUrl) }
    var model by remember { mutableStateOf(saved.model) }
    var key by remember { mutableStateOf("") }
    var remove by remember { mutableStateOf(false) }
    var http by remember { mutableStateOf(saved.allowHttp) }
    var confirmHttp by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = close,
        shape = RoundedCornerShape(14.dp),
        containerColor = colors.workspaceBg,
        title = { Text("语音转文字", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.ink) },
        text = {
            Column(
                Modifier
                    .widthIn(min = 340.dp, max = 520.dp)
                    .heightIn(max = 480.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "使用兼容 /audio/transcriptions 的识别服务。只有点击「转写录音」才上传该段音频，Key 独立加密保存。",
                    fontSize = 12.sp,
                    lineHeight = 19.sp,
                    color = colors.muted,
                )
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    BuiltinVoicePresets.forEach { preset ->
                        val active = base.trim() == preset.baseUrl
                        FilterChip(
                            selected = active,
                            onClick = {
                                base = preset.baseUrl
                                model = preset.model
                                http = false
                            },
                            label = { Text(preset.name, fontSize = 11.sp) },
                        )
                    }
                }
                OutlinedTextField(
                    base,
                    { base = it; http = false },
                    Modifier.fillMaxWidth().semantics { contentDescription = "转写接口地址" },
                    label = { Text("接口基础地址（含 /v1 等版本路径）") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    model,
                    { model = it },
                    Modifier.fillMaxWidth().semantics { contentDescription = "转写模型名" },
                    label = { Text("识别模型名") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                )
                OutlinedTextField(
                    key,
                    { key = it },
                    Modifier.fillMaxWidth().semantics { contentDescription = "转写 API Key" },
                    label = { Text(if (vm.hasVoiceKey()) "API Key（留空保留已存语音 Key）" else "API Key") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    shape = RoundedCornerShape(8.dp),
                )
                if (vm.hasVoiceKey()) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(remove, { remove = it })
                        Text("移除这个语音接口已存的 Key", fontSize = 12.sp, color = colors.ink)
                    }
                }
                if (base.trim().startsWith("http://", true)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Switch(
                            http,
                            { if (it) confirmHttp = true else http = false },
                            Modifier.semantics { contentDescription = "允许转写 HTTP" },
                        )
                        Text("允许这个语音接口使用 HTTP", fontSize = 12.sp, color = colors.ink)
                    }
                }
                if (vm.notice.isNotBlank()) {
                    Text(vm.notice, color = colors.error, fontSize = 12.sp)
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (vm.configureVoice(TranscriptionSettings(base.trim(), model.trim(), http), key, remove)) close() },
                shape = RoundedCornerShape(8.dp),
            ) { Text("保存语音配置") }
        },
        dismissButton = {
            TextButton(close, shape = RoundedCornerShape(8.dp)) { Text("取消") }
        },
    )
    if (confirmHttp) {
        AlertDialog(
            onDismissRequest = { confirmHttp = false },
            shape = RoundedCornerShape(14.dp),
            containerColor = colors.workspaceBg,
            title = { Text("允许明文传输？") },
            text = { Text("HTTP 会明文传输录音和 API Key。仅在你信任的网络和服务上使用；确认只对这里填写的语音接口生效。") },
            confirmButton = { TextButton({ http = true; confirmHttp = false }) { Text("了解风险，允许") } },
            dismissButton = { TextButton({ confirmHttp = false }) { Text("取消") } },
        )
    }
}
