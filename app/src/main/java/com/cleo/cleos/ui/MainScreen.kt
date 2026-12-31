package com.cleo.cleos.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.drawscope.translate
import kotlin.math.roundToInt
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.cleo.cleos.Opening
import com.cleo.cleos.glass.GlassTab
import com.cleo.cleos.glass.GlassTabBar
import com.cleo.cleos.glass.LocalWallpaperBackdrop
import com.cleo.cleos.glass.WallpaperOverscan
import com.cleo.cleos.glass.backdropSource
import com.cleo.cleos.glass.rememberBackdrop
import com.cleo.cleos.ui.chat.ChatTab
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.common.LocalTabBarScrollBehavior
import com.cleo.cleos.ui.common.TabBarScrollBehavior
import com.cleo.cleos.ui.records.RecordsTab
import com.cleo.cleos.ui.home.HomeTab
import com.cleo.cleos.ui.icons.LucideTabIcons
import com.cleo.cleos.ui.settings.SettingsPage
import com.cleo.cleos.ui.world.WorldTab

/**
 * Space reserved below each page for the floating bar, its touch area and its overhang.
 */
private val TabBarReserve = 88.dp
internal val MainTabBarSideInset = 18.dp
internal val MainTabs = listOf(
    GlassTab("聊天", LucideTabIcons.MessageCircle),
    GlassTab("记录", LucideTabIcons.Notebook),
    GlassTab("世界", LucideTabIcons.Globe),
    GlassTab("主页", LucideTabIcons.House),
)

/**
 * Whether the tab page reading it is the one on screen. The pages stay composed while another
 * shows (MainScreen), so what used to stop because leaving a tab threw its page away (the chat
 * counting as looked at, a voice message playing, "typing") has to stop on this instead.
 */
val LocalPageShown = compositionLocalOf { true }

@Composable
fun MainScreen(
    onOpenSettings: () -> Unit,
    onOpenSettingsPage: (SettingsPage) -> Unit,
    onOpenConversations: () -> Unit,
    onOpenFeed: () -> Unit,
    onOpenDiaryEntry: (id: Long, secret: Boolean, day: Long?) -> Unit,
    onOpenImage: (String) -> Unit,
    onOpenLetters: () -> Unit,
    onOpenMemory: () -> Unit,
    onOpenFavorites: () -> Unit,
    onOpenCreations: () -> Unit,
    onOpenSavings: (Long) -> Unit,
    onOpenWalletReceipt: () -> Unit,
) {
    var requested by rememberSaveable { mutableIntStateOf(0) }
    var tab by remember { mutableIntStateOf(requested) }
    // A notification about a conversation was tapped: the chat, which already shows it.
    val c = appContainer()
    val opening by c.opening.collectAsStateWithLifecycle()
    LaunchedEffect(opening) {
        if (opening is Opening.Chat) {
            requested = 0
            c.opening.value = null
        }
    }
    // Tab pages slide across rather than cutting. `from` is the page being left and
    // `slide` runs 0..1; while they differ both pages exist, and only then.
    var from by remember { mutableIntStateOf(tab) }
    // A new one for every switch, at 0 already in the frame the tab changes. One kept across
    // switches still stood at 1 from the last slide in that frame (it was set back to 0 by the
    // effect below, which only runs after it): for one frame the new page was drawn where it
    // ends up, over everything, and then went back to slide in. The flash, caught on the phone
    // in a screen recording slowed down ten times.
    val slide = remember(tab) { Animatable(0f) }
    // Keep visited tabs, but don't compose unseen pages during the first chat scroll.
    var alive by remember { mutableStateOf(setOf(tab)) }
    val focus = LocalFocusManager.current
    // Finish the visible slide, then take only the latest tap. Never reset a half-drawn slide.
    LaunchedEffect(requested, from) {
        if (from == tab) tab = requested
    }
    LaunchedEffect(tab) {
        val target = tab
        alive = alive + target
        // A page left no longer goes away, and a field focused on it would keep the keyboard up over the next.
        focus.clearFocus()
        if (from == target) return@LaunchedEffect
        // Two frames for the page coming in to build and draw itself off to the side, where
        // nobody sees it, before anything moves: its first composition and its glass are the
        // heavy part, and inside the slide they cost a frame the eye catches.
        withFrameNanos { }
        withFrameNanos { }
        slide.animateTo(1f, tween(300, easing = FastOutSlowInEasing))
        from = target
    }

    val holder = rememberSaveableStateHolder()
    val page = rememberBackdrop()
    val density = LocalDensity.current
    val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
    val keyboardOpen = WindowInsets.ime.getBottom(density) > 0
    val threshold = with(density) { 24.dp.toPx() }
    val tabScroll = remember(tab, keyboardOpen, threshold) { TabBarScrollBehavior(threshold) }
    val barHidden = keyboardOpen || (tab != 0 && tabScroll.hidden)
    val barSlide = animateFloatAsState(
        if (barHidden) 1f else 0f,
        tween(220, easing = FastOutSlowInEasing), label = "floatingTabBarSlide",
    )
    var barHeight by remember { mutableIntStateOf(0) }
    val barOffscreen by remember { derivedStateOf { barSlide.value >= .999f } }
    val shadowClearance = with(density) { 16.dp.toPx() }
    // Always reserve the same space: hiding the bar must not reflow content or move its scroll.
    val bottomInset = navBottom + TabBarReserve

    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .backdropSource(page, behind = LocalWallpaperBackdrop.current, overscan = WallpaperOverscan),
        ) {
            @Composable
            fun Page(index: Int, placed: Boolean, shift: (Int) -> Int) {
                Box(
                    // ⚠️ Slid as a picture: the page stays where it rests as far as layout
                    // knows, and only its drawing is shifted, from its own layer (the page
                    // drawn once and moved as it is). It used to be moved by placing it: a
                    // real layout position each frame, so every piece of glass on it re-read
                    // the wallpaper under its new spot, and every piece crossing the edge of
                    // the screen built its effect anew (LiquidGlass clamps what it samples to
                    // the part on screen), dozens a frame on two pages: the frames dropped
                    // and the flash. The one thing given up: for the 0.3 s of the slide, the
                    // wallpaper seen through a bubble moves along with it. The top bar looks
                    // through at the chat itself, which moves with it, so it stays right.
                    //
                    // Reading the animation in the draw and nowhere else keeps the page out
                    // of recomposition and layout: it is only drawn somewhere else.
                    // A page off screen is measured but not placed, so nothing of it is drawn.
                    Modifier
                        .fillMaxSize()
                        .layout { measurable, constraints ->
                            val p = measurable.measure(constraints)
                            layout(p.width, p.height) {
                                if (placed) p.place(0, 0)
                            }
                        }
                        .drawWithContent { translate(left = shift(size.width.roundToInt()).toFloat()) { this@drawWithContent.drawContent() } }
                        .graphicsLayer { clip = true },
                ) {
                    holder.SaveableStateProvider(index) {
                        when (index) {
                            0 -> ChatTab(bottomInset, onOpenSettings, onOpenSettingsPage, onOpenConversations, onOpenFeed, onOpenImage, onOpenSavings, onOpenCreations)
                            1 -> RecordsTab(bottomInset, onOpenDiaryEntry, onOpenWalletReceipt)
                            2 -> WorldTab(bottomInset)
                            else -> HomeTab(bottomInset, onOpenSettings, onOpenLetters, onOpenMemory, onOpenFavorites, onOpenSavings)
                        }
                    }
                }
            }

            // Only these two are ever on screen: tab 0 to tab 3 slides once, it does not flip
            // through 1 and 2 — they would show for a few frames, each paying to build itself,
            // for a glimpse nobody asked for.
            //
            // Each page under its own key, wherever it stands in the list: the page on screen
            // before a slide is the same page during it, and the one that slid in is the same
            // page after. Drawn from two places in the code instead (one for still, two for
            // sliding), every start and end of a slide threw the page on screen away and built
            // it again, and for a frame its glass had nothing under it: the black flash.
            val outgoing = from
            val incoming = tab
            val dir = if (incoming > outgoing) 1 else -1
            for (index in (alive + from + tab).sorted()) {
                key(index) {
                    CompositionLocalProvider(
                        LocalPageShown provides (index == tab),
                        LocalTabBarScrollBehavior provides tabScroll.takeIf { index == tab && tab != 0 && !keyboardOpen },
                    ) {
                        // Freeze both indices in the draw block. An old layer invalidated as
                        // the transition ends must never jump back to the centre for one frame.
                        Page(index, placed = index == incoming || index == outgoing) { width ->
                            val offset = (slide.value * width).roundToInt()
                            when {
                                index == incoming && incoming == outgoing -> 0
                                index == outgoing -> -offset * dir
                                else -> (width - offset) * dir
                            }
                        }
                    }
                }
            }
        }
        // Translate a retained layer, keeping the glass/lens out of per-frame remeasurement.
        // The measured wrapper includes the system navigation inset; its shadow also clears it.
        Box(
            Modifier.align(Alignment.BottomCenter)
                .onSizeChanged { barHeight = it.height }
                .graphicsLayer { translationY = barSlide.value * (barHeight + shadowClearance) }
                .then(if (barOffscreen) Modifier.clearAndSetSemantics { } else Modifier)
                .pointerInput(barHidden) {
                    if (barHidden) awaitPointerEventScope {
                        while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { it.consume() }
                    }
                },
        ) {
            GlassTabBar(
                tabs = MainTabs,
                selectedIndex = requested,
                onSelect = { requested = it },
                backdrop = page,
                modifier = Modifier
                    .navigationBarsPadding()
                    .offset(y = 4.dp)
                    .padding(horizontal = MainTabBarSideInset)
                    .fillMaxWidth(),
            )
        }
    }
}
