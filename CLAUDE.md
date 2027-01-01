# Doorman: notes for Claude

Manages a Pixel's Wi-Fi hotspot through Shizuku, as Samsung phones can by themselves. [README.md](README.md) is for the user; this is what you need to work on it.
The [design](docs/superpowers/specs/2026-12-30-doorman-design.md) says what was agreed and why. This repository is public: no keys, personal details, hotspot names or whole addresses in it.

- The developer isn't a programmer. Plain words, exact clicks. Commit and push to `main`; no feature branches.
- Phone: Pixel 10 Pro Fold, Android 17, stock Shizuku. Mostly laptops and phones connect.
- They chose the Island card, the guest pass and the history from a list of ideas (30 Dec 2026). Not chosen: a widget, switching on by itself. The Island began as only a card in the Brief; the pill while the hotspot is on was asked for on 31 Dec 2026.
- They asked for a timer (whole hotspot and per device) and a switch between everyone and allowed only. They don't want data limits per device.

## Status (31 Dec 2026)
**On the phone it works** (the developer, 31 Dec 2026, version not said: v0.1.12 to v0.1.16): switching on and off, and in their words "all the timers, allow none, etc". So the timers, and most likely *Allowed only*; whether *Ask every time* was meant too isn't known. Rules, keeper and screens have unit tests; Android's hidden classes are tested against the real ones of Android 13 and 16 (`SystemHotspotTest`) and
were read in the source of 17. The emulator only has a pretend hotspot (debug build, `setprop debug.doorman.pretend 1`).

If something about refusing devices is reported, go through these in this order, as each depends on the one before:
1. The report's `Can:` line says `canRefuse=true`. If not, no device can be refused, and nothing in the lists may be written.
2. With *Allowed only*, an unknown device leads to a question.
3. *Block* drops a device within a few seconds while others stay.
4. After *Allow* it can join.
5. A 1 minute limit ends on time with the screen off.
6. *For 1 hour* lets a device in, and an hour later it's out and asked about again.

Not heard about yet. The Island: allowing it, the pill (its room next to Awake's, the red door and "Join?", a tap), the page's height and the room for the camera (folded and unfolded), and above all whether the hotspot can be switched on from it: Android may not let Doorman begin to stay awake from there (`NotOnWatch`) unless it may work while the phone sleeps.
Then: blocking after a password change; whether Android's own hotspot screen keeps the lists; the tile after a restart of the phone; Data Saver; Tasker with the app closed; the QR code of a WPA3 hotspot on an iPhone (`T:SAE`; if it fails, try `T:WPA;R:1`).
The person can share a report (Settings), which has the last 300 log lines and the last crash.

## Map (`app/src/main/java/dev/doorman`)
- `rules/Door.kt`: who may come in and for how long. Only sums, no Android. `Book` is the truth; Android's lists are worked out from it (`Book.lists`).
- `Keeper.kt`: everything that happens passes here, one after the other on one thread (`turn`). `settle` makes Android's lists, the alarm and the file follow the book.
- `hotspot/Hotspot.kt`: what the keeper needs of a hotspot. `SystemHotspot.kt`: the real one. `ShizukuLink.kt`: whether Shizuku is ready.
- `App.kt`, `WatchService.kt`, `Notices.kt`, `Receivers.kt`, `DoorTile.kt`: the outside. `Report.kt`, `Log.kt`: finding out what happened.
- `ui/`: `Frame.kt` puts the screens together: pages to swipe between (from 600 dp the door stays left, split on the fold; the same screens move between both layouts, or folding closed an open question), `Door.kt` draws the door, `Glass.kt` the bar with the lens.
- `island/`: the card in the Island, since the end of 2026 an app of its own (`com.sameerasw.island`) and no longer part of Essentials; `islandHost` picks it where it's installed. `IslandCard.kt` what the Island is told (card and pill), `IslandPage.kt` what's drawn behind both, `IslandService.kt` the connection. `com/sameerasw/island` (and `aidl/`) is Essentials' own SDK, copied unchanged from the Homey app; see its `NOTICE.txt`.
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

- **A guest is `Allowed` with `guestUntil`**, by the time of day. When it's over the device is `New` again, off the allowed list but not on the blocked one, so its next try is a question. With *Everyone* there's nothing to be a guest of, so it isn't offered, or said (`DoorState.guestLeft`). *Allowed only* asked for while it's on already does nothing, or a guest whose hour is over would be let in for good.
- **Ask every time** (`Book.askAlways`, 31 Dec 2026, asked for by the developer) goes by `Device.pass`: until when it may come in without a question, `FOREVER` while it's here. Android only reports devices that aren't on its allowed list, so whoever leaves is taken off it at once.
  Not if the hotspot itself went off (`hotspotOff`), as it restarts by itself; Android may say that everybody left just before. *Allow* gives 5 minutes (`JOIN_WITHIN`) and doesn't make a device `Allowed`, or all of them would be let in for good once the switch is off again.
  A guest has no pass, so the hour still ends while it's connected. Until it's known who's here (`resumed`) nobody is taken off Android's list, or whoever came in while Doorman was away would be dropped. Not tried on the phone yet.
- **The history** (`Book.visits`) is kept by `tick`, like the time used: 30 days and at most 500 visits. A gap under 2 minutes is the same visit. While someone is connected the keeper looks every 10 minutes, so that a phone that goes off loses at most that. In tests a keeper's scope must so end with the test (`aside`), or `runTest` never does.
- **Colours come from the wallpaper** (`ui/Theme.kt`), as the developer asked on 30 Dec 2026, unless *Use the phone's colours* is off; then it's the green of the design. Material has no roles for the door and the bar, so `Paint` has theirs: fixed shades of the phone's main colour, never a colour written in a screen.
  By day the page is a shade darker than its cards (`asPages`). The lamplight stays warm in every theme. `ColoursTest` tries 6 hues in 3 strengths with a pretend wallpaper; `ci/try.sh` changes the emulator's real one with the app open (picture `rose`).
- **Every touch on the Island's page is answered at once** (`keepAlive`), or the Island opens the app instead. The card has a clock time, no countdown, as each change is a message to Essentials.
- **The pill** shows the door and a number, never a name, as anybody can see it. The Island colours the icon by its tone (`ACCENT`, or `ALERT` for a question): a white one of our own would vanish on the light chip that can be chosen there. The Island has a hotspot pill of its own, off unless
  chosen, that only counts; and *Only show in brief* for each app, so Doorman has no setting for it. The pill has no time in it, as the space beside the camera is small.
- **The lasting notification can't be left out by the app**: Android demands one from whatever stays awake, and sets a channel that the app itself made silent back to low. Only the person can hide it, on Android's page for the channel (`Notices.WATCH`), which Settings opens once the Island is connected (the developer found it needless then, 30 Dec 2026).
  Doorman stays awake all the same. So nothing else may use that channel. Questions keep their notification, as the card can't draw attention, but can be answered on the Island's page too.
- **The tile and the card in the Brief are called Hotspot**, as the developer asked on 1 Jan 2027; the app, and its name in the Island's list of apps, stay Doorman. Both show an open door while it's on and a shut one while it's off (`doorIcon`). The notifications and the pill only have the open one.
- **On a locked phone the Island's page names nobody and switches nothing**, like the tile. Essentials keeps the last picture of the page and begins with it the next time, so an empty one is left behind (`onReleaseSurface`).

- **The bar at the bottom** (`Glass.kt`) is how the developer wanted it, by a picture: a solid bar with a larger lens of clear glass over the open page. A shader bends what's behind (`Behind`, the page as it was
  just drawn, and the bar itself). The lens goes by the pager, so it follows a finger, and by springs of its own (`Follower`); Compose's `Animatable` stands still while its goal moves. No library was used.
  Let go, the springs are loose (`bounce`), as in a video the developer sent on 31 Dec 2026: there the lens shot past by a sixth of the way, came back a sixth of that, and lay still after 0.9 s. A long way gets less, or it would leave the screen.
- **See-through bar** (Settings › Look, off at first): the bar is drawn by the same shader, with a blur before it, and its colour laid over the page by *Opacity*. The pictures turn dark where that can be read better (`contrast`). The page then hardly fades out behind it, and inside the lens it's paler, as its text ran through the tab's name.
- **Pictures in the bar fade by `ModulateAlpha`**: with a layer of its own a picture was gone from the lens for a frame each time it began to fade.
- **Pages know how much of them lies behind the bar** (`LocalRoom`), and fade out there. A new screen has to add it to its bottom padding.
- **All pages always exist** (`beyondViewportPageCount`): one that the pager puts aside for later use can't be moved to the other layout, and unfolding then crashed the app. `FoldTest` covers it. A text can so be found twice in tests; `tab("Hotspot")` finds the tab.
- **While typing the page really ends above the keyboard**, not only with room at its end, or the field isn't scrolled into view. The bar is hidden then, and changing pages takes the focus away.
- **With a keyboard**, Down from a page's end goes to the bar and Up goes back to the page that's in view (`toBar`, `inView`); what has the focus is scrolled out from behind the bar. A tap in the fade beside the bar does nothing.

## Building and releasing
- `ANDROID_HOME=… ./gradlew testDebugUnitTest`; `recordRoborazziDebug` also draws every screen into `app/build/outputs/roborazzi/`: look at them (`robolectric.pixelCopyRenderMode` is what makes the glass show). `moving-0` to `9` are the lens on its way. `ci/try.sh` prints small pictures from the emulator into the log (`SHOT name base64`). The README's pictures are copies of those.
- Every push to `main` that touches the app runs the tests, uses it on an emulator (`ci/try.sh`) and, if both pass, publishes `Doorman.apk`. Put `[skip ci]` in the message for notes.
- The version is the number of commits, so never rewrite `main`.
- The signing key is only in the secret `DOORMAN_KEYSTORE` (base64 of a PKCS12 file, alias `doorman`) and in the file the developer was given on 30 Dec 2026. Without the secret a push is only tested. The workflow refuses any other key (`KEY_SHA256`).
- Other people's actions are named by commit; look now and then whether a newer one is wanted.
- From some time in 2027 Android refuses unregistered apps from outside the Play Store. Never tell anyone to uninstall to get past it.
- Delta (BSD-like licence) gave the idea. Learn from it, but copy no code.
