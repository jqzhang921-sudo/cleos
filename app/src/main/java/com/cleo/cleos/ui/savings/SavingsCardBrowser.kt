package com.cleo.cleos.ui.savings

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.PageSize
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.cleo.cleos.data.db.SavingsSummary
import kotlinx.coroutines.flow.filterNotNull
import kotlin.math.abs

@Composable
internal fun SavingsCardBrowser(
    cards: List<SavingsSummary>,
    selectedId: String,
    motion: Boolean,
    interactive: Boolean,
    folding: Boolean,
    sharedCard: @Composable (String) -> Modifier,
    onFocus: (String) -> Unit,
    onOpen: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val pager = rememberPagerState(initialPage = cards.indexOfFirst { it.account.id == selectedId }.coerceAtLeast(0)) {
        cards.size
    }
    val focusCard by rememberUpdatedState(onFocus)
    LaunchedEffect(pager, cards, interactive) {
        if (interactive) {
            snapshotFlow { cards.getOrNull(pager.settledPage)?.account?.id }.filterNotNull().collect { focusCard(it) }
        }
    }
    BoxWithConstraints(modifier.fillMaxSize()) {
        val cardWidth = minOf(maxWidth * .86f, 306.dp, maxHeight * CardRatio * .74f)
        val pageHeight = cardWidth / CardRatio + 12.dp
        val inset = ((maxHeight - pageHeight) / 2).coerceAtLeast(0.dp)
        VerticalPager(
            state = pager,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(vertical = inset),
            pageSize = PageSize.Fixed(pageHeight),
            // Keep offscreen endpoints for the deck while it moves. Bound extra photo decodes
            // for very large wallets and return to normal lazy paging once settled.
            beyondViewportPageCount = if (folding) cards.lastIndex.coerceIn(0, 8) else 1,
            userScrollEnabled = interactive,
            flingBehavior = PagerDefaults.flingBehavior(
                state = pager,
                pagerSnapDistance = PagerSnapDistance.atMost(1),
                snapAnimationSpec = if (motion) tween(560, easing = FastOutSlowInEasing) else snap(),
            ),
            key = { cards[it].account.id },
        ) { page ->
            val card = cards[page]
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                WalletMetalCard(
                    card = card,
                    modifier = Modifier.width(cardWidth).graphicsLayer {
                        // Keep the shadow inside the same compositing layer even as card opacity changes.
                        compositingStrategy = CompositingStrategy.Offscreen
                        outsets = LayerOutsets(14.dp)
                        if (motion) {
                            val offset = (page - pager.currentPage - pager.currentPageOffsetFraction).coerceIn(-2f, 2f)
                            val distance = abs(offset)
                            scaleX = 1f - distance * .10f
                            scaleY = scaleX
                            alpha = 1f - distance * .14f
                            rotationX = offset * -5f
                            cameraDistance = 28.dp.toPx()
                        }
                    }.then(sharedCard(card.account.id)),
                    onClick = if (interactive) ({ onOpen(card.account.id) }) else null,
                    clickLabel = "查看卡片详情",
                    useSoftShadow = true,
                )
            }
        }
    }
}
