package com.cleo.cleos.ui.savings

import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.RectF
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ClipOp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.home.CropMath
import kotlinx.coroutines.CancellationException
import kotlin.math.roundToInt

@Composable
internal fun WalletCoverCrop(
    uri: Uri,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onApply: (Bitmap, Rect) -> Unit,
) {
    val images = appContainer().images
    val source by produceState<Result<Bitmap>?>(null, uri) {
        value = null
        value = try { Result.success(images.decode(uri, 2048)) }
        catch (e: CancellationException) { throw e }
        catch (e: Exception) { Result.failure(e) }
    }
    val bitmap = source?.getOrNull()
    var viewport by remember { mutableStateOf(IntSize.Zero) }
    var zoom by rememberSaveable(uri.toString()) { mutableFloatStateOf(1f) }
    var horizontal by rememberSaveable(uri.toString()) { mutableFloatStateOf(0f) }
    var vertical by rememberSaveable(uri.toString()) { mutableFloatStateOf(0f) }
    fun frameWidth() = minOf(viewport.width * .94f, viewport.height * .86f * CardRatio)
    fun scale(image: Bitmap, value: Float = zoom): Float {
        val width = frameWidth()
        return CropMath.coverScale(image.width, image.height, width, width / CardRatio) * value
    }
    fun pan(image: Bitmap): Offset {
        val width = frameWidth()
        val (x, y) = CropMath.clamp(horizontal * width, vertical * width,
            image.width, image.height, width, scale(image), width / CardRatio)
        return Offset(x, y)
    }
    fun transform(image: Bitmap, requestedZoom: Float, movement: Offset, anchor: Offset) {
        val width = frameWidth()
        if (width <= 0f) return
        val center = Offset(viewport.width / 2f, viewport.height / 2f)
        val oldPan = pan(image)
        val oldZoom = zoom
        zoom = requestedZoom.coerceIn(1f, CropMath.MAX_ZOOM)
        val ratio = zoom / oldZoom
        val next = (oldPan + center - anchor) * ratio + anchor - center + movement
        val (x, y) = CropMath.clamp(next.x, next.y, image.width, image.height, width, scale(image), width / CardRatio)
        horizontal = x / width
        vertical = y / width
    }

    Dialog(onDismissRequest = { if (!saving) onDismiss() }, properties = DialogProperties(
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        Column(Modifier.fillMaxSize().background(Color(0xFF202126)).safeDrawingPadding().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("裁切卡面", color = Color.White, fontSize = 20.sp)
            Text("拖动图片调整取景，双指缩放。", color = Color(0xFFE0DFE2), fontSize = 14.sp)
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                when {
                    bitmap != null -> {
                        val image = remember(bitmap) { bitmap.asImageBitmap() }
                        Canvas(Modifier.fillMaxSize().clipToBounds().onSizeChanged { viewport = it }
                            .pointerInput(bitmap, saving) {
                                if (!saving) detectTransformGestures { centroid, delta, factor, _ ->
                                    transform(bitmap, zoom * factor, delta, centroid)
                                }
                            }) {
                            val width = frameWidth()
                            if (width <= 0f) return@Canvas
                            val height = width / CardRatio
                            val s = scale(bitmap)
                            val shift = pan(bitmap)
                            val imageWidth = bitmap.width * s
                            val imageHeight = bitmap.height * s
                            drawImage(image, dstOffset = IntOffset(
                                (center.x + shift.x - imageWidth / 2f).roundToInt(),
                                (center.y + shift.y - imageHeight / 2f).roundToInt()),
                                dstSize = IntSize(imageWidth.roundToInt().coerceAtLeast(1), imageHeight.roundToInt().coerceAtLeast(1)),
                                filterQuality = FilterQuality.High)
                            val frame = Rect(center.x - width / 2f, center.y - height / 2f,
                                center.x + width / 2f, center.y + height / 2f)
                            val radius = CornerRadius(height * CardCornerPercent / 100f)
                            val shape = Path().apply { addRoundRect(RoundRect(frame, radius)) }
                            clipPath(shape, ClipOp.Difference) { drawRect(Color.Black.copy(alpha = .64f)) }
                            drawRoundRect(Color.White, frame.topLeft, Size(width, height), radius, style = Stroke(1.5.dp.toPx()))
                        }
                    }
                    source == null -> CircularProgressIndicator()
                    else -> Text("这张图片打不开，请重新选择。", color = Color.White)
                }
            }
            if (bitmap != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                    Text("缩放", color = Color.White, fontSize = 14.sp)
                    Slider(value = zoom, onValueChange = { value ->
                        transform(bitmap, value, Offset.Zero, Offset(viewport.width / 2f, viewport.height / 2f))
                    }, valueRange = 1f..CropMath.MAX_ZOOM, enabled = !saving,
                        modifier = Modifier.weight(1f).semantics { contentDescription = "缩放图片" })
                }
            }
            error?.let { Text(it, color = Color(0xFFFFB4AB), fontSize = 14.sp) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                TextButton(enabled = !saving, onClick = onDismiss) { Text("取消", color = Color.White) }
                Button(enabled = bitmap != null && frameWidth() > 0f && !saving, onClick = {
                    if (bitmap != null) {
                        val width = frameWidth()
                        val shift = pan(bitmap)
                        onApply(bitmap, CropMath.sourceRect(bitmap.width, bitmap.height, width, width / CardRatio,
                            scale(bitmap), shift.x, shift.y))
                    }
                }) { Text(if (saving) "保存中…" else "保存卡面") }
            }
        }
    }
}

/** Export exactly the visible frame, without baking in the guide or shading. */
internal fun cropWalletCover(source: Bitmap, crop: Rect): Bitmap {
    val w = crop.width.roundToInt().coerceIn(1, SavingsRules.COVER_MAX_EDGE)
    val h = (w / CardRatio).roundToInt().coerceAtLeast(1)
    val x = w / crop.width
    val y = h / crop.height
    return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { output ->
        output.setHasAlpha(source.hasAlpha())
        android.graphics.Canvas(output).drawBitmap(source, null,
            RectF(-crop.left * x, -crop.top * y, (source.width - crop.left) * x, (source.height - crop.top) * y),
            Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG))
    }
}

