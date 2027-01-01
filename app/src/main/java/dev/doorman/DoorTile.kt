package dev.doorman

import android.app.PendingIntent
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dev.doorman.hotspot.Power
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** The door stands open while the hotspot is on, in the tile as in the Island. */
fun doorIcon(open: Boolean) = if (open) R.drawable.ic_door else R.drawable.ic_door_shut

/** The hotspot in quick settings. */
class DoorTile : TileService() {
    private var scope: CoroutineScope? = null

    override fun onStartListening() {
        scope?.cancel()
        scope = CoroutineScope(Dispatchers.Main + Job()).also { it.launch { app.keeper.state.collect(::show) } }
    }

    override fun onStopListening() { scope?.cancel(); scope = null }

    private fun show(s: DoorState) {
        val tile = qsTile ?: return
        val on = s.on || s.power == Power.TurningOn
        tile.state = if (on) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.tile)
        tile.icon = Icon.createWithResource(this, doorIcon(on))
        tile.subtitle = when {
            s.link != Link.Ready && s.link != Link.Checking -> "Shizuku isn't ready"
            s.busy || s.power == Power.TurningOn || s.power == Power.TurningOff -> "One moment"
            !on -> "Off"
            s.connected.size == 1 -> "1 device"
            else -> "${s.connected.size} devices"
        }
        tile.updateTile()
    }

    override fun onClick() = unlockAndRun {
        app.scope.launch {
            // In a new process Shizuku's answer is a moment away; after that, "not running" means it.
            if (withTimeoutOrNull(1_500) { app.keeper.state.first { it.link == Link.Ready || it.link == Link.NotInstalled } }?.link == Link.Ready) app.keeper.toggle()
            // If quick settings was closed by now, Android ignores the opening, so there's a notification too.
            else { app.notices.needShizuku(); withContext(Dispatchers.Main) { runCatching { open() } } }
        }
    }

    private fun open() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        if (Build.VERSION.SDK_INT >= 34) startActivityAndCollapse(PendingIntent.getActivity(this, 1, intent, PendingIntent.FLAG_IMMUTABLE))
        else @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated") startActivityAndCollapse(intent)
    }
}
