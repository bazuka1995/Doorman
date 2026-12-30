package dev.doorman

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.doorman.hotspot.*
import dev.doorman.rules.Lists
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

/** Robolectric runs Android's real classes here, so a name or a rule that's wrong shows without a phone. */
@RunWith(AndroidJUnit4::class)
@Config(sdk = [33, 36], application = android.app.Application::class)
class SystemHotspotTest {
    private fun cls(name: String) = Class.forName(name)
    private fun config() = cls("android.net.wifi.SoftApConfiguration\$Builder").getConstructor().newInstance().run {
        call("setSsid", "Pixel"); call("setPassphrase", "correct horse", 1); call("setBand", 3); call("build")!!
    }

    private val one = "aa:bb:cc:00:00:01"
    private val two = "aa:bb:cc:00:00:02"

    @Test fun `what Doorman calls exists`() {
        fun has(type: String, name: String, vararg params: String) = assertTrue("$type.$name", cls(type).methods.any {
            it.name == name && it.parameterTypes.map { p -> p.name } == params.toList()
        })
        val wm = "android.net.wifi.WifiManager"; val tm = "android.net.TetheringManager"; val ex = "java.util.concurrent.Executor"
        has(wm, "getSoftApConfiguration"); has(wm, "setSoftApConfiguration", "android.net.wifi.SoftApConfiguration")
        has(wm, "registerSoftApCallback", ex, "$wm\$SoftApCallback"); has(wm, "isBridgedApConcurrencySupported")
        has(tm, "startTethering", "$tm\$TetheringRequest", ex, "$tm\$StartTetheringCallback"); has(tm, "stopTethering", "int")
        has(tm, "registerTetheringEventCallback", ex, "$tm\$TetheringEventCallback")
        cls(tm).getDeclaredConstructor(android.content.Context::class.java, java.util.function.Supplier::class.java)
        assertTrue(cls(wm).declaredConstructors.any { it.parameterCount >= 2 && it.parameterTypes[1].name == "android.net.wifi.IWifiManager" })
        cls("android.net.wifi.IWifiManager\$Stub").getMethod("asInterface", android.os.IBinder::class.java)
        for (n in listOf("getMacAddress")) { has("android.net.wifi.WifiClient", n); has("android.net.TetheredClient", n) }
        has("android.net.TetheredClient", "getAddresses"); has("android.net.TetheredClient", "getTetheringType")
        has("android.net.TetheredClient\$AddressInfo", "getHostname"); has("android.net.TetheredClient\$AddressInfo", "getAddress")
        has("android.net.wifi.SoftApCapability", "areFeaturesSupported", "long"); has("android.net.wifi.SoftApCapability", "getSupportedChannelList", "int")
        has("android.net.wifi.SoftApCapability", "getMaxSupportedClients")
        for (n in listOf("onStateChanged", "onConnectedClientsChanged", "onCapabilityChanged", "onBlockedClientConnecting"))
            assertTrue(n, cls("$wm\$SoftApCallback").methods.any { it.name == n })
        assertTrue(cls("$tm\$TetheringEventCallback").methods.any { it.name == "onClientsChanged" })
        assertEquals(setOf("onTetheringStarted", "onTetheringFailed"), cls("$tm\$StartTetheringCallback").declaredMethods.map { it.name }.toSet())
        cls("$tm\$TetheringRequest\$Builder").getConstructor(Int::class.java).newInstance(0).call("build")
    }

    @Test fun `lists go in and out, and leave the rest alone`() {
        val before = config()
        val after = withLists(before, Lists(true, setOf(one), setOf(two)))
        assertEquals(Lists(true, setOf(one), setOf(two)), readLists(after))
        assertEquals(readSetup(before), readSetup(after))
        assertArrayEquals(before.call("getBands") as IntArray, after.call("getBands") as IntArray)
        assertEquals("handing back", readLists(before), readLists(withLists(after, Lists(false, emptySet(), emptySet()))))
    }

    @Test fun `a device on both lists is refused, not an error`() {
        assertEquals(Lists(true, emptySet(), setOf(one)), readLists(withLists(config(), Lists(true, setOf(one), setOf(one)))))
    }

    @Test fun `settings go in and out`() {
        val config = withLists(config(), Lists(false, emptySet(), setOf(two)))
        val old = readSetup(config)
        assertEquals("Pixel", old.name); assertEquals("correct horse", old.password); assertEquals(Band.G5, old.band)
        for (new in listOf(
            old.copy(name = "Café", hidden = true), old.copy(password = "another one"), old.copy(security = Security.Open, password = ""),
            old.copy(security = Security.Wpa3), old.copy(band = Band.G2, channel = 6), old.copy(band = Band.G2), old.copy(band = Band.Both),
            old.copy(maxDevices = 3, autoOff = false), old.copy(autoOffMinutes = 5),
        )) {
            val after = withSetup(config, new)
            assertEquals(new.toString(), new, readSetup(after))
            assertEquals(readLists(config), readLists(after))
        }
        val both = withSetup(config, old.copy(band = Band.Both))
        assertEquals("back to one band", Band.G5, readSetup(withSetup(both, old)).band)
        assertEquals("back to the phone's own time", null, readSetup(withSetup(withSetup(config, old.copy(autoOffMinutes = 5)), old)).autoOffMinutes)
    }

    @Test fun `the same settings again change nothing at all`() {
        val c = config()
        assertEquals(c, withSetup(c, readSetup(c)))
    }

    @Test fun `only some changes need a restart`() {
        val s = readSetup(config())
        assertFalse(s.copy(maxDevices = 2, autoOff = false, autoOffMinutes = 1).needsRestart(s))
        assertTrue(s.copy(hidden = true).needsRestart(s)); assertTrue(s.copy(channel = 36).needsRestart(s))
    }

    @Test fun `no name or password in a log`() = assertFalse(readSetup(config()).toString().contains(Regex("Pixel|horse")))
}
