#!/usr/bin/env bash
# SCRATCH, smoke branch only. Runs DefaultSmsRoleTest in three builds: the main branch's 1 s default, the 30 s fix, and a 1 ms mutant.
set -uo pipefail
PKG=app.smsorganizer.debug; F=app/src/androidTest/kotlin/app/smsorganizer/DefaultSmsRoleTest.kt
run() { # label
  adb uninstall "$PKG" >/dev/null 2>&1; adb uninstall "$PKG.test" >/dev/null 2>&1
  adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null && adb install -r "app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk" >/dev/null || { echo "RESULT $1: INSTALL FAILED"; return; }
  adb shell pm grant "$PKG" android.permission.READ_CONTACTS >/dev/null 2>&1
  out="$(adb shell am instrument -w -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r')"
  echo "RESULT $1: $(echo "$out" | grep -E '^(OK|FAILURES|Tests run)|Time:|INSTRUMENTATION_CODE|Unable to find' | tr '\n' ' ')"
  echo "$out" | grep -E "ComposeTimeout|Process crashed|AssertionError|waitUntil" | head -3
  adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1; sleep 2
}
build() { ./gradlew -q :app:assembleDebugAndroidTest >/dev/null 2>&1 || echo "BUILD FAILED"; }
cp "$F" /tmp/fixed.kt
sed -i 's/, UI_TIMEOUT_MS)/)/' "$F"; build; run "A main-as-is (Compose 1 s default)"
cp /tmp/fixed.kt "$F"; build; run "B fix (30 s)"
sed -i 's/UI_TIMEOUT_MS = 30_000L/UI_TIMEOUT_MS = 1L/' "$F"; build; run "C mutant (1 ms)"
cp /tmp/fixed.kt "$F"
