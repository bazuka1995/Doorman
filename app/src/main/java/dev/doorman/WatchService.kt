package dev.doorman

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Keeps Doorman awake while the hotspot is on: Android would otherwise freeze it, and limits and questions with it. */
class WatchService : Service() {
    private val scope = CoroutineScope(Dispatchers.Main + Job())

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        try {
            ServiceCompat.startForeground(this, Notices.WATCH_ID, app.notices.watch(app.keeper.state.value), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        } catch (e: Exception) {
            refused(this, e)
            stopSelf(); return START_NOT_STICKY
        }
        app.keeper.onWatch(true)
        refusals = 0
        if (running == null) {
            running = this
            scope.launch {
                // Only when something it shows has changed: the countdown runs by itself.
                app.keeper.state.map { app.notices.watchKey(it) }.distinctUntilChanged().collect { app.notices.show(Notices.WATCH_ID, app.notices.watch(app.keeper.state.value)) }
            }
        }
        // Started again by Android after a crash: the keeper decides anew, if it can find out whether the hotspot is on.
        if (intent == null) scope.launch { delay(30_000); if (!app.watching && !app.keeper.state.value.prefs.alwaysOnWatch) stopSelf() }
        else if (!app.watching) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        running = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        @Volatile private var running: WatchService? = null
        @Volatile private var refusals = 0
        val isRunning get() = running != null

        /** Android only lets an app begin to stay awake when it was just used. Tried again whenever something happens. */
        private fun refused(context: Context, e: Throwable) {
            if (refusals++ == 0) Log.add("not on watch: ${e.brief()}")
            context.app.keeper.onWatch(false)
        }

        fun start(context: Context) {
            if (running != null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java)) }
                .onFailure { refused(context, it) }
        }

        fun stop() { running?.stopSelf() }
    }
}
