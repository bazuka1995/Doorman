@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package dev.doorman.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import dev.doorman.DoorState
import dev.doorman.Problem
import dev.doorman.data.Makers
import dev.doorman.rules.Now
import dev.doorman.rules.tick
import dev.doorman.title
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

enum class Tab(val label: String, val icon: ImageVector) {
    Door("Door", Icons.Rounded.MeetingRoom), Hotspot("Hotspot", Icons.Rounded.WifiTethering), Settings("Settings", Icons.Rounded.Settings)
}

/** Opened instead of a device. */
private const val HISTORY = "history"

/** How much of the bottom of a page lies behind the glass bar, so that its end can be scrolled out from under it. */
val LocalRoom = compositionLocalOf { 0.dp }

/** What the pages lie on, as the glass has to see that too. */
private val LocalPaper = compositionLocalOf { Color.Unspecified }

/** Folded: three pages to swipe between. Unfolded: the door stays left, and the rest opens on the right, split on the fold. */
@Composable
fun Frame(state: DoorState, now: Now, makers: Makers, act: Act, around: Around, drafts: Drafts = remember { Drafts() }, startTab: Tab = Tab.Door, startDevice: String? = null) {
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var open by rememberSaveable { mutableStateOf(startDevice) }
    // A device that was opened from the history goes back to it.
    var fromHistory by rememberSaveable { mutableStateOf(false) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    // Times go on between two events of the hotspot.
    val shown = remember(state, now) { if (state.on) state.copy(book = state.book.tick(now)) else state }
    val device = open?.let { shown.book.devices[it] }
    val covering = device != null || open == HISTORY
    fun back() { open = if (fromHistory && open != HISTORY) HISTORY else null; fromHistory = false }
    val places = rememberSaveableStateHolder()

    val home = @Composable { m: Modifier -> HomeScreen(shown, now, makers, act, around, { open = it; fromHistory = false }, { sharing = true }, { open = HISTORY; fromHistory = false }, m) }
    // Unfolded, the door is always beside it and says what's wrong.
    val other = @Composable { t: Tab, alone: Boolean ->
        val alerts = @Composable { if (alone) Alerts(shown, act, around) }
        if (t == Tab.Settings) SettingsScreen(shown, act, around, titled = alone, alerts = alerts) else HotspotScreen(shown, act, around, drafts, { sharing = true }, titled = alone, alerts = alerts)
    }
    val detail = @Composable { alone: Boolean ->
        val alerts = @Composable { if (alone) Alerts(shown, act, around) }
        if (open == HISTORY) places.SaveableStateProvider(HISTORY) { HistoryScreen(shown, now, makers, act, ::back, { open = it; fromHistory = true }, alerts) }
        else device?.let { d -> places.SaveableStateProvider("device ${d.mac}") { DeviceScreen(d, shown, now, makers, act, ::back, alerts = alerts) } } ?: Unit
    }
    // Folding moves the same screens to the other layout, with an open question and what was typed.
    val homeNow by rememberUpdatedState(home)
    val otherNow by rememberUpdatedState(other)
    val detailNow by rememberUpdatedState(detail)
    val theHome = remember { movableContentOf { places.SaveableStateProvider("home") { homeNow(Modifier) } } }
    val theOthers = remember { Tab.entries.associateWith { t -> movableContentOf<Boolean> { alone -> places.SaveableStateProvider(t.name) { otherNow(t, alone) } } } }
    val theDetail = remember { movableContentOf<Boolean> { alone -> detailNow(alone) } }
    val bar = remember { SnackbarHostState() }
    LaunchedEffect(state.said) { state.said?.let { if (now.elapsed - it.at < 15_000) bar.showSnackbar(it.text) } }
    // Its card may be out of sight, above what was just tapped.
    LaunchedEffect(state.problem) { state.problem?.takeIf { it != Problem.CantControl }?.let { bar.showSnackbar(it.title) } }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal + WindowInsetsSides.Top))) {
            val density = LocalDensity.current
            val wide = maxWidth >= 600.dp
            val full = maxWidth
            val typing = WindowInsets.ime.getBottom(density) > 0
            val bottom = with(density) { WindowInsets.safeDrawing.getBottom(this).toDp() }
            val tabs = if (wide) listOf(Tab.Hotspot, Tab.Settings) else Tab.entries
            // Each layout has its own pages: unfolded, the door isn't one of them.
            val pager = key(wide) { rememberPagerState(tabs.indexOf(tab).coerceAtLeast(0)) { tabs.size } }
            // Each time it comes to rest, also on the page it came from: a slide can be caught and pushed back.
            LaunchedEffect(pager) { snapshotFlow { if (pager.isScrollInProgress) null else pager.currentPage }.filterNotNull().drop(1).collect { tab = tabs[it] } }
            // Or the keyboard would stay, for a field that's out of sight.
            val focus = LocalFocusManager.current
            val keyboard = rememberUpdatedState(typing)
            LaunchedEffect(pager) { snapshotFlow { pager.settledPage }.drop(1).collect { if (keyboard.value) focus.clearFocus() } }
            val scope = rememberCoroutineScope()
            fun go(to: Int) {
                val covered = covering && !wide
                tab = tabs[to]
                if (covered) { open = null; pager.requestScrollToPage(to) } else scope.launch { pager.animateScrollToPage(to) }
            }
            BackHandler(covering || pager.targetPage != 0) { if (covering) back() else go(0) }

            // Unfolded, the arrow towards the door goes there, not to the page beside this one that's out of sight.
            val toDoor = remember { FocusRequester() }
            val doorIs = if (LocalLayoutDirection.current == LayoutDirection.Ltr) FocusDirection.Left else FocusDirection.Right
            var barHeight by remember { mutableStateOf(60.dp) }
            val opacity = state.prefs.barOpacity.takeIf { state.prefs.glassBar }?.let { it / 100f }
            /** [end] is what of the screen's own edge is below it. */
            val pages = @Composable { end: Dp ->
                val behind = rememberBehind()
                // Above the keyboard the page really ends, or what's being typed wouldn't be scrolled into view.
                val room = if (typing) 0.dp else end + barHeight + LensOut * 2 + 12.dp
                val covered = with(density) { room.toPx() }
                // What gets the focus is scrolled out from behind the bar, not only to the screen's edge.
                val above = remember(covered) { object : BringIntoViewSpec { override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float) = super.calculateScrollDistance(offset, size, containerSize - covered) } }
                val toBar = remember { FocusRequester() }
                val each = remember { List(tabs.size) { FocusRequester() } }
                val inView = each[if (covering && !wide) 0 else pager.currentPage]
                // For arrow keys and Tab: from a page to the bar and back, never to a page that's out of sight.
                val page = @Composable { i: Int, what: @Composable () -> Unit ->
                    CompositionLocalProvider(LocalRoom provides room, LocalBringIntoViewSpec provides above) {
                        Box(Modifier.focusRequester(each[i]).focusProperties {
                            onExit = {
                                when (requestedFocusDirection) {
                                    FocusDirection.Down, FocusDirection.Next -> if (!typing) toBar.requestFocus()
                                    FocusDirection.Left, FocusDirection.Right -> if (wide && requestedFocusDirection == doorIs) toDoor.requestFocus() else cancelFocusChange()
                                    else -> Unit
                                }
                            }
                        }.focusRestorer().focusGroup()) { what() }
                    }
                }
                Box(Modifier.fillMaxSize().padding(bottom = if (typing) end else 0.dp)) {
                    // A tap just beside the bar mustn't press what has faded away there. Swipes still work.
                    val shield = Modifier.pointerInput(typing, covered) {
                        if (!typing) awaitEachGesture { val d = awaitFirstDown(false, PointerEventPass.Initial); if (d.position.y > size.height - covered + 12.dp.toPx()) d.consume() }
                    }
                    Box(Modifier.fillMaxSize().focusProperties { onEnter = { if (requestedFocusDirection == FocusDirection.Next || requestedFocusDirection == FocusDirection.Previous) inView.requestFocus() } }.focusGroup().then(shield).behindGlass(behind, LocalPaper.current, room, opacity != null)) {
                        // All pages stay: one that the pager had put aside for later use can't be moved to the other layout, and crashed the app on unfolding.
                        if (covering && !wide) page(0) { theDetail(true) }
                        else HorizontalPager(pager, Modifier.fillMaxSize(), beyondViewportPageCount = tabs.size - 1, key = { tabs[it].name }) { i -> page(i) { if (tabs[i] == Tab.Door) theHome() else theOthers.getValue(tabs[i])(!wide) } }
                    }
                    // The keyboard needs the space more.
                    if (!typing) GlassBar(tabs, pager, behind, LocalPaper.current, ::go, Modifier.focusRequester(toBar).align(Alignment.BottomCenter).padding(horizontal = 28.dp).padding(bottom = end + LensOut + 6.dp).onSizeChanged { barHeight = with(density) { it.height.toDp() } }, opacity = opacity, canDrag = !covering || wide, up = inView)
                }
            }
            if (wide) {
                val hinge = currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull { it.isVertical && it.bounds.left > 0f && it.bounds.right < constraints.maxWidth }
                val left = hinge?.let { with(density) { it.bounds.left.toDp() } } ?: (full / 2)
                val gap = hinge?.let { with(density) { it.bounds.width.toDp() } } ?: 0.dp
                Row(Modifier.fillMaxSize().padding(bottom = bottom)) {
                    Box(Modifier.width(left).fillMaxHeight().focusRequester(toDoor).focusRestorer().focusGroup()) { theHome() }
                    Spacer(Modifier.width(gap))
                    val paper = MaterialTheme.colorScheme.surfaceContainerHigh
                    Surface(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, bottom = 8.dp, end = 8.dp), shape = MaterialTheme.shapes.extraLarge, color = paper) {
                        CompositionLocalProvider(LocalPaper provides paper) { if (covering) theDetail(false) else pages(12.dp) } // room for the shadow
                    }
                }
            } else CompositionLocalProvider(LocalPaper provides MaterialTheme.colorScheme.background) { pages(bottom) }
            SnackbarHost(bar, Modifier.align(Alignment.BottomCenter).padding(bottom = bottom + if (typing || wide && covering) 8.dp else barHeight + LensOut * 2 + if (wide) 20.dp else 10.dp).widthIn(max = 480.dp))
        }
    }
    if (sharing) state.setup?.let { ShareDialog(it, state.on) { sharing = false } }
}
