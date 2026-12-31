package com.cleo.cleos.summon

import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.graphics.asImageBitmap
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.cleo.cleos.CleosApp
import com.cleo.cleos.MainActivity
import com.cleo.cleos.Notifier
import com.cleo.cleos.data.StickerText

class SummonActivity : ComponentActivity() {
    private val vm by viewModels<SummonModel>()
    private val permission = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val grant = result.data
        if (result.resultCode == RESULT_OK && grant != null) vm.capture(grant)
        else vm.error = "已取消，没有分享画面。"
    }

    private fun requestFrame() {
        if (vm.busy || vm.capturing) return
        vm.error = ""
        currentFocus?.let { getSystemService(android.view.inputmethod.InputMethodManager::class.java)
            .hideSoftInputFromWindow(it.windowToken, 0) }
        try {
            val manager = getSystemService(MediaProjectionManager::class.java)
            val intent = if (Build.VERSION.SDK_INT >= 34) manager.createScreenCaptureIntent(
                android.media.projection.MediaProjectionConfig.createConfigForDefaultDisplay()
            ) else manager.createScreenCaptureIntent()
            permission.launch(intent)
        } catch (_: Exception) { vm.error = "这台设备暂时无法请求屏幕分享。" }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        val quick = intent.getBooleanExtra("quick", false)
        vm.prepare(quick && savedInstanceState == null, intent.getLongExtra("tap", System.currentTimeMillis()))
        setContent {
            if (vm.capturing) {
                // Draw no private chat content while the system is projecting the underlying app.
                DisposableEffect(Unit) {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    window.attributes = window.attributes.apply { alpha = 0f }
                    onDispose {
                        window.attributes = window.attributes.apply { alpha = 1f }
                        window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
                    }
                }
                return@setContent
            }
            val dark = isSystemInDarkTheme()
            val accent = if (dark) Color(0xffcdc2ff) else Color(0xff605291)
            MaterialTheme(colorScheme = if (dark) darkColorScheme(primary = accent) else lightColorScheme(primary = accent)) {
                Box(Modifier.fillMaxSize().safeDrawingPadding().imePadding(), contentAlignment = Alignment.Center) {
                    Box(Modifier.matchParentSize().clickable(interactionSource = null, indication = null) { finish() })
                    Surface(Modifier.padding(16.dp).widthIn(max = 410.dp).fillMaxWidth(),
                        color = if (dark) Color(0xff22212d) else Color(0xfffffcff),
                        shape = RoundedCornerShape(32.dp), shadowElevation = 14.dp,
                        border = BorderStroke(1.dp, Color.White.copy(alpha = .34f))) {
                        Column(Modifier.background(Brush.linearGradient(listOf(accent.copy(alpha = .13f),
                            Color.Transparent, Color(0x1273c8bc)))).verticalScroll(rememberScrollState()).padding(20.dp)) {
                            Header()
                            Spacer(Modifier.height(12.dp))
                            val frame = vm.preview
                            if (frame != null) FramePreview(frame)
                            else {
                                if (vm.started) Conversation() else Options(quick)
                                if (vm.ready && !vm.busy) TextButton(onClick = ::requestFrame,
                                    modifier = Modifier.align(Alignment.CenterHorizontally)) {
                                    Icon(Icons.Rounded.Screenshot, null, Modifier.size(18.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("给 TA 看一眼屏幕")
                                }
                            }
                            if (vm.error.isNotEmpty()) Text(vm.error, color = MaterialTheme.colorScheme.error, fontSize = 13.sp)
                        }
                    }
                }
            }
        }
    }

    @Composable private fun FramePreview(frame: android.graphics.Bitmap) {
        var large by remember { mutableStateOf(false) }
        Text("只分享这一张", fontWeight = FontWeight.SemiBold, fontSize = 17.sp)
        Spacer(Modifier.height(10.dp))
        Image(frame.asImageBitmap(), "预览整张屏幕，点按切换大小",
            Modifier.fillMaxWidth().height(if (large) 510.dp else 228.dp)
                .clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(.06f))
                .clickable { large = !large }, contentScale = ContentScale.Fit)
        Spacer(Modifier.height(10.dp))
        Text("已停止截屏。请检查通知、账号等隐私。确认后整张图会发给识图模型，描述会提供给 TA。私聊保留标识和回复。",
            fontSize = 13.sp, lineHeight = 20.sp)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(top = 12.dp)) {
            OutlinedButton(onClick = { vm.preview = null; vm.error = "" }, enabled = !vm.busy) { Text("丢弃") }
            Button(onClick = vm::confirmFrame, enabled = !vm.busy, modifier = Modifier.weight(1f)) { Text("给 TA 看") }
        }
    }

    private fun openChat() {
        startActivity(Intent(this, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(Notifier.EXTRA_CONVERSATION, vm.chatId))
        finish()
    }

    @Composable private fun Header() {
        val ta = vm.person
        val name = ta?.name?.ifBlank { "TA" } ?: "叫 TA"
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(46.dp).clip(CircleShape).background(MaterialTheme.colorScheme.primary.copy(.12f)),
                contentAlignment = Alignment.Center) {
                Text(ta?.avatarEmoji ?: name.take(1), fontSize = 19.sp)
                ta?.avatar?.let { AsyncImage((application as CleosApp).container.images.file(it), null,
                    Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, fontSize = 19.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("叫 TA  ·  日常私聊", color = MaterialTheme.colorScheme.primary, fontSize = 12.sp)
            }
            IconButton(onClick = ::openChat) { Icon(Icons.Rounded.OpenInFull, "打开私聊", Modifier.size(20.dp)) }
            IconButton(onClick = { finish() }) { Icon(Icons.Rounded.Close, "收起") }
        }
    }

    @Composable private fun Toggle(label: String, checked: Boolean, set: (Boolean) -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(label, Modifier.weight(1f), fontSize = 14.sp)
            Switch(checked, set, enabled = !vm.busy)
        }
    }

    @Composable private fun Options(quick: Boolean) {
        if (!vm.ready) {
            if (vm.error.isEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth())
            return
        }
        Text("轻轻唤醒，让 TA 先开口", fontSize = 18.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(vertical = 8.dp))
        Text("勾选的状态只提供给本次唤醒的模型。私聊会保留分享类别和 TA 的回复，TA 可能在回复中提及这些状态。",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(8.dp))
        if (vm.canBasic) Toggle("附上" + vm.basicLabel, vm.basic) { vm.basic = it }
        if (vm.canRecent) {
            Toggle("附上刚用的应用名及今日时长", vm.recent) { vm.recent = it }
            if (vm.recent) Text("根据近 30 分钟的前台记录估算，可能有延迟。未识别到时会略过。",
                fontSize = 12.sp, lineHeight = 18.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (!vm.canBasic || !vm.canRecent) Text("更多状态可在「手机状态」中开启分享，使用时长需系统授权。",
            color = MaterialTheme.colorScheme.primary, fontSize = 12.sp, lineHeight = 18.sp)
        Toggle("以后点快捷按钮直接唤醒", vm.auto) { vm.auto = it }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!quick) OutlinedButton(onClick = { vm.save(); finish() }, enabled = !vm.busy) { Text("只保存") }
            Button(onClick = vm::call, enabled = !vm.busy, modifier = Modifier.weight(1f).heightIn(min = 44.dp)) {
                Text(if (vm.busy) "正在叫 TA…" else "叫 TA 来陪我")
            }
        }
    }

    @Composable private fun Conversation() {
        val streams by vm.streaming.collectAsStateWithLifecycle()
        val live = streams[vm.chatId]
        val items = vm.messages
        val pending = items.isEmpty() || items.first().role == "user"
        val scroll = rememberScrollState()
        LaunchedEffect(items.firstOrNull()?.id) { scroll.scrollTo(0) }
        Column(Modifier.fillMaxWidth().heightIn(max = 286.dp).verticalScroll(scroll, reverseScrolling = true),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            items.asReversed().forEach { row ->
                if (Snapshot.marker(row)) {
                    SummonMark(row.content.substringAfter(':').toInt())
                    return@forEach
                }
                val mine = row.role == "user"
                val words = if (row.error != null) "暂时没收到回复，打开私聊查看原因或重试。"
                    else StickerText.plain(row.content).ifBlank { "打开私聊查看这条消息" }
                if (mine) {
                    Surface(Modifier.align(Alignment.End), shape = RoundedCornerShape(16.dp),
                        color = MaterialTheme.colorScheme.primary.copy(.11f)) {
                        Text(words, Modifier.padding(horizontal = 13.dp, vertical = 9.dp), fontSize = 14.sp, lineHeight = 21.sp)
                    }
                } else Text(words, fontSize = 16.sp, lineHeight = 25.sp)
            }
            if (vm.reading) Text("TA 正在看这一张…", color = MaterialTheme.colorScheme.primary)
            else if (pending) Text(when {
                live?.asking != null -> "有一项操作需要你在私聊里确认。"
                live?.error != null -> "没有收到回复，请打开私聊查看。"
                !live?.text.isNullOrBlank() -> StickerText.plain(live.text)
                else -> "等 TA 回来…"
            }, color = MaterialTheme.colorScheme.primary)
        }
        Spacer(Modifier.height(14.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(vm.draft, { vm.draft = it.take(1000) }, Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp), maxLines = 3, placeholder = { Text("回一句…") })
            Spacer(Modifier.width(8.dp))
            FilledIconButton(onClick = { vm.reply(vm.draft) }, enabled = !vm.busy && !pending && vm.draft.isNotBlank()) {
                Icon(Icons.AutoMirrored.Rounded.Send, "发送")
            }
        }
    }
}

@Composable
internal fun SummonMark(mask: Int, tint: Color = MaterialTheme.colorScheme.primary) {
    var details by remember(mask) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text("✧  " + (if (mask == Snapshot.FRAME) Snapshot.FRAME_TITLE else Snapshot.TITLE), color = tint, fontSize = 12.sp, lineHeight = 18.sp,
            modifier = Modifier.clip(CircleShape).clickable(onClickLabel = "查看本次分享") { details = true }
                .padding(horizontal = 12.dp, vertical = 10.dp))
    }
    if (details) AlertDialog(onDismissRequest = { details = false },
        title = { Text("这次唤醒") },
        text = { Text(Snapshot.summary(mask) + if (mask == Snapshot.FRAME) "" else "没有截屏。唤醒标识只记录分享类别，不保存具体读数。") },
        confirmButton = { TextButton(onClick = { details = false }) { Text("知道了") } })
}
