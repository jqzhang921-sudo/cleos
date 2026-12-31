package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.CrashLog
import com.cleo.cleos.R
import com.cleo.cleos.Releases
import com.cleo.cleos.ai.QwenCloud
import com.cleo.cleos.ai.Voice
import com.cleo.cleos.ai.VoicePreset
import com.cleo.cleos.data.GlassMode
import com.cleo.cleos.data.MessageTranslationRules
import com.cleo.cleos.data.PatRecord
import com.cleo.cleos.data.Pats
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.chat.ChatType
import com.cleo.cleos.ui.chat.PatDialog
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** How the person is called, how much of the conversation goes along, and the avatars beside messages. */
@Composable
internal fun ChatPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()

    Section("你") {
        Field("你的名字", vm.userName, { vm.userName = it })
    }
    ListCard("TA 的名字") {
        Field("昵称", vm.aiName, { vm.aiName = it })
        Field("备注名（选填）", vm.chatRemark, { if (it.codePointCount(0, it.length) <= 32) vm.chatRemark = it })
        Text("昵称是 TA 的名字。备注只在你这边显示，最多 32 个字，清空后显示昵称。",
            color = palette.contentSecondary, fontSize = 13.sp)
    }

    ListCard("输入") {
        ExplainedSwitch(
            "回车发送", "在私聊和群聊中按回车发送消息", null,
            settings.enterToSend, vm::setEnterToSend,
        )
    }

    ListCard("对话样式") {
        ExplainedSwitch(
            "单边气泡", "保留我的气泡，TA 的文字直接显示",
            "适用于所有私聊。思考和工具进度以小字显示，点开看详情。灵感和造物铺满回复区，网页作品还可放大。回复下方可复制、朗读或引用。",
            settings.plainReplies, vm::setPlainReplies,
        )
    }

    ListCard("工具调用") {
        ExplainedSwitch(
            "限制连续工具调用",
            if (settings.toolLimitEnabled) "每次回复最多 ${settings.toolRounds} 轮，到上限后尝试用文字收尾"
            else "由 TA 决定何时结束，可能增加等待时间和 API 费用",
            "适用于私聊、主动消息、通话和群聊中每位 TA 的单次回复。一次请求里同时调用多个工具算一轮。关闭后仍会在连续重复调用或达到 100 轮时尝试收尾，已有权限与超时限制不变。",
            settings.toolLimitEnabled, vm::setToolLimitEnabled,
        )
        if (settings.toolLimitEnabled) {
            val presets = mapOf(5 to "节省", 10 to "标准", 20 to "增强")
            var custom by remember { mutableStateOf(settings.toolRounds !in presets) }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                presets.forEach { (rounds, name) ->
                    Chip("$name $rounds 轮", !custom && settings.toolRounds == rounds) {
                        custom = false
                        vm.setToolRounds(rounds)
                    }
                }
                Chip("自定义", custom) { custom = true }
            }
            if (custom) {
                var rounds by remember(settings.toolRounds) { mutableStateOf(settings.toolRounds) }
                Text("每次最多 $rounds 轮（1～50）", color = palette.content, fontSize = 14.sp)
                Slider(value = rounds.toFloat(), onValueChange = { rounds = it.roundToInt() },
                    valueRange = 1f..50f, steps = 48, onValueChangeFinished = { vm.setToolRounds(rounds) })
            }
        } else {
            Text("工具可能连续运行很久。发现 TA 反复操作时，请点停止。", color = palette.contentSecondary, fontSize = 13.sp)
        }
    }

    Section("TA 记得多少") {
        Text("近期原文保留量 · ${vm.historySize} 条", color = palette.content, fontSize = 14.sp)
        Slider(
            value = vm.historySize.toFloat(),
            onValueChange = { vm.historySize = (it / 10f).roundToInt() * 10 },
            valueRange = 10f..400f,
            steps = 38,
        )
        ExpandableHint(
            "整理前情提要之前，会多带一批近期原文。更早的消息会用前情提要带上，在聊天分界处可以查看或编辑。原样带得越多，每次请求的输入 token 通常也越多。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 17.sp,
        )
    }

    Section("字号") {
        val type = ChatType(settings.chatTextSize)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ChatType.SIZES.forEach { size ->
                val label = when (size) {
                    14 -> "小"
                    15 -> "标准"
                    16 -> "大"
                    else -> "特大"
                }
                Chip("$label $size", selected = settings.chatTextSize == size) { vm.setChatTextSize(size) }
            }
        }
        // What a bubble looks like at that size.
        GlassSurface(
            style = palette.bubble,
            shape = GlassShape.Rounded(20.dp),
            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
        ) {
            Text("今天也辛苦啦。晚饭吃了吗？我刚才还在想，要不要提醒你早点睡。", color = palette.content, style = type.body)
        }
    }

    Section("消息间距") { MessageSpacingControls(settings.messageSpacing, vm::setMessageSpacing) }

    ListCard("消息排版") {
        ExplainedSwitch("公式与基础排版", "显示数学公式、加粗、列表和代码", "默认开启，只改变显示，不改写聊天记录。兼容常见 LaTeX 文字颜色、粗体和三档字号，中文也能显示。回复生成时先显示原文，完成后排版；公式点开可左右查看，长按消息仍可复制原文。不支持的公式保留原样。", settings.messageRichText, vm::setMessageRichText)
        if (settings.messageRichText) {
            ExplainedSwitch("允许文字颜色", "默认关闭，文字跟随当前主题", "开启后显示消息中明确指定的颜色，并调整为适合当前主题的深浅。不执行网页或脚本，不加载远程字体、图片；不改变模型设置或用量。", settings.messageColors, vm::setMessageColors)
        }
    }

    ListCard("聊天标题") {
        ExplainedSwitch(
            "隐藏模型名称", "只在私聊标题里显示 TA 的名字", null,
            settings.hideChatModelName, vm::setHideChatModelName,
        )
    }

    ListCard("消息翻译") {
        ExplainedSwitch(
            "自动翻译对方消息",
            "翻译私聊和群聊的新消息，译文显示在原文下方",
            "开启后，每条新消息的文字会单独发给对应 TA 配置的模型进行翻译，可能产生接口用量。译文保存在本机。",
            settings.autoTranslateMessages, vm::setAutoTranslateMessages,
        )
        MessageTranslationLanguage(settings.messageTranslationLanguage, vm::setMessageTranslationLanguage)
    }

    ListCard("用量显示") {
        ExplainedSwitch(
            "显示 Token 与缓存用量",
            "在 TA 的回复下显示用量和费用，点开看明细",
            "开启后可查看 Token、缓存与思考用量。费用优先显示接口返回的金额，也可以在「模型」里填写每 100 万 Token 的单价来估算。旧消息已记录的用量也可查看。",
            settings.showTokenUsage,
        ) { vm.setShowTokenUsage(it) }
    }

    ListCard("思考卡片") {
        ExplainedSwitch(
            "显示思考卡片",
            "与工具记录一起收起，点开查看思考内容",
            "接口返回的思考内容会与这一轮的工具记录合在小玻璃按钮里，不显示用时，也不会自动展开。材质跟随玻璃实验室的「卡片」。关掉只隐藏思考部分，工具记录仍可查看，不改变模型的深度思考设置。" +
                "想过什么也照旧存在聊天记录里，随时打开这个开关就能重新看到。",
            settings.showThought,
        ) { vm.setShowThought(it) }
    }

    // Moved here from the home page, where they sat among the TA's things.
    ListCard("头像") {
        Text("聊天头像形状", color = palette.content)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Chip("圆形", !settings.squareChatAvatars) { vm.setSquareChatAvatars(false) }
            Chip("方形", settings.squareChatAvatars) { vm.setSquareChatAvatars(true) }
        }
        RowDivider(inset = 0.dp)
        ExplainedSwitch("聊天里显示头像", "消息旁边放上各自的头像", null, settings.chatAvatars) { vm.setChatAvatars(it) }
        ExplainedSwitch("默认展开语音文字", "关闭时显示紧凑语音条，长按选择“语音转文字”展开；展开或收起都不影响播放", null, settings.expandVoiceText, vm::setExpandVoiceText)
        if (settings.chatAvatars) {
            RowDivider(inset = 0.dp)
            ExplainedSwitch(
                "每条都显示",
                "像微信那样每条消息都带头像",
                "像微信那样每条消息都带头像；关着时，连着的几条只在最后一条旁边放一个。",
                settings.avatarEachMessage,
            ) { vm.setAvatarEachMessage(it) }
        }
    }

    // 拍一拍: a double tap on an avatar says it, and the long press in the chat opens the very
    // same dialog — here as well, since a double tap is not a thing anyone is told to try.
    ListCard("拍一拍") {
        var editing by remember { mutableStateOf(false) }
        val said = Pats.line(PatRecord(Pats.AI, 1, settings.patVerb, settings.patSuffix), vm.aiName)
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("双击头像拍一下", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                ExpandableHint(
                    "现在拍出来是「$said」。TA 不会为它单独回话，下次你说话时才知道。",
                    color = palette.contentSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                )
            }
            Spacer(Modifier.width(8.dp))
            Chip("改一改", selected = false) { editing = true }
        }
        RowDivider(inset = 0.dp)
        ExplainedSwitch("拍的时候震一下", "拍一下时手机跟着轻轻震一下", null, settings.patBuzz) { vm.setPatBuzz(it) }
        if (editing) {
            PatDialog(
                aiName = vm.aiName,
                verb = settings.patVerb,
                suffix = settings.patSuffix,
                buzz = settings.patBuzz,
                onSave = { verb, suffix, buzz ->
                    vm.setPat(verb, suffix, buzz)
                    editing = false
                },
                onDismiss = { editing = false },
            )
        }
    }
}

@Composable
private fun MessageTranslationLanguage(language: String, onSelect: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Chip("翻译语言 · ${MessageTranslationRules.languages.getValue(language)}", selected = false) { open = true }
    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text("自动翻译语言") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    MessageTranslationRules.languages.forEach { (code, name) ->
                        TextButton(
                            onClick = { onSelect(code); open = false },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(if (code == language) "✓ $name" else name)
                        }
                    }
                }
            },
            confirmButton = { TextButton({ open = false }) { Text("取消") } },
        )
    }
}

/** The service a voice message is turned into words by, before the TA reads it. */
@Composable
internal fun VoiceInputPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    val hasVoiceKey by vm.hasVoiceKey.collectAsStateWithLifecycle()
    Section("转文字的服务") {
        ExpandableHint(
            "在聊天里按住输入框右边的话筒说话，松开就发，往上滑再松开是取消。语音先转成文字再给 TA 看，" +
                "所以要接一个转文字的服务，和聊天的模型分开选。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Voice.presets.forEach { p ->
                Chip(p.name, selected = vm.voiceBaseUrl.trimEnd('/') == p.baseUrl) { vm.applyVoicePreset(p) }
            }
        }
        Field("接口地址", vm.voiceBaseUrl, { vm.voiceBaseUrl = it }, keyboardType = KeyboardType.Uri)
        if (Voice.usesDeepSeek(vm.voiceBaseUrl)) {
            ExpandableHint("DeepSeek 会自动识别语种，录音会发到 DeepSeek 转写，按音频时长计费。",
                color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        } else {
            Field("模型", vm.voiceModel, { vm.voiceModel = it })
            val qwen = QwenCloud.chatBase(vm.voiceBaseUrl)
            if (qwen != null) {
                val qwenModels = listOf(
                    QwenCloud.ASR to "Qwen3 ASR Flash",
                    QwenCloud.AUDIO_ASR to "Qwen Audio 3.1 ASR",
                    QwenCloud.EARLIER_AUDIO_ASR to "Qwen Audio 3.0 ASR",
                )
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    qwenModels.filter { (id, _) -> QwenCloud.supportsAsr(qwen, id) }.forEach { (id, label) ->
                        Chip(label, selected = vm.voiceModel == id) { vm.applyVoicePreset(VoicePreset(label, vm.voiceBaseUrl, id)) }
                    }
                }
                ExpandableHint("填对应地域的千问云 Key。同一个地址可以和聊天共用 Key，录音会发到千问做语音转写。")
            }
        }
        SecretKeyField(
            value = vm.voiceKeyInput,
            onValueChange = { vm.voiceKeyInput = it },
            hasSavedKey = hasVoiceKey,
            contextKey = vm.voiceBaseUrl,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (vm.voiceKeyInput.isNotBlank()) Chip("保存 Key", selected = true) { vm.saveVoiceKey() }
            if (vm.voiceBaseUrl.isNotBlank()) Chip(if (vm.voiceTesting) "正在试…" else "试一下", selected = false) { vm.testVoice() }
        }
        Text(
            if (hasVoiceKey) "这个地址的 Key 已经有了。" else "聊天用的也是同一个接口地址，就可以共用 Key。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        vm.voiceResult?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }
}

/** The wallpaper, the glass over it, and the colour of the person's own bubbles. */
@Composable
internal fun LookPage(vm: SettingsViewModel, onOpenLab: () -> Unit, onOpenBubbleLab: () -> Unit) {
    val palette = LocalGlassPalette.current
    val settings by vm.settings.collectAsStateWithLifecycle()
    val wallpaperPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) vm.setWallpaper(uri)
    }

    LookStudio(vm, settings)
    Section("壁纸") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            Chip(if (vm.wallpaperBusy) "正在换…" else "换壁纸", selected = false) {
                if (!vm.wallpaperBusy) {
                    wallpaperPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
            }
            if (settings.wallpaper != null) Chip("用回默认", selected = false) { vm.resetWallpaper() }
        }
    }

    Section("玻璃") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("跟随壁纸", selected = settings.glassMode == GlassMode.Auto) { vm.setGlassMode(GlassMode.Auto) }
            Chip("浅色", selected = settings.glassMode == GlassMode.Light) { vm.setGlassMode(GlassMode.Light) }
            Chip("深色", selected = settings.glassMode == GlassMode.Dark) { vm.setGlassMode(GlassMode.Dark) }
        }
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(interactionSource = null, indication = null, onClickLabel = "打开", onClick = onOpenLab),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("玻璃实验室", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text("拖一块玻璃，看每个参数在做什么", color = palette.contentSecondary, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }

    Section("气泡") {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClick = onOpenBubbleLab), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text("气泡实验室", color = palette.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                val choices = com.cleo.cleos.ui.chat.BubbleThemes.choices.toMap()
                Text("我：${choices[settings.myBubbleTheme] ?: "默认玻璃"} · TA：${choices[settings.taBubbleThemes[vm.companionId.toString()]] ?: "默认玻璃"}",
                    color = palette.contentSecondary, fontSize = 12.sp)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }
}

/** Backups out and back in, and memory in from anywhere else. */
@Composable
internal fun DataPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    var pendingRestore by remember { mutableStateOf<Uri?>(null) }
    var confirmUndo by remember { mutableStateOf(false) }
    val exportPicker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) vm.exportBackup(uri)
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pendingRestore = uri
    }
    val memoryPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.importMemoryFile(uri)
    }
    val deepSeekPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.previewDeepSeek(uri)
    }

    Section("备份") {
        ExpandableHint(
            "把每个 TA、聊天、日记、信、记忆、收藏、待办、专注记录、表情包、图片和语音打包成一个文件。换手机、重装之前先导出一份。API Key 不会导出。未结束的专注会保存为中断记录。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip(if (vm.backupBusy) "正在处理…" else "导出备份", selected = false) {
                if (!vm.backupBusy && !vm.memoryBusy && !vm.desktopTransfer.busy) exportPicker.launch("cleos-备份-${java.time.LocalDate.now()}.zip")
            }
            Chip("从备份恢复", selected = false) {
                if (!vm.backupBusy && !vm.memoryBusy && !vm.desktopTransfer.busy) restorePicker.launch(arrayOf("application/zip", "application/octet-stream"))
            }
        }
        if (vm.canUndoRestore) {
            Chip("撤销上次恢复", selected = false) { confirmUndo = true }
        }
    }

    DesktopTransferSection(vm.desktopTransfer,vm.backupBusy || vm.memoryBusy)

    Section("从别的 app 搬过来") {
        Chip("导入 DeepSeek 聊天", selected = false) {
            if (!vm.memoryBusy && !vm.backupBusy && !vm.desktopTransfer.busy) deepSeekPicker.launch(arrayOf("*/*"))
        }
        ExpandableHint(
            "选一个文件，四样都认：角色卡（PNG 图片卡也认；一张新开一个 TA，文件里几张就开几个，别的东西都归第一个）、" +
                "世界书（进「设定」，聊天时 TA 自己去查）、记忆库、历史聊天（支持 Operit JSON、Chatbox V3 ZIP、Polaris ZIP 或单聊 JSON 的文字，归当前 TA）。也可以只搬记忆：" +
                "JSON、纯文本、Markdown、Word（.docx）都行，一段或一行一件，「名字: 内容」拆成两半。Word 只读取正文和表格文字，普通截图需要先提取文字。" +
                "记忆同名的并进已有那件，缺的细节补上；一类最多记 ${com.cleo.cleos.ai.MemoryKinds.PER_KIND} 件，多的放进「设定」；设定里已经有的条目不会重复进来。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        // Any type: a file passed along through a chat app often comes back without a JSON type.
        Chip(if (vm.memoryBusy) "正在导入…" else "选个文件", selected = false) {
            if (!vm.memoryBusy && !vm.backupBusy && !vm.desktopTransfer.busy) memoryPicker.launch(arrayOf("*/*"))
        }
        vm.memoryMessage?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }
    vm.deepSeekPreview?.let { DeepSeekImportDialog(it, vm::closeDeepSeekPreview, vm::importDeepSeek) }

    vm.backupMessage?.let { message ->
        Section(null) { Text(message, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }

    pendingRestore?.let { uri ->
        AlertDialog(
            onDismissRequest = { pendingRestore = null },
            title = { Text("用这份备份替换现在的内容？") },
            text = {
                Text("现在的 TA、聊天、日记、信、记忆、收藏和待办会被备份里的内容替换掉。恢复之前会自动把现在的留一份，恢复完可以撤销。")
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingRestore = null
                    vm.restoreBackup(uri)
                }) { Text("恢复") }
            },
            dismissButton = { TextButton(onClick = { pendingRestore = null }) { Text("取消") } },
        )
    }

    if (confirmUndo) {
        AlertDialog(
            onDismissRequest = { confirmUndo = false },
            title = { Text("撤销上次恢复？") },
            text = { Text("回到恢复之前的 TA、聊天、日记和待办。恢复之后新写的会没有。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmUndo = false
                    vm.undoRestore()
                }) { Text("撤销") }
            },
            dismissButton = { TextButton(onClick = { confirmUndo = false }) { Text("取消") } },
        )
    }
}

/**
 * The WeChat code to pay the developer through. A phone can't scan its own screen, so the code
 * can be kept in the gallery, and picked from there in WeChat's scanner.
 */
@Composable
private fun TipDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var said by remember { mutableStateOf<String?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("请开发者喝杯奶茶") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Image(
                    painterResource(R.drawable.tip_qr),
                    contentDescription = "微信收款码",
                    contentScale = ContentScale.Fit,
                    modifier = Modifier.fillMaxWidth().heightIn(max = 400.dp),
                )
                Text(
                    said ?: "在这台手机上付的话：先存到相册，再打开微信「扫一扫」，点右上角的相册选这张图。",
                    fontSize = 13.sp,
                    lineHeight = 19.sp,
                )
            }
        },
        confirmButton = { TextButton(onClick = { scope.launch { said = saveTipCode(context) } }) { Text("存到相册") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("关闭") } },
    )
}

/** Copies the code into the gallery, under Pictures/Cleos; what to tell the person comes back. */
// This drawable-nodpi PNG is copied as encoded bytes, without density scaling or re-encoding.
@android.annotation.SuppressLint("ResourceType")
private suspend fun saveTipCode(context: Context): String = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.Images.Media.DISPLAY_NAME, "Cleos-milk-tea.png")
        put(MediaStore.Images.Media.MIME_TYPE, "image/png")
        put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Cleos")
        // Hidden from the gallery until it is all there.
        put(MediaStore.Images.Media.IS_PENDING, 1)
    }
    val uri = runCatching { resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) }.getOrNull()
        ?: return@withContext "相册没让存。截个图也一样能扫。"
    runCatching {
        resolver.openOutputStream(uri)!!.use { out -> context.resources.openRawResource(R.drawable.tip_qr).use { it.copyTo(out) } }
        resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
        "存好了，在相册的「Cleos」里。打开微信「扫一扫」，点右上角的相册选它就行。"
    }.getOrElse {
        runCatching { resolver.delete(uri, null, null) }
        "没存上（${it.message ?: it.javaClass.simpleName}）。截个图也一样能扫。"
    }
}

/** The version and where new ones are, the last crash when there was one, privacy, and credits. */
@Composable
internal fun AboutPage() {
    val palette = LocalGlassPalette.current
    val context = LocalContext.current
    val c = com.cleo.cleos.ui.common.appContainer()
    val version = remember { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull() }
    var releasesHint by remember { mutableStateOf<String?>(null) }
    val updates = c.updates
    val checkingUpdate by updates.checking.collectAsStateWithLifecycle()
    val updateFeedback by updates.feedback.collectAsStateWithLifecycle()
    var showNotices by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    Section("Cleos ${version.orEmpty()}") {
        Text(
            "新版本都放在蓝奏云上。更新时直接装新的 apk、覆盖安装，聊天记录都还在；别先卸载，卸载会把这台手机上的聊天、" +
                "日记一起清掉。真要重装，先在「数据与备份」里导出一份备份。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Chip(if (checkingUpdate) "正在检查更新…" else "检查更新", selected = false) {
            if (!checkingUpdate) scope.launch { updates.check(manual = true) }
        }
        updateFeedback?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
        Chip("去蓝奏云看新版", selected = false) {
            // The page asks for the code once; it is on the clipboard by then.
            context.getSystemService(ClipboardManager::class.java)
                ?.setPrimaryClip(ClipData.newPlainText("提取码", Releases.CODE))
            releasesHint = "正在找能打开的地址…"
            // On whichever of 蓝奏云's domains still exists: one of them going away stranded every copy of an
            // older version on a page that never loads.
            scope.launch {
                val url = Releases.reachableUrl()
                val opened = runCatching {
                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.isSuccess
                releasesHint = if (opened) {
                    "提取码 ${Releases.CODE} 已经复制好了，页面让输密码时粘贴就行。"
                } else {
                    "没找到能打开网页的浏览器。地址是 $url ，提取码 ${Releases.CODE}（已复制）。"
                }
            }
        }
        releasesHint?.let { Text(it, color = palette.content, fontSize = 13.sp, lineHeight = 19.sp) }
    }

    // For whoever wants to give something back. Only here: nothing in the app ever asks for it.
    var showTip by remember { mutableStateOf(false) }
    Section("请开发者喝杯奶茶") {
        ExpandableHint(
            "Cleos 是一个人做的，一直免费。觉得好用、想请开发者喝杯奶茶的话，可以用微信扫一下。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Chip("看收款码", selected = false) { showTip = true }
    }
    if (showTip) TipDialog { showTip = false }

    var diagnosticHint by remember { mutableStateOf<String?>(null) }
    var diagnosticBusy by remember { mutableStateOf(false) }
    fun copyDiagnostic(pinned: Boolean) {
        if (diagnosticBusy) return
        diagnosticBusy = true
        scope.launch {
            try {
                val report = withContext(Dispatchers.IO) { c.toolDiagnostics.report(pinned) }
                if (report == null) {
                    diagnosticHint = if (pinned) "还没有保留的异常。若刚才出现了问题，可以先点「标记刚才的问题」。" else "还没有记录，正常聊一次后再看。"
                } else {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Cleos 工具诊断", report))
                    diagnosticHint = "复制好了，发送前可以先看一眼。"
                }
            } finally { diagnosticBusy = false }
        }
    }
    Section("工具诊断") {
        ExpandableHint("自动在这台手机上保留最近的精简记录，以及首次接口或 MCP 异常。下次偶发时不用连电脑，在这里复制就行；" +
            "如果没有报错、但 TA 说不能用工具，可以立即标记刚才的问题。",
            color = palette.content, fontSize = 12.sp, lineHeight = 18.sp)
        ExpandableHint("记录模型名、工具名、数量和错误类别；不记录 Key、聊天正文、工具参数或原始响应。只占约 192 KB，循环更新，不自动上传，也不进入备份。异常保留到你清除或重新标记。",
            color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Chip("复制异常记录", selected = false) { copyDiagnostic(true) }
            Chip("复制最近记录", selected = false) { copyDiagnostic(false) }
            Chip("标记刚才的问题", selected = false) {
                if (!diagnosticBusy) {
                    diagnosticBusy = true
                    scope.launch {
                        try {
                            val kept = withContext(Dispatchers.IO) { c.toolDiagnostics.pin(); c.toolDiagnostics.report(true) != null }
                            diagnosticHint = if (kept) "已保留当前现场，可以复制异常记录。" else "还没有记录，正常聊一次后再看。"
                        } finally { diagnosticBusy = false }
                    }
                }
            }
            Chip("清除记录", selected = false) {
                if (!diagnosticBusy) {
                    diagnosticBusy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { c.toolDiagnostics.clear() }
                            diagnosticHint = "已清除；之后会重新记录并捕获首次异常。"
                        } finally { diagnosticBusy = false }
                    }
                }
            }
        }
        diagnosticHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
    }

    // The last crash, to send to whoever makes the app (CrashLog): there only after one.
    var crash by remember { mutableStateOf(CrashLog.read(context)) }
    var crashHint by remember { mutableStateOf<String?>(null) }
    crash?.let { text ->
        Section("上次闪退") {
            Text(
                "Cleos 上次闪退了（${text.lineSequence().first().substringAfter("，").substringBefore(" 闪退")}）。" +
                    "复制下来发给做 App 的人，就能知道是哪里出的错；里面是出错的位置，不是聊天内容，发之前也可以先看一眼。",
                color = palette.content,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("复制闪退记录", selected = false) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Cleos 闪退记录", text))
                    crashHint = "复制好了。"
                }
                Chip("清掉", selected = false) {
                    CrashLog.clear(context)
                    crash = null
                    crashHint = null
                }
            }
            crashHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
        }
    }

    // Something that failed out of sight and was let go of, with the app going on (CrashLog.note).
    var note by remember { mutableStateOf(CrashLog.readNote(context)) }
    var noteHint by remember { mutableStateOf<String?>(null) }
    note?.let { text ->
        Section("后台出错") {
            Text(
                "Cleos 后台有件事没做成（${text.lineSequence().first().substringAfter("，").substringBefore(" 后台出错")}）：" +
                    "App 没有退出，就是那件事被丢下了。复制下来发给做 App 的人，就能知道是哪里出的错；" +
                    "里面是出错的位置，不是聊天内容，发之前也可以先看一眼。",
                color = palette.content,
                fontSize = 12.sp,
                lineHeight = 18.sp,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Chip("复制出错记录", selected = false) {
                    context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText("Cleos 出错记录", text))
                    noteHint = "复制好了。"
                }
                Chip("清掉", selected = false) {
                    CrashLog.clearNote(context)
                    note = null
                    noteHint = null
                }
            }
            noteHint?.let { Text(it, color = palette.contentSecondary, fontSize = 12.sp) }
        }
    }

    Section("隐私") {
        ExpandableHint(
            "聊天、日记和待办都只存在这台手机上。API Key 用系统密钥库加密。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    Section("许可与版权") {
        // Credit the data's licence asks for, where the people who get the app can see it.
        Text(
            "Cleos 原创代码与已授权贡献采用 Apache-2.0；第三方内容保留各自的许可。语音条「在耳边」用的是 J. M. Arend、A. Neidhardt、C. Pörschmann 发布的 Neumann KU100 近场 HRIR 数据" +
                "（Zenodo，doi:10.5281/zenodo.4297951，CC BY 4.0；Cleos 只留了三档距离、换了存法），" +
                "做法移植自 binaural-voice（github.com/Saekisui/binaural-voice，MIT）。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
        Chip("看许可全文", selected = false) { showNotices = true }
    }

    if (showNotices) {
        // Read from the files that ship with the app, so what is shown is what the licences say, word for word.
        val notices = remember {
            NOTICES.joinToString("\n\n————\n\n") { path ->
                runCatching { context.assets.open(path).use { it.readBytes().decodeToString() } }.getOrDefault("")
            }
        }
        AlertDialog(
            onDismissRequest = { showNotices = false },
            title = { Text("许可与版权") },
            text = {
                Text(
                    notices,
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    modifier = Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                )
            },
            confirmButton = { TextButton(onClick = { showNotices = false }) { Text("好") } },
        )
    }
}
