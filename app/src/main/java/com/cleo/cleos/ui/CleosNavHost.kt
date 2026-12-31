package com.cleo.cleos.ui

import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavDestination.Companion.hasRoute
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.toRoute
import com.cleo.cleos.Opening
import com.cleo.cleos.ai.CallPhase
import com.cleo.cleos.ui.call.CallScreen
import com.cleo.cleos.ui.call.GroupCallOngoing
import com.cleo.cleos.ui.call.PrivateCallOngoing
import com.cleo.cleos.ui.chat.ConversationsScreen
import com.cleo.cleos.ui.common.appContainer
import com.cleo.cleos.ui.chat.SearchScreen
import com.cleo.cleos.ui.diary.DiaryEditorScreen
import com.cleo.cleos.ui.diary.ImageViewerScreen
import com.cleo.cleos.ui.lab.GlassLabScreen
import com.cleo.cleos.ui.letters.LetterScreen
import com.cleo.cleos.ui.letters.LettersScreen
import com.cleo.cleos.ui.memory.MemoryEditScreen
import com.cleo.cleos.ui.memory.MemoryScreen
import com.cleo.cleos.ui.settings.LoreEditScreen
import com.cleo.cleos.ui.settings.LoreScreen
import com.cleo.cleos.ui.settings.McpEditScreen
import com.cleo.cleos.ui.settings.PersonaScreen
import com.cleo.cleos.ui.settings.SettingsPage
import com.cleo.cleos.ui.settings.SettingsScreen
import kotlinx.serialization.Serializable

@Serializable
object MainRoute

@Serializable
data class FocusRoute(val taskId: Long? = null)

@Serializable
object FeedRoute

/** [page]: a SettingsPage's name to open straight on, null for the list of them. */
@Serializable
data class SettingsRoute(val page: String? = null)

@Serializable
object LabRoute

@Serializable
object BubbleLabRoute

@Serializable
object ConversationsRoute

@Serializable
data class GroupRoute(val id: Long)

/** Finding what was said with the current TA. */
@Serializable
object SearchRoute

@Serializable
object ResultChatRoute

/** id 0 means a new entry; [secret] says whether a new one starts locked. */
@Serializable
data class DiaryRoute(val id: Long, val secret: Boolean = false, val initialDay: Long? = null)

@Serializable
data class ImageRoute(val file: String)

@Serializable
object LettersRoute

/** id 0 means a new letter to the current TA. */
@Serializable
data class LetterRoute(val id: Long)

@Serializable
object MemoryRoute

@Serializable
object MemoryChangesRoute

@Serializable
object FavoritesRoute

@Serializable
object SavedCreationsRoute

@Serializable
data class SavingsRoute(val owner: Long)

@Serializable
data class WalletReceiptRoute(val owner: Long? = null)

@Serializable
data class FavoriteRoute(val id: Long)

/** id 0 means a new memory, written by the person, for the current TA. */
@Serializable
data class MemoryEditRoute(val id: Long)

/** An MCP service to edit; an empty id adds one. */
@Serializable
data class McpEditRoute(val id: String)

/** A TA's persona, written on a page of its own. */
@Serializable
data class PersonaRoute(val companionId: Long)

/** A TA's 设定 (world book entries), reached from the settings' list of groups. */
@Serializable
object LoreRoute

/** One 设定 entry; id 0 means a new one, for the current TA. */
@Serializable
data class LoreEditRoute(val id: Long)

/** A call with a TA: up for as long as one is on, over whatever else was open. */
@Serializable
object CallRoute

/**
 * Screens cross-fade rather than slide. Glass samples what is behind it at the position
 * it was last laid out at; a screen sliding in via a transform moves without being laid
 * out again, so its glass would show the wallpaper from where the screen started.
 */
@Composable
fun CleosNavHost() {
    val nav = rememberNavController()
    // A tapped notification: back to the main screen, whose chat tab shows the conversation
    // (MainScreen takes it from there), or on to the letter.
    val c = appContainer()
    val call by c.calls.state.collectAsStateWithLifecycle()
    val groupCall by c.groupCalls.state.collectAsStateWithLifecycle()
    val minimizedSession by c.minimizedGroupCall.collectAsStateWithLifecycle()
    val groupMinimized = groupCall != null && minimizedSession == groupCall?.session
    val opening by c.opening.collectAsStateWithLifecycle()
    LaunchedEffect(opening) {
        when (val o = opening) {
            is Opening.Chat -> {
                c.minimizeGroupCall()
                nav.popBackStack(MainRoute, inclusive = false)
            }
            is Opening.Diary -> {
                c.minimizeGroupCall()
                nav.navigate(DiaryRoute(o.id))
                c.opening.value = null
            }
            is Opening.Focus -> {
                nav.navigate(FocusRoute(o.taskId)) { launchSingleTop = true }
                c.opening.value = null
            }
            is Opening.Letter -> {
                c.minimizeGroupCall()
                nav.popBackStack(MainRoute, inclusive = false)
                nav.navigate(LetterRoute(o.id))
                c.opening.value = null
            }
            null -> Unit
        }
    }
    // A user hang-up leaves immediately; the application-owned job still finishes saving and
    // releasing audio. Unexpected endings keep their existing short error/status display.
    val calling = if (groupCall != null) !groupMinimized && groupCall?.hangUpRequested != true else call?.minimized == false
    val entry by nav.currentBackStackEntryAsState()
    LaunchedEffect(calling, entry) {
        val here = nav.currentBackStackEntry ?: return@LaunchedEffect
        val onCall = here.destination.hasRoute<CallRoute>()
        if (calling && !onCall) {
            if (groupCall != null) c.toolDiagnostics.record("event=group_call_ui route=group_call result=opening_page")
            nav.navigate(CallRoute) { launchSingleTop = true }
        } else if (!calling && onCall) {
            if (groupCall != null) c.toolDiagnostics.record("event=group_call_ui route=group_call result=leaving_page")
            nav.popBackStack()
        }
    }
    val showOngoing = groupMinimized && groupCall?.phase?.let { it != CallPhase.Ended } == true
    Box(Modifier.fillMaxSize()) {
    NavHost(
        modifier = Modifier.fillMaxSize(),
        navController = nav,
        startDestination = MainRoute,
        enterTransition = { fadeIn(tween(220)) },
        exitTransition = { fadeOut(tween(180)) },
        popEnterTransition = { fadeIn(tween(220)) },
        popExitTransition = { fadeOut(tween(180)) },
    ) {
        composable<FocusRoute> { entry ->
            com.cleo.cleos.ui.focus.FocusScreen(entry.toRoute<FocusRoute>().taskId, onBack = nav::back)
        }
        composable<MainRoute> {
            // A cold focus notification needs the main entry for Back, but not its expensive
            // first composition and four-tab prewarm during the opening cross-fade.
            // Existing main screens stay alive normally; returning here enables it immediately.
            var deferMain by remember { mutableStateOf(opening is Opening.Focus) }
            LaunchedEffect(opening, entry) {
                if (nav.currentBackStackEntry?.destination?.hasRoute<MainRoute>() == true &&
                    c.opening.value !is Opening.Focus) deferMain = false
            }
            if (!deferMain) {
            MainScreen(
                onOpenSettings = { nav.go(SettingsRoute()) },
                onOpenSettingsPage = { nav.go(SettingsRoute(it.name)) },
                onOpenConversations = { nav.go(ConversationsRoute) },
                onOpenFeed = { nav.go(FeedRoute) },
                onOpenDiaryEntry = { id, secret, day -> nav.go(DiaryRoute(id, secret, day)) },
                onOpenImage = { nav.go(ImageRoute(it)) },
                onOpenLetters = { nav.go(LettersRoute) },
                onOpenMemory = { nav.go(MemoryRoute) },
                onOpenFavorites = { nav.go(FavoritesRoute) },
                onOpenCreations = { nav.go(SavedCreationsRoute) },
                onOpenSavings = { nav.go(SavingsRoute(it)) },
                onOpenWalletReceipt = { nav.go(WalletReceiptRoute()) },
            )
            }
        }
        composable<FeedRoute> { com.cleo.cleos.ui.feed.FeedScreen(onBack = nav::back, onOpenImage = { nav.go(ImageRoute(it)) }) }
        composable<LettersRoute> { LettersScreen(onBack = nav::back, onOpen = { nav.go(LetterRoute(it)) }) }
        composable<LetterRoute> { entry -> LetterScreen(entry.toRoute<LetterRoute>().id, onBack = nav::back) }
        composable<SavedCreationsRoute> {
            com.cleo.cleos.ui.favorites.FavoritesScreen(onBack = nav::back, onOpen = { nav.go(FavoriteRoute(it)) }, worksOnly = true)
        }
        composable<FavoritesRoute> {
            com.cleo.cleos.ui.favorites.FavoritesScreen(onBack = nav::back, onOpen = { nav.go(FavoriteRoute(it)) })
        }
        composable<SavingsRoute> { entry ->
            val owner = entry.toRoute<SavingsRoute>().owner
            com.cleo.cleos.ui.savings.SavingsScreen(owner, onBack = nav::back,
                onOpenReceipt = { nav.go(WalletReceiptRoute(owner)) })
        }
        composable<WalletReceiptRoute> { entry ->
            com.cleo.cleos.ui.savings.WalletReceiptScreen(entry.toRoute<WalletReceiptRoute>().owner, nav::back)
        }
        composable<FavoriteRoute> { entry ->
            com.cleo.cleos.ui.favorites.FavoriteScreen(entry.toRoute<FavoriteRoute>().id, onBack = nav::back,
                onFound = { nav.go(ResultChatRoute) }, onImage = { nav.go(ImageRoute(it)) })
        }
        composable<MemoryRoute> { MemoryScreen(onBack = nav::back, onOpen = { nav.go(MemoryEditRoute(it)) }, onSearch = { nav.go(SearchRoute) }, onChanges = { nav.go(MemoryChangesRoute) }) }
        composable<MemoryChangesRoute> { com.cleo.cleos.ui.memory.MemoryChangesScreen(nav::back) { nav.go(MemoryEditRoute(it)) } }
        composable<MemoryEditRoute> { entry -> MemoryEditScreen(entry.toRoute<MemoryEditRoute>().id, onBack = nav::back,
            onFound = { nav.popBackStack(MainRoute, inclusive = false) }) }
        composable<SettingsRoute> { entry ->
            SettingsScreen(
                start = SettingsPage.of(entry.toRoute<SettingsRoute>().page),
                onBack = nav::back,
                onOpenLab = { nav.go(LabRoute) },
                onOpenBubbleLab = { nav.go(BubbleLabRoute) },
                onOpenMcp = { nav.go(McpEditRoute(it)) },
                onOpenPersona = { nav.go(PersonaRoute(it)) },
                onOpenLore = { nav.go(LoreRoute) },
            )
        }
        composable<PersonaRoute> { entry -> PersonaScreen(entry.toRoute<PersonaRoute>().companionId, onBack = nav::back) }
        composable<LoreRoute> { LoreScreen(onBack = nav::back, onOpen = { nav.go(LoreEditRoute(it)) }) }
        composable<LoreEditRoute> { entry -> LoreEditScreen(entry.toRoute<LoreEditRoute>().id, onBack = nav::back) }
        composable<LabRoute> { GlassLabScreen(onBack = nav::back) }
        composable<BubbleLabRoute> { com.cleo.cleos.ui.settings.BubbleLabScreen(onBack = nav::back) }
        composable<McpEditRoute> { entry -> McpEditScreen(entry.toRoute<McpEditRoute>().id, onBack = nav::back) }
        composable<ConversationsRoute> { ConversationsScreen(onBack = nav::back, onSearch = { nav.go(SearchRoute) }, onGroup = { nav.go(GroupRoute(it)) }) }
        composable<GroupRoute> { entry -> com.cleo.cleos.ui.chat.GroupChatScreen(entry.toRoute<GroupRoute>().id, nav::back, onOpenImage = { nav.go(ImageRoute(it)) }) }
        // A result opens in the chat: back past the conversation list too.
        composable<SearchRoute> { SearchScreen(onBack = nav::back, onFound = { nav.go(ResultChatRoute) }) }
        // Keep the originating search or favorite on the back stack. Notifications still go to Main.
        composable<ResultChatRoute> {
            com.cleo.cleos.ui.chat.ChatTab(
                bottomInset = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + 8.dp,
                onOpenSettings = { nav.go(SettingsRoute()) },
                onOpenSettingsPage = { nav.go(SettingsRoute(it.name)) },
                onOpenConversations = { nav.go(ConversationsRoute) },
                onOpenFeed = { nav.go(FeedRoute) },
                onOpenImage = { nav.go(ImageRoute(it)) },
                onOpenCreations = { nav.go(SavedCreationsRoute) },
                onOpenSavings = { nav.go(SavingsRoute(it)) },
                onReturnToResults = nav::back,
            )
        }
        composable<DiaryRoute> { entry ->
            val route = entry.toRoute<DiaryRoute>()
            DiaryEditorScreen(
                initialDay = route.initialDay,
                id = route.id,
                startSecret = route.secret,
                onBack = nav::back,
                onOpenImage = { nav.go(ImageRoute(it)) },
            )
        }
        composable<ImageRoute> { entry -> ImageViewerScreen(entry.toRoute<ImageRoute>().file, onBack = nav::back) }
        composable<CallRoute> { CallScreen(onMinimize = c::minimizePrivateCall, onMinimizeGroup = c::minimizeGroupCall) }
    }
    if (showOngoing) GroupCallOngoing(requireNotNull(groupCall), c::showCall)
    call?.takeIf { it.minimized && it.phase != CallPhase.Ended }?.let { PrivateCallOngoing(it, c::showCall) }
    com.cleo.cleos.ui.call.IncomingCallPrompt()
    }
}

/**
 * Pops only while the current screen is fully shown. A second tap on "back" during the
 * fade-out would otherwise pop the screen underneath too, down to an empty host.
 */
private fun NavHostController.back() {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) popBackStack()
}

/**
 * Same guard going forward: a quick double tap (or a key repeating on a focused button)
 * would otherwise stack the same screen two or three times, and "back" would then seem
 * not to work.
 */
private fun NavHostController.go(route: Any) {
    if (currentBackStackEntry?.lifecycle?.currentState == Lifecycle.State.RESUMED) navigate(route)
}
