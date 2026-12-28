#!/usr/bin/env bash
# Walks screens of the app on a seeded inbox, on a clean emulator, and ASSERTS what each one shows (steps 2.8n, 2.8o). Nothing requires the
# job; unlike seeded.sh this script asserts, so it has a verdict.
#
#   2.8n  1. the conversation screen of a seeded thread, and on leaving it the unread badge and count are gone (TC-READ-09, ADR-0032)
#         2. the OTP chip: it is there, it offers 483921, and that is the code in the body
#         3. Move to, from the inbox: the row leaves Transactions and is in Promotions
#   2.8o  4. selection mode past starting it: back deselects (TC-SEL-04); three selected, deleted and undone (TC-SEL-01)
#         5. block a sender from the conversation's overflow: the thread leaves the list, so does the same brand by another operator
#            route (TC-BLK-01, TC-BLK-02), and the Blocked list holds them
#         6. block a short code: the DLT header that contains the same digits is NOT blocked (TC-BLK-03)
#         7. search, typed into the real field: a body, a sender (TC-SRCH-01), a saved contact's name (TC-SRCH-04), and a query that finds
#            nothing, so that "found" is not vacuous
#         8. settings and dark mode (TC-THEME-01, -02, -03): the choice applies at once, survives a restart, and the inbox still reads
#         9. mark everything read (TC-SEL-03)
#
# EVIDENCE IS THE LOG. Artifacts of a GitHub Actions run are served from a host the agent proxy refuses (docs/07 §5.1), so a screenshot
# nobody can fetch is not evidence. Every step prints the texts and content-descriptions the dump holds, and the screen's mean brightness
# (a dump has no colours: a number in the log is what a theme can be read from), and every assertion prints PASS or FAIL with the text it
# looked for. Screenshots are saved as well, for a person with a browser; nothing depends on them.
#
# A LABEL NOT FOUND IS NOT A PASS. Run 49913692160 looked for "Transactional"/"Promotional" (the app says "Transactions"/"Promotions"),
# found neither, and exited 0. Here a label this script has to TAP and cannot find is not measured (exit 2), and an absence is only ever
# asserted next to a guard that proves the screen is the one meant (a missing node on the wrong screen is not an absence).
#
# SECTIONS ARE INDEPENDENT. Each starts by restarting the app, and runs in its own subshell, so a section that cannot be measured is
# reported as such and the next one still runs: a real run costs a CI cycle, and one wrong guess must not hide the rest.
#
# Exit codes:
#   0  every assertion held and every section was measured
#   1  a screen was reached and an assertion failed: the app did not show what was asserted (takes priority over 2)
#   2  not measured: an install that did not take, a role that never moved, a seeder that wrote less than it should, a keyguard over the
#      capture, an unreadable dump, a seeded state that is not what the walk assumes, or a section in which a label the walk had to tap
#      could not be found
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
CATCHUP_WAIT="${WALK_CATCHUP_WAIT:-75}" # seconds the app is left open for its catch-up before the first section
POLL="${WALK_POLL:-3}"
SETTLE="${WALK_SETTLE:-2}"      # seconds after a tap, a long press or a back, for the screen to change
ROLE_ATTEMPTS="${WALK_ROLE_ATTEMPTS:-20}"
ROLE_POLL="${WALK_ROLE_POLL:-5}"
UIA=(python3 -I "$HERE/uia.py")
LUM=(python3 -I "$HERE/luminance.py")
mkdir -p "$OUT"
REPORT="$OUT/walk-report.md"
FAILURES="$OUT/failures.txt"
UNMEASURED="$OUT/unmeasured.txt"
: > "$REPORT"; : > "$FAILURES"; : > "$UNMEASURED"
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
note "# Screen walk, steps 2.8n and 2.8o"
note "Seeded ${written% *} SMS rows and one MMS. Evidence is the text each dump holds, printed below; a screenshot is saved per step for a person."

# A saved contact, for TC-SRCH-04 (a name that finds a number's messages). Unlike the SMS provider, the contacts provider accepts the
# shell's insert, and it is CHECKED afterwards: a shell insert that stored nothing would otherwise read as a success (docs/07 §5.1).
CONTACT_OK=0
adb shell "content insert --uri content://com.android.contacts/raw_contacts --bind account_type:n: --bind account_name:n:" > /dev/null 2>&1 || true
rid="$(adb shell "content query --uri content://com.android.contacts/raw_contacts --projection _id" 2> /dev/null | tr -d '\r' | sed -n 's/.*_id=\([0-9][0-9]*\).*/\1/p' | tail -1)"
if [ -n "$rid" ]; then
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/name --bind data1:s:'Sakura Demo'" > /dev/null 2>&1 || true
  adb shell "content insert --uri content://com.android.contacts/data --bind raw_contact_id:i:$rid --bind mimetype:s:vnd.android.cursor.item/phone_v2 --bind data1:s:+919000000002 --bind data2:i:2" > /dev/null 2>&1 || true
  adb shell "content query --uri content://com.android.contacts/data/phones --projection display_name:data1" 2> /dev/null | tr -d '\r' | grep -q 'Sakura Demo' && CONTACT_OK=1
fi
note "Thread stamps the provider holds after seeding (report only): $(grep -o 'threadStamps.*' "$OUT/seed.log" | tail -1)"
note "Saved contact for the search walk: $([ "$CONTACT_OK" = 1 ] && echo 'inserted and read back' || echo 'NOT inserted (TC-SRCH-04 will not be measured)')"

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
brightness() { # prints the screen's mean brightness 0-255, or nothing if it could not be read
  adb exec-out screencap > "$OUT/raw.bin" 2> /dev/null || true
  "${LUM[@]}" "$OUT/raw.bin" 2> /dev/null
}
show() { # name: the texts on screen, into the log (and a screenshot for a person)
  dump_now
  keyguard_check
  adb exec-out screencap -p > "$OUT/$1.png" 2> /dev/null || true
  [ -s "$OUT/$1.png" ] || not_measured "the screenshot '$1' is empty"
  note "### $1  (brightness $(brightness || true))"
  note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'
}
# The swipes are computed from the screen's own size. Fixed coordinates of 540 1800 were off the 320x640 screen the runner boots, so for two steps
# the walk never scrolled at all, and every "nothing below the fold" had looked at the first screen twice (docs/07 §5, step 2.14).
SCREEN_W=""; SCREEN_H=""
screen_size() {
  read -r SCREEN_W SCREEN_H <<< "$(adb shell wm size 2> /dev/null | tr -d '\r' | sed -n 's/.*: \([0-9][0-9]*\)x\([0-9][0-9]*\).*/\1 \2/p' | tail -1)"
  [ -n "$SCREEN_H" ] || not_measured "the screen's size could not be read, so no scroll could be placed on it"
}
scroll_down() { [ -n "$SCREEN_H" ] || screen_size; adb shell input swipe $((SCREEN_W / 2)) $((SCREEN_H * 3 / 4)) $((SCREEN_W / 2)) $((SCREEN_H / 4)) 1000; sleep "$SETTLE"; }
scroll_up() { [ -n "$SCREEN_H" ] || screen_size; adb shell input swipe $((SCREEN_W / 2)) $((SCREEN_H / 4)) $((SCREEN_W / 2)) $((SCREEN_H * 3 / 4)) 1000; sleep "$SETTLE"; }
# The WHOLE list: up to its top, then down page by page to its end, and EVERY dump is checked. An earlier version looked one screen down, swiped
# back and then looked up: the swipe back overshot to the top, bringing the row into view, and the "up" swipe, unable to move, returned "not
# found" without reading the screen it was on (run 52170145444, TC-SEL-01). The swipes are slow so that they drag and do not fling past rows.
MOVED=0; FOUND_DIR=""; MAX_PAGES="${WALK_MAX_PAGES:-10}"
look_beyond() { # needle: 0 = found, and the list is left showing it. 1 = nowhere in the list. A list with no end in MAX_PAGES is not measured.
  local dir before page
  MOVED=0; FOUND_DIR=""
  for dir in up down; do
    for ((page = 0; page < MAX_PAGES; page++)); do
      before="$("${UIA[@]}" texts "$CUR")"
      "scroll_$dir"
      dump_now
      [ "$("${UIA[@]}" texts "$CUR")" = "$before" ] || MOVED=1
      "${UIA[@]}" has "$CUR" "$1" && { FOUND_DIR="$dir"; return 0; }
      [ "$("${UIA[@]}" texts "$CUR")" = "$before" ] && break
    done
    [ "$page" -lt "$MAX_PAGES" ] || not_measured "the list did not end within $MAX_PAGES swipes $dir, so nothing can be said about '$1'"
  done
  return 1
}
back_to_top() {
  local before page
  for ((page = 0; page < MAX_PAGES; page++)); do
    before="$("${UIA[@]}" texts "$CUR")"; scroll_up; dump_now
    [ "$("${UIA[@]}" texts "$CUR")" = "$before" ] && return 0
  done
}
wait_for() { # needle [seconds] [scroll]: polls until the needle is on screen; 0 if it appeared. With scroll=1 and no luck, one look a screen further down
  local end=$((SECONDS + ${2:-$WAIT}))
  while :; do
    dump_now
    "${UIA[@]}" has "$CUR" "$1" && return 0
    [ "$SECONDS" -ge "$end" ] && break
    sleep "$POLL"
  done
  [ "${3:-0}" = 1 ] || return 1
  # A dump holds only what is VISIBLE: a lazy list leaves a row outside the screen out. Below it (rows with equal stamps change order from run
  # to run), or ABOVE it: a list keeps its first visible row, so a row Undo restores before that one is out of sight upwards (run 52150706836).
  look_beyond "$1" || { back_to_top; return 1; }
  note "[walk] '$1' was not on the first screen; found after scrolling $FOUND_DIR"
}
must_find() { wait_for "$1" "$WAIT" 1 || { show "not-found-$(echo "$1" | tr -c 'A-Za-z0-9' '_')"; not_measured "the label '$1' was not found, so the step that needs it could not be taken"; }; }
tap() { must_find "$1"; local xy; xy="$("${UIA[@]}" centre "$CUR" "$1")"; [ -n "$xy" ] || not_measured "'$1' has no bounds"; say "tap '$1' at $xy"; adb shell input tap $xy; sleep "$SETTLE"; }
long_press() { must_find "$1"; local xy; xy="$("${UIA[@]}" centre "$CUR" "$1")"; [ -n "$xy" ] || not_measured "'$1' has no bounds"; say "long press '$1' at $xy"; adb shell input swipe $xy $xy 1200; sleep "$SETTLE"; }
back() { say "back"; adb shell input keyevent KEYCODE_BACK; sleep "$SETTLE"; }
type_text() { say "type '$1'"; adb shell input text "$1"; sleep "$SETTLE"; }

pass() { note "PASS  $1"; }
fail() { note "FAIL  $1"; echo "$1" >> "$FAILURES"; }
expect() { # name needle: on a screen already reached, the needle must be there
  if wait_for "$2" "$WAIT" 1; then pass "$1  ('$2' on screen)"; else fail "$1  ('$2' NOT on screen after ${WAIT}s)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'; fi
}
expect_gone() { # name needle guard: the needle must go, and the guard must be on the SAME screen: an absence on the wrong screen is not an absence
  local name="$1" needle="$2" guard="$3" end=$((SECONDS + WAIT))
  while :; do
    dump_now
    "${UIA[@]}" has "$CUR" "$guard" || { show "guard-missing"; not_measured "$name: the guard '$guard' is not on screen, so the absence of '$needle' would prove nothing"; }
    if ! "${UIA[@]}" has "$CUR" "$needle"; then
      # A dump holds only what is VISIBLE, so a row scrolled out of view reads as gone (a real run lost VM-TESTBK below the fold when equal provider
      # stamps shuffled the list). Look through the whole list before calling it absent.
      if look_beyond "$needle"; then
        back_to_top
        fail "$name  ('$needle' is off the first screen, $FOUND_DIR: not gone)"; return
      fi
      [ "$MOVED" = 0 ] || back_to_top
      # Said only when the list really continued: a swipe that shows the same texts proves nothing about a longer list.
      [ "$MOVED" = 0 ] || note "[walk] '$needle': absence confirmed only after scrolling (the list continued past the first screen)"
      pass "$name  ('$needle' gone, '$guard' present, nothing beyond the screen)"; return
    fi
    [ "$SECONDS" -ge "$end" ] && break
    sleep "$POLL"
  done
  fail "$name  ('$needle' STILL on screen after ${WAIT}s)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'
}
expect_dark() { # name: the screen's brightness must be below 100 within WAIT
  local end=$((SECONDS + WAIT)) b=""
  while :; do
    b="$(brightness || true)"
    [ -n "$b" ] && [ "$b" -lt 100 ] && { pass "$1  (brightness $b, dark)"; return; }
    [ "$SECONDS" -ge "$end" ] && break
    sleep "$POLL"
  done
  [ -n "$b" ] || not_measured "$1: the brightness of the screen could not be read"
  fail "$1  (brightness ${b}, NOT dark after ${WAIT}s)"
}
expect_light() { # name: the screen's brightness must be above 150 within WAIT
  local end=$((SECONDS + WAIT)) b=""
  while :; do
    b="$(brightness || true)"
    [ -n "$b" ] && [ "$b" -gt 150 ] && { pass "$1  (brightness $b, light)"; return; }
    [ "$SECONDS" -ge "$end" ] && break
    sleep "$POLL"
  done
  [ -n "$b" ] || not_measured "$1: the brightness of the screen could not be read"
  fail "$1  (brightness ${b}, NOT light after ${WAIT}s)"
}
expect_checked() { # name needle: the control carrying this label is checked
  dump_now
  "${UIA[@]}" checked "$CUR" "$2"
  case $? in
    0) pass "$1  ('$2' is checked)" ;;
    1) fail "$1  ('$2' is NOT checked)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```' ;;
    *) not_measured "$1: no control labelled '$2' on screen" ;;
  esac
}

# ---- the inbox, as a section starts ----------------------------------------------------------------------------------------------
tabs_now() { "${UIA[@]}" texts "$CUR" | grep -E '^d:(Personal|Transactions|Promotions)' | tr '\n' '|'; }
wait_ready() { # the first scan is over and the three tab counts have stopped moving
  local end=$((SECONDS + SCAN_WAIT)) prev="" now="" looks=0
  while :; do
    dump_now
    now="$(tabs_now)"; looks=$((looks + 1))
    if "${UIA[@]}" has "$CUR" "Transactions" && ! "${UIA[@]}" has "$CUR" "Sorting your messages" && [ "$now" = "$prev" ]; then return 0; fi
    prev="$now"
    # "Stopped moving" needs two looks, so the wait is never given up on after one.
    [ "$SECONDS" -ge "$end" ] && [ "$looks" -ge 2 ] && break
    sleep "$POLL"
  done
  show "inbox-not-ready"
  not_measured "the inbox never settled within ${SCAN_WAIT}s (no 'Transactions, N unread', or the counts kept moving): the seeded state is not what the walk assumes"
}
restart_app() {
  adb shell am force-stop "$PKG" > /dev/null 2>&1 || true
  adb shell input keyevent KEYCODE_WAKEUP > /dev/null 2>&1 || true
  adb shell wm dismiss-keyguard > /dev/null 2>&1 || true
  adb shell am start -W -n "$PKG/$ACTIVITY" > "$OUT/start.txt" 2>&1 || true
  wait_ready
}
open_tab_with() { # label: the first tab that shows a node with this label (the label may be "=exact"); not measured if none does
  local t
  for t in Personal Transactions Promotions; do
    tap "$t"
    dump_now
    "${UIA[@]}" has "$CUR" "$1" && return 0
    if look_beyond "$1"; then note "[walk] '$1' was not on the first screen of $t; found after scrolling $FOUND_DIR"; return 0; fi
  done
  show "no-tab-has"
  not_measured "no tab shows '$1'"
}
open_inbox_menu_item() { tap "More options"; tap "$1"; }
holds() { # name needle: judged on the dump JUST TAKEN, no waiting (for a screen that does not stay: a snackbar)
  if "${UIA[@]}" has "$CUR" "$2"; then pass "$1  ('$2' on screen)"; else fail "$1  ('$2' NOT on screen)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'; fi
}
lacks() { # name needle guard: the needle is not on the dump just taken, and the guard is (same screen)
  "${UIA[@]}" has "$CUR" "$3" || { show "guard-missing"; not_measured "$1: the guard '$3' is not on screen, so the absence of '$2' would prove nothing"; }
  if "${UIA[@]}" has "$CUR" "$2"; then fail "$1  ('$2' STILL on screen)"; note '```'; note "$("${UIA[@]}" texts "$CUR" | tr '\n' '|')"; note '```'
  else pass "$1  ('$2' gone, '$3' present)"; fi
}
expect_in_some_tab() { # name needle: it must be in one of the three tabs. Used where an earlier step proved it WAS in one, so "not found" is a FAIL
  local t
  for t in Personal Transactions Promotions; do
    tap "$t"
    dump_now
    if "${UIA[@]}" has "$CUR" "$2"; then pass "$1  ('$2' in $t)"; return; fi
  done
  fail "$1  ('$2' in none of the three tabs)"; show "in-none-of-the-tabs"
}
expect_gone_from_every_tab() { # name needle: gone from all three tabs, each with the tab strip as its guard
  local t
  for t in Personal Transactions Promotions; do
    tap "$t"
    expect_gone "$1 (tab $t)" "$2" "Transactions"
  done
}

run_section() { # title function: restart the app, then run the function in a subshell; 2 = not measured, and the walk goes on
  local title="$1" fn="$2" rc
  note "## $title"
  ( restart_app; "$fn"; exit 0 )   # `exit 0` is reached only if nothing in the section called not_measured: its status is not an accident of its last command
  rc=$?
  if [ "$rc" -ne 0 ]; then echo "$title (exit $rc)" >> "$UNMEASURED"; note "**Section not measured (exit $rc): $title**"; fi
}

# ---- 1. the conversation screen, and TC-READ-09 ----------------------------------------------------------------------------------
section_conversation() {
  "${UIA[@]}" has "$CUR" "Personal, 1 unread" || not_measured "the seeded state is not what the walk assumes: 'Personal, 1 unread' is not on screen"
  "${UIA[@]}" has "$CUR" "3 unread messages" || not_measured "the seeded state is not what the walk assumes: no row says '3 unread messages'"
  show "00-inbox"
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
}

# ---- 2. the OTP chip -------------------------------------------------------------------------------------------------------------
section_otp() {
  tap "Transactions"
  tap "AD-OTPDMO"
  show "03-otp-conversation"
  expect "otp: the message body is shown" "is your OTP for login"
  expect "otp: the chip offers the seeded code (described)" "Copy code 483921"
  expect "otp: the chip offers the seeded code (labelled)" "Copy 483921"
  # The code the chip offers must be the one in the body: read it from the chip's own description, then find the same digits in a node
  # that is not the chip. Hard-coding 483921 above is the assertion about the seed; this one is about the relationship.
  local chip_code
  chip_code="$("${UIA[@]}" texts "$CUR" | sed -n 's/^d:Copy code \([0-9]*\)$/\1/p' | head -1)"
  # A bubble is a content-description ("Received: <body>, <time>") in the real dump, not a text node: the first run of this walk found that.
  if [ -n "$chip_code" ] && "${UIA[@]}" texts "$CUR" | grep -v '^[td]:Copy' | grep -q "^[td]:.*$chip_code.* OTP"; then
    pass "otp: the code the chip offers ($chip_code) is the code in the body"
  else
    fail "otp: the code the chip offers ('${chip_code:-none}') is NOT found in a body node"
  fi
}

# ---- 3. Move to ------------------------------------------------------------------------------------------------------------------
section_move() {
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
  expect_gone "TC-MOVE-01: the row has left Transactions" "VM-TESTBK" "Transactions"
  tap "Promotions"
  show "07-promotions"
  expect "TC-MOVE-01: the row is in Promotions" "VM-TESTBK"
}

# ---- 4. selection past starting it (TC-SEL-04, TC-SEL-01) --------------------------------------------------------------------------
section_selection() {
  tap "Transactions"
  long_press "VM-LONGCO"
  expect "selection: a long press starts a selection" "Leave selection"
  back
  expect "TC-SEL-04: back deselects rather than leaving the screen" "VM-LONGCO"
  expect_gone "TC-SEL-04: back leaves the selection" "Leave selection" "Transactions"
  long_press "VM-LONGCO"
  tap "Demo Business Agent"
  tap "AD-OTPDMO"
  show "08-three-selected"
  expect "TC-SEL-01: three conversations are selected" "3 selected"
  tap "Delete"
  # The Undo snackbar does not stay (the first real run lost it between two checks, and the three threads were then really deleted): everything
  # about it is judged on ONE dump, taken at once, and Undo is tapped straight after.
  dump_now
  holds "TC-SEL-01: the deletion is announced" "3 conversations deleted"
  lacks "TC-SEL-01: the first of the three is gone" "VM-LONGCO" "Undo"
  lacks "TC-SEL-01: the second of the three is gone" "Demo Business Agent" "Undo"
  lacks "TC-SEL-01: the third of the three is gone" "AD-OTPDMO" "Undo"
  tap "Undo"
  show "10-undone"
  expect "TC-SEL-01: one undo restores the first" "VM-LONGCO"
  expect "TC-SEL-01: one undo restores the second" "Demo Business Agent"
  expect "TC-SEL-01: one undo restores the third" "AD-OTPDMO"
}

# ---- 5. block a sender (TC-BLK-01, TC-BLK-02) --------------------------------------------------------------------------------------
block_from_conversation() { # label: open the thread, and block its sender from the overflow
  tap "$1"
  tap "More options"
  tap "Block sender"
  # Whether the app leaves the thread after a block is not specified: if the conversation is still up, go back.
  dump_now
  if "${UIA[@]}" has "$CUR" "Back"; then back; fi
}
section_block_brand() {
  open_tab_with "VM-BLKTST"
  expect "block: the sender is in the list before it is blocked" "VM-BLKTST"
  expect "block: the same brand by another operator route is in the list before" "AX-BLKTST"
  block_from_conversation "VM-BLKTST"
  show "11-after-block"
  expect_gone "TC-BLK-01: the blocked thread has left the list" "VM-BLKTST" "Transactions"
  expect_gone "TC-BLK-02: the same brand by another operator route has left it too" "AX-BLKTST" "Transactions"
  open_inbox_menu_item "Blocked"
  show "12-blocked-list"
  expect "TC-BLK-01: the blocked conversation is in the Blocked list" "VM-BLKTST"
}

# ---- 6. block a short code (TC-BLK-03) ---------------------------------------------------------------------------------------------
section_block_short_code() {
  open_tab_with "=56767"
  open_tab_with "AX-56767-T"
  open_tab_with "=56767"
  block_from_conversation "=56767"
  show "13-after-short-code-block"
  expect_in_some_tab "TC-BLK-03: the DLT header that contains the same digits is NOT blocked" "AX-56767-T"
  expect_gone_from_every_tab "TC-BLK-03: the short code itself has left the list" "=56767"
}

# ---- 7. search (TC-SRCH-01, TC-SRCH-04) --------------------------------------------------------------------------------------------
search_for() { # text: tap the field, clear what is in it, type
  tap "Search messages"
  type_text "$1"
}
section_search() {
  tap "Search"
  search_for "Statement"
  show "14-search-body"
  expect "TC-SRCH-01: a body word finds the message" "Statement notice"
  tap "Clear"
  search_for "BZ-SHOPLY"
  expect "TC-SRCH-01: a sender finds its message" "Big sale at Shoply"
  tap "Clear"
  search_for "zzqqxx"
  show "15-search-nothing"
  expect "TC-SRCH-01 control: a query that matches nothing says so" "No messages found"
  [ "$CONTACT_OK" = 1 ] || not_measured "TC-SRCH-04: the saved contact could not be inserted, so a contact name could not be searched"
  tap "Clear"
  search_for "Sakura"
  show "16-search-contact"
  expect "TC-SRCH-04: a saved contact's name finds that number's message" "Call me when you are free"
}

# ---- 8. settings and dark mode (TC-THEME-01..03) ---------------------------------------------------------------------------------
section_theme() {
  local b
  b="$(brightness || true)"
  { [ -n "$b" ] && [ "$b" -gt 150 ]; } || not_measured "the baseline is not a light screen (brightness '${b:-unreadable}'), so a switch to dark could not be seen"
  open_inbox_menu_item "Settings"
  show "17-settings"
  expect "settings: the Appearance group is shown" "Appearance"
  tap "Dark"
  expect_dark "TC-THEME-01: Dark applies immediately, without a restart"
  expect_checked "TC-THEME-01: the Dark choice is the one selected" "Dark"
  show "18-settings-dark"
  back
  show "19-inbox-dark"
  expect "TC-THEME-01: the inbox still reads after the switch (a tab)" "Transactions"
  expect "TC-THEME-01: the inbox still reads after the switch (a tab)" "Promotions"
  expect_dark "TC-THEME-01: the inbox itself is dark"
  restart_app
  expect_dark "TC-THEME-02: the choice survives a restart"
  # (the inbox reading after the restart is already shown by restart_app, which does not return until the tabs are on screen)
  open_inbox_menu_item "Settings"
  tap "Follow the system"
  adb shell cmd uimode night yes > /dev/null 2>&1 || true
  expect_dark "TC-THEME-03: following the system, night mode on turns the app dark"
  adb shell cmd uimode night no > /dev/null 2>&1 || true
  expect_light "TC-THEME-03: following the system, night mode off turns the app light"
  adb shell cmd uimode night auto > /dev/null 2>&1 || true
  show "20-settings-system"
}

# ---- 9. mark everything read (TC-SEL-03), last because it changes every count ------------------------------------------------------
section_mark_all_read() {
  expect "TC-SEL-03 control: unread counts exist before" "unread"
  open_inbox_menu_item "Mark everything read"
  show "21-all-read"
  local t
  for t in Personal Transactions Promotions; do
    tap "$t"
    expect_gone "TC-SEL-03: no unread count is left under $t" "unread" "Transactions"
  done
}

# The seeder pauses (step 2.14), so some rows are written after the app's first scan and wait for its 60 s catch-up (ADR-0033). The app is left open
# past that before anything is judged; this changes what the walk waits for and no assertion.
( restart_app ) && sleep "$CATCHUP_WAIT"

run_section "1. The conversation screen (and TC-READ-09: leaving it, the unread counts are gone)" section_conversation
run_section "2. The OTP chip" section_otp
run_section "3. Move to, from the inbox" section_move
run_section "4. Block a sender (TC-BLK-01, TC-BLK-02)" section_block_brand
run_section "5. Block a short code (TC-BLK-03)" section_block_short_code
run_section "6. Search (TC-SRCH-01, TC-SRCH-04)" section_search
run_section "7. Settings and dark mode (TC-THEME-01, -02, -03)" section_theme
# Selection is the one section that deletes (and undoes): if the Undo is ever missed, the threads are really gone, so it comes after every section
# that looks for them (the first real run searched for a body that this section had really deleted).
run_section "8. Selection past starting it (TC-SEL-04, TC-SEL-01)" section_selection
run_section "9. Mark everything read (TC-SEL-03)" section_mark_all_read

# ---- 10. a lead, not a verdict: does an IMPORTED backup order threads by import order? (ImportOrderProbeTest; asserts nothing) -----
section_import_probe() {
  adb logcat -c
  adb shell am instrument -w -r -e class app.smsorganizer.seed.ImportOrderProbeTest "$INST" | tr -d '\r' > "$OUT/import-raw.txt" 2>&1 || true
  local iran ibad
  iran="$(grep -c '^INSTRUMENTATION_STATUS_CODE: 0' "$OUT/import-raw.txt")"
  ibad="$(grep -c '^INSTRUMENTATION_STATUS_CODE: -[12]\|Process crashed' "$OUT/import-raw.txt")"
  { [ "${iran:-0}" -ge 1 ] && [ "${ibad:-0}" -eq 0 ]; } || not_measured "the import probe did not run clean (ok=${iran:-0}, bad=${ibad:-0}); the instrumentation's own words are in $OUT/import-raw.txt"
  adb logcat -d -s IMPORTORDER:I | tr -d '\r' | sed 's/^.*IMPORTORDER *: *//' > "$OUT/import.log" 2>&1 || true
  { grep -q '^group=A inboxOrder' "$OUT/import.log" && grep -q '^group=D inboxOrder' "$OUT/import.log"; } || not_measured "the import probe printed no inbox order for a group (it observed nothing)"
  note '```'; note "$(cat "$OUT/import.log")"; note '```'
}
run_section "10. Does an imported backup order the inbox by import order? (report only; no assertion)" section_import_probe

note "## Verdict"
failures="$(wc -l < "$FAILURES" | tr -d ' ')"
unmeasured="$(wc -l < "$UNMEASURED" | tr -d ' ')"
if [ "${failures:-0}" -ne 0 ]; then
  note "**$failures assertion(s) FAILED.** The screen was reached and did not show what was asserted; see the FAIL lines and the texts above."
  [ "${unmeasured:-0}" -ne 0 ] && note "Also not measured: $(tr '\n' ';' < "$UNMEASURED")"
  say "FAIL: $failures assertion(s) failed"
  exit 1
fi
if [ "${unmeasured:-0}" -ne 0 ]; then
  note "**Not every section was measured:** $(tr '\n' ';' < "$UNMEASURED") No assertion that ran failed, and that is not a pass."
  say "NOT MEASURED: $unmeasured section(s)"
  exit 2
fi
note "Every assertion held and every section was measured. This is the screens above on one API 34 image, from a dump's text: not a real inbox, not a phone."
say "PASS: every assertion held"
