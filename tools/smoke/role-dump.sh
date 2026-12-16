#!/usr/bin/env bash
# SCRATCH, smoke branch only: run DefaultSmsRoleTest and print the semantics tree it logs on timeout.
set -uo pipefail
PKG=app.smsorganizer.debug
adb uninstall "$PKG" >/dev/null 2>&1; adb uninstall "$PKG.test" >/dev/null 2>&1
adb install -r app/build/outputs/apk/debug/app-debug.apk >/dev/null && adb install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk >/dev/null || { echo "INSTALL FAILED"; exit 0; }
adb logcat -c
adb shell am instrument -w -e class app.smsorganizer.DefaultSmsRoleTest "$PKG.test/androidx.test.runner.AndroidJUnitRunner" 2>&1 | tr -d '\r' > /tmp/inst.txt
echo "RESULT: $(grep -E '^(OK|FAILURES|Tests run)|Time:' /tmp/inst.txt | tr '\n' ' ')"
echo "=== SEMDUMP"; adb logcat -d | grep -E "SEMDUMP" | sed 's/^.*SEMDUMP[A-Z]* *: //' | cut -c1-240 | head -120
echo "=== crashes/ANR for the app"; adb logcat -d | grep -E "FATAL|ANR in|app.smsorganizer.*Exception" | cut -c1-240 | head -10
