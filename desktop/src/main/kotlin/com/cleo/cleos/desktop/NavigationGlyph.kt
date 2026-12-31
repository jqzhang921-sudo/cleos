package com.cleo.cleos.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.cos
import kotlin.math.sin

internal enum class DesktopDestination(val label: String) {
    Chats("聊天"),
    Diary("日记"),
    Todos("待办"),
    Letters("信件"),
    Favorites("收藏"),
    Settings("设置"),
}

/** Crisp original vector glyphs, scaled with the UI; no font symbols or extra icon dependency. */
@Composable
internal fun NavigationGlyph(destination: DesktopDestination, color: Color, sizeDp: Dp = 20.dp) {
    Canvas(Modifier.size(sizeDp)) {
        withTransform({ scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) }) {
            val outline = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            when (destination) {
                DesktopDestination.Chats -> drawPath(
                    Path().apply {
                        moveTo(5f, 4f); lineTo(19f, 4f); quadraticTo(21f, 4f, 21f, 6f)
                        lineTo(21f, 15.5f); quadraticTo(21f, 17.5f, 19f, 17.5f)
                        lineTo(10f, 17.5f); lineTo(5.2f, 20.8f); lineTo(5.2f, 17.5f)
                        quadraticTo(3f, 17.5f, 3f, 15.5f); lineTo(3f, 6f); quadraticTo(3f, 4f, 5f, 4f); close()
                    },
                    color,
                    style = outline,
                )
                DesktopDestination.Diary -> {
                    drawPath(
                        Path().apply {
                            moveTo(12f, 6f); quadraticTo(8f, 3.4f, 3.2f, 5f); lineTo(3.2f, 19f)
                            quadraticTo(8f, 17.2f, 12f, 19.8f); quadraticTo(16f, 17.2f, 20.8f, 19f)
                            lineTo(20.8f, 5f); quadraticTo(16f, 3.4f, 12f, 6f); close()
                        },
                        color,
                        style = outline,
                    )
                    drawLine(color, Offset(12f, 6f), Offset(12f, 19.8f), strokeWidth = 1.75f, cap = StrokeCap.Round)
                }
                DesktopDestination.Todos -> {
                    drawRoundRect(color, Offset(4f, 3.2f), Size(16f, 17.6f), CornerRadius(3f, 3f), style = outline)
                    drawPath(Path().apply { moveTo(7.5f, 9.5f); lineTo(9.8f, 11.8f); lineTo(14.5f, 7.2f) }, color, style = outline)
                    drawLine(color, Offset(8f, 16f), Offset(16f, 16f), strokeWidth = 1.75f, cap = StrokeCap.Round)
                }
                DesktopDestination.Letters -> {
                    drawRoundRect(color, Offset(3f, 5.2f), Size(18f, 13.6f), CornerRadius(2.4f, 2.4f), style = outline)
                    drawPath(Path().apply { moveTo(3.5f, 6.2f); lineTo(12f, 12.8f); lineTo(20.5f, 6.2f) }, color, style = outline)
                }
                DesktopDestination.Favorites -> {
                    drawPath(
                        Path().apply { moveTo(6.2f, 3.5f); lineTo(17.8f, 3.5f); lineTo(17.8f, 20.5f); lineTo(12f, 16.5f); lineTo(6.2f, 20.5f); close() },
                        color,
                        style = outline,
                    )
                }
                DesktopDestination.Settings -> {
                    drawCircle(color, 6.4f, Offset(12f, 12f), style = outline)
                    drawCircle(color, 2.5f, Offset(12f, 12f), style = outline)
                    repeat(8) { i ->
                        val angle = Math.PI * i / 4
                        drawLine(
                            color,
                            Offset(12f + cos(angle).toFloat() * 7.8f, 12f + sin(angle).toFloat() * 7.8f),
                            Offset(12f + cos(angle).toFloat() * 9.8f, 12f + sin(angle).toFloat() * 9.8f),
                            strokeWidth = 2.1f,
                            cap = StrokeCap.Round,
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun ThemeGlyph(isDark: Boolean, color: Color, sizeDp: Dp = 18.dp) {
    Canvas(Modifier.size(sizeDp)) {
        withTransform({ scale(size.width / 24f, size.height / 24f, pivot = Offset.Zero) }) {
            val outline = Stroke(width = 1.75f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            if (isDark) {
                // Sun icon when in dark mode (click to brighten) or indicator
                drawCircle(color, 4.5f, Offset(12f, 12f), style = outline)
                repeat(8) { i ->
                    val angle = Math.PI * i / 4
                    drawLine(
                        color,
                        Offset(12f + cos(angle).toFloat() * 7.2f, 12f + sin(angle).toFloat() * 7.2f),
                        Offset(12f + cos(angle).toFloat() * 9.6f, 12f + sin(angle).toFloat() * 9.6f),
                        strokeWidth = 1.75f,
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                // Crisp crescent moon
                drawPath(
                    Path().apply {
                        moveTo(20.2f, 14.5f)
                        quadraticTo(14.5f, 16.2f, 10.4f, 12.1f)
                        quadraticTo(6.3f, 8.0f, 8.2f, 3.6f)
                        quadraticTo(3.8f, 5.4f, 3.8f, 11.4f)
                        quadraticTo(3.8f, 18.8f, 11.6f, 19.8f)
                        quadraticTo(17.8f, 20.4f, 20.2f, 14.5f)
                        close()
                    },
                    color,
                    style = outline,
                )
            }
        }
    }
}
