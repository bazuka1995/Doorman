# Doorman: notes for Claude

Manages a Pixel's Wi-Fi hotspot through Shizuku, as Samsung phones can by themselves. [README.md](README.md) is for the user; this is what you need to work on it.
The [design](docs/superpowers/specs/2026-12-30-doorman-design.md) says what was agreed and why. This repository is public: no keys, personal details, hotspot names or whole addresses in it.

- The developer isn't a programmer. Plain words, exact clicks. Commit and push to `main`; no feature branches.
- Phone: Pixel 10 Pro Fold, Android 17, stock Shizuku. Mostly laptops and phones connect.
- They asked for a timer (whole hotspot and per device) and a switch between everyone and allowed only. They don't want data limits per device.

## Status (30 Dec 2026)
**Never tried on a phone.** Rules, keeper and screens have unit tests; Android's hidden classes are tested against the real ones of Android 13 and 16 (`SystemHotspotTest`) and
were read in the source of 17. The emulator only has a pretend hotspot (debug build, `setprop debug.doorman.pretend 1`).

To try first, in this order, as each depends on the one before:
1. Shizuku's question appears, and the door opens and closes the hotspot.
2. The report's `Can:` line says `canRefuse=true`. If not, no device can be refused, and nothing in the lists may be written.
3. With *Allowed only*, an unknown device leads to a question.
4. *Block* drops a device within a few seconds while others stay.
5. After *Allow* it can join.
6. A 1 minute limit ends on time with the screen off.

Then: blocking after a password change; whether Android's own hotspot screen keeps the lists; the tile after a restart of the phone; Data Saver; Tasker with the app closed; the QR code of a WPA3 hotspot on an iPhone (`T:SAE`; if it fails, try `T:WPA;R:1`).
The person can share a report (Settings), which has the last 300 log lines and the last crash.

## Map (`app/src/main/java/dev/doorman`)
- `rules/Door.kt`: who may come in and for how long. Only sums, no Android. `Book` is the truth; Android's lists are worked out from it (`Book.lists`).
- `Keeper.kt`: everything that happens passes here, one after the other on one thread (`turn`). `settle` makes Android's lists, the alarm and the file follow the book.
- `hotspot/Hotspot.kt`: what the keeper needs of a hotspot. `SystemHotspot.kt`: the real one. `ShizukuLink.kt`: whether Shizuku is ready.
- `App.kt`, `WatchService.kt`, `Notices.kt`, `Receivers.kt`, `DoorTile.kt`: the outside. `Report.kt`, `Log.kt`: finding out what happened.
- `ui/`: `Frame.kt` puts the screens together (from 600 dp the door stays left, split on the fold; the same screens move between both layouts, or folding closed an open question), `Door.kt` draws the door.
- `src/debug` and `src/release` each have a `Parts.kt`: only the debug build has the pretend hotspot.

## Why it's like this
- **Android's own manager classes with a connection through Shizuku** (`WifiManager`, `TetheringManager`, made by reflection), not the bare calls: those differ per version. `ShellContext` gives Shell's package name, or Android refuses.
- **Shell may start the hotspot only through `TetheringManager`**, and without settings in the request, or Android ignores later changes to the lists.
- **Android ignores list changes without a word** while the running hotspot differs from its saved settings (name, password, security, hidden, band, channel). So those restart the hotspot, and `lookWhoLeft` checks after 6 s that a refused device is really gone.
- **Lists are only written if the phone can refuse devices** (`canRefuse`), or the hotspot wouldn't start any more.
- **Refused devices are always on the blocked list**, also with *Allowed only*: left off the allowed list they'd ask again at every try. A device on both lists makes Android throw.
- **Android refuses blocked devices silently.** Only unknown ones with *Allowed only* are reported, by address alone. Nothing can call a device back in.
- **Switching to *Allowed only* allows whoever is connected in the same write**, or they'd be dropped.
- **Events keep coming when Shizuku stops**, as the callback is ours, but nothing can be changed. The broadcast is for a process that started without Shizuku; it isn't sent again to late listeners, so power can stay `Unknown`.
- **A session survives 2 minutes off** (`RESTART_GRACE`): the hotspot restarts by itself, for a country code for instance. A timer that ran out starts anew at the next On, or the door would shut again at once.
- **`resumed`**: until the first list of who's connected, nothing is counted, as devices may have left while the app was away. A session from before that, with a timer long past, is dropped rather than ending a hotspot that was just switched on. If the timer ran out under 2 minutes ago, it's the alarm that started Doorman, and the hotspot is switched off.
  One gap is left: with Shizuku stopped, Doorman ended by Android, and Shizuku back over 2 minutes after the timer's end, the timer starts anew.
  *Allowed only* chosen in that time (Tasker) lets in whoever turns out to be connected (`allowWhoIsHere`).
- **Times go by the clock that runs while the phone sleeps**, with the boot count, so changing the time of day gives nobody more. Days and pauses go by the time of day.
- **Nothing may fail in silence**: exceptions in a turn become a `Problem`, `halt` never throws (a timer once retried without end in a test), and each part of `settle` goes on if another fails.
- **`Throwable.brief`** leaves out the words of errors that could hold an address. Never log a name, a password or more than the end of an address.
- **Hand back writes Android's lists first** and only then forgets: they outlive the app, and Android has no screen for them.
- **Watching starts before the hotspot does** (`start`), as Android allows it right after a tap. If refused, `settle` tries again at every event, and opening the app does too.
- **R8 only leaves out what isn't used** (49 MB of icons otherwise): nothing is renamed. The emulator opens the release build before it's published.
- **Shizuku's own service classes aren't used** (a process as Shell): one that was tried in the sources can't get these managers.

## Building and releasing
- `ANDROID_HOME=… ./gradlew testDebugUnitTest`; `recordRoborazziDebug` also draws every screen into `app/build/outputs/roborazzi/`: look at them. The README's pictures are copies of those.
- Every push to `main` that touches the app runs the tests, uses it on an emulator (`ci/try.sh`) and, if both pass, publishes `Doorman.apk`. Put `[skip ci]` in the message for notes.
- The version is the number of commits, so never rewrite `main`.
- The signing key is only in the secret `DOORMAN_KEYSTORE` (base64 of a PKCS12 file, alias `doorman`) and in the file the developer was given on 30 Dec 2026. Without the secret a push is only tested. The workflow refuses any other key (`KEY_SHA256`).
- Other people's actions are named by commit; look now and then whether a newer one is wanted.
- From some time in 2027 Android refuses unregistered apps from outside the Play Store. Never tell anyone to uninstall to get past it.
- Delta (BSD-like licence) gave the idea. Learn from it, but copy no code.
