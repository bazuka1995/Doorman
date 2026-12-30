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
            Log.add("not on watch: ${e.javaClass.simpleName}")
            stopSelf(); return START_NOT_STICKY
        }
        if (running == null) {
            running = this
            scope.launch {
                // Only when something it shows has changed: the countdown runs by itself.
                app.keeper.state.map { app.notices.watchKey(it) }.distinctUntilChanged().collect { app.notices.show(Notices.WATCH_ID, app.notices.watch(app.keeper.state.value)) }
            }
        }
        // Started again by Android after a crash: the keeper decides anew once it knows whether the hotspot is on.
        if (intent != null && !app.watching) stopSelf()
        return START_STICKY
    }

    override fun onDestroy() {
        running = null
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private var running: WatchService? = null

        fun start(context: Context) {
            if (running != null) return
            runCatching { ContextCompat.startForegroundService(context, Intent(context, WatchService::class.java)) }
                .onFailure { Log.add("not on watch: ${it.javaClass.simpleName}") }
        }

        fun stop() { running?.stopSelf() }
    }
}
