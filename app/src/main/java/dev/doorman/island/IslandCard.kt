package dev.doorman.island

import android.content.Context
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.HostGrantStore
import com.sameerasw.island.sdk.IslandAction
import com.sameerasw.island.sdk.IslandActionType
import com.sameerasw.island.sdk.IslandPayload
import com.sameerasw.island.sdk.IslandSchema
import dev.doorman.DoorState
import dev.doorman.Link
import dev.doorman.hotspot.Power
import dev.doorman.rules.Now
import dev.doorman.ui.clockTime
import dev.doorman.ui.waiting

const val CARD = "doorman"
const val ICON = "door"

/** More would make the page higher than the Island allows. */
const val MOST_SHOWN = 6
const val MOST_WAITING = 2

val DoorState.changing get() = busy || power == Power.TurningOn || power == Power.TurningOff

/** Without Shizuku there's nothing to do on the page, and only the app can help. */
val DoorState.hasPage get() = link == Link.Ready

/** The line under "Doorman". With a clock time, as a countdown would mean a new card every minute. */
fun islandLine(s: DoorState, now: Now): String = when {
    s.link == Link.Checking -> "One moment"
    s.link != Link.Ready -> "Tap to start Shizuku"
    s.changing -> "One moment"
    !s.on -> "Off"
    s.waiting(now).isNotEmpty() -> s.waiting(now).size.let { if (it == 1) "1 device wants to join" else "$it devices want to join" }
    else -> "On, " + (when (val n = s.connected.size) { 0 -> "nobody"; 1 -> "1 device"; else -> "$n devices" }) +
        (s.book.session?.ends?.let { ", until ${clockTime(now.wall + it - now.elapsed)}" } ?: "")
}

/** A first guess at the page's height, so it hardly jumps before the real one is known. */
private fun height(s: DoorState, now: Now): Int {
    if (!s.on) return 130
    val n = s.connected.size
    return 130 + (if (s.book.session?.ends != null) 52 else 0) + 46 * n.coerceIn(1, MOST_SHOWN) + (if (n > MOST_SHOWN) 28 else 0) + 100 * s.waiting(now).size.coerceAtMost(MOST_WAITING)
}

/** One card in the Brief and nothing else, so no pill ever shows. */
fun islandPayload(s: DoorState, now: Now) = IslandPayload(briefCards = listOf(BriefCardPayload(
    key = CARD, title = "Doorman", subtitle = islandLine(s, now), iconId = ICON,
    pageHeightDp = if (s.hasPage) height(s, now) else null, onTap = if (s.hasPage) null else IslandAction(IslandActionType.OPEN_APP),
)))

enum class IslandLink { NotInstalled, NotAllowed, Connected }

/** The app with the Island in it. It moved from Essentials into one of its own, so where that's installed it's the one that counts. */
fun islandHost(context: Context): String? = listOf(IslandSchema.ISLAND_HOST_PACKAGE, IslandSchema.DEFAULT_HOST_PACKAGE)
    .firstOrNull { runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess }

/** Whether the Island is there and may show Doorman. */
fun islandLink(context: Context): IslandLink {
    val host = islandHost(context) ?: return IslandLink.NotInstalled
    return if (HostGrantStore(context).isAuthorized(host)) IslandLink.Connected else IslandLink.NotAllowed
}
