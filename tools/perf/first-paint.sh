#!/usr/bin/env bash
# Drives InboxFirstPaintCostTest over a CROSS of inbox shapes on a running emulator, then writes the report (docs/07 §3.23).
# REPORT ONLY: it exits 0 whatever the numbers say, because a number is not a failure. Exit 2 is a broken precondition or a cell
# that did not measure (a seeding that fell short, a recorder that saw nothing), and that is never a pass.
#
# Read docs/07 §3.23 and §5 before trusting any of this. Counts (queries, rows returned) do not depend on the host; milliseconds
# here come from a software-rendered emulator and are used only as growth ratios, never as a phone figure.
#
# Usage: first-paint.sh app-debug.apk app-debug-androidTest.apk [threads,perThread,blankPercent[,cold] ...]
#   default cells (the cross, docs/07 §3.23): 60,1,100  60,20,100  120,1,100  120,20,100, then 120,20,100,cold (the same inbox
#   read again in a fresh process: the only cell whose first emission includes opening the encrypted database), then the
#   control 120,20,0. Seeding goes
#   through the provider one row at a time (about 0.3 s a row on a software-emulated image), which is why the cross is this size;
#   a larger one is the same command with other cells, and the report reads whatever cells it is given.
set -uo pipefail
APK="${1:?usage: first-paint.sh app-debug.apk app-debug-androidTest.apk [cells...]}"
TEST_APK="${2:?usage: first-paint.sh app-debug.apk app-debug-androidTest.apk [cells...]}"
shift 2
CELLS=("$@")
[ ${#CELLS[@]} -eq 0 ] && CELLS=(60,1,100 60,20,100 120,1,100 120,20,100 120,20,100,cold 120,20,0)
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
OUT="${PERF_OUT_DIR:-build/perf}"
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
mkdir -p "$OUT"
rm -f "$OUT"/cell-*.log "$OUT"/cell-*.status
say() { printf '[first-paint] %s\n' "$*"; }

holder() { adb shell cmd role get-role-holders android.app.role.SMS 2>/dev/null | tr -d '\r'; }
# `cmd role` prints a TimeoutException whether or not it worked (docs/07 §5.1): ask for the holder, and keep asking.
take_role() {
  for _ in $(seq 1 20); do
    adb shell cmd role add-role-holder --user 0 android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
    sleep 5
    [ "$(holder)" = "$PKG" ] && return 0
  done
  return 1
}

adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
# On a software-emulated image the package verifier can time out (INSTALL_FAILED_VERIFICATION_FAILURE) and block the install.
adb shell settings put global verifier_verify_adb_installs 0 > /dev/null 2>&1 || true
adb shell settings put global package_verifier_enable 0 > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true
adb uninstall "$PKG" > /dev/null 2>&1 || true
if ! { adb install -r "$APK" && adb install -r "$TEST_APK"; } > "$OUT/install.txt" 2>&1; then
  say "PRECONDITION FAILED: the APKs did not install"; cat "$OUT/install.txt"; exit 2
fi
inst="$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/^instrumentation:\(.*\) (target=$PKG)\$/\1/p" | head -1)"
[ -z "$inst" ] && { say "PRECONDITION FAILED: no instrumentation targets $PKG"; exit 2; }
adb shell settings put global hide_error_dialogs 1 > /dev/null 2>&1 || true
adb shell pm grant "$PKG" android.permission.READ_CONTACTS > /dev/null 2>&1 || true
take_role || { say "PRECONDITION FAILED: the SMS role never moved to $PKG (holder: $(holder))"; exit 2; }
adb shell "getprop ro.build.version.sdk; getprop ro.product.model" | tr -d '\r' > "$OUT/device.txt"

for cell in "${CELLS[@]}"; do
  IFS=, read -r n m b mode <<< "$cell"
  name="cell-$n-$m-$b"
  seed_arg=true
  # A fourth field "cold" re-reads what the provider already holds, in a fresh process, without seeding.
  [ "$mode" = "cold" ] && { name="$name-cold"; seed_arg=false; }
  say "cell threads=$n perThread=$m blankPercent=$b"
  # Held again before every cell, and the holder recorded after it: losing the role revokes the permissions it granted and
  # kills the app process mid-test (docs/07 §3.5), so a cell that lost it must say so rather than just fail.
  take_role || { say "PRECONDITION FAILED: the SMS role never moved to $PKG for cell $cell"; exit 2; }
  adb logcat -c
  adb shell am instrument -w -r -e class app.smsorganizer.perf.InboxFirstPaintCostTest \
    -e threads "$n" -e perThread "$m" -e blankPercent "$b" -e seed "$seed_arg" "$inst" | tr -d '\r' > "$OUT/$name-instrument.txt" 2>&1 || true
  adb logcat -d -s FIRSTPAINT:I | tr -d '\r' > "$OUT/$name.log" 2>&1 || true
  echo "role holder after the cell: $(holder)" > "$OUT/$name.role"
  # The test's own verdict, from what it reported (code 0 = ok, anything else is not a measurement).
  code="$(grep -o 'INSTRUMENTATION_STATUS_CODE: -\?[0-9]*' "$OUT/$name-instrument.txt" | tail -1 | grep -o -- '-\?[0-9]*$')"
  if [ "$code" = "0" ]; then echo PASS > "$OUT/$name.status"; else echo "FAIL code=${code:-none}" > "$OUT/$name.status"; fi
  say "  -> $(cat "$OUT/$name.status")"
done
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true

python3 -I "$HERE/first_paint_report.py" "$OUT" | tee "$OUT/first-paint-report.md"
exit "${PIPESTATUS[0]}"
