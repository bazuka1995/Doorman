package dev.doorman

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import android.view.WindowInsets
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import com.github.takahirom.roborazzi.captureScreenRoboImage
import dev.doorman.data.Makers
import dev.doorman.data.Prefs
import dev.doorman.hotspot.*
import dev.doorman.rules.*
import dev.doorman.ui.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

private const val MIN = 60_000L
private const val FOLDED = "w412dp-h915dp-420dpi"
private const val UNFOLDED = "w852dp-h883dp-390dpi"

/** The names of the tabs are also on the pages, and the next page may be there already, out of sight. */
fun SemanticsNodeInteractionsProvider.tab(name: String) = onNode(hasText(name) and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab))

/** Pictures of every screen, to look at (`recordRoborazziDebug`), and what a tap really asks the keeper. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = FOLDED, application = android.app.Application::class)
class ScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = Now(elapsed = 500 * MIN, wall = 1_767_110_400_000, boot = 1, day = "d", midnight = 1_767_139_200_000)
    private val makers = Makers { File("src/main/assets/makers.bin").inputStream() }
    private val laptop = Device("3c:06:30:11:22:01", Standing.Allowed, "Work laptop", "MacBook-Pro", "192.168.43.21", usedSession = 83 * MIN, usedToday = 100 * MIN, sessionLimit = 120, firstSeen = 1)
    private val phone = Device("da:a1:19:00:00:02", hostName = "Galaxy-S25", ip = "192.168.43.57", usedSession = 12 * MIN, usedToday = 12 * MIN, firstSeen = 2)
    private val bare = Device("3c:06:30:77:00:03", usedSession = 1000, usedToday = 1000, firstSeen = 3)
    private val asking = Device("f6:22:91:00:3f:a2", askedAt = now.wall - 5000)
    private val blocked = Device("ae:22:91:00:00:09", Standing.Blocked, hostName = "Unwanted-guest-with-quite-a-long-name-for-a-phone")
    private val tablet = Device("ae:22:91:00:00:08", Standing.Allowed, "Tablet", dayLimit = 60, usedToday = 60 * MIN)
    private val paused = Device("ae:22:91:00:00:07", Standing.Allowed, "TV", pausedUntil = now.wall + 9 * MIN)
    private val away = Device("ae:22:91:00:00:06", Standing.Allowed, "Old phone", dayLimit = 90)
    private val setup = Setup("Pretend hotspot", "correct horse", Security.Wpa2Wpa3, false, Band.G5, 0, 0, true, null)
    private val abilities = Abilities(true, 16, setOf(Security.Open, Security.Wpa2, Security.Wpa2Wpa3, Security.Wpa3), mapOf(Band.G2 to (1..11).toList(), Band.G5 to listOf(36, 40, 44, 48, 149, 153, 157, 161), Band.G6 to listOf(5, 21)), true)
    private val off = DoorState(Link.Ready, Power.Off, abilities = abilities, setup = setup)
    private val on = off.copy(power = Power.On, prefs = Prefs(timer = 120, commands = true, token = "k3v9x2ma7q"), book = Book(
        listOf(laptop, phone, bare, asking, blocked, tablet, paused, away).associateBy { it.mac }, true, setOf(laptop.mac, phone.mac, bare.mac),
        Tick(now.elapsed, 1), "d", Session(Tick(now.elapsed - 83 * MIN, 1), ends = now.elapsed + 37 * MIN),
    ))

    private val asked = mutableListOf<String>()
    private fun show(state: DoorState, tab: Tab = Tab.Door, device: String? = null, dark: Boolean = false, around: Around = Around()) {
        rule.setContent { DoormanTheme(dark) { Frame(state, now, makers, { asked += "act" }, around, startTab = tab, startDevice = device) } }
        rule.waitForIdle()
    }

    private fun shot(name: String) = rule.onRoot().captureRoboImage("build/outputs/roborazzi/$name.png")

    /** The whole length of a screen at once. */
    private fun long(name: String, state: DoorState, tab: Tab = Tab.Door, device: String? = null, dark: Boolean = false, around: Around = Around()) { show(state, tab, device, dark, around); shot(name) }

    @Test fun off() = long("off", off)
    @Test fun on() = long("on", on)
    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun onLong() = long("on-long", on)
    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun onLongDark() = long("on-long-dark", on, dark = true)
    @Test fun offDark() = long("off-dark", off, dark = true)
    @Test @Config(qualifiers = UNFOLDED) fun unfolded() = long("unfolded", on)
    @Test @Config(qualifiers = UNFOLDED) fun unfoldedDevice() = long("unfolded-device", on, device = laptop.mac, dark = true)
    @Test @Config(qualifiers = "w915dp-h412dp-420dpi") fun lyingDown() = long("lying-down", on)
    @Test @Config(qualifiers = "w412dp-h2600dp-420dpi", fontScale = 2f) fun large() = long("large", on)
    @Test @Config(qualifiers = "w412dp-h2600dp-420dpi", fontScale = 2f) fun largeDevice() = long("large-device", on, device = tablet.mac)
    @Test @Config(qualifiers = "w412dp-h1700dp-420dpi") fun device() = long("device", on, device = laptop.mac)
    @Test @Config(qualifiers = "w412dp-h1500dp-420dpi") fun deviceOver() = long("device-over", on.copy(book = on.book.copy(allowedOnly = false)), device = tablet.mac)
    @Test @Config(qualifiers = "w412dp-h1700dp-420dpi") fun hotspot() = long("hotspot", on, Tab.Hotspot)
    @Test @Config(qualifiers = "w412dp-h2600dp-420dpi", fontScale = 2f) fun hotspotLarge() = long("large-hotspot", on, Tab.Hotspot)
    @Test @Config(qualifiers = "w412dp-h1700dp-420dpi") fun settings() = long("settings", on, Tab.Settings, around = Around(awake = false, mayNotify = false))
    @Test fun noShizuku() = long("no-shizuku", DoorState(Link.NotInstalled))
    @Test fun stopped() = long("stopped", on.copy(link = Link.NotRunning, problem = Problem.CantControl))
    @Test fun restart() = long("needs-restart", on.copy(problem = Problem.NeedsRestart), dark = true)
    @Test fun nobody() = long("nobody", on.copy(book = Book(), prefs = Prefs()))

    @Test fun qr() {
        show(on); rule.onNodeWithText("QR code").performClick(); rule.waitForIdle()
        captureScreenRoboImage("build/outputs/roborazzi/qr.png")
        rule.onNode(hasText("correct horse") and hasAnyAncestor(isDialog())).assertExists()
    }

    @Test @Config(qualifiers = "w412dp-h2300dp-420dpi") fun taps() {
        show(on)
        rule.onNodeWithContentDescription("Hotspot").performClick(); assertEquals(1, asked.size)
        rule.onNodeWithText("Everyone").performScrollTo().performClick(); assertEquals(2, asked.size)
        rule.onNodeWithText("Allowed only").performClick(); assertEquals("it's that already", 2, asked.size)
        rule.onNodeWithText("Allow").performScrollTo().performClick(); assertEquals(3, asked.size)
        rule.onNodeWithText("Work laptop").performScrollTo().performClick()
        rule.onNodeWithText("Wi-Fi address").assertExists(); rule.onNodeWithText("Made by Apple").assertExists()
    }

    @Test fun `what was typed stays on another tab`() {
        show(on, Tab.Hotspot)
        rule.onNode(hasSetTextAction() and hasText("Pretend hotspot")).performTextReplacement("New name")
        rule.tab("Settings").performClick(); rule.tab("Hotspot").performClick(); rule.waitForIdle()
        rule.onNodeWithText("New name").assertExists()
        rule.onNodeWithText("Save and restart hotspot").performScrollTo().assertIsEnabled()
    }

    @Test fun `everything says what isn't done`() {
        val here = on.copy(link = Link.NotRunning, problem = Problem.CantControl, book = on.book.change(phone.mac) { it.copy(standing = Standing.Blocked) })
        show(here, device = phone.mac)
        rule.onNodeWithText("Blocked, but still connected").assertExists(); rule.onNodeWithText("Start Shizuku").assertExists()
        shot("blocked-later")
        rule.tab("Settings").performClick()
        rule.onNodeWithText("Hand back to Android", substring = true).performScrollTo().assertIsNotEnabled()
    }

    @Test fun `a named device doesn't vanish when it leaves`() {
        show(on.copy(book = Book(listOf(Device("ae:22:91:00:00:05", name = "Emma's phone", dayLimit = 60, lastSeen = 1)).associateBy { it.mac })))
        rule.onNodeWithText("Emma's phone").assertExists()
    }

    @Test fun `nothing is offered that the phone can't do`() {
        show(on.copy(abilities = abilities.copy(canRefuse = false)), device = phone.mac)
        rule.onNodeWithText("Block").assertDoesNotExist(); rule.onNodeWithText("Time limits").assertDoesNotExist()
    }

    @Test fun `it says that a device has to connect again`() {
        show(on.copy(said = Said("Now connect again on that device", now.elapsed)))
        rule.onNodeWithText("Now connect again on that device").assertExists(); shot("said")
    }

    @Test fun `swiping goes to the next page and back`() {
        show(on)
        rule.onRoot().performTouchInput { swipeLeft() }; rule.waitForIdle()
        rule.tab("Hotspot").assertIsSelected(); rule.onNodeWithText("Joining").assertIsDisplayed()
        rule.onRoot().performTouchInput { swipeLeft() }; rule.waitForIdle(); rule.tab("Settings").assertIsSelected()
        rule.onRoot().performTouchInput { swipeRight() }; rule.waitForIdle(); rule.tab("Hotspot").assertIsSelected()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
        rule.tab("Door").assertIsSelected(); rule.onNodeWithText("Who can join").assertIsDisplayed()
    }

    @Test fun `the lens can be dragged`() {
        show(on)
        rule.tab("Door").performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(width * 2f / 20, 0f), 30) }; advanceEventTime(200); up() }; rule.waitForIdle()
        rule.tab("Settings").assertIsSelected(); rule.onNodeWithText("On watch").assertIsDisplayed()
    }

    private fun insets(type: Int, px: Int) {
        rule.runOnUiThread { rule.activity.window.decorView.dispatchApplyWindowInsets(WindowInsets.Builder().setInsets(type, android.graphics.Insets.of(0, 0, 0, px)).setVisible(type, px > 0).build()) }
        rule.waitForIdle()
    }

    @Test fun `what's typed stays above the keyboard, which goes with its page`() {
        show(on.copy(link = Link.NotRunning, problem = Problem.NeedsRestart), Tab.Hotspot)
        val password = rule.onNode(hasSetTextAction() and hasText("Password", substring = true))
        password.performTouchInput { click(androidx.compose.ui.geometry.Offset(60f, 5f)) }
        insets(WindowInsets.Type.ime(), 900); password.performTextInput("x"); rule.waitForIdle()
        val box = password.fetchSemanticsNode().boundsInRoot
        assertTrue("$box", box.bottom <= rule.onRoot().fetchSemanticsNode().size.height - 900 + 1)
        rule.onNode(hasScrollToIndexAction()).performTouchInput { swipeLeft() }; rule.waitForIdle()
        rule.onNodeWithText("On watch").assertIsDisplayed(); password.assertIsNotFocused()
    }

    @Test fun `a tap beside the bar presses nothing behind it, but swipes work there`() {
        show(on, device = phone.mac); insets(WindowInsets.Type.navigationBars(), 63)
        rule.onNodeWithText("Forget this device").performScrollTo()
        repeat(6) {
            for (up in listOf(20f, 60f)) for (x in listOf(20f, 200f)) rule.onRoot().performTouchInput { click(androidx.compose.ui.geometry.Offset(x, height - up)) }
            rule.waitForIdle(); rule.onNodeWithText("Forget this device?").assertDoesNotExist()
            rule.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(500f, 1500f), androidx.compose.ui.geometry.Offset(500f, 1410f), 600) }
        }
        rule.tab("Door").performClick(); rule.waitForIdle()
        rule.onRoot().performTouchInput { swipe(androidx.compose.ui.geometry.Offset(900f, height - 30f), androidx.compose.ui.geometry.Offset(200f, height - 30f), 200) }; rule.waitForIdle()
        rule.tab("Hotspot").assertIsSelected()
    }

    @Test fun `arrow keys go from the page to the bar and back`() {
        lateinit var mode: InputModeManager
        rule.setContent { mode = LocalInputModeManager.current; DoormanTheme(false) { Frame(on, now, makers, {}, Around()) } }
        rule.runOnUiThread { mode.requestInputMode(InputMode.Keyboard) }
        fun press(k: Key) { rule.onRoot().performKeyInput { pressKey(k) }; rule.waitForIdle() }
        val bar = rule.tab("Door").fetchSemanticsNode().boundsInRoot
        var n = 0
        while (rule.onAllNodes(isFocused() and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab)).fetchSemanticsNodes().isEmpty()) {
            assertTrue("never at the bar", n++ < 40)
            press(Key.DirectionDown)
            rule.onAllNodes(isFocused()).fetchSemanticsNodes().filter { !it.isRoot && it.config.getOrNull(SemanticsProperties.Role) != Role.Tab }.forEach { assertTrue("behind the bar: ${it.boundsInRoot}", it.boundsInRoot.bottom <= bar.top) }
        }
        rule.tab("Door").assertIsFocused().assertIsSelected(); shot("focus")
        press(Key.DirectionRight); rule.tab("Hotspot").assertIsFocused(); rule.tab("Door").assertIsSelected()
        press(Key.DirectionUp); rule.tab("Hotspot").assertIsNotFocused(); rule.tab("Door").assertIsSelected()
    }

    /** TalkBack skips what's transparent, so the names of the other tabs have to be on the tabs themselves. */
    @Test fun `TalkBack hears the name of every tab`() {
        show(on)
        val view = (rule.onRoot().fetchSemanticsNode().root as androidx.compose.ui.platform.ViewRootForTest).view
        for (t in Tab.entries) { val id = rule.tab(t.label).fetchSemanticsNode().id; rule.runOnUiThread { val n = view.accessibilityNodeProvider.createAccessibilityNodeInfo(id)!!; assertEquals(t.label, n.text.toString()); assertTrue(n.isVisibleToUser) } }
    }

    @Test @Config(qualifiers = UNFOLDED) fun `a message doesn't cover the bar`() {
        show(on.copy(said = Said("Saved", now.elapsed)))
        assertTrue(rule.onNodeWithText("Saved").fetchSemanticsNode().boundsInRoot.bottom < rule.tab("Settings").fetchSemanticsNode().boundsInRoot.top)
    }

    @Test @Config(qualifiers = "ar-ldrtl-w412dp-h915dp-420dpi") fun `from right to left`() {
        show(on); shot("right-to-left")
        rule.tab("Door").performTouchInput { down(center); repeat(20) { moveBy(androidx.compose.ui.geometry.Offset(-width * 2f / 20, 0f), 30) }; advanceEventTime(200); up() }; rule.waitForIdle()
        rule.tab("Settings").assertIsSelected()
    }

    @Test fun `from a device to another tab`() {
        show(on, device = phone.mac)
        rule.tab("Settings").performClick(); rule.waitForIdle(); rule.onNodeWithText("On watch").assertIsDisplayed()
        rule.tab("Door").performClick(); rule.waitForIdle(); rule.onNodeWithText("Who can join").assertIsDisplayed()
    }

    /** What it looks like on its way. */
    @Test fun moving() {
        show(on); rule.mainClock.autoAdvance = false
        rule.tab("Settings").performClick()
        repeat(5) { rule.mainClock.advanceTimeBy(64); shot("moving-$it") }
    }

    @Test fun words() {
        assertEquals(listOf("0 min", "59 min", "1 h", "1 h 1 min"), listOf(0, 59, 60, 61).map(::minutes))
        assertEquals("1 min", left(1)); assertEquals("0 min", left(0)); assertEquals("0 min", time(59_999))
        assertEquals("""WIFI:T:WPA;S:A\;b\:c\"d;P:e\\f\,g123;H:true;;""", qrText("A;b:c\"d", "e\\f,g123", Security.Wpa2, true))
        assertEquals("WIFI:T:nopass;S:Cafe;;", qrText("Cafe", "x", Security.Open, false))
        assertEquals("WIFI:T:SAE;S:a;P:12345678;;", qrText("a", "12345678", Security.Wpa3, false))
        assertTrue(setup.copy(password = "short").wrong() != null); assertTrue(setup.copy(band = Band.G6).wrong() != null)
        assertTrue(setup.copy(name = "é".repeat(17)).wrong() != null); assertEquals(null, setup.wrong())
    }
}
