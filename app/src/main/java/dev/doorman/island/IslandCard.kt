package dev.doorman.island

import android.content.Context
import com.sameerasw.island.sdk.BriefCardPayload
import com.sameerasw.island.sdk.HostGrantStore
import com.sameerasw.island.sdk.IslandAction
import com.sameerasw.island.sdk.IslandActionType
import com.sameerasw.island.sdk.IslandCellPayload
import com.sameerasw.island.sdk.IslandExpandedPayload
import com.sameerasw.island.sdk.IslandInteractionsPayload
import com.sameerasw.island.sdk.IslandItemPayload
import com.sameerasw.island.sdk.IslandPayload
import com.sameerasw.island.sdk.IslandSchema
import com.sameerasw.island.sdk.IslandSurfaceKey
import com.sameerasw.island.sdk.IslandTone
import dev.doorman.DoorState
import dev.doorman.Link
import dev.doorman.hotspot.Power
import dev.doorman.rules.Now
import dev.doorman.ui.clockTime
import dev.doorman.ui.waiting

const val CARD = "doorman"
const val PILL = "hotspot"
const val ICON = "door"
const val SHUT = "door shut"

/** More would make the page higher than the Island allows. */
const val MOST_SHOWN = 6
const val MOST_WAITING = 2

/** Where the pill comes among the others (lower is earlier): as the Island's own for a hotspot, or before music and timers when there's a question. */
private const val LATER = 61
private const val FIRST = 20

val DoorState.changing get() = busy || power == Power.TurningOn || power == Power.TurningOff

/** Without Shizuku there's nothing to do on the page, and only the app can help. */
val DoorState.hasPage get() = link == Link.Ready

/** The pill and the card open the same page, each under its own key. */
fun DoorState.hasPageFor(itemKey: String) = hasPage && (itemKey == PILL || itemKey == IslandSurfaceKey.brief(CARD))

/** The line under "Hotspot". With a clock time, as a countdown would mean a new card every minute. */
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

/** A card in the Brief, always, and a pill while the hotspot is on. */
fun islandPayload(s: DoorState, now: Now) = IslandPayload(items = listOfNotNull(pill(s, now)), briefCards = listOf(BriefCardPayload(
    key = CARD, title = "Hotspot", subtitle = islandLine(s, now), iconId = if (s.on) ICON else SHUT,
    pageHeightDp = if (s.hasPage) height(s, now) else null, onTap = if (s.hasPage) null else IslandAction(IslandActionType.OPEN_APP),
)))

/**
 * The door and how many are in, or that someone wants to join. Never a name, as anybody can see it. The Island colours the
 * icon itself (its tone), so that it also shows on the light chip the person can choose there.
 */
private fun pill(s: DoorState, now: Now): IslandItemPayload? {
    if (!s.on) return null
    val asking = s.waiting(now).isNotEmpty()
    val words = if (asking) "Join?" else s.connected.size.takeIf { it > 0 }?.toString()
    return IslandItemPayload(
        key = PILL, priority = if (asking) FIRST else LATER,
        compact = listOfNotNull(IslandCellPayload("$PILL.icon", iconId = ICON, tone = if (asking) IslandTone.ALERT else IslandTone.ACCENT), words?.let { IslandCellPayload("$PILL.text", text = it) }),
        expanded = if (s.hasPage) IslandExpandedPayload(height(s, now)) else null,
        interactions = if (s.hasPage) IslandInteractionsPayload() else IslandInteractionsPayload(onTap = IslandAction(IslandActionType.OPEN_APP)),
    )
}

enum class IslandLink { NotInstalled, NotAllowed, Connected }

/** The app with the Island in it. It moved from Essentials into one of its own, so where that's installed it's the one that counts. */
fun islandHost(context: Context): String? = listOf(IslandSchema.ISLAND_HOST_PACKAGE, IslandSchema.DEFAULT_HOST_PACKAGE)
    .firstOrNull { runCatching { context.packageManager.getPackageInfo(it, 0) }.isSuccess }

/** Whether the Island is there and may show Doorman. */
fun islandLink(context: Context): IslandLink {
    val host = islandHost(context) ?: return IslandLink.NotInstalled
    return if (HostGrantStore(context).isAuthorized(host)) IslandLink.Connected else IslandLink.NotAllowed
}
