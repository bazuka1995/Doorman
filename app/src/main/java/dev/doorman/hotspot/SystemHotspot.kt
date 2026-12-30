package dev.doorman.hotspot

import android.content.Context
import android.content.ContextWrapper
import android.net.MacAddress
import android.os.IBinder
import dev.doorman.Log
import dev.doorman.brief
import dev.doorman.rules.Lists
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Proxy
import java.util.concurrent.Executor
import java.util.function.Supplier

private const val SHELL = "com.android.shell"
private const val WIFI = 0 // TETHERING_WIFI
private const val ALREADY_ON = 18 // TETHER_ERROR_DUPLICATE_REQUEST

/** Shizuku calls as Android's Shell, and Android checks that the package named belongs to the caller. */
private class ShellContext(base: Context) : ContextWrapper(base) {
    override fun getOpPackageName() = SHELL
    override fun getAttributionTag(): String? = null
}

/** Calls by name, as these classes aren't in the public SDK. Errors come out as they were thrown inside. */
internal fun Any.call(name: String, vararg args: Any?): Any? = find(javaClass, name, args).invokeOn(this, args)

internal fun find(type: Class<*>, name: String, args: Array<out Any?>) =
    type.methods.firstOrNull { m ->
        m.name == name && m.parameterCount == args.size &&
            m.parameterTypes.zip(args).all { (p, a) -> if (a == null) !p.isPrimitive else p.kotlin.javaObjectType.isInstance(a) }
    } ?: throw NoSuchMethodException("${type.name}.$name/${args.size}")

private fun java.lang.reflect.Method.invokeOn(on: Any?, args: Array<out Any?>): Any? =
    try { invoke(on, *args) } catch (e: InvocationTargetException) { throw e.targetException }

/** An object for one of Android's hidden callback interfaces. What isn't handled is ignored, also methods of later versions. */
private fun listener(type: Class<*>, handle: (String, Array<out Any?>) -> Unit): Any =
    Proxy.newProxyInstance(SystemHotspot::class.java.classLoader, arrayOf(type)) { self, method, args ->
        when (method.name) {
            "hashCode" -> System.identityHashCode(self)
            "equals" -> self === args?.get(0)
            "toString" -> "Doorman"
            else -> {
                runCatching { handle(method.name, args ?: emptyArray()) }.onFailure { Log.add("event ${method.name}: ${it.brief()}") }
                null
            }
        }
    }

/**
 * Android's own hotspot classes, given a connection that goes through Shizuku. Using those rather than the bare calls
 * underneath leaves the differences between Android versions to Android.
 */
class SystemHotspot(context: Context, private val service: (String) -> IBinder) : Hotspot {
    private val shell = ShellContext(context)
    private val now = Executor { it.run() }

    private val wifi: Any by lazy {
        val inner = Class.forName("android.net.wifi.IWifiManager\$Stub").getMethod("asInterface", IBinder::class.java).invoke(null, service("wifi"))
        val make = Class.forName("android.net.wifi.WifiManager").declaredConstructors.first {
            it.parameterCount >= 2 && it.parameterTypes[0] == Context::class.java && it.parameterTypes[1].name == "android.net.wifi.IWifiManager"
        }
        make.isAccessible = true
        // Some versions also want a Looper.
        if (make.parameterCount == 2) make.newInstance(shell, inner) else make.newInstance(shell, inner, shell.mainLooper)
    }

    private val tethering: Any by lazy {
        val make = Class.forName("android.net.TetheringManager").getDeclaredConstructor(Context::class.java, Supplier::class.java)
        make.isAccessible = true
        make.newInstance(shell, Supplier { service("tethering") })
    }

    // Kept, as Android only holds on to them loosely.
    private var softAp: Any? = null
    private var clients: Any? = null
    private var both = false

    @Synchronized
    override fun connect(onEvent: (HotspotEvent) -> Unit) {
        if (softAp == null) {
            val l = listener(Class.forName("android.net.wifi.WifiManager\$SoftApCallback")) { name, args -> softApEvent(name, args)?.let(onEvent) }
            wifi.call("registerSoftApCallback", now, l)
            softAp = l
        }
        // Only for names and IP addresses: without them the rest still works.
        if (clients == null) runCatching {
            val l = listener(Class.forName("android.net.TetheringManager\$TetheringEventCallback")) { name, args ->
                if (name == "onClientsChanged") onEvent(HotspotEvent.Addresses((args[0] as Collection<*>).mapNotNull { address(it!!) }))
            }
            tethering.call("registerTetheringEventCallback", now, l)
            clients = l
        }.onFailure { Log.add("no names or addresses: ${it.brief()}") }
    }

    private fun softApEvent(name: String, args: Array<out Any?>): HotspotEvent? = when (name) {
        "onStateChanged" -> {
            val state = args[0] as? Int ?: args[0]!!.call("getState") as Int
            val failure = if (state != 14) null else args.getOrNull(1) as? Int ?: runCatching { args[0]!!.call("getFailureReason") as Int }.getOrNull()
            power(state)?.let { HotspotEvent.PowerIs(it, failure) }
        }
        // It also comes for each band by itself; the one with a single list has everybody.
        "onConnectedClientsChanged" -> if (args.size == 1) HotspotEvent.Present((args[0] as List<*>).mapTo(sortedSetOf()) { it!!.mac() }) else null
        "onCapabilityChanged" -> HotspotEvent.Can(abilities(args[0]!!))
        "onBlockedClientConnecting" -> HotspotEvent.TurnedAway(args[0]!!.mac(), full = args[1] == 1)
        else -> null
    }

    private fun Any.mac() = call("getMacAddress").toString().lowercase()

    private fun address(client: Any): Address? {
        if (client.call("getTetheringType") != WIFI) return null
        val all = client.call("getAddresses") as List<*>
        val ips = all.mapNotNull { (it!!.call("getAddress") as android.net.LinkAddress).address }
        val ip = ips.firstOrNull { it is java.net.Inet4Address } ?: ips.firstOrNull()
        return Address(client.mac(), ip?.hostAddress, all.firstNotNullOfOrNull { it!!.call("getHostname") as String? }?.takeIf { it.isNotBlank() })
    }

    private fun abilities(cap: Any): Abilities {
        fun can(bit: Int) = cap.call("areFeaturesSupported", 1L shl bit) as Boolean
        // Asked anew each time, but without Shizuku there's no answer, and then the last one holds.
        runCatching { wifi.call("isBridgedApConcurrencySupported") as Boolean }.onSuccess { both = it }
        return Abilities(
            canRefuse = can(1),
            maxDevices = cap.call("getMaxSupportedClients") as Int,
            securities = buildSet {
                add(Security.Open); add(Security.Wpa2)
                if (can(2)) { add(Security.Wpa2Wpa3); add(Security.Wpa3) }
            },
            channels = listOf(Band.G2, Band.G5, Band.G6).associateWith { band ->
                runCatching { (cap.call("getSupportedChannelList", band.code) as IntArray).sorted() }.getOrDefault(emptyList())
            },
            bothBands = both,
        )
    }

    override suspend fun start(): StartResult {
        repeat(3) { attempt ->
            val code = startOnce()
            Log.add("start: $code")
            when (code) {
                0, ALREADY_ON -> return StartResult.Started
                14 -> return StartResult.Refused
                3 -> return StartResult.NotSupported
                // Often only because the last one is still stopping.
                else -> if (attempt < 2) delay(1500)
            }
        }
        return StartResult.Failed
    }

    /** Without settings of its own, so that Android uses the saved ones. With others, it would ignore later changes to the lists. */
    private suspend fun startOnce(): Int? {
        val done = CompletableDeferred<Int>()
        val request = Class.forName("android.net.TetheringManager\$TetheringRequest\$Builder").getConstructor(Int::class.java).newInstance(WIFI).call("build")
        val l = listener(Class.forName("android.net.TetheringManager\$StartTetheringCallback")) { name, args ->
            when (name) {
                "onTetheringStarted" -> done.complete(0)
                "onTetheringFailed" -> done.complete(args[0] as Int)
            }
        }
        tethering.call("startTethering", request, now, l)
        return withTimeoutOrNull(20_000) { done.await() }
    }

    override fun stop() { tethering.call("stopTethering", WIFI) }

    private fun config() = wifi.call("getSoftApConfiguration")!!

    override fun setup() = readSetup(config())
    override fun lists() = readLists(config())
    override fun write(lists: Lists) = save { withLists(it, lists) }
    override fun write(setup: Setup) = save { withSetup(it, setup) }

    /** Always starts from what Android has now, so that nothing Doorman doesn't know about is lost. */
    private fun save(change: (Any) -> Any): Boolean = try {
        wifi.call("setSoftApConfiguration", change(config())) as Boolean
    } catch (e: IllegalArgumentException) {
        Log.add("refused by Android: ${e.javaClass.simpleName}")
        false
    }
}

fun power(state: Int): Power? = when (state) {
    10 -> Power.TurningOff
    11 -> Power.Off
    12 -> Power.TurningOn
    13 -> Power.On
    14 -> Power.Failed
    else -> null
}

private fun builder(config: Any): Any =
    Class.forName("android.net.wifi.SoftApConfiguration\$Builder").getConstructor(config.javaClass).newInstance(config)

internal fun readLists(config: Any): Lists {
    fun macs(name: String) = (config.call(name) as List<*>).mapTo(sortedSetOf()) { it.toString().lowercase() }
    return Lists(config.call("isClientControlByUserEnabled") as Boolean, macs("getAllowedClientList"), macs("getBlockedClientList"))
}

internal fun withLists(config: Any, lists: Lists): Any = builder(config).run {
    call("setClientControlByUserEnabled", lists.allowedOnly)
    call("setAllowedClientList", (lists.allowed - lists.blocked).map(MacAddress::fromString))
    call("setBlockedClientList", lists.blocked.map(MacAddress::fromString))
    call("build")!!
}

internal fun readSetup(config: Any): Setup {
    // Two entries are two hotspots at once. One entry with several bits means Android picks one of them, usually the fastest.
    val bands = config.call("getBands") as IntArray
    val channels = config.call("getChannels") as android.util.SparseIntArray
    val timeout = config.call("getShutdownTimeoutMillis") as Long
    return Setup(
        name = config.call("getSsid") as String? ?: "",
        password = config.call("getPassphrase") as String? ?: "",
        security = Security.entries.firstOrNull { it.code == config.call("getSecurityType") } ?: Security.Wpa2,
        hidden = config.call("isHiddenSsid") as Boolean,
        band = when {
            bands.size > 1 -> Band.Both
            bands.first() and Band.G6.code != 0 -> Band.G6
            bands.first() and Band.G5.code != 0 -> Band.G5
            else -> Band.G2
        },
        channel = if (channels.size() == 1) channels.valueAt(0) else 0,
        maxDevices = config.call("getMaxNumberOfClients") as Int,
        autoOff = config.call("isAutoShutdownEnabled") as Boolean,
        autoOffMinutes = if (timeout > 0) (timeout / 60_000).toInt().coerceAtLeast(1) else null,
    )
}

/** Only touches what's different: writing the same band again could count as a change that needs a restart. */
internal fun withSetup(config: Any, new: Setup): Any = builder(config).run {
    val old = readSetup(config)
    if (new.name != old.name) call("setSsid", new.name)
    if (new.password != old.password || new.security != old.security) {
        call("setPassphrase", if (new.security.hasPassword) new.password else null, new.security.code)
    }
    if (new.hidden != old.hidden) call("setHiddenSsid", new.hidden)
    if (new.band != old.band || new.channel != old.channel) when {
        new.band == Band.Both -> call("setBands", intArrayOf(Band.G2.code, Band.G5.code))
        new.channel != 0 -> call("setChannel", new.channel, new.band.code)
        else -> call("setBand", new.band.code)
    }
    if (new.maxDevices != old.maxDevices) call("setMaxNumberOfClients", new.maxDevices)
    if (new.autoOff != old.autoOff) call("setAutoShutdownEnabled", new.autoOff)
    if (new.autoOffMinutes != old.autoOffMinutes) call("setShutdownTimeoutMillis", new.autoOffMinutes?.let { it * 60_000L } ?: -1L)
    call("build")!!
}
