#!/usr/bin/env bash
# Installs the debug APK on a clean emulator with NOTHING granted, launches it, and fails if it dies.
#
# Why this exists (docs/07 §5, docs/08 §7): every other gate step passed over a build that crashed on launch on a fresh
# install, because no step installs or launches the app, and a JVM test cannot cause a platform refusal on a provider the app
# does not own. This is the state of every first run: no runtime permission has been asked for yet.
#
# Exit codes, so that "the app is broken" and "the emulator was not what we assumed" are different answers:
#   0  the app was running ten seconds after launch and the crash buffer was empty
#   1  the app is dead, or the crash buffer names it
#   2  a precondition failed (the install did not take, or a permission was already granted, so this was not a fresh install)
set -uo pipefail

APK="${1:?usage: launch-smoke.sh path/to/app-debug.apk}"
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
ACTIVITY="${SMOKE_ACTIVITY:-app.smsorganizer.MainActivity}"
WAIT_SECONDS="${SMOKE_WAIT_SECONDS:-10}"
OUT_DIR="${SMOKE_OUT_DIR:-build/smoke}"
mkdir -p "$OUT_DIR"

say() { printf '[smoke] %s\n' "$*"; }

adb uninstall "$PKG" > /dev/null 2>&1 || true
if ! adb install -r "$APK" > "$OUT_DIR/install.txt" 2>&1; then
  say "PRECONDITION FAILED: the APK did not install"; cat "$OUT_DIR/install.txt"; exit 2
fi

# No `-g` above: a plain install grants no runtime permission. Check it, because a fresh install is the whole point.
granted="$(adb shell dumpsys package "$PKG" | grep -E 'android\.permission\.(READ_CONTACTS|READ_SMS|READ_PHONE_STATE|POST_NOTIFICATIONS).*granted=true' || true)"
if [ -n "$granted" ]; then
  say "PRECONDITION FAILED: a runtime permission is already granted, so this is not a fresh install:"; echo "$granted"; exit 2
fi

adb logcat -b all -c
say "launching $PKG/$ACTIVITY with nothing granted"
adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT_DIR/start.txt" 2>&1 || true
cat "$OUT_DIR/start.txt"

# The crash this guards against happened within milliseconds on a background thread; ten seconds is room for the first scan,
# the reconcile worker and the clean-up to have started as well.
sleep "$WAIT_SECONDS"

pid="$(adb shell pidof "$PKG" | tr -d '\r' || true)"
adb logcat -b all -d > "$OUT_DIR/logcat.txt" 2>&1 || true
adb logcat -b crash -d > "$OUT_DIR/crash.txt" 2>&1 || true

failed=0
if [ -z "$pid" ]; then
  say "FAIL: the process is gone $WAIT_SECONDS s after launch"; failed=1
fi
# Only a crash of THIS app: an emulator image has other processes (Play services, the launcher) whose crashes are not our verdict.
OWN_CRASH="Process: ${PKG//./\\.}([,: ]|$)"
if grep -qE "$OWN_CRASH" "$OUT_DIR/crash.txt"; then
  say "FAIL: the crash buffer names the app:"; grep -E -B3 -A12 "$OWN_CRASH" "$OUT_DIR/crash.txt" | head -40; failed=1
fi

if [ "$failed" -ne 0 ]; then exit 1; fi
say "PASS: $PKG is running (pid $pid) and the crash buffer is empty"
