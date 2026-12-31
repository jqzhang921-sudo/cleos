package com.cleo.cleos.ui.settings

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import com.cleo.cleos.ui.chat.ChatBubbleSurface
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.AppSettings
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.wallpaper.StudioPaper
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ai.ApiMessage
import com.cleo.cleos.ai.ChatEvent
import kotlinx.coroutines.*

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LookStudio(vm: SettingsViewModel, settings: AppSettings) {
    val palette = LocalGlassPalette.current
    val resolver = LocalContext.current.contentResolver
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.useVideo { resolver.openInputStream(uri) }
    }
    val live = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.useVideo(photo = true) { resolver.openInputStream(uri) }
    }
    Section("外观工坊") {
        key(vm.companionId) { ThemeDesigner(vm) }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Chip("选实况照片", false) {
                if (!vm.wallpaperBusy) live.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }
            Chip("选视频壁纸", false) {
                if (!vm.wallpaperBusy) pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.VideoOnly))
            }
            if (vm.canUndoLook) Chip("撤回切换", false) { if (!vm.wallpaperBusy) vm.undoBubblePreset() }
        }
        Text("支持内嵌视频的实况原图，限 64 MB、4K 以内。默认静音，通话时显示封面。若相册只提供静态图，请先导出视频。",
            color = palette.contentSecondary, fontSize = 12.sp)
        if (settings.wallpaper?.startsWith("motion-") == true) {
            ExplainedSwitch("播放壁纸声音", "开启后会和其他声音同时播放", null, settings.wallpaperSound, vm::wallpaperAudio)
        }
        vm.wallpaperError?.let { Text(it, color = palette.error, fontSize = 13.sp) }
        BubblePresetsEditor(settings.bubblePresets.filter { it.look != null }, vm, full = true)
    }
}

@Composable
private fun ThemeDesigner(vm: SettingsViewModel) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val palette = LocalGlassPalette.current
    val id = vm.companionId
    var idea by remember { mutableStateOf("") }
    var draft by remember { mutableStateOf<StudioPaper?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var task by remember { mutableStateOf<Job?>(null) }
    Text("请 ${vm.aiName.ifBlank { "TA" }} 设计主题", color = palette.content, fontSize = 16.sp)
    Text("留空收一份惊喜。每次设计会调用当前聊天模型，发送 TA 的名字和你的描述，不附聊天记录。",
        color = palette.contentSecondary, fontSize = 12.sp)
    Field("想要什么氛围？比如月光下的海", idea, { idea = it.take(240) })
    if (task != null) {
        Chip("正在调色 · 取消", false) { task?.cancel() }
    } else {
        Chip(if (draft == null) "请 TA 设计" else "再设计一款", true) {
            val request = idea.trim().ifBlank { "送我一款你喜欢的主题，给我一个惊喜。" }
            error = null
            task = scope.launch {
                try {
                    val paper = withTimeout(90000L) {
                        val ta = checkNotNull(c.db.companions().get(id))
                        val endpoint = c.chatClient.endpoint(ta.apiBaseUrl,ta.apiModel,c.secrets)
                        if (endpoint == null) {
                            error = "请先为当前 TA 配置聊天模型和密钥。"
                            return@withTimeout null
                        }
                        val prompt = """你是${ta.name}，为对方设计协调、易读的聊天主题。只回复一个 JSON 对象。
                            title 是 2 到 8 字的中文主题名。scene 从 sea 海浪、stars 星夜、petals 花瓣、hills 山丘中选择一个英文值。
                            其余六个字段都用 #RRGGBB 字符串。sky 天空渐变到 mist 薄雾，hill 远景，light 发光天体与点缀，
                            mine 对方的气泡，theirs 你的气泡。气泡彼此可区分，选浅色或深色以便配黑字或白字。""".trimIndent()
                        val reply = StringBuilder()
                        c.chatClient.stream(endpoint, listOf(ApiMessage("system",prompt),ApiMessage("user",request)),
                            thinking = ta.deepThinking).collect {
                            if (it is ChatEvent.Delta) {
                                reply.append(it.text)
                                check(reply.length <= 6000)
                            }
                        }
                        StudioPaper.parse(reply.toString())
                    }
                    if (paper != null) draft = paper
                } catch (e: Exception) {
                    currentCoroutineContext().ensureActive()
                    error = "没能生成可用的主题，请检查模型配置或换个描述重试。"
                } finally { task = null }
            }
        }
    }
    error?.let { Text(it, color = palette.error, fontSize = 13.sp) }
    draft?.let { paper ->
        key(paper) {
            val thumb by produceState<androidx.compose.ui.graphics.ImageBitmap?>(null) {
                value = withContext(Dispatchers.Default) { paper.render(420).asImageBitmap() }
            }
            thumb?.let { image ->
                val preset = remember { paper.preset() }
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Box(Modifier.width(216.dp).aspectRatio(1080f / 2340f).clip(RoundedCornerShape(20.dp))) {
                        Image(image, paper.title, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        Column(Modifier.fillMaxSize().padding(20.dp), verticalArrangement = Arrangement.Center) {
                            ChatBubbleSurface(theme = preset.taTheme, background = preset.taBackground,
                                decoration = preset.decoration) { Text("送给你的「${paper.title}」", color = it) }
                            Spacer(Modifier.height(16.dp))
                            ChatBubbleSurface(Modifier.align(Alignment.End), mine = true, theme = preset.myTheme,
                                background = preset.myBackground, decoration = preset.decoration) {
                                Text("收到啦 ✦", color = it)
                            }
                        }
                    }
                }
                Text("先在「我的主题」保存喜欢的旧搭配，换上后也可以撤回。", color = palette.contentSecondary, fontSize = 12.sp)
                if (task == null && !vm.wallpaperBusy) Chip("换上「${paper.title}」", true) {
                    vm.useStudioPaper(paper)
                    draft = null
                }
            }
        }
    }
}
