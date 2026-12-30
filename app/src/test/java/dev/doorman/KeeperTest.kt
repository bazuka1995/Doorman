package dev.doorman

import dev.doorman.data.Store
import dev.doorman.hotspot.*
import dev.doorman.rules.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

private const val A = "aa:00:00:00:00:01"
private const val B = "aa:00:00:00:00:02"
private const val MIN = 60_000L

/** Behaves as the checks of Android 17's source found the real one to: a pending change of settings makes it ignore the lists. */
private class FakeHotspot : Hotspot {
    var send: (HotspotEvent) -> Unit = {}
    var connects = 0; var starts = 0; var stops = 0
    var saved = Lists(false, emptySet(), emptySet())
    var writes = mutableListOf<Lists>()
    var now = Setup("Pixel", "correct horse", Security.Wpa2, false, Band.G5, 0, 0, true, null)
    var running: Setup? = null
    var here = setOf<String>()
    var result = StartResult.Started
    var gone = false
    var stuck = false

    private fun check() { if (gone) throw IllegalStateException("binder haven't been received") }
    override fun connect(onEvent: (HotspotEvent) -> Unit) { check(); connects++; send = onEvent }
    override suspend fun start(): StartResult { check(); starts++; if (result == StartResult.Started) switch(true); return result }
    override fun stop() { check(); stops++; if (!stuck) switch(false) }
    override fun setup() = check().let { now }
    override fun lists() = check().let { saved }
    override fun write(lists: Lists): Boolean {
        check(); require(lists.allowed.none { it in lists.blocked })
        saved = lists; writes += lists
        if (running != null && !now.needsRestart(running!!)) enforce()
        return true
    }
    override fun write(setup: Setup) = check().let { now = setup; true }
    private fun enforce() { val stay = here.filter(::welcome).toSet(); if (stay != here) join(stay) }
    private fun welcome(mac: String) = mac !in saved.blocked && (!saved.allowedOnly || mac in saved.allowed)
    fun switch(on: Boolean) {
        running = if (on) now else null
        if (!on) here = emptySet()
        send(HotspotEvent.PowerIs(if (on) Power.On else Power.Off))
    }
    fun join(all: Set<String>) { here = all; send(HotspotEvent.Present(all)) }
    fun tries(mac: String) = when {
        mac in saved.blocked -> Unit
        saved.allowedOnly && mac !in saved.allowed -> send(HotspotEvent.TurnedAway(mac, false))
        else -> join(here + mac)
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class KeeperTest {
    @get:Rule val dir = TemporaryFolder()

    private val out = object : Outside {
        var alarm: Long? = null; val asked = mutableListOf<String>(); val told = mutableListOf<Problem?>(); var watching = false
        override fun wakeAt(elapsed: Long?) { alarm = elapsed }
        override fun ask(device: Device) { asked += device.mac }
        override fun stopAsking(mac: String) {}
        override fun tell(problem: Problem?) { told += problem }
        override fun watch(on: Boolean) { watching = on }
    }

    private fun door(can: Boolean = true, hotspot: FakeHotspot = FakeHotspot(), test: suspend TestScope.(Keeper, FakeHotspot) -> Unit) = runTest {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val keeper = Keeper(hotspot, Store(dir.root), { now() }, scope, out)
        keeper.onLink(Link.Ready); settled()
        hotspot.send(HotspotEvent.PowerIs(Power.Off)); hotspot.send(HotspotEvent.Can(Abilities(canRefuse = can, maxDevices = 10))); settled()
        try { test(keeper, hotspot) } finally { scope.cancel() }
    }

    /** Both clocks go with the test's own time. The day began just then. */
    private fun TestScope.now() = Now(testScheduler.currentTime + 5 * MIN, testScheduler.currentTime + MIN, 1, "d", 1440 * MIN)
    private fun TestScope.settled() = testScheduler.runCurrent()
    private fun TestScope.wait(ms: Long) { testScheduler.advanceTimeBy(ms); testScheduler.runCurrent() }

    @Test fun `allowed only keeps those who are in, and asks about others once`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); settled()
        k.allowedOnly(true); settled()
        assertEquals("in one go, or it would be dropped", listOf(Lists(true, setOf(A), emptySet())), h.writes)
        h.tries(B); settled()
        assertEquals(listOf(B), out.asked)
        k.notNow(B); settled(); h.tries(B); settled()
        assertEquals("quiet for a while", 1, out.asked.size)
        wait(11 * MIN); h.tries(B); settled()
        assertEquals(2, out.asked.size)
        k.allow(B); settled(); h.tries(B); settled()
        assertEquals(setOf(A, B), h.here)
    }

    @Test fun `block, pause and time are really done`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A, B)); settled()
        k.block(A); settled()
        assertEquals(setOf(B), h.here)
        k.pause(B, 15); settled()
        assertEquals(emptySet<String>(), h.here)
        wait(15 * MIN + 1000)
        assertEquals("the pause ended", setOf(A), h.saved.blocked)
        h.tries(B); settled(); k.limits(B, 30, null); settled()
        wait(29 * MIN); assertTrue(B in h.here)
        wait(MIN + 1000); assertFalse(B in h.here)
        k.moreTime(B, 15); settled(); h.tries(B); settled()
        assertTrue(B in h.here)
        wait(15 * MIN + 1000); assertFalse("and only that much", B in h.here)
        k.unblock(A); settled(); assertEquals(setOf(B), h.saved.blocked)
        assertNull(k.state.value.problem)
    }

    @Test fun `two changes at once are both kept`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); settled(); k.allowedOnly(true); k.limits(A, 1, null); settled()
        wait(MIN - 1); k.allow(B); wait(1000)
        assertEquals(Lists(true, setOf(B), setOf(A)), h.saved)
    }

    @Test fun `a refused device that stays is told about, and a restart helps`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); settled()
        h.now = h.now.copy(password = "changed elsewhere") // in Android's own settings
        k.block(A); wait(5000); assertNull(k.state.value.problem)
        wait(2000); assertEquals(Problem.NeedsRestart, k.state.value.problem)
        k.restart(); settled()
        assertEquals(2, h.starts); assertTrue(k.state.value.on); assertNull(k.state.value.problem)
    }

    @Test fun `new settings restart the hotspot only if they must`() = door { k, h ->
        k.turnOn(); settled()
        k.saveSetup(h.now.copy(maxDevices = 3)); settled(); assertEquals(1, h.starts)
        k.timer(60); wait(10 * MIN)
        k.saveSetup(h.now.copy(password = "another one")); settled()
        assertEquals(2, h.starts); assertTrue(k.state.value.on); assertEquals("another one", h.running!!.password)
        assertEquals("the timer goes on", 65 * MIN, k.state.value.book.session!!.ends!!)
        assertFalse(k.state.value.busy)
    }

    @Test fun `lists changed elsewhere are put right when it comes on`() = door { k, h ->
        k.block(A); settled(); h.saved = Lists(true, emptySet(), emptySet())
        h.switch(true); settled()
        assertEquals(Lists(false, emptySet(), setOf(A)), h.saved)
    }

    @Test fun `nothing is written if the phone can't refuse single devices`() = door(can = false) { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); k.block(A); k.allowedOnly(true); settled()
        assertEquals(emptyList<Lists>(), h.writes)
    }

    @Test fun `without Shizuku it says so, and catches up after`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); k.limits(A, 10, null); k.timer(60); settled()
        h.gone = true; k.onLink(Link.NotRunning); settled()
        assertEquals(Problem.CantControl, k.state.value.problem); assertNull(out.alarm)
        wait(20 * MIN); assertTrue(A in h.here)
        h.gone = false; k.onLink(Link.Ready); settled()
        assertFalse(A in h.here); assertNull(k.state.value.problem)
        h.gone = true; k.onLink(Link.NotRunning); wait(60 * MIN); assertEquals(0, h.stops)
        h.gone = false; k.onLink(Link.Ready); settled(); assertEquals(Power.Off, k.state.value.power)
    }

    @Test fun `the timer switches off, and counts for the next session too`() = door { k, h ->
        k.timer(30); k.turnOn(); settled()
        assertEquals(35 * MIN, out.alarm)
        k.moreSession(15); settled()
        wait(44 * MIN); assertTrue(k.state.value.on)
        wait(MIN + 1000); assertFalse(k.state.value.on)
        wait(10 * MIN); k.turnOn(); settled()
        assertEquals("30 minutes again", now().elapsed + 30 * MIN, out.alarm)
    }

    @Test fun `a hotspot that won't stop isn't asked every second`() = door { k, h ->
        k.timer(1); k.turnOn(); settled(); h.stuck = true
        wait(5 * MIN)
        assertEquals(1, h.stops); assertEquals(Problem.CantStop, k.state.value.problem); assertFalse(k.state.value.busy)
    }

    @Test fun `a start that fails says why`() = door { k, h ->
        h.result = StartResult.Refused; k.turnOn(); settled()
        assertEquals(Problem.StartRefused, k.state.value.problem); assertFalse(k.state.value.busy)
        h.result = StartResult.Started; k.turnOn(); settled()
        assertNull(k.state.value.problem)
    }

    @Test fun `what another app set is kept`() {
        val h = FakeHotspot().apply { saved = Lists(true, setOf(A), setOf(B)) }
        door(hotspot = h) { k, _ ->
            assertEquals(Lists(true, setOf(A), setOf(B)), h.saved)
            k.handBack(); settled()
            assertEquals(Lists(false, emptySet(), emptySet()), h.saved)
        }
    }

    @Test fun `it all survives the app being ended`() {
        val h = FakeHotspot()
        door(hotspot = h) { k, _ -> k.turnOn(); settled(); h.join(setOf(A)); k.limits(A, 30, null); k.rename(A, " Laptop "); settled(); wait(10 * MIN); k.wake(); settled() }
        door(hotspot = h) { k, _ ->
            val d = k.state.value.book.devices[A]!!
            assertEquals("Laptop", d.name); assertEquals(10 * MIN, d.usedSession)
        }
    }

    @Test fun `who left while the app was away gets no time for it`() = runTest {
        val h = FakeHotspot(); val out = this@KeeperTest.out
        fun keeper(at: Long) = Keeper(h, Store(dir.root), { now().copy(elapsed = at) }, CoroutineScope(StandardTestDispatcher(testScheduler)), out)
        keeper(MIN).run { onLink(Link.Ready); settled(); h.send(HotspotEvent.PowerIs(Power.On)); h.join(setOf(A, B)); settled() }
        keeper(31 * MIN).run {
            onLink(Link.Ready); settled(); rename(B, "Tablet"); settled()
            h.send(HotspotEvent.PowerIs(Power.On)); h.send(HotspotEvent.Can(Abilities(canRefuse = true))); h.join(setOf(B)); settled()
            assertEquals(0L, state.value.book.devices[A]!!.usedSession); assertEquals(30 * MIN, state.value.book.devices[B]!!.usedSession)
        }
    }

    @Test fun `on watch only while it's on, unless always`() = door { k, h ->
        k.turnOn(); settled(); assertTrue(out.watching)
        h.switch(false); settled(); assertTrue("it may be restarting", out.watching)
        wait(21_000); assertFalse(out.watching)
        k.alwaysOnWatch(true); settled(); assertTrue(out.watching)
    }

    @Test fun `full is no question`() = door { k, h ->
        k.turnOn(); settled(); h.send(HotspotEvent.TurnedAway(B, true)); settled()
        assertEquals(Problem.Full, k.state.value.problem); assertEquals(emptyList<String>(), out.asked)
    }
}
