package dev.doorman.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import dev.doorman.DoorState
import dev.doorman.Link
import dev.doorman.hotspot.Band
import dev.doorman.hotspot.Security
import dev.doorman.hotspot.Setup

val Security.label get() = when (this) {
    Security.Open -> "None"
    Security.Wpa2 -> "WPA2"
    Security.Wpa2Wpa3 -> "WPA2 and WPA3"
    Security.Wpa3 -> "WPA3"
    Security.OpenMixed, Security.OpenEncrypted -> "Encrypted, no password"
}

val Band.label get() = when (this) { Band.G2 -> "2.4 GHz"; Band.G5 -> "5 GHz"; Band.G6 -> "6 GHz"; Band.Both -> "2.4 and 5 GHz" }

private val Band.note get() = when (this) {
    Band.G2 -> "Reaches furthest and works with everything, but is slower."
    Band.G5 -> "Faster. Very old devices can't use it."
    Band.G6 -> "Fastest up close. Needs WPA3 and a recent device."
    Band.Both -> "Each device uses what suits it. Costs a little more battery."
}

/** What was typed and not saved yet. It stays when the phone is folded or another screen is shown, but only in memory: it has the password. */
class Drafts : ViewModel() {
    private var from: Setup? = null
    private var draft: MutableState<Setup>? = null

    /** Starts anew when the saved settings themselves changed. */
    fun of(saved: Setup): MutableState<Setup> = draft?.takeIf { from == saved } ?: mutableStateOf(saved).also { draft = it; from = saved }
}

/** What's wrong with these settings, in words; null if nothing is. */
fun Setup.wrong(): String? = when {
    name.isBlank() -> "The hotspot needs a name."
    name.toByteArray().size > 32 -> "That name is too long for Wi-Fi."
    security.hasPassword && password.length !in 8..63 -> "The password needs 8 to 63 characters."
    security.hasPassword && password.any { it.code !in 32..126 } -> "The password can only have plain letters, numbers and signs."
    band == Band.G6 && security != Security.Wpa3 -> "6 GHz only works with WPA3."
    else -> null
}

@Composable
fun HotspotScreen(state: DoorState, act: Act, around: Around, drafts: Drafts, onShare: () -> Unit, modifier: Modifier = Modifier, titled: Boolean = true, alerts: @Composable () -> Unit = {}) {
    val saved = state.setup
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 32.dp + LocalRoom.current)) {
        alerts()
        if (titled) Text("Hotspot", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)
        if (saved == null) {
            val strange = state.link == Link.Ready
            Text(if (strange) "Doorman couldn't read your hotspot's settings." else "Your hotspot's settings show here once Shizuku is ready.", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            if (strange) FilledTonalButton(around.shareReport, Modifier.padding(top = 12.dp)) { Text("Share report") }
            return@Column
        }
        // What was typed stays, unless the settings themselves changed.
        var s by drafts.of(saved)
        var show by rememberSaveable { mutableStateOf(false) }
        var sure by rememberSaveable { mutableStateOf(false) }
        val can = state.abilities

        Section("Joining") {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedTextField(s.name, { s = s.copy(name = it) }, Modifier.fillMaxWidth(), label = { Text("Name") }, singleLine = true)
                if (s.security.hasPassword) OutlinedTextField(
                    s.password, { s = s.copy(password = it) }, Modifier.fillMaxWidth(), label = { Text("Password") }, singleLine = true,
                    visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Password),
                    trailingIcon = { IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, if (show) "Hide password" else "Show password") } },
                )
                Column {
                    Text("Security", style = MaterialTheme.typography.titleMedium)
                    val options = (can?.securities ?: setOf(Security.Wpa2)) + saved.security
                    Choices(options.sortedBy { it.code }.map { it to it.label }, s.security, { s = s.copy(security = it) })
                    if (!s.security.hasPassword) Text("Anyone nearby can join.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium)
                }
                FilledTonalButton(onShare) { Text("Show QR code") }
            }
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
            SwitchRow("Hidden", "Doesn't show in other devices' lists. They join with the QR code or by typing the name.", s.hidden, { s = s.copy(hidden = it) })
        }

        Section("Signal") {
            Column(Modifier.padding(18.dp)) {
                Text("Band", style = MaterialTheme.typography.titleMedium)
                val bands = listOf(Band.G2, Band.G5, Band.Both, Band.G6).filter { b ->
                    b == saved.band || when (b) { Band.Both -> can?.bothBands == true; Band.G2, Band.G5 -> can?.channels.isNullOrEmpty() || !can.channels[b].isNullOrEmpty() || b == Band.G2; Band.G6 -> !can?.channels?.get(b).isNullOrEmpty() }
                }
                Choices(bands.map { it to it.label }, s.band, { s = s.copy(band = it, channel = 0) })
                Text(s.band.note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                val channels = can?.channels?.get(s.band).orEmpty()
                if (channels.isNotEmpty()) {
                    Text("Channel", Modifier.padding(top = 16.dp), style = MaterialTheme.typography.titleMedium)
                    Choices(listOf(0 to "Automatic") + channels.map { it to "$it" }, s.channel, { s = s.copy(channel = it) })
                }
            }
        }

        Section("Limits") {
            val most = can?.maxDevices ?: 0
            if (most > 1 && state.canRefuse) Column(Modifier.padding(horizontal = 18.dp, vertical = 14.dp)) {
                val value = if (s.maxDevices == 0) most else s.maxDevices.coerceAtMost(most)
                Lines("Most devices at once", if (s.maxDevices == 0) "$most, as many as this phone can" else "$value")
                Slider(value.toFloat(), { v -> s = s.copy(maxDevices = v.toInt().let { if (it >= most) 0 else it }) }, valueRange = 1f..most.toFloat(), steps = (most - 2).coerceAtLeast(0),
                    modifier = Modifier.semantics { contentDescription = "Most devices at once"; stateDescription = "$value" })
            }
            SwitchRow("Switch off when nobody's connected", "Android does this by itself, also without Doorman.", s.autoOff, { s = s.copy(autoOff = it) })
            if (s.autoOff) Choices(
                listOf<Pair<Int?, String>>(null to "Android's own time") + (listOf(5, 10, 20, 30, 60) + listOfNotNull(saved.autoOffMinutes)).distinct().sorted().map { it to minutes(it) },
                s.autoOffMinutes, { s = s.copy(autoOffMinutes = it) }, Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp),
            )
        }

        val wrong = s.wrong().takeIf { s != saved }
        val restart = state.on && s.needsRestart(saved)
        val stranger = (s.name != saved.name || s.security != saved.security) && state.book.devices.values.any { it.chosen }
        if (s != saved) {
            Text(
                wrong ?: listOfNotNull(
                    if (state.link != Link.Ready) "Start Shizuku to save this." else null,
                    if (restart) "This disconnects everyone for a moment." else null,
                    if (stranger) "Most devices use another address for each network name, so the ones you know may look new after this." else null,
                ).joinToString(" "),
                Modifier.padding(top = 20.dp), color = if (wrong != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            FlowRow(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Button({ if (stranger && state.book.allowedOnly) sure = true else act { saveSetup(s) } }, enabled = wrong == null && !state.busy && state.link == Link.Ready) {
                    Text(if (restart) "Save and restart hotspot" else "Save")
                }
                TextButton({ s = saved }) { Text("Undo") }
            }
        }
        if (sure) Confirm("Known devices may be refused", "Allowed only is on, and after this change most devices show another address. You'd have to allow them again as they join.", "Save anyway", { sure = false }) { act { saveSetup(s) } }
    }
}
