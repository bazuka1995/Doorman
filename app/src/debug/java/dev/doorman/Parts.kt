package dev.doorman

import android.annotation.SuppressLint
import android.content.Context
import dev.doorman.hotspot.*
import dev.doorman.rules.Lists
import kotlinx.coroutines.*
import org.lsposed.hiddenapibypass.HiddenApiBypass

/** The real hotspot, or with `adb shell setprop debug.doorman.pretend 1` one that only pretends, for an emulator. Never in a release. */
@SuppressLint("PrivateApi")
fun parts(context: Context): Pair<Hotspot, LinkSource> {
    val pretend = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "debug.doorman.pretend") == "1"
    }.getOrDefault(false)
    if (pretend) return PretendHotspot() to PretendLink
    HiddenApiBypass.addHiddenApiExemptions("Landroid/net/")
    return SystemHotspot(context, ::throughShizuku) to ShizukuLink(context)
}

object PretendLink : LinkSource {
    private var onLink: (Link) -> Unit = {}
    override fun start(onLink: (Link) -> Unit) { this.onLink = onLink; look() }
    override fun look() = onLink(Link.Ready)
    override fun ask() = true
    override fun describe() = "pretend"
}

/** Three devices come by after it's switched on. */
class PretendHotspot : Hotspot {
    private var lists = Lists(false, emptySet(), emptySet())
    private var setup = Setup("Pretend hotspot", "not a real one", Security.Wpa2Wpa3, false, Band.G5, 0, 0, true, null)
    private var send: (HotspotEvent) -> Unit = {}
    private var here = setOf<String>()
    private var on = false
    private var known = false
    private val scope = CoroutineScope(Dispatchers.Default)
    private val visitors = listOf(
        Address("3c:06:30:00:00:01", "192.168.43.21", "MacBook-Pro"), Address("da:a1:19:00:00:02", "192.168.43.57", "Galaxy-S25"), Address("f6:22:91:00:3f:a2", "192.168.43.80", null),
    )

    override fun connect(onEvent: (HotspotEvent) -> Unit) {
        if (known) return
        known = true
        send = onEvent
        send(HotspotEvent.PowerIs(Power.Off))
        send(HotspotEvent.Can(Abilities(true, 16, setOf(Security.Open, Security.Wpa2, Security.Wpa2Wpa3, Security.Wpa3),
            mapOf(Band.G2 to (1..11).toList(), Band.G5 to listOf(36, 40, 44, 48, 149, 153, 157, 161), Band.G6 to emptyList()), true)))
    }

    override suspend fun start(): StartResult {
        send(HotspotEvent.PowerIs(Power.TurningOn)); delay(1200); on = true; send(HotspotEvent.PowerIs(Power.On))
        scope.launch { visitors.forEach { delay(2500); tries(it) } }
        return StartResult.Started
    }

    private fun tries(a: Address) {
        if (!on || a.mac in lists.blocked) return
        if (lists.allowedOnly && a.mac !in lists.allowed) return send(HotspotEvent.TurnedAway(a.mac, false))
        here = here + a.mac; send(HotspotEvent.Present(here)); send(HotspotEvent.Addresses(visitors.filter { it.mac in here }))
    }

    override fun stop() { on = false; here = emptySet(); send(HotspotEvent.PowerIs(Power.TurningOff)); scope.launch { delay(600); send(HotspotEvent.PowerIs(Power.Off)) } }
    override fun setup() = setup
    override fun lists() = lists
    override fun write(setup: Setup): Boolean { this.setup = setup; return true }
    override fun write(lists: Lists): Boolean {
        this.lists = lists
        val stay = here.filter { it !in lists.blocked && (!lists.allowedOnly || it in lists.allowed) }.toSet()
        if (stay != here) { here = stay; send(HotspotEvent.Present(here)) }
        return true
    }
}
