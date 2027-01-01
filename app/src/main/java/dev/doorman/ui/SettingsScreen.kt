package dev.doorman.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.doorman.BuildConfig
import dev.doorman.CommandReceiver
import dev.doorman.DoorState
import dev.doorman.Link
import dev.doorman.island.IslandLink
import kotlin.math.roundToInt

@Composable
fun SettingsScreen(state: DoorState, act: Act, around: Around, modifier: Modifier = Modifier, titled: Boolean = true, alerts: @Composable () -> Unit = {}) {
    var handing by rememberSaveable { mutableStateOf(false) }
    var reading by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(top = 20.dp, bottom = 32.dp + LocalRoom.current)) {
        alerts()
        if (titled) Text("Settings", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineMedium)

        Section("On watch") {
            if (!around.mayNotify) {
                if (around.island == IslandLink.Connected) TapRow("Allow notifications", "They're off. Who wants to join is then only shown in Doorman and on its card in the Island, without a sound.", onClick = around.notifications)
                else TapRow("Allow notifications", "Without them, nobody is asked about when they want to join.", MaterialTheme.colorScheme.error, onClick = around.notifications)
            }
            if (!around.awake) TapRow("Let Doorman work while the phone sleeps", "Otherwise Android may stop it, and limits run over.", MaterialTheme.colorScheme.error, onClick = around.stayAwake)
            SwitchRow(
                "Always on watch", "Doorman watches whenever it, its tile or Tasker switches the hotspot on. Turn this on if you also use Android's own switch. A quiet notification then always shows, unless you hid it.",
                state.prefs.alwaysOnWatch, { on -> act { alwaysOnWatch(on) } },
            )
        }

        Section("Look") {
            SwitchRow("Use the phone's colours", "They come from your wallpaper, as in Android's own apps. Turned off, Doorman is green.", state.prefs.phoneColours, { on -> act { phoneColours(on) } })
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
            SwitchRow("See-through bar", "The bar with the tabs is frosted glass as well, so the page shows through it.", state.prefs.glassBar, { on -> act { glassBar(on) } })
            if (state.prefs.glassBar) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp)) {
                // Under the finger at once: saving takes a moment.
                var percent by remember(state.prefs.barOpacity) { mutableIntStateOf(state.prefs.barOpacity) }
                Lines("Opacity of the bar", "$percent%")
                Slider(percent.toFloat(), { v -> (v / 10).roundToInt().times(10).let { if (it != percent) { percent = it; act { barOpacity(it) } } } }, valueRange = 0f..90f, steps = 8,
                    modifier = Modifier.semantics { contentDescription = "Opacity of the bar"; stateDescription = "$percent%" })
            }
        }

        Section("Island") {
            when (around.island) {
                IslandLink.Connected -> {
                    TapRow("Doorman is in the Island", "While the hotspot is on, a door shows how many devices are connected, or that one wants to join. Tap it, or the Hotspot card in the Brief, to see who and to switch the hotspot.", onClick = around.openIsland)
                    if (around.mayNotify) {
                        HorizontalDivider(Modifier.padding(horizontal = 18.dp))
                        if (around.watchHidden) TapRow("The lasting notification is hidden", "Tap to show it again: turn on the switch at the top of Android's page.", onClick = around.watchNotice)
                        else TapRow("Hide the lasting notification", "The Island shows the same. On Android's page that opens, turn off the switch at the top. You're still told when someone wants to join.", onClick = around.watchNotice)
                    }
                }
                IslandLink.NotAllowed -> TapRow("Add Doorman to the Island", "In the Island app, open Island apps, turn on Doorman and tap Allow.", onClick = around.openIsland)
                IslandLink.NotInstalled -> TapRow("Get Island", "A free app that can show the hotspot around the camera, from any screen.", onClick = around.openIsland)
            }
        }

        Section("Tasker") {
            SwitchRow("Take commands", "From Tasker, or another app that knows the token.", state.prefs.commands, { on -> act { commands(on) } })
            if (state.prefs.commands && !around.awake) TapRow("Let Doorman work while the phone sleeps", "Tasker needs this: otherwise Android doesn't let Doorman stay awake for the hotspot it switched on.", MaterialTheme.colorScheme.error, onClick = around.stayAwake)
            if (state.prefs.commands) Column(Modifier.padding(start = 18.dp, end = 18.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("In Tasker, use Send Intent with target Broadcast Receiver, and:", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                SelectionContainer {
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Fact("Action", CommandReceiver.ACTION); Fact("Package", BuildConfig.APPLICATION_ID); Fact("Class", CommandReceiver::class.java.name)
                        Fact("Extra", "token:${state.prefs.token}"); Fact("Extra", "do:on")
                    }
                }
                Text("Instead of on: off, toggle, everyone, allowed, or timer with a third extra such as minutes:30.", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton({ around.copy("Doorman token", state.prefs.token) }) { Text("Copy token") }
                    TextButton({ act { changeToken() } }) { Text("Make a new token") }
                }
            }
        }

        Section("If something's wrong") {
            TapRow("Share report", "What Doorman did and what this phone can do. No names or passwords, and only the ends of addresses.", onClick = around.shareReport)
            HorizontalDivider(Modifier.padding(horizontal = 18.dp))
            TapRow("Shizuku", when (state.link) { Link.Ready -> "Ready"; Link.Checking -> "Checking"; Link.NotInstalled -> "Not installed"; Link.NotRunning -> "Not running"; Link.NotAllowed -> "Doorman isn't allowed yet" }, onClick = around.openShizuku)
        }

        Section("Before you remove Doorman") {
            TapRow("Hand back to Android", "Forgets every device and lets everyone in. Otherwise blocked devices stay blocked, and Allowed only stays on, with nothing to show why." + if (state.link != Link.Ready) " Start Shizuku first." else "",
                if (state.link == Link.Ready) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant, enabled = state.link == Link.Ready) { handing = true }
        }
        TextButton({ reading = true }, Modifier.padding(top = 16.dp)) { Text("Licences") }
        Text("Doorman ${BuildConfig.VERSION_NAME}", Modifier.padding(top = 4.dp, start = 12.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (handing) Confirm("Hand back to Android?", "All names, limits and blocked or allowed devices are forgotten, and anyone with the password can join.", "Hand back", { handing = false }) { act { handBack() } }
    if (reading) {
        val context = LocalContext.current
        val text = remember { runCatching { context.assets.open("licences.txt").bufferedReader().readText() }.getOrDefault("") }
        AlertDialog({ reading = false }, { TextButton({ reading = false }) { Text("Done") } }, title = { Text("Licences") },
            text = { Text(text, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) })
    }
}
