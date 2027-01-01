package dev.doorman.island

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Timer
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.doorman.DoorState
import dev.doorman.GUEST_MINUTES
import dev.doorman.doorIcon
import dev.doorman.data.Makers
import dev.doorman.rules.Now
import dev.doorman.rules.tick
import dev.doorman.tail
import dev.doorman.ui.*

/**
 * What's behind the card: the switch, the time left and who's connected. On a [locked] phone it says how many, but not who, and
 * changes nothing: the tile asks for the lock as well.
 */
@Composable
fun IslandPage(state: DoorState, now: Now, makers: Makers, locked: Boolean, act: Act) {
    val c = MaterialTheme.colorScheme
    val shown = if (state.on) state.copy(book = state.book.tick(now)) else state
    val can = state.hasPage && !state.changing && !locked
    var answered by remember { mutableStateOf<String?>(null) }
    Column(Modifier.fillMaxWidth().heightIn(max = 560.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val back by animateColorAsState(if (state.on) c.primary else c.surfaceContainerHighest, label = "switch")
        val front by animateColorAsState(if (state.on) c.onPrimary else c.onSurface, label = "words")
        Surface(state.on, { on -> act { if (on) turnOn() else turnOff() } }, Modifier.fillMaxWidth().semantics { role = Role.Switch }, enabled = can, shape = RoundedCornerShape(22.dp), color = back, contentColor = front) {
            Row(Modifier.heightIn(min = 68.dp).padding(horizontal = 18.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                Icon(painterResource(doorIcon(state.on)), null, Modifier.size(26.dp))
                Column(Modifier.weight(1f)) {
                    Text("Hotspot", style = MaterialTheme.typography.titleMedium)
                    Text(
                        when { !state.hasPage -> "Open Doorman to start Shizuku"; state.changing -> "One moment"; locked -> "${if (state.on) "On" else "Off"}. Unlock the phone to switch it"; state.on -> "On. Tap to switch off"; else -> "Off. Tap to switch on" },
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
            }
        }
        if (!shown.on) return@Column
        val asking = if (can) shown.waiting(now) else emptyList()
        asking.take(MOST_WAITING).forEach { d ->
            Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)) {
                Text("${d.name ?: d.hostName ?: "Unknown device (${d.mac.tail()})"} wants to join", color = c.onSurface, style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button({ answered = d.mac; act { allow(d.mac) } }) { Text("Allow") }
                    FilledTonalButton({ answered = d.mac; act { guest(d.mac, GUEST_MINUTES) } }) { Text("For 1 hour") }
                    TextButton({ act { block(d.mac) } }) { Text("Block", color = c.error) }
                }
            }
        }
        // Android can't call it back in.
        answered?.let { mac -> if (can && shown.book.devices[mac]?.let { shown.book.admits(it, now) } == true && mac !in shown.book.present)
            Text("Allowed. Now connect again on that device.", Modifier.padding(horizontal = 6.dp, vertical = 4.dp), c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium) }
        shown.book.session?.ends?.let { ends ->
            Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(Icons.Rounded.Timer, null, Modifier.size(20.dp), tint = c.onSurfaceVariant)
                Text(if (state.hasPage) "Switches off in ${left((ends - now.elapsed).coerceAtLeast(0))}" else "Timer waits for Shizuku", Modifier.weight(1f), c.onSurface, style = MaterialTheme.typography.bodyLarge.numbers)
                if (can) FilledTonalButton({ act { moreSession(15) } }) { Text("+15 min") }
            }
        }
        val all = shown.connected.sortedBy { it.firstSeen }
        if (all.isEmpty() || locked) return@Column Text(
            when (all.size) { 0 -> "Nobody connected"; 1 -> "1 device connected"; else -> "${all.size} devices connected" },
            Modifier.padding(horizontal = 6.dp, vertical = 8.dp), c.onSurfaceVariant, style = MaterialTheme.typography.bodyLarge,
        )
        all.take(MOST_SHOWN).forEach { d ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(d.title(makers), Modifier.weight(1f), c.onSurface, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val refused = shown.note(d, now)
                val until = listOfNotNull(d.left, shown.guestLeft(d, now)).minOrNull()
                Text(refused ?: until?.let { "${left(it)} left" } ?: time(d.usedSession), color = if (refused != null) c.error else c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium.numbers)
            }
        }
        if (all.size > MOST_SHOWN) Text("and ${all.size - MOST_SHOWN} more", Modifier.padding(horizontal = 6.dp), c.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
    }
}
