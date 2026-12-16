#!/usr/bin/env bash
# SCRATCH, smoke branch only: DefaultSmsRoleTest three times on the fix, then once with the resume re-read removed.
set -uo pipefail
PKG=app.smsorganizer.debug; M=app/src/main/kotlin/app/smsorganizer/MainActivity.kt
run() {
  adb uninstall "$PKG" >/dev/null 2>&1; adb uninstall "$PKG.test" >/dev/null 2>&1
  adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null && adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null || { echo "RESULT $1: INSTALL FAILED"; return; }
  out="$(adb shell am instrument -w -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r')"
  echo "RESULT $1: $(echo "$out" | grep -E '^(OK|FAILURES|Tests run)|Time:|Unable to find' | tr '\n' ' ')"
  echo "$out" | grep -E "Exception|AssertionError" | head -2 | cut -c1-240
  adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" >/dev/null 2>&1; sleep 3
}
run "FIX 1"; run "FIX 2"; run "FIX 3"
cp "$M" /tmp/MA.kt
sed -i 's/^\( *\)viewModel.refresh()$/\1\/\/ viewModel.refresh()/' "$M"
grep -c "// viewModel.refresh()" "$M"
./gradlew -q assembleDebug :app:assembleDebugAndroidTest >/dev/null 2>&1 || echo "BUILD FAILED (mutant)"
run "MUTANT no resume re-read 1"; run "MUTANT no resume re-read 2"
cp /tmp/MA.kt "$M"
