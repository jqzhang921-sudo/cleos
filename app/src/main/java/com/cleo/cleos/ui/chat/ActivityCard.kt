package com.cleo.cleos.ui.chat

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.*
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Warning
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.data.ThoughtSource
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.ThinkingHeartbeat

/** Keep the live indicator and the saved activity header on the same text inset. */
@Composable
internal fun ReplyProcessFrame(
    modifier: Modifier = Modifier,
    livePlaceholder: Boolean = false,
    content: @Composable () -> Unit,
) {
    val palette = LocalGlassPalette.current
    when {
        LocalPlainReplies.current -> Box(modifier.padding(horizontal = 6.dp),
            contentAlignment = Alignment.CenterStart) { content() }
        livePlaceholder -> GlassSurface(modifier, style = palette.bubble,
            shape = GlassShape.Rounded(20.dp), contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)) { content() }
        else -> GlassSurface(modifier, style = palette.card,
            shape = GlassShape.Rounded(16.dp), contentPadding = PaddingValues(horizontal = 10.dp, vertical = 3.dp)) { content() }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
internal fun ActivityCard(
    events: List<ChatActivity>, live: Boolean, identity: Any, maxWidth: Dp,
    forceOpen: Boolean = false, onOpenCall: (Long) -> Unit, onLongClick: () -> Unit,
    thinking: Boolean = false,
) {
    val palette = LocalGlassPalette.current
    val expanded = if (live) remember(identity) { mutableStateOf(false) }
        else rememberSaveable(identity) { mutableStateOf(false) }
    var open by expanded
    LaunchedEffect(forceOpen) { if (forceOpen) open = true }
    val tools = remember(events) { events.filterIsInstance<ChatActivity.Tool>() }
    val failures = remember(tools) { tools.map { ToolRuns.failed(it.message.note.orEmpty()) } }
    val stack = remember(tools, failures) { ToolKinds.stack(tools.map { it.kind }, failures, max = 3) }
    val interrupted = events.any { it is ChatActivity.Thought && it.interrupted }
    val failed = failures.any { it } || interrupted
    val sources = events.filterIsInstance<ChatActivity.Thought>().map { it.source }.distinct()
    val hasThought = sources.isNotEmpty()
    val title = sources.singleOrNull()?.takeUnless { it == ThoughtSource.Thinking }?.label
    val description = "回复过程：${tools.size} 次工具调用" +
        (if (hasThought) "，含" + sources.joinToString("、") { it.label } else "") + (if (live) "，正在进行" else "") +
        (if (interrupted) "，回复已中断" else "") +
        (if (failed) "，有未完成的操作" else "")
    val angle by animateFloatAsState(if (open) 180f else 0f,
        spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow), label = "activity-chevron")
    val scroll = rememberScrollState()
    val plain = LocalPlainReplies.current
    ReplyProcessFrame(if (plain) Modifier.fillMaxWidth() else Modifier.widthIn(max = maxWidth)) {
        Column(Modifier.animateContentSize(spring(dampingRatio = 0.88f, stiffness = Spring.StiffnessMediumLow))) {
            Row(
                Modifier
                    // Keep the folded pill compact, but make the whole expanded
                    // header above the divider a target (including empty space).
                    .then(if (open || plain) Modifier.fillMaxWidth() else Modifier)
                    .widthIn(min = 28.dp).heightIn(min = if (plain) 26.dp else 22.dp)
                    .semantics {
                        contentDescription = description
                        stateDescription = if (open) "已展开" else "已收起"
                    }
                    .combinedClickable(interactionSource = null, indication = null, role = Role.Button,
                        onClickLabel = if (open) "收起回复过程" else "展开回复过程",
                        onClick = { open = !open }, onLongClickLabel = "多选过程记录", onLongClick = onLongClick),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (plain) {
                    val running = events.lastOrNull() as? ChatActivity.Running
                    if (live && !interrupted) {
                        ProcessSpinner()
                        Spacer(Modifier.width(4.dp))
                    }
                    stack.shown.forEach { (kind, bad) ->
                        Icon(if (bad) Icons.Outlined.Warning else kind.icon(), contentDescription = null,
                            tint = if (bad) palette.error else palette.contentSecondary.copy(alpha = if (palette.dark) .56f else .48f),
                            modifier = Modifier.size(12.dp))
                        Spacer(Modifier.width(4.dp))
                    }
                    val summary = buildList {
                        when {
                            interrupted -> add("回复已中断")
                            live && thinking -> add("正在思考…")
                            hasThought -> add(title ?: "已思考")
                        }
                        if (tools.size == 1 && !failed) {
                            add(tools.first().message.note?.takeIf { it.isNotBlank() }?.lineSequence()?.first()
                                ?.takeIf { it.length in 1..22 } ?: "调用了 1 次工具")
                        } else if (tools.isNotEmpty()) add("调用了 ${tools.size} 次工具")
                        if (failures.any { it }) add("有操作未完成")
                        if (live && !thinking && running != null) add(running.text)
                    }.joinToString(" · ")
                    Text(summary.ifEmpty { if (live) "正在回复…" else "回复过程" },
                        color = if (failed) palette.error else palette.contentSecondary,
                        fontSize = 12.sp, lineHeight = 17.sp, maxLines = 2,
                        overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(3.dp))
                } else {
                    if (hasThought || live) {
                        if (interrupted) Icon(Icons.Outlined.Warning, contentDescription = null,
                            tint = palette.error, modifier = Modifier.size(12.dp))
                        else if (hasThought || thinking) ThinkingHeartbeat(live && thinking, Modifier.size(16.dp))
                        else ActivityDot(live)
                        if (!interrupted && (hasThought || thinking)) {
                            Spacer(Modifier.width(6.dp))
                            Text(title ?: if (live && thinking) "在想" else "想了想", color = palette.contentSecondary, fontSize = 13.sp)
                        }
                        if (stack.shown.isNotEmpty()) Spacer(Modifier.width(6.dp))
                    }
                    // Keep the original connected tool-icon strip while folding thoughts into the same panel.
                    stack.shown.forEachIndexed { i, (kind, bad) ->
                        if (i > 0) Box(Modifier.padding(horizontal = 2.dp).width(6.dp).height(1.dp)
                            .background(palette.contentSecondary.copy(alpha = 0.35f)))
                        Icon(if (bad) Icons.Outlined.Warning else kind.icon(), contentDescription = null,
                            tint = if (bad) palette.error else palette.contentSecondary, modifier = Modifier.size(14.dp))
                    }
                    if (stack.more > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text("+${stack.more}", color = palette.contentSecondary, fontSize = 11.sp)
                    }
                    // A failure beyond the displayed kinds must still be visible when folded.
                    if (stack.hiddenFailed) {
                        Spacer(Modifier.width(4.dp))
                        Icon(Icons.Outlined.Warning, contentDescription = null, tint = palette.error, modifier = Modifier.size(12.dp))
                    }
                    Spacer(Modifier.width(if (stack.shown.isEmpty()) 8.dp else 4.dp))
                }
                Icon(Icons.Rounded.ExpandMore, contentDescription = null, tint = palette.contentSecondary,
                    modifier = Modifier.size(if (plain) 12.dp else 14.dp).graphicsLayer { rotationZ = angle })
            }
            if (open) {
                Spacer(Modifier.height(4.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(palette.content.copy(alpha = 0.08f)))
                Column(Modifier.heightIn(max = 300.dp).verticalScroll(scroll).padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    events.forEach { event ->
                        when (event) {
                            is ChatActivity.Thought -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                if (title != event.source.label || event.interrupted) {
                                    Text(event.source.label + if (event.interrupted) " · 回复已中断" else "",
                                        color = if (event.interrupted) palette.error else palette.contentSecondary, fontSize = 12.sp)
                                }
                                SelectionContainer {
                                    Text(event.text.trim(), color = palette.contentSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                                }
                            }
                            is ChatActivity.Tool -> {
                                val bad = ToolRuns.failed(event.message.note.orEmpty())
                                Row(Modifier.fillMaxWidth().clickable(role = Role.Button,
                                    onClickLabel = "查看工具参数和结果") { onOpenCall(event.message.id) }
                                    .padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Icon(if (bad) Icons.Outlined.Warning else event.kind.icon(), contentDescription = null,
                                        tint = if (bad) palette.error else palette.contentSecondary, modifier = Modifier.size(if (plain) 12.dp else 14.dp))
                                    Text(event.message.note.orEmpty(), color = if (bad) palette.error else palette.contentSecondary,
                                        fontSize = 13.sp, lineHeight = 19.sp, maxLines = 3, overflow = TextOverflow.Ellipsis,
                                        modifier = Modifier.weight(1f))
                                    Text("›", color = palette.contentSecondary, fontSize = 13.sp)
                                }
                            }
                            is ChatActivity.Running -> Text(event.text, color = palette.contentSecondary,
                                fontSize = 13.sp, lineHeight = 19.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ProcessSpinner() {
    val angle by if (com.cleo.cleos.ui.common.systemMotionEnabled())
        rememberInfiniteTransition(label = "reply-progress").animateFloat(
        initialValue = 0f, targetValue = 360f,
        animationSpec = infiniteRepeatable(tween(1400, easing = LinearEasing)),
        label = "reply-rotation",
    ) else remember { mutableFloatStateOf(0f) }
    Icon(Icons.Rounded.Refresh, contentDescription = null,
        tint = LocalGlassPalette.current.contentSecondary,
        modifier = Modifier.size(14.dp).graphicsLayer { rotationZ = angle })
}

@Composable
internal fun PlainProgress(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        ProcessSpinner()
        Text(text, color = LocalGlassPalette.current.contentSecondary, fontSize = 12.sp, lineHeight = 17.sp)
    }
}

@Composable
private fun ActivityDot(running: Boolean) {
    val palette = LocalGlassPalette.current
    val opacity = if (running) {
        val transition = rememberInfiniteTransition(label = "activity-status")
        val value by transition.animateFloat(0.35f, 0.9f,
            infiniteRepeatable(tween(1000), RepeatMode.Reverse), label = "activity-breath")
        value
    } else 0.45f
    Box(Modifier.size(4.dp).alpha(opacity).background(palette.contentSecondary, CircleShape))
}

private val ThoughtSource.label: String
    get() = when (this) {
        ThoughtSource.Thinking -> "思考"
        ThoughtSource.ProviderSummary -> "思考摘要"
        ThoughtSource.AnswerExplanation -> "回答说明"
    }
