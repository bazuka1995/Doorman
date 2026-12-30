package dev.doorman

import dev.doorman.data.Prefs
import dev.doorman.data.Saved
import dev.doorman.data.Store
import dev.doorman.data.newToken
import dev.doorman.hotspot.Abilities
import dev.doorman.hotspot.Hotspot
import dev.doorman.hotspot.HotspotEvent
import dev.doorman.hotspot.Power
import dev.doorman.hotspot.Setup
import dev.doorman.hotspot.StartResult
import dev.doorman.rules.*
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** How things stand with Shizuku. */
enum class Link { Checking, NotInstalled, NotRunning, NotAllowed, Ready }

/** Something the person should know. Shown on the door screen, and those that can't wait also as a notification. */
enum class Problem {
    /** A refused device is still connected: Android ignores changes until the hotspot starts again. */
    NeedsRestart,

    /** The hotspot is on, but Shizuku stopped, so nothing can be changed and limits don't run out. */
    CantControl,
    /** Shizuku is ready, but Android's hotspot isn't as Doorman expects. */
    Unfamiliar,
    CantStart, StartRefused, NotSupported, CantStop, NotSaved, Full,
}

data class DoorState(
    val link: Link = Link.Checking,
    val power: Power = Power.Unknown,
    /** Between a tap and the hotspot really being on or off; also during a restart. */
    val busy: Boolean = false,
    /** Null until Android has said. */
    val abilities: Abilities? = null,
    val setup: Setup? = null,
    val book: Book = Book(),
    val prefs: Prefs = Prefs(),
    val problem: Problem? = null,
) {
    val on get() = power == Power.On
    val connected: List<Device> get() = book.present.mapNotNull { book.devices[it] }

    /** Whether single devices can be refused. True until the phone says otherwise. */
    val canRefuse get() = abilities?.canRefuse != false
}

/** What the keeper needs from the app around it. */
interface Outside {
    /** Wake the phone at this moment, on the clock that runs while it sleeps; null for not at all. */
    fun wakeAt(elapsed: Long?)
    fun ask(device: Device)
    fun stopAsking(mac: String)
    fun tell(problem: Problem?)

    /** Stay awake for the hotspot, or no longer. */
    fun watch(on: Boolean)
}

/**
 * Looks after the door. Everything runs one after the other on [scope]'s single thread, so two changes at once can't undo
 * each other: each takes the book as it is, changes it and hands it on to [settle], which makes Android and the clock follow.
 */
class Keeper(
    private val hotspot: Hotspot,
    private val store: Store,
    private val clock: () -> Now,
    private val scope: CoroutineScope,
    private val outside: Outside,
) {
    private val _state = MutableStateFlow(store.load().let { DoorState(book = it.book, prefs = it.prefs) })
    val state: StateFlow<DoorState> = _state.asStateFlow()

    private var book: Book
        get() = _state.value.book
        set(value) = _state.update { it.copy(book = value) }
    private var prefs: Prefs
        get() = _state.value.prefs
        set(value) = _state.update { it.copy(prefs = value) }

    private var saved: Saved? = null
    private var deadline: Job? = null
    private var check: Job? = null
    private var standDown: Job? = null
    /** The first look after the app was started: devices only get the time in between if they're still there. */
    private var resumed = true
    private var toldFull = 0L

    /** Runs [work] in turn. What goes wrong is written down, and never stops the next. */
    private fun turn(work: suspend () -> Unit) = scope.launch {
        try { work() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            Log.add("failed: ${e.javaClass.simpleName}: ${e.message?.take(160)}")
        }
    }

    // What happens

    fun onLink(link: Link) = turn {
        val was = _state.value.link
        _state.update { it.copy(link = link) }
        if (was != link) Log.add("Shizuku: $link")
        if (link == Link.Ready) try {
            hotspot.connect(::onEvent)
            if (!prefs.imported) importLists()
            _state.update { it.copy(setup = hotspot.setup()) }
            if (_state.value.problem in setOf(Problem.CantControl, Problem.Unfamiliar)) problem(null)
        } catch (e: Throwable) {
            Log.add("can't reach the hotspot: $e")
            problem(Problem.Unfamiliar)
            return@turn
        }
        settle()
    }

    fun onEvent(event: HotspotEvent) {
        turn {
            when (event) {
                is HotspotEvent.PowerIs -> onPower(event.power, event.failure)
                is HotspotEvent.Present -> {
                    Log.add("connected: ${event.macs.map { it.tail() }}")
                    book = book.tick(clock(), event.macs, resumed)
                    resumed = false
                    event.macs.forEach(outside::stopAsking)
                    settle()
                }
                is HotspotEvent.Addresses -> {
                    event.list.forEach { a ->
                        // Only of those let in: the list may be a moment behind.
                        if (a.mac in book.devices) book = book.change(a.mac) { it.copy(ip = a.ip ?: it.ip, hostName = a.hostName ?: it.hostName) }
                    }
                    save()
                }
                is HotspotEvent.Can -> {
                    if (_state.value.abilities != event.abilities) Log.add("can: ${event.abilities}")
                    _state.update { it.copy(abilities = event.abilities) }
                    settle()
                }
                is HotspotEvent.TurnedAway -> onTurnedAway(event)
            }
        }
    }

    /** Android tells every app whether the hotspot is on. Only used without Shizuku, as it can come late. */
    fun onBroadcast(power: Power) = turn { if (_state.value.link != Link.Ready) onPower(power, null) }

    private fun onPower(power: Power, failure: Int?) {
        val was = _state.value.power
        if (was == power) return
        Log.add("hotspot: $power${failure?.let { " ($it)" } ?: ""}")
        _state.update { it.copy(power = power) }
        val now = clock()
        when (power) {
            Power.On -> {
                val before = book.session
                book = book.hotspotOn(now)
                if (book.session?.started != before?.started) book = book.timer(now, prefs.timer)
                standDown?.cancel()
                outside.watch(true)
                if (_state.value.problem !in setOf(Problem.Full, Problem.CantControl)) problem(null)
                // Android's own settings write to the same place.
                if (_state.value.link == Link.Ready) runCatching { hotspot.setup() }.onSuccess { s -> _state.update { it.copy(setup = s) } }
            }
            Power.Off, Power.Failed -> {
                book = (if (resumed) book.tick(now, emptySet(), resumed = true) else book).hotspotOff(now)
                resumed = false
                check?.cancel()
                if (_state.value.problem != Problem.CantStart) problem(null)
                standDown?.cancel()
                // It may only be restarting, and Android doesn't let a stopped service start again just like that.
                standDown = turn { delay(20_000); if (!_state.value.on) outside.watch(prefs.alwaysOnWatch) }
            }
            else -> Unit
        }
        settle()
    }

    private fun onTurnedAway(event: HotspotEvent.TurnedAway) {
        val now = clock()
        Log.add("turned away: ${event.mac.tail()}${if (event.full) ", full" else ""}")
        if (event.full) {
            if (now.elapsed - toldFull > 10 * 60_000 || toldFull == 0L) { toldFull = now.elapsed; problem(Problem.Full) }
            return
        }
        val device = (book.devices[event.mac] ?: Device(event.mac, firstSeen = now.wall)).copy(askedAt = now.wall)
        book = book.with(device)
        save()
        if (device.standing == Standing.New && device.refusal(now) == null && device.quietUntil <= now.wall) outside.ask(device)
    }

    /** What another app, or an earlier Doorman, left in Android's lists. */
    private fun importLists() {
        val lists = hotspot.lists()
        val now = clock()
        lists.allowed.forEach { mac -> if (mac !in book.devices) book = book.with(Device(mac, Standing.Allowed, firstSeen = now.wall, lastSeen = now.wall)) }
        lists.blocked.forEach { mac -> if (mac !in book.devices) book = book.with(Device(mac, Standing.Blocked, firstSeen = now.wall, lastSeen = now.wall)) }
        book = book.copy(allowedOnly = book.allowedOnly || lists.allowedOnly)
        prefs = prefs.copy(imported = true)
        Log.add("found ${lists.allowed.size} allowed, ${lists.blocked.size} blocked, allowed only: ${lists.allowedOnly}")
    }

    /** Makes Android's lists, the alarm and the file follow the book. */
    private fun settle() {
        val now = clock()
        book = counted(now)
        val ready = _state.value.link == Link.Ready
        if (ready && prefs.imported && _state.value.abilities?.canRefuse == true) writeLists(now)
        if (!ready && _state.value.on && (book.allowedOnly || book.devices.values.any { it.chosen }) && _state.value.link != Link.Checking) problem(Problem.CantControl)
        if (ready && book.timeIsUp(now) && !_state.value.busy) { Log.add("timer: time is up"); turnOff() }
        schedule(now, ready)
        save()
    }

    /** Not before the first look at who's there, or devices that left while the app was away would get that time too. */
    private fun counted(now: Now) = if (resumed) book else book.tick(now)

    private fun writeLists(now: Now) {
        val want = book.lists(now)
        if (hotspot.lists() != want) {
            val ok = hotspot.write(want)
            Log.add("lists: ${want.allowed.size} allowed, ${want.blocked.size} blocked, allowed only: ${want.allowedOnly}${if (ok) "" else ", not saved"}")
            if (!ok) problem(Problem.NotSaved)
        }
        // Saved isn't the same as done: look whether they really left.
        if (_state.value.on && unwelcome(now).isNotEmpty() && check?.isActive != true) {
            check = turn {
                delay(6_000)
                val still = unwelcome(clock())
                if (_state.value.on && !_state.value.busy && still.isNotEmpty()) {
                    Log.add("still connected: ${still.map { it.tail() }}")
                    problem(Problem.NeedsRestart)
                } else if (_state.value.problem == Problem.NeedsRestart) problem(null)
            }
        }
    }

    private fun unwelcome(now: Now): Set<String> = book.lists(now).let { l ->
        book.present.filterTo(mutableSetOf()) { it in l.blocked || (l.allowedOnly && it !in l.allowed) }
    }

    /** Without Shizuku nothing can be done at the deadline. When it's back, [settle] catches up. */
    private fun schedule(now: Now, ready: Boolean) {
        val at = if (ready) book.nextDeadline(now) else null
        outside.wakeAt(at)
        deadline?.cancel()
        // The alarm is for a sleeping phone; this is on time when it's awake.
        if (at != null) deadline = turn { delay((at - now.elapsed).coerceAtLeast(1_000)); settle() }
    }

    private fun save() {
        val new = Saved(book, prefs)
        if (new != saved) { runCatching { store.save(new) }.onFailure { Log.add("not written: $it") }; saved = new }
    }

    private fun problem(problem: Problem?) {
        if (_state.value.problem == problem) return
        _state.update { it.copy(problem = problem) }
        outside.tell(problem)
    }

    // What the person asks

    fun wake() = turn { settle() }

    fun turnOn() = turn { if (!_state.value.on && !_state.value.busy && _state.value.link == Link.Ready) busy { start() } }

    fun turnOff() = turn { if (!_state.value.busy && _state.value.link == Link.Ready) busy { halt() } }

    fun toggle() = turn { if (_state.value.on || _state.value.power == Power.TurningOn) turnOff() else turnOn() }

    fun restart() = turn { if (_state.value.on && !_state.value.busy) busy { if (halt()) start() } }

    private suspend fun busy(work: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        try { work() } finally { _state.update { it.copy(busy = false) }; settle() }
    }

    private suspend fun start() {
        problem(null)
        when (hotspot.start()) {
            StartResult.Started -> if (withTimeoutOrNull(10_000) { state.first { it.on } } == null) problem(Problem.CantStart)
            StartResult.Refused -> problem(Problem.StartRefused)
            StartResult.NotSupported -> problem(Problem.NotSupported)
            StartResult.Failed -> problem(Problem.CantStart)
        }
    }

    private suspend fun halt(): Boolean {
        hotspot.stop()
        val off = withTimeoutOrNull(12_000) { state.first { it.power == Power.Off || it.power == Power.Failed } } != null
        if (!off) {
            // Or the timer would try again every second.
            book = book.timer(clock(), null)
            problem(Problem.CantStop)
        }
        return off
    }

    /** Everybody who's connected stays: they'd all be dropped otherwise. */
    fun allowedOnly(on: Boolean) = change { b ->
        if (!on) b.copy(allowedOnly = false)
        else b.present.fold(b.copy(allowedOnly = true)) { all, mac -> all.change(mac) { if (it.standing == Standing.New) it.copy(standing = Standing.Allowed) else it } }
    }

    fun allow(mac: String) = change(mac) { it.copy(standing = Standing.Allowed, pausedUntil = null, quietUntil = 0) }

    fun block(mac: String) = change(mac) { it.copy(standing = Standing.Blocked, pausedUntil = null) }

    /** No longer blocked. With *Allowed only* it has to ask again; otherwise it can just come in. */
    fun unblock(mac: String) = change(mac) { it.copy(standing = Standing.New, quietUntil = 0) }

    /** [minutes] null: until it's ended by hand. */
    fun pause(mac: String, minutes: Int?) = change(mac) { it.copy(pausedUntil = minutes?.let { m -> clock().wall + m * 60_000L } ?: FOREVER) }

    fun resume(mac: String) = change(mac) { it.copy(pausedUntil = null) }

    fun limits(mac: String, session: Int?, day: Int?) = change(mac) { it.copy(sessionLimit = session, dayLimit = day, extraSession = 0, extraToday = 0) }

    /** From now, also if it went over a while ago. */
    fun moreTime(mac: String, minutes: Int) = change(mac) { d ->
        val more = minutes * 60_000L
        fun extra(left: Long?, now: Long) = if (left == null) now else now + more + (-left).coerceAtLeast(0)
        d.copy(extraSession = extra(d.sessionLeft, d.extraSession), extraToday = extra(d.dayLeft, d.extraToday))
    }

    fun rename(mac: String, name: String) = change(mac) { it.copy(name = name.trim().take(40).ifEmpty { null }) }

    fun forget(mac: String) = turn { outside.stopAsking(mac); book = book.copy(devices = book.devices - mac); settle() }

    /** The question was swiped away: no answer, but no asking again for a while either. */
    fun notNow(mac: String) = change(mac) { it.copy(quietUntil = clock().wall + 10 * 60_000) }

    private fun change(mac: String, change: (Device) -> Device) = turn { outside.stopAsking(mac); applied { it.change(mac, change) } }
    private fun change(change: (Book) -> Book) = turn { applied(change) }

    /** Counts up to now first, so that a limit set now doesn't miss what was already used. */
    private fun applied(change: (Book) -> Book) { book = change(counted(clock())); settle() }

    /** Null for no timer. Also the time for sessions to come. */
    fun timer(minutes: Int?) = turn {
        prefs = prefs.copy(timer = minutes)
        if (_state.value.on) book = book.timer(clock(), minutes)
        settle()
    }

    /** More time for this session only. */
    fun moreSession(minutes: Int) = turn {
        val now = clock()
        val left = book.session?.ends?.let { (it - now.elapsed).coerceAtLeast(0) }
        if (left != null) book = book.copy(session = book.session?.copy(ends = now.elapsed + left + minutes * 60_000L))
        settle()
    }

    /** Restarts the hotspot if these can't be used without. Until it did, Android would ignore every block. */
    fun saveSetup(new: Setup) = turn {
        if (_state.value.link != Link.Ready) return@turn
        val old = hotspot.setup()
        val ok = new == old || hotspot.write(new)
        Log.add("settings: $new${if (ok) "" else ", not saved"}")
        _state.update { it.copy(setup = hotspot.setup()) }
        if (!ok) problem(Problem.NotSaved)
        else if (new.needsRestart(old) && _state.value.on && !_state.value.busy) busy { if (halt()) start() }
    }

    /** Reads the settings again, as they may have been changed elsewhere. */
    fun refresh() = turn { if (_state.value.link == Link.Ready) _state.update { it.copy(setup = hotspot.setup()) } }

    /** Empties Android's lists and lets everybody in, so that the hotspot works as if Doorman was never there. */
    fun handBack() = turn {
        book.devices.keys.forEach(outside::stopAsking)
        book = book.copy(devices = emptyMap(), allowedOnly = false)
        settle()
    }

    fun alwaysOnWatch(on: Boolean) = turn { prefs = prefs.copy(alwaysOnWatch = on); save(); outside.watch(on || _state.value.on) }
    fun commands(on: Boolean) = turn { prefs = prefs.copy(commands = on); save() }
    fun changeToken() = turn { prefs = prefs.copy(token = newToken()); save() }
    fun dismissProblem() = turn { problem(null) }
}
