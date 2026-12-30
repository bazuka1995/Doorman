package dev.doorman

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.doorman.data.*
import dev.doorman.hotspot.*
import dev.doorman.rules.*
import dev.doorman.ui.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The phone is folded and unfolded while something is open. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w900dp-h915dp-420dpi", application = android.app.Application::class)
class FoldTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()
    private val now = Now(30_000_000, 1_767_110_400_000, 1, "d", 1_767_139_200_000)
    private val d = Device("da:a1:19:00:00:02", hostName = "Galaxy-S25", firstSeen = 2)
    private val setup = Setup("Pretend hotspot", "correct horse", Security.Wpa2Wpa3, false, Band.G5, 0, 0, true, null)
    private val on = DoorState(Link.Ready, Power.On, abilities = Abilities(true, 16), setup = setup, book = Book(mapOf(d.mac to d), false, setOf(d.mac), Tick(now.elapsed, 1), "d", Session(Tick(now.elapsed, 1))))
    private var width by mutableStateOf(412.dp)
    private fun show(device: String?, tab: Tab) = rule.setContent { DoormanTheme(false) { Box(Modifier.requiredWidth(width).fillMaxHeight()) {
        Frame(on, now, Makers { File("src/main/assets/makers.bin").inputStream() }, {}, Around(), startTab = tab, startDevice = device) } } }

    @Test fun `a name being typed survives unfolding`() {
        show(d.mac, Tab.Door)
        rule.onNodeWithContentDescription("Rename").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Emma")
        rule.onNodeWithText("Name this device").assertExists()
        width = 700.dp; rule.waitForIdle()
        rule.onNodeWithText("Name this device").assertExists()
        rule.onNodeWithText("Emma").assertExists()
    }
    @Test fun `folding back and forth`() {
        show(d.mac, Tab.Door)
        rule.onNodeWithContentDescription("Rename").performClick()
        rule.onNode(hasSetTextAction()).performTextReplacement("Emma")
        width = 700.dp; rule.waitForIdle(); width = 412.dp; rule.waitForIdle(); width = 700.dp; rule.waitForIdle()
        rule.onNodeWithText("Emma").assertExists()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("Back").performClick()
        rule.onNodeWithText("Settings").performClick()
        width = 412.dp; rule.waitForIdle()
        rule.onNodeWithText("Licences").assertExists()
        rule.onNodeWithText("Door").performClick(); rule.onNodeWithText("Who can join").assertExists()
        rule.onNodeWithText("Hotspot").performClick(); rule.onNodeWithText("Joining").assertExists()
    }
    @Test fun `an open question survives unfolding`() {
        show(null, Tab.Door)
        rule.onNodeWithText("No timer").performClick(); rule.onNodeWithText("Other").performScrollTo().performClick()
        rule.onNodeWithText("How long?").assertExists()
        width = 700.dp; rule.waitForIdle()
        rule.onNodeWithText("How long?").assertExists()
    }
}
