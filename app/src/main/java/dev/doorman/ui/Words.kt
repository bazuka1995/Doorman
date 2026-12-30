package dev.doorman.ui

import dev.doorman.DoorState
import dev.doorman.Link
import dev.doorman.Problem
import dev.doorman.data.Makers
import dev.doorman.data.isPrivateAddress
import dev.doorman.rules.Device
import dev.doorman.rules.FOREVER
import dev.doorman.rules.Now
import dev.doorman.rules.Refusal
import dev.doorman.rules.Visit
import dev.doorman.tail
import java.text.DateFormat
import java.time.Instant
import java.time.ZoneId
import java.util.Date

/** "12 min", "1 h 5 min". Rounded down for time used; use [left] for time left. */
fun time(ms: Long): String = minutes((ms / 60_000).toInt())

/** Rounded up, so that it only says 0 when it's over. */
fun left(ms: Long): String = minutes(((ms + 59_999) / 60_000).toInt())

fun minutes(m: Int): String = when {
    m < 1 -> "0 min"
    m < 60 -> "$m min"
    m % 60 == 0 -> "${m / 60} h"
    else -> "${m / 60} h ${m % 60} min"
}

fun Device.title(makers: Makers): String = name ?: hostName ?: makers.of(mac)?.let { "$it device" } ?: "Device ${mac.tail()}"

fun clockTime(wall: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(wall))

fun Device.refusedBecause(now: Now): String? = when (refusal(now)) {
    Refusal.Blocked -> "Blocked"
    Refusal.Paused -> if (pausedUntil == FOREVER) "Paused" else "Paused until ${clockTime(pausedUntil!!)}"
    Refusal.SessionOver -> "Time is up for this session"
    Refusal.DayOver -> "Time is up for today"
    null -> null
}

/** Without Shizuku, or if Android said no, what was chosen isn't so yet. */
fun DoorState.note(d: Device, now: Now): String? = d.refusedBecause(now)?.let { if (d.mac in book.present && (link != Link.Ready || problem == Problem.ListsNotSaved)) "$it, but still connected" else it }

/** With *Everyone* nothing happens when a guest's time is over, so nothing is said about it either. */
fun DoorState.guestLeft(d: Device, now: Now): Long? = d.guestLeft(now)?.takeIf { book.allowedOnly }

fun DoorState.guestNote(d: Device, now: Now): String? = guestLeft(d, now)?.let { "Guest for ${left(it)} more" }

fun lastHere(d: Device, now: Now): String = when {
    d.lastSeen == 0L -> "Never connected"
    now.wall - d.lastSeen < 12 * 60 * 60_000 -> "Last here at ${clockTime(d.lastSeen)}"
    else -> "Last here on ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(d.lastSeen))}"
}

fun addressNote(mac: String, makers: Makers): String =
    if (isPrivateAddress(mac)) "Private address, made up by the device" else makers.of(mac)?.let { "Made by $it" } ?: "Maker unknown"

/** "14:05 to 15:30, 1 h 25 min". */
fun Visit.says(now: Now): String = if (to == null) "Since ${clockTime(from)}, ${time(lasted(now))}" else "${clockTime(from)} to ${clockTime(to)}, ${time(lasted(now)).let { if (it == "0 min") "under a minute" else it }}"

/** By the calendar: twice a year a day has 23 or 25 hours. */
fun dayName(wall: Long, now: Now): String {
    fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).toLocalDate()
    val today = day(now.wall)
    return when (day(wall)) { today -> "Today"; today.minusDays(1) -> "Yesterday"; else -> DateFormat.getDateInstance(DateFormat.FULL).format(Date(wall)) }
}

/** What a phone's camera reads to join. These characters would otherwise end a part of it. */
fun qrText(name: String, password: String, security: dev.doorman.hotspot.Security, hidden: Boolean): String {
    fun String.safe() = replace(Regex("""([\\;,":])"""), """\\$1""")
    val type = when { !security.hasPassword -> "nopass"; security == dev.doorman.hotspot.Security.Wpa3 -> "SAE"; else -> "WPA" }
    return "WIFI:T:$type;S:${name.safe()};" + (if (security.hasPassword) "P:${password.safe()};" else "") + (if (hidden) "H:true;" else "") + ";"
}
