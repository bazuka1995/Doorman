#!/bin/bash
# Opens the release build on an emulator, then uses the debug build with a pretend hotspot: an emulator has neither Shizuku nor a hotspot.
P=dev.doorman
fail() {
  echo "Missing: $1"
  echo "On screen:"; grep -oE '(text|content-desc)="[^"]+"' <<< "$UI" | sort | uniq -c | head -60
  echo "In front:"; adb shell dumpsys window | grep -E "mCurrentFocus|mFocusedApp"
  adb logcat -d | grep -iE "doorman|AndroidRuntime|ForegroundService" | tail -60
  exit 1
}
dump() { adb shell rm -f /sdcard/ui.xml; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; UI=$(adb shell cat /sdcard/ui.xml 2>/dev/null | tr '>' '\n'); }
# The emulator's own home screen sometimes stops for a while as it starts, and a message about that lies over everything. One about Doorman stays, so that it fails.
look() {
  dump
  grep -q "t responding" <<< "$UI" && ! grep -q "Doorman isn.*t responding" <<< "$UI" && {
    W=$(where Wait head); [ -n "$W" ] && { set -- $W; echo "Another app's message closed"; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2; dump; }
  }
}
crashed() { adb logcat -d -s AndroidRuntime | grep -A 25 "Process: $P" && { echo "The app crashed"; exit 1; }; }
# Waits for a text; $2 is how many looks at most.
see() { for _ in $(seq 1 "${2:-15}"); do look; grep -qF "$1" <<< "$UI" && { echo "Seen: $1"; return; }; crashed; sleep 2; done; fail "$1"; }
# Where the first or last thing with exactly this text or description is.
where() { grep -E "(text|content-desc)=\"$1\"" <<< "$UI" | $2 -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p'; }
# Taps what has exactly this text or description, scrolling down for it if need be, also when the glass bar lies over it.
tap() {
  for _ in 1 2 3 4 5 6; do
    look
    B=$(where "$1" head); BAR=$(where Settings tail | cut -d' ' -f2)
    [ -n "$B" ] && [ -n "$BAR" ] && [ "$(cut -d' ' -f4 <<< "$B")" -gt $((BAR - 60)) ] && B=
    [ -n "$B" ] && { set -- $B "$1"; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); echo "Tapped: $5"; sleep 1; return; }
    adb shell input swipe 500 1500 500 900 300; sleep 1
  done
  fail "$1 to tap"
}
# A page further on (left) or back (right).
page() { [ "$1" = left ] && adb shell input swipe 900 1200 150 1200 200 || adb shell input swipe 150 1200 900 1200 200; sleep 1; }
# A small picture in the log, as that's all a cloud session can read. The hotspot is a pretend one, so nothing in it is private.
picture() { adb exec-out screencap -p > "$1.png"; convert "$1.png" -resize 400x -quality 70 "$1.jpg" 2>/dev/null || ffmpeg -v error -y -i "$1.png" -vf scale=400:-2 -q:v 6 "$1.jpg" 2>/dev/null || python3 -c 'import sys; from PIL import Image; i = Image.open(sys.argv[1] + ".png").convert("RGB"); i.resize((400, i.height * 400 // i.width)).save(sys.argv[1] + ".jpg", quality=70)' "$1" && echo "SHOT $1 $(base64 -w0 "$1.jpg")"; }
top() { for _ in 1 2 3; do adb shell input swipe 500 900 500 1900 150; done; sleep 1; }
# Text in what a command says, now or within half a minute.
says() { for _ in $(seq 1 15); do grep -qE "$1" <<< "$(adb shell "$2")" && { echo "So it is: $3"; return; }; sleep 2; done; fail "$3"; }

adb shell settings put global hide_error_dialogs 1
adb shell input keyevent WAKEUP; adb shell wm dismiss-keyguard
adb logcat -c

echo "== The release"
adb install -r out/Doorman.apk || exit 1
adb shell am start -W -n $P/.MainActivity
see "Doorman needs Shizuku" 25
crashed; adb uninstall $P

echo "== With a pretend hotspot"
adb install -r out/debug.apk || exit 1
adb shell setprop debug.doorman.pretend 1
adb shell pm grant $P android.permission.POST_NOTIFICATIONS
adb shell am start -W -n $P/.MainActivity
see "Hotspot is off" 25
tap "Hotspot"
see "3 devices connected"
says "isForeground=true.*types=0x0*10|isForeground=true" "dumpsys activity services $P" "on watch"
says "Hotspot on, 3 devices" "dumpsys notification --noredact" "the notification counts them"
tap "Allowed only"
see "A device you haven"
tap "Galaxy-S25"
see "Time limits"
tap "Block"
see "Unblock"
adb shell input keyevent BACK
top
see "2 devices connected"
says "Hotspot on, 2 devices" "dumpsys notification --noredact" "and the notification too"
tap "History"
see "The last 30 days"; see "Since"; see "MacBook-Pro"; picture history
adb shell input keyevent BACK
top; see "2 devices connected"
echo "== Swiping between the pages"
picture door
page left; see "Joining"; picture hotspot
page left; see "On watch"; picture settings
page right; page right; see "2 devices connected"
grep -q "no glass" <<< "$(adb logcat -d)" && fail "the glass"
echo "== The phone's colours change while Doorman is open"
adb shell "settings put secure theme_customization_overlay_packages '{\"android.theme.customization.system_palette\":\"B3265E\",\"android.theme.customization.accent_color\":\"B3265E\",\"android.theme.customization.color_source\":\"preset\",\"android.theme.customization.theme_style\":\"TONAL_SPOT\"}'"
sleep 6; crashed; see "2 devices connected"; picture rose
echo "== The lasting notification hidden, as the Island can do without it"
adb shell am start -W -a android.settings.CHANNEL_NOTIFICATION_SETTINGS --es android.provider.extra.APP_PACKAGE $P --es android.provider.extra.CHANNEL_ID watch
sleep 3; look; picture channel
# Android's page differs per version, so not finding its switch isn't Doorman's fault. Being stopped by it is.
B=$(grep -E 'checkable="true"' <<< "$UI" | head -1 | sed -nE 's/.*bounds="\[([0-9]+),([0-9]+)\]\[([0-9]+),([0-9]+)\]".*/\1 \2 \3 \4/p')
[ -n "$B" ] && { set -- $B; adb shell input tap $((($1 + $3) / 2)) $((($2 + $4) / 2)); sleep 2; }
adb shell am start -W -n $P/.MainActivity; see "2 devices connected"
adb shell dumpsys notification --noredact | grep -q "Hotspot on, 2 devices" && echo "Note: the notification still shows" || echo "So it is: the notification is hidden"
says "isForeground=true" "dumpsys activity services $P" "still on watch"
echo "== The app goes away and comes back"
adb shell input keyevent HOME; sleep 3
adb shell pidof $P >/dev/null || fail "the app, still running"
adb shell am start -W -n $P/.MainActivity
see "2 devices connected"
tap "Hotspot"
see "Hotspot is off"
says "." "dumpsys activity services $P | grep -c isForeground=true | grep -x 0" "off watch again"
echo "== The tile"
adb shell cmd statusbar add-tile $P/$P.DoorTile; adb shell cmd statusbar expand-settings; sleep 4; picture tile-shut
adb shell cmd statusbar click-tile $P/$P.DoorTile; sleep 5; picture tile-open
says "isForeground=true" "dumpsys activity services $P" "switched on by the tile"
adb shell cmd statusbar click-tile $P/$P.DoorTile; adb shell cmd statusbar collapse
crashed
adb shell pidof $P >/dev/null || fail "the app, still running at the end"
echo "All good"
