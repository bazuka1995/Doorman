package dev.doorman

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.ContextCompat
import dev.doorman.data.Makers
import dev.doorman.data.Store
import dev.doorman.hotspot.LinkSource
import dev.doorman.hotspot.power
import dev.doorman.rules.Device
import dev.doorman.rules.Now
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.Executors

class App : Application(), Outside {
    lateinit var keeper: Keeper private set
    lateinit var link: LinkSource private set
    val notices by lazy { Notices(this) { keeper.state.value.prefs.phoneColours } }
    val makers = Makers { assets.open("makers.bin") }

    /** Whether the app is in view: then the screen says what's wrong, and no notification has to. */
    @Volatile var visible = false

    /** Whether there's a reason to stay awake. The service looks at this, as it can't be stopped while it's still starting. */
    @Volatile var watching = false

    val scope = CoroutineScope(Executors.newSingleThreadExecutor { Thread(it, "keeper") }.asCoroutineDispatcher() + SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        rememberCrashes(filesDir)
        notices.makeChannels()
        val (hotspot, link) = parts(this)
        this.link = link
        keeper = Keeper(hotspot, Store(filesDir), { now(this) }, scope, this)
        ContextCompat.registerReceiver(this, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                // 1 is the phone's hotspot. Another app's own little network (to pair a camera, say) is announced the same way, with 2.
                if (intent.getIntExtra("android.net.wifi.extra.WIFI_AP_MODE", 1) == 1) power(intent.getIntExtra("wifi_state", 0))?.let(keeper::onBroadcast)
            }
        }, IntentFilter("android.net.wifi.WIFI_AP_STATE_CHANGED"), ContextCompat.RECEIVER_NOT_EXPORTED)
        link.start { if (it == Link.Ready) notices.shizukuIsBack(); keeper.onLink(it) }
    }

    /** Shizuku needs a moment after the app starts, also when it's a tap on the tile or an alarm that started it. */
    suspend fun ready(): Boolean = withTimeoutOrNull(6_000) { keeper.state.first { it.link == Link.Ready } } != null

    private var alarmAt: Long? = null

    override fun wakeAt(elapsed: Long?) {
        if (elapsed == alarmAt) return
        alarmAt = elapsed
        val alarms = getSystemService(AlarmManager::class.java)
        val intent = PendingIntent.getBroadcast(this, 0, Intent(this, AlarmReceiver::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        if (elapsed == null) alarms.cancel(intent)
        else if (alarms.canScheduleExactAlarms()) alarms.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsed, intent)
        else alarms.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, elapsed, intent)
    }

    override fun ask(device: Device) = notices.ask(device)
    override fun stopAsking(mac: String) = notices.stopAsking(mac)
    override fun tell(problem: Problem?) = notices.tell(problem.takeIf { !visible })

    override fun watch(on: Boolean) {
        watching = on
        if (on) WatchService.start(this) else WatchService.stop()
    }
}

val Context.app get() = applicationContext as App

fun now(context: Context): Now {
    val wall = System.currentTimeMillis()
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now(zone)
    return Now(
        elapsed = SystemClock.elapsedRealtime(), wall = wall,
        boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, 0),
        day = today.toString(), midnight = today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
    )
}
