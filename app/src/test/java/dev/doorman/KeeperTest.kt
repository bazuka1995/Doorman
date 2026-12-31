package dev.doorman

import dev.doorman.data.Store
import dev.doorman.hotspot.*
import dev.doorman.rules.*
import dev.doorman.ui.waiting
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
    var slowStop = false
    var broken: Throwable? = null // in starting and stopping
    var brokenLists: Throwable? = null
    var refusesLists = false

    private fun check() { if (gone) throw IllegalStateException("binder haven't been received") }
    override fun connect(onEvent: (HotspotEvent) -> Unit) { check(); connects++; send = onEvent }
    override suspend fun start(): StartResult { check(); starts++; broken?.let { throw it }; if (result == StartResult.Started) switch(true); return result }
    override fun stop() { check(); stops++; broken?.let { throw it }; if (!stuck && !slowStop) switch(false) }
    override fun setup() = check().let { now }
    override fun lists() = check().let { saved }
    override fun write(lists: Lists): Boolean {
        check(); brokenLists?.let { throw it }; require(lists.allowed.none { it in lists.blocked })
        if (refusesLists) return false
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
    /** Ends with the test. A keeper looks again every 10 minutes, for ever. */
    private fun TestScope.aside() = CoroutineScope(backgroundScope.coroutineContext + SupervisorJob(backgroundScope.coroutineContext[kotlinx.coroutines.Job]))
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

    @Test fun `asking every time asks again once a device has left`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); settled()
        h.tries(A); settled(); assertEquals(listOf(A), out.asked)
        k.allow(A); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here)
        wait(60 * MIN); assertEquals("it stays for as long as it likes", setOf(A), h.here)
        h.join(emptySet()); settled(); assertEquals(emptySet<String>(), h.saved.allowed)
        assertTrue("not at the door until it tries", k.state.value.waiting(now()).isEmpty())
        h.tries(A); settled(); assertEquals(emptySet<String>(), h.here); assertEquals(listOf(A, A), out.asked)
        assertEquals(listOf(A), k.state.value.waiting(now()).map { it.mac })
        k.allow(A); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here); assertNull(k.state.value.problem)
    }

    @Test fun `asking every time also asks about those who were always allowed`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.allow(A); k.allow(B); settled(); h.join(setOf(A)); settled()
        k.askAlways(true); settled(); assertEquals("whoever is in stays", setOf(A), h.here); assertEquals(setOf(A), h.saved.allowed)
        h.tries(B); settled(); assertEquals(listOf(B), out.asked); assertEquals(setOf(A), h.here)
        k.askAlways(false); settled(); h.tries(B); settled(); assertEquals("as it was before", setOf(A, B), h.here)
    }

    @Test fun `an answer that isn't used runs out`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); settled(); h.tries(A); settled(); k.allow(A); settled()
        wait(4 * MIN); assertEquals(setOf(A), h.saved.allowed)
        wait(MIN + 1000); assertEquals(emptySet<String>(), h.saved.allowed)
        h.tries(A); settled(); assertEquals(2, out.asked.size)
    }

    @Test fun `asking every time doesn't ask about a restart of the hotspot`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); k.allow(A); settled(); h.join(setOf(A)); settled()
        h.send(HotspotEvent.PowerIs(Power.TurningOff)); h.join(emptySet()); settled(); h.switch(false); settled() // they leave first, then it's off
        wait(10_000); h.switch(true); settled(); h.tries(A); settled()
        assertEquals(setOf(A), h.here); assertEquals(emptyList<String>(), out.asked)
        h.switch(false); settled(); wait(3 * MIN); h.switch(true); settled(); h.tries(A); settled()
        assertEquals("another evening", listOf(A), out.asked); assertEquals(emptySet<String>(), h.here)
    }

    @Test fun `with asking every time a guest comes and goes for the hour, and is then out`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); settled(); h.tries(A); settled(); k.guest(A, 60); settled(); h.tries(A); settled()
        h.join(emptySet()); settled(); wait(20 * MIN); h.tries(A); settled(); assertEquals(setOf(A), h.here); assertEquals(1, out.asked.size)
        wait(41 * MIN); assertEquals(emptySet<String>(), h.here); assertNull(k.state.value.problem)
        h.tries(A); settled(); assertEquals(2, out.asked.size)
    }

    @Test fun `once let in isn't let in for good when asking stops`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); k.allow(A); k.allow(B); settled(); h.join(setOf(A, B)); settled()
        h.join(setOf(B)); settled(); k.askAlways(false); settled()
        assertEquals("only who's here", setOf(B), h.saved.allowed); assertEquals(setOf(B), h.here)
        h.tries(A); settled(); assertEquals(listOf(A), out.asked)
    }

    @Test fun `with asking every time a device that gets more time may come back`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); k.allow(A); k.limits(A, 10, null); settled(); h.join(setOf(A)); settled()
        wait(10 * MIN + 1000); assertEquals(emptySet<String>(), h.here)
        k.moreTime(A, 15); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here)
        k.pause(A, null); settled(); assertEquals(emptySet<String>(), h.here)
        k.resume(A); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here); assertEquals(emptyList<String>(), out.asked)
    }

    @Test fun `asking every time drops nobody when Doorman comes back`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.askAlways(true); k.allow(A); settled()
        // It came in while Doorman was away, and the answer has run out since.
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val second = FakeHotspot().apply { saved = h.saved; running = now; here = setOf(A) }
        wait(1); val book = java.io.File(dir.root, "doorman.json").readText(); wait(20 * MIN); java.io.File(dir.root, "doorman.json").writeText(book)
        val again = Keeper(second, Store(dir.root), { now() }, scope, out)
        again.onLink(Link.Ready); second.send(HotspotEvent.Can(Abilities(canRefuse = true, maxDevices = 10))); second.send(HotspotEvent.PowerIs(Power.On)); settled()
        assertEquals("not before it's known who's here", setOf(A), second.here)
        second.send(HotspotEvent.Present(second.here)); settled()
        assertEquals(setOf(A), second.here); assertEquals(setOf(A), second.saved.allowed)
        scope.cancel()
    }

    @Test fun `asking every time does nothing with Everyone`() = door { k, h ->
        k.turnOn(); k.askAlways(true); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here)
        k.allowedOnly(true); settled(); assertEquals("whoever is in stays", setOf(A), h.here)
        h.join(emptySet()); settled(); h.tries(A); settled(); assertEquals(listOf(A), out.asked)
    }

    @Test fun `a guest is let in for an hour, and asks again after`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); settled(); h.tries(A); settled(); assertEquals(1, out.asked.size)
        k.guest(A, 60); settled(); h.tries(A); settled(); assertEquals(setOf(A), h.here)
        wait(30 * MIN); k.guest(A, 60); settled() // an hour more
        wait(89 * MIN); assertEquals(setOf(A), h.here)
        wait(MIN + 1000); assertEquals(emptySet<String>(), h.here); assertEquals(Lists(true, emptySet(), emptySet()), h.saved)
        assertNull(k.state.value.problem)
        h.tries(A); settled(); assertEquals(2, out.asked.size)
    }

    @Test fun `a guest can become a regular, or be blocked`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.guest(A, 60); k.guest(B, 60); settled(); h.join(setOf(A, B)); settled()
        k.allow(A); k.block(B); settled(); assertEquals(setOf(A), h.here)
        k.guest(A, 60); settled() // someone who's always allowed isn't turned into a guest
        wait(61 * MIN); assertEquals(setOf(A), h.here); assertEquals(Lists(true, setOf(A), setOf(B)), h.saved)
        k.guest(B, 60); settled(); h.tries(B); settled(); assertEquals("not blocked any more", setOf(A, B), h.here)
    }

    @Test fun `a guest's hour also ends while Doorman is away`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.guest(A, 60); settled(); h.join(setOf(A)); settled()
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        val second = FakeHotspot().apply { saved = h.saved; running = now; here = setOf(A) }
        wait(70 * MIN)
        val again = Keeper(second, Store(dir.root), { now() }, scope, out)
        again.onLink(Link.Ready); settled()
        second.send(HotspotEvent.Can(Abilities(canRefuse = true, maxDevices = 10))); second.send(HotspotEvent.PowerIs(Power.On)); second.send(HotspotEvent.Present(second.here)); settled()
        assertEquals(emptySet<String>(), second.here); assertEquals(emptySet<String>(), second.saved.allowed)
        scope.cancel()
    }

    @Test fun `asking for allowed only again doesn't keep a guest for good`() = door { k, h ->
        k.turnOn(); k.allowedOnly(true); k.guest(A, 60); settled(); h.join(setOf(A)); settled()
        k.onLink(Link.NotRunning); wait(61 * MIN); assertEquals(setOf(A), h.here)
        k.run(Command.AllowedOnly(true)); settled(); k.onLink(Link.Ready); settled()
        assertEquals(emptySet<String>(), h.saved.allowed); assertEquals(emptySet<String>(), h.here)
    }

    @Test fun `the history survives, can be emptied, and goes with a forgotten device`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A, B)); settled(); wait(30 * MIN)
        assertTrue("written down now and then", Store(dir.root).load().book.devices[A]!!.lastSeen >= 20 * MIN)
        h.join(setOf(B)); settled()
        assertEquals(k.state.value.book.visits, Store(dir.root).load().book.visits); assertEquals(2, k.state.value.book.visits.size)
        k.forget(A); settled(); assertEquals(listOf(B), k.state.value.book.visits.map { it.mac })
        k.clearHistory(); settled(); assertEquals("still here", 1, k.state.value.book.visits.size)
        h.join(emptySet()); settled(); k.clearHistory(); settled(); assertEquals(0, k.state.value.book.visits.size)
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
        fun keeper(at: Long) = Keeper(h, Store(dir.root), { now().copy(elapsed = at) }, aside(), out)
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

    @Test fun `after the timer it can be switched on again at once`() = door { k, h ->
        k.timer(30); k.turnOn(); settled(); wait(30 * MIN + 1000); assertFalse(k.state.value.on)
        wait(30_000); k.turnOn(); settled(); wait(10_000)
        assertTrue(k.state.value.on); assertEquals(1, h.stops)
        wait(30 * MIN); assertFalse("with its own 30 minutes", k.state.value.on)
    }

    @Test fun `a timer chosen or removed while it's off holds`() = door { k, _ ->
        k.turnOn(); settled(); k.turnOff(); settled(); k.timer(30); settled(); wait(60_000); k.turnOn(); settled()
        wait(29 * MIN); assertTrue(k.state.value.on); wait(MIN + 1000); assertFalse(k.state.value.on)
        wait(5 * MIN); k.turnOn(); settled(); k.turnOff(); settled(); k.timer(null); settled(); k.turnOn(); settled()
        wait(120 * MIN); assertTrue(k.state.value.on)
    }

    @Test fun `an old session doesn't end a new one`() {
        val h = FakeHotspot()
        for (openedOn in listOf(true, false)) runTest {
            fun keeper(at: Long) = Keeper(h, Store(dir.root), { now().copy(elapsed = at + testScheduler.currentTime) }, aside(), out)
            h.now = h.now.copy(); h.switch(false)
            keeper(MIN).run { onLink(Link.Ready); settled(); h.send(HotspotEvent.PowerIs(Power.Off)); timer(60); settled(); turnOn(); settled() }
            h.stops = 0
            keeper(600 * MIN).run {
                onLink(Link.Ready); settled(); h.send(HotspotEvent.PowerIs(if (openedOn) Power.On else Power.Off)); settled()
                if (!openedOn) { turnOn(); settled() }
                wait(MIN)
                assertTrue(state.value.on); assertEquals(0, h.stops); assertTrue(state.value.book.session!!.ends!! > 600 * MIN)
            }
        }
    }

    @Test fun `what fails says so, and is never tried without end`() = door { k, h ->
        h.broken = NoSuchMethodException("startTethering"); k.turnOn(); settled(); wait(60_000)
        assertEquals(Problem.Unfamiliar, k.state.value.problem); assertFalse(k.state.value.busy)
        h.broken = null; k.turnOn(); settled(); assertNull(k.state.value.problem); assertTrue(k.state.value.on)
        k.timer(30); settled(); h.broken = NoSuchMethodException("stopTethering"); wait(40 * MIN)
        assertEquals(1, h.stops); assertEquals(Problem.CantStop, k.state.value.problem)
    }

    @Test fun `lists that can't be written say so, and the rest goes on`() = door { k, h ->
        k.timer(30); k.turnOn(); settled(); h.join(setOf(A)); h.brokenLists = SecurityException("no"); k.block(A); settled()
        assertEquals(Problem.ListsNotSaved, k.state.value.problem)
        assertEquals("kept for later", Standing.Blocked, Store(dir.root).load().book.devices[A]!!.standing)
        h.brokenLists = null; h.refusesLists = true; k.wake(); wait(10_000); assertEquals(Problem.ListsNotSaved, k.state.value.problem)
        h.refusesLists = false; k.wake(); settled(); assertNull(k.state.value.problem); assertFalse(A in h.here)
        h.brokenLists = SecurityException("no"); k.unblock(A); wait(31 * MIN); assertFalse("the timer still works", k.state.value.on)
    }

    @Test fun `not being able to connect stays on screen`() = runTest {
        val h = object : Hotspot by FakeHotspot() { override fun setup(): Setup = throw NoSuchMethodException("getBands") }
        var send: (HotspotEvent) -> Unit = {}
        val k = Keeper(object : Hotspot by h { override fun connect(onEvent: (HotspotEvent) -> Unit) { send = onEvent } }, Store(dir.root), { now() }, aside(), out)
        k.onLink(Link.Ready); settled(); send(HotspotEvent.PowerIs(Power.Off)); settled(); assertEquals(Problem.Unfamiliar, k.state.value.problem)
        send(HotspotEvent.PowerIs(Power.On)); settled(); assertEquals(Problem.Unfamiliar, k.state.value.problem)
        k.onLink(Link.Ready); settled(); assertEquals(Problem.Unfamiliar, k.state.value.problem)
    }

    @Test fun `hand back needs Shizuku, and forgets only when it's done`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); h.send(HotspotEvent.Addresses(listOf(Address(A, "1.2.3.4", "MacBook")))); k.block(B); k.allowedOnly(true); settled()
        k.onLink(Link.NotRunning); k.handBack(); settled()
        assertEquals(Standing.Blocked, k.state.value.book.devices[B]!!.standing); assertEquals("Start Shizuku first", k.state.value.said!!.text)
        k.onLink(Link.Ready); settled(); h.refusesLists = true; k.handBack(); settled()
        assertTrue(k.state.value.book.allowedOnly); assertEquals(Problem.ListsNotSaved, k.state.value.problem)
        h.refusesLists = false; k.handBack(); settled()
        assertEquals(Lists(false, emptySet(), emptySet()), h.saved); assertEquals(setOf(A), k.state.value.book.devices.keys)
        assertEquals("MacBook", k.state.value.book.devices[A]!!.hostName); assertEquals(Standing.New, k.state.value.book.devices[A]!!.standing)
    }

    @Test fun `only who really stays counts, and it ends by itself`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A, B)); settled(); h.now = h.now.copy(password = "changed elsewhere")
        k.block(A); wait(5800); h.join(setOf(B)); settled(); k.block(B); wait(300)
        assertNull("B only just got blocked", k.state.value.problem)
        wait(6000); assertEquals(Problem.NeedsRestart, k.state.value.problem)
        k.dismissProblem(); settled(); k.rename(B, "Old"); wait(10_000); assertNull("answered already", k.state.value.problem)
        h.join(setOf(A, B)); wait(7000); assertEquals("but A is another", Problem.NeedsRestart, k.state.value.problem)
        h.join(emptySet()); settled(); assertNull(k.state.value.problem)
    }

    @Test fun `changing one limit keeps the time given on the other`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); k.limits(A, null, 10); settled(); wait(11 * MIN); assertFalse(A in h.here)
        k.moreTime(A, 30); settled(); assertEquals("Now connect again on that device", k.state.value.said!!.text)
        h.tries(A); settled(); wait(MIN); k.limits(A, 60, 10); settled(); assertTrue(A in h.here)
    }

    @Test fun `the timer alone is reason enough to say that Shizuku stopped`() = door { k, _ ->
        k.timer(60); k.turnOn(); settled(); k.onLink(Link.NotRunning); settled(); assertEquals(Problem.CantControl, k.state.value.problem)
    }

    @Test fun `after the phone restarted nobody is here`() = runTest {
        val h = FakeHotspot(); val scope = aside()
        Keeper(h, Store(dir.root), { now() }, scope, out).run { onLink(Link.Ready); settled(); h.switch(true); h.join(setOf(A)); settled() }
        val k = Keeper(h, Store(dir.root), { now().copy(boot = 2, elapsed = 1000) }, scope, out)
        k.onLink(Link.NotRunning); k.onBroadcast(Power.On); settled()
        assertEquals(emptyList<Device>(), k.state.value.connected); assertTrue(A in k.state.value.book.devices)
    }

    @Test fun `a failed save is tried again`() = door { k, _ ->
        val blocker = java.io.File(dir.root, "doorman.new.json").apply { delete(); mkdir() }
        k.block(A); wait(1000); blocker.delete(); wait(61_000)
        assertEquals(Standing.Blocked, Store(dir.root).load().book.devices[A]!!.standing)
    }

    @Test fun `a restart that takes long to stop still starts`() = door { k, h ->
        k.timer(60); k.turnOn(); settled(); h.slowStop = true; k.restart(); wait(13_000)
        assertEquals(Problem.CantStop, k.state.value.problem); assertEquals(61 * MIN + 4 * MIN, k.state.value.book.session!!.ends)
        h.switch(false); settled(); wait(1000)
        assertTrue(k.state.value.on); assertNull(k.state.value.problem); assertEquals(2, h.starts)
    }

    @Test fun `toggle waits to hear whether it's on`() = runTest {
        val h = FakeHotspot(); val k = Keeper(h, Store(dir.root), { now() }, aside(), out)
        k.onLink(Link.Ready); k.toggle(); settled(); h.switch(true); wait(1000)
        assertEquals(0, h.starts); assertEquals(1, h.stops)
    }

    // Doorman ended while the hotspot was on, and is started again.

    private val can = HotspotEvent.Can(Abilities(canRefuse = true, maxDevices = 10))

    private suspend fun TestScope.opened(h: Hotspot, test: suspend Keeper.() -> Unit) {
        val scope = CoroutineScope(StandardTestDispatcher(testScheduler) + SupervisorJob())
        try { Keeper(h, Store(dir.root), { now() }, scope, out).test() } finally { scope.cancel() }
    }

    /** What Android says right after connecting, in its order. */
    private fun TestScope.hears(h: FakeHotspot, power: Power = Power.On) {
        h.send(HotspotEvent.PowerIs(power)); h.send(HotspotEvent.Present(h.here)); h.send(can); settled()
    }

    @Test fun `the timer's alarm in a new process switches off`() = runTest {
        val h = FakeHotspot()
        opened(h) { onLink(Link.Ready); settled(); hears(h, Power.Off); timer(30); turnOn(); settled(); h.join(setOf(A)); settled() }
        wait(30 * MIN + 500)
        opened(h) { onLink(Link.Ready); settled(); hears(h); wake(); wait(MIN); assertEquals(1, h.stops); assertFalse(state.value.on) }
    }

    @Test fun `the time Doorman was away isn't used up in a new session`() = runTest {
        val h = FakeHotspot()
        opened(h) { onLink(Link.Ready); settled(); hears(h, Power.Off); timer(30); turnOn(); settled(); h.join(setOf(A)); limits(A, 60, null); settled() }
        wait(300 * MIN)
        opened(h) { onLink(Link.Ready); settled(); hears(h); wait(1000); assertNull(state.value.book.devices[A]!!.refusal(now())); assertEquals(setOf(A), h.here) }
    }

    @Test fun `allowed only from a closed app keeps those who are in`() {
        for (later in listOf(false, true)) runTest {
            dir.root.listFiles()!!.forEach { it.deleteRecursively() }
            val h = FakeHotspot(); h.here = setOf(A)
            if (later) opened(h) { onLink(Link.NotRunning); settled(); allowedOnly(true); wait(MIN) }
            opened(h) { onLink(Link.Ready); if (!later) allowedOnly(true); settled(); hears(h); assertEquals(setOf(A), h.here); assertTrue(h.saved.allowedOnly); assertEquals(setOf(A), h.saved.allowed) }
        }
    }

    @Test fun `but not those of a later session`() = runTest {
        val h = FakeHotspot()
        opened(h) { onLink(Link.Ready); allowedOnly(true); settled(); hears(h, Power.Off); turnOn(); settled(); h.join(setOf(A)); settled(); assertEquals(emptySet<String>(), h.saved.allowed) }
    }

    @Test fun `a timer from a closed app counts from now, or from the next time it's on`() {
        for (power in listOf(Power.On, Power.Off)) runTest {
            dir.root.listFiles()!!.forEach { it.deleteRecursively() }
            val h = FakeHotspot()
            opened(h) { onLink(Link.Ready); settled(); hears(h, Power.Off); turnOn(); settled() }
            wait(5 * MIN)
            opened(h) {
                onLink(Link.Ready); timer(60); settled(); hears(h, power); wait(30_000); turnOn(); settled()
                assertEquals(if (power == Power.On) 60 * MIN - 30_000 else 60 * MIN, state.value.book.session!!.ends!! - now().elapsed)
            }
        }
    }

    @Test fun `restart from a notification waits to hear whether it's on`() = runTest {
        val h = FakeHotspot()
        opened(h) { onLink(Link.Ready); restart(); settled(); hears(h); wait(5000); assertEquals(1, h.stops); assertEquals(1, h.starts) }
    }

    @Test fun `always on watch comes back when opened`() = runTest {
        Store(dir.root).save(dev.doorman.data.Saved(prefs = dev.doorman.data.Prefs(alwaysOnWatch = true, imported = true)))
        opened(FakeHotspot()) { onLink(Link.NotRunning); wake(); settled(); assertTrue(out.watching) }
    }

    @Test fun `not knowing what the phone can do stays on screen until it's known`() = runTest {
        val h = FakeHotspot()
        opened(h) {
            onLink(Link.Ready); settled(); h.send(HotspotEvent.PowerIs(Power.Off)); wait(9000); assertEquals(Problem.Unfamiliar, state.value.problem)
            turnOn(); settled(); assertTrue(state.value.on); assertEquals(Problem.Unfamiliar, state.value.problem)
            h.send(can); settled(); assertNull(state.value.problem)
        }
    }

    @Test fun `not being able to switch off is what's said`() = door { k, h ->
        k.turnOn(); settled(); h.join(setOf(A)); settled(); h.now = h.now.copy(password = "changed elsewhere"); k.block(A); wait(7000)
        assertEquals(Problem.NeedsRestart, k.state.value.problem)
        h.slowStop = true; k.restart(); wait(13_000); assertEquals(Problem.CantStop, k.state.value.problem)
        k.dismissProblem(); wait(60_000); h.switch(false); wait(2000)
        assertFalse("dismissed, so it stays off", k.state.value.on)
    }

    @Test fun `a new try after a failed start isn't called failed too early`() = door { k, h ->
        h.result = StartResult.Failed; h.send(HotspotEvent.PowerIs(Power.Failed)); settled()
        val late = object : Hotspot by h { override suspend fun start() = StartResult.Started }
        opened(late) {
            onLink(Link.Ready); settled(); h.send(HotspotEvent.PowerIs(Power.Failed)); h.send(can); settled()
            turnOn(); wait(300); assertNull(state.value.problem); assertTrue(state.value.busy)
            h.send(HotspotEvent.PowerIs(Power.On)); settled(); assertNull(state.value.problem); assertTrue(state.value.on)
        }
    }

    @Test fun `a save goes on being tried`() = door { k, _ ->
        val blocker = java.io.File(dir.root, "doorman.new.json").apply { delete(); mkdir() }
        k.block(A); wait(200_000); blocker.delete(); wait(61_000)
        assertEquals(Standing.Blocked, Store(dir.root).load().book.devices[A]!!.standing)
    }
}
