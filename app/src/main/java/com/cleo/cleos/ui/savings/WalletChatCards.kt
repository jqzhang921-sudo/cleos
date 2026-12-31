package com.cleo.cleos.ui.savings

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.data.WalletCard
import com.cleo.cleos.data.WalletCoins
import com.cleo.cleos.data.db.MessageEntity
import com.cleo.cleos.data.db.WalletGiftEntity
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.ui.chat.WalletMessageRow
import com.cleo.cleos.ui.common.FrostedBottomSheet
import com.cleo.cleos.ui.common.appContainer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

@Composable
internal fun WalletChatCard(row: MessageEntity, owner: Long, onOpenWallet: () -> Unit) {
    val card = remember(row.content) { WalletCard.decode(row.content) } ?: return
    val c = appContainer()
    when (card.kind) {
        "savings" -> SavingsChatCard(card, row, owner, onOpenWallet)
        WalletCard.PERSONAL -> PersonalCardApplication(card, row, owner, onOpenWallet)
        "gift" -> {
            val gift by remember(card.operation) { c.db.wallet().observeGift(card.operation) }.collectAsStateWithLifecycle(null)
            val current = gift?.takeIf { it.owner == owner && it.conversationId == row.conversationId } ?: return
            GiftChatCard(current)
        }
        "claim" -> GiftClaimNote()
    }
}

@Composable
private fun GiftClaimNote() {
    val palette = LocalGlassPalette.current
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        GlassSurface(
            shape = GlassShape.Capsule,
            style = palette.card.copy(refraction = 0.dp, dispersion = 0f),
            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Check, null, Modifier.size(13.dp), tint = palette.contentSecondary)
                Text("TA 领取了虚拟红包", color = palette.contentSecondary, fontSize = 12.sp)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun GiftChatCard(gift: WalletGiftEntity) {
    val c = appContainer()
    val palette = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    var reading by rememberSaveable(gift.id) { mutableStateOf(false) }
    var busy by remember(gift.id) { mutableStateOf(false) }
    var error by remember(gift.id) { mutableStateOf<String?>(null) }
    val canDismiss by rememberUpdatedState(!busy)
    val pending = gift.status == WalletCoins.PENDING
    val status = when (gift.status) {
        WalletCoins.PENDING -> "待领取"
        WalletCoins.CLAIMED -> "已领取"
        else -> if (gift.fromTa) "已退回" else "已撤回"
    }
    val greeting = "恭喜发财，大吉大利"
    val amount = "${gift.coins} 枚虚拟币"
    fun settle(claim: Boolean) {
        if (busy || !pending) return
        busy = true
        error = null
        scope.launch {
            try { c.wallet.settleGift(gift.conversationId, gift.owner, gift.id, claim) }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "红包状态已变化。" }
            finally { busy = false }
        }
    }
    val shape = GlassShape.Rounded(16.dp)
    WalletMessageRow(mine = !gift.fromTa) {
        GlassSurface(shape = shape, style = palette.card.copy(refraction = palette.card.refraction * .68f, dispersion = 0f)) {
            Row(
                Modifier.clip(shape.shape).clickable(role = Role.Button, onClickLabel = "查看红包详情") {
                    error = null
                    reading = true
                }.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                RedPacketIcon(width = 18.dp, height = 22.dp)
                Text("虚拟红包", Modifier.weight(1f, fill = false), color = palette.content,
                    fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(status, color = if (pending) palette.accentContent else palette.contentSecondary, fontSize = 11.sp)
                Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(14.dp), tint = palette.contentSecondary)
            }
        }
    }
    if (reading) {
        val sheetState = rememberModalBottomSheetState(
            skipPartiallyExpanded = true,
            confirmValueChange = { it != SheetValue.Hidden || canDismiss },
        )
        FrostedBottomSheet(onDismissRequest = { if (canDismiss) reading = false }, sheetState = sheetState) {
            Row(Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text("红包详情", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                IconButton(onClick = {
                    scope.launch {
                        sheetState.hide()
                        if (!sheetState.isVisible) reading = false
                    }
                }, enabled = !busy) { Icon(Icons.Rounded.Close, "关闭红包详情") }
            }
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState())
                    .padding(start = 22.dp, end = 22.dp, top = 6.dp, bottom = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                RedPacketIcon()
                Text(if (gift.fromTa) "TA 发给你的红包" else "你发给 TA 的红包", color = palette.content,
                    style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                Text(greeting, color = palette.contentSecondary, textAlign = TextAlign.Center)
                Spacer(Modifier.height(4.dp))
                Text(amount, color = palette.content, style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center)
                Text(status, color = if (pending) palette.accentContent else palette.contentSecondary)
                if (pending && !gift.fromTa) Text("可以对 TA 说「收下这个红包」", color = palette.contentSecondary,
                    textAlign = TextAlign.Center, fontSize = 13.sp)
                error?.let { Text(it, color = palette.error, textAlign = TextAlign.Center) }
                if (pending) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        TextButton(onClick = { settle(false) }, enabled = !busy) {
                            Text(if (gift.fromTa) "退回" else "撤回")
                        }
                        if (gift.fromTa) Button(onClick = { settle(true) }, enabled = !busy) { Text("领取") }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavingsChatCard(card: WalletCard, row: MessageEntity, owner: Long, onOpenWallet: () -> Unit) {
    val c = appContainer()
    val entry by remember(card.operation) { c.db.savings().observeEntry(card.operation) }.collectAsStateWithLifecycle(null)
    val summaries by remember(owner) { c.db.savings().observe(owner) }.collectAsStateWithLifecycle(emptyList())
    val active = summaries.filter { it.account.companionId == owner && it.account.closedAt == null && !it.account.personal }
    val confirmed = entry?.let { recorded -> summaries.any { it.account.companionId == owner && it.account.id == recorded.accountId } } == true
    val p = LocalGlassPalette.current
    var choosing by rememberSaveable(row.id) { mutableStateOf(false) }
    var selected by rememberSaveable(row.id) { mutableStateOf<String?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val amount = "¥" + SavingsRules.format(kotlin.math.abs(card.cents))
    val label = if (card.cents > 0) "记录存入" else "记录取出"
    val detail = if (card.target.isBlank()) label else "$label · ${card.target}"
    val pending = !confirmed && !card.cancelled
    val status = when {
        confirmed -> "已记账"
        card.cancelled -> "已取消"
        else -> "待确认"
    }
    fun submit(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try { operation(); choosing = false }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { error = e.message ?: "这笔记录没有保存。" }
            finally { busy = false }
        }
    }
    WalletMessageTile(
        mine = true, headline = amount, detail = detail, kind = "共同存钱", status = status,
        pending = pending, onOpen = {
            error = null
            selected = active.singleOrNull { it.account.title == card.target }?.account?.id
                ?: active.singleOrNull()?.account?.id
            choosing = true
        },
    ) {
        Box(Modifier.size(38.dp), contentAlignment = Alignment.Center) {
            Canvas(Modifier.matchParentSize()) {
                val stroke = 1.35.dp.toPx()
                drawCircle(p.accentContent, radius = size.minDimension / 2f - stroke / 2f, style = Stroke(stroke))
            }
            Icon(Icons.Rounded.SwapHoriz, null, tint = p.accentContent, modifier = Modifier.size(25.dp))
        }
    }
    if (choosing) AlertDialog(
        onDismissRequest = { if (!busy) choosing = false },
        title = { Text("$label $amount") },
        text = {
            Column(Modifier.heightIn(max = 300.dp).verticalScroll(rememberScrollState())) {
                if (card.target.isNotBlank()) Text(card.target)
                if (pending) {
                    if (active.isEmpty()) Text("先开立一个共同账户。")
                    active.forEach { summary ->
                        Row(Modifier.fillMaxWidth().clickable(enabled = !busy) { selected = summary.account.id }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected == summary.account.id, onClick = { selected = summary.account.id }, enabled = !busy)
                            Text(summary.account.title, Modifier.weight(1f))
                            Text("¥" + SavingsRules.format(summary.balanceCents), color = p.contentSecondary)
                        }
                    }
                    TextButton(onClick = { submit { c.wallet.cancelSavings(row.id, row.conversationId, owner) } }, enabled = !busy) {
                        Text("取消这笔记账")
                    }
                } else Text(status)
                error?.let { Text(it, color = p.error) }
            }
        },
        confirmButton = {
            if (!pending) TextButton(onClick = { choosing = false }, enabled = !busy) { Text("完成") }
            else if (active.isEmpty()) TextButton(onClick = { choosing = false; onOpenWallet() }, enabled = !busy) { Text("打开共同存钱") }
            else TextButton(enabled = !busy && active.any { it.account.id == selected }, onClick = {
                selected?.let { account -> submit { c.wallet.confirmSavings(row.id, row.conversationId, owner, account) } }
            }) { Text("确认记账") }
        },
        dismissButton = { if (pending) TextButton(onClick = { choosing = false }, enabled = !busy) { Text("返回") } },
    )
}

@Composable
private fun WalletMessageTile(
    mine: Boolean,
    headline: String,
    detail: String,
    kind: String,
    status: String,
    pending: Boolean,
    onOpen: () -> Unit,
    icon: @Composable () -> Unit,
) {
    val palette = LocalGlassPalette.current
    val shape = GlassShape.Rounded(18.dp)
    WalletMessageRow(mine) {
        GlassSurface(
            Modifier.fillMaxWidth(),
            style = palette.card.copy(refraction = palette.card.refraction * .68f, dispersion = 0f),
            shape = shape,
        ) {
            Column(Modifier.fillMaxWidth().clip(shape.shape)
                .clickable(role = Role.Button, onClickLabel = "查看$kind", onClick = onOpen)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Box(Modifier.width(40.dp), contentAlignment = Alignment.Center) { icon() }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(headline, color = palette.content, fontWeight = FontWeight.SemiBold,
                            fontSize = 21.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Text(detail, color = palette.contentSecondary, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                HorizontalDivider(Modifier.padding(horizontal = 12.dp), color = palette.content.copy(alpha = .11f))
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(kind, modifier = Modifier.weight(1f), color = palette.contentSecondary, fontSize = 11.sp)
                    Text(status, color = if (pending) palette.accentContent else palette.contentSecondary, fontSize = 11.sp)
                }
            }
        }
    }
}

@Composable
private fun RedPacketIcon(width: Dp = 34.dp, height: Dp = 40.dp) {
    Canvas(Modifier.size(width = width, height = height).clip(RoundedCornerShape(width * .18f))) {
        val width = size.width
        val height = size.height
        drawRect(Brush.verticalGradient(listOf(Color(0xFFE35143), Color(0xFFB62929))))
        val flap = Path().apply {
            moveTo(0f, 0f)
            lineTo(width, 0f)
            lineTo(width, height * .31f)
            quadraticTo(width / 2f, height * .68f, 0f, height * .31f)
            close()
        }
        drawPath(flap, Brush.verticalGradient(listOf(Color(0xFFFF7361), Color(0xFFE34C3B)), endY = height * .55f))
        val seal = Offset(width / 2f, height * .43f)
        drawCircle(Color(0xFFFFD893), radius = width * .174f, center = seal)
        drawCircle(Color(0xFFC98548), radius = width * .068f, center = seal, style = Stroke(width * .024f))
    }
}

@Composable
private fun PersonalCardApplication(card: WalletCard, row: MessageEntity, owner: Long, onOpenWallet: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val scope = rememberCoroutineScope()
    var busy by remember(row.id) { mutableStateOf(false) }
    var error by remember(row.id) { mutableStateOf<String?>(null) }
    fun decide(approve: Boolean) {
        if (busy) return
        busy = true
        error = null
        scope.launch {
            try {
                c.wallet.decidePersonalCard(row.id, row.conversationId, owner, approve)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.message ?: "开卡申请没有保存，请重试。"
            } finally {
                busy = false
            }
        }
    }
    WalletNote("TA 的个人卡申请", card.target) {
        when (row.note) {
            WalletCard.PERSONAL_APPROVED -> {
                Text("已同意 · 个人卡已开立", color = p.contentSecondary)
                TextButton(onClick = onOpenWallet) { Text("打开卡包") }
            }
            WalletCard.PERSONAL_DECLINED -> Text("已婉拒", color = p.contentSecondary)
            WalletCard.PERSONAL_PENDING -> {
                Text("同意后会在卡包里为 TA 开一张虚拟个人卡。", color = p.contentSecondary, fontSize = 13.sp)
                Row {
                    TextButton(onClick = { decide(true) }, enabled = !busy) { Text("同意开卡") }
                    TextButton(onClick = { decide(false) }, enabled = !busy) { Text("婉拒") }
                }
            }
        }
        error?.let { Text(it, color = p.error) }
    }
}

@Composable
private fun WalletNote(title: String, subtitle: String?, content: @Composable ColumnScope.() -> Unit) {
    val p = LocalGlassPalette.current
    GlassSurface(Modifier.widthIn(max = 320.dp).fillMaxWidth(), shape = GlassShape.Rounded(22.dp), contentPadding = PaddingValues(14.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, color = p.content, fontWeight = FontWeight.SemiBold)
            subtitle?.let { Text(it, color = p.accentContent, fontSize = 18.sp) }
            content()
        }
    }
}

@Composable
internal fun WalletGiftDialog(conversation: Long, owner: Long, onDismiss: () -> Unit, onSent: () -> Unit) {
    val c = appContainer()
    val scope = rememberCoroutineScope()
    val gifts by remember(owner) { c.db.wallet().observeGifts(owner) }.collectAsStateWithLifecycle(emptyList())
    val balance = WalletCoins.balance(gifts.filter { it.owner == owner }, false)
    val operation = rememberSaveable(conversation) { UUID.randomUUID().toString() }
    var amount by rememberSaveable(conversation) { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    val coins = amount.toIntOrNull()
    AlertDialog(onDismissRequest = { if (!busy) onDismiss() }, title = { Text("发虚拟红包") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("可用 $balance 枚虚拟币。每组关系初始各有 ${WalletCoins.START} 枚。")
                OutlinedTextField(amount, { amount = it.take(3).filter { char -> char in '0'..'9' } }, label = { Text("虚拟币数量") },
                    singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), enabled = !busy)
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(enabled = !busy && coins != null && coins in 1..balance, onClick = {
                val count = coins ?: return@TextButton
                busy = true
                scope.launch {
                    try { c.chat.sendGift(conversation, owner, operation, count); onSent() }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { error = e.message ?: "红包没发出去。" }
                    finally { busy = false }
                }
            }) { Text("发红包") }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !busy) { Text("取消") } },
    )
}
