# Doorman

Decides who gets into your Pixel's Wi-Fi hotspot, the way Samsung phones can: see who's connected, block or pause a device, let in only the ones you've allowed, and set time limits.

<img src="docs/pictures/on.png" width="260" alt="The hotspot is on: an open door with 3 devices in"> <img src="docs/pictures/device.png" width="180" alt="One device, with pause and time limits"> <img src="docs/pictures/island.png" width="260" alt="The page in the Essentials Island: the switch, the time left and who's connected">

It needs [Shizuku](https://shizuku.rikka.app/), as Android keeps the hotspot's controls away from ordinary apps. No root. Android 13 or later; made for a Pixel 10 Pro Fold.

> **This is a first test version.** Switching the hotspot on and off works on a real phone; refusing and limiting devices has only been tested without one. *Settings › Share report* says what happened if something doesn't work.

## What it does

- **The door** is the switch: tap it to turn the hotspot on or off. There's also a quick settings tile.
- **Everyone or Allowed only.** With *Allowed only*, a device you haven't allowed is turned away and you get a notification with *Allow*, *For 1 hour* and *Block*. Everyone who's connected when you switch it on stays.
- **Ask every time.** A switch under *Allowed only*: once a device has left, you're asked again when it comes back, also if you let it in before. After *Allow* it has 5 minutes to connect. A restart of the hotspot of under 2 minutes doesn't count as leaving, and a guest can come and go for its hour.
- **Guests.** *For 1 hour* lets a device in for an hour. After that it's shut out by itself, and you're asked again if it wants back in. Its own page has *1 hour more* and *Always allow*.
- **History:** who connected, when and for how long, for the last 30 days. It's at the bottom of the first page.
- **For each device:** a name, block, pause (15 minutes, an hour or until you resume it), and time limits for each session and each day.
- **A timer** that switches the hotspot off, with 15 minutes more if you need them.
- **All the hotspot's settings:** name, password, security, hidden, band, channel, how many devices, switching off by itself, and a QR code to join.
- **In the Island:** while the hotspot is on, a door with the number of devices, or "Join?" when one wants in. Behind it, and behind a card in the Brief, the hotspot's switch, the time left, who's connected and who wants to join.
- **Your phone's colours:** Doorman takes them from your wallpaper, the door too. For its own green, turn off *Settings › Use the phone's colours*.
- **See-through bar** (*Settings › Look*): the bar with the tabs becomes frosted glass, with an opacity you choose.
- **Tasker** can switch it on and off, change who can join and set the timer (Settings › Tasker).

<img src="docs/pictures/colours.png" alt="Doorman with four wallpapers: rose, blue in the dark, sand and grey">

## Install

1. Install [Shizuku](https://shizuku.rikka.app/) and start it (Wireless debugging, as its own steps say).
2. On the phone, open the [latest release](https://github.com/bazuka1995/Doorman/releases/latest), download **Doorman.apk** and open it.
3. Open Doorman, tap **Allow** and choose *Allow all the time*. If Shizuku doesn't ask, open its list of authorised apps and switch Doorman on there.
4. In Doorman's Settings, tap anything that's red: notifications, and letting it work while the phone sleeps.

### In the Island

If you use the [Island](https://github.com/sameerasw/Island) app (it used to be part of Essentials): open **Island apps** in it, turn on **Doorman** and tap **Allow**. While the hotspot is on, a door then shows beside the camera, with how many devices are connected. It turns red and says *Join?* when a device wants in. Tap it, or the *Hotspot* card in the Brief, for the rest. On a locked phone the page shows how many devices are connected, but no names, and switches nothing.

The notification that stays while the hotspot is on then says nothing new. To hide it, tap *Settings › Hide the lasting notification* in Doorman and turn off the switch at the top of the page that opens. Questions about who wants to join still come as notifications, as the Island makes no sound.

Leave *Hotspot* off among the Island's own items, or there are two of them. Rather have only the card? The Island has a setting for each app that keeps it in the Brief.

## Every time the phone restarts

After each restart of the phone, Shizuku has to be started again. Until then Doorman can't change anything; devices you blocked stay blocked, as Android itself remembers those.

## Good to know

- **Switch the hotspot on with Doorman**: the door, its tile or Tasker. If you also use Android's own switch, turn on *Settings › Always on watch*, or the timer, limits and questions may not work.
- **Time limits and blocks only really hold with *Allowed only*.** Phones and laptops can make up a new address for themselves. With *Everyone*, such a device looks new and gets in again.
- **An unknown device has no name yet**: it only gives one once it's in. The notification shows the end of its address, which the device's own Wi-Fi settings show too.
- **After you allow a device it has to connect again itself.** A hotspot can't call it back.
- **A blocked device isn't reported when it tries again.** Android refuses it silently.
- Changing the name, password, security or band restarts the hotspot, so everyone is disconnected for a moment. After a new name, most devices also come with a new address and have to be allowed again.

## Before you remove it

Tap **Settings › Hand back to Android** first. Android keeps the lists of blocked and allowed devices, also without Doorman, and has no screen of its own that shows them.

## From some time in 2027

Android will refuse apps, and updates, that come from outside the Play Store and aren't registered with Google. When it does, **don't uninstall Doorman**: switch on the "advanced flow" for installing apps in the phone's developer options instead. It takes a restart and a day's wait, once.

## Privacy

Doorman has no internet permission. The devices, limits, history and settings stay on the phone and aren't backed up. The Island gets the number of connected devices, and draws the page with their names, but only if you allowed it. The report has no names, no password and only the ends of addresses, and goes nowhere unless you share it.

[MIT licence](LICENSE). Made with [these works by others](NOTICE.md).
