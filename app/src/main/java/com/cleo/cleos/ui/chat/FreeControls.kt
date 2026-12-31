package com.cleo.cleos.ui.chat

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.FreeCard
import com.cleo.cleos.glass.LocalGlassPalette
import kotlin.math.roundToInt

import com.cleo.cleos.ai.display

@Composable
internal fun FreeControls(card: FreeCard, send: (String) -> Boolean) {
    val p = LocalGlassPalette.current
    var values by rememberSaveable { mutableStateOf(card.initial) }
    card.items.forEach { item ->
        when (item) {
            is FreeCard.Note -> {
                val visible = item.condition?.invoke(values, 0.0) ?: 1.0
                if (visible.isFinite() && visible != 0.0) Text(item.text,
                    color = if (item.condition == null) p.content else p.accentContent,
                    fontSize = if (item.heading) 16.sp else 14.sp,
                    fontWeight = if (item.heading) FontWeight.Bold else FontWeight.Normal)
            }
            is FreeCard.Stage -> MiniStage(item, values)
            is FreeCard.Input -> FreeInput(item, values[item.index], card.columns) { n ->
                values = values.copyOf().also { it[item.index] = n }
            }
            is FreeCard.Value -> {
                val value = item.calc(values, 0.0)
                val limit = item.limit?.invoke(values, 0.0)
                val valid = value.isFinite() && (limit == null || limit.isFinite() && limit > 0)
                Text(item.label, color = p.contentSecondary, fontSize = 13.sp)
                Text(item.formatted(value, limit),
                    color = p.accentContent, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
                if (limit != null && valid) Box(Modifier.fillMaxWidth().height(9.dp)
                    .clip(RoundedCornerShape(6.dp)).background(p.content.copy(alpha = .1f))) {
                    Spacer(Modifier.fillMaxHeight().fillMaxWidth((value / limit).coerceIn(0.0, 1.0).toFloat()).background(p.accent))
                }
            }
            is FreeCard.Plot -> PlotLine(item, values)
        }
    }
    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { ShareResult(card.submit, card.result(values), send) }
        TextButton(onClick = { values = card.initial }) { Text("重置", color = p.accentContent) }
    }
}

@Composable
private fun FreeInput(input: FreeCard.Input, current: Int, columns: Int, change: (Int) -> Unit) {
    val p = LocalGlassPalette.current
    val chip = Modifier.fillMaxWidth().clip(RoundedCornerShape(13.dp))
    when (input.kind) {
        "翻牌" -> FlipTile(input, current, change)
        "计数" -> Button(onClick = { change((current + 1).coerceAtMost(input.high)) },
            enabled = current < input.high, modifier = Modifier.fillMaxWidth(),
            colors = ButtonDefaults.buttonColors(containerColor = p.accent, contentColor = androidx.compose.ui.graphics.Color.White)) {
            Text(input.label + "   " + current + " / " + input.high)
        }
        "滑杆" -> {
            Text(input.label + "   " + current, color = p.content)
            Slider(current.toFloat(), { change(it.roundToInt()) },
                Modifier.semantics { contentDescription = input.label },
                valueRange = input.low.toFloat()..input.high.toFloat(),
                colors = SliderDefaults.colors(thumbColor = p.accent, activeTrackColor = p.accent))
        }
        "勾选" -> Row(chip.toggleable(current == 1, role = Role.Checkbox) { change(if (it) 1 else 0) }
            .heightIn(min = 48.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
            Checkbox(current == 1, null, Modifier.padding(end = 10.dp), colors = CheckboxDefaults.colors(checkedColor = p.accent))
            Text(input.label, color = p.content)
        }
        "选择" -> {
            Text(input.label, color = p.content, fontWeight = FontWeight.Medium)
            input.options.indices.chunked(columns).forEach { indices ->
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    indices.forEach { index ->
                        val selected = index == current
                        val option = input.options[index]
                        Text(if (selected) "✓  $option" else option,
                            Modifier.weight(1f).clip(RoundedCornerShape(13.dp))
                                .background(if (selected) p.accent.copy(alpha = .16f) else p.content.copy(alpha = .06f))
                                .selectable(selected, role = Role.RadioButton) { change(index) }.padding(12.dp),
                            color = if (selected) p.accentContent else p.content)
                    }
                }
            }
        }
        "抽签" -> {
            Button(onClick = { change(input.options.indices.random()) }, modifier = Modifier.fillMaxWidth(),
                colors = ButtonDefaults.buttonColors(containerColor = p.accent)) { Text(input.label) }
            input.options.getOrNull(current)?.let { Text(it, color = p.accentContent, fontSize = 18.sp) }
        }
    }
}

@Composable
private fun PlotLine(plot: FreeCard.Plot, values: IntArray) {
    val p = LocalGlassPalette.current
    val range = "x  ${plot.left.display()} … ${plot.right.display()}    y  ${plot.bottom.display()} … ${plot.top.display()}"
    Canvas(Modifier.fillMaxWidth().height(180.dp).clip(RoundedCornerShape(14.dp))
        .background(p.accent.copy(alpha = .065f)).semantics { contentDescription = "函数曲线 $range" }) {
        val grid = p.content.copy(alpha = .09f)
        for (i in 1..7) {
            val x = size.width * i / 8
            val y = size.height * i / 8
            drawLine(grid, Offset(x, 0f), Offset(x, size.height))
            drawLine(grid, Offset(0f, y), Offset(size.width, y))
        }
        val axis = p.content.copy(alpha = .42f)
        val zeroX = (-plot.left / (plot.right - plot.left)).toFloat() * size.width
        val zeroY = (plot.top / (plot.top - plot.bottom)).toFloat() * size.height
        if (zeroX in 0f..size.width) drawLine(axis, Offset(zeroX, 0f), Offset(zeroX, size.height), 1.dp.toPx())
        if (zeroY in 0f..size.height) drawLine(axis, Offset(0f, zeroY), Offset(size.width, zeroY), 1.dp.toPx())
        val path = Path()
        var prev = Double.NaN
        for (i in 0..256) {
            val x = plot.left + (plot.right - plot.left) * i / 256
            val y = (plot.top - plot.calc(values, x)) / (plot.top - plot.bottom)
            if (y in -1.0..2.0) {
                val px = size.width * i / 256
                val py = size.height * y.toFloat()
                if (prev !in -1.0..2.0 || kotlin.math.abs(prev-y) > 1.0) path.moveTo(px, py)
                else path.lineTo(px, py)
            }
            prev = y
        }
        drawPath(path, p.accent, style = Stroke(width = 2.5.dp.toPx()))
    }
    Text(range, color = p.contentSecondary, fontSize = 12.sp)
}
