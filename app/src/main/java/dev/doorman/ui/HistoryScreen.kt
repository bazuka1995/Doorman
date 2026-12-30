package dev.doorman.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.doorman.DoorState
import dev.doorman.data.Makers
import dev.doorman.rules.Now
import dev.doorman.tail

private const val AT_ONCE = 40

/** Who connected, when and for how long, the last one first. */
@Composable
fun HistoryScreen(state: DoorState, now: Now, makers: Makers, act: Act, onBack: () -> Unit, onDevice: (String) -> Unit, alerts: @Composable () -> Unit = {}) {
    var clearing by rememberSaveable { mutableStateOf(false) }
    var shown by rememberSaveable { mutableIntStateOf(AT_ONCE) }
    val visits = state.book.visits.sortedByDescending { it.from }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 32.dp + LocalRoom.current)) {
        alerts()
        IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Text("History", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        Text(
            if (visits.isEmpty()) "Nobody has connected yet. From now on, everyone who does is listed here for 30 days." else "The last 30 days. It stays on this phone.",
            style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        visits.take(shown).groupBy { dayName(it.from, now) }.forEach { (day, all) ->
            Section(day) {
                all.forEachIndexed { i, v ->
                    if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                    val known = state.book.devices[v.mac]
                    Lines(
                        known?.title(makers) ?: "Device ${v.mac.tail()}", v.says(now),
                        Modifier.fillMaxWidth().clickable(known != null, role = Role.Button) { onDevice(v.mac) }.heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
                    )
                }
            }
        }
        if (visits.size > shown) TextButton({ shown += AT_ONCE }, Modifier.padding(top = 12.dp)) { Text("Show older") }
        if (visits.any { it.to != null }) TextButton({ clearing = true }, Modifier.padding(top = 12.dp)) { Text("Clear history") }
    }
    if (clearing) Confirm("Clear the history?", "The list of who was connected is emptied. Names, limits and who may join stay as they are.", "Clear", { clearing = false }) { act { clearHistory() } }
}
