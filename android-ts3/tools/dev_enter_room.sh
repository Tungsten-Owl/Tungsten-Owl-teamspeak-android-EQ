#!/usr/bin/env bash
# Drives the app from cold start into the room, and reports what the window holds.
#
# The connect screen is a two-page pager: a cold start lands on the "about" page
# and only a left swipe reveals the form, whose Connect button sits below the
# fold. Every manual attempt to re-check the screen-off behaviour had to repeat
# this dance, so it lives here. Coordinates are for the test phone's 1080x2640
# panel; the button is found by resource id rather than by pixel so a layout
# tweak does not silently tap dead space.
#
#   ./dev_enter_room.sh            # enter and leave the app in the room
#   ./dev_enter_room.sh --hold     # same, then leave it in the background
set -u

HERE="$(cd "$(dirname "$0")" && pwd)"
ADB_SH="$HERE/dev_adb.sh"
PKG=com.webspeak.ts3

say() { printf '%s\n' "$*"; }

# Resource-id lookup: the layout is scrolled, so the button is not always on
# screen at a fixed y. Dump the hierarchy after scrolling to the bottom.
find_bounds() {
    "$ADB_SH" shell "uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml" 2>/dev/null |
        tr '>' '\n' | grep "resource-id=\"$PKG:id/$1\"" | grep -oE 'bounds="\[[0-9]+,[0-9]+\]\[[0-9]+,[0-9]+\]"' |
        head -1 | grep -oE '[0-9]+' | paste -sd' '
}

tap_id() {
    local b
    b=$(find_bounds "$1")
    if [ -z "$b" ]; then
        return 1
    fi
    set -- $b
    "$ADB_SH" shell "input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 ))"
}

in_room() {
    "$ADB_SH" shell "dumpsys activity activities | grep topResumedActivity" 2>/dev/null |
        grep -q "RoomActivity"
}

say "== force-stop and cold start"
"$ADB_SH" shell "am force-stop $PKG" >/dev/null 2>&1
"$ADB_SH" shell "am start -n $PKG/.MainActivity" >/dev/null 2>&1
sleep 4

# The pager starts on the about page; swipe left twice to be sure it lands.
for _ in 1 2; do
    "$ADB_SH" shell "input swipe 900 1300 120 1300 220" >/dev/null 2>&1
    sleep 1
done

# The form is taller than the screen: bring the buttons into view.
"$ADB_SH" shell "input swipe 540 2100 540 600 300" >/dev/null 2>&1
sleep 1

if ! tap_id main_connect; then
    say "!! main_connect not found; dumping visible ids"
    "$ADB_SH" shell "uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; cat /sdcard/ui.xml" 2>/dev/null |
        tr '>' '\n' | grep -oE 'resource-id="[^"]+"' | sort -u | head -20
    exit 1
fi

say "== tapped connect, waiting for the room"
for _ in $(seq 1 20); do
    sleep 1
    if in_room; then
        say "== in room"
        break
    fi
done

if ! in_room; then
    say "!! never reached the room"
    exit 2
fi

# The microphone prompt appears once per fresh install; dismiss "later" so the
# auto-granted mic state does not colour the test.
tap_id android_button2 >/dev/null 2>&1 || true
sleep 2

if [ "${1:-}" = "--hold" ]; then
    say "== sending app to background"
    "$ADB_SH" shell "input keyevent KEYCODE_HOME" >/dev/null 2>&1
    sleep 2
fi

say "== wake locks now held by this uid"
"$ADB_SH" shell "dumpsys power | grep -A40 'Wake Locks'" 2>/dev/null | grep -E "ts3|webspeak" || say "   (none)"
say "== foreground services"
"$ADB_SH" shell "dumpsys activity services $PKG" 2>/dev/null | grep -E "ServiceRecord|isForeground" | head -4