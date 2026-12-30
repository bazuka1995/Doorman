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

/** A device nobody decided anything about is forgotten after this long. */
const val FORGET_AFTER = 30L * 24 * 60 * 60_000

private const val MINUTE = 60_000L

/**
 * One device, by its Wi-Fi address. Limits are in minutes; everything else is in milliseconds. "Seen", "asked", "quiet" and
 * "paused" go by the time of day, as they must survive the phone restarting.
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

    /** Whether forgetting it would lose something the person chose. */
    val chosen: Boolean get() = standing != Standing.New || name != null || sessionLimit != null || dayLimit != null || pausedUntil != null
}

/** A moment on the clock that keeps running while the phone sleeps. It starts again when the phone does, so [boot] goes with it. */
@Serializable
data class Tick(val elapsed: Long, val boot: Int)

/** One evening out for the hotspot: from switched on to switched off, whatever restarts are in between. */
@Serializable
data class Session(val started: Tick, val wentOff: Tick? = null, val ends: Long? = null)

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
) {
    fun with(device: Device) = copy(devices = devices + (device.mac to device))

    fun change(mac: String, change: (Device) -> Device): Book = with(change(devices[mac] ?: Device(mac)))
}

/**
 * Android throws an error if a device is on both lists. Those refused for any reason go on the blocked one, in both modes: only
 * leaving them off the allowed list would have them ask again with every try.
 */
fun Book.lists(now: Now): Lists {
    val refused = devices.values.filter { it.refusal(now) != null }.mapTo(sortedSetOf()) { it.mac }
    val allowed = devices.values.filter { it.standing == Standing.Allowed && it.mac !in refused }.mapTo(sortedSetOf()) { it.mac }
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
        if (mac in here || mac in present) d = d.copy(lastSeen = now.wall)
        if (d.pausedUntil != null && d.pausedUntil!! <= now.wall) d = d.copy(pausedUntil = null)
        d
    }
    return copy(
        devices = all.filterValues { it.chosen || it.mac in here || now.wall - maxOf(it.lastSeen, it.askedAt) < FORGET_AFTER },
        present = here, tick = Tick(now.elapsed, now.boot), day = now.day,
    )
}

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
    book.copy(session = book.session?.let { if (it.wentOff == null) it.copy(wentOff = Tick(now.elapsed, now.boot)) else it })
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
        d.pausedUntil?.takeIf { it != FOREVER }?.let { add(now.elapsed + it - now.wall) }
    }
    // A new day gives time back, and a day's limit that reaches past midnight ends later than it looks.
    if (devices.values.any { it.dayLimit != null }) add(now.elapsed + now.midnight - now.wall)
}.minOrNull()?.coerceAtLeast(now.elapsed)
