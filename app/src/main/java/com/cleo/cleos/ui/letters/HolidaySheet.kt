package com.cleo.cleos.ui.letters

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.cleo.cleos.ai.ToolGroup
import com.cleo.cleos.data.*
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.common.FrostedBottomSheet
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.settings.Chip
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
internal fun HolidaySettings(ta: CompanionEntity, settings: AppSettings) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    val key = ChatNames.key(ta)
    val saved = settings.holidayLetters[key] ?: HolidayPlan()
    val allowed = ToolGroup.Letters in settings.tools
    var editing by remember(key) { mutableStateOf(false) }
    TextButton(onClick = { editing = true }) {
        Text("节日来信 · " + when {
            !saved.enabled -> "设置"
            !allowed -> "权限已关闭"
            else -> "已开启"
        }, color = palette.accentContent)
    }
    if (!editing) return
    var plan by remember(key) { mutableStateOf(saved) }
    var date by remember { mutableStateOf("") }
    var label by remember { mutableStateOf("") }
    var saving by remember { mutableStateOf(false) }
    var issue by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val adding = date.isNotBlank() || label.isNotBlank()
    val canAdd = plan.extra.size < 12 && HolidayPlan.parse(date) != null && date !in plan.extra && label.isNotBlank()
    val badBirthday = plan.birthday.isNotBlank() && HolidayPlan.parse(plan.birthday) == null
    FrostedBottomSheet(onDismissRequest = { if (!saving) editing = false },
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("节日来信", Modifier.weight(1f), color = palette.content, fontSize = 22.sp)
                Switch(plan.enabled, { plan = plan.copy(enabled = it) })
            }
            Text("只为${ChatNames.display(settings, ta).ifBlank { "TA" }}设置。最多提前一天调用模型准备信件，会产生模型用量。同一天的心愿合写一封，早上 8 点起送达聊天和信箱，主页保留未读提醒。",
                color = palette.contentSecondary, fontSize = 13.sp)
            if (!allowed) Text("请在工具权限中开启「信件」，才能准备节日来信。", color = palette.error)
            if (plan.enabled) {
                Text("每年都想收到信的日子", color = palette.content)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    (HolidayPlan.fixed.keys + HolidayPlan.traditional.keys + "相识纪念日").forEach { name ->
                        Chip(name, name in plan.events) {
                            plan = plan.copy(events = if (name in plan.events) plan.events - name else plan.events + name)
                        }
                    }
                }
                Text("传统节日按农历。相识纪念日沿用主页的相识日期，从一周年开始。", color = palette.contentSecondary, fontSize = 12.sp)
                OutlinedTextField(plan.birthday, { plan = plan.copy(birthday = it.take(5)) }, Modifier.fillMaxWidth(),
                    label = { Text("我的生日（选填，如 06-18）") }, singleLine = true, isError = badBirthday)
                Text("特别的日子", color = palette.content)
                plan.extra.forEach { (day, title) ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("$day　$title", Modifier.weight(1f), color = palette.content)
                        TextButton({ plan = plan.copy(extra = plan.extra - day) }) { Text("移除") }
                    }
                }
                if (plan.extra.size < 12) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(date, { date = it.take(5) }, Modifier.weight(1f), singleLine = true,
                            label = { Text("月-日") }, placeholder = { Text("12-15") })
                        OutlinedTextField(label, { label = it.take(16) }, Modifier.weight(1.4f),
                            label = { Text("纪念日名称") }, singleLine = true)
                        TextButton(enabled = canAdd, onClick = {
                            plan = plan.copy(extra = plan.extra + (date to label.trim()))
                            date = ""
                            label = ""
                        }) { Text("添加") }
                    }
                    if (adding && !canAdd) Text("请填写日期和名称，日期如 12-15，不能与上面的自定义日期重复。", color = palette.contentSecondary, fontSize = 12.sp)
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("节日专属信封和信纸", Modifier.weight(1f), color = palette.content)
                    Switch(plan.festive, { plan = plan.copy(festive = it) })
                }
                Text("关闭专属样式后沿用默认信封。关闭节日来信会撤下尚未送达的节日信。", color = palette.contentSecondary, fontSize = 12.sp)
            }
            if (issue) Text("未能保存，请重试。", color = palette.error)
            Button(modifier = Modifier.fillMaxWidth(), enabled = !saving && (!plan.enabled || (!badBirthday && (!adding || canAdd))),
                onClick = {
                    val next = if (plan.enabled && canAdd) plan.copy(extra = plan.extra + (date to label.trim())) else plan
                    saving = true
                    scope.launch {
                        try {
                            c.letters.configure(ta, next)
                            editing = false
                        } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { issue = true }
                        finally { saving = false }
                    }
                }) { Text(if (saving) "正在保存…" else "保存") }
        }
    }
}
