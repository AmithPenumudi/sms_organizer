#!/usr/bin/env bash
# SCRATCH, smoke branch only: the fixed DefaultSmsRoleTest, then a mutant whose wait names a tag that is never on screen.
set -uo pipefail
PKG=app.smsorganizer.debug; F=app/src/androidTest/kotlin/app/smsorganizer/DefaultSmsRoleTest.kt
run() {
  adb uninstall "$PKG" >/dev/null 2>&1; adb uninstall "$PKG.test" >/dev/null 2>&1
  adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null && adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null || { echo "RESULT $1: INSTALL FAILED"; return; }
  out="$(adb shell am instrument -w -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r')"
  echo "RESULT $1: $(echo "$out" | grep -E '^(OK|FAILURES|Tests run)|Time:|Unable to find' | tr '\n' ' ')"
  echo "$out" | grep -E "Exception|AssertionError" | head -3 | cut -c1-260
  adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1; sleep 3
}
./gradlew -q :app:assembleDebugAndroidTest >/dev/null 2>&1 || echo "BUILD FAILED"
run "FIX (waits for the inbox tag)"
run "FIX again (flap check)"
cp "$F" /tmp/fixed.kt
sed -i 's/const val INBOX_SHOWN = InboxTestTags.TAB_ROW/const val INBOX_SHOWN = "inbox:never-on-screen"/' "$F"
./gradlew -q :app:assembleDebugAndroidTest >/dev/null 2>&1 || echo "BUILD FAILED (mutant)"
run "MUTANT (waits for a tag that is not there)"
cp /tmp/fixed.kt "$F"
