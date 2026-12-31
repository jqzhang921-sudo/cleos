package com.cleo.cleos.ui.chat

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.Inspiration
import com.cleo.cleos.glass.LocalGlassPalette
import kotlin.math.roundToInt

internal val LocalInspiration = staticCompositionLocalOf { false }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun InspirationCard(reply: Inspiration.Reply, id: Long, answerChoice: (String, String) -> Boolean, onFavorite: () -> Unit, menu: () -> Unit) {
    val card = reply.card
    val base = LocalGlassPalette.current
    val p = remember(base, card) { (card as? com.cleo.cleos.ai.FreeCard)?.accent?.let {
        val color = Color(it or 0xff000000.toInt())
        val fill = readableColor(color, Color.White)
        base.copy(accent = fill, accentContent = readableColor(color, base.notice.tint))
    } ?: base }
    val send: (String) -> Boolean = { answerChoice(reply.title, it) }
    CompositionLocalProvider(LocalGlassPalette provides p) {
        CardBody(reply, id, answerChoice, menu, send, onFavorite)
    }
}

@Composable
private fun CardBody(reply: Inspiration.Reply, id: Long, answerChoice: (String, String) -> Boolean,
                     menu: () -> Unit, send: (String) -> Boolean, onFavorite: () -> Unit) {
    val p = LocalGlassPalette.current
    val card = reply.card
    val kind = when (card) {
        is com.cleo.cleos.ai.Creation -> "造物"
        is com.cleo.cleos.ai.FreeCard -> "自由创作"
        is Inspiration.Choice -> "一起选"
        is Inspiration.Plan -> "排计划"
        is Inspiration.Saving -> "算存钱"
    }
    val plain = LocalPlainReplies.current
    val panel = if (plain) Modifier.fillMaxWidth().padding(horizontal = 6.dp)
        else Modifier.width(bubbleMaxWidth()).clip(RoundedCornerShape(20.dp))
            .background(p.notice.tint.copy(alpha = .97f))
    Column(Modifier.padding(top = if (reply.intro.isEmpty()) 0.dp else 6.dp)
        .then(panel).combinedClickable(onClick = {}, onLongClick = menu)
        .then(if (plain) Modifier else Modifier.padding(14.dp)),
        verticalArrangement = Arrangement.spacedBy(7.dp)) {
        if (!plain) Text("✦  灵感  /  $kind", color = p.accentContent, fontSize = 12.sp)
        Text(reply.title, color = p.content, fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        key(id, reply) {
            when (card) {
                is Inspiration.Choice -> {
                    var picked by rememberSaveable { mutableIntStateOf(-1) }
                    Text(if (picked < 0) "点选即回复给 TA" else "已回复 · 可选其他选项",
                        color = p.contentSecondary, fontSize = 13.sp)
                    var lastTap by remember { mutableLongStateOf(-1000L) }
                    card.options.forEachIndexed { index, (label, _) ->
                        val selected = picked == index
                        Text(if (selected) "✓  $label" else label, Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(13.dp))
                            .background(if (selected) p.accent else p.content.copy(alpha = .065f))
                            .clickable(enabled = !selected, role = Role.Button) {
                                val now = android.os.SystemClock.elapsedRealtime()
                                if (picked != index && now - lastTap >= 800 && answerChoice(reply.title, label)) {
                                    lastTap = now
                                    picked = index
                                }
                            }
                            .padding(12.dp), color = if (selected) Color.White else p.content)
                    }
                }
                is com.cleo.cleos.ai.Creation -> CreationPlayer(card, reply.title, id, send, onFavorite)
                is com.cleo.cleos.ai.FreeCard -> FreeControls(card, send)
                is Inspiration.Plan -> PlanControls(card, send)
                is Inspiration.Saving -> SavingControls(card, send)
            }
        }
    }
}

private fun clock(minutes: Int) = (if (minutes >= 1440) "次日 " else "") +
    (minutes / 60 % 24).toString().padStart(2, '0') + ":" + (minutes % 60).toString().padStart(2, '0')

@Composable
private fun PlanControls(plan: Inspiration.Plan, send: (String) -> Boolean) {
    val p = LocalGlassPalette.current
    var values by rememberSaveable { mutableStateOf(plan.blocks.map { it.second }.toIntArray()) }
    val finish = plan.finish(values.toList())
    val spare = plan.end - finish
    Text("${clock(plan.start)} — ${clock(finish)}", color = p.content, fontSize = 20.sp)
    val colors = listOf(p.accent, Color(0xffdca168), Color(0xff69aba2), Color(0xffab91cf), Color(0xff7797ce))
    Row(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(6.dp)).background(p.content.copy(alpha = .09f)),
        horizontalArrangement = Arrangement.spacedBy(2.dp)) {
        values.forEachIndexed { i, v -> Spacer(Modifier.weight(v.toFloat()).fillMaxHeight().background(colors[i])) }
        if (spare > 0) Spacer(Modifier.weight(spare.toFloat()))
    }
    val status = when {
        spare > 0 -> "还余 $spare 分钟"
        spare < 0 -> "超出 ${-spare} 分钟"
        else -> "时间刚好"
    }
    Text("到 ${clock(plan.end)} · $status", color = if (spare < 0) p.error else p.contentSecondary, fontSize = 13.sp)
    plan.blocks.forEachIndexed { i, (name, initial) ->
        Adjust(name, values[i], "分钟", maxOf(60, initial * 2), colors[i]) { n ->
            values = values.copyOf().also { it[i] = n }
        }
    }
    val summary = plan.blocks.mapIndexed { i, block -> block.first + " " + values[i] + " 分钟" }.joinToString("、")
    ShareResult("和 TA 聊聊计划", "${clock(plan.start)} — ${clock(finish)} · $status\n$summary", send)
}

@Composable
private fun SavingControls(saving: Inspiration.Saving, send: (String) -> Boolean) {
    val p = LocalGlassPalette.current
    var amount by rememberSaveable { mutableIntStateOf(saving.weekly) }
    Text("${saving.weeks(amount)} 周可存够", color = p.accentContent, fontSize = 22.sp, fontWeight = FontWeight.Medium)
    Text("已存 ¥${saving.saved}   /   目标 ¥${saving.goal}", color = p.content, fontSize = 14.sp)
    val fraction = saving.saved.toFloat() / saving.goal
    Box(Modifier.fillMaxWidth().height(9.dp).clip(RoundedCornerShape(6.dp)).background(p.content.copy(alpha = .09f))) {
        Spacer(Modifier.fillMaxWidth(fraction).fillMaxHeight().background(p.accent))
    }
    Adjust("每周存", amount, "元", maxOf(2, saving.weekly * 3), p.accent) { amount = it }
    Text("还差 ¥${saving.remaining}，最后一周存 ¥${saving.last(amount)}", color = p.content, fontSize = 14.sp)
    ShareResult("分享试算结果", "目标 ¥${saving.goal}，已存 ¥${saving.saved}。每周存 ¥$amount，预计 ${saving.weeks(amount)} 周，最后一周存 ¥${saving.last(amount)}。", send)
}

@Composable
private fun Adjust(label: String, value: Int, unit: String, max: Int, color: Color, change: (Int) -> Unit) {
    val p = LocalGlassPalette.current
    Row {
        Text(label, Modifier.weight(1f), color = p.content, fontSize = 14.sp)
        Text("$value $unit", color = p.content, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
    Slider(value.toFloat(), { change(it.roundToInt().coerceIn(1, max)) },
        modifier = Modifier.semantics { contentDescription = "$label $value $unit" },
        valueRange = 1f..max.toFloat(), colors = SliderDefaults.colors(thumbColor = color,
            activeTrackColor = color, inactiveTrackColor = p.content.copy(alpha = .1f)))
}
