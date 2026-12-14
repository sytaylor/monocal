#!/bin/bash
# Monocal: build it, sign it, check it, put it on your phone. For macOS.
# On Linux or Windows use Gradle directly: see "Build it yourself" in the README.
#
#   ./install.sh            do everything. Installs over USB if a phone is plugged in.
#                           If none is, it asks before using Wi-Fi.
#   ./install.sh --wireless no cable: pair with the phone over Wi-Fi (Android's "Wireless debugging"),
#                           then install exactly as over a cable. Encrypted, and checked the same way.
#   ./install.sh --qr       send over Wi-Fi with a QR code (home network only: see step 5 below)
#   ./install.sh --usb      cable or an already-paired phone only; never falls back to the QR code
#   ./install.sh --build    build, sign and check only. Leaves dist/Monocal.apk
#   ./install.sh --doctor   say what is installed and what is missing, change nothing
#
# Add --generic to any of these to leave personal.properties out of the build, for an APK you
# mean to give to somebody else.
#
# It asks before installing Java or the Android SDK. Beyond that it leaves these on the Mac, all
# listed with how to remove them under "Undo" in the README: a signing key in ~/.monocal with its
# password in your login keychain, Gradle's downloads in ~/.gradle, and local.properties here.
# Safe to run again at any time: running it again later updates the app in place and keeps your
# settings, because it signs with the same key.
set -euo pipefail
SELF="$(cd "$(dirname "$0")" && pwd)/$(basename "$0")"
cd "$(dirname "$SELF")"

BUILD_TOOLS="35.0.0"
PLATFORM="android-35"
KEY_DIR="${MONOCAL_KEY_DIR:-$HOME/.monocal}"
KEYSTORE="$KEY_DIR/monocal-release.p12"
KEY_ALIAS="monocal"
KEYCHAIN_ITEM="monocal-signing-key"
OUT=""   # set once it is known whether this is a personal or a generic build
MODE="auto"; GENERIC=""
for ARG in "$@"; do
    case "$ARG" in --generic) GENERIC="-Pgeneric" ;; *) MODE="$ARG" ;; esac
done

say()  { printf '\n\033[1m%s\033[0m\n' "$*"; }
note() { printf '  %s\n' "$*"; }
die()  { printf '\n\033[31mStopped: %s\033[0m\n' "$*" >&2; exit 1; }

case "$MODE" in auto|--qr|--usb|--wireless|--build|--doctor) ;; -h|--help) sed -n '2,22p' "$SELF" | sed 's/^# \{0,1\}//'; exit 0 ;; *) die "unknown option $MODE (try --help)" ;; esac

[ "$(uname -s)" = "Darwin" ] || die "install.sh is written for macOS. On Linux or Windows build with Gradle: ./gradlew assembleDebug (see the README)."
if [ "$MODE" = "--wireless" ] && [ ! -t 0 ]; then die "--wireless asks for the code shown on the phone, so run it in a terminal window."; fi

# ---------------------------------------------------------------- tools

# The pinned Gradle runs on Java 17 to 24 and no later, so a newer JAVA_HOME is passed over.
# Homebrew's openjdk@17 is tried first: it is the one this project is built and tested with.
find_java() {
    local c
    for c in "$(brew --prefix openjdk@17 2>/dev/null || true)" /opt/homebrew/opt/openjdk@17 /usr/local/opt/openjdk@17 "${JAVA_HOME:-}" "$(/usr/libexec/java_home -v 17 2>/dev/null || true)" "$(/usr/libexec/java_home -v 21 2>/dev/null || true)"; do
        if [ -n "$c" ] && [ -x "$c/bin/java" ] && "$c/bin/java" -version 2>&1 | grep -Eq 'version "(1[7-9]|2[0-4])[."]'; then echo "$c"; return 0; fi
    done
    return 1
}

find_sdk() {
    local c
    for c in "${ANDROID_HOME:-}" "${ANDROID_SDK_ROOT:-}" "$HOME/Library/Android/sdk" /opt/homebrew/share/android-commandlinetools /usr/local/share/android-commandlinetools; do
        if [ -n "$c" ] && [ -d "$c" ]; then echo "$c"; return 0; fi
    done
    return 1
}

sdk_ready() { [ -x "$1/build-tools/$BUILD_TOOLS/apksigner" ] && [ -f "$1/platforms/$PLATFORM/android.jar" ] && [ -x "$1/platform-tools/adb" ]; }

if [ "$MODE" = "--doctor" ]; then
    say "Monocal doctor"
    if J="$(find_java)"; then note "Java 17 to 24   ok   $J"; else note "Java 17 to 24   MISSING"; fi
    if S="$(find_sdk)" && sdk_ready "$S"; then note "Android SDK     ok   $S"; else note "Android SDK     MISSING or incomplete"; fi
    if command -v qrencode >/dev/null; then note "qrencode        ok"; else note "qrencode        missing (only needed for the Wi-Fi QR code)"; fi
    if [ -f "$KEYSTORE" ]; then note "Signing key     ok   $KEYSTORE"; else note "Signing key     not made yet (made on first run)"; fi
    if security find-generic-password -a "$USER" -s "$KEYCHAIN_ITEM" >/dev/null 2>&1; then note "Key password    ok   in your login keychain"; else note "Key password    not stored yet"; fi
    if [ -f personal.properties ]; then note "Account list    ok   personal.properties"; else note "Account list    none (every account starts switched on)"; fi
    exit 0
fi

say "1/5  Tools"
NEED_JAVA=""; NEED_SDK=""
JAVA_HOME="$(find_java || true)"; [ -n "$JAVA_HOME" ] || NEED_JAVA=1
ANDROID_HOME="$(find_sdk || true)"; { [ -n "$ANDROID_HOME" ] && sdk_ready "$ANDROID_HOME"; } || NEED_SDK=1
if [ -n "$NEED_JAVA$NEED_SDK" ]; then
    command -v brew >/dev/null || die "Java 17 or the Android SDK is missing, and so is Homebrew, which this script uses to fetch them. Install Homebrew from https://brew.sh and run this again, or install them yourself."
    note "Missing on this Mac, and needed to build:"
    [ -z "$NEED_JAVA" ] || note "  - Java 17                      brew install openjdk@17"
    [ -z "$NEED_SDK" ]  || note "  - Android command-line tools   brew install --cask android-commandlinetools"
    [ -z "$NEED_SDK" ]  || note "  - Android platform $PLATFORM, build tools $BUILD_TOOLS and adb, about 500 MB, into the SDK folder"
    [ -z "$NEED_SDK" ]  || note "    Fetching those means accepting the Android SDK licences, every one the SDK manager has pending:"
    [ -z "$NEED_SDK" ]  || note "    https://developer.android.com/studio/terms"
    # Nothing is installed, and no licence accepted, on anyone's behalf without a yes.
    if [ "${MONOCAL_YES:-}" != "1" ]; then
        [ -t 0 ] || die "Run this in a terminal window to be asked, or set MONOCAL_YES=1 to agree in advance."
        printf '\n  Install these and accept those licences? [y/N] '; read -r OK || OK=""
        case "$OK" in y|Y|yes|YES) ;; *) die "nothing was installed" ;; esac
    fi
    note "Installing. Nothing is printed while it downloads, which can take several minutes."
    if [ -n "$NEED_JAVA" ]; then
        brew install openjdk@17 >/dev/null
        JAVA_HOME="$(find_java)" || die "Java 17 did not install. Run: brew install openjdk@17"
    fi
    export JAVA_HOME
    if [ -n "$NEED_SDK" ]; then
        command -v sdkmanager >/dev/null || brew install --cask android-commandlinetools >/dev/null
        ANDROID_HOME="$(find_sdk)" || die "Could not find the Android SDK after installing it."
        yes 2>/dev/null | sdkmanager --sdk_root="$ANDROID_HOME" --licenses >/dev/null 2>&1 || true
        sdkmanager --sdk_root="$ANDROID_HOME" --install "platform-tools" "platforms;$PLATFORM" "build-tools;$BUILD_TOOLS" >/dev/null 2>&1 || true
        sdk_ready "$ANDROID_HOME" || die "The Android SDK is incomplete. Run: sdkmanager \"platform-tools\" \"platforms;$PLATFORM\" \"build-tools;$BUILD_TOOLS\""
    fi
fi
export JAVA_HOME
note "Java         $JAVA_HOME"
export ANDROID_HOME
note "Android SDK  $ANDROID_HOME"
BT="$ANDROID_HOME/build-tools/$BUILD_TOOLS"
ADB="$ANDROID_HOME/platform-tools/adb"
[ -f local.properties ] || printf 'sdk.dir=%s\n' "$ANDROID_HOME" > local.properties

# ---------------------------------------------------------------- pairing over Wi-Fi
#
# Android's "Wireless debugging" is the cable without the cable. The phone and the Mac prove
# themselves to each other once with a six-digit code, and from then on the link is encrypted and
# the Mac can install, and read the app back to check it, just as over USB. Unlike the QR code
# download, nobody else on the network can swap the file.

phones() { "$ADB" devices 2>/dev/null | awk 'NR>1 && $2=="device" && $1 !~ /^emulator-/ {print $1}'; }
wait_for_phone() { local n=0; while [ "$n" -lt "$1" ]; do [ -n "$(phones || true)" ] && return 0; sleep 1; n=$((n + 1)); done; return 1; }
ask_address() {   # $1 = prompt. Sets REPLY_AT to something shaped like 192.168.1.23:37215, or stops.
    printf '\n  %s ' "$1"; read -r REPLY_AT || REPLY_AT=""
    REPLY_AT="$(printf '%s' "$REPLY_AT" | tr -d '[:space:]')"
    [[ "$REPLY_AT" =~ ^[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}:[0-9]{2,5}$ ]] || die "that is not an address and port. It looks like 192.168.1.23:37215"
}

if [ "$MODE" = "--wireless" ]; then
    say "Pair with the phone over Wi-Fi"
    if wait_for_phone 3; then
        note "Already connected to $(phones | head -1). No pairing needed."
    else
        note "The Mac and the phone must be on the same Wi-Fi."
        note "On the phone, the first time only: Settings, About phone, tap \"Build number\" seven times."
        note "Then: Settings, System, Developer options, Wireless debugging. Turn it on, tap its name to open it,"
        note "and tap \"Pair device with pairing code\". The phone shows a six-digit code and an address."
        # Take the two things in whatever order they are typed, on one line or two.
        PAIR_AT=""; PAIR_CODE=""; ASKED=0
        while [ -z "$PAIR_AT" ] || [ -z "$PAIR_CODE" ]; do
            ASKED=$((ASKED + 1)); [ "$ASKED" -le 6 ] || die "could not make out the code and the address. They look like 123456 and 192.168.1.23:37215"
            if [ -z "$PAIR_AT" ] && [ -z "$PAIR_CODE" ]; then printf '\n  Type the six-digit code and the address shown under it, in either order: '
            elif [ -z "$PAIR_AT" ]; then printf '  Got the code. Now the address under it, like 192.168.1.23:37215: '
            else printf '  Got the address. Now the six-digit code: '; fi
            read -r LINE || die "no answer"
            for WORD in $(printf '%s' "$LINE" | tr ',;' '  '); do
                if [[ "$WORD" =~ ^[0-9]{6}$ ]]; then PAIR_CODE="$WORD"
                elif [[ "$WORD" =~ ^[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}\.[0-9]{1,3}:[0-9]{2,5}$ ]]; then PAIR_AT="$WORD"; fi
            done
        done
        PAIRED="$("$ADB" pair "$PAIR_AT" "$PAIR_CODE" 2>&1 || true)"
        case "$PAIRED" in
            *Successfully\ paired*) note "Paired." ;;
            *) die "pairing did not work: ${PAIRED:-no answer from the phone}
  The code and its port change every time that box is opened. Open \"Pair device with pairing code\" again and run this again." ;;
        esac
        # adb normally finds a paired phone on the network by itself within a few seconds.
        if ! wait_for_phone 8; then
            note "Paired, but the Mac has not found the phone by itself."
            note "Close the pairing box. The Wireless debugging screen shows \"IP address & Port\". It is a different port from the pairing one."
            ask_address "IP address & Port from the Wireless debugging screen:"
            LINKED="$("$ADB" connect "$REPLY_AT" 2>&1 || true)"
            case "$LINKED" in *connected\ to*) ;; *) die "could not connect: ${LINKED:-no answer}" ;; esac
            wait_for_phone 5 || die "connected, but the phone is not answering. Check that Wireless debugging is still on."
        fi
        note "Connected to $(phones | head -1)."
    fi
    MODE="--usb"   # from here on it is the same as a cable
fi

# ---------------------------------------------------------------- signing key
#
# Android only lets an update replace an app when both are signed with the same key. The key
# lives in ~/.monocal, never in the project. Its password is made at random and kept in this
# Mac's login keychain, never in a file and never on a command line.
#
# The key is tied to this Mac: the file is no use without the password, and the password stays in
# this keychain. That is deliberate. Losing the key costs one thing only: you uninstall Monocal
# from the phone once and install again, and its settings start fresh. Your calendars are untouched.

say "2/5  Signing key"
key_password() { security find-generic-password -a "$USER" -s "$KEYCHAIN_ITEM" -w 2>/dev/null; }
start_again="To start again with a new key: uninstall Monocal from the phone, then run
      rm -f \"$KEYSTORE\"; security delete-generic-password -a \"$USER\" -s \"$KEYCHAIN_ITEM\"; ./install.sh"

if [ ! -f "$KEYSTORE" ]; then
    if key_password >/dev/null; then
        die "Your keychain holds a Monocal key password but the key file $KEYSTORE is missing.
  If you have a copy of that file from this Mac, put it back to keep updating the app on your phone.
  $start_again"
    fi
    note "First run: making a signing key in $KEY_DIR"
    mkdir -p "$KEY_DIR" && chmod 700 "$KEY_DIR"
    NEW_PASS="$(/usr/bin/openssl rand -hex 24)"
    [ "${#NEW_PASS}" -eq 48 ] || die "could not make a random password"
    # Make the key first, in a temporary file, and store the password only once the key exists.
    # Whatever fails part way, nothing half-made is left behind for the next run to trip over.
    rm -f "$KEYSTORE.new"
    MONOCAL_KS_PASS="$NEW_PASS" "$JAVA_HOME/bin/keytool" -genkeypair -keystore "$KEYSTORE.new" -storetype PKCS12 -alias "$KEY_ALIAS" \
        -keyalg RSA -keysize 4096 -sigalg SHA256withRSA -validity 10950 -dname "CN=Monocal personal build" \
        -storepass:env MONOCAL_KS_PASS -keypass:env MONOCAL_KS_PASS >/dev/null 2>&1 || { rm -f "$KEYSTORE.new"; die "keytool could not make the key"; }
    chmod 600 "$KEYSTORE.new"
    # Handed to the keychain on standard input, so it never appears in the process list.
    printf 'add-generic-password -U -a %s -s %s -l %s -w %s\n' "$USER" "$KEYCHAIN_ITEM" "Monocal-signing-key" "$NEW_PASS" | security -i >/dev/null 2>&1 || true
    if [ "$(key_password || true)" != "$NEW_PASS" ]; then
        rm -f "$KEYSTORE.new"
        die "could not store the key password in your login keychain. Unlock the keychain (log in at the Mac itself, not over SSH) and run this again."
    fi
    mv "$KEYSTORE.new" "$KEYSTORE"
    unset NEW_PASS
    note "Made. It works from this Mac only (see the note at the top of this section of install.sh)."
fi
PASS="$(key_password || true)"
[ -n "$PASS" ] || die "The key file $KEYSTORE is here but its password is not in this Mac's login keychain (item \"$KEYCHAIN_ITEM\").
  If the keychain is only locked, unlock it and run this again.
  $start_again"
KEY_PRINT="$(MONOCAL_KS_PASS="$PASS" "$JAVA_HOME/bin/keytool" -list -v -keystore "$KEYSTORE" -alias "$KEY_ALIAS" -storepass:env MONOCAL_KS_PASS 2>/dev/null | sed -n 's/^[[:space:]]*SHA256: //p' | head -1 | tr -d ':' | tr 'A-F' 'a-f' || true)"
[ "${#KEY_PRINT}" -eq 64 ] || die "Could not open $KEYSTORE with the password in your keychain.
  $start_again"
note "Key          $KEYSTORE"
note "Fingerprint  $KEY_PRINT"

# ---------------------------------------------------------------- build

say "3/5  Build (tests, lint, release APK)"
UNSIGNED="app/build/outputs/apk/release/app-release-unsigned.apk"
LOG="build/install-build.log"
mkdir -p build
rm -f "$UNSIGNED"   # so an old APK can never be signed in place of a failed build
STATUS=0
note "Building. The first run downloads Gradle and the build plugins, a few hundred MB, and prints nothing until it is done."
./gradlew --console=plain -q $GENERIC testReleaseUnitTest lintRelease assembleRelease > "$LOG" 2>&1 || STATUS=$?
grep -v -E 'SDK XML version|^[[:space:]]*$' "$LOG" || true
[ "$STATUS" -eq 0 ] || die "the build failed. The lines above say why. Full log: $(pwd)/$LOG"
[ -f "$UNSIGNED" ] || die "the build did not produce $UNSIGNED"
note "Tests passed, lint clean, manifest promises hold."
if [ -n "$GENERIC" ] || [ ! -f personal.properties ]; then
    PERSONAL=""; OUT="dist/Monocal.apk"
    note "Generic build: personal.properties was left out. This is the one to give to other people."
else
    PERSONAL=1; OUT="dist/Monocal-personal.apk"
    note "Personal build: it carries your first-run choices from personal.properties. It is named"
    note "Monocal-personal.apk so that it is never the file handed to anyone else."
fi

# ---------------------------------------------------------------- sign
#
# Signing happens here, after Gradle has finished. No build plugin or dependency ever sees the key.

say "4/5  Sign and check"
mkdir -p dist
"$BT/zipalign" -c 4 "$UNSIGNED" >/dev/null || die "the APK is not aligned"
rm -f "$OUT" "$OUT.idsig"
printf '%s\n' "$PASS" | "$BT/apksigner" sign --ks "$KEYSTORE" --ks-key-alias "$KEY_ALIAS" --ks-pass stdin \
    --v1-signing-enabled false --v2-signing-enabled true --v3-signing-enabled true --out "$OUT" "$UNSIGNED" >/dev/null 2>&1 || die "signing failed"
unset PASS
rm -f "$OUT.idsig"

# Check the file that will actually go on the phone, not the source it came from.
SIGNED_BY="$("$BT/apksigner" verify --print-certs "$OUT" 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' || true)"
[ "$SIGNED_BY" = "$KEY_PRINT" ] || die "the APK is not signed by your key (got '${SIGNED_BY:-nothing}')"
PERMS="$("$BT/aapt2" dump permissions "$OUT" 2>/dev/null | sed -n "s/^uses-permission: name='\(.*\)'$/\1/p" | sort | tr '\n' ' ' || true)"
[ "$PERMS" = "android.permission.READ_CALENDAR " ] || die "the APK asks for more than calendar read access: $PERMS"
BADGING="$("$BT/aapt2" dump badging "$OUT" 2>/dev/null || true)"
[ -n "$BADGING" ] || die "could not read back the signed APK"
if printf '%s\n' "$BADGING" | grep -q '^application-debuggable'; then die "the APK is debuggable"; fi
APP_ID="$(printf '%s\n' "$BADGING" | sed -n "s/^package: name='\([^']*\)'.*/\1/p")"
LAUNCH="$(printf '%s\n' "$BADGING" | sed -n "s/^launchable-activity: name='\([^']*\)'.*/\1/p")"
[ -n "$APP_ID" ] && [ -n "$LAUNCH" ] || die "could not read the package name back from the signed APK"
# A generic build must carry nothing of yours. Look inside the finished file rather than trust the switch.
if [ -z "$PERSONAL" ] && [ -f personal.properties ]; then
    for MINE in $(sed -n 's/^seedAccounts=//p; s/^applicationId=//p' personal.properties | tr ',' ' '); do
        if unzip -p "$OUT" classes.dex AndroidManifest.xml 2>/dev/null | LC_ALL=C grep -a -q -F "$MINE"; then
            rm -f "$OUT"; die "the generic APK contains a value from personal.properties. It has been deleted."
        fi
    done
    [ "$APP_ID" != "$(sed -n 's/^applicationId=//p' personal.properties | tr -d '[:space:]')" ] || { rm -f "$OUT"; die "the generic APK was built with your personal application id. It has been deleted."; }
    note "Checked: nothing from personal.properties is inside this APK."
fi
VERSION="$(printf '%s\n' "$BADGING" | sed -n "s/^package: .*versionName='\([^']*\)'.*/\1/p")"
note "Signed with your key. Only permission: read calendar. Not debuggable."
note "APK          $(pwd)/$OUT  (version $VERSION, $(( $(stat -f %z "$OUT") / 1024 )) KB)"

[ "$MODE" = "--build" ] && { say "Done. Nothing was installed (--build)."; exit 0; }

# ---------------------------------------------------------------- install
#
# Two ways onto the phone, and they are not equal.
#
#   USB       The cable is the channel. Nothing between this Mac and the phone can swap the file.
#   Wi-Fi QR  Convenient, but plain HTTP with nothing to prove the file's origin: on a first
#             install the phone cannot tell this APK from one substituted by someone else on the
#             network. Fine on your own home Wi-Fi. Not for hotel, office or conference Wi-Fi.
#
# So Wi-Fi is never chosen silently. It is used when you ask for it (--qr) or say yes when asked.

say "5/5  Install"
DEVICES="$("$ADB" devices 2>/dev/null || true)"
if ! printf '%s\n' "$DEVICES" | awk 'NR>1 && ($2=="device" || $2=="unauthorized") && $1 !~ /^emulator-/ {found=1} END {exit !found}'; then
    sleep 3   # a phone paired earlier over Wi-Fi reconnects by itself a moment after adb starts
    DEVICES="$("$ADB" devices 2>/dev/null || true)"
fi
# Emulators are skipped: this installs on your phone. MONOCAL_TEST_ON_EMULATOR=1 lifts that, to test this script itself.
SKIP='^emulator-'; [ "${MONOCAL_TEST_ON_EMULATOR:-}" = "1" ] && SKIP='^$'
PHONES="$(printf '%s\n' "$DEVICES" | awk -v skip="$SKIP" 'NR>1 && $2=="device" && $1 !~ skip {print $1}')"
WAITING="$(printf '%s\n' "$DEVICES" | awk 'NR>1 && $2=="unauthorized" {print $1}')"
COUNT="$(printf '%s' "$PHONES" | grep -c . || true)"
usb_steps="On the phone: Settings, About phone, tap \"Build number\" seven times. Then Settings, System, Developer options, turn on \"USB debugging\". Plug the phone in and tap Allow when it asks."

if [ "$MODE" != "--qr" ]; then
    [ "$COUNT" -le 1 ] || die "More than one phone is connected. Unplug all but one and run this again."
    if [ "$COUNT" -eq 0 ] && [ -n "$WAITING" ]; then
        die "The phone is plugged in but has not trusted this Mac yet. Unlock it, tap Allow on \"Allow USB debugging?\", then run this again."
    fi
    if [ "$COUNT" -eq 0 ] && [ "$MODE" = "--usb" ]; then die "No phone found. By cable: $usb_steps Then run this again. Without a cable: ./install.sh --wireless"; fi
fi

if [ "$MODE" != "--qr" ] && [ "$COUNT" -eq 1 ]; then
    note "Installing on $PHONES..."
    if ! RESULT="$("$ADB" -s "$PHONES" install -r "$OUT" 2>&1)"; then
        case "$RESULT" in
            *INSTALL_FAILED_UPDATE_INCOMPATIBLE*|*signatures\ do\ not\ match*)
                die "The phone already has a Monocal signed with a different key, and Android will not replace it.
  Uninstall Monocal on the phone (its settings reset; your calendars are untouched), then run this again." ;;
            *INSTALL_FAILED_VERSION_DOWNGRADE*) die "The phone has a newer Monocal than this build. Uninstall it on the phone first, or raise versionCode in app/build.gradle.kts." ;;
            *) die "the phone refused the install: $RESULT" ;;
        esac
    fi
    # Read back what the phone now holds and compare it with the key the APK was signed with.
    ON_PHONE="$("$ADB" -s "$PHONES" shell pm path "$APP_ID" 2>/dev/null | tr -d '\r' | sed -n 's/^package://p' | head -1 || true)"
    if [ -n "$ON_PHONE" ] && "$ADB" -s "$PHONES" pull "$ON_PHONE" build/on-phone.apk >/dev/null 2>&1; then
        CHECK="$("$BT/apksigner" verify --print-certs build/on-phone.apk 2>/dev/null | sed -n 's/^Signer #1 certificate SHA-256 digest: //p' || true)"
        rm -f build/on-phone.apk
        [ "$CHECK" = "$KEY_PRINT" ] || die "the copy on the phone is not signed with your key (got '${CHECK:-nothing}')"
        note "Checked: the copy now on the phone is signed with your key."
    fi
    "$ADB" -s "$PHONES" shell am start -n "$APP_ID/$LAUNCH" >/dev/null 2>&1 || true
    say "Installed. Monocal is open on the phone."
    note "Tap Allow when it asks for calendar access. Then open the menu and choose \"Add widget to home screen\"."
    exit 0
fi

if [ "$MODE" != "--qr" ]; then
    note "No phone connected."
    note "Safest, by cable: $usb_steps Then run ./install.sh again."
    note "Safest without a cable: ./install.sh --wireless pairs with the phone over Wi-Fi and installs the same checked way."
    note ""
    note "Or send it over Wi-Fi now. Only do that on a network you trust, such as your own home Wi-Fi:"
    note "the file travels unencrypted and the phone cannot check where it came from."
    if [ -t 0 ]; then
        printf '\n  Send over this Wi-Fi? [y/N] '
        read -r ANSWER || ANSWER=""
        case "$ANSWER" in y|Y|yes|YES) ;; *) say "Nothing sent. The signed APK is at $(pwd)/$OUT"; exit 0 ;; esac
    else
        say "Nothing sent. Run ./install.sh --qr to use Wi-Fi, or plug the phone in. The signed APK is at $(pwd)/$OUT"
        exit 0
    fi
fi

command -v qrencode >/dev/null || note "(No QR code without qrencode: brew install qrencode. Until then, type the address into the phone.)"
if python3 tools/serve_apk.py "$OUT"; then
    say "Sent."
    note "On the phone: open the download, tap Install, open Monocal, tap Allow for calendar access."
    note "Then open the menu and choose \"Add widget to home screen\"."
    note "To be sure of what was installed, plug the phone in later and run ./install.sh: it reads the app back and checks the signature."
else
    note "The APK is still at $(pwd)/$OUT. Any way of getting that file onto the phone works."
fi
