package dev.doorman.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import dev.doorman.DoorState
import dev.doorman.GUEST_MINUTES
import dev.doorman.Link
import dev.doorman.data.Makers
import dev.doorman.rules.*

@Composable
fun DeviceScreen(d: Device, state: DoorState, now: Now, makers: Makers, act: Act, onBack: () -> Unit, modifier: Modifier = Modifier, alerts: @Composable () -> Unit = {}) {
    val each = state.book.asksEach
    val always = !each && d.standing == Standing.Allowed && d.guestUntil == null
    val guest = state.guestLeft(d, now) != null
    val here = d.mac in state.book.present
    val refused = d.refusal(now)
    var renaming by rememberSaveable(d.mac) { mutableStateOf(false) }
    var forgetting by rememberSaveable(d.mac) { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 8.dp, bottom = 32.dp + LocalRoom.current)) {
        alerts()
        IconButton(onBack, Modifier.offset(x = (-12).dp)) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "Back") }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(d.title(makers), Modifier.weight(1f).semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
            IconButton({ renaming = true }) { Icon(Icons.Rounded.Edit, "Rename") }
        }
        Text(
            state.note(d, now) ?: state.guestNote(d, now)?.let { if (here) "$it, connected" else it } ?: when { here && always -> "Connected, always allowed"; here -> "Connected"; always -> "Allowed, not here now"; each && state.book.admits(d, now) -> "Allowed, hasn't connected yet"; each -> "Not here now, asks when it comes back"; d.guestUntil != null && !d.allowed(now) -> "Guest time is over, not here now"; else -> "Not here now" },
            style = MaterialTheme.typography.bodyLarge, color = if (refused != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )

        val can = state.canRefuse
        if (!can) Text("This phone's hotspot can't refuse single devices, so it can only be named here.", Modifier.padding(top = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
        if (can) FlowRow(Modifier.padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            when (refused) {
                Refusal.Blocked -> Button({ act { unblock(d.mac) } }) { Text("Unblock") }
                Refusal.Paused -> Button({ act { resume(d.mac) } }) { Text("Resume") }
                Refusal.SessionOver, Refusal.DayOver -> Button({ act { moreTime(d.mac, 15) } }) { Text("Give 15 more minutes") }
                null -> if (each) { if (guest || !state.book.admits(d, now)) Button({ act { allow(d.mac) } }) { Text("Allow") } }
                    else if (d.standing == Standing.New || d.guestUntil != null) Button({ act { allow(d.mac) } }) { Text("Always allow") }
            }
            // With Everyone there's nothing to be a guest of: it can come in anyway.
            if (refused == null && (guest || (state.book.allowedOnly && !state.book.admits(d, now)))) FilledTonalButton({ act { guest(d.mac, GUEST_MINUTES) } }) { Text(if (guest) "1 hour more" else "Allow for 1 hour") }
            if (refused != Refusal.Blocked) OutlinedButton({ act { block(d.mac) } }, colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text("Block") }
        }
        if (can && (refused != null || state.link != Link.Ready)) Text(
            if (state.link != Link.Ready) "What you change here waits until Shizuku runs." else "When it's let in again, connect again on the device itself: a hotspot can't call it back.",
            Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        if (can && refused == null) Section("Pause", note = "Disconnects it, and lets it back in after:") {
            FlowRow(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(15 to "15 min", 60 to "1 h", null to "Until I resume it").forEach { (m, label) -> AssistChip({ act { pause(d.mac, m) } }, { Text(label) }) }
            }
        }

        if (can) Section("Time limits", note = if (state.book.allowedOnly) null else "With Everyone, a device that changes its address gets fresh time. Allowed only prevents that.") {
            Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                val usual = listOf(30, 60, 120)
                Lines("Each session", "Since the hotspot was switched on. Used ${time(d.usedSession)}${d.sessionLeft?.let { ", ${left(it.coerceAtLeast(0))} left" } ?: ""}")
                MinuteChoices(d.sessionLimit, "No limit", usual, { m -> act { limits(d.mac, m, d.dayLimit) } }, Modifier.padding(top = 6.dp))
                HorizontalDivider(Modifier.padding(vertical = 14.dp))
                Lines("Each day", "Used ${time(d.usedToday)} today${d.dayLeft?.let { ", ${left(it.coerceAtLeast(0))} left" } ?: ""}")
                MinuteChoices(d.dayLimit, "No limit", usual, { m -> act { limits(d.mac, d.sessionLimit, m) } }, Modifier.padding(top = 6.dp))
                if (d.left != null && refused == null) TextButton({ act { moreTime(d.mac, 15) } }, Modifier.padding(top = 6.dp)) { Text("Give 15 more minutes") }
            }
        }

        val visits = state.book.visits.filter { it.mac == d.mac }.takeLast(5).reversed()
        if (visits.isNotEmpty()) Section("Last visits") {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) { visits.forEach { Fact(dayName(it.from, now), it.says(now)) } }
        }

        Section("About this device") {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (d.name != null && d.hostName != null) Fact("Calls itself", d.hostName)
                Fact("IP address", if (here) d.ip ?: "None yet" else "Only while connected")
                Fact("Wi-Fi address", d.mac)
                Text(addressNote(d.mac, makers), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        TextButton({ forgetting = true }, Modifier.padding(top = 16.dp)) { Text("Forget this device") }
    }
    if (renaming) Rename(d.name ?: d.hostName ?: "", { renaming = false }) { n -> renaming = false; act { rename(d.mac, n) } }
    if (forgetting) Confirm(
        "Forget this device?", "Its name, limits, visits and whether it's allowed or blocked are gone. " + if (state.book.allowedOnly) "It has to ask to join again." else "It can join with the password.",
        "Forget", { forgetting = false },
    ) { act { forget(d.mac) }; onBack() }
}

@Composable
fun Fact(label: String, value: String) = Column {
    Text(label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
    Text(value, style = MaterialTheme.typography.bodyLarge.numbers)
}

@Composable
private fun Rename(old: String, onClose: () -> Unit, onName: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(old) }
    AlertDialog(
        onClose, { TextButton({ onName(name) }) { Text("Save") } }, dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text("Name this device") },
        text = {
            OutlinedTextField(name, { name = it.take(40) }, singleLine = true, label = { Text("Name") },
                keyboardOptions = KeyboardOptions(KeyboardCapitalization.Sentences, imeAction = ImeAction.Done), keyboardActions = KeyboardActions(onDone = { onName(name) }))
        },
    )
}
