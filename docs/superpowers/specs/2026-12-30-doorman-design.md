# Doorman: design

Approved in chat on 30 December 2026. What the checks of Android 17's source added since then is marked **Found**.

## Why

Samsung phones let you manage who is on your hotspot; Pixels don't. Doorman does it on a Pixel through Shizuku, without root. There's no
single need behind it: it should be a pleasant, trustworthy tool that is handy whenever the hotspot is on. Mostly laptops and phones connect.

The phone: Pixel 10 Pro Fold, Android 17, Shizuku installed.

## Goals

- Hotspot on and off, with who is connected: name, maker, IP address and time on.
- For each device: rename, pause, block, and a time limit for each session or each day.
- **One switch for who can join: *Everyone* or *Allowed only*.** With *Allowed only* an unknown device is turned away and a notification offers *Allow* and *Block*.
- Hotspot settings: name, password, QR code, hidden, security, band, channel, most devices at once.
- Turning off when nobody is connected (Android's own timer), or when a session timer ends.
- A quick settings tile, a notification with the timer, and Tasker commands.
- A report from the phone itself, as nobody can reach the phone from a cloud session.
- A look of its own.

## Not goals

- Data limits or data use for each device (the user doesn't mind, and Android keeps no such count without root).
- Samsung's Auto Hotspot (needs a Samsung account). A home-screen widget, presets and backup: maybe later.
- Getting round a carrier's tethering check. Never set `setExemptFromEntitlementCheck`.

## What would make it a failure

- Saying a device is blocked, or a limit is running, when it isn't.
- Restarting the hotspot, and so dropping everybody, just to block one device.
- Leaving the hotspot refusing people after Doorman is removed, with nothing to explain it.

## Approaches

| | How | For | Against |
|---|---|---|---|
| **A. From the app (chosen)** | Android's own `WifiManager` and `TetheringManager`, given Shizuku-wrapped connections and Shell's package name; a foreground service while the hotspot is on | Fewest parts. Delta proves this route on Pixels. Events keep coming if Shizuku stops | Needs the hidden API bypass. Stops if Android ends the app |
| B. A process run by Shizuku | The same calls from a Shizuku user service that outlives the app | Limits would survive the app being ended | Twice the parts. It still needs the app's alarm to wake a sleeping phone, and ends with Shizuku |
| C. Shell commands | `cmd wifi …` | Simple | Android refuses the hotspot commands without root |

Everything that touches Android's hotspot sits behind one interface (`Hotspot`), so B can replace A without touching the rest.

## How it behaves

### Who can join

Doorman's own list is the truth. Each device is *new*, *allowed* or *blocked*, and may be paused or out of time. Android's two lists and its switch are worked out from that and written together, in one go:

- Refused = blocked, paused or out of time. They go on Android's blocked list, in both modes.
- Allowed list = allowed devices that aren't refused. **Found:** Android throws an error if a device is on both lists.
- *Allowed only* turns on Android's "client control". Going there allows everyone connected at that moment, and says so; otherwise they'd all be dropped.

**Found**, and shown in the app where it matters:

- Blocking works at once, with no restart. Android refuses blocked devices silently, so Doorman can't say that a blocked device tried.
- An unknown device has no name yet, as it's turned away before it can say. The question says *Unknown device* and the end of its address.
- *Allow* can't pull a device back in. The app says to connect again on that device.
- Everything goes by the Wi-Fi address. With *Everyone*, a device that changes its address comes back as new, with fresh time. Limits only really hold with *Allowed only*, and the limit screen says so.
- Renaming the hotspot, or changing its security, probably makes known devices look new. The app warns first.
- The refusal repeats with every try: one notification per device, and 10 minutes of quiet after dismissing it.
- "Full" is refused too, but with another reason. That's no question, just a message.

### Time

- Only time spent connected counts. *Each session* means since the hotspot was switched on; reconnecting doesn't give more. A restart of under 2 minutes is the same session.
- *Each day* starts again at midnight.
- Time comes from the clock that keeps running while the phone sleeps, not from the time of day.
- A limit ends the connection by putting the device on the blocked list. *15 more minutes* can be given.
- An exact alarm wakes the phone for the next deadline: a limit, the end of a pause, the session timer, or midnight.

### Being honest

- **Found:** if the name, password, security, hidden, band or channel was changed without a restart, Android saves later blocks but ignores them until the hotspot restarts. Doorman restarts right after such a change, asking first if someone is connected. It also checks that a refused device really left within 6 seconds, and if not, says so and offers a restart.
- With Shizuku stopped, Doorman says that it can't change anything and that limits are paused. Blocked devices stay blocked. When Shizuku returns it catches up.
- Android's saved lists are read and corrected each time the hotspot comes on, as Android's own settings write the same place.
- **Found:** limits and questions need Doorman to be on watch. It watches from when it, its tile or Tasker switches the hotspot on. A setting, *Always on watch*, covers the hotspot being switched on elsewhere, for the price of a permanent quiet notification.
- *Hand back to Android* clears both lists and *Allowed only*. The README says to use it before removing the app.
- If the phone can't disconnect single devices, none of this is offered: **found**, writing it anyway would stop the hotspot from starting at all.

### Notifications

Three kinds, set apart so each can be silenced: *On watch* (quiet, with the timer and how many are connected), *Someone wants to join* (alerting), *Problems* (alerting).

### Tasker

A broadcast to `dev.doorman.COMMAND` with `token` and `do`: `on`, `off`, `toggle`, `everyone`, `allowed`, `timer` (with `minutes`). Off until switched on. A wrong token does nothing.

## The look

An idea of its own: a front door. A bottle-green door in an arched frame is the on/off button. Switched on, it swings open and warm light falls out; the number of people inside stands in the light. Everything else is quiet.

- Colours: bottle green `#12463B`, lamp light `#FFC857`, plaster `#EEF2EC`, night `#0B1F1A`, brick `#B3412E` only for refusing. Light and dark. Not Material You: the door needs its colours. (Changed on 30 Dec 2026, as the developer asked: the phone's colours are the default, the door and bar included, and these are what you get with that turned off. The lamp light always stays.)
- Headings in Bricolage Grotesque, everything else in the phone's own font, numbers with even widths.
- Words: *Everyone* / *Allowed only*, *At the door*, *Connected*, *Not let in*. Buttons say what happens.
- Folded: the door, then the switch, then people, with *Door*, *Hotspot* and *Settings* at the bottom. Unfolded: the door stays left, the rest opens on the right, split on the fold.
- With animations turned off the door just changes. Everything works with large text and TalkBack.

## Building it

- Kotlin, Compose, one activity, `dev.doorman`, Android 13 and later, built like the Homey app: versions from the commit count, releases from GitHub, a key of its own in a secret.
- Rules (lists, time, deadlines) are plain functions with tests. The hidden Android calls are tested against Google's real Android 17 library.
- A debug build can use a pretend hotspot, for the emulator and screenshots. The release build has none.
- The licence is MIT. Delta was read to learn from, not copied.

## Left to the builder

Exact spacing, animation curves, icon choice, wording of rarely seen errors.
