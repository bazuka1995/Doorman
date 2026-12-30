package dev.doorman.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.doorman.Keeper

/** What a tap does: `act { allow(mac) }`. Screens only know this, so that they can be drawn without a keeper. */
typealias Act = (Keeper.() -> Unit) -> Unit

@Composable
fun Section(title: String, modifier: Modifier = Modifier, note: String? = null, content: @Composable ColumnScope.() -> Unit) {
    Column(modifier.fillMaxWidth().padding(top = 26.dp)) {
        Text(title, Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        if (note != null) Text(note, Modifier.padding(vertical = 2.dp), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Panel(Modifier.padding(top = 10.dp), content = content)
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.surfaceContainer, content: @Composable ColumnScope.() -> Unit) {
    Surface(modifier.fillMaxWidth(), shape = MaterialTheme.shapes.large, color = color) { Column(content = content) }
}

/** A line with a switch. All of it can be tapped. */
@Composable
fun SwitchRow(title: String, note: String?, on: Boolean, onChange: (Boolean) -> Unit, enabled: Boolean = true) {
    Row(
        Modifier.fillMaxWidth().toggleable(on, enabled = enabled, role = Role.Switch, onValueChange = onChange).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Lines(title, note, Modifier.weight(1f))
        Switch(on, null, enabled = enabled)
    }
}

@Composable
fun Lines(title: String, note: String?, modifier: Modifier = Modifier, color: Color = Color.Unspecified) = Column(modifier) {
    Text(title, style = MaterialTheme.typography.titleMedium, color = color)
    if (note != null) Text(note, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
fun TapRow(title: String, note: String?, color: Color = Color.Unspecified, enabled: Boolean = true, onClick: () -> Unit) =
    Lines(title, note, Modifier.fillMaxWidth().clickable(enabled, role = Role.Button, onClick = onClick).heightIn(min = 64.dp).padding(horizontal = 18.dp, vertical = 14.dp), color)

/** A few choices, of which one holds. They wrap when the text is large. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun <T> Choices(options: List<Pair<T, String>>, chosen: T, onChoose: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    FlowRow(modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEach { (value, label) ->
            FilterChip(value == chosen, { onChoose(value) }, { Text(label) }, Modifier.semantics { role(Role.RadioButton) }, enabled,
                colors = FilterChipDefaults.filterChipColors(selectedContainerColor = MaterialTheme.colorScheme.primary, selectedLabelColor = MaterialTheme.colorScheme.onPrimary))
        }
    }
}

private fun androidx.compose.ui.semantics.SemanticsPropertyReceiver.role(r: Role) = this.set(androidx.compose.ui.semantics.SemanticsProperties.Role, r)

/** Two halves of which one is lit: for the choice that changes how the whole door works. */
@Composable
fun TwoWay(left: String, right: String, rightOn: Boolean, enabled: Boolean, onChange: (Boolean) -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainerHighest) {
        Row(Modifier.fillMaxWidth().padding(4.dp).selectableGroup()) {
            listOf(false to left, true to right).forEach { (value, label) ->
                val lit = rightOn == value
                Surface(
                    Modifier.weight(1f).selectable(lit, enabled = enabled, role = Role.RadioButton) { if (!lit) onChange(value) },
                    shape = MaterialTheme.shapes.large, color = if (lit) MaterialTheme.colorScheme.primary else Color.Transparent,
                    contentColor = if (lit) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Row(Modifier.heightIn(min = 48.dp).padding(horizontal = 10.dp, vertical = 8.dp), Arrangement.Center, Alignment.CenterVertically) {
                        Text(label, style = MaterialTheme.typography.titleMedium, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                    }
                }
            }
        }
    }
}

/** Minutes to choose from, with *Other* for anything else. */
@Composable
fun MinuteChoices(chosen: Int?, none: String, usual: List<Int>, onChoose: (Int?) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    var asking by rememberSaveable { mutableStateOf(false) }
    val options = buildList<Pair<Int?, String>> {
        add(null to none)
        (usual + listOfNotNull(chosen)).distinct().sorted().forEach { add(it to minutes(it)) }
        add(-1 to "Other")
    }
    Choices(options, chosen, { if (it == -1) asking = true else onChoose(it) }, modifier, enabled)
    if (asking) MinutesDialog({ asking = false }) { asking = false; onChoose(it) }
}

@Composable
private fun MinutesDialog(onClose: () -> Unit, onChoose: (Int) -> Unit) {
    var hours by rememberSaveable { mutableStateOf("") }
    var mins by rememberSaveable { mutableStateOf("") }
    val total = (hours.toIntOrNull() ?: 0) * 60 + (mins.toIntOrNull() ?: 0)
    AlertDialog(
        onClose, { TextButton({ onChoose(total) }, enabled = total in 1..1440) { Text("Set") } },
        dismissButton = { TextButton(onClose) { Text("Cancel") } },
        title = { Text("How long?") },
        text = {
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    val number = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number)
                    OutlinedTextField(hours, { hours = it.filter(Char::isDigit).take(2) }, Modifier.weight(1f).widthIn(min = 60.dp), label = { Text("Hours") }, singleLine = true, keyboardOptions = number)
                    OutlinedTextField(mins, { mins = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f).widthIn(min = 60.dp), label = { Text("Minutes") }, singleLine = true, keyboardOptions = number)
                }
                if (total > 1440) Text("At most 24 hours", Modifier.padding(top = 8.dp), color = MaterialTheme.colorScheme.error)
            }
        },
    )
}

@Composable
fun Confirm(title: String, text: String, yes: String, onClose: () -> Unit, onYes: () -> Unit) = AlertDialog(
    onClose, { TextButton({ onClose(); onYes() }) { Text(yes) } }, dismissButton = { TextButton(onClose) { Text("Cancel") } },
    title = { Text(title) }, text = { Text(text) },
)
