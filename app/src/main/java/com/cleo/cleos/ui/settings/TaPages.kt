package com.cleo.cleos.ui.settings

import com.cleo.cleos.ui.common.ExpandableHint
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.realtimeUrl
import kotlinx.coroutines.launch
import com.cleo.cleos.ai.CHATGPT_ROUTE
import com.cleo.cleos.ai.AnswerExplanation
import com.cleo.cleos.data.ApiPresets
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.avatarLetter
import com.cleo.cleos.ui.home.AvatarCropDialog

/**
 * The TA's picture and name, the start of their persona (written on a page of its own,
 * PersonaScreen), and, when there is more than one TA, deleting this one.
 */
@Composable
internal fun ProfilePage(vm: SettingsViewModel, onOpenPersona: () -> Unit, onLeave: () -> Unit) {
    val palette = LocalGlassPalette.current
    val companions by vm.companions.collectAsStateWithLifecycle()
    val ta = companions.firstOrNull { it.id == vm.companionId }
    val name = vm.aiName.trim().ifEmpty { "这个 TA" }
    var cropping by remember { mutableStateOf<Uri?>(null) }
    var confirmDelete by remember { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) cropping = uri }

    Section("头像和名字") {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Avatar(ta?.avatar, ta?.avatarEmoji ?: avatarLetter(vm.aiName, "TA"), 72.dp)
            Spacer(Modifier.width(16.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val has = ta?.avatar != null || ta?.avatarEmoji != null
                Chip(if (has) "换一张" else "换头像", selected = false) {
                    picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                if (has) Chip("用回默认", selected = false) { vm.clearAvatar() }
            }
        }
        Field("名字", vm.aiName, { vm.aiName = it })
    }

    Section("性格") {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 44.dp)
                .clickable(interactionSource = null, indication = null, onClickLabel = "打开", onClick = onOpenPersona),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    vm.persona.take(PERSONA_PREVIEW).replace('\n', ' ').trim().ifEmpty { "想让 TA 怎样说话、记得什么，都写在这里。可以不写。" },
                    color = if (vm.persona.isBlank()) palette.contentSecondary else palette.content,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    (if (vm.persona.isEmpty()) "" else "${vm.persona.length} / $PERSONA_LIMIT 字 · ") + "点开单独一页写",
                    color = palette.contentSecondary,
                    fontSize = 12.sp,
                )
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, contentDescription = null, tint = palette.contentSecondary)
        }
    }

    if (vm.companionCount > 1) {
        Row(Modifier.padding(horizontal = 2.dp)) {
            Chip("删除$name", selected = false) { confirmDelete = true }
        }
    }

    cropping?.let { uri ->
        AvatarCropDialog(
            uri = uri,
            onDismiss = { cropping = null },
            onCropped = { picture ->
                cropping = null
                vm.setAvatar(picture)
            },
        )
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("删除$name？") },
            text = { Text("和${name}的所有对话、信、记忆、收藏，以及${name}写的日记会一起删掉，删了找不回来。你自己的日记和待办不受影响。") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.deleteCompanion(onLeave)
                }) { Text("删除", color = palette.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text("取消") } },
        )
    }
}

/**
 * Which service the TA talks through, its key and its model; and, if wanted, another model for
 * the words that are heard: on the phone, and answering a voice message.
 */
@Composable
internal fun ModelPage(vm: SettingsViewModel) {
    val palette = LocalGlassPalette.current
    androidx.compose.runtime.DisposableEffect(vm) {
        onDispose { vm.chat.discardDraft(); vm.spoken.discardDraft() }
    }

    Section("${vm.aiName.ifBlank { "TA" }}的配置") { ModelProfilesEditor(vm.chat) }

    Section("ChatGPT · 预览") { ChatGptSection(vm) }

    Section("用谁家的") { ServiceChips(vm.chat) }

    Section("连接") {
        if (vm.chat.baseUrl == CHATGPT_ROUTE) {
            Chip("填写 API Key 配置", selected = false) {
                vm.chat.baseUrl = ""
                vm.chat.model = ""
            }
        } else ConnectionFields(vm.chat)
        ExpandableHint(
            "每个 TA 用自己的模型。Key 跟着接口地址存：同一个地址的几个 TA 共用一个 Key，填一次就够。",
            color = palette.contentSecondary,
            fontSize = 12.sp,
            lineHeight = 18.sp,
        )
    }

    AnswerExplanationSwitch(vm, vm.chat)

    val settings by vm.settings.collectAsStateWithLifecycle()
    val native = com.cleo.cleos.ai.NativeModel.forChat(vm.chat.activeUrl, vm.chat.activeModel)
    val nativeOn = native != null && vm.nativeMultimodalKey in settings.nativeMultimodal
    if (native != null) {
        ListCard {
            ExplainedSwitch(
                "优先用原生多模态",
                "用 ${native.title} 主模型看图、听语音与看视频",
                "图片、语音和 MP4 视频交给同一个主模型，电话使用同服务的实时模型。" +
                    "实时通话按停顿交替说话，语音回复边生成边播放。千问实时通话支持新加坡和北京的千问云地址，也支持对应地域的百炼工作空间地址。",
                nativeOn,
                vm::setNativeMultimodal,
            )
        }
    }
    if (nativeOn) {
        NativeConnectionTest(vm.companionId, vm.chat.activeUrl, vm.chat.activeModel,
            native.realtimeUrl(vm.chat.activeUrl) != null)
    }
    Section("视频理解") {
        val plan = com.cleo.cleos.ai.VideoPlan.read(settings.videoOptions, vm.nativeMultimodalKey)
        val route = plan.route(nativeOn)
        ListCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.cleo.cleos.ai.VideoMode.entries.forEach { mode ->
                    Chip(mode.label, selected = plan.mode == mode) { vm.changeVideoPlan { it.copy(mode = mode) } }
                }
            }
            Text(plan.hint(nativeOn, com.cleo.cleos.ai.Voice.ready(settings)), fontSize = 13.sp)
            if (route != com.cleo.cleos.ai.VideoMode.Native) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.cleo.cleos.ai.FrameQuality.entries.forEach { q ->
                        Chip(q.label + " · " + q.limit + " 帧", selected = plan.quality == q) {
                            vm.changeVideoPlan { it.copy(quality = q) }
                        }
                    }
                }
                if (route == com.cleo.cleos.ai.VideoMode.Frames) {
                    ExplainedSwitch("转写视频语音", "将视频中的人声转成文字",
                        "手机提取音轨后发送给「发语音」配置的转写服务，可能产生额外费用。关闭时只看画面。",
                        plan.transcribe) { on -> vm.changeVideoPlan { it.copy(transcribe = on) } }
                }
            }
            ExpandableHint("自动模式在启用原生多模态时直传，否则在手机上抽帧。仅支持文字时请配置私聊识图模型。手选原视频需要接口支持 video_url，抽帧＋原声需要同时支持图片和 input_audio。每轮可选一个 100 MB 以内的 MP4。原片保存在本机。自动直传或原视频模式下，超过 5 MB 会改发关键画面，不含声音。需要声音可选抽帧＋原声或兼容模式开启转写，最多处理前 60 秒。")
        }
    }
    if (!nativeOn) Section("私聊识图模型") { ChatVisionSection(vm.companionId) }

    ListCard {
        ExplainedSwitch(
            "打电话、发语音时换个模型",
            "电话里和回你语音时，用另一个模型",
            "打开后，打电话时 TA 说的话，和你发语音过去后 TA 回的那一条，由下面这个模型来写，比如想让 Claude 来说。" +
                "平时打字、主动找你、写信、前情提要还是用上面那个。TA 自己想发的语音条，话在打字时就写好了，所以也还是上面那个。",
            vm.spokenOn,
        ) { vm.spokenOn = it }
    }

    if (vm.spokenOn) {
        Section("电话和语音用的模型") {
            ModelProfilesEditor(vm.spoken)
            ServiceChips(vm.spoken)
            ConnectionFields(vm.spoken)
            if (vm.spoken.baseUrl.isBlank() || vm.spoken.model.isBlank()) {
                ExpandableHint("地址和模型都填好才会换，之前还用上面那个。", color = palette.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
            }
        }
        AnswerExplanationSwitch(vm, vm.spoken)
    }
}

@Composable
private fun NativeConnectionTest(owner: Long, address: String, model: String, supportsCall: Boolean) {
    val c = com.cleo.cleos.ui.common.appContainer()
    val palette = LocalGlassPalette.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var testing by remember(owner, address, model) { mutableStateOf(false) }
    var status by remember(owner, address, model) { mutableStateOf<String?>(null) }
    if (supportsCall) {
        Section("实时通话") {
            Chip(if (testing) "正在连接…" else "测试实时连接", selected = false) {
                if (testing) return@Chip
                testing = true
                status = null
                scope.launch {
                    try {
                        val ta = c.companions.get(owner)?.takeIf { it.apiBaseUrl == address && it.apiModel == model }
                            ?: return@launch
                        c.calls.testNativeConnection(ta)
                        status = "实时接口已连接。"
                    } catch (e: kotlinx.coroutines.CancellationException) {
                        throw e
                    } catch (e: com.cleo.cleos.ai.ChatException) {
                        status = e.message ?: "实时接口连接失败。"
                    } catch (_: Exception) {
                        status = "实时接口连接失败。"
                    } finally { testing = false }
                }
            }
            status?.let { Text(it, color = palette.contentSecondary, fontSize = 13.sp) }
        }
    } else Text("实时通话需要填写百炼北京或新加坡的工作空间地址。", color = palette.contentSecondary, fontSize = 13.sp)
}

@Composable
private fun AnswerExplanationSwitch(vm: SettingsViewModel, fields: EndpointFields) {
    val key = AnswerExplanation.modelKey(fields.activeUrl, fields.activeModel) ?: return
    val settings by vm.settings.collectAsStateWithLifecycle()
    ListCard {
        ExplainedSwitch(
            "回答说明",
            "${fields.activeModel} · 私聊回复中显示简短的回答依据",
            "按模型和接口保存。打开后，TA 可以随私聊回复写一小段给你看的说明，可在回复上方展开。接口有思考摘要时会优先展示。",
            key in settings.answerExplanationModels,
        ) { vm.setAnswerExplanation(key, it) }
    }
}

/** The services there are presets for, the one in use marked. */
@Composable
private fun ServiceChips(fields: EndpointFields) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        ApiPresets.all.forEach { p ->
            Chip(p.name, selected = fields.baseUrl.trimEnd('/') == p.baseUrl) { fields.applyPreset(p) }
        }
    }
}

/** Address, key and model, and the test that lists the address's models to pick from. */
@Composable
private fun ConnectionFields(fields: EndpointFields) {
    val palette = LocalGlassPalette.current
    val hasKey by fields.hasKey.collectAsStateWithLifecycle()
    var pickingModel by remember { mutableStateOf(false) }

    Field("接口地址", fields.baseUrl, { fields.baseUrl = it }, keyboardType = KeyboardType.Uri)
    HttpPermissionControl(fields.baseUrl)
    SecretKeyField(
        value = fields.keyInput,
        onValueChange = { fields.keyInput = it },
        hasSavedKey = hasKey,
        contextKey = fields.baseUrl,
    )
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (fields.keyInput.isNotBlank()) Text("Key 将随当前配置一起保存", color = palette.contentSecondary, fontSize = 13.sp)
        if (hasKey && fields.keyInput.isBlank()) {
            Text("Key 已加密保存在这台手机上", color = palette.contentSecondary, fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
    }
    Field("模型", fields.model, { fields.model = it })
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Chip(if (fields.checking) "正在连接…" else "测试并列出模型", selected = false) { if (!fields.checking) fields.check() }
        if (!fields.models.isNullOrEmpty()) Chip("从列表里选", selected = false) { pickingModel = true }
        Chip(if (fields.profileBusy) "正在保存…" else "保存当前配置", selected = fields.hasDraftChanges) { if (!fields.profileBusy) fields.savingProfile = true }
    }
    if (fields.hasDraftChanges) Text("有未保存的修改，当前 TA 仍使用上面的配置。", color = palette.contentSecondary, fontSize = 12.sp)
    fields.checkResult?.let { Text(it, color = palette.contentSecondary, fontSize = 13.sp, lineHeight = 19.sp) }

    if (pickingModel) {
        AlertDialog(
            onDismissRequest = { pickingModel = false },
            title = { Text("选一个模型") },
            text = {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(fields.models.orEmpty()) { id ->
                        Text(
                            id,
                            fontSize = 15.sp,
                            fontWeight = if (id == fields.model) FontWeight.SemiBold else FontWeight.Normal,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    fields.model = id
                                    pickingModel = false
                                }
                                .padding(vertical = 10.dp),
                        )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { pickingModel = false }) { Text("关闭") } },
        )
    }
}

/** How the TA goes about answering: thinking first, and coming to find the person on their own. */
@Composable
internal fun BehaviorPage(vm: SettingsViewModel) {
    MessageStyleSection(vm)
    Section("等我说完再回复") {
        Text("最后一条消息后，停顿多久再开始回复", color = LocalGlassPalette.current.contentSecondary, fontSize = 14.sp)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.cleo.cleos.ai.ReplyWaitRules.OPTIONS.forEach { seconds ->
                Chip("${seconds} 秒", selected = vm.replyWaitSeconds == seconds) { vm.setReplyWait(seconds) }
            }
        }
        ExpandableHint("连续发送文字、图片或表情包会重新计时。正在输入、录音或选附件时继续等，草稿最多额外等待 30 秒。语音转写完成后再回答；等待结束后才开始生成，还需要模型的响应时间。", color = LocalGlassPalette.current.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
    }
    ListCard {
        ExplainedSwitch(
            "深度思考",
            "回答前先想一想，更连贯，但更慢更费 token",
            "回答前先想一想：前后更连贯，推理也更好；每次要多等几秒，也多花一点 token。DeepSeek、智谱这类模型认这个开关，不认的会自动照常回复。" +
                "智谱 GLM-5.3 起的模型关不掉思考，关着时让它少想一点。",
            vm.deepThinking,
        ) { vm.setThinking(it) }
        RowDivider(inset = 0.dp)
        ExplainedSwitch(
            "主动找你",
            "想起什么会自己来找你，早晚也会打个招呼",
            "聊天时，TA 会给自己记下想过一阵再说的事（比如你去做饭了，过一会儿问问做得怎么样），到时候看看这之间聊了什么，" +
                "自己决定要不要找你；早上你醒了、晚上睡前，也可能来打个招呼。不会因为你没回、好久没聊来催你。",
            vm.proactive,
        ) { vm.setReachOut(it) }
        RowDivider(inset = 0.dp)
        ExplainedSwitch(
            "没回复时也能主动聊",
            "开启后，由 TA 决定要不要继续发",
            "默认关闭。关闭时，连续两次主动发消息没收到回复，就先等你回来。开启后，每次有主动机会仍由 TA 决定说不说，频率和免打扰照常生效。想让 TA 隔一阵考虑新的话题，可以开启「想找你聊」。",
            vm.proactiveWithoutReply,
        ) { vm.chooseProactiveWithoutReply(it) }
    }
    Section("还有句话") {
        ExplainedSwitch("还有句话", "回复后，允许 TA 自己决定是否再补充一点",
            "每轮正常回复后只给一次机会，TA 也可以保持安静。你开始输入、录音、选附件或发送新消息时取消；补充不会接着触发补充。", vm.followUpEnabled) { vm.setFollowUp(it) }
        if (vm.followUpEnabled) {
            Text("回复结束后，等多久再考虑补充", color = LocalGlassPalette.current.contentSecondary, fontSize = 14.sp)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                com.cleo.cleos.ai.FollowUpRules.OPTIONS.forEach { seconds ->
                    Chip(if (seconds == 30) "30 秒" else "${seconds / 60} 分钟", selected = vm.followUpDelaySeconds == seconds) { vm.setFollowUpDelay(seconds) }
                }
            }
            ExpandableHint("默认关闭，每位 TA 分别设置。开启后会多一次模型请求，即使 TA 选择不说话也会消耗 token。后台执行可能稍晚，过时的机会会直接跳过。", color = LocalGlassPalette.current.contentSecondary, fontSize = 12.sp, lineHeight = 18.sp)
        }
    }
    InstantLetterSection(vm)
    FreeTopicSection(vm)
    FeedVisitSection(vm.companionId)
    if (vm.proactive || vm.freeTopicEnabled || vm.followUpEnabled) {
        Section("主动找你的时候") { ReachOutStatus(vm) }
    }
    WakeActivitySection(vm)
}
