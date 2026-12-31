package dev.doorman.rules

import kotlinx.serialization.Serializable

/** What the person decided about a device. */
enum class Standing { New, Allowed, Blocked }

/** Why a device isn't let in right now. */
enum class Refusal { Blocked, Paused, SessionOver, DayOver }

/** Paused until somebody ends it. */
const val FOREVER = Long.MAX_VALUE

/** Off for less than this is the hotspot restarting, by itself or for new settings: the same session. */
const val RESTART_GRACE = 2 * 60_000L

/** With *Ask every time*: how long a device that was let in has to connect. */
const val JOIN_WITHIN = 5 * 60_000L

/** Android may say that everybody left a moment before it says that the hotspot is off. */
private const val LEFT_WITH_IT = 10_000L

/** A device nobody decided anything about is forgotten after this long, and so is a visit. */
const val FORGET_AFTER = 30L * 24 * 60 * 60_000

private const val MOST_VISITS = 500

private const val MINUTE = 60_000L

/**
 * One device, by its Wi-Fi address. Limits are in minutes; everything else is in milliseconds. "Seen", "asked", "quiet",
 * "paused" and "guest" go by the time of day, as they must survive the phone restarting.
 */
@Serializable
data class Device(
    val mac: String,
    val standing: Standing = Standing.New,
    val name: String? = null,
    val hostName: String? = null,
    val ip: String? = null,
    val firstSeen: Long = 0,
    val lastSeen: Long = 0,
    /** When it was last turned away as unknown; 0 is never. */
    val askedAt: Long = 0,
    val quietUntil: Long = 0,
    val pausedUntil: Long? = null,
    val sessionLimit: Int? = null,
    val dayLimit: Int? = null,
    val usedSession: Long = 0,
    val usedToday: Long = 0,
    val extraSession: Long = 0,
    val extraToday: Long = 0,
    /** Allowed only until then: a guest. After it, it's as if nobody ever decided anything. */
    val guestUntil: Long? = null,
    /** For *Ask every time*: until when it may come in without a question. [FOREVER] while it's here; once it has left, when that was. */
    val pass: Long = 0,
) {
    val sessionLeft: Long? get() = sessionLimit?.let { it * MINUTE + extraSession - usedSession }
    val dayLeft: Long? get() = dayLimit?.let { it * MINUTE + extraToday - usedToday }

    /** What's left of the limit that ends first; null without a limit. */
    val left: Long? get() = listOfNotNull(sessionLeft, dayLeft).minOrNull()?.coerceAtLeast(0)

    fun refusal(now: Now): Refusal? = when {
        standing == Standing.Blocked -> Refusal.Blocked
        pausedUntil != null && pausedUntil > now.wall -> Refusal.Paused
        dayLeft?.let { it <= 0 } == true -> Refusal.DayOver
        sessionLeft?.let { it <= 0 } == true -> Refusal.SessionOver
        else -> null
    }

    /** Whether it may come in with *Allowed only*, apart from any [refusal]. */
    fun allowed(now: Now): Boolean = standing == Standing.Allowed && (guestUntil == null || guestUntil > now.wall)

    /** What's left of a guest's time; null for anyone else. */
    fun guestLeft(now: Now): Long? = guestUntil?.takeIf { allowed(now) }?.let { it - now.wall }

    /** Whether forgetting it would lose something the person chose. */
    val chosen: Boolean get() = standing != Standing.New || name != null || sessionLimit != null || dayLimit != null || pausedUntil != null
}

/** A moment on the clock that keeps running while the phone sleeps. It starts again when the phone does, so [boot] goes with it. */
@Serializable
data class Tick(val elapsed: Long, val boot: Int)

/** One evening out for the hotspot: from switched on to switched off, whatever restarts are in between. */
@Serializable
data class Session(val started: Tick, val wentOff: Tick? = null, val ends: Long? = null)

/** One time that a device was connected, by the time of day; [to] is null while it's still here. */
@Serializable
data class Visit(val mac: String, val from: Long, val to: Long? = null) {
    fun lasted(now: Now): Long = ((to ?: now.wall) - from).coerceAtLeast(0)
}

/** This moment, on both clocks. [midnight] is the next one, by the time of day. */
data class Now(val elapsed: Long, val wall: Long, val boot: Int, val day: String, val midnight: Long)

/** What Android is told: its two lists, and whether only the allowed list may join. */
data class Lists(val allowedOnly: Boolean, val allowed: Set<String>, val blocked: Set<String>)

/** Everything Doorman remembers about who may come in. The truth; Android's lists are worked out from it. */
@Serializable
data class Book(
    val devices: Map<String, Device> = emptyMap(),
    val allowedOnly: Boolean = false,
    val present: Set<String> = emptySet(),
    val tick: Tick? = null,
    val day: String = "",
    val session: Session? = null,
    /** *Allowed only* was chosen before Doorman knew who was connected: they still have to be let in. */
    val allowWhoIsHere: Boolean = false,
    /** Who was here and when, the oldest first. */
    val visits: List<Visit> = emptyList(),
    /** With *Allowed only*: whoever has left has to be let in again, also if it was allowed before. */
    val askAlways: Boolean = false,
) {
    val asksEach get() = allowedOnly && askAlways

    /** Whether it may come in without a question, apart from any refusal. A guest may come and go until the time is over. */
    fun admits(d: Device, now: Now): Boolean = if (asksEach) d.pass > now.wall || d.guestLeft(now) != null else d.allowed(now)

    fun with(device: Device) = copy(devices = devices + (device.mac to device))

    fun change(mac: String, change: (Device) -> Device): Book = with(change(devices[mac] ?: Device(mac)))
}

/**
 * Android throws an error if a device is on both lists. Those refused for any reason go on the blocked one, in both modes: only
 * leaving them off the allowed list would have them ask again with every try.
 */
fun Book.lists(now: Now): Lists {
    val refused = devices.values.filter { it.refusal(now) != null }.mapTo(sortedSetOf()) { it.mac }
    val allowed = devices.values.filter { admits(it, now) && it.mac !in refused }.mapTo(sortedSetOf()) { it.mac }
    return Lists(allowedOnly, allowed, refused)
}

/**
 * Counts the time since the last look for everybody who was connected, and notes who is connected now ([seen]; null keeps it
 * as it was). After the app was away, a device only gets that time if it's there both before and after: [resumed].
 */
fun Book.tick(now: Now, seen: Set<String>? = null, resumed: Boolean = false): Book {
    val gap = tick?.takeIf { it.boot == now.boot }?.let { now.elapsed - it.elapsed }?.coerceAtLeast(0) ?: 0
    val counted = if (resumed) present intersect (seen ?: emptySet()) else present
    val newDay = day != now.day
    // Of a gap over midnight, only what's after it belongs to today.
    val today = if (newDay) gap.coerceAtMost((now.wall - (now.midnight - 24 * 60 * MINUTE)).coerceAtLeast(0)) else gap
    val here = seen ?: present
    val all = (devices.keys + here).associateWith { mac ->
        var d = devices[mac] ?: Device(mac, firstSeen = now.wall)
        if (newDay) d = d.copy(usedToday = 0, extraToday = 0)
        if (mac in counted) d = d.copy(usedSession = d.usedSession + gap, usedToday = d.usedToday + today)
        // One that left while the app was away left at some moment after the last look.
        if (mac in here || (mac in present && !resumed)) d = d.copy(lastSeen = now.wall)
        // A guest's hour goes on while it's here, so that needs no pass.
        if (mac in here && mac !in present) d = d.copy(pass = if (d.guestLeft(now) == null) FOREVER else 0, askedAt = 0)
        if (mac !in here && d.pass == FOREVER) d = d.copy(pass = now.wall)
        if (d.guestUntil != null && d.guestUntil!! <= now.wall) d = d.copy(standing = if (d.standing == Standing.Allowed) Standing.New else d.standing, guestUntil = null)
        if (d.pausedUntil != null && d.pausedUntil!! <= now.wall) d = d.copy(pausedUntil = null)
        d
    }
    return copy(
        devices = all.filterValues { it.chosen || it.mac in here || now.wall - maxOf(it.lastSeen, it.askedAt) < FORGET_AFTER },
        present = here, tick = Tick(now.elapsed, now.boot), day = now.day,
        visits = visits(now, here, all),
    )
}

/** Ends the visits of those who left and begins one for who came. A device that was only gone for a moment is still on the same one. */
private fun Book.visits(now: Now, here: Set<String>, all: Map<String, Device>): List<Visit> {
    val list = visits.mapTo(mutableListOf()) { v -> if (v.to == null && v.mac !in here) v.copy(to = maxOf(v.from, all[v.mac]?.lastSeen ?: v.from)) else v }
    (here - list.filter { it.to == null }.mapTo(mutableSetOf()) { it.mac }).forEach { mac ->
        val last = list.indexOfLast { it.mac == mac }
        if (last >= 0 && now.wall - list[last].to!! in 0 until RESTART_GRACE) list[last] = list[last].copy(to = null) else list += Visit(mac, now.wall)
    }
    val kept = list.filter { it.to == null || now.wall - it.to < FORGET_AFTER }
    // Only those that are over: one that goes on would begin again as if it had only just come.
    var over = kept.size - MOST_VISITS
    return kept.filter { it.to == null || over-- <= 0 }
}

/** Nobody can still be here: the phone restarted, or this is another session. When they left isn't known, only when they were last seen. */
fun Book.nobodyHere(): Book = copy(present = emptySet(), visits = visits.map { v -> if (v.to == null) v.copy(to = maxOf(v.from, devices[v.mac]?.lastSeen ?: v.from)) else v })

/** The hotspot is on. A new session, with everybody's session time back, unless it was only away for a moment. */
fun Book.hotspotOn(now: Now): Book {
    val old = session
    val same = old != null && old.started.boot == now.boot && (old.wentOff == null || now.elapsed - old.wentOff.elapsed < RESTART_GRACE)
    if (same) return copy(session = old!!.copy(wentOff = null))
    return copy(
        session = Session(Tick(now.elapsed, now.boot)),
        devices = devices.mapValues { it.value.copy(usedSession = 0, extraSession = 0) },
    )
}

/** The hotspot is off. Nobody is connected, and the session waits a little in case it's only a restart. */
fun Book.hotspotOff(now: Now): Book = tick(now, emptySet()).let { book ->
    // It may only be restarting: whoever was in needn't be asked about again.
    book.copy(devices = book.devices.mapValues { (_, d) -> if (d.pass in now.wall - LEFT_WITH_IT + 1..now.wall) d.copy(pass = now.wall + RESTART_GRACE) else d },
        session = book.session?.let { if (it.wentOff == null) it.copy(wentOff = Tick(now.elapsed, now.boot)) else it })
}

/** Ends [minutes] from now; null for no timer. */
fun Book.timer(now: Now, minutes: Int?): Book =
    copy(session = session?.copy(ends = minutes?.let { now.elapsed + it * MINUTE }))

/** Whether the session timer says it's time to switch off. */
fun Book.timeIsUp(now: Now): Boolean =
    session?.let { it.started.boot == now.boot && it.wentOff == null && it.ends != null && it.ends <= now.elapsed } == true

/** When something has to happen next, on the clock that keeps running while the phone sleeps; null for nothing. */
fun Book.nextDeadline(now: Now): Long? = buildList {
    session?.takeIf { it.started.boot == now.boot && it.wentOff == null }?.ends?.let { add(it) }
    devices.values.forEach { d ->
        if (d.mac in present && d.refusal(now) == null) d.left?.let { add(now.elapsed + it) }
        // What's past is already in [lists], also if nothing could be counted yet.
        d.pausedUntil?.takeIf { it != FOREVER && it > now.wall }?.let { add(now.elapsed + it - now.wall) }
        d.guestUntil?.takeIf { it > now.wall }?.let { add(now.elapsed + it - now.wall) }
        if (asksEach && d.pass > now.wall && d.pass != FOREVER) add(now.elapsed + d.pass - now.wall)
    }
    // A new day gives time back, and a day's limit that reaches past midnight ends later than it looks.
    if (devices.values.any { it.dayLimit != null }) add(now.elapsed + now.midnight - now.wall)
}.minOrNull()?.coerceAtLeast(now.elapsed)
