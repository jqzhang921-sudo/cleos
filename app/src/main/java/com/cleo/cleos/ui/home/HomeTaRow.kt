package com.cleo.cleos.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Avatar
import com.cleo.cleos.ui.common.avatarLetter
import com.cleo.cleos.ui.common.circularPressFeedback
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

internal object HomeTaOrder {
    fun apply(ids: List<Long>, saved: List<Long>): List<Long> = (saved.filter(ids.toSet()::contains) + ids).distinct()

    fun move(order: List<Long>, from: Int, to: Int): List<Long> =
        if (from == to) order else order.toMutableList().apply { add(to, removeAt(from)) }
}

private data class TaDrag(val id: Long, val order: List<Long>, val finger: Float, val grab: Float)

@Composable
internal fun TaRow(
    tas: List<CompanionEntity>,
    savedOrder: List<Long>,
    currentId: Long,
    onReorder: suspend (List<Long>) -> Unit,
    onSelect: (Long) -> Unit,
    onAdd: () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    val haptics = LocalHapticFeedback.current
    val scroll = rememberScrollState()
    val cardWidth = 58.dp
    val spacing = 12.dp
    val density = LocalDensity.current
    val stride = with(density) { cardWidth.roundToPx() + spacing.roundToPx() }
    val padding = with(density) { spacing.roundToPx() }
    val edge = with(density) { 42.dp.toPx() }
    val direction = if (LocalLayoutDirection.current == LayoutDirection.Ltr) 1 else -1
    val byId = remember(tas) { tas.associateBy { it.id } }
    val ids = byId.keys.toList()
    val committed = HomeTaOrder.apply(ids, savedOrder)
    var drag by remember { mutableStateOf<TaDrag?>(null) }
    var pending by remember { mutableStateOf<List<Long>?>(null) }
    var saveError by remember { mutableStateOf(false) }
    var viewport by remember { mutableIntStateOf(0) }
    val order = HomeTaOrder.apply(ids, drag?.order ?: pending ?: committed)
    val latestOrder by rememberUpdatedState(order)
    val latestCommitted by rememberUpdatedState(committed)
    val latestSave by rememberUpdatedState(onReorder)
    fun save(next: List<Long>) {
        if (next == latestCommitted) return
        pending = next
        saveError = false
        scope.launch {
            try {
                latestSave(next)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                pending = null
                saveError = true
            }
        }
    }
    LaunchedEffect(committed, pending) {
        if (pending == committed) pending = null
    }
    LaunchedEffect(ids) {
        if (drag?.order?.toSet()?.let { it != byId.keys } == true) drag = null
        if (pending?.toSet()?.let { it != byId.keys } == true) pending = null
    }
    fun move(active: TaDrag, finger: Float, scrollOffset: Float) {
        val start = finger + scrollOffset - active.grab - padding
        val target = (start / stride).roundToInt().coerceIn(0, active.order.lastIndex)
        drag = active.copy(order = HomeTaOrder.move(active.order, active.order.indexOf(active.id), target), finger = finger)
    }
    LaunchedEffect(drag?.id, viewport, edge) {
        if (drag == null || viewport == 0) return@LaunchedEffect
        scroll.scroll {
            while (true) {
                withFrameNanos { }
                val active = drag ?: break
                val nearStart = (edge - active.finger).coerceIn(0f, edge)
                val nearEnd = (active.finger - viewport + edge).coerceIn(0f, edge)
                val delta = scrollBy((nearEnd - nearStart) / 4)
                if (delta != 0f) move(active, active.finger, scroll.value.toFloat())
            }
        }
    }
    GlassSurface(
        modifier = Modifier.fillMaxWidth(),
        shape = GlassShape.Rounded(24.dp),
        contentPadding = PaddingValues(vertical = 12.dp),
    ) {
        Column {
            Row(
                Modifier.fillMaxWidth().onSizeChanged { viewport = it.width }
                    .horizontalScroll(scroll).padding(horizontal = spacing),
                horizontalArrangement = Arrangement.spacedBy(spacing),
            ) {
                order.forEachIndexed { index, id -> key(id) {
                    val t = byId.getValue(id)
                    val here = t.id == currentId
                    val interaction = remember { MutableInteractionSource() }
                    val active = drag?.takeIf { it.id == id }
                    Column(
                        Modifier.width(cardWidth)
                            .zIndex(if (active != null) 1f else 0f)
                            .graphicsLayer {
                                translationX = direction * (active?.let {
                                    it.finger + scroll.value - it.grab - padding - index * stride
                                } ?: 0f)
                                scaleX = if (active != null) 1.08f else 1f
                                scaleY = scaleX
                            }
                            .pointerInput(id, stride, padding, direction) {
                                detectDragGesturesAfterLongPress(
                                    onDragStart = { position ->
                                        val ordered = latestOrder
                                        if (pending == null && ordered.size > 1 && id in ordered) {
                                            val grab = if (direction == 1) position.x else size.width - position.x
                                            val finger = padding + ordered.indexOf(id) * stride - scroll.value + grab
                                            drag = TaDrag(id, ordered, finger, grab)
                                            haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                        }
                                    },
                                    onDrag = { change, amount ->
                                        drag?.takeIf { it.id == id }?.let {
                                            change.consume()
                                            move(it, it.finger + direction * amount.x, scroll.value.toFloat())
                                        }
                                    },
                                    onDragEnd = {
                                        drag?.takeIf { it.id == id }?.let {
                                            save(it.order)
                                            drag = null
                                        }
                                    },
                                    onDragCancel = { if (drag?.id == id) drag = null },
                                )
                            }
                            .clickable(interactionSource = interaction, indication = null,
                                onClickLabel = "和${t.name.ifBlank { "TA" }}聊", onClick = { onSelect(id) })
                            .semantics {
                                customActions = buildList {
                                    if (index > 0) add(CustomAccessibilityAction("向前移动") {
                                        if (pending != null || drag != null) false
                                        else { save(HomeTaOrder.move(order, index, index - 1)); true }
                                    })
                                    if (index < order.lastIndex) add(CustomAccessibilityAction("向后移动") {
                                        if (pending != null || drag != null) false
                                        else { save(HomeTaOrder.move(order, index, index + 1)); true }
                                    })
                                }
                            },
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Box(Modifier.size(54.dp).circularPressFeedback(interaction)
                            .then(if (here) Modifier.border(2.dp, palette.accent, CircleShape) else Modifier).padding(4.dp)) {
                            Avatar(t.avatar, t.avatarEmoji ?: avatarLetter(t.name, "TA"), 46.dp)
                        }
                        Spacer(Modifier.height(4.dp))
                        Text(t.name.ifBlank { "TA" }, color = if (here) palette.accentContent else palette.contentSecondary,
                            fontSize = 12.sp, fontWeight = if (here) FontWeight.SemiBold else FontWeight.Normal,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                } }
                val addInteraction = remember { MutableInteractionSource() }
                Column(Modifier.width(cardWidth).clickable(interactionSource = addInteraction, indication = null, onClick = onAdd),
                    horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(54.dp).circularPressFeedback(addInteraction).padding(4.dp)
                        .background(palette.content.copy(alpha = 0.08f), CircleShape), contentAlignment = Alignment.Center) {
                        Icon(Icons.Rounded.Add, contentDescription = "添加一个 TA", tint = palette.contentSecondary)
                    }
                    Spacer(Modifier.height(4.dp))
                    Text("添加", color = palette.contentSecondary, fontSize = 12.sp)
                }
            }
            if (saveError) Text("顺序没有保存，请重试", modifier = Modifier.padding(horizontal = spacing),
                color = palette.error, fontSize = 12.sp)
        }
    }
}
