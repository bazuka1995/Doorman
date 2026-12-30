package dev.doorman

import dev.doorman.rules.*
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private const val MIN = 60_000L
private const val A = "aa:00:00:00:00:01"
private const val B = "aa:00:00:00:00:02"

/** [minutes] into a day that began at wall time 0, on a phone that started 5 minutes before. */
private fun at(minutes: Number, day: Int = 0, boot: Int = 1) = (minutes.toDouble() * MIN).toLong().let {
    Now(elapsed = it + 5 * MIN + day * 1440 * MIN, wall = it + day * 1440 * MIN, boot = boot, day = "day$day", midnight = (day + 1) * 1440 * MIN)
}

private fun book(vararg d: Device, allowedOnly: Boolean = false) =
    Book(d.associateBy { it.mac }, allowedOnly).hotspotOn(at(0)).tick(at(0), emptySet())

class DoorTest {
    @Test fun `refused devices are only on the blocked list`() {
        val now = at(10)
        val b = book(
            Device("a", Standing.Allowed), Device("b", Standing.Blocked),
            Device("c", Standing.Allowed, pausedUntil = FOREVER), Device("d", Standing.Allowed, dayLimit = 5),
            Device("e", Standing.Allowed, sessionLimit = 5), Device("f"),
        ).change("e") { it.copy(usedSession = 6 * MIN) }.change("d") { it.copy(usedToday = 5 * MIN) }
        for (only in listOf(true, false)) {
            assertEquals(Lists(only, setOf("a"), setOf("b", "c", "d", "e")), b.copy(allowedOnly = only).lists(now))
        }
    }

    @Test fun `a guest may come in until the hour is over, and is then nobody again`() {
        val b = book(Device(A, Standing.Allowed, "Emma", guestUntil = 60 * MIN), allowedOnly = true).tick(at(10), setOf(A))
        assertEquals(setOf(A), b.lists(at(59)).allowed); assertEquals(50 * MIN, b.devices[A]!!.guestLeft(at(10)))
        assertEquals("the alarm", at(60).elapsed, b.nextDeadline(at(10)))
        assertEquals("before anything was counted", Lists(true, emptySet(), emptySet()), b.lists(at(60)))
        val after = b.tick(at(60))
        assertEquals(Standing.New, after.devices[A]!!.standing); assertNull(after.devices[A]!!.guestUntil); assertEquals("Emma", after.devices[A]!!.name)
        assertNull(after.nextDeadline(at(60)))
    }

    @Test fun `the history has who was here and when`() {
        var b = book().tick(at(1), setOf(A)).tick(at(5), setOf(A, B)).tick(at(30), setOf(B))
        assertEquals(listOf(Visit(A, MIN, 30 * MIN), Visit(B, 5 * MIN)), b.visits)
        b = b.tick(at(31), setOf(A, B)) // only gone for a minute
        assertEquals(listOf(Visit(A, MIN), Visit(B, 5 * MIN)), b.visits)
        b = b.hotspotOff(at(40)).hotspotOn(at(50)).tick(at(51), setOf(A))
        assertEquals(listOf(Visit(A, MIN, 40 * MIN), Visit(B, 5 * MIN, 40 * MIN), Visit(A, 51 * MIN)), b.visits)
        assertEquals("30 days", listOf(Visit(A, 51 * MIN)), b.tick(at(60, day = 31)).visits)
    }

    @Test fun `who left while Doorman was away left when it last looked`() {
        val b = book().tick(at(1), setOf(A)).tick(at(20))
        assertEquals(listOf(Visit(A, MIN, 20 * MIN)), b.tick(at(90), emptySet(), resumed = true).visits)
        assertEquals(listOf(Visit(A, MIN)), b.tick(at(90), setOf(A), resumed = true).visits)
        assertEquals("the phone restarted", listOf(Visit(A, MIN, 20 * MIN)), b.nobodyHere().visits)
    }

    @Test fun `the history doesn't grow for ever`() {
        var b = book()
        for (i in 0 until 600) b = b.tick(at(10 * i), setOf(A)).tick(at(10 * i + 1), emptySet())
        assertEquals(500, b.visits.size); assertEquals(5991 * MIN, b.visits.last().to)
        b = book().tick(at(0), setOf(B))
        for (i in 0 until 600) b = b.tick(at(10 * i + 1), setOf(A, B)).tick(at(10 * i + 2), setOf(B))
        assertEquals("one that goes on stays", Visit(B, 0), b.visits.single { it.mac == B }); assertEquals(500, b.visits.size)
    }

    @Test fun `days in the history go by the calendar`() {
        val zone = java.util.TimeZone.getDefault()
        try {
            java.util.TimeZone.setDefault(java.util.TimeZone.getTimeZone("Europe/Amsterdam"))
            fun ms(t: String) = java.time.LocalDateTime.parse(t).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            fun name(visit: String, now: String) = dev.doorman.ui.dayName(ms(visit), Now(0, ms(now), 1, "", 0))
            assertEquals("Today", name("2026-10-25T00:30", "2026-10-25T12:00")); assertEquals("Yesterday", name("2026-10-24T00:30", "2026-10-25T12:00"))
            assertEquals("Yesterday", name("2026-03-28T23:30", "2026-03-29T12:00")); assertTrue(name("2026-03-27T23:30", "2026-03-29T12:00") !in listOf("Today", "Yesterday"))
        } finally { java.util.TimeZone.setDefault(zone) }
    }

    @Test fun `time counts only while connected`() {
        var b = book(Device(A)).tick(at(1), setOf(A)).tick(at(11), emptySet()).tick(at(20), setOf(A))
        assertEquals(10 * MIN, b.devices[A]!!.usedSession)
        b = b.tick(at(25))
        assertEquals(15 * MIN, b.devices[A]!!.usedToday)
        assertEquals(setOf(A), b.present)
    }

    @Test fun `the limit that ends first counts, and more time lets back in`() {
        val d = Device(A, sessionLimit = 60, dayLimit = 30, usedToday = 20 * MIN, usedSession = 20 * MIN)
        assertEquals(10 * MIN, d.left)
        val over = d.copy(usedToday = 30 * MIN, usedSession = 30 * MIN)
        assertEquals(Refusal.DayOver, over.refusal(at(1)))
        assertNull(over.copy(extraToday = 15 * MIN).refusal(at(1)))
        assertEquals(0L, over.copy(usedToday = 45 * MIN).left)
    }

    @Test fun `a new day gives the day's time back, not the session's`() {
        val b = book(Device(A, dayLimit = 60)).tick(at(1430), setOf(A)).tick(at(10, day = 1))
        assertEquals(10 * MIN, b.devices[A]!!.usedToday)
        assertEquals(20 * MIN, b.devices[A]!!.usedSession)
    }

    @Test fun `a short restart is the same session, a longer one isn't`() {
        val on = book(Device(A)).tick(at(0), setOf(A)).tick(at(10)).timer(at(10), 60)
        val short = on.hotspotOff(at(10)).hotspotOn(at(10 + 119 / 60.0))
        assertEquals(10 * MIN, short.devices[A]!!.usedSession)
        assertEquals(on.session!!.ends, short.session!!.ends)
        val long = on.hotspotOff(at(10)).hotspotOn(at(10 + 121 / 60.0))
        assertEquals(0L, long.devices[A]!!.usedSession)
        assertNull(long.session!!.ends)
        assertEquals("Off twice counts from the first", 0L, on.hotspotOff(at(10)).hotspotOff(at(11.5)).hotspotOn(at(12.5)).devices[A]!!.usedSession)
    }

    @Test fun `after the app was away only those there before and after get the time`() {
        val before = book(Device(A), Device(B)).tick(at(5), setOf(A, B))
        val after = before.tick(at(25), setOf(A), resumed = true)
        assertEquals(20 * MIN, after.devices[A]!!.usedSession)
        assertEquals(0L, after.devices[B]!!.usedSession)
    }

    @Test fun `nothing is counted across a restart of the phone`() {
        val b = book(Device(A)).tick(at(5), setOf(A)).tick(at(60, boot = 2), setOf(A), resumed = true)
        assertEquals(0L, b.devices[A]!!.usedSession)
        assertTrue("and it's a new session", b.hotspotOn(at(60, boot = 2)).session!!.started.boot == 2)
        assertFalse("whose old timer is over", b.timer(at(5), 1).timeIsUp(at(60, boot = 2)))
    }

    @Test fun `setting the clock back changes nothing`() {
        val b = book(Device(A)).tick(at(100), setOf(A))
        val back = at(110).copy(wall = 3 * MIN)
        assertEquals(10 * MIN, b.tick(back).devices[A]!!.usedToday)
    }

    @Test fun `a pause ends by itself`() {
        val b = book(Device(A, Standing.Allowed, pausedUntil = 15 * MIN))
        assertEquals(Refusal.Paused, b.devices[A]!!.refusal(at(14)))
        assertEquals(setOf(A), b.tick(at(15)).lists(at(15)).allowed)
        assertEquals(at(15).elapsed, b.nextDeadline(at(0)))
    }

    @Test fun `the next deadline is the earliest`() {
        assertNull(book(Device(A)).nextDeadline(at(0)))
        val b = book(Device(A, sessionLimit = 30), Device(B, sessionLimit = 10)).tick(at(1), setOf(A))
        assertEquals("only of those connected", at(31).elapsed, b.nextDeadline(at(1)))
        assertEquals(at(21).elapsed, b.timer(at(1), 20).nextDeadline(at(1)))
        assertNull("not while the hotspot is off", book(Device(A)).timer(at(1), 20).hotspotOff(at(2)).nextDeadline(at(2)))
        assertEquals("midnight gives time back", at(1440).elapsed, book(Device(B, dayLimit = 5, usedToday = 5 * MIN)).nextDeadline(at(0)))
        assertEquals("never in the past", at(9).elapsed, b.copy(session = b.session!!.copy(ends = 0)).nextDeadline(at(9)))
    }

    @Test fun `the session timer`() {
        val b = book().timer(at(1), 20)
        assertFalse(b.timeIsUp(at(20)))
        assertTrue(b.timeIsUp(at(21)))
        assertFalse(b.timer(at(20), null).timeIsUp(at(21)))
    }

    @Test fun `passers-by are forgotten, choices aren't`() {
        val b = book(Device(A), Device(B, name = "Laptop")).tick(at(0, day = 31))
        assertEquals(setOf(B), b.devices.keys)
    }
}
