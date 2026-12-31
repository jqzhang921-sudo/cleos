package com.cleo.cleos.ui.savings

import android.graphics.Bitmap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ui.letters.letterFont
import kotlinx.coroutines.*

@Composable
internal fun SaveTicket(layer: GraphicsLayer, filename: String, enabled: Boolean, feedback: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    val resolver = LocalContext.current.contentResolver
    var pending by remember { mutableStateOf<Bitmap?>(null) }
    var busy by remember { mutableStateOf(false) }
    val exporter = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        val image = pending
        pending = null
        if (uri == null || image == null) {
            busy = false
        } else scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    checkNotNull(resolver.openOutputStream(uri)).use {
                        check(image.compress(Bitmap.CompressFormat.PNG, 100, it))
                    }
                }
                feedback("小票图片已保存。")
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { feedback("没有保存成功，请换个位置重试。") }
            finally { busy = false }
        }
    }
    TextButton(enabled = enabled && !busy, onClick = {
        busy = true
        scope.launch {
            try {
                // Freeze the entire paper before leaving for the document picker.
                pending = layer.toImageBitmap().asAndroidBitmap()
                exporter.launch(filename)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) {
                pending = null
                busy = false
                feedback("暂时无法生成长图，请重试。")
            }
        }
    }) { Text(if (busy) "正在保存…" else "保存长图") }
}

@Composable
internal fun KeepsakeTicket(
    layer: GraphicsLayer, dark: Boolean, title: String, person: String, date: String,
    caption: String, amount: String, sections: List<Pair<String, List<Pair<String, String>>>>,
    note: String, stamp: String, noteTitle: String = "TA 的寄语",
) {
    val colors = ticketColorPicker(dark)
    val paper = colors.paper
    val ink = colors.ink
    val muted = colors.muted
    val seal = colors.seal
    val kai = letterFont("楷体")
    val figures = TextStyle(fontFeatureSettings = "tnum")
    val serial = date.filter(Char::isDigit)
    Column(Modifier.fillMaxWidth().drawWithContent {
        layer.record { this@drawWithContent.drawContent() }
        drawLayer(layer)
    }, horizontalAlignment = Alignment.CenterHorizontally) {
        TicketEdge(paper, true)
        Column(Modifier.fillMaxWidth().background(paper).padding(horizontal = 20.dp, vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Cleos", fontFamily = letterFont("花体"), fontSize = 43.sp, lineHeight = 50.sp,
                        color = ink, modifier = Modifier.padding(start = 3.dp))
                    Text(title, fontFamily = kai, fontSize = 19.sp, letterSpacing = 3.sp, color = ink)
                }
                Box(Modifier.size(66.dp * androidx.compose.ui.platform.LocalDensity.current.fontScale.coerceIn(1f, 1.5f)).rotate(-12f), contentAlignment = Alignment.Center) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawCircle(seal, radius = size.width * .48f, style = Stroke(1.4.dp.toPx()))
                        drawCircle(seal, radius = size.width * .42f, style = Stroke(.6.dp.toPx()))
                        for (sign in listOf(-1, 1)) {
                            val y = center.y + sign * 16.dp.toPx()
                            drawCircle(seal, 1.6.dp.toPx(), Offset(center.x, y))
                            for (side in listOf(-1, 1)) drawLine(seal,
                                Offset(center.x + side * 5.dp.toPx(), y),
                                Offset(center.x + side * 13.dp.toPx(), y), .8.dp.toPx())
                        }
                    }
                    Text(stamp, fontFamily = kai, color = seal, fontSize = 17.sp, maxLines = 1,
                        style = TextStyle(platformStyle = androidx.compose.ui.text.PlatformTextStyle(includeFontPadding = false)))
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(person, Modifier.weight(1f), color = muted, fontSize = 14.sp)
                Text(date, color = muted, fontFamily = FontFamily.Monospace, fontSize = 13.sp)
            }
            Column(Modifier.fillMaxWidth().background(ink.copy(alpha = .055f)).padding(12.dp),
                horizontalAlignment = Alignment.CenterHorizontally) {
                Text(caption, color = muted, fontSize = 14.sp, textAlign = TextAlign.Center)
                Text(amount, color = ink, style = figures, fontWeight = FontWeight.SemiBold,
                    fontSize = when { amount.length > 14 -> 20.sp; amount.length > 10 -> 26.sp; else -> 34.sp },
                    textAlign = TextAlign.Center)
            }
            sections.forEachIndexed { index, (label, rows) ->
                TicketRule(muted)
                Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("0${index + 1}  /  ", color = seal, fontFamily = FontFamily.Monospace, fontSize = 12.sp)
                        Text(label, color = ink, fontFamily = kai, fontSize = 18.sp)
                    }
                    rows.forEach { (key, value) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically) {
                            Text(key, Modifier.weight(1f), color = muted, fontSize = 14.sp)
                            Text(value, Modifier.weight(1.6f), color = ink, fontSize = 14.sp,
                                textAlign = TextAlign.End, style = figures)
                        }
                    }
                }
            }
            if (note.isNotBlank()) {
                TicketRule(muted)
                Text(noteTitle, color = seal, fontSize = 14.sp)
                Text(note, color = ink, fontFamily = kai, fontSize = 18.sp, lineHeight = 28.sp)
            }
            TicketRule(muted)
            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Canvas(Modifier.width(148.dp).height(23.dp)) {
                    val unit = size.width / 110
                    var x = 0
                    while (x < 108) {
                        val bar = 1 + (serial[x % serial.length].digitToInt() + x) % 3
                        drawRect(ink, Offset(x * unit, 0f), Size(bar * unit, size.height))
                        x += bar + 1 + x % 2
                    }
                }
                Text("CLEOS  ·  $serial", color = muted, fontSize = 10.sp,
                    letterSpacing = 1.6.sp, fontFamily = FontFamily.Monospace, modifier = Modifier.padding(top = 5.dp))
            }
        }
        TicketEdge(paper, false)
    }
}

@Composable
private fun TicketRule(color: Color) {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(color.copy(alpha = .42f), Offset(0f, center.y), Offset(size.width, center.y),
            strokeWidth = .8.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(4.dp.toPx(), 3.dp.toPx())))
    }
}

@Composable
private fun TicketEdge(color: Color, top: Boolean) {
    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
        val step = size.width / (size.width / 12.dp.toPx()).toInt().coerceAtLeast(1)
        val base = if (top) size.height else 0f
        val edge = Path().apply {
            moveTo(0f, base)
            var x = 0f
            while (x < size.width) {
                lineTo(x + step / 2, size.height - base)
                x += step
                lineTo(x, base)
            }
            close()
        }
        drawPath(edge, color)
    }
}
