#!/bin/bash
# Runs Monocal on an Android EMULATOR against planted test data and checks it survives.
#
#   tools/device-test/run.sh [path/to.apk] [output-dir]
#
# Defaults: dist/Monocal.apk (what install.sh builds) and build/device-test.
# Needs exactly one emulator already running, on an image that allows root (the "default" or
# "Google APIs" images do, the "Google Play" ones do not). It WIPES that emulator's calendar store.
# Needs exactly one emulator already running. Every command names that emulator by its serial
# and the script first checks it really is one, because the test data wipes the device's calendar store.
set -euo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
ROOT="$(cd "$HERE/../.." && pwd)"
APK="${1:-$ROOT/dist/Monocal.apk}"
OUT="${2:-$ROOT/build/device-test}"
SDK="${ANDROID_HOME:-/opt/homebrew/share/android-commandlinetools}"
export PATH="$SDK/platform-tools:$PATH"
ui() { python3 "$HERE/ui.py" "$@"; }
shot() { adb -s "$EMU" exec-out screencap -p > "$OUT/$1.png"; echo "  screenshot $OUT/$1.png"; }
fail() { echo "FAILED: $*" >&2; exit 1; }

[ -f "$APK" ] || fail "no APK at $APK. Build one (./gradlew assembleDebug, or ./install.sh --build on a Mac) and pass its path."
# Ask the APK what it is called, so any build can be tested whatever id it was given.
BADGE="$("$SDK/build-tools/35.0.0/aapt2" dump badging "$APK" 2>/dev/null || true)"
APP="$(printf '%s\n' "$BADGE" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
ACT="$(printf '%s\n' "$BADGE" | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p")"
[ -n "$APP" ] && [ -n "$ACT" ] || fail "could not read the package name from $APK (is build-tools 35.0.0 installed under $SDK?)"
SERIALS="$(adb devices | awk 'NR>1 && $2=="device" && $1 ~ /^emulator-[0-9]+$/ {print $1}')"
[ "$(printf '%s' "$SERIALS" | grep -c . || true)" = "1" ] || fail "need exactly one running emulator. This never runs against a real phone."
EMU="$SERIALS"
[ "$(adb -s "$EMU" shell getprop ro.kernel.qemu 2>/dev/null | tr -d '\r')" = "1" ] || fail "$EMU is not an emulator. Refusing."
mkdir -p "$OUT"

echo "Planting test calendars..."
python3 "$HERE/seed.py" > "$OUT/seed.sh"
adb -s "$EMU" root >/dev/null 2>&1 || true
adb -s "$EMU" wait-for-device
adb -s "$EMU" push "$OUT/seed.sh" /data/local/tmp/monocal-seed.sh >/dev/null
adb -s "$EMU" shell sh /data/local/tmp/monocal-seed.sh | tail -1
rm -f "$OUT/seed.sh"

echo "Installing $APK..."
adb -s "$EMU" uninstall "$APP" >/dev/null 2>&1 || true
adb -s "$EMU" install "$APK" >/dev/null
adb -s "$EMU" logcat -c >/dev/null 2>&1 || true   # older Android sometimes refuses; not worth failing for
# Side-strip words are a personal setting, empty in a public build. Give the test its own, so the
# strip drawing is exercised whoever built the APK. (Written as root, before the first launch.)
adb -s "$EMU" shell "D=/data/data/$APP; mkdir -p \$D/shared_prefs && printf '%s' '<?xml version=\"1.0\" encoding=\"utf-8\"?><map><string name=\"stripWords\">commute, focus time</string></map>' > \$D/shared_prefs/monocal.xml && chown -R \$(stat -c %u:%g \$D) \$D/shared_prefs && restorecon -R \$D >/dev/null 2>&1"
adb -s "$EMU" shell pm grant "$APP" android.permission.READ_CALENDAR
adb -s "$EMU" shell am start -W -n "$APP/$ACT" >/dev/null

echo "Waiting for the first read..."
LINE=""
# Only this launch's lines: the log is filtered by the new process id, because clearing the
# log is not reliable and a line left over from an earlier run would be read as this one's.
for _ in $(seq 1 40); do
    PID="$(adb -s "$EMU" shell pidof "$APP" 2>/dev/null | tr -d '\r' | awk '{print $1}')"
    [ -n "$PID" ] && LINE="$(adb -s "$EMU" logcat -d --pid="$PID" -s Monocal:I | grep -m1 'read .* entries' || true)"
    [ -n "$LINE" ] && break
    sleep 0.5
done
[ -n "$LINE" ] || fail "the app never reported a calendar read"
echo "  ${LINE##*Monocal : }"
# The planted data is fixed, so the answers are too. 59 events expand to 5,794 entries and
# folding leaves 2,904 on screen. An APK built with personal.properties.example starts the two
# accounts outside its first-run list switched off. Only one of those holds an event, so both
# numbers drop by one. A change to a folding rule that moves these has to be deliberate: update
# the numbers here in the same change.
case "$LINE" in
    *"read 5794 entries"*"folded to 2904 "*) echo "  counts match (every account shown)" ;;
    *"read 5793 entries"*"folded to 2903 "*) echo "  counts match (first-run account list applied)" ;;
    *) fail "the folding counts are not the expected ones for this test data" ;;
esac
shot 1-schedule

for view in "Day" "3 days" "Week" "Month" "Schedule"; do
    adb -s "$EMU" shell input tap 60 200 >/dev/null   # the menu button, top left
    ui wait "Settings" 5
    ui tap "$view"
    sleep 1
    shot "view-$(echo "$view" | tr ' ' '-' | tr 'A-Z' 'a-z')"
done

adb -s "$EMU" shell input tap 60 200 >/dev/null
ui wait "Settings" 5
SUMMARY="$(ui texts | grep -m1 'folded away' || true)"
echo "  drawer: $SUMMARY"
shot 2-drawer
ui tap "Settings"
ui wait "Duplicates" 5
shot 3-settings
adb -s "$EMU" shell input keyevent BACK

CRASH="$(adb -s "$EMU" logcat -d -b crash | grep -c "$APP" || true)"
[ "$CRASH" = "0" ] || { adb -s "$EMU" logcat -d -b crash | tail -30; fail "the app crashed"; }
adb -s "$EMU" shell pidof "$APP" >/dev/null || fail "the app is no longer running"
echo "PASSED: no crash, app still running. Look through the screenshots in $OUT"
