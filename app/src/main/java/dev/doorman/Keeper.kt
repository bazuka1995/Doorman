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

/** A refused device is normally gone within a second or two. */
private const val LEAVE_WITHIN = 6_000L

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
    CantStart, StartRefused, NotSupported, CantStop,

    /** Android refused the hotspot's settings, or the lists of who may join. */
    NotSaved, ListsNotSaved,
    Full,

    /** Android doesn't let Doorman stay awake, so it misses who comes and goes. */
    NotOnWatch,
}

/** Something to say once, for a few seconds. [at] is when, on the clock that keeps running. */
data class Said(val text: String, val at: Long)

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
    val said: Said? = null,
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
    private val _state = MutableStateFlow(store.load().let { s ->
        // Who was here before the phone restarted isn't here now.
        DoorState(book = if (s.book.tick?.boot == clock().boot) s.book else s.book.nobodyHere(), prefs = s.prefs)
    })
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
    private var retry: Job? = null
    /** The first look after the app was started: devices only get the time in between if they're still there. */
    private var resumed = true
    private var toldFull = 0L
    /** The problem is that connecting failed, so that only connecting well ends it. */
    private var cantConnect = false
    /** When a restart was given up on, as the hotspot took too long to stop. If it still does, it's started again. */
    private var restartAsked: Long? = null
    /** Refused devices that are still connected, and since when they should have left. */
    private var leaving = mapOf<String, Long>()
    private var dismissed = setOf<String>()

    /** Runs [work] in turn. What goes wrong is written down, and never stops the next. */
    private fun turn(work: suspend () -> Unit) = scope.launch {
        try { work() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) {
            failed(e)
        }
    }

    /** Never silent: a tap that does nothing is the one thing nobody can report. If Shizuku just died, its own message follows. */
    private fun failed(e: Throwable, problem: Problem = Problem.Unfamiliar) {
        Log.add("failed: ${e.brief()}")
        if (_state.value.link == Link.Ready) problem(problem)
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
            if (_state.value.problem == Problem.CantControl || (cantConnect && _state.value.problem == Problem.Unfamiliar)) problem(null)
            cantConnect = false
            // Android says what the phone can do right after connecting. Without that no list is ever written.
            if (was != link) turn {
                delay(8_000)
                if (_state.value.link == Link.Ready && _state.value.abilities == null) { Log.add("never heard what the hotspot can do"); problem(Problem.Unfamiliar) }
            }
        } catch (e: Throwable) {
            cantConnect = true
            failed(e)
            return@turn
        } else if (_state.value.problem == Problem.Unfamiliar) problem(null)
        settle()
    }

    fun onEvent(event: HotspotEvent) {
        turn {
            when (event) {
                is HotspotEvent.PowerIs -> onPower(event.power, event.failure)
                is HotspotEvent.Present -> {
                    Log.add("connected: ${event.macs.map { it.tail() }}")
                    if (_state.value.problem == Problem.Full && !event.macs.containsAll(book.present)) problem(null)
                    if (resumed && book.allowWhoIsHere) book = book.welcome(event.macs)
                    book = book.tick(clock(), event.macs, resumed).copy(allowWhoIsHere = false)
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
                    // The answer only came late.
                    if (_state.value.abilities == null && _state.value.problem == Problem.Unfamiliar && !cantConnect) problem(null)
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
        // Doorman was away, and this session is an old one: its timer mustn't end a hotspot that was only just switched on, nor does the time
        // in between count for anyone. If the time was up only just now, it's the timer's own alarm that started Doorman.
        val old = book.session
        val away = resumed && book.tick.let { it == null || it.boot != now.boot || now.elapsed - it.elapsed > RESTART_GRACE }
        if (away && old != null && (power != Power.On || old.ends?.let { now.elapsed - it > RESTART_GRACE } == true)) book = book.nobodyHere().copy(session = null, tick = null)
        when (power) {
            Power.On -> {
                val before = book.session
                book = book.hotspotOn(now)
                val ends = book.session?.ends
                if (book.session?.started != before?.started || (before?.wentOff != null && (ends == null || ends <= now.elapsed))) book = book.timer(now, prefs.timer)
                restartAsked = null
                if (_state.value.problem in setOf(Problem.CantStart, Problem.StartRefused, Problem.NotSupported, Problem.CantStop, Problem.NeedsRestart)) problem(null)
                // Android's own settings write to the same place.
                if (_state.value.link == Link.Ready) runCatching { hotspot.setup() }.onSuccess { s -> _state.update { it.copy(setup = s) } }
            }
            Power.Off, Power.Failed -> {
                book = (if (resumed) book.tick(now, emptySet(), resumed = true) else book).hotspotOff(now).copy(allowWhoIsHere = false)
                resumed = false
                stopAskingAll()
                if (_state.value.problem in setOf(Problem.CantStop, Problem.NeedsRestart, Problem.Full, Problem.CantControl, Problem.NotOnWatch)) problem(null)
                standDown()
                val asked = restartAsked
                restartAsked = null
                if (asked != null && now.elapsed - asked < RESTART_GRACE && !_state.value.busy) turnOn()
            }
            else -> Unit
        }
        settle()
    }

    /** Not at once: it may only be restarting, and Android doesn't let a stopped service start again just like that. */
    private fun standDown() {
        standDown?.cancel()
        standDown = turn { delay(20_000); if (!_state.value.on && !_state.value.busy) outside.watch(prefs.alwaysOnWatch) }
    }

    private fun stopAskingAll() = book.devices.values.forEach { if (it.askedAt > 0) outside.stopAsking(it.mac) }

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
        if (!book.admits(device, now) && device.refusal(now) == null && device.quietUntil <= now.wall) outside.ask(device)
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

    /** Makes Android's lists, the alarm and the file follow the book. Each goes on if another fails. */
    private fun settle() {
        val now = clock()
        book = counted(now)
        val ready = _state.value.link == Link.Ready
        if (ready && prefs.imported && _state.value.abilities?.canRefuse == true) {
            if (writeLists(now)) lookWhoLeft(now)
        }
        val matters = book.allowedOnly || book.session?.ends != null || book.devices.values.any { it.chosen }
        if (!ready && _state.value.on && matters && _state.value.link != Link.Checking) problem(Problem.CantControl)
        if (_state.value.on || prefs.alwaysOnWatch) outside.watch(true) // again, if Android refused it before or the person stopped it
        if (ready && _state.value.on && book.timeIsUp(now) && !_state.value.busy) { Log.add("timer: time is up"); turnOff() }
        schedule(now, ready)
        save()
    }

    /** Not before the first look at who's there, or devices that left while the app was away would get that time too. */
    private fun counted(now: Now) = if (resumed) book else book.tick(now)

    private fun writeLists(now: Now): Boolean {
        // Not known yet who's here: with *Ask every time* somebody may have come in while Doorman was away, and would be dropped.
        val want = book.lists(now).let { if (resumed && book.asksEach) it.copy(allowed = it.allowed + (runCatching { hotspot.lists().allowed }.getOrDefault(emptySet()) - it.blocked)) else it }
        val ok = try { hotspot.lists() == want || hotspot.write(want).also { ok ->
            Log.add("lists: ${want.allowed.size} allowed, ${want.blocked.size} blocked, allowed only: ${want.allowedOnly}${if (ok) "" else ", not saved"}")
        } } catch (e: Throwable) { Log.add("lists failed: ${e.brief()}"); false }
        if (!ok) problem(Problem.ListsNotSaved) else if (_state.value.problem == Problem.ListsNotSaved) problem(null)
        return ok
    }

    /** Saved isn't the same as done. Whoever is refused gets [LEAVE_WITHIN] to be gone. */
    private fun lookWhoLeft(now: Now) {
        val stay = if (_state.value.on) unwelcome(now) else emptySet()
        leaving = stay.associateWith { leaving[it] ?: now.elapsed }
        dismissed = dismissed intersect stay
        check?.cancel()
        val (late, soon) = leaving.entries.partition { now.elapsed - it.value >= LEAVE_WITHIN }
        if (late.isEmpty() && _state.value.problem == Problem.NeedsRestart) problem(null)
        if (!_state.value.busy && late.any { it.key !in dismissed } && _state.value.problem != Problem.NeedsRestart && _state.value.problem != Problem.CantStop) {
            Log.add("still connected: ${late.map { it.key.tail() }}")
            problem(Problem.NeedsRestart)
        }
        soon.minOfOrNull { it.value }?.let { check = turn { delay(it + LEAVE_WITHIN - now.elapsed); settle() } }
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
        // And written down now and then: if the phone goes off, that's when they were last here.
        val look = if (_state.value.on && book.present.isNotEmpty()) now.elapsed + 10 * 60_000 else null
        listOfNotNull(at, look).minOrNull()?.let { next -> deadline = turn { delay((next - now.elapsed).coerceAtLeast(1_000)); settle() } }
    }

    private fun save() {
        val new = Saved(book, prefs)
        if (new == saved) return
        try { store.save(new); saved = new } catch (e: Exception) {
            Log.add("not written: ${e.brief()}")
            if (retry?.isActive != true) retry = turn { delay(60_000); retry = null; save() }
        }
    }

    private fun problem(problem: Problem?) {
        if (_state.value.problem == problem) return
        _state.update { it.copy(problem = problem) }
        outside.tell(problem)
    }

    // What the person asks

    fun wake() = turn { settle() }

    fun turnOn() = turn { on() }
    fun turnOff() = turn { restartAsked = null; off() }

    /** Right after the app was started it takes Android a moment to say whether the hotspot is on. */
    private suspend fun known() = withTimeoutOrNull(2_000) { state.first { it.power != Power.Unknown } }

    fun toggle() = turn {
        known()
        restartAsked = null
        if (_state.value.on || _state.value.power == Power.TurningOn) off() else on()
    }

    fun restart() = turn { known(); if (_state.value.on && !_state.value.busy) busy { again() } }

    private suspend fun on() { if (!_state.value.on && !_state.value.busy && _state.value.link == Link.Ready) busy { start() } }
    private suspend fun off() { if (!_state.value.busy && _state.value.link == Link.Ready) busy { halt() } }
    private suspend fun again() { if (halt()) start() else restartAsked = clock().elapsed }

    private suspend fun busy(work: suspend () -> Unit) {
        _state.update { it.copy(busy = true) }
        try { work() } finally { _state.update { it.copy(busy = false) }; settle() }
    }

    private suspend fun start() {
        // Now, as Android allows it right after a tap and maybe not once the hotspot is on.
        outside.watch(true)
        if (_state.value.problem != Problem.Unfamiliar) problem(null)
        // What's left of an earlier try. Until Android 15 the answer comes before the hotspot changes.
        if (_state.value.power == Power.Failed) _state.update { it.copy(power = Power.Off) }
        val result = try { hotspot.start() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { failed(e); standDown(); return }
        when (result) {
            StartResult.Started -> {
                withTimeoutOrNull(10_000) { state.first { it.on || it.power == Power.Failed } }
                if (!_state.value.on) problem(Problem.CantStart) else if (_state.value.problem == Problem.Unfamiliar && !cantConnect && _state.value.abilities != null) problem(null)
            }
            StartResult.Refused -> problem(Problem.StartRefused)
            StartResult.NotSupported -> problem(Problem.NotSupported)
            StartResult.Failed -> problem(Problem.CantStart)
        }
        if (!_state.value.on) standDown()
    }

    private suspend fun halt(): Boolean {
        val asked = try { hotspot.stop(); true } catch (e: Throwable) { Log.add("stop failed: ${e.brief()}"); false }
        val off = asked && withTimeoutOrNull(12_000) { state.first { it.power == Power.Off || it.power == Power.Failed } } != null
        if (!off) {
            // Or the timer would try again at once, for ever.
            if (book.timeIsUp(clock())) book = book.timer(clock(), null)
            problem(Problem.CantStop)
        }
        return off
    }

    /** Everybody who's connected stays: they'd all be dropped otherwise. */
    fun allowedOnly(on: Boolean) = change { b ->
        if (!on) stopAskingAll()
        if (!on) b.copy(allowedOnly = false, allowWhoIsHere = false)
        else if (b.allowedOnly) b // Nothing is switched: a guest whose time is over mustn't be let in for good.
        else b.copy(allowedOnly = true, allowWhoIsHere = b.allowWhoIsHere || (resumed && !b.allowedOnly)).welcome(b.present)
    }

    /** Whoever has left has to be let in again, or no longer. Those who are in stay. */
    fun askAlways(on: Boolean) = change { b ->
        if (b.askAlways == on) b
        else b.copy(askAlways = on, devices = b.devices.mapValues { (mac, d) -> if (mac in b.present) d else d.copy(pass = 0) }).let { new -> if (!b.allowedOnly) new else new.copy(allowWhoIsHere = b.allowWhoIsHere || resumed).welcome(b.present.filterTo(mutableSetOf()) { b.admits(b.devices[it] ?: Device(it), clock()) }) }
    }

    /** With *Ask every time* they're only let in for now, or all of them would be allowed for good once that's switched off. */
    private fun Book.welcome(macs: Set<String>) = macs.fold(this) { all, mac ->
        all.change(mac) { if (it.guestLeft(clock()) != null) it else it.copy(standing = if (it.standing == Standing.New && !askAlways) Standing.Allowed else it.standing, pass = FOREVER) }
    }

    /** What it was allowed before is kept, for when *Ask every time* is switched off. */
    fun allow(mac: String) = letIn(mac) { d ->
        val standing = if (!book.asksEach || (d.standing == Standing.Allowed && d.guestUntil == null)) Standing.Allowed else Standing.New
        d.copy(standing = standing, pausedUntil = null, quietUntil = 0, guestUntil = null).mayCome()
    }

    /** With *Ask every time*: it needn't be asked about for as long as it's here, or takes to come in. */
    private fun Device.mayCome() = copy(pass = if (mac in book.present) FOREVER else clock().wall + JOIN_WITHIN, askedAt = 0)

    /** Allowed for [minutes], or that much longer if it's a guest already. Someone who's always allowed stays so. */
    fun guest(mac: String, minutes: Int) = letIn(mac) { d ->
        val now = clock()
        if (if (book.asksEach) d.pass == FOREVER else d.allowed(now) && d.guestUntil == null) d.copy(pausedUntil = null)
        else d.copy(pass = 0, askedAt = 0, standing = Standing.Allowed, pausedUntil = null, quietUntil = 0, guestUntil = now.wall + (d.guestLeft(now) ?: 0) + minutes * 60_000L)
    }

    fun block(mac: String) = change(mac) { it.copy(standing = Standing.Blocked, pausedUntil = null, guestUntil = null) }

    /** No longer blocked. With *Allowed only* it has to ask again; otherwise it can just come in. */
    fun unblock(mac: String) = letIn(mac) { it.copy(standing = Standing.New, quietUntil = 0) }

    /** [minutes] null: until it's ended by hand. */
    fun pause(mac: String, minutes: Int?) = change(mac) { it.copy(pausedUntil = minutes?.let { m -> clock().wall + m * 60_000L } ?: FOREVER) }

    fun resume(mac: String) = letIn(mac) { it.copy(pausedUntil = null).mayCome() }

    fun limits(mac: String, session: Int?, day: Int?) = change(mac) {
        // More time given on one limit stays when the other is changed.
        it.copy(sessionLimit = session, dayLimit = day, extraSession = if (session == it.sessionLimit) it.extraSession else 0, extraToday = if (day == it.dayLimit) it.extraToday else 0)
    }

    /** From now, also if it went over a while ago. */
    fun moreTime(mac: String, minutes: Int) = letIn(mac) { d ->
        val more = minutes * 60_000L
        fun extra(left: Long?, now: Long) = if (left == null) now else now + more + (-left).coerceAtLeast(0)
        d.copy(extraSession = extra(d.sessionLeft, d.extraSession), extraToday = extra(d.dayLeft, d.extraToday)).mayCome()
    }

    fun rename(mac: String, name: String) = change(mac) { it.copy(name = name.trim().take(40).ifEmpty { null }) }

    fun forget(mac: String) = turn { outside.stopAsking(mac); applied { it.forget(setOf(mac)) } }

    /** Whoever is connected keeps what Android said about it, as it only says so once. */
    private fun Book.forget(macs: Set<String>) = copy(visits = visits.filter { it.mac !in macs || it.to == null }, devices = devices - macs + devices.values.filter { it.mac in macs && it.mac in present }
        .associate { it.mac to Device(it.mac, hostName = it.hostName, ip = it.ip, firstSeen = it.firstSeen, lastSeen = it.lastSeen) })

    /** Who was here before. Those who are here now stay in it. */
    fun clearHistory() = change { b -> b.copy(visits = b.visits.filter { it.to == null }) }

    /** The question was swiped away: no answer, but no asking again for a while either. */
    fun notNow(mac: String) = change(mac) { it.copy(quietUntil = clock().wall + 10 * 60_000) }

    /** Android can't call a device back in, so somebody has to. */
    private fun letIn(mac: String, change: (Device) -> Device) = turn {
        outside.stopAsking(mac)
        applied { it.change(mac, change) }
        val s = _state.value
        if (s.on && s.link == Link.Ready && s.problem != Problem.ListsNotSaved && mac !in s.book.present && s.book.devices[mac]?.refusal(clock()) == null) say("Now connect again on that device")
    }

    private fun say(text: String) = _state.update { it.copy(said = Said(text, clock().elapsed)) }

    private fun change(mac: String, change: (Device) -> Device) = turn { outside.stopAsking(mac); applied { it.change(mac, change) } }
    private fun change(change: (Book) -> Book) = turn { applied(change) }

    /** Counts up to now first, so that a limit set now doesn't miss what was already used. */
    private fun applied(change: (Book) -> Book) { book = change(counted(clock())); settle() }

    /** Null for no timer. Also the time for sessions to come. */
    fun timer(minutes: Int?) = turn {
        prefs = prefs.copy(timer = minutes)
        // While it's off, the time starts once it's on. Not known yet counts as on: if it's off after all, the time starts anew.
        book = book.timer(clock(), minutes.takeIf { _state.value.on || _state.value.power == Power.Unknown })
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
        val ok = try { new == old || hotspot.write(new) } catch (e: Throwable) { Log.add("settings failed: ${e.brief()}"); false }
        Log.add("settings: $new${if (ok) "" else ", not saved"}")
        _state.update { it.copy(setup = hotspot.setup()) }
        if (!ok) return@turn problem(Problem.NotSaved)
        if (_state.value.problem == Problem.NotSaved || _state.value.problem == Problem.Full) problem(null)
        if (new.needsRestart(old) && _state.value.on && !_state.value.busy) busy { again() } else say("Saved")
    }

    /** Reads the settings again, as they may have been changed elsewhere. */
    fun refresh() = turn { if (_state.value.link == Link.Ready) _state.update { it.copy(setup = hotspot.setup()) } }

    /** Empties Android's lists and lets everybody in, so that the hotspot works as if Doorman was never there. Android first: once
     *  Doorman has forgotten, nothing would show who's still refused. */
    fun handBack() = turn {
        if (_state.value.link != Link.Ready) return@turn say("Start Shizuku first")
        val nobody = Lists(false, emptySet(), emptySet())
        val ok = try { hotspot.lists() == nobody || hotspot.write(nobody) } catch (e: Throwable) { Log.add("hand back failed: ${e.brief()}"); false }
        Log.add("handed back: $ok")
        if (!ok) return@turn problem(Problem.ListsNotSaved)
        book.devices.keys.forEach(outside::stopAsking)
        applied { it.forget(it.devices.keys).copy(allowedOnly = false, askAlways = false) }
        say("Done. You can remove Doorman now")
    }

    /** Android said no to staying awake, or did after all. */
    fun onWatch(ok: Boolean) = turn {
        if (!ok && _state.value.on && _state.value.problem == null) problem(Problem.NotOnWatch)
        if (ok && _state.value.problem == Problem.NotOnWatch) problem(null)
    }

    fun alwaysOnWatch(on: Boolean) = turn { prefs = prefs.copy(alwaysOnWatch = on); save(); outside.watch(on || _state.value.on) }
    fun commands(on: Boolean) = turn { prefs = prefs.copy(commands = on); save() }
    fun phoneColours(on: Boolean) = turn { prefs = prefs.copy(phoneColours = on); save() }
    fun glassBar(on: Boolean) = turn { prefs = prefs.copy(glassBar = on); save() }
    fun barOpacity(percent: Int) = turn { prefs = prefs.copy(barOpacity = percent.coerceIn(0, 100)); save() }
    fun changeToken() = turn { prefs = prefs.copy(token = newToken()); save() }
    fun dismissProblem() = turn { if (_state.value.problem == Problem.NeedsRestart) dismissed = leaving.keys; if (_state.value.problem == Problem.CantStop) restartAsked = null; problem(null) }
}
