package com.cleo.cleos.ui.savings

import androidx.compose.ui.graphics.rememberGraphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.ai.ApiMessage
import com.cleo.cleos.ai.ChatEvent
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.data.TokenCosts
import com.cleo.cleos.data.WalletMonth
import com.cleo.cleos.data.db.CompanionEntity
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.time.YearMonth

private const val ChatCostsTitle = "聊天费用"

private fun balance(cents: Long) = "¥${SavingsRules.format(cents)}"

private fun YearMonth.receiptLabel() = "${year}年${monthValue}月"

private fun CompanionEntity.receiptName() = name.trim().ifBlank { "TA" }

private fun savingsRows(receipt: WalletMonth?) = buildList {
    add("存入" to (receipt?.let { balance(it.deposits) } ?: "—"))
    add("取出" to (receipt?.let { balance(it.withdrawals) } ?: "—"))
    if (receipt != null && receipt.adjustments != 0L) add("更正差额" to balance(receipt.adjustments))
}

private fun interactionRows(receipt: WalletMonth?) = listOf(
    "我的消息" to (receipt?.let { "${it.userMessages} 条" } ?: "—"),
    "TA 的消息" to (receipt?.let { "${it.taMessages} 条" } ?: "—"),
    "照片" to (receipt?.let { "${it.photos} 张" } ?: "—"),
    "语音消息" to (receipt?.let { "${it.voiceMessages} 条" } ?: "—"),
    "通话" to (receipt?.let { "${it.callCount} 次 · ${it.callMs / 60_000} 分 ${it.callMs / 1_000 % 60} 秒" } ?: "—"),
)

private fun chatCostRows(receipt: WalletMonth?) = buildList {
    val costs = receipt?.chatCosts
    costs?.totals.orEmpty().forEach { charge ->
        val source = if (charge.reported) "接口报告" else "按当前单价估算"
        add("$source · ${charge.currency.name}" to charge.display())
    }
    if (costs != null && costs.unpricedReplies > 0) add("有用量但未计价" to "${costs.unpricedReplies} 条")
    if (isEmpty()) add("已记录费用" to (if (receipt == null) "—" else "暂无用量记录"))
}

@Composable
internal fun WalletReceiptScreen(owner: Long?, onBack: () -> Unit) {
    val c = appContainer()
    val layer = rememberGraphicsLayer()
    val palette = LocalGlassPalette.current
    val companions by c.companions.all.collectAsStateWithLifecycle(null)
    val current by c.companions.current.collectAsStateWithLifecycle(null)
    val priceProfiles by c.modelProfiles.profiles.collectAsStateWithLifecycle(null)
    val prices = remember(priceProfiles) { priceProfiles?.let(TokenCosts::pricesFor) }
    val scope = rememberCoroutineScope()
    var selectedOwner by rememberSaveable(owner) { mutableStateOf(owner) }
    val ta = companions?.firstOrNull { it.id == selectedOwner }
        ?: current?.let { active -> companions?.firstOrNull { it.id == active.id } }
    val today = YearMonth.now()
    var monthLabel by rememberSaveable { mutableStateOf(today.minusMonths(1).toString()) }
    val month = remember(monthLabel) { YearMonth.parse(monthLabel) }
    var receipt by remember(ta?.id, ta?.createdAt) { mutableStateOf<WalletMonth?>(null) }
    val ready = receipt?.takeIf { it.month == monthLabel }
    var retry by remember { mutableIntStateOf(0) }
    var readError by remember(ta?.id, ta?.createdAt, month, retry, prices) { mutableStateOf(false) }
    var writing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    LaunchedEffect(ta?.id, ta?.createdAt, month, retry, prices) {
        val companion = ta ?: return@LaunchedEffect
        val rates = prices ?: return@LaunchedEffect
        try {
            receipt = c.wallet.receipt(companion.id, month, expectedCreatedAt = companion.createdAt, prices = rates)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            readError = true
        }
    }

    fun writeNote() {
        val companion = ta ?: return
        val input = ready ?: return
        writing = true
        message = null
        scope.launch {
            try {
                val endpoint = c.chatClient.endpoint(companion.apiBaseUrl, companion.apiModel, c.secrets)
                    ?: error("先在「模型」里接好 TA 的模型。")
                val rows = interactionRows(input) + savingsRows(input) + ("本月净存" to balance(input.net))
                val stats = rows.joinToString("\n") { (label, value) -> "$label   $value" }
                val note = withTimeout(40_000) {
                    val write = StringBuilder()
                    c.chatClient.stream(endpoint, listOf(
                        ApiMessage("system", "你是 ${companion.receiptName()}。为你们的月度小票写一小段自然的中文寄语，最多 120 字。只参考给出的统计，不编造事件、不提账目以外的细节。只输出寄语正文。"),
                        ApiMessage("user", "月份 ${input.month}\n$stats"),
                    )).collect { event ->
                        if (event is ChatEvent.Delta && write.length < 280) write.append(event.text.take(280 - write.length))
                    }
                    write.toString().trim()
                }
                check(note.isNotBlank()) { "模型还没有写出寄语。" }
                c.wallet.saveReceiptNote(companion.id, companion.createdAt, month, note)
                receipt = input.copy(note = note)
            } catch (_: TimeoutCancellationException) {
                message = "TA 写寄语超时了。"
            } catch (e: CancellationException) {
                throw e
            } catch (e: IllegalStateException) {
                message = e.message ?: "寄语未保存。"
            } catch (_: Exception) {
                message = "暂时连不上 TA 的模型，寄语未保存。"
            } finally {
                writing = false
            }
        }
    }

    fun moveMonth(delta: Long) {
        message = null
        monthLabel = month.plusMonths(delta).toString()
    }

    // Keep the complete previous month on paper until the new query finishes. The month
    // label and all its numbers update in the same frame. Never reuse another TA's paper.
    val paper = receipt.takeUnless { readError }
    val paperMonth = paper?.let { YearMonth.parse(it.month) } ?: month
    GlassPage(overlay = { backdrop ->
        GlassTopBar("月度小票", backdrop,
            leading = { GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, "返回", onBack, backdrop) })
    }) {
        Column(
            Modifier.fillMaxSize().fadeUnderTopBar(top).verticalScroll(rememberScrollState())
                .padding(start = 20.dp, end = 20.dp, top = top + 8.dp, bottom = bottom + 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.widthIn(max = 440.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                ReceiptCompanionPicker(ta, companions.orEmpty(), enabled = !writing) {
                    message = null
                    selectedOwner = it
                }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = { moveMonth(-1) }, enabled = !writing && month.year > 1900) {
                        Icon(Icons.Rounded.ChevronLeft, "上个月")
                    }
                    Text(paperMonth.receiptLabel(), Modifier.weight(1f), color = palette.content,
                        fontSize = 18.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                    IconButton(onClick = { moveMonth(1) }, enabled = !writing && month < today) {
                        Icon(Icons.Rounded.ChevronRight, "下个月")
                    }
                }
                KeepsakeTicket(
                    layer, palette.dark, "月度小票", ta?.receiptName().orEmpty(), paperMonth.toString(),
                    "本月净存", paper?.let { balance(it.net) } ?: "—",
                    listOf("存取记录" to savingsRows(paper), "互动记录" to interactionRows(paper),
                        ChatCostsTitle to chatCostRows(paper)),
                    note = paper?.note.orEmpty(), stamp = "月记",
                )
                if (readError) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("小票暂时无法读取。", Modifier.weight(1f), color = palette.contentSecondary, fontSize = 13.sp)
                        TextButton(onClick = { retry++ }) { Text("重试", color = palette.content) }
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(enabled = !writing && ready != null && ta != null, onClick = ::writeNote) {
                        Text(
                            when {
                                writing -> "TA 在写…"
                                paper?.note.isNullOrBlank() -> "请 TA 写寄语"
                                else -> "重写寄语"
                            },
                            color = if (ready != null && !writing) palette.content else palette.contentSecondary,
                        )
                    }
                    SaveTicket(layer, "Cleos-$paperMonth.png", ready != null && !writing) { message = it }
                }
                Text("请 TA 写寄语时会发送存取和互动统计。", color = palette.contentSecondary, fontSize = 12.sp)
                message?.let { Text(it, color = palette.content, fontSize = 13.sp) }
            }
        }
    }
}

@Composable
private fun ReceiptCompanionPicker(
    selected: CompanionEntity?,
    companions: List<CompanionEntity>,
    enabled: Boolean,
    onSelect: (Long) -> Unit,
) {
    val palette = LocalGlassPalette.current
    var expanded by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth()) {
        GlassButton(
            onClick = { expanded = true },
            backdrop = LocalWallpaperBackdrop.current,
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            enabled = enabled && companions.size > 1,
            style = palette.card,
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
        ) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                val name = selected?.receiptName()
                selected?.let { Avatar(it.avatar, avatarLetter(it.name, "TA"), 32.dp) }
                Text(
                    name ?: "TA",
                    Modifier.weight(1f).padding(start = 9.dp, end = 12.dp),
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 15.sp,
                    color = palette.content,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (companions.size > 1) {
                    Text("切换 TA", color = palette.contentSecondary, fontSize = 13.sp)
                    Icon(Icons.Rounded.KeyboardArrowDown, null, Modifier.size(20.dp), tint = palette.contentSecondary)
                }
            }
        }
        DropdownMenu(
            expanded = expanded && enabled && companions.size > 1,
            onDismissRequest = { expanded = false },
            modifier = Modifier.widthIn(min = 184.dp, max = 300.dp).heightIn(max = 340.dp),
        ) {
            companions.forEach { companion ->
                DropdownMenuItem(
                    text = { Text(companion.receiptName(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = { Avatar(companion.avatar, avatarLetter(companion.name, "TA"), 28.dp) },
                    trailingIcon = {
                        if (companion.id == selected?.id) Icon(Icons.Rounded.Check, "已选")
                    },
                    onClick = {
                        expanded = false
                        onSelect(companion.id)
                    },
                )
            }
        }
    }
}
