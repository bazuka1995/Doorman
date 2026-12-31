package dev.doorman.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.doorman.*
import dev.doorman.data.Makers
import dev.doorman.hotspot.Power
import dev.doorman.island.IslandLink
import dev.doorman.rules.*

/** Things the screens can't do themselves, as they need Android. */
data class Around(
    val askShizuku: () -> Unit = {}, val openShizuku: () -> Unit = {}, val getShizuku: () -> Unit = {},
    val shareReport: () -> Unit = {}, val copy: (String, String) -> Unit = { _, _ -> },
    val stayAwake: () -> Unit = {}, val notifications: () -> Unit = {},
    val awake: Boolean = true, val mayNotify: Boolean = true,
    /** Whether the person hid the lasting notification, and Android's page to do that. */
    val watchHidden: Boolean = false, val watchNotice: () -> Unit = {},
    val island: IslandLink = IslandLink.NotInstalled, val openIsland: () -> Unit = {},
)

/** Asked in the last ten minutes and nobody answered yet. */
fun DoorState.waiting(now: Now): List<Device> = if (!book.allowedOnly || !on) emptyList() else book.devices.values.filter {
    !book.admits(it, now) && it.mac !in book.present && it.refusal(now) == null && it.quietUntil <= now.wall && it.askedAt > 0 && now.wall - it.askedAt < 10 * 60_000
}.sortedByDescending { it.askedAt }

@Composable
fun HomeScreen(state: DoorState, now: Now, makers: Makers, act: Act, around: Around, onDevice: (String) -> Unit, onShare: () -> Unit, onHistory: () -> Unit, modifier: Modifier = Modifier) {
    val book = state.book
    val connected = state.connected.sortedBy { it.firstSeen }
    val waiting = state.waiting(now)
    val out = book.devices.values.filter { it.refusal(now) != null && it.mac !in book.present }.sortedByDescending { it.lastSeen }
    val known = book.devices.values.filter { it.refusal(now) == null && it.mac !in book.present && it !in waiting && (it.chosen || it.lastSeen > 0) }.sortedByDescending { it.lastSeen }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 32.dp + LocalRoom.current)) {
        Alerts(state, act, around)
        Entrance(state, now, act, onShare)

        Section("Who can join") {
            val can = state.link == Link.Ready && state.canRefuse
            Column(Modifier.padding(14.dp)) {
                TwoWay("Everyone", "Allowed only", book.allowedOnly, can) { on -> act { allowedOnly(on) } }
                Text(
                    when {
                        !state.canRefuse -> "This phone's hotspot can't refuse single devices."
                        book.asksEach -> "Nobody gets in without your answer, also devices you let in before."
                        book.allowedOnly -> "A device you haven't allowed is turned away, and you're asked about it."
                        else -> "Anyone with the password, except devices you've blocked. Switching to Allowed only keeps everyone who's connected."
                    },
                    Modifier.padding(start = 6.dp, end = 6.dp, top = 12.dp, bottom = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (book.allowedOnly && state.canRefuse) {
                HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                SwitchRow("Ask every time", "Once a device has left, you're asked again when it comes back.", book.askAlways, { on -> act { askAlways(on) } }, enabled = can)
            }
        }

        if (waiting.isNotEmpty()) Section("At the door") {
            waiting.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                Waiting(d, makers, act)
            }
        }

        if (state.on) Section("Connected") {
            if (connected.isEmpty()) Text("Nobody yet. Show the QR code to let someone join.", Modifier.padding(18.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            connected.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 74.dp, end = 18.dp))
                val timeLeft = d.left
                DeviceRow(d, makers, state.note(d, now) ?: (time(d.usedSession) + (if (timeLeft != null) ", ${left(timeLeft)} left" else "") + (state.guestLeft(d, now)?.let { ", guest for ${left(it)} more" } ?: "")), refused = d.refusal(now) != null) { onDevice(d.mac) }
            }
        }

        if (out.isNotEmpty()) Section("Not let in") {
            out.forEachIndexed { i, d ->
                if (i > 0) HorizontalDivider(Modifier.padding(start = 74.dp, end = 18.dp))
                DeviceRow(d, makers, d.refusedBecause(now)!!, refused = true) { onDevice(d.mac) }
            }
        }

        if (known.isNotEmpty()) Section("Not here now") {
            var all by rememberSaveable { mutableStateOf(false) }
            Column(Modifier.animateContentSize()) {
                known.take(if (all) known.size else 3).forEachIndexed { i, d ->
                    if (i > 0) HorizontalDivider(Modifier.padding(start = 74.dp, end = 18.dp))
                    DeviceRow(d, makers, listOfNotNull(state.guestNote(d, now) ?: "Allowed".takeIf { d.guestUntil == null && if (book.allowedOnly) book.admits(d, now) else d.allowed(now) }, d.sessionLimit?.let { "${minutes(it)} a session" }, d.dayLimit?.let { "${minutes(it)} a day" }).joinToString().ifEmpty { lastHere(d, now) }) { onDevice(d.mac) }
                }
                if (known.size > 3 && !all) TextButton({ all = true }, Modifier.padding(horizontal = 8.dp)) { Text("Show all ${known.size}") }
            }
        }

        Panel(Modifier.padding(top = 26.dp)) {
            Row(
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onHistory).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Icon(Icons.Rounded.History, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
                Lines("History", "Who connected, when and for how long", Modifier.weight(1f))
                Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
            }
        }
    }
}

/** The door, and beside it what it's doing. With large text there's no room beside it, so then it's below. */
@Composable
private fun Entrance(state: DoorState, now: Now, act: Act, onShare: () -> Unit) {
    val stacked = LocalConfiguration.current.fontScale > 1.4f
    val door = @Composable {
        Door(state.on, state.busy || state.power == Power.TurningOn || state.power == Power.TurningOff, state.connected.size, state.link == Link.Ready, { on -> act { if (on) turnOn() else turnOff() } })
    }
    val words = @Composable { m: Modifier ->
        Column(m, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when {
                    state.busy || state.power == Power.TurningOn || state.power == Power.TurningOff -> "One moment"
                    state.on -> "Hotspot is on"
                    state.power == Power.Unknown -> "Doorman"
                    else -> "Hotspot is off"
                },
                Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium,
            )
            Text(
                if (state.on) state.setup?.name ?: "" else if (state.link == Link.Ready) "Tap the door to open it" else if (state.link != Link.Checking && state.power == Power.Unknown) "Can't see the hotspot without Shizuku" else "",
                style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (state.on) {
                val n = state.connected.size
                Text(when (n) { 0 -> "Nobody connected"; 1 -> "1 device connected"; else -> "$n devices connected" }, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            if (state.setup != null) FilledTonalButton(onShare, Modifier.padding(top = 8.dp)) {
                Icon(Icons.Rounded.QrCode2, null, Modifier.size(20.dp)); Spacer(Modifier.width(8.dp)); Text("QR code")
            }
        }
    }
    if (stacked) Column { door(); words(Modifier.padding(top = 8.dp)) }
    else Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(20.dp)) { door(); words(Modifier.weight(1f)) }
    TimerPanel(state, now, act)
}

@Composable
private fun TimerPanel(state: DoorState, now: Now, act: Act) {
    val ends = state.book.session?.ends?.takeIf { state.on }
    var open by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.padding(top = 14.dp).animateContentSize()) {
        Row(
            Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = if (open) "Hide choices" else "Change the timer") { open = !open }.heightIn(min = 60.dp).padding(horizontal = 18.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Icon(Icons.Rounded.Timer, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
            val text = when {
                ends != null && state.link != Link.Ready -> "Timer waits for Shizuku"
                ends != null -> "Switches off in ${left((ends - now.elapsed).coerceAtLeast(0))}"
                state.on -> "No timer"
                state.prefs.timer != null -> "Switches off after ${minutes(state.prefs.timer)}"
                else -> "No timer"
            }
            Text(text, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium.numbers)
            if (ends != null && state.link == Link.Ready) TextButton({ act { moreSession(15) } }) { Text("+15 min") }
            Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (open) MinuteChoices(state.prefs.timer.takeIf { !state.on || ends != null }, "No timer", listOf(30, 60, 120), { m -> act { timer(m) } }, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp))
    }
}

@Composable
private fun Waiting(d: Device, makers: Makers, act: Act) = Column(Modifier.padding(18.dp)) {
    Lines(d.name ?: d.hostName ?: "Unknown device", if (d.name ?: d.hostName != null) "Its address ends in ${d.mac.tail()}." else "Its address ends in ${d.mac.tail()}. A device can only say its name once it's in.")
    FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Button({ act { allow(d.mac) } }) { Text("Allow") }
        FilledTonalButton({ act { guest(d.mac, GUEST_MINUTES) } }) { Text("For 1 hour") }
        OutlinedButton({ act { block(d.mac) } }) { Text("Block") }
        TextButton({ act { notNow(d.mac) } }) { Text("Not now") }
    }
}

private fun icon(d: Device): ImageVector {
    val n = "${d.name} ${d.hostName}".lowercase()
    fun has(vararg w: String) = w.any { it in n }
    return when {
        has("macbook", "laptop", "notebook", "thinkpad", "desktop", "-pc", "windows", "surface", "chromebook") -> Icons.Rounded.LaptopMac
        has("ipad", "tablet", "tab-", "kindle") -> Icons.Rounded.TabletMac
        has("watch") -> Icons.Rounded.Watch
        has("tv", "chromecast", "roku") -> Icons.Rounded.Tv
        has("phone", "pixel", "galaxy", "oneplus", "xiaomi", "redmi", "android") -> Icons.Rounded.Smartphone
        else -> Icons.Rounded.Devices
    }
}

@Composable
private fun DeviceRow(d: Device, makers: Makers, note: String, refused: Boolean = false, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 72.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        val c = MaterialTheme.colorScheme
        Surface(Modifier.size(40.dp), shape = CircleShape, color = if (refused) c.errorContainer else c.primaryContainer, contentColor = if (refused) c.onErrorContainer else c.onPrimaryContainer) {
            Box(contentAlignment = Alignment.Center) { Icon(if (refused) Icons.Rounded.Block else icon(d), null, Modifier.size(22.dp)) }
        }
        Column(Modifier.weight(1f)) {
            Text(d.title(makers), style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(note, style = MaterialTheme.typography.bodyMedium.numbers, color = if (refused) c.error else c.onSurfaceVariant)
        }
        Icon(Icons.Rounded.ChevronRight, null, tint = c.outline)
    }
}

/** What's wrong, at the top of every screen that covers the door. */
@Composable
fun Alerts(state: DoorState, act: Act, around: Around) {
    if (state.link !in setOf(Link.Ready, Link.Checking)) ShizukuCard(state.link, state.problem == Problem.CantControl, around)
    state.problem?.takeIf { it != Problem.CantControl }?.let { ProblemCard(it, act, around) }
}

@Composable
private fun ShizukuCard(link: Link, urgent: Boolean, around: Around) = Panel(Modifier.padding(bottom = 20.dp), MaterialTheme.colorScheme.tertiaryContainer) {
    Column(Modifier.padding(18.dp)) {
        val (title, text, button) = when (link) {
            Link.NotInstalled -> Triple("Doorman needs Shizuku", "Android keeps the hotspot's controls to itself. Shizuku lets Doorman use them, without root.", "Get Shizuku")
            Link.NotRunning -> Triple("Start Shizuku", "It has to be started again after each restart of the phone. Doorman carries on by itself once it runs.", "Open Shizuku")
            else -> Triple("Let Doorman use Shizuku", "Doorman only uses it for the hotspot. If no question comes, open Shizuku's list of authorised apps and switch Doorman on there.", "Allow")
        }
        Lines(title, null); Text(if (urgent) Problem.CantControl.text else text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium)
        Button({ when (link) { Link.NotInstalled -> around.getShizuku(); Link.NotRunning -> around.openShizuku(); else -> around.askShizuku() } }, Modifier.padding(top = 12.dp)) { Text(button) }
    }
}

@Composable
private fun ProblemCard(p: Problem, act: Act, around: Around) = Panel(Modifier.padding(bottom = 20.dp), MaterialTheme.colorScheme.errorContainer) {
    Column(Modifier.padding(18.dp)) {
        Lines(p.title, null, color = MaterialTheme.colorScheme.onErrorContainer)
        Text(p.text, Modifier.padding(top = 4.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onErrorContainer)
        FlowRow(Modifier.padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.error, MaterialTheme.colorScheme.onError)
            when (p) {
                Problem.NeedsRestart -> Button({ act { restart() } }, colors = colors) { Text("Restart hotspot") }
                Problem.StartRefused -> Button(around.openShizuku, colors = colors) { Text("Open Shizuku") }
                Problem.NotOnWatch -> Button(around.stayAwake, colors = colors) { Text("Let it work") }
                Problem.Unfamiliar, Problem.ListsNotSaved -> Button(around.shareReport, colors = colors) { Text("Share report") }
                else -> Unit
            }
            TextButton({ act { dismissProblem() } }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.onErrorContainer)) { Text("Dismiss") }
        }
    }
}
