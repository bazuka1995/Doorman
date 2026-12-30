package dev.doorman

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.doorman.data.Prefs
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Keeps the phone awake for [work], for as long as Android allows a receiver. */
private fun BroadcastReceiver.during(app: App, work: suspend () -> Unit) {
    val pending = goAsync()
    app.scope.launch { try { withTimeoutOrNull(9_000) { work() } } finally { pending.finish() } }
}

/** A limit, a pause, the timer or the day is over. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        during(app) { app.ready(); app.keeper.wake().join() }
    }
}

/** How long a guest may stay, and how much is added at a time. */
const val GUEST_MINUTES = 60

/** The buttons of the notifications. */
class ActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.app
        val mac = intent.data?.schemeSpecificPart
        during(app) {
            app.ready()
            val k = app.keeper
            when (intent.action) {
                ALLOW -> if (mac != null) { k.allow(mac).join(); app.notices.allowed(mac, k.state.value) }
                GUEST -> if (mac != null) { k.guest(mac, GUEST_MINUTES).join(); app.notices.allowed(mac, k.state.value, guest = true) }
                BLOCK -> if (mac != null) k.block(mac).join()
                NOT_NOW -> if (mac != null) k.notNow(mac).join()
                OFF -> k.turnOff().join()
                MORE -> k.moreSession(15).join()
                RESTART -> k.restart().join()
            }
        }
    }

    companion object {
        const val ALLOW = "allow"; const val GUEST = "guest"; const val BLOCK = "block"; const val NOT_NOW = "not now"
        const val OFF = "off"; const val MORE = "more"; const val RESTART = "restart"
    }
}

/** After a restart of the phone or an update. Making the app is most of it: the keeper looks around by itself. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_BOOT_COMPLETED && intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val app = context.app
        if (app.keeper.state.value.prefs.alwaysOnWatch) app.watch(true)
        during(app) { app.ready() }
    }
}

sealed interface Command {
    data object On : Command
    data object Off : Command
    data object Toggle : Command
    data class AllowedOnly(val on: Boolean) : Command
    data class Timer(val minutes: Int?) : Command
}

/** What Tasker, or another app that knows the token, asks for. Null if it's nothing, or not theirs to ask. */
fun command(prefs: Prefs, token: String?, what: String?, minutes: String?): Command? {
    if (!prefs.commands || prefs.token.isEmpty() || token != prefs.token) return null
    return when (what?.trim()?.lowercase()) {
        "on" -> Command.On
        "off" -> Command.Off
        "toggle" -> Command.Toggle
        "everyone" -> Command.AllowedOnly(false)
        "allowed" -> Command.AllowedOnly(true)
        // Without a number, or with 0, there's no timer.
        "timer" -> if (minutes.isNullOrBlank()) Command.Timer(null) else minutes.trim().toIntOrNull()?.takeIf { it in 0..1440 }?.let { m -> Command.Timer(m.takeIf { it > 0 }) }
        else -> null
    }
}

class CommandReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION) return
        val app = context.app
        val c = runCatching {
            @Suppress("DEPRECATION") // Tasker sends a number as a number or as text.
            command(app.keeper.state.value.prefs, intent.getStringExtra("token"), intent.getStringExtra("do"), intent.extras?.get("minutes")?.toString())
        }.getOrNull()
        Log.add("command: ${c ?: "ignored"}")
        if (c == null) return
        during(app) {
            // Who can join and the timer are kept for later; switching now or never.
            if (!app.ready() && (c == Command.On || c == Command.Off || c == Command.Toggle)) { Log.add("not done: Shizuku isn't ready"); app.notices.needShizuku() }
            else app.keeper.run(c).join()
        }
    }

    companion object { const val ACTION = "dev.doorman.COMMAND" }
}

fun Keeper.run(command: Command): Job = when (command) {
    Command.On -> turnOn()
    Command.Off -> turnOff()
    Command.Toggle -> toggle()
    is Command.AllowedOnly -> allowedOnly(command.on)
    is Command.Timer -> timer(command.minutes)
}
