package dev.doorman

import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.core.graphics.ColorUtils
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.github.takahirom.roborazzi.captureRoboImage
import dev.doorman.data.Makers
import dev.doorman.hotspot.Power
import dev.doorman.island.IslandPage
import dev.doorman.rules.Book
import dev.doorman.rules.Device
import dev.doorman.rules.Now
import dev.doorman.rules.Standing
import dev.doorman.ui.Around
import dev.doorman.ui.DoormanTheme
import dev.doorman.ui.Frame
import dev.doorman.ui.LocalPaint
import dev.doorman.ui.LocalWallpaper
import dev.doorman.ui.Paint
import dev.doorman.ui.Tab
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The phone's colours, as Android would make them of wallpapers of a few colours. */
@RunWith(AndroidJUnit4::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [36], qualifiers = "w412dp-h915dp-420dpi", application = android.app.Application::class)
class ColoursTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val now = Now(100 * 60_000L, 1_767_110_400_000, 1, "2025-12-30", 1_767_139_200_000)
    private val makers = Makers { "".byteInputStream() }
    private fun state(prefs: dev.doorman.data.Prefs = dev.doorman.data.Prefs()): DoorState {
        val list = listOf(
            Device("aa:bb:cc:00:00:01", Standing.Allowed, "Work laptop", usedSession = 83 * 60_000L), Device("aa:bb:cc:00:00:02", Standing.Allowed, "Galaxy-S25", usedSession = 12 * 60_000L),
            Device("aa:bb:cc:00:00:03", Standing.Blocked, "Tablet"),
        )
        return DoorState(Link.Ready, power = Power.On, book = Book(list.associateBy { it.mac }, true, present = setOf(list[0].mac, list[1].mac)), prefs = prefs)
    }

    /** A phone with a wallpaper of this hue: the shades that Android would give by these names. */
    private class Wallpaper(base: Context, val hue: Float, val strength: Float) : ContextWrapper(base) {
        private val real = base.resources
        @Suppress("DEPRECATION")
        private val painted = object : Resources(real.assets, real.displayMetrics, real.configuration) {
            override fun getColor(id: Int, theme: Theme?) = shade(id) ?: super.getColor(id, theme)
        }
        override fun getResources(): Resources = painted
        private fun of(kind: String, tone: Float) = when (kind) {
            "accent1" -> ColorUtils.M3HCTToColor(hue, strength, tone); "accent2" -> ColorUtils.M3HCTToColor(hue, strength / 3, tone)
            "accent3" -> ColorUtils.M3HCTToColor((hue + 60) % 360, strength / 2, tone); "neutral1" -> ColorUtils.M3HCTToColor(hue, strength / 6, tone)
            else -> ColorUtils.M3HCTToColor(hue, strength / 5, tone)
        }
        private fun shade(id: Int): Int? {
            if (id ushr 24 != 1) return null
            val name = real.getResourceEntryName(id)
            Regex("system_(accent[123]|neutral[12])_(\\d+)").matchEntire(name)?.let { m -> val n = m.groupValues[2].toInt(); return of(m.groupValues[1], when (n) { 0 -> 100f; 10 -> 99f; 50 -> 95f; else -> 100f - n / 10f }) }
            return null
        }
        /** Material's own numbers: how light each role is, by day and in the dark. */
        fun scheme(dark: Boolean): ColorScheme {
            fun c(kind: String, l: Int, d: Int) = Color(of(kind, (if (dark) d else l).toFloat()))
            fun n(l: Int, d: Int) = c("neutral1", l, d)
            return (if (dark) darkColorScheme() else lightColorScheme()).copy(
                primary = c("accent1", 40, 80), onPrimary = c("accent1", 100, 20), primaryContainer = c("accent1", 90, 30), onPrimaryContainer = c("accent1", 30, 90),
                secondary = c("accent2", 40, 80), onSecondary = c("accent2", 100, 20), secondaryContainer = c("accent2", 90, 30), onSecondaryContainer = c("accent2", 30, 90),
                tertiary = c("accent3", 40, 80), onTertiary = c("accent3", 100, 20), tertiaryContainer = c("accent3", 90, 30), onTertiaryContainer = c("accent3", 30, 90),
                background = n(98, 6), onBackground = n(10, 90), surface = n(98, 6), onSurface = n(10, 90), surfaceVariant = c("neutral2", 90, 30), onSurfaceVariant = c("neutral2", 30, 80),
                surfaceBright = n(98, 24), surfaceDim = n(87, 6), surfaceContainerLowest = n(100, 4), surfaceContainerLow = n(96, 10), surfaceContainer = n(94, 12),
                surfaceContainerHigh = n(92, 17), surfaceContainerHighest = n(90, 22), outline = c("neutral2", 50, 60), outlineVariant = c("neutral2", 80, 30),
            )
        }
    }

    @Composable
    private fun Papered(hue: Float, strength: Float, content: @Composable () -> Unit) {
        val paper = remember(hue, strength) { Wallpaper(rule.activity, hue, strength) }
        CompositionLocalProvider(LocalContext provides paper, LocalWallpaper provides { _, dark -> paper.scheme(dark) }, content = content)
    }

    private fun colours(hue: Float, strength: Float, dark: Boolean): Pair<ColorScheme, Paint> {
        lateinit var c: ColorScheme; lateinit var p: Paint
        shown = { Papered(hue, strength) { DoormanTheme(dark, true) { c = MaterialTheme.colorScheme; p = LocalPaint.current } } }
        rule.waitForIdle()
        return c to p
    }
    private var shown by mutableStateOf<@Composable () -> Unit>({})

    @Test fun `everything can be read whatever the wallpaper is`() {
        rule.setContent { shown() }
        fun Color.on(back: Color) = ColorUtils.calculateContrast(toArgb(), back.toArgb())
        for (hue in listOf(10f, 60f, 110f, 180f, 265f, 340f)) for (strength in listOf(0f, 36f, 80f)) for (dark in listOf(false, true)) {
            val (c, p) = colours(hue, strength, dark); val at = "hue $hue, strength $strength, dark $dark"
            for (back in listOf(c.background, c.surfaceContainer)) {
                assertTrue(at, c.onSurface.on(back) > 7); assertTrue(at, c.onSurfaceVariant.on(back) > 4.5); assertTrue(at, c.primary.on(back) > 4.5); assertTrue(at, c.error.on(back) > 4.5)
            }
            assertTrue(at, Color.White.on(p.barTop) > 4.5); assertTrue(at, p.quiet.on(p.barTop) > 3); assertTrue(at, p.deep.on(Color.White) > 10)
            assertNotEquals("cards stand out, $at", c.background, c.surfaceContainer)
        }
    }

    @Test fun `the setting changes the colours at once`() {
        var s by mutableStateOf(state()); val seen = mutableListOf<Color>()
        rule.setContent { DoormanTheme(false, s.prefs.phoneColours) { seen += LocalPaint.current.leaf; Frame(s, now, makers, { s = s.copy(prefs = s.prefs.copy(phoneColours = !s.prefs.phoneColours)) }, Around(), startTab = Tab.Settings) } }
        rule.onNodeWithText("Use the phone's colours").performScrollTo().performClick(); rule.waitForIdle()
        assertEquals(dev.doorman.ui.Bottle, seen.last()); assertNotEquals(seen.first(), seen.last())
    }

    @Test fun `the app opens in the colour of its page`() = opens(false)
    @Test @Config(qualifiers = "+night") fun `and in the dark`() = opens(true)
    private fun opens(dark: Boolean) {
        lateinit var c: ColorScheme
        rule.setContent { DoormanTheme(dark, true) { c = MaterialTheme.colorScheme } }
        assertEquals(c.background.toArgb(), rule.activity.getColor(R.color.ground))
    }

    private fun picture(name: String, hue: Float, strength: Float, dark: Boolean, tab: Tab = Tab.Door) {
        rule.setContent { Papered(hue, strength) { DoormanTheme(dark, true) { Frame(state(), now, makers, {}, Around(), startTab = tab) } } }
        rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/colours-$name.png")
    }
    @Test fun rose() = picture("rose", 0f, 48f, false)
    @Test fun blueDark() = picture("blue-dark", 265f, 48f, true)
    @Test fun sand() = picture("sand", 75f, 30f, false, Tab.Settings)
    @Test fun grey() = picture("grey", 0f, 0f, false)
    @Test fun island() {
        rule.setContent { Papered(265f, 48f) { DoormanTheme(true, true) { Box(Modifier.width(380.dp).background(Color(0xFF101312)).padding(16.dp)) { IslandPage(state(), now, makers, false) {} } } } }
        rule.waitForIdle(); rule.onRoot().captureRoboImage("build/outputs/roborazzi/colours-island.png")
    }
}
