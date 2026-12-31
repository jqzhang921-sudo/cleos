package com.cleo.cleos.ui.todo

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.FormatListBulleted
import androidx.compose.material.icons.rounded.CalendarMonth
import androidx.compose.material.icons.rounded.CalendarViewMonth
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.ViewWeek
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.cleo.cleos.data.db.TodoEntity
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.Dates
import kotlinx.coroutines.delay
import java.time.LocalDate
import java.time.ZoneId

internal enum class AgendaView(val label: String, val level: AgendaCalendarLevel, val icon: ImageVector) {
    List("清单", AgendaCalendarLevel.Week, Icons.AutoMirrored.Rounded.FormatListBulleted),
    Timeline("时间轴", AgendaCalendarLevel.Week, Icons.Rounded.Schedule),
    Overview("总览", AgendaCalendarLevel.Month, Icons.Rounded.CalendarViewMonth),
    Week("周视图", AgendaCalendarLevel.Week, Icons.Rounded.ViewWeek),
    MonthEvents("日程月历", AgendaCalendarLevel.Schedule, Icons.Rounded.CalendarMonth),
}

@Composable
internal fun AgendaList(
    items: List<AgendaItem>,
    day: LocalDate,
    zone: ZoneId,
    onToggle: (TodoEntity) -> Unit,
    onOpen: (AgendaItem) -> Unit,
) {
    val finishTimes = remember(items, zone) { items.map { TodoAgenda.finishTime(it, zone) } }
    var now by remember(day) { mutableLongStateOf(System.currentTimeMillis()) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { now = System.currentTimeMillis() }
    LaunchedEffect(finishTimes, now) {
        val next = finishTimes.asSequence().filterNotNull().filter { it > now }.minOrNull() ?: return@LaunchedEffect
        // Recheck the wall clock occasionally while waiting for the next item to finish.
        delay((next - System.currentTimeMillis()).coerceIn(1L, 60_000L))
        now = System.currentTimeMillis()
    }
    items.forEachIndexed { index, item ->
        val past = finishTimes[index]?.let { it <= now } == true
        AgendaRow(item, day, zone, onToggle, past = past) { onOpen(item) }
    }
}

@Composable
internal fun AgendaTimeline(
    items: List<AgendaItem>,
    day: LocalDate,
    zone: ZoneId,
    onToggle: (TodoEntity) -> Unit,
    onOpen: (AgendaItem) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val axisWidth = 66.dp * LocalDensity.current.fontScale.coerceIn(1f, 1.55f)
    val dayStart = day.atStartOfDay(zone).toInstant().toEpochMilli()
    Column {
        items.forEachIndexed { index, item ->
            val label = when (item) {
                is AgendaItem.Task -> "待办"
                is AgendaItem.Event -> if (item.event.allDay) "全天" else Dates.time(maxOf(dayStart, item.event.begin))
            }
            Row(
                Modifier.fillMaxWidth().drawBehind {
                    val x = (axisWidth - 7.dp).toPx()
                    val y = 25.dp.toPx()
                    if (items.size > 1) {
                        drawLine(palette.accentContent.copy(alpha = .28f),
                            start = Offset(x, if (index == 0) y else 0f),
                            end = Offset(x, if (index == items.lastIndex) y else size.height),
                            strokeWidth = 1.dp.toPx())
                    }
                    drawCircle(palette.accentContent, radius = 3.dp.toPx(), center = Offset(x, y))
                }.padding(bottom = if (index == items.lastIndex) 0.dp else 8.dp),
            ) {
                Text(label, Modifier.width(axisWidth).padding(start = 2.dp, end = 14.dp, top = 16.dp),
                    color = palette.contentSecondary, fontSize = 12.sp)
                Column(Modifier.weight(1f)) {
                    AgendaRow(item, day, zone, onToggle) { onOpen(item) }
                }
            }
        }
    }
}

@Composable
internal fun AgendaWeek(
    selected: LocalDate,
    entries: Map<LocalDate, List<AgendaItem>>,
    zone: ZoneId,
    onPick: (LocalDate) -> Unit,
    onToggle: (TodoEntity) -> Unit,
    onOpen: (AgendaItem, LocalDate) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val days = TodoAgenda.week(selected).filter { day ->
        day.year in 1..9999 && (day == selected || entries[day].orEmpty().isNotEmpty())
    }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        days.forEach { day ->
            val rows = entries[day].orEmpty()
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp))
                        .selectable(selected = day == selected, role = Role.Button,
                            onClick = { onPick(day) }).padding(horizontal = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("${Dates.weekday(day)} · ${Dates.monthDay(day)}", Modifier.weight(1f),
                        color = if (day == selected) palette.accentContent else palette.content,
                        fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(if (rows.isEmpty()) "无安排" else "${rows.size} 项", color = palette.contentSecondary, fontSize = 12.sp)
                }
                rows.forEach { item ->
                    AgendaRow(item, day, zone, onToggle) {
                        onPick(day)
                        onOpen(item, day)
                    }
                }
            }
        }
    }
}
