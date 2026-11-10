#!/usr/bin/env bash
# Thin wrapper around adb that survives the flaky wireless link.
#
# The test phone (10.10.50.101:5555) drops off adb's device list every few
# minutes -- Wi-Fi power saving on the handset, not the app. Re-typing the
# connect incantation on every step is noise, so this ensures the device is
# there and then forwards the command verbatim. Local file arguments still
# need MSYS_NO_PATHCONV set by the caller, or Git Bash rewrites /sdcard/... .
#
#   ./dev_adb.sh shell "dumpsys power | grep mWakefulness"
#   ./dev_adb.sh pull /sdcard/x.png "C:/tmp/x.png"
#   ./dev_adb.sh shot "C:/tmp/s.png"      # convenience: screencap + pull
set -u

ADB="${ADB:-C:/Users/Administrator/Documents/devops/android/scrcpy-win64-v5.0.1/adb.exe}"
SERIAL="${SERIAL:-10.10.50.101:5555}"

ensure() {
    if "$ADB" devices 2>/dev/null | grep -q "^${SERIAL}[[:space:]]*device"; then
        return 0
    fi
    local attempt
    for attempt in 1 2 3 4 5; do
        "$ADB" connect "$SERIAL" >/dev/null 2>&1
        if "$ADB" devices 2>/dev/null | grep -q "^${SERIAL}[[:space:]]*device"; then
            return 0
        fi
        sleep 2
    done
    echo "dev_adb: cannot reach $SERIAL" >&2
    return 1
}

ensure || exit 1

if [ $# -eq 0 ]; then
    echo "usage: $0 <adb args...>" >&2
    exit 2
fi

if [ "$1" = "shot" ]; then
    [ $# -ge 2 ] || { echo "usage: $0 shot <local.png>" >&2; exit 2; }
    local_shot="$2"
    MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" shell "screencap -p /sdcard/dev_shot.png" || exit 1
    MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" pull /sdcard/dev_shot.png "$local_shot" 2>&1 | tail -1
    exit ${PIPESTATUS[0]}
fi

if [ "$1" = "shell" ]; then
    shift
    MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" shell "$@"
else
    MSYS_NO_PATHCONV=1 "$ADB" -s "$SERIAL" "$@"
fi