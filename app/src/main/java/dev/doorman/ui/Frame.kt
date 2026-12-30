package dev.doorman.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.MeetingRoom
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.*
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.doorman.DoorState
import dev.doorman.data.Makers
import dev.doorman.rules.Now
import dev.doorman.rules.tick

enum class Tab(val label: String, val icon: ImageVector) {
    Door("Door", Icons.Rounded.MeetingRoom), Hotspot("Hotspot", Icons.Rounded.WifiTethering), Settings("Settings", Icons.Rounded.Settings)
}

/** Folded: one screen at a time. Unfolded: the door stays left, and the rest opens on the right, split on the fold. */
@Composable
fun Frame(state: DoorState, now: Now, makers: Makers, act: Act, around: Around, startTab: Tab = Tab.Door, startDevice: String? = null) {
    var tab by rememberSaveable { mutableStateOf(startTab) }
    var open by rememberSaveable { mutableStateOf(startDevice) }
    var sharing by rememberSaveable { mutableStateOf(false) }
    // Times go on between two events of the hotspot.
    val shown = remember(state, now) { if (state.on) state.copy(book = state.book.tick(now)) else state }
    val device = open?.let { shown.book.devices[it] }
    val places = rememberSaveableStateHolder()
    BackHandler(open != null || tab != Tab.Door) { if (open != null) open = null else tab = Tab.Door }

    val home = @Composable { m: Modifier -> HomeScreen(shown, now, makers, act, around, { open = it }, { sharing = true }, m) }
    val other = @Composable { t: Tab, titled: Boolean ->
        if (t == Tab.Settings) SettingsScreen(shown, act, around, titled = titled) else HotspotScreen(shown, act, { sharing = true }, titled = titled)
    }
    val detail = @Composable { m: Modifier -> device?.let { DeviceScreen(it, shown, now, makers, act, { open = null }, m) } ?: Unit }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) {
            if (maxWidth >= 600.dp) {
                val density = LocalDensity.current
                val hinge = currentWindowAdaptiveInfoV2().windowPosture.hingeList.firstOrNull { it.isVertical && it.bounds.left > 0f && it.bounds.right < constraints.maxWidth }
                val left = hinge?.let { with(density) { it.bounds.left.toDp() } } ?: (maxWidth / 2)
                val gap = hinge?.let { with(density) { it.bounds.width.toDp() } } ?: 0.dp
                Row(Modifier.fillMaxSize()) {
                    Box(Modifier.width(left).fillMaxHeight()) { places.SaveableStateProvider("home") { home(Modifier) } }
                    Spacer(Modifier.width(gap))
                    Surface(Modifier.weight(1f).fillMaxHeight().padding(top = 8.dp, bottom = 8.dp, end = 8.dp), shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                        if (device != null) detail(Modifier) else Column {
                            val right = if (tab == Tab.Door) Tab.Hotspot else tab
                            PrimaryTabRow(right.ordinal - 1, containerColor = androidx.compose.ui.graphics.Color.Transparent) {
                                listOf(Tab.Hotspot, Tab.Settings).forEach { t -> Tab(t == right, { tab = t }, text = { Text(t.label) }) }
                            }
                            places.SaveableStateProvider(right.name) { other(right, false) }
                        }
                    }
                }
            } else Column(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f)) {
                    if (device != null) detail(Modifier)
                    else places.SaveableStateProvider(tab.name) { if (tab == Tab.Door) home(Modifier) else other(tab, true) }
                }
                NavigationBar(containerColor = MaterialTheme.colorScheme.background, windowInsets = WindowInsets(0)) {
                    Tab.entries.forEach { t -> NavigationBarItem(t == tab, { tab = t; open = null }, { Icon(t.icon, null) }, label = { Text(t.label) }) }
                }
            }
        }
    }
    if (sharing) state.setup?.let { ShareDialog(it, state.on) { sharing = false } }
}
