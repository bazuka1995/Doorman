package dev.doorman

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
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

/** Pictures of every screen, to look at (`recordRoborazziDebug`), and what a tap really asks the keeper. */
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
        rule.onNodeWithText("correct horse").assertExists()
    }

    @Test fun taps() {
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
        rule.onNodeWithText("Pretend hotspot").performTextReplacement("New name")
        rule.onNodeWithText("Settings").performClick(); rule.onNodeWithText("Hotspot").performClick()
        rule.onNodeWithText("New name").assertExists()
        rule.onNodeWithText("Save and restart hotspot").performScrollTo().assertIsEnabled()
    }

    @Test fun `everything says what isn't done`() {
        val here = on.copy(link = Link.NotRunning, problem = Problem.CantControl, book = on.book.change(phone.mac) { it.copy(standing = Standing.Blocked) })
        show(here, device = phone.mac)
        rule.onNodeWithText("Blocked, but still connected").assertExists(); rule.onNodeWithText("Start Shizuku").assertExists()
        shot("blocked-later")
        rule.onNodeWithText("Settings").performClick()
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
