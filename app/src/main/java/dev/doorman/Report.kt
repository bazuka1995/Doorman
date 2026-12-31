package dev.doorman

import android.app.ActivityManager
import android.app.AlarmManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import dev.doorman.rules.Standing
import java.io.File
import java.util.Date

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
    appendLine("Allowed only: ${s.book.allowedOnly}, asks every time ${s.book.askAlways}, timer ${s.prefs.timer}, always on watch ${s.prefs.alwaysOnWatch}, on watch ${app.watching}, really ${WatchService.isRunning}")
    appendLine("Unrestricted battery: ${context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName)}, " +
        "exact alarms: ${context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()}")
    val now = now(context)
    appendLine("Devices: ${Standing.entries.joinToString { st -> "$st ${s.book.devices.values.count { it.standing == st }}" }}")
    s.connected.forEach { d -> appendLine("  ${d.mac.tail()} ${d.standing}, refused ${d.refusal(now)}, name ${d.hostName != null}, ip ${d.ip != null}, left ${d.left?.div(1000)} s") }
    appendLine()
    // Newest first. 4 is a crash, 6 not answering, 10 and 11 stopped by the person, 13 or 14 the system's own reasons.
    runCatching { context.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 4) }.getOrDefault(emptyList())
        .forEach { appendLine("Ended ${Date(it.timestamp)}: reason ${it.reason}, status ${it.status}, importance ${it.importance}") }
    crashFile(context.filesDir).takeIf { it.exists() }?.let { f -> appendLine("Last crash, ${Date(f.lastModified())}:"); appendLine(runCatching { f.readText() }.getOrDefault("unreadable")) }
    appendLine()
    Log.all().forEach(::appendLine)
}

private fun crashFile(dir: File) = File(dir, "crash.txt")

/** Keeps where the app crashed and what came before, as the next start begins with an empty log. Without the errors' own words: those can hold an address. */
fun rememberCrashes(dir: File) {
    val before = Thread.getDefaultUncaughtExceptionHandler()
    Thread.setDefaultUncaughtExceptionHandler { thread, e ->
        runCatching {
            crashFile(dir).writeText(buildString {
                generateSequence(e) { it.cause }.take(4).forEach { c -> appendLine(c.brief()); c.stackTrace.take(14).forEach { appendLine("  $it") } }
                Log.all().takeLast(40).forEach(::appendLine)
            })
        }
        before?.uncaughtException(thread, e)
    }
}
