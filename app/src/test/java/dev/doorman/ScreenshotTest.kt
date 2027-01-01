package dev.doorman

import androidx.activity.ComponentActivity
import androidx.compose.ui.res.painterResource
import androidx.compose.material3.Icon
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import org.junit.Assert.assertNull
import com.sameerasw.island.sdk.IslandActionType
import com.sameerasw.island.sdk.IslandTone
import com.sameerasw.island.sdk.IslandSurfaceKey
import dev.doorman.island.CARD
import dev.doorman.island.PILL
import dev.doorman.island.hasPageFor
import dev.doorman.island.islandPayload
import dev.doorman.island.islandLine
import dev.doorman.island.IslandLink
import dev.doorman.island.IslandPage
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.Modifier
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.background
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

    private val guest = phone.copy(standing = Standing.Allowed, guestUntil = now.wall + 43 * MIN)
    private val past = on.copy(book = on.book.with(guest).copy(visits = listOf(
        Visit(tablet.mac, now.wall - 49 * 60 * MIN, now.wall - 48 * 60 * MIN), Visit("ae:22:91:00:00:01", now.wall - 27 * 60 * MIN, now.wall - 26 * 60 * MIN - 12 * MIN),
        Visit(laptop.mac, now.wall - 26 * 60 * MIN, now.wall - 22 * 60 * MIN), Visit(tablet.mac, now.wall - 200 * MIN, now.wall - 200 * MIN + 20_000), Visit(laptop.mac, now.wall - 83 * MIN), Visit(phone.mac, now.wall - 12 * MIN),
    )))
    @Test @Config(qualifiers = "w412dp-h1900dp-420dpi") fun guestDevice() { long("device-guest", past, device = phone.mac); rule.onNodeWithText("Guest for 43 min more, connected").assertExists() }
    @Test @Config(qualifiers = UNFOLDED) fun historyUnfolded() { show(past, dark = true); clear("History").performClick(); rule.waitForIdle(); shot("unfolded-history") }

    /** Scrolled to, and on to the end: just scrolled to, it can be behind the bar. */
    private fun clear(text: String) = rule.onNodeWithText(text).apply { performScrollTo(); rule.onRoot().performTouchInput { swipeUp(centerY, top) }; rule.waitForIdle() }

    @Test fun `the history leads to a device and back`() {
        show(past); clear("History").performClick(); rule.waitForIdle(); shot("history")
        rule.onNodeWithText("Yesterday").assertExists()
        rule.onAllNodesWithText("Work laptop")[0].performClick(); rule.waitForIdle(); rule.onNodeWithContentDescription("Rename").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
        clear("Clear history").performClick(); rule.waitForIdle(); assertEquals(0, asked.size)
        rule.onNodeWithText("Clear").performClick(); assertEquals(1, asked.size)
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle()
        rule.onNodeWithText("Hotspot is on").assertExists(); rule.tab("Door").assertIsSelected()
    }

    @Test fun `with Everyone nobody is called a guest`() {
        var s by mutableStateOf(past.copy(book = past.book.copy(allowedOnly = false)))
        rule.setContent { DoormanTheme(false) { Frame(s, now, makers, {}, Around(), startDevice = phone.mac) } }
        rule.onNodeWithText("Connected").assertExists(); rule.onNodeWithText("1 hour more").assertDoesNotExist(); rule.onNodeWithText("Always allow").assertExists()
        rule.runOnUiThread { rule.activity.onBackPressedDispatcher.onBackPressed() }; rule.waitForIdle(); rule.onNodeWithText("guest for", substring = true).assertDoesNotExist()
        s = past; rule.waitForIdle(); rule.onNodeWithText("12 min, guest for 43 min more").assertExists()
    }

    @Test fun `a guest whose time ended before Shizuku was back isn't called allowed`() {
        val late = Device(phone.mac, Standing.Allowed, "Emma", guestUntil = now.wall - MIN)
        show(DoorState(Link.NotRunning, book = Book(mapOf(late.mac to late), true)), device = late.mac); rule.onNodeWithText("Guest time is over, not here now").assertExists()
        rule.tab("Door").performClick(); rule.waitForIdle(); rule.onNodeWithText("Never connected").assertExists()
    }

    @Test @Config(qualifiers = UNFOLDED) fun `the arrow to the left goes to the door when unfolded`() {
        lateinit var mode: InputModeManager
        rule.setContent { mode = LocalInputModeManager.current; DoormanTheme(false) { Frame(on, now, makers, {}, Around(), startTab = Tab.Settings) } }
        rule.runOnUiThread { mode.requestInputMode(InputMode.Keyboard) }
        rule.onNodeWithText("Always on watch").requestFocus(); rule.waitForIdle(); rule.onRoot().performKeyInput { pressKey(Key.DirectionLeft) }; rule.waitForIdle()
        rule.tab("Settings").assertIsSelected(); rule.onNodeWithContentDescription("Hotspot").assertIsFocused()
    }

    @Test fun `without visits the history says so`() { show(off); clear("History").performClick(); rule.waitForIdle(); rule.onNodeWithText("Nobody has connected yet", substring = true).assertExists(); rule.onNodeWithText("Clear history").assertDoesNotExist(); shot("history-empty") }

    private fun island(name: String, state: DoorState, dark: Boolean = true, locked: Boolean = false) {
        rule.setContent { DoormanTheme(dark) { Box(Modifier.width(380.dp).background(if (dark) Color(0xFF101312) else Color(0xFFF3F4F2), RoundedCornerShape(36.dp)).padding(16.dp).testTag("island")) { IslandPage(state, now, makers, locked) { asked += "act" } } } }
        rule.waitForIdle(); rule.onNodeWithTag("island").captureRoboImage("build/outputs/roborazzi/island-$name.png")
    }
    @Test fun `the Island's page`() {
        island("on", past); rule.onNodeWithText("43 min left").assertExists()
        rule.onNodeWithText("+15 min").performClick(); rule.onNode(isToggleable()).performClick(); assertEquals(2, asked.size)
    }
    @Test fun `who wants to join can be let in from the Island`() {
        var s by mutableStateOf(on)
        rule.setContent { DoormanTheme(true) { IslandPage(s, now, makers, false) { asked += "act" } } }
        rule.onNodeWithText("Unknown device (3f:a2) wants to join").assertExists()
        rule.onNodeWithText("Allow").performClick(); assertEquals(1, asked.size)
        s = on.copy(book = on.book.with(asking.copy(standing = Standing.Allowed))); rule.waitForIdle()
        rule.onNodeWithText("Allow").assertDoesNotExist(); rule.onNodeWithText("Now connect again", substring = true).assertExists()
    }
    @Test fun islandAsking() = island("asking", on)
    @Test fun `on a locked phone the Island lets nobody in`() { island("locked-asking", on, locked = true); rule.onNodeWithText("wants to join", substring = true).assertDoesNotExist(); rule.onNodeWithText("Allow").assertDoesNotExist() }

    @Test fun `with the Island the lasting notification can go`() {
        var a by mutableStateOf(Around(island = IslandLink.Connected, watchNotice = { asked += "page" }))
        rule.setContent { DoormanTheme(false) { Frame(on, now, makers, {}, a, startTab = Tab.Settings) } }
        rule.onNodeWithText("Hide the lasting notification").performScrollTo().performClick(); assertEquals(listOf("page"), asked); shot("settings-island")
        a = a.copy(watchHidden = true); rule.waitForIdle(); rule.onNodeWithText("The lasting notification is hidden").assertExists()
        a = a.copy(mayNotify = false); rule.waitForIdle(); rule.onNodeWithText("The lasting notification is hidden").assertDoesNotExist(); rule.onNodeWithText("in the Island, without a sound", substring = true).assertExists()
        a = a.copy(island = IslandLink.NotInstalled); rule.waitForIdle(); rule.onNodeWithText("Without them, nobody is asked", substring = true).assertExists()
    }

    @Test fun `the door's two pictures`() {
        rule.setContent { Column(Modifier.background(Color(0xFF12463B)).testTag("doors")) { listOf(22, 96).forEach { size -> Row { listOf(false, true).forEach { Icon(painterResource(doorIcon(it)), null, Modifier.padding(12.dp).size(size.dp), Color.White) } } } } }
        rule.onNodeWithTag("doors").captureRoboImage("build/outputs/roborazzi/doors.png")
    }
    @Test fun islandLight() = island("light", past, dark = false)
    @Test fun islandOff() = island("off", off)
    @Test fun `the Island on a locked phone names nobody and changes nothing`() {
        island("locked", past, locked = true)
        rule.onNodeWithText("Work laptop").assertDoesNotExist(); rule.onNodeWithText("+15 min").assertDoesNotExist(); rule.onNodeWithText("3 devices connected").assertExists()
        rule.onNode(isToggleable()).assertIsNotEnabled()
    }
    @Test fun `the Island's card`() {
        val quiet = on.copy(book = on.book.with(asking.copy(askedAt = now.wall - 11 * MIN)))
        assertEquals("On, 3 devices, until " + clockTime(now.wall + 37 * MIN), islandLine(quiet, now)); assertEquals("1 device wants to join", islandLine(on, now))
        assertEquals("Off", islandLine(off, now))
        assertEquals("On, nobody", islandLine(on.copy(book = Book()), now)); assertEquals("Tap to start Shizuku", islandLine(on.copy(link = Link.NotRunning), now))
        assertNull(islandPayload(on.copy(link = Link.NotRunning), now).briefCards.single().pageHeightDp)
    }
    @Test fun `a pill while the hotspot is on`() {
        fun pill(s: DoorState) = islandPayload(s, now).items.singleOrNull()
        fun DoorState.words() = pill(this)!!.compact.mapNotNull { it.text }
        val quiet = on.copy(book = on.book.with(asking.copy(askedAt = now.wall - 11 * MIN)))
        assertNull(pill(off)); assertNull(pill(on.copy(power = Power.TurningOff)))
        assertEquals(listOf("3"), quiet.words()); assertEquals(IslandTone.ACCENT, pill(quiet)!!.compact.first().tone)
        assertEquals("nobody: only the door", emptyList<String>(), on.copy(book = Book()).words())
        assertEquals(listOf("Join?"), on.words()); assertEquals(IslandTone.ALERT, pill(on)!!.compact.first().tone)
        assertEquals(islandPayload(on, now).briefCards.single().pageHeightDp, pill(on)!!.expanded!!.heightDp)
        // Without Shizuku there's no page, so a tap opens Doorman.
        val stopped = pill(quiet.copy(link = Link.NotRunning))!!
        assertEquals(listOf(true, true, false), listOf(PILL, IslandSurfaceKey.brief(CARD), "other").map(on::hasPageFor))
        assertEquals(false, on.copy(link = Link.NotRunning).hasPageFor(PILL))
        assertNull(stopped.expanded); assertEquals(IslandActionType.OPEN_APP, stopped.interactions.onTap!!.type)
    }

    @Test fun `Tab goes to the page that's open`() {
        lateinit var mode: InputModeManager
        rule.setContent { mode = LocalInputModeManager.current; DoormanTheme(false) { Frame(on, now, makers, {}, Around()) } }
        rule.runOnUiThread { mode.requestInputMode(InputMode.Keyboard) }
        rule.tab("Hotspot").requestFocus(); rule.waitForIdle(); rule.onRoot().performKeyInput { pressKey(Key.Enter) }; rule.waitForIdle()
        rule.tab("Hotspot").assertIsSelected()
        rule.tab("Settings").requestFocus(); rule.waitForIdle(); rule.onRoot().performKeyInput { pressKey(Key.Tab) }; rule.waitForIdle()
        rule.tab("Hotspot").assertIsSelected(); rule.onNode(hasSetTextAction() and hasText("Pretend hotspot")).assertIsFocused()
    }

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

    private fun DoorState.glass(percent: Int) = copy(prefs = prefs.copy(glassBar = true, barOpacity = percent))
    @Test fun glassBar() = long("glass-bar", on.glass(40))
    @Test fun glassBarDark() = long("glass-bar-dark", on.glass(40), dark = true)
    @Test fun glassBarOver() { show(on.glass(40)); rule.onRoot().performTouchInput { swipe(center, center.copy(y = centerY - 170f), 800) }; rule.waitForIdle(); shot("glass-bar-over") }
    /** In the middle, as the lens must show the bar there as well as at its ends. */
    @Test fun glassBarMiddle() = long("glass-bar-middle", on.glass(40), Tab.Hotspot)
    @Test fun glassBarClear() = long("glass-bar-0", on.glass(0))
    @Test fun glassBarFull() = long("glass-bar-90", on.glass(90))
    @Test @Config(qualifiers = UNFOLDED) fun glassBarUnfolded() = long("unfolded-glass-bar", on.glass(40))

    @Test fun `the see-through bar has a slider for how solid it is`() {
        show(on, Tab.Settings); rule.onNodeWithText("See-through bar").performScrollTo().performClick(); assertEquals(1, asked.size)
        rule.onNodeWithContentDescription("Opacity of the bar").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w412dp-h1900dp-420dpi") fun glassBarSettings() {
        long("settings-glass-bar", on.glass(40), Tab.Settings)
        rule.onNodeWithContentDescription("Opacity of the bar").performTouchInput { swipe(center.copy(x = width * .44f), centerRight, 400) }; rule.waitForIdle(); assertEquals("a step at a time", 5, asked.size)
        rule.onNodeWithText("90%").assertExists()
    }

    /** From 0 to [to], as the pager slides there. How far it shot past, and when it stood still. */
    private fun flight(to: Int): Pair<Float, Float> {
        val f = Follower(0f); val damping = bounce(to.toFloat()); var t = 0f; var most = 0f
        while (!f.isAt(to.toFloat())) { t += .008f; f.follow(to * (1 - (1 + 38 * t) * kotlin.math.exp(-38 * t)).coerceAtMost(1f).let { if (it > .9999f) 1f else it }, .008f, false, damping, 16f); most = maxOf(most, f.value - to); assertTrue(t < 3) }
        return most to t
    }

    @Test fun `the lens shoots a little past its place and settles`() {
        val (near, time) = flight(1); assertTrue("$near", near in .1f..(.2f)); assertTrue("$time", time in .5f..1.3f)
        val (far, _) = flight(5); assertTrue("$far", far in .1f..(.3f))
        val still = Follower(0f); still.follow(2f, .008f, true, .5f, 16f); assertTrue("without animations it's there at once", still.isAt(2f))
    }

    @Test fun askEveryTime() {
        val each = on.copy(book = on.book.copy(askAlways = true, devices = on.book.devices + (away.mac to away.copy(askedAt = now.wall - 5000))))
        show(each); assertEquals(setOf(asking.mac, away.mac), each.waiting(now).map { it.mac }.toSet())
        rule.onNodeWithText("Ask every time").performScrollTo().performClick(); assertEquals(1, asked.size); shot("ask-every-time")
    }

    /** What it looks like on its way. */
    @Test fun moving() {
        show(on); rule.mainClock.autoAdvance = false
        rule.tab("Settings").performClick()
        repeat(10) { rule.mainClock.advanceTimeBy(80); shot("moving-$it") }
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
