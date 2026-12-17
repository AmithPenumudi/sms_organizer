#!/usr/bin/env bash
# Walks three screens of the app on a seeded inbox, on a clean emulator, and ASSERTS what each one shows (step 2.8n). REPORT ONLY in the
# sense that nothing requires the job; unlike seeded.sh it does assert, so it has a verdict.
#
#   1. the conversation screen of a seeded thread: it opens, shows its messages, and names its sender; and, on leaving it, the inbox's
#      unread count for that thread and for its tab are gone (TC-READ-09, ADR-0032, the device half)
#   2. the OTP chip on a seeded OTP message: it is there, it offers 483921, and that is the code in the body
#   3. Move to, from the inbox: a long press, "More actions", "Move to Promotions"; the row leaves Transactions and is in Promotions
#
# EVIDENCE IS THE LOG. Artifacts of a GitHub Actions run are served from a host the agent proxy refuses (docs/07 §5.1), so a screenshot
# nobody can fetch is not evidence. Every step prints the texts and content-descriptions the dump holds, and every assertion prints
# PASS or FAIL with the text it looked for. Screenshots are saved as well, for a person with a browser; nothing depends on them.
#
# A LABEL NOT FOUND IS NOT A PASS. Run 49913692160 looked for "Transactional"/"Promotional" (the app says "Transactions"/"Promotions"),
# found neither, and exited 0. Here a label this script has to TAP and cannot find is exit 2 (not measured), and an absence is only ever
# asserted next to a guard that proves the screen is the one meant (a missing node on the wrong screen is not an absence).
#
# Exit codes:
#   0  every assertion held
#   1  the screen was reached and an assertion failed: the app did not show what was asserted
#   2  not measured: an install that did not take, a role that never moved, a seeder that wrote less than it should, a keyguard over the
#      capture, an unreadable dump, a seeded state that is not what the walk assumes, or a label the walk had to tap and could not find
#
# Usage: walk.sh app-debug.apk app-debug-androidTest.apk
set -uo pipefail
APK="${1:?usage: walk.sh app-debug.apk app-debug-androidTest.apk}"
TEST_APK="${2:?usage: walk.sh app-debug.apk app-debug-androidTest.apk}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
ACTIVITY="${SMOKE_ACTIVITY:-app.smsorganizer.MainActivity}"
OUT="${SMOKE_OUT_DIR:-build/smoke}/walk"
WAIT="${WALK_WAIT:-45}"          # seconds an expectation is polled before it is a FAIL
SCAN_WAIT="${WALK_SCAN_WAIT:-120}" # seconds the first scan is given before the walk gives up on it (exit 2)
POLL="${WALK_POLL:-3}"
SETTLE="${WALK_SETTLE:-2}"      # seconds after a tap, a long press or a back, for the screen to change
ROLE_ATTEMPTS="${WALK_ROLE_ATTEMPTS:-20}"
ROLE_POLL="${WALK_ROLE_POLL:-5}"
UIA=(python3 -I "$HERE/uia.py")
mkdir -p "$OUT"
REPORT="$OUT/walk-report.md"
: > "$REPORT"
failures=0
say() { printf '[walk] %s\n' "$*"; }
note() { printf '%s\n' "$*" | tee -a "$REPORT"; }
not_measured() { say "NOT MEASURED: $*"; note "**NOT MEASURED (exit 2): $***"; exit 2; }

holder() { adb shell cmd role get-role-holders android.app.role.SMS 2> /dev/null | tr -d '\r'; }
take_role() {
  local i
  for i in $(seq 1 "$ROLE_ATTEMPTS"); do
    adb shell cmd role add-role-holder --user 0 android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
    sleep "$ROLE_POLL"
    [ "$(holder)" = "$PKG" ] && return 0
  done
  return 1
}

# ---- the device, as seeded.sh leaves it before its first look -------------------------------------------------------------------
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true
adb uninstall "$PKG" > /dev/null 2>&1 || true
adb shell settings put global verifier_verify_adb_installs 0 > /dev/null 2>&1 || true
adb shell settings put global package_verifier_enable 0 > /dev/null 2>&1 || true
adb shell settings put global hide_error_dialogs 1 > /dev/null 2>&1 || true
: > "$OUT/install.txt"
install_one() { adb install -r "$1" >> "$OUT/install.txt" 2>&1 || adb install --no-streaming -r "$1" >> "$OUT/install.txt" 2>&1; }
install_one "$APK" && install_one "$TEST_APK" || { cat "$OUT/install.txt"; not_measured "the APKs did not install"; }
INST="$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/^instrumentation:\(.*\) (target=$PKG)\$/\1/p" | head -1)"
[ -n "$INST" ] || not_measured "no instrumentation targets $PKG"
for p in READ_CONTACTS POST_NOTIFICATIONS READ_PHONE_STATE; do adb shell pm grant "$PKG" "android.permission.$p" > /dev/null 2>&1 || true; done
take_role || not_measured "the SMS role never moved to $PKG (holder: '$(holder)')"

adb logcat -c
adb shell am instrument -w -r -e class app.smsorganizer.seed.SeedInboxTest -e phase initial "$INST" | tr -d '\r' > "$OUT/seed-raw.txt" 2>&1 || true
ran="$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$OUT/seed-raw.txt")"
bad="$(grep -c '^INSTRUMENTATION_STATUS_CODE: -[12]\|Process crashed' "$OUT/seed-raw.txt")"
{ [ "${ran:-0}" -ge 1 ] && [ "${bad:-0}" -eq 0 ]; } || not_measured "the seeder did not run clean (ok=${ran:-0}, bad=${bad:-0}); zero tests reported is not a pass"
adb logcat -d -s SEED:I | tr -d '\r' > "$OUT/seed.log" 2>&1 || true
written="$(sed -n 's/.*rowsWritten=\([0-9]*\) expected=\([0-9]*\).*/\1 \2/p' "$OUT/seed.log" | tail -1)"
{ [ -n "$written" ] && [ "${written% *}" = "${written#* }" ] && [ "${written% *}" -gt 0 ]; } \
  || not_measured "the seeder did not write what it was asked to (rowsWritten/expected: '${written:-none}')"
note "# Screen walk, step 2.8n"
note "Seeded ${written% *} SMS rows and one MMS. Evidence is the text each dump holds, printed below; a screenshot is saved per step for a person."

# ---- looking ---------------------------------------------------------------------------------------------------------------------
CUR="$OUT/cur.xml"
dump_now() { # a dump that did not take ("null root node", an empty file) is retried and, if it never takes, not measured
  local i
  for i in 1 2 3; do
    adb shell uiautomator dump /sdcard/walk-ui.xml > /dev/null 2>&1
    adb shell cat /sdcard/walk-ui.xml 2> /dev/null | tr -d '\r' > "$CUR"
    "${UIA[@]}" usable "$CUR" && return 0
    sleep "$SETTLE"
  done
  not_measured "the screen could not be dumped (no root node): a screen nobody could read was not looked at"
}
keyguard_check() {
  if adb shell dumpsys window 2> /dev/null | tr -d '\r' | grep -q 'isKeyguardShowing=true'; then
    not_measured "the keyguard is showing, so any capture is not the app (docs/07 §5.1)"
  fi
}
show() { # name: the texts on screen, into the log (and a screenshot for a person)
  dump_now
  keyguard_check
  adb exec-out screencap -p > "$OUT/$1.png" 2> /dev/null || true
  [ -s "$OUT/$1.png" ] || not_measured "the screenshot '$1' is empty"
  note "### $1"
  note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'
}
wait_for() { # needle [seconds]: polls until the needle is on screen; 0 if it appeared
  local end=$((SECONDS + ${2:-$WAIT}))
  while :; do
    dump_now
    "${UIA[@]}" has "$CUR" "$1" && return 0
    [ "$SECONDS" -ge "$end" ] && return 1
    sleep "$POLL"
  done
}
must_find() { wait_for "$1" || { show "not-found-$(echo "$1" | tr -c 'A-Za-z0-9' '_')"; not_measured "the label '$1' was not found, so the step that needs it could not be taken"; }; }
tap() { must_find "$1"; local xy; xy="$("${UIA[@]}" centre "$CUR" "$1")"; [ -n "$xy" ] || not_measured "'$1' has no bounds"; say "tap '$1' at $xy"; adb shell input tap $xy; sleep "$SETTLE"; }
long_press() { must_find "$1"; local xy; xy="$("${UIA[@]}" centre "$CUR" "$1")"; [ -n "$xy" ] || not_measured "'$1' has no bounds"; say "long press '$1' at $xy"; adb shell input swipe $xy $xy 1200; sleep "$SETTLE"; }
back() { say "back"; adb shell input keyevent KEYCODE_BACK; sleep "$SETTLE"; }

pass() { note "PASS  $1"; }
fail() { note "FAIL  $1"; failures=$((failures + 1)); }
expect() { # name needle: on a screen already reached, the needle must be there
  if wait_for "$2"; then pass "$1  ('$2' on screen)"; else fail "$1  ('$2' NOT on screen after ${WAIT}s)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'; fi
}
expect_gone() { # name needle guard: the needle must go, and the guard must be on the SAME screen: an absence on the wrong screen is not an absence
  local name="$1" needle="$2" guard="$3" end=$((SECONDS + WAIT))
  while :; do
    dump_now
    "${UIA[@]}" has "$CUR" "$guard" || { show "guard-missing"; not_measured "$name: the guard '$guard' is not on screen, so the absence of '$needle' would prove nothing"; }
    "${UIA[@]}" has "$CUR" "$needle" || { pass "$name  ('$needle' gone, '$guard' present)"; return; }
    [ "$SECONDS" -ge "$end" ] && break
    sleep "$POLL"
  done
  fail "$name  ('$needle' STILL on screen after ${WAIT}s)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'
}

# ---- the inbox, once the first scan has finished ----------------------------------------------------------------------------------
adb shell input keyevent KEYCODE_WAKEUP > /dev/null 2>&1 || true
adb shell wm dismiss-keyguard > /dev/null 2>&1 || true
adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT/start.txt" 2>&1 || true
# Four conversations are unread in Transactions once the first scan has put them there (SeedInboxTest): that is the scan having finished.
wait_for "Transactions, 4 unread" "$SCAN_WAIT" || { show "inbox-not-ready"; not_measured "the inbox never showed 'Transactions, 4 unread' within ${SCAN_WAIT}s: the seeded state is not what the walk assumes"; }
show "00-inbox"
"${UIA[@]}" has "$CUR" "Personal, 1 unread" || not_measured "the seeded state is not what the walk assumes: 'Personal, 1 unread' is not on screen"
"${UIA[@]}" has "$CUR" "3 unread messages" || not_measured "the seeded state is not what the walk assumes: no row says '3 unread messages'"

# ---- 1. the conversation screen, and TC-READ-09 ------------------------------------------------------------------------------------
note "## 1. The conversation screen (and TC-READ-09: leaving it, the unread counts are gone)"
tap "+919000000001"
show "01-conversation"
expect "conversation: the thread's newest message is shown" "Are we still on for tomorrow?"
expect "conversation: its second message is shown" "I can bring the documents"
expect "conversation: its oldest message is shown" "Hey, it is me"
expect "conversation: the header names the sender" "+919000000001"
expect_gone "conversation: the inbox is not what is on screen" "Transactions" "Hey, it is me"
back
show "02-back-in-inbox"
expect_gone "TC-READ-09: the tab's unread count is gone" "Personal, 1 unread" "Transactions"
expect_gone "TC-READ-09: the row's unread badge is gone" "3 unread messages" "Transactions"

# ---- 2. the OTP chip -----------------------------------------------------------------------------------------------------------------
note "## 2. The OTP chip"
tap "Transactions"
tap "AD-OTPDMO"
show "03-otp-conversation"
expect "otp: the message body is shown" "is your OTP for login"
expect "otp: the chip offers the seeded code (described)" "Copy code 483921"
expect "otp: the chip offers the seeded code (labelled)" "Copy 483921"
# The code the chip offers must be the one in the body: read it from the chip's own description, then find the same digits in a node
# that is not the chip. Hard-coding 483921 above is the assertion about the seed; this one is about the relationship.
chip_code="$("${UIA[@]}" texts "$CUR" | sed -n 's/^d:Copy code \([0-9]*\)$/\1/p' | head -1)"
# A bubble is a content-description ("Received: <body>, <time>") in the real dump, not a text node: the first run of this walk found that.
if [ -n "$chip_code" ] && "${UIA[@]}" texts "$CUR" | grep -v '^[td]:Copy' | grep -q "^[td]:.*$chip_code.* OTP"; then
  pass "otp: the code the chip offers ($chip_code) is the code in the body"
else
  fail "otp: the code the chip offers ('${chip_code:-none}') is NOT found in a body node"
fi
back

# ---- 3. Move to ----------------------------------------------------------------------------------------------------------------------
note "## 3. Move to, from the inbox"
tap "Transactions"
expect "move: the row to move is in Transactions" "VM-TESTBK"
long_press "VM-TESTBK"
show "04-selection"
expect "move: a long press starts a selection" "Leave selection"
tap "More actions"
show "05-menu"
expect "move: the menu offers Move to Promotions" "Move to Promotions"
tap "Move to Promotions"
show "06-moved"
expect "move: the move is acknowledged" "Moved to Promotions"
expect_gone "move: the row has left Transactions" "VM-TESTBK" "Transactions"
tap "Promotions"
show "07-promotions"
expect "move: the row is in Promotions" "VM-TESTBK"

# ---- 4. a lead, not a verdict: does an IMPORTED backup order threads by import order? (ImportOrderProbeTest; asserts nothing) -------------------
note "## 4. Does an imported backup order the inbox by import order? (report only; no assertion)"
adb logcat -c
adb shell am instrument -w -r -e class app.smsorganizer.seed.ImportOrderProbeTest "$INST" | tr -d '\r' > "$OUT/import-raw.txt" 2>&1 || true
iran="$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$OUT/import-raw.txt")"
ibad="$(grep -c '^INSTRUMENTATION_STATUS_CODE: -[12]\|Process crashed' "$OUT/import-raw.txt")"
{ [ "${iran:-0}" -ge 1 ] && [ "${ibad:-0}" -eq 0 ]; } || not_measured "the import probe did not run clean (ok=${iran:-0}, bad=${ibad:-0}); the instrumentation's own words are in $OUT/import-raw.txt"
adb logcat -d -s IMPORTORDER:I | tr -d '\r' | sed 's/^.*IMPORTORDER *: *//' > "$OUT/import.log" 2>&1 || true
{ grep -q '^group=A inboxOrder' "$OUT/import.log" && grep -q '^group=D inboxOrder' "$OUT/import.log"; } || not_measured "the import probe printed no inbox order for a group (it observed nothing)"
note '```'; note "$(cat "$OUT/import.log")"; note '```'

note "## Verdict"
if [ "$failures" -ne 0 ]; then
  note "**$failures assertion(s) FAILED.** The screen was reached and did not show what was asserted; see the FAIL lines and the texts above."
  say "FAIL: $failures assertion(s) failed"
  exit 1
fi
note "Every assertion held. This is the three screens above on one API 34 image, from a dump's text: not dark mode, not search, not settings, not a real inbox."
say "PASS: every assertion held"
