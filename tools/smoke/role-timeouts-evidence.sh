#!/usr/bin/env bash
# SCRATCH, smoke branch only. Why does DefaultSmsRoleTest fail on the runner even with a 30 s wait? Samples the role holder while it runs.
set -uo pipefail
PKG=app.smsorganizer.debug
adb uninstall "$PKG" >/dev/null 2>&1; adb uninstall "$PKG.test" >/dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null && adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null || { echo "INSTALL FAILED"; exit 0; }
adb logcat -c
( adb shell am instrument -w -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r' > /tmp/inst.txt ) &
for i in $(seq 1 40); do
  h="$(adb shell dumpsys role 2>/dev/null | tr -d '\r' | grep -A2 'name=android.app.role.SMS' | grep holders | tr -d ' ')"
  alive="$(adb shell pidof "$PKG" | tr -d '\r')"
  echo "SAMPLE t=$((i*2)) $h pid=${alive:-none}"; sleep 2
done
wait
echo "RESULT: $(grep -E '^(OK|FAILURES|Tests run)|Time:' /tmp/inst.txt | tr '\n' ' ')"
grep -E "Exception|Error" /tmp/inst.txt | head -6 | cut -c1-300
echo "--- app/system lines"
adb logcat -d | grep -E "RoleManager|app.smsorganizer|AndroidRuntime|FATAL|Killing|permissions revoked" | cut -c1-220 | head -40
