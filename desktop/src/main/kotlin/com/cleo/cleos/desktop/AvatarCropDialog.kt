package com.cleo.cleos.desktop

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.awt.image.BufferedImage
import java.nio.file.Path
import kotlin.math.roundToInt

@Composable
internal fun AvatarCropDialog(
    title: String,
    sourcePath: Path,
    onRepick: (() -> Unit)? = null,
    onDismiss: () -> Unit,
    onConfirmBytes: (ByteArray) -> Unit,
) {
    val colors = LocalCleosColors.current
    val scope = rememberCoroutineScope()
    var loaded by remember(sourcePath) { mutableStateOf<Pair<BufferedImage, ImageBitmap>?>(null) }
    var loadError by remember(sourcePath) { mutableStateOf("") }
    var zoom by remember(sourcePath) { mutableFloatStateOf(1f) }
    var panX by remember(sourcePath) { mutableFloatStateOf(0f) }
    var panY by remember(sourcePath) { mutableFloatStateOf(0f) }
    var saving by remember { mutableStateOf(false) }

    LaunchedEffect(sourcePath) {
        loadError = ""
        loaded = null
        try {
            val pair = withContext(Dispatchers.IO) {
                val buffered = readBoundedImage(sourcePath)
                buffered to buffered.toComposeImageBitmap()
            }
            loaded = pair
        } catch (e: Exception) {
            loadError = (e as? TextFailure)?.message ?: "无法读取所选图片，请选择 PNG 或 JPEG 文件。"
        }
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(420.dp),
            shape = RoundedCornerShape(14.dp),
            color = colors.workspaceBg,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 14.dp,
        ) {
            Column(Modifier.padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = colors.ink, modifier = Modifier.weight(1f))
                    if (onRepick != null) {
                        TextButton(onRepick, enabled = !saving, shape = RoundedCornerShape(8.dp)) {
                            Text("重选图片", fontSize = 12.sp)
                        }
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text("拖动画面调整位置，滑动下方滑杆缩放裁剪范围。", fontSize = 12.sp, color = colors.muted, modifier = Modifier.fillMaxWidth())
                Spacer(Modifier.height(18.dp))

                when {
                    loadError.isNotBlank() -> {
                        Box(
                            Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)).background(colors.cardBg).padding(16.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(loadError, color = colors.error, fontSize = 12.5.sp)
                        }
                    }
                    loaded == null -> {
                        Box(Modifier.size(220.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(Modifier.size(28.dp), strokeWidth = 2.dp)
                        }
                    }
                    else -> {
                        val (buffered, composeBitmap) = loaded!!
                        Box(
                            Modifier
                                .size(220.dp)
                                .clip(CircleShape)
                                .background(colors.cardBg)
                                .border(2.dp, colors.accent.copy(alpha = 0.65f), CircleShape)
                                .semantics { contentDescription = "头像裁剪预览" }
                                .pointerInput(buffered, zoom) {
                                    detectDragGestures { change, dragAmount ->
                                        change.consume()
                                        val sensitivity = 2.2f / size.width.coerceAtLeast(1)
                                        panX = (panX + dragAmount.x * sensitivity).coerceIn(-1f, 1f)
                                        panY = (panY + dragAmount.y * sensitivity).coerceIn(-1f, 1f)
                                    }
                                },
                        ) {
                            Canvas(Modifier.fillMaxSize()) {
                                val bounds = computeAvatarCropBounds(buffered.width, buffered.height, zoom, panX, panY)
                                drawImage(
                                    image = composeBitmap,
                                    srcOffset = IntOffset(bounds.srcX, bounds.srcY),
                                    srcSize = IntSize(bounds.srcSide, bounds.srcSide),
                                    dstSize = IntSize(size.width.roundToInt(), size.height.roundToInt()),
                                )
                            }
                        }
                        Spacer(Modifier.height(16.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text("缩放", fontSize = 12.sp, color = colors.muted)
                            Slider(
                                value = zoom,
                                onValueChange = { zoom = it },
                                valueRange = 1f..3f,
                                modifier = Modifier.weight(1f).semantics { contentDescription = "头像缩放滑杆" },
                            )
                            Text("%.1fx".format(zoom), fontSize = 11.5.sp, color = colors.muted, modifier = Modifier.width(34.dp))
                        }
                    }
                }

                Spacer(Modifier.height(16.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss, enabled = !saving, shape = RoundedCornerShape(8.dp)) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            val pair = loaded ?: return@Button
                            saving = true
                            scope.launch {
                                try {
                                    val cropped = withContext(Dispatchers.IO) {
                                        cropAvatarSquare(pair.first, zoom, panX, panY, 256)
                                    }
                                    onConfirmBytes(cropped)
                                } catch (e: Exception) {
                                    loadError = (e as? TextFailure)?.message ?: "裁剪保存失败，请重试。"
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        enabled = loaded != null && !saving,
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text(if (saving) "处理中…" else "保存头像")
                    }
                }
            }
        }
    }
}

@Composable
internal fun UserProfileDialog(
    vm: DesktopController,
    chooseSingleImage: (suspend () -> Path?)?,
    onDismiss: () -> Unit,
) {
    val colors = LocalCleosColors.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(vm.data.userName) }
    var avatarFile by remember { mutableStateOf(vm.data.userAvatar) }
    var cropPath by remember { mutableStateOf<Path?>(null) }
    val avatarBitmap = rememberMedia(vm.store.directory, avatarFile)

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            Modifier.width(420.dp),
            shape = RoundedCornerShape(14.dp),
            color = colors.workspaceBg,
            border = BorderStroke(1.dp, colors.border),
            shadowElevation = 14.dp,
        ) {
            Column(Modifier.padding(22.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text("个人资料", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = colors.ink)
                Text("设置在电脑版聊天中显示的我的称呼与头像。", fontSize = 12.sp, color = colors.muted)

                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Box(
                        Modifier
                            .size(58.dp)
                            .clip(CircleShape)
                            .background(colors.avatarTones.first())
                            .border(1.dp, colors.border, CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (avatarBitmap != null) {
                            Image(avatarBitmap, "我的头像", Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                        } else {
                            Text(name.ifBlank { "我" }.take(1), color = colors.accent, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (chooseSingleImage != null) {
                            OutlinedButton(
                                onClick = {
                                    scope.launch {
                                        val picked = runCatching { chooseSingleImage() }.getOrNull()
                                        if (picked != null) cropPath = picked
                                    }
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.pointerHoverIcon(HandCursor).semantics { contentDescription = "更换我的头像" },
                            ) {
                                Text("选择并裁剪头像", fontSize = 12.sp)
                            }
                        }
                        if (avatarFile != null) {
                            TextButton(
                                onClick = { avatarFile = null },
                                contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp),
                            ) {
                                Text("恢复默认文字头像", fontSize = 11.5.sp, color = colors.muted)
                            }
                        }
                    }
                }

                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("我的称呼") },
                    singleLine = true,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = "我的称呼输入框" },
                )

                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onDismiss, shape = RoundedCornerShape(8.dp)) { Text("取消") }
                    Spacer(Modifier.width(8.dp))
                    Button(
                        onClick = {
                            if (vm.updateUserProfile(name.trim().ifBlank { "我" }, avatarFile)) {
                                onDismiss()
                            }
                        },
                        shape = RoundedCornerShape(8.dp),
                    ) {
                        Text("保存资料")
                    }
                }
            }
        }
    }

    cropPath?.let { path ->
        AvatarCropDialog(
            title = "裁剪我的头像",
            sourcePath = path,
            onRepick = if (chooseSingleImage != null) {
                {
                    scope.launch {
                        val next = runCatching { chooseSingleImage() }.getOrNull()
                        if (next != null) cropPath = next
                    }
                }
            } else null,
            onDismiss = { cropPath = null },
            onConfirmBytes = { bytes ->
                val stored = withContextSafeStore(vm.store.directory, bytes)
                if (stored != null) avatarFile = stored
                cropPath = null
            },
        )
    }
}

internal fun withContextSafeStore(directory: Path, bytes: ByteArray): String? =
    runCatching { storeAvatarImage(directory, bytes) }.getOrNull()
