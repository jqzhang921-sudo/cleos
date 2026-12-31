package com.cleo.cleos.ui.chat

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import kotlinx.coroutines.launch
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp

/** Keeps arrival independent of the lazy list following the new message to the bottom. */
@Composable
internal fun Modifier.messageArrival(
    key: Any, createdAt: Long?, motion: Boolean, mine: Boolean, handover: Boolean = false,
): Modifier {
    // Decide once per lazy item, including when the live row becomes a stored message.
    val fresh = remember(key) {
        motion && !handover && (createdAt == null || System.currentTimeMillis() - createdAt in 0..1_500)
    }
    if (!fresh) return this
    val seen = if (createdAt != null) rememberSaveable(key) { mutableStateOf(false) } else null
    val arrival = remember(key) { if (seen?.value == true) null else Animatable(0f) } ?: return this
    val growth = remember(arrival) { Animatable(0f) }
    LaunchedEffect(arrival, motion) {
        seen?.value = true
        if (!motion) {
            arrival.snapTo(1f)
            growth.snapTo(1f)
        } else if (arrival.value == 0f) {
            launch { growth.animateTo(1f, tween(310)) }
            arrival.animateTo(1f, spring(dampingRatio = .68f, stiffness = 340f, visibilityThreshold = .001f))
        }
    }
    if (!motion) return this
    return graphicsLayer {
        val p = arrival.value
        val remaining = 1f - p
        val distance = minOf(size.width * .065f, 18.dp.toPx())
        transformOrigin = TransformOrigin(if (mine) 1f else 0f, 1f)
        translationX = (if (mine) distance else -distance) * remaining
        // Bound corner travel even for tall attachments or a growing streamed reply.
        val shrink = minOf(.105f, 32.dp.toPx() / size.width.coerceAtLeast(1f),
            16.dp.toPx() / size.height.coerceAtLeast(1f))
        val scale = 1f - shrink * (1f - growth.value)
        scaleX = scale
        scaleY = scale
        alpha = (p * 1.65f).coerceIn(0f, 1f)
    }
}
