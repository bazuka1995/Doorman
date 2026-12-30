package dev.doorman

import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import dev.doorman.rules.Standing

/** What someone who can't hold the phone needs to know. No names, no password, and only the ends of addresses. */
fun report(context: Context): String = buildString {
    val app = context.app
    val s = app.keeper.state.value
    appendLine("Doorman ${BuildConfig.VERSION_NAME}, ${BuildConfig.BUILD_TYPE}")
    appendLine("${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (${Build.VERSION.SDK_INT}), ${Build.DISPLAY}")
    appendLine("Shizuku: ${s.link}, ${app.link.describe()}")
    appendLine("Hotspot: ${s.power}, busy ${s.busy}, problem ${s.problem}")
    appendLine("Can: ${s.abilities}")
    appendLine("Settings: ${s.setup}, auto off ${s.setup?.autoOff} ${s.setup?.autoOffMinutes ?: "own time"}")
    appendLine("Allowed only: ${s.book.allowedOnly}, timer ${s.prefs.timer}, always on watch ${s.prefs.alwaysOnWatch}, on watch ${app.watching}")
    appendLine("Unrestricted battery: ${context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)}, " +
        "exact alarms: ${context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()}")
    val now = now(context)
    appendLine("Devices: ${Standing.entries.joinToString { st -> "$st ${s.book.devices.values.count { it.standing == st }}" }}")
    s.connected.forEach { d -> appendLine("  ${d.mac.tail()} ${d.standing}, refused ${d.refusal(now)}, name ${d.hostName != null}, ip ${d.ip != null}, left ${d.left?.div(1000)} s") }
    appendLine()
    Log.all().forEach(::appendLine)
}
