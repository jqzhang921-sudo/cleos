package com.cleo.cleos.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.*
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.FreeCard
import com.cleo.cleos.glass.LocalGlassPalette
import kotlin.math.roundToInt

internal fun readableColor(source: Color, background: Color): Color {
    val bg = background.luminance() + .05f
    val target = if (bg > .23f) Color.Black else Color.White
    for (step in 0..20) {
        val c = lerp(source, target, step / 20f)
        val fg = c.luminance() + .05f
        if (maxOf(bg, fg) / minOf(bg, fg) >= 4.5f) return c
    }
    return target
}

@Composable
internal fun ShareResult(label: String, result: String, send: (String) -> Boolean) {
    val p = LocalGlassPalette.current
    var preview by remember { mutableStateOf<String?>(null) }
    var sent by rememberSaveable { mutableStateOf<String?>(null) }
    Button(onClick = { preview = result }, enabled = result != sent,
        modifier = Modifier.fillMaxWidth(),
        colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = Color.White,
            disabledContainerColor = p.content.copy(alpha = .08f), disabledContentColor = p.contentSecondary)) {
        Text(if (result == sent) "已回复 TA" else label, textAlign = TextAlign.Center)
    }
    preview?.let { body ->
        AlertDialog(onDismissRequest = { preview = null }, title = { Text("把结果发给 TA？") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    Text(body)
                    Spacer(Modifier.height(14.dp))
                    Text("只发送以上文字并引用这张卡片，不会添加待办或操作钱包。", fontSize = 13.sp)
                }
            },
            dismissButton = { TextButton(onClick = { preview = null }) { Text("再改改") } },
            confirmButton = { TextButton(onClick = {
                if (preview == body && sent != body && send(body)) sent = body
                preview = null
            }) { Text("发送回复") } })
    }
}

@Composable
internal fun FlipTile(input: FreeCard.Input, current: Int, change: (Int) -> Unit) {
    val p = LocalGlassPalette.current
    val angle by animateFloatAsState(current * 180f, tween(440), label = "翻牌")
    val front = angle > 90f
    val brush = Brush.linearGradient(listOf(p.accent, lerp(p.accent, Color.Black, .35f)))
    Box(Modifier.fillMaxWidth().graphicsLayer {
        rotationY = if (front) angle - 180f else angle
        cameraDistance = 14f * density
    }.clip(RoundedCornerShape(18.dp)).background(brush)
        .clickable(role = Role.Button) { change(1 - current) }.heightIn(min = 124.dp).padding(18.dp),
        contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(if (front) input.options.single() else input.label, color = Color.White,
                fontSize = 18.sp, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(if (front) "轻点收起" else "✦  轻点翻开  ✦", color = Color.White.copy(alpha = .85f), fontSize = 12.sp)
        }
    }
}

@Composable
internal fun MiniStage(stage: FreeCard.Stage, values: IntArray) {
    val p = LocalGlassPalette.current
    BoxWithConstraints(Modifier.fillMaxWidth().height(124.dp).clip(RoundedCornerShape(16.dp))
        .background(Brush.verticalGradient(listOf(p.accent.copy(alpha = .05f), p.accent.copy(alpha = .19f))))) {
        val width = maxWidth
        val height = maxHeight
        stage.sprites.forEach { sprite ->
            val x = sprite.horizontal(values, 0.0)
            val y = sprite.vertical(values, 0.0)
            if (x.isFinite() && y.isFinite()) {
                val left by animateFloatAsState(x.coerceIn(0.0, 100.0).toFloat(), tween(340), label = "横移")
                val top by animateFloatAsState(y.coerceIn(0.0, 100.0).toFloat(), tween(340), label = "纵移")
                Box(Modifier.offset { IntOffset(((width - 44.dp).toPx() * left / 100).roundToInt(),
                    ((height - 44.dp).toPx() * top / 100).roundToInt()) }.size(44.dp),
                    contentAlignment = Alignment.Center) {
                    Text(sprite.icon, fontSize = 27.sp, maxLines = 1)
                }
            }
        }
    }
}
