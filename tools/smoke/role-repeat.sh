#!/usr/bin/env bash
# SCRATCH, smoke branch only: run DefaultSmsRoleTest N times on one emulator; for each failing iteration print what the system
# did to the app's activity and process (not only the test's own stack).
set -uo pipefail
APK="${1:?}"; TEST_APK="${2:?}"; N="${REPEAT_N:-40}"
PKG=app.smsorganizer.debug
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true; adb uninstall "$PKG" > /dev/null 2>&1 || true
adb install -r "$APK" > /dev/null && adb install -r "$TEST_APK" > /dev/null || { echo "INSTALL FAILED"; exit 0; }
pass=0; fail=0
# CPU contention on the device, to make a timing fault likelier: four busy loops for the whole run.
for k in 1 2 3 4; do adb shell "nohup sh -c 'while :; do :; done' >/dev/null 2>&1 &" ; done
for i in $(seq 1 "$N"); do
  adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1; adb uninstall "$PKG.test" > /dev/null 2>&1; adb uninstall "$PKG" > /dev/null 2>&1
  adb install -r "$APK" > /dev/null && adb install -r "$TEST_APK" > /dev/null || { echo "ITER $i: INSTALL FAILED"; continue; }
  adb logcat -c; adb logcat -b events -c
  out="$(adb shell am instrument -w -r -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r')"
  codes="$(echo "$out" | grep -E '^INSTRUMENTATION_STATUS_CODE: (-1|-2)' | wc -l)"
  ok="$(echo "$out" | grep -cE '^INSTRUMENTATION_STATUS_CODE: 0')"
  if [ "$codes" -gt 0 ] || [ "$ok" -lt 2 ]; then
    fail=$((fail+1)); echo "ITER $i: FAIL (ok=$ok bad=$codes)"
    echo "$out" | grep -E "^INSTRUMENTATION_STATUS: (class|test)=|stack=|NullPointer|Exception|^\s+at (androidx.test|app.smsorganizer)" | grep -B3 -A8 -E "stack=" | head -40 | cut -c1-200
    echo "--- system lines for the app, iter $i"
    adb logcat -d -v threadtime | grep -E "ActivityTaskManager|ActivityManager|WindowManager" | grep -E "smsorganizer|Killing|died|finish|Destroy|force" | head -40 | cut -c1-220
    echo "--- events for the app, iter $i"
    adb logcat -b events -d | grep -E "smsorganizer|am_kill|am_proc_died|am_destroy|am_finish|wm_destroy|wm_finish|am_restart" | head -30 | cut -c1-200
    echo "--- end iter $i"
  else pass=$((pass+1)); echo "ITER $i: ok"; fi
  adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1; sleep 2
done
echo "REPEAT-RESULT pass=$pass fail=$fail of $N"
