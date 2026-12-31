package com.cleo.cleos.ui.chat

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.dp

@Composable
internal fun Modifier.swipeToQuote(enabled: Boolean, motion: Boolean, onQuote: () -> Unit): Modifier {
    if (!enabled) return this
    val quote by rememberUpdatedState(onQuote)
    val haptics = LocalHapticFeedback.current
    var distance by remember { mutableFloatStateOf(0f) }
    var dragging by remember { mutableStateOf(false) }
    val shift by animateFloatAsState(
        targetValue = if (motion) distance else 0f,
        animationSpec = if (dragging || !motion) snap() else spring(),
        label = "引用手势",
    )
    return pointerInput(haptics) {
        val threshold = 56.dp.toPx()
        val maxShift = 12.dp.toPx()
        var travel = 0f
        fun reset() {
            distance = 0f
            dragging = false
        }
        detectHorizontalDragGestures(
            onDragStart = {
                travel = 0f
                dragging = true
            },
            onDragCancel = ::reset,
            onDragEnd = {
                reset()
                if (travel >= threshold) {
                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                    quote()
                }
            },
        ) { change, delta ->
            change.consume()
            travel -= delta
            distance = -maxShift * (travel / threshold).coerceIn(0f, 1f)
        }
    }.graphicsLayer { translationX = shift }
}
