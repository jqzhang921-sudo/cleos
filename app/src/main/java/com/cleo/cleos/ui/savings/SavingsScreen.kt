package com.cleo.cleos.ui.savings

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.BoundsTransform
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.AccountBalance
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.data.SavingsRules
import com.cleo.cleos.data.db.SavingsAccountEntity
import com.cleo.cleos.data.db.SavingsEntryEntity
import com.cleo.cleos.data.db.SavingsSummary
import com.cleo.cleos.glass.GlassShape
import com.cleo.cleos.glass.GlassButton
import com.cleo.cleos.glass.GlassIconButton
import com.cleo.cleos.glass.GlassSurface
import com.cleo.cleos.glass.LocalGlassPalette
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.ui.common.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.UUID

private fun yuan(cents: Long) = "¥" + SavingsRules.format(cents)
private fun day(millis: Long) = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate().toString()

@Composable
internal fun SavingsHomeCard(owner: Long, onOpen: () -> Unit) {
    val c = appContainer()
    val p = LocalGlassPalette.current
    val accounts by remember(owner) { c.db.savings().observe(owner) }.collectAsStateWithLifecycle(emptyList())
    val active = accounts.firstOrNull { it.account.companionId == owner && it.account.closedAt == null }
    val title = if (accounts.any { it.account.companionId == owner && it.account.personal }) "卡包" else "共同存钱"
    GlassSurface(Modifier.fillMaxWidth().clickable(onClickLabel = "打开$title", onClick = onOpen),
        shape = GlassShape.Rounded(24.dp), contentPadding = PaddingValues(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Rounded.AccountBalance, null, tint = p.contentSecondary)
            Column(Modifier.weight(1f)) {
                Text(title, color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(active?.account?.title ?: "和 TA 定一个存钱目标", color = p.contentSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (active != null) Text(yuan(active.balanceCents), color = p.accentContent, fontSize = 14.sp)
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.contentSecondary)
        }
    }
}

private enum class SavingsAction { Create, Edit, Deposit, Withdraw, Archive, Correct, Ticket }

private sealed interface SavingsPage {
    data object Deck : SavingsPage
    data object Browse : SavingsPage
    data class Detail(val id: String) : SavingsPage
}

@OptIn(ExperimentalSharedTransitionApi::class)
private val WalletCardBounds = BoundsTransform { _, _ -> tween(340, easing = FastOutSlowInEasing) }

@OptIn(ExperimentalSharedTransitionApi::class)
private val WalletBrowseBounds = BoundsTransform { _, _ -> tween(520, easing = FastOutSlowInEasing) }

@Composable
@OptIn(ExperimentalSharedTransitionApi::class)
internal fun SavingsScreen(owner: Long, onBack: () -> Unit, onOpenReceipt: () -> Unit) {
    var selectedId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var detailId by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var browseOpen by rememberSaveable(owner) { mutableStateOf(false) }
    val c = appContainer()
    val motion = systemMotionEnabled()
    val p = LocalGlassPalette.current
    val cardOnly by c.settings.walletCardOnly.collectAsStateWithLifecycle(true)
    val allTas by c.companions.all.collectAsStateWithLifecycle(null)
    val ta = allTas?.firstOrNull { it.id == owner }
    val accounts by remember(owner) { c.db.savings().observe(owner) }.collectAsStateWithLifecycle(null)
    val forOwner = accounts.orEmpty().filter { it.account.companionId == owner }
    val activeCards = forOwner.filter { it.account.closedAt == null }
    val active = activeCards.firstOrNull { it.account.id == selectedId } ?: activeCards.firstOrNull()
    // Never move the selected card to the end: that makes all following cards
    // cross through it while interpolating between the pager and the deck.
    val focusIndex = activeCards.indexOf(active).coerceAtLeast(0)
    val deckLayers = remember(activeCards, focusIndex) {
        activeCards.mapIndexed { index, card ->
            card.account.id to deckLayer(index, focusIndex, activeCards.size)
        }.toMap()
    }
    LaunchedEffect(accounts != null, activeCards.size) {
        if (accounts != null && activeCards.size < 2) browseOpen = false
    }
    val page = detailId?.let { SavingsPage.Detail(it) } ?: if (browseOpen && activeCards.size > 1) {
        SavingsPage.Browse
    } else SavingsPage.Deck
    val archive = forOwner.filter { it.account.closedAt != null }
    val chosen = forOwner.firstOrNull { it.account.id == detailId }
    val accountId = chosen?.account?.id
    val entries by remember(accountId) { accountId?.let(c.db.savings()::observeEntries) ?: flowOf(emptyList()) }
        .collectAsStateWithLifecycle(emptyList())
    val shownEntries = entries.filter { it.accountId == accountId }
    var correctingId by rememberSaveable(owner) { mutableStateOf<Long?>(null) }
    val correcting = shownEntries.firstOrNull { it.id == correctingId && it.correctsId == null }
    var action by rememberSaveable(owner, ta?.createdAt) { mutableStateOf<SavingsAction?>(null) }
    var problem by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val deckScroll = rememberLazyListState()
    val detailScroll = rememberLazyListState()
    fun openDetail(id: String) {
        problem = null
        detailScroll.requestScrollToItem(0)
        detailId = id
    }
    fun closeBrowse() {
        browseOpen = false
        deckScroll.requestScrollToItem(0)
    }
    fun closeDetail() {
        if (chosen != null && chosen.account.closedAt == null) {
            selectedId = chosen.account.id
            deckScroll.requestScrollToItem(0)
        }
        detailId = null
        problem = null
    }
    BackHandler(chosen != null && action == null) { if (!busy) closeDetail() }
    BackHandler(page == SavingsPage.Browse) { closeBrowse() }
    val top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + TopBarHeight
    val bottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    fun submit(operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        problem = null
        scope.launch {
            try { operation(); action = null }
            catch (e: CancellationException) { throw e }
            catch (e: Exception) { problem = e.message ?: "没有保存成功，请重试。" }
            finally { busy = false }
        }
    }
    fun open(next: SavingsAction) {
        problem = null
        action = next
    }

    var pickerCard by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    var pickerIncarnation by rememberSaveable(owner) { mutableLongStateOf(0L) }
    var cropUri by rememberSaveable(owner) { mutableStateOf<String?>(null) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null && pickerCard != null && pickerCard == detailId) cropUri = uri.toString()
        else pickerCard = null
    }
    val croppingCard = chosen?.account?.takeIf { it.closedAt == null && it.id == pickerCard }
    if (cropUri != null && croppingCard != null) {
        WalletCoverCrop(Uri.parse(cropUri), saving = busy, error = problem, onDismiss = {
            cropUri = null
            pickerCard = null
            problem = null
        }) { bitmap, region ->
            val incarnation = pickerIncarnation
            submit {
                withContext(Dispatchers.IO + NonCancellable) {
                    val cover = cropWalletCover(bitmap, region)
                    val file = try { c.images.save(cover, prefix = SavingsRules.COVER_PREFIX) }
                        finally { cover.recycle() }
                    val previous = try { c.savings.setCover(owner, incarnation, croppingCard.id, file) }
                        catch (e: Exception) { c.images.delete(listOf(file)); throw e }
                    previous?.let { c.images.delete(listOf(it)) }
                }
                cropUri = null
                pickerCard = null
            }
        }
    }
    val tapBlankToReturn = if (chosen != null && !busy) Modifier.pointerInput(detailId, detailScroll) {
        detectTapGestures { tap ->
            val info = detailScroll.layoutInfo
            val withinItem = info.visibleItemsInfo.any { item ->
                val itemTop = item.offset - info.viewportStartOffset
                tap.y >= itemTop && tap.y < itemTop + item.size
            }
            if (!withinItem || tap.x < 18.dp.toPx() || tap.x > size.width - 18.dp.toPx()) closeDetail()
        }
    } else Modifier

    GlassPage(overlay = { backdrop ->
        val title = when {
            chosen?.account?.closedAt != null -> "账户档案"
            chosen != null -> "卡片详情"
            page == SavingsPage.Browse -> "浏览卡片"
            forOwner.any { it.account.personal } -> "卡包"
            else -> "共同存钱"
        }
        GlassTopBar(title, backdrop, subtitle = ta?.name,
            leading = {
                GlassIconButton(Icons.AutoMirrored.Rounded.ArrowBack, if (page == SavingsPage.Browse) "收起卡片" else "返回", {
                    if (chosen != null) {
                        if (!busy) closeDetail()
                    } else if (page == SavingsPage.Browse) closeBrowse() else onBack()
                }, backdrop)
            },
            trailing = {
                if (ta != null) {
                    val options = buildList {
                        if (chosen == null) {
                            active?.let { summary ->
                                add(SavingsOption("卡片详情", enabled = !busy) { openDetail(summary.account.id) })
                            }
                        } else {
                            val card = chosen.account
                            if (card.closedAt == null) {
                                add(SavingsOption("自定义卡片", enabled = !busy) {
                                    pickerCard = card.id
                                    pickerIncarnation = ta.createdAt
                                    problem = null
                                    coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                                })
                                add(SavingsOption("恢复默认卡面", enabled = !busy && card.coverImage != null) {
                                    submit {
                                        withContext(Dispatchers.IO + NonCancellable) {
                                            c.savings.setCover(owner, ta.createdAt, card.id, null)?.let { c.images.delete(listOf(it)) }
                                        }
                                    }
                                })
                                add(SavingsOption("编辑目标", enabled = !busy) { open(SavingsAction.Edit) })
                            }
                            add(SavingsOption(if (cardOnly) "显示余额与明细" else "隐藏余额与明细", enabled = !busy) {
                                submit { c.settings.toggleWalletCardOnly() }
                            })
                            if (card.closedAt == null) {
                                add(SavingsOption("归档账户", enabled = !busy, destructive = true) { open(SavingsAction.Archive) })
                            }
                        }
                    }
                    if (options.isNotEmpty()) key(page) { SavingsOptionsMenu(backdrop, motion, options) }
                }
            },
        )
    }) {
        AnimatedVisibility(
            visible = page == SavingsPage.Browse,
            modifier = Modifier.matchParentSize(),
            enter = if (motion) fadeIn(tween(320)) else EnterTransition.None,
            exit = if (motion) fadeOut(tween(270)) else ExitTransition.None,
        ) {
            GlassSurface(
                Modifier.fillMaxSize(),
                shape = GlassShape.Rounded(0.dp),
                style = p.card.copy(
                    blur = 24.dp, refraction = 0.dp, bevel = 0.dp, dispersion = 0f,
                    tint = p.card.tint.copy(alpha = .13f), highlight = 0f, rimWidth = 0.dp, shadowAlpha = 0f,
                ),
            ) {}
        }
        SharedTransitionLayout(Modifier.fillMaxSize()) {
            val pageTransition = updateTransition(page, label = "wallet card page")
            val browsingTransition = pageTransition.currentState == SavingsPage.Browse || page == SavingsPage.Browse
            pageTransition.AnimatedContent(modifier = Modifier.fillMaxSize(),
                transitionSpec = {
                    when {
                        !motion -> EnterTransition.None togetherWith ExitTransition.None
                        initialState == SavingsPage.Browse || targetState == SavingsPage.Browse ->
                            fadeIn(tween(290, delayMillis = 60)) togetherWith fadeOut(tween(210))
                        else -> fadeIn(tween(200, delayMillis = 80)) togetherWith fadeOut(tween(155))
                    }
                }) { visiblePage ->
                val pageId = (visiblePage as? SavingsPage.Detail)?.id
                val pageCard = forOwner.firstOrNull { it.account.id == pageId }
                val currentPage = visiblePage == page
                var lastEntries by remember(pageId) { mutableStateOf(emptyList<SavingsEntryEntity>()) }
                if (currentPage) SideEffect { lastEntries = shownEntries }
                val visibleEntries = if (currentPage) shownEntries else lastEntries
                val corrections = remember(visibleEntries) {
                    visibleEntries.filter { it.correctsId != null }.groupBy { it.correctsId }
                        .mapValues { (_, rows) -> rows.sumOf { it.amountCents } }
                }
                val sharedCard: @Composable (String) -> Modifier = { id ->
                    if (motion) Modifier.sharedElement(
                        sharedContentState = rememberSharedContentState(id),
                        animatedVisibilityScope = this@AnimatedContent,
                        zIndexInOverlay = if (browsingTransition) deckLayers[id] ?: 0f else 0f,
                        boundsTransform = if (browsingTransition) WalletBrowseBounds else WalletCardBounds,
                    ) else Modifier
                }
                if (visiblePage == SavingsPage.Browse) {
                    if (active != null) SavingsCardBrowser(
                        cards = activeCards,
                        selectedId = active.account.id,
                        motion = motion,
                        interactive = currentPage,
                        folding = motion && (pageTransition.currentState == SavingsPage.Deck || page == SavingsPage.Deck),
                        sharedCard = sharedCard,
                        onFocus = { selectedId = it },
                        onOpen = ::openDetail,
                        modifier = Modifier.fillMaxSize().padding(top = top, bottom = bottom),
                    )
                    return@AnimatedContent
                }
                LazyColumn(Modifier.fillMaxSize().then(if (currentPage && pageCard != null) tapBlankToReturn else Modifier).fadeUnderTopBar(top),
                    state = if (pageCard != null) detailScroll else deckScroll,
                    userScrollEnabled = currentPage,
                    contentPadding = PaddingValues(start = 18.dp, end = 18.dp, top = top + 14.dp, bottom = bottom + 24.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    if (allTas == null || accounts == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
                    else if (ta == null) item { Text("这位 TA 的资料已移除。", color = p.contentSecondary) }
                    else {
                        if (pageCard == null && active != null) item("cards") {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                SavingsCardStack(activeCards, focusIndex, sharedCard) { id ->
                                    if (currentPage) openDetail(id)
                                }
                                if (activeCards.size > 1) {
                                    TextButton(enabled = currentPage, onClick = { browseOpen = true }) {
                                        Text("展开卡片")
                                    }
                                }
                            }
                        }
                        if (pageCard == null) item("wallet-actions") {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                if (activeCards.isNotEmpty()) TextButton(onClick = { open(SavingsAction.Create) }) { Text("开共同卡") }
                                TextButton(onClick = onOpenReceipt) { Text("月度小票") }
                            }
                        }
                        if (pageCard == null && active == null) item("start") {
                            SavingsBalanceCard(null) { FilledTonalButton(onClick = { open(SavingsAction.Create) }) { Text("开立共同账户") } }
                        }
                        if (pageCard != null) {
                            item("detail-card") {
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                                    val animation = if (pageCard.account.closedAt == null) sharedCard(pageCard.account.id) else Modifier
                                    WalletMetalCard(pageCard, Modifier.widthIn(max = 340.dp).fillMaxWidth().then(animation), tilted = true)
                                }
                            }
                            if (action == null && problem != null) item("detail-error") {
                                Text(problem.orEmpty(), color = p.error)
                            }
                            if (!cardOnly) {
                                item("balance") {
                                    SavingsBalanceCard(pageCard) {
                                        if (pageCard.account.closedAt == null) {
                                            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                                val wallpaper = LocalWallpaperBackdrop.current
                                                GlassButton(onClick = { open(SavingsAction.Deposit) }, backdrop = wallpaper,
                                                    style = p.input, modifier = Modifier.weight(1f), enabled = currentPage && !busy) {
                                                    Text("记录存入")
                                                }
                                                GlassButton(onClick = { open(SavingsAction.Withdraw) }, backdrop = wallpaper,
                                                    style = p.input, modifier = Modifier.weight(1f),
                                                    enabled = currentPage && !busy && pageCard.balanceCents > 0) {
                                                    Text("记录取出")
                                                }
                                            }
                                        }
                                    }
                                }
                                if (!pageCard.account.personal && pageCard.account.targetCents != null) item("goal-ticket") {
                                    TextButton(enabled = currentPage && !busy, onClick = { open(SavingsAction.Ticket) }) {
                                        Text("查看攒钱纪念票")
                                    }
                                }
                                item("transactions") {
                                    Text("存取明细", color = p.content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                                }
                                if (visibleEntries.isEmpty()) item("empty") { Text("还没有存取记录。", color = p.contentSecondary) }
                                items(visibleEntries, key = { "entry-${it.id}" }) { entry ->
                                    SavingsEntryRow(entry, corrections[entry.id]) {
                                        if (pageCard.account.closedAt == null && entry.correctsId == null) {
                                            TextButton(enabled = currentPage && !busy, onClick = {
                                                correctingId = entry.id
                                                open(SavingsAction.Correct)
                                            }) { Text("更正") }
                                        }
                                    }
                                }
                            }
                        }
                        if (pageCard == null && archive.isNotEmpty()) {
                            item("archive") { Text("历史账户", color = p.content, fontSize = 17.sp, fontWeight = FontWeight.SemiBold) }
                            items(archive, key = { "closed-${it.account.id}" }) { summary ->
                                GlassSurface(Modifier.fillMaxWidth().clickable {
                                    if (currentPage) openDetail(summary.account.id)
                                }, contentPadding = PaddingValues(14.dp)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Column(Modifier.weight(1f)) {
                                            Text(summary.account.title, color = p.content)
                                            val kind = if (summary.account.personal) "TA 自己" else "共同"
                                            Text("$kind · 归档于 ${day(checkNotNull(summary.account.closedAt))}", color = p.contentSecondary, fontSize = 12.sp)
                                        }
                                        Text(yuan(summary.balanceCents), color = p.content)
                                        Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, tint = p.contentSecondary)
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    val incarnation = ta?.createdAt ?: return
    val account = chosen?.account
    val dismiss = { if (!busy) action = null }
    when (action) {
        SavingsAction.Ticket -> if (chosen != null && !chosen.account.personal && !cardOnly) {
            key(chosen.account.id) { GoalTicket(chosen, shownEntries, ta, dismiss) }
        }
        SavingsAction.Create, SavingsAction.Edit -> {
            val editing = action == SavingsAction.Edit
            if (!editing || account != null) SavingsGoalSheet(if (editing) account else null, busy, problem, dismiss) { id, title, amount, date ->
                submit { c.savings.save(owner, incarnation, id, editing, title, amount, date); selectedId = id }
            }
        }
        SavingsAction.Deposit, SavingsAction.Withdraw -> chosen?.let { current ->
            SavingsEntrySheet(action == SavingsAction.Deposit, current.balanceCents, busy, problem, dismiss) { operation, amount, note ->
                submit { c.savings.record(owner, incarnation, current.account.id, operation, amount, note) }
            }
        }
        SavingsAction.Archive -> if (account != null) SavingsActionSheet(
            title = if (account.personal) "归档 TA 的个人卡？" else "归档共同账户？",
            busy = busy, dismiss = dismiss, confirmText = "归档", form = false,
            onConfirm = { submit { c.savings.archive(owner, incarnation, account.id); closeDetail() } },
        ) {
            Text(if (account.personal) "归档后仍可查看原来的余额与明细，TA 也可以重新申请。"
                else "归档后可以查看原来的余额与明细，也可以开立一个新的共同账户。")
            problem?.let { Text(it, color = LocalGlassPalette.current.error) }
        }
        SavingsAction.Correct -> if (correcting != null && chosen != null) {
            val prior = correcting.amountCents + shownEntries.filter { it.correctsId == correcting.id }.sumOf { it.amountCents }
            key(correcting.id) {
                SavingsEntrySheet(correcting.amountCents > 0, chosen.balanceCents, busy, problem, dismiss, correction = prior) { operation, amount, note ->
                    submit { c.savings.correct(owner, incarnation, correcting.id, operation, amount, note) }
                }
            }
        }
        null -> Unit
    }
}

@Composable
private fun SavingsBalanceCard(summary: SavingsSummary?, buttons: @Composable ColumnScope.() -> Unit) {
    val p = LocalGlassPalette.current
    GlassSurface(Modifier.fillMaxWidth(), shape = GlassShape.Rounded(24.dp), contentPadding = PaddingValues(16.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (summary == null) {
                ExpandableHint("为一起想做的事定个目标，记录你实际存下的金额。", color = p.contentSecondary, fontSize = 14.sp)
            } else {
                Text(if (summary.account.closedAt == null) "已记录余额" else "归档时余额", color = p.contentSecondary, fontSize = 13.sp)
                Text(yuan(summary.balanceCents), color = p.content, fontSize = 30.sp, fontWeight = FontWeight.SemiBold)
                summary.account.targetCents?.let { goal ->
                    val progress = (summary.balanceCents.toDouble() / goal).coerceIn(0.0, 1.0).toFloat()
                    LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth(),
                        color = p.accentContent, trackColor = p.content.copy(alpha = .16f))
                    val percent = (summary.balanceCents * 100 / goal).coerceIn(0L, 100L)
                    Text("目标 ${yuan(goal)}  ·  $percent%", color = p.contentSecondary, fontSize = 13.sp)
                    if (summary.account.closedAt == null) {
                        val gap = goal - summary.balanceCents
                        Text(if (gap > 0) "还差 ${yuan(gap)}" else "已达到目标",
                            color = p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                }
                summary.account.targetDay?.let { due ->
                    val pending = summary.account.targetCents?.let { summary.balanceCents < it } ?: true
                    val suffix = if (summary.account.closedAt == null && pending) {
                        val days = due - LocalDate.now().toEpochDay()
                        when {
                            days > 0 -> "  ·  还有 $days 天"
                            days == 0L -> "  ·  就是今天"
                            else -> "  ·  已过 ${-days} 天"
                        }
                    } else ""
                    Text("目标日期  ${LocalDate.ofEpochDay(due)}$suffix", color = p.contentSecondary, fontSize = 13.sp)
                }
            }
            buttons()
        }
    }
}

@Composable
private fun SavingsEntryRow(entry: SavingsEntryEntity, correction: Long?, actions: @Composable () -> Unit) {
    val p = LocalGlassPalette.current
    val deposit = entry.amountCents > 0
    GlassSurface(Modifier.fillMaxWidth(), shape = GlassShape.Rounded(19.dp), contentPadding = PaddingValues(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(if (entry.correctsId != null) "更正差额" else if (deposit) "存入" else "取出", color = p.content, fontWeight = FontWeight.Medium)
                Text(day(entry.createdAt), color = p.contentSecondary, fontSize = 12.sp)
                if (entry.note.isNotBlank()) Text(entry.note, color = p.contentSecondary, fontSize = 13.sp)
                if (correction != null) Text("更正后 ${yuan(kotlin.math.abs(entry.amountCents + correction))}", color = p.contentSecondary, fontSize = 12.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(if (deposit) "+${yuan(entry.amountCents)}" else "−${yuan(-entry.amountCents)}",
                    color = if (deposit) p.accentContent else p.content, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                actions()
            }
        }
    }
}

@Composable
private fun SavingsGoalSheet(account: SavingsAccountEntity?, busy: Boolean, problem: String?, dismiss: () -> Unit,
    submit: (String, String, Long?, Long?) -> Unit) {
    val id = rememberSaveable(account?.id) { account?.id ?: UUID.randomUUID().toString() }
    var title by rememberSaveable(account?.id) { mutableStateOf(account?.title.orEmpty()) }
    var amount by rememberSaveable(account?.id) { mutableStateOf(account?.targetCents?.let(SavingsRules::format).orEmpty()) }
    var date by rememberSaveable(account?.id) { mutableStateOf(account?.targetDay?.let { LocalDate.ofEpochDay(it).toString() }.orEmpty()) }
    val target = SavingsRules.parseCents(amount)
    val end = runCatching { LocalDate.parse(date.trim()).toEpochDay() }.getOrNull()
    SavingsActionSheet(
        title = if (account == null) "开立共同账户" else "编辑目标",
        busy = busy, dismiss = dismiss, confirmText = "保存",
        canConfirm = title.isNotBlank() && (amount.isBlank() || target != null) && (date.isBlank() || end != null),
        onConfirm = { submit(id, title, target, end) },
    ) { field ->
        OutlinedTextField(title, { title = it.take(SavingsRules.MAX_TITLE) }, field, label = { Text("目标名称") },
            placeholder = { Text("比如，一起旅行") }, singleLine = true, enabled = !busy)
        OutlinedTextField(amount, { amount = it.take(14) }, field, label = { Text("目标金额（元，选填）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true,
            isError = amount.isNotBlank() && target == null, enabled = !busy)
        OutlinedTextField(date, { date = it.take(10) }, field, label = { Text("目标日期（选填）") },
            placeholder = { Text("YYYY-MM-DD") }, singleLine = true, isError = date.isNotBlank() && end == null, enabled = !busy)
        problem?.let { Text(it, color = LocalGlassPalette.current.error) }
    }
}

@Composable
private fun SavingsEntrySheet(deposit: Boolean, balance: Long, busy: Boolean, problem: String?, dismiss: () -> Unit,
    correction: Long? = null, submit: (String, Long, String) -> Unit) {
    val operation = rememberSaveable { UUID.randomUUID().toString() }
    var amount by rememberSaveable { mutableStateOf(correction?.let { SavingsRules.format(kotlin.math.abs(it)) }.orEmpty()) }
    var note by rememberSaveable { mutableStateOf("") }
    val cents = if (correction != null && amount.trim().matches(Regex("0+(?:[.．]0{1,2})?"))) 0L else SavingsRules.parseCents(amount)
    val delta = cents?.let { if (deposit) it else -it }
    val localError = when {
        amount.isNotBlank() && delta == null -> "输入大于 0 的金额，保留两位小数。"
        delta != null && delta != correction -> runCatching { SavingsRules.balanceAfter(balance, delta - (correction ?: 0L)) }.exceptionOrNull()?.message
        else -> null
    }
    SavingsActionSheet(
        title = if (correction != null) "更正这笔记录" else if (deposit) "记录存入" else "记录取出",
        busy = busy, dismiss = dismiss, confirmText = "确认记账",
        canConfirm = delta != null && delta != correction && localError == null,
        onConfirm = { delta?.let { submit(operation, it, note) } },
    ) { field ->
        Text("当前已记录 ${yuan(balance)}", color = LocalGlassPalette.current.contentSecondary)
        if (correction != null) Text("输入更正后的金额。填 0 可以冲销这笔记录。")
        OutlinedTextField(amount, { amount = it.take(14) }, field, label = { Text("金额（元）") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal), singleLine = true, isError = localError != null, enabled = !busy)
        OutlinedTextField(note, { note = it.take(SavingsRules.MAX_NOTE) }, field, label = { Text("备注（选填）") }, maxLines = 3, enabled = !busy)
        (problem ?: localError)?.let { Text(it, color = LocalGlassPalette.current.error) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SavingsActionSheet(
    title: String,
    busy: Boolean,
    dismiss: () -> Unit,
    confirmText: String,
    form: Boolean = true,
    canConfirm: Boolean = true,
    onConfirm: () -> Unit,
    content: @Composable (Modifier) -> Unit,
) {
    val palette = LocalGlassPalette.current
    val canDismiss by rememberUpdatedState(!busy)
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = !form,
        confirmValueChange = { it != SheetValue.Hidden || canDismiss })
    val scope = rememberCoroutineScope()
    val field = Modifier.fillMaxWidth().onFocusChanged {
        if (it.isFocused && sheet.hasExpandedState) scope.launch { sheet.expand() }
    }
    FrostedBottomSheet(
        onDismissRequest = dismiss,
        contentModifier = if (form) Modifier.fillMaxHeight(0.91f) else Modifier,
        sheetState = sheet,
    ) {
        Row(
            Modifier.fillMaxWidth().padding(start = 22.dp, end = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton(onClick = onConfirm, enabled = !busy && canConfirm) {
                Text(if (busy) "处理中…" else confirmText)
            }
            IconButton(onClick = dismiss, enabled = !busy) { Icon(Icons.Rounded.Close, "取消") }
        }
        HorizontalDivider(Modifier.padding(horizontal = 22.dp), color = palette.content.copy(alpha = .10f))
        Column(
            (if (form) Modifier.weight(1f).imePadding() else Modifier)
                .fillMaxWidth().verticalScroll(rememberScrollState()).padding(22.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) { content(field) }
    }
}
