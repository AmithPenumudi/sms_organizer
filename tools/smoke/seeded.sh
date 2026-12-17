#!/usr/bin/env bash
# Opens the app on a NON-EMPTY inbox, on a clean emulator, and writes down what it saw. REPORT ONLY: it asserts nothing about what the
# app should show, and nothing requires it (docs/07 §5, "The emulator job's seeding stage").
#
# Why this exists: `launch-smoke.sh` opens the app on an empty inbox, and every defect the owner found in the week of 2026-12-14 was
# found by a person looking at a screen with messages on it, by none of the eight gate steps. An app that opens correctly on an empty
# inbox says very little.
#
# What it does, in order:
#   1. installs the debug and test APKs, pins the runtime permissions, takes the SMS role and POLLS until the platform says it holds it
#   2. seeds a synthetic inbox through instrumentation (app.smsorganizer.seed.SeedInboxTest), because `adb shell content insert` EXITS 0,
#      PRINTS NOTHING AND STORES NOTHING (the shell is not the default SMS app; docs/07 §5.1)
#   3. launches the app, and saves a screenshot and a uiautomator dump of the inbox and of each tab
#   4. asks the app's own ObserveInbox what it holds (app.smsorganizer.seed.ObserveSeededInboxTest). That is the MODEL, not a screen
#   5. seeds two more messages AFTER the first scan, and watches whether the scan moves them out of Personal (step 2.8d, ADR-0033)
#   6. probes WHY (ScanCatchUpProbeTest): worker states, and whether each thread has a written label or none at all
#
# Exit codes, so that "the app is broken" and "the emulator was not what we assumed" are different answers:
#   0  the stage ran to the end: the inbox was seeded as asked, the app was alive after the launch, the crash buffer was empty, and the
#      observer saw at least one conversation. A report was written. THIS IS NOT A STATEMENT THAT THE INBOX LOOKS RIGHT.
#   1  the app died, or the crash buffer names it, while it was open on the seeded inbox
#   2  a precondition failed or nothing was measured: an install that did not take, a role that never moved, a seeder that ran no test or
#      wrote fewer rows than asked, a screenshot of zero bytes, an observer that failed or saw no conversation. ZERO TESTS REPORTED IS NOT
#      A PASS, and neither is a screenshot of nothing.
#
# Usage: seeded.sh app-debug.apk app-debug-androidTest.apk
set -uo pipefail
APK="${1:?usage: seeded.sh app-debug.apk app-debug-androidTest.apk}"
TEST_APK="${2:?usage: seeded.sh app-debug.apk app-debug-androidTest.apk}"
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
ACTIVITY="${SMOKE_ACTIVITY:-app.smsorganizer.MainActivity}"
OUT="${SMOKE_OUT_DIR:-build/smoke}/seeded"
LAUNCH_WAIT="${SEEDED_LAUNCH_WAIT:-45}"      # seconds from launch to the first look: room for the first scan
WATCH_SECONDS="${SEEDED_WATCH_SECONDS:-120}" # how long to watch for the scan to look again (step 2.8d said "about 90 s")
PROBE_SECONDS="${SEEDED_PROBE_SECONDS:-100}" # longer than the catch-up's 60 s delay (InboxCatchUpWorker.DELAY_SECONDS)
ROLE_ATTEMPTS="${SEEDED_ROLE_ATTEMPTS:-20}"
ROLE_POLL="${SEEDED_ROLE_POLL:-5}"
mkdir -p "$OUT"
REPORT="$OUT/seeded-report.md"
: > "$REPORT"
say() { printf '[seeded] %s\n' "$*"; }
note() { printf '%s\n' "$*" | tee -a "$REPORT"; }
precondition() { say "PRECONDITION FAILED: $*"; note "**PRECONDITION FAILED: $***"; exit 2; }

holder() { adb shell cmd role get-role-holders android.app.role.SMS 2>/dev/null | tr -d '\r'; }
# `cmd role` prints a TimeoutException whether or not it worked (docs/07 §5.1): ask for the holder, and keep asking.
take_role() {
  local i
  for i in $(seq 1 "$ROLE_ATTEMPTS"); do
    adb shell cmd role add-role-holder --user 0 android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
    sleep "$ROLE_POLL"
    [ "$(holder)" = "$PKG" ] && return 0
  done
  return 1
}

# Reads a raw `am instrument -r` output. Prints `ran=N ok=N failed=N crashed=0|1`: the LAST code of a test is its outcome, and a
# process that was killed (no result at all) is a crash. An output with no test in it is ran=0, which the callers refuse.
verdict_of() {
  python3 -I - "$1" <<'PY'
import re, sys
text = open(sys.argv[1], errors="replace").read()
res = {}
for b in re.split(r"(?=^INSTRUMENTATION_STATUS: class=)", text, flags=re.M):
    c = re.search(r"^INSTRUMENTATION_STATUS: class=(.*)$", b, re.M)
    t = re.search(r"^INSTRUMENTATION_STATUS: test=(.*)$", b, re.M)
    k = re.search(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", b, re.M)
    if c and t and k:
        res[c.group(1) + "#" + t.group(1)] = int(k.group(1))
crashed = bool(re.search(r"Process crashed|INSTRUMENTATION_RESULT: shortMsg=", text))
print(f"ran={len(res)} ok={sum(v == 0 for v in res.values())} failed={sum(v in (-1, -2) for v in res.values())} crashed={int(crashed)}")
PY
}

instrument() { # name class [-e key value ...] -> raw output in $OUT/<name>-raw.txt, verdict in $OUT/<name>-verdict.txt
  local name="$1" cls="$2"; shift 2
  adb shell am instrument -w -r -e class "$cls" "$@" "$INST" | tr -d '\r' > "$OUT/$name-raw.txt" 2>&1 || true
  verdict_of "$OUT/$name-raw.txt" > "$OUT/$name-verdict.txt"
  say "$name: $(cat "$OUT/$name-verdict.txt")"
}
field() { sed -n "s/.*$2=\([0-9]*\).*/\1/p" "$1" | head -1; }
clean_run() { # name: ran>=1, nothing failed, no crash; else exit 2 with the reason
  local v="$OUT/$1-verdict.txt"
  [ "$(field "$v" ran)" -ge 1 ] 2> /dev/null || precondition "$1 reported no test (zero tests reported is not a pass): $(cat "$v")"
  [ "$(field "$v" failed)" = 0 ] && [ "$(field "$v" crashed)" = 0 ] || precondition "$1 did not run clean: $(cat "$v"); the instrumentation's own words are in $OUT/$1-raw.txt"
}

note "# Seeded-inbox stage (report only)"
note "Observed, not asserted. What this stage proves and does not prove is in docs/07 §5."

# ---- 1. install, permissions, role -------------------------------------------------------------------------------------------
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true
adb uninstall "$PKG" > /dev/null 2>&1 || true
# A software-emulated image can time out the verifier; and a streamed install has failed with a NullPointerException in the storage
# service on one, where `--no-streaming` worked (docs/07 §5.1). Try the plain install, then the other.
install_one() { adb install -r "$1" >> "$OUT/install.txt" 2>&1 || adb install --no-streaming -r "$1" >> "$OUT/install.txt" 2>&1; }
adb shell settings put global verifier_verify_adb_installs 0 > /dev/null 2>&1 || true
adb shell settings put global package_verifier_enable 0 > /dev/null 2>&1 || true
adb shell settings put global hide_error_dialogs 1 > /dev/null 2>&1 || true
: > "$OUT/install.txt"
install_one "$APK" && install_one "$TEST_APK" || { cat "$OUT/install.txt"; precondition "the APKs did not install"; }
INST="$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/^instrumentation:\(.*\) (target=$PKG)\$/\1/p" | head -1)"
[ -n "$INST" ] || precondition "no instrumentation targets $PKG"
# Pinned BEFORE the role is taken, so that they carry no role flag and losing the role later does not revoke them and kill the app.
for p in READ_CONTACTS POST_NOTIFICATIONS READ_PHONE_STATE; do adb shell pm grant "$PKG" "android.permission.$p" > /dev/null 2>&1 || true; done
take_role || precondition "the SMS role never moved to $PKG (holder: '$(holder)')"
adb shell "getprop ro.build.version.sdk; getprop ro.product.model" | tr -d '\r' > "$OUT/device.txt"
note "Device: $(tr '\n' ' ' < "$OUT/device.txt")"

# ---- 2. seed -----------------------------------------------------------------------------------------------------------------
adb logcat -c
instrument seed app.smsorganizer.seed.SeedInboxTest -e phase initial
clean_run seed
adb logcat -d -s SEED:I | tr -d '\r' > "$OUT/seed.log" 2>&1 || true
written="$(sed -n 's/.*rowsWritten=\([0-9]*\) expected=\([0-9]*\).*/\1 \2/p' "$OUT/seed.log" | tail -1)"
[ -n "$written" ] && [ "${written% *}" = "${written#* }" ] && [ "${written% *}" -gt 0 ] \
  || precondition "the seeder did not write what it was asked to (rowsWritten/expected: '${written:-none}')"
note "Seeded: ${written% *} SMS rows, plus one MMS (the RBM agent). Written through the provider as the default app."

# ---- 3. look at it -----------------------------------------------------------------------------------------------------------
centre_of() { # label: the centre of a node whose text or content-description contains it, in the last dump; empty if none
  python3 -I - "$OUT/last-dump.xml" "$1" <<'PY'
import re, sys
x = open(sys.argv[1], errors="replace").read()
for m in re.finditer(r'<node[^>]*>', x):
    n = m.group(0)
    t = re.search(r'text="([^"]*)"', n); d = re.search(r'content-desc="([^"]*)"', n)
    if sys.argv[2].lower() in ((t.group(1) if t else "") + " " + (d.group(1) if d else "")).lower():
        b = re.search(r'bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', n)
        if b:
            a = list(map(int, b.groups())); print((a[0] + a[2]) // 2, (a[1] + a[3]) // 2); break
PY
}
dump_now() {
  adb shell uiautomator dump /sdcard/seeded-ui.xml > /dev/null 2>&1
  adb shell cat /sdcard/seeded-ui.xml 2> /dev/null | tr -d '\r' > "$OUT/last-dump.xml"
}
tap_text() { # label: tap the node; fails if there is none
  dump_now
  local xy; xy="$(centre_of "$1")"
  [ -n "$xy" ] || return 1
  # shellcheck disable=SC2086
  adb shell input tap $xy
}
# The tab row scrolls ("Never shortened, never wrapped: the row scrolls instead", InboxTabs.kt), so a tab can be off the screen:
# scroll the row once, along the line the first tab is on, and look again.
open_tab() {
  tap_text "$1" && return 0
  local xy; xy="$(centre_of Personal)"
  [ -n "$xy" ] || return 1
  adb shell input swipe 900 "${xy#* }" 100 "${xy#* }" 300
  sleep 2
  tap_text "$1"
}
snap() { # name: a screenshot and a dump. A zero-byte screenshot is a measurement that did not happen.
  adb exec-out screencap -p > "$OUT/$1.png" 2> /dev/null || true
  adb shell uiautomator dump /sdcard/seeded-ui.xml > /dev/null 2>&1 || true
  adb shell cat /sdcard/seeded-ui.xml 2> /dev/null | tr -d '\r' > "$OUT/$1.xml"
  [ -s "$OUT/$1.png" ] || precondition "the screenshot '$1' is empty (nothing was captured, so nothing was seen)"
  # A VALID screenshot can still be of nothing: with the keyguard up (System UI crash-looping under emulation) every capture was an
  # identical all-black PNG and the dump failed with a null root. A capture taken over the lock screen is not a look at the app.
  if adb shell dumpsys window 2> /dev/null | tr -d '\r' | grep -q 'isKeyguardShowing=true'; then
    precondition "the keyguard was showing when '$1' was captured, so the image is not the app (docs/07 §5.1)"
  fi
  note "- $1: screenshot $(wc -c < "$OUT/$1.png") bytes, $(grep -o '<node ' "$OUT/$1.xml" | wc -l) nodes in the dump"
  # The texts the dump holds, in the log itself: artifacts are not reachable from every container (docs/07 §5.1), a log is.
  note "  texts on screen: $(grep -o ' text="[^"]\+"' "$OUT/$1.xml" | sed 's/^ text="//; s/"$//' | tr '\n' ' ')"
}

adb logcat -b all -c
adb shell input keyevent KEYCODE_WAKEUP > /dev/null 2>&1 || true
adb shell wm dismiss-keyguard > /dev/null 2>&1 || true
adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT/start.txt" 2>&1 || true
sleep "$LAUNCH_WAIT"
note "## Screens (saved next to this report; open them, a dump is not a look)"
snap 01-inbox-personal
opened=0
# The labels are the app's own strings (inbox_tab_transactions, inbox_tab_promotions): the first run of this stage looked for
# "Transactional" and "Promotional", found neither, and still exited 0 -- which is why no tab opened at all is now exit 2.
for tab in Transactions Promotions; do
  if open_tab "$tab"; then sleep 3; snap "02-inbox-$(echo "$tab" | tr 'A-Z' 'a-z')"; opened=$((opened+1)); else note "- tab '$tab': not found in the dump, so not opened"; fi
done
[ "$opened" -ge 1 ] || precondition "no category tab could be opened, so only the first tab was ever seen"
# Only a node count: if the dump holds almost nothing, the screen was not the app (a lock screen, an ANR dialog).
adb shell dumpsys window 2> /dev/null | tr -d '\r' | grep -E "mCurrentFocus|isKeyguardShowing" | head -2 > "$OUT/focus.txt" || true
note "Focus at the end: $(tr '\n' ' ' < "$OUT/focus.txt")"

pid="$(adb shell pidof "$PKG" | tr -d '\r' || true)"
adb logcat -b all -d > "$OUT/logcat.txt" 2>&1 || true
adb logcat -b crash -d > "$OUT/crash.txt" 2>&1 || true
failed=0
[ -n "$pid" ] || { say "FAIL: the process is gone after the seeded inbox was opened"; note "**FAIL: the process is gone after the seeded inbox was opened.**"; failed=1; }
OWN_CRASH="Process: ${PKG//./\\.}([,: ]|$)"
if grep -qE "$OWN_CRASH" "$OUT/crash.txt"; then
  say "FAIL: the crash buffer names the app"; note "**FAIL: the crash buffer names the app.**"; grep -E -B3 -A12 "$OWN_CRASH" "$OUT/crash.txt" | head -40; failed=1
fi

# ---- 4. what the app's own inbox holds (the model, NOT a screen) -------------------------------------------------------------
note "## The app's own inbox, read through ObserveInbox (the model the screen is drawn from; NOT a screen)"
adb logcat -c
instrument observe app.smsorganizer.seed.ObserveSeededInboxTest -e readTimeoutSeconds 300
clean_run observe
adb logcat -d -s INBOXOBS:I | tr -d '\r' | sed 's/^.*INBOXOBS *: *//' > "$OUT/observe.log" 2>&1 || true
n="$(sed -n 's/^conversations=\([0-9]*\).*/\1/p' "$OUT/observe.log" | tail -1)"
[ "${n:-0}" -ge 1 ] || precondition "the observer reported no conversation (it saw nothing)"
note '```'; note "$(grep '^t=' "$OUT/observe.log")"; note '```'

# ---- 5. does the scan look again? (step 2.8d, ADR-0033) ----------------------------------------------------------------------
note "## Does the scan look again? (two messages inserted AFTER the first scan, then watched for ${WATCH_SECONDS}s)"
adb logcat -c
instrument later app.smsorganizer.seed.SeedInboxTest -e phase later
clean_run later
adb logcat -c
instrument watch app.smsorganizer.seed.ObserveSeededInboxTest -e readTimeoutSeconds 300 -e watchSeconds "$WATCH_SECONDS"
clean_run watch
adb logcat -d -s INBOXOBS:I | tr -d '\r' | sed 's/^.*INBOXOBS *: *//' > "$OUT/watch.log" 2>&1 || true
note "Each line is a conversation the first time it was read and again whenever its line changed; 't' is seconds since the watch began."
note '```'; note "$(grep '^t=' "$OUT/watch.log")"; note '```'
note "Wall-clock figures from a software-emulated image are not phone figures; read the ORDER of the lines, not the seconds."

# ---- 6. why? (read-only; ends with ONE hand-called catch-up, which is an intervention and is last) ---------------------------
note "## Why did they stay where they were? (probe; the model cannot tell 'no label' from 'labelled Personal')"
adb logcat -c
instrument probe app.smsorganizer.seed.ScanCatchUpProbeTest -e watchSeconds "$PROBE_SECONDS"
clean_run probe
adb logcat -d -s SCANPROBE:I | tr -d '\r' | sed 's/^.*SCANPROBE *: *//' > "$OUT/probe.log" 2>&1 || true
grep -q '^t=' "$OUT/probe.log" || precondition "the probe printed no line (it observed nothing)"
note "A line is printed when the state changes. isNeeded, the state/attempts of the two unique works, and the label basis of each thread's newest message (NOT_SORTED_YET = no label exists). The last two lines are after one catch-up called by hand."
note '```'; note "$(cat "$OUT/probe.log")"; note '```'

if [ "$failed" -ne 0 ]; then exit 1; fi
say "DONE: seeded inbox opened, app alive, crash buffer empty, $n conversation(s) observed. This is a report, not a pass of anything."
