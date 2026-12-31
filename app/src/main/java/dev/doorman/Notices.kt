package dev.doorman

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.SystemClock
import androidx.compose.ui.graphics.toArgb
import androidx.core.app.NotificationCompat
import dev.doorman.hotspot.Power
import dev.doorman.rules.Device
import dev.doorman.ui.paint

/** All notifications. Each kind has a channel of its own, so that one can be silenced without the others. */
class Notices(private val context: Context, private val phoneColours: () -> Boolean) {
    private val manager = context.getSystemService(NotificationManager::class.java)

    fun makeChannels() = manager.createNotificationChannels(listOf(
        NotificationChannel(WATCH, context.getString(R.string.channel_watch), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) },
        NotificationChannel("ask", context.getString(R.string.channel_ask), NotificationManager.IMPORTANCE_HIGH),
        NotificationChannel("problem", context.getString(R.string.channel_problem), NotificationManager.IMPORTANCE_HIGH),
    ))

    fun show(id: Int, notification: Notification, tag: String? = null) { runCatching { manager.notify(tag, id, notification) } }

    private fun make(channel: String) = NotificationCompat.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_door)
        .setColor(paint(context, phoneColours()).leaf.toArgb())
        .setContentIntent(PendingIntent.getActivity(context, 0, Intent(context, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE))

    /** The address is part of the intent's data: Android takes two intents that only differ in their extras for the same one. */
    fun action(what: String, mac: String? = null): PendingIntent = PendingIntent.getBroadcast(
        context, 0, Intent(context, ActionReceiver::class.java).setAction(what).setData(mac?.let { Uri.fromParts("device", it, null) }),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    fun watchKey(s: DoorState): List<Any?> = listOf(s.power, s.busy, s.connected.size, s.book.allowedOnly, s.book.askAlways, s.book.session?.ends, s.problem, s.link, s.prefs.phoneColours)

    fun watch(s: DoorState): Notification = make(WATCH).apply {
        setOngoing(true); setOnlyAlertOnce(true); setSilent(true)
        val n = s.connected.size
        if (!s.on) {
            setContentTitle("On watch")
            setContentText(if (s.power == Power.Unknown && s.link != Link.Ready) "Start Shizuku so Doorman can see the hotspot" else if (s.busy || s.power == Power.TurningOn) "Switching the hotspot on" else "The hotspot is off")
            return@apply
        }
        setContentTitle(when (n) { 0 -> "Hotspot on, nobody connected"; 1 -> "Hotspot on, 1 device"; else -> "Hotspot on, $n devices" })
        setContentText(when {
            s.link != Link.Ready -> "Shizuku has stopped: limits do nothing"
            s.problem == Problem.NeedsRestart -> "Needs a restart to refuse a device"
            s.book.asksEach -> "Asks about every device"
            s.book.allowedOnly -> "Allowed devices only"
            else -> "Everyone can join"
        })
        if (s.link == Link.Ready) addAction(0, "Turn off", action(ActionReceiver.OFF))
        val ends = s.book.session?.ends
        if (ends != null && s.link == Link.Ready) {
            setWhen(System.currentTimeMillis() + ends - SystemClock.elapsedRealtime())
            setShowWhen(true); setUsesChronometer(true); setChronometerCountDown(true)
            setRequestPromotedOngoing(true)
            addAction(0, "15 more minutes", action(ActionReceiver.MORE))
        } else setShowWhen(false)
    }.build()

    fun ask(device: Device) {
        val name = device.name ?: device.hostName ?: "Unknown device"
        show(ASK_ID, make("ask")
            .setContentTitle("$name wants to join")
            .setContentText("Its address ends in ${device.mac.tail()}")
            .setAutoCancel(true).setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SOCIAL)
            // Whoever picks up a locked phone mustn't be able to let somebody in.
            .addAction(NotificationCompat.Action.Builder(0, "Allow", action(ActionReceiver.ALLOW, device.mac)).setAuthenticationRequired(true).build())
            .addAction(NotificationCompat.Action.Builder(0, "For 1 hour", action(ActionReceiver.GUEST, device.mac)).setAuthenticationRequired(true).build())
            .addAction(0, "Block", action(ActionReceiver.BLOCK, device.mac))
            .setDeleteIntent(action(ActionReceiver.NOT_NOW, device.mac))
            .build(), device.mac)
    }

    /** Android can't call a device back in: it has to try again itself. Beside the questions, as the lasting notification's channel may be off. */
    fun allowed(mac: String, s: DoorState, guest: Boolean = false) = show(ASK_ID, make("ask").setSilent(true).setContentTitle(if (guest) "Allowed for 1 hour" else "Allowed").setContentText(when {
        s.link != Link.Ready -> "Start Shizuku first. Until then it's still turned away"
        s.problem == Problem.ListsNotSaved -> "But Android didn't take the change. Open Doorman"
        s.on -> "Now connect again on that device"
        s.book.asksEach && !guest -> "You're asked again when the hotspot is on and it connects"
        else -> "It can join next time the hotspot is on"
    })
        .setAutoCancel(true).setTimeoutAfter(20_000).build(), mac)

    fun stopAsking(mac: String) = manager.cancel(mac, ASK_ID)

    /** [quiet]: the person has just seen it in the app. */
    fun tell(problem: Problem?, quiet: Boolean = false) {
        // What the person just did in the app or the tile is answered there; these are what they can't know.
        if (problem == null) return manager.cancel(PROBLEM_ID)
        show(PROBLEM_ID, make("problem").setContentTitle(problem.title).setContentText(problem.text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(problem.text)).setAutoCancel(true).setSilent(quiet)
            .apply { if (problem == Problem.NeedsRestart) addAction(0, "Restart hotspot", action(ActionReceiver.RESTART)) }
            .build())
    }

    /** Something outside the app asked for the hotspot, and nothing would happen without a word. */
    fun needShizuku() = show(SHIZUKU_ID, make("problem").setContentTitle("The hotspot wasn't switched").setContentText("Shizuku isn't running. Tap to see what to do")
        .setAutoCancel(true).build())
    fun shizukuIsBack() = manager.cancel(SHIZUKU_ID)

    companion object {
        const val SHIZUKU_ID = 4
        const val WATCH_ID = 1
        /** The channel of the lasting notification. Android needs there to be one, but the person may hide it. */
        const val WATCH = "watch"
        const val ASK_ID = 2
        const val PROBLEM_ID = 3
    }
}

val Problem.title get() = when (this) {
    Problem.NeedsRestart -> "A device is still connected"
    Problem.CantControl -> "Doorman can't control the hotspot"
    Problem.Unfamiliar -> "Doorman can't work with this phone's hotspot"
    Problem.CantStart -> "The hotspot didn't start"
    Problem.StartRefused -> "Android refused to start the hotspot"
    Problem.NotSupported -> "The hotspot isn't available"
    Problem.CantStop -> "The hotspot didn't switch off"
    Problem.NotSaved -> "Android didn't accept those settings"
    Problem.ListsNotSaved -> "Android didn't take that change"
    Problem.NotOnWatch -> "Doorman can't stay awake"
    Problem.Full -> "The hotspot is full"
}

val Problem.text get() = when (this) {
    Problem.NeedsRestart -> "The hotspot's settings were changed, so it won't refuse anyone until it restarts. That disconnects everybody for a moment."
    Problem.CantControl -> "Shizuku has stopped. Devices that were blocked, paused or out of time stay out. Limits, the timer and anything you change now wait until you start Shizuku again."
    Problem.Unfamiliar -> "Something in Android is different from what Doorman expects. Share the report in Settings, so it can be fixed."
    Problem.CantStart -> "Try once more. If Wi-Fi or Bluetooth is busy, or the band isn't allowed where you are, choose 2.4 GHz."
    Problem.StartRefused -> "Open Shizuku and check that Doorman is still allowed."
    Problem.NotSupported -> "Your carrier or the phone's settings don't allow a hotspot right now."
    Problem.CantStop -> "Switch it off in Android's settings."
    Problem.NotSaved -> "The hotspot's settings are as they were."
    Problem.ListsNotSaved -> "Who can join is still as it was before. Doorman tries again at the next change. If this stays, share the report in Settings."
    Problem.NotOnWatch -> "Android may stop it while the phone sleeps, and then nobody is asked and limits run over. In Doorman's Settings, let it work while the phone sleeps."
    Problem.Full -> "A device couldn't join. Raise the most devices at once, or disconnect one."
}
