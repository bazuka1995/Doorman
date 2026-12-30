package dev.doorman.hotspot

import dev.doorman.rules.Lists

enum class Power { Unknown, Off, TurningOn, On, TurningOff, Failed }

/** The numbers are Android's own. */
enum class Security(val code: Int) {
    Open(0), Wpa2(1), Wpa2Wpa3(2), Wpa3(3),

    /** Without a password, but still encrypted. Only shown if it was set elsewhere. */
    OpenMixed(4), OpenEncrypted(5);

    val hasPassword get() = this == Wpa2 || this == Wpa2Wpa3 || this == Wpa3
}

enum class Band(val code: Int) { G2(1), G5(2), G6(4), Both(3) }

/** What this phone's hotspot can do. Until Android has said so, nothing. */
data class Abilities(
    /** Whether single devices can be disconnected. Without it, writing a list would stop the hotspot from starting at all. */
    val canRefuse: Boolean = false,
    val maxDevices: Int = 0,
    val securities: Set<Security> = setOf(Security.Wpa2),
    val channels: Map<Band, List<Int>> = emptyMap(),
    val bothBands: Boolean = false,
)

data class Setup(
    val name: String,
    val password: String,
    val security: Security,
    val hidden: Boolean,
    val band: Band,
    /** 0 leaves it to the phone. */
    val channel: Int,
    /** 0 is as many as the phone can. */
    val maxDevices: Int,
    /** Switch off when nobody is connected. */
    val autoOff: Boolean,
    /** Null is the phone's own time, usually 10 minutes. */
    val autoOffMinutes: Int?,
) {
    /** Android only uses these once the hotspot starts again, and until then ignores every other change too. */
    fun needsRestart(old: Setup) = name != old.name || password != old.password || security != old.security ||
        hidden != old.hidden || band != old.band || channel != old.channel

    override fun toString() = "Setup($security, $band, channel $channel, max $maxDevices)" // never the name or password in a log
}

data class Address(val mac: String, val ip: String?, val hostName: String?)

sealed interface HotspotEvent {
    data class PowerIs(val power: Power, val failure: Int? = null) : HotspotEvent
    data class Present(val macs: Set<String>) : HotspotEvent
    data class Addresses(val list: List<Address>) : HotspotEvent
    data class Can(val abilities: Abilities) : HotspotEvent

    /** A device tried to join and was refused: because nobody knows it, or because the hotspot is [full]. */
    data class TurnedAway(val mac: String, val full: Boolean) : HotspotEvent
}

enum class StartResult { Started, Refused, NotSupported, Failed }

/** The phone's hotspot. Everything here may take a moment, and may throw if Shizuku has just gone. */
interface Hotspot {
    /** Starts listening. Again is harmless. */
    fun connect(onEvent: (HotspotEvent) -> Unit)
    suspend fun start(): StartResult

    /** Only asks: the power event says when it's off. */
    fun stop()
    fun setup(): Setup
    fun lists(): Lists

    /** True means Android saved it, not that a running hotspot took it. */
    fun write(lists: Lists): Boolean
    fun write(setup: Setup): Boolean
}
