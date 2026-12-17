#!/usr/bin/env bash
# THE EMULATOR SEEDING SPIKE (docs/07 §5). REPORT ONLY: it answers three questions with what was run and what was seen, and it
# exits 0 whatever the answers are, because an answer of "no" is a result and not a failure. Only a broken precondition exits 2.
#
#   Q1  Can the SMS role be granted non-interactively, and does the app then hold it?
#   Q2  Can `adb shell am broadcast -n` reach a NON-exported receiver? (A control receiver, exported, proves the method delivers.)
#   Q3  Does the emulator's provider leave a thread's snippet blank over readable messages, the shape TC-READ-07 was found on?
#
# Usage: spike.sh path/to/app-debug.apk path/to/app-debug-androidTest.apk
set -uo pipefail
APK="${1:?usage: spike.sh app-debug.apk app-debug-androidTest.apk}"
TEST_APK="${2:?usage: spike.sh app-debug.apk app-debug-androidTest.apk}"
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
TEST_PKG="$PKG.test"
OUT="${SMOKE_OUT_DIR:-build/smoke}"
mkdir -p "$OUT"
REPORT="$OUT/spike-report.md"
say() { printf '[spike] %s\n' "$*"; }
note() { printf '%s\n' "$*" | tee -a "$REPORT"; }
: > "$REPORT"

adb uninstall "$PKG" > /dev/null 2>&1 || true
adb uninstall "$TEST_PKG" > /dev/null 2>&1 || true
adb install -r "$APK" > "$OUT/spike-install.txt" 2>&1 && adb install -r "$TEST_APK" >> "$OUT/spike-install.txt" 2>&1 \
  || { say "PRECONDITION FAILED: install"; cat "$OUT/spike-install.txt"; exit 2; }
adb shell "getprop ro.build.version.sdk; getprop ro.product.model; getprop ro.build.tags" | tr -d '\r' > "$OUT/spike-device.txt"
note "## Device"; note '```'; note "$(cat "$OUT/spike-device.txt")"; note '```'

# ---- Q1: the role -----------------------------------------------------------------------------------------------------------
note "## Q1 Granting the SMS role without a dialog"
before="$(adb shell dumpsys role 2>&1 | tr -d '\r' | grep -A3 'android.app.role.SMS' | head -8)"
grant="$(adb shell cmd role add-role-holder --user 0 android.app.role.SMS "$PKG" 2>&1 | tr -d '\r')"
sleep 2
after="$(adb shell dumpsys role 2>&1 | tr -d '\r' | grep -A3 'android.app.role.SMS' | head -8)"
note "command: \`cmd role add-role-holder --user 0 android.app.role.SMS $PKG\`"
note "its output: \`${grant:-<empty>}\`"
note "holders before:"; note '```'; note "$before"; note '```'
note "holders after:"; note '```'; note "$after"; note '```'
if grep -q "$PKG" <<<"$after"; then note "**Q1 answer: yes, the app holds the role after the command.**"; else note "**Q1 answer: NO, the package is not among the holders afterwards.**"; fi

# ---- Q2: a non-exported receiver ---------------------------------------------------------------------------------------------
note "## Q2 Can the shell reach a non-exported receiver?"
# A freshly installed package is in the "stopped" state and is not sent broadcasts unless FLAG_INCLUDE_STOPPED_PACKAGES (0x20) is set:
# the first run of this spike, without it, reached NEITHER receiver, which is why the control exists.
adb logcat -c
ctl="$(adb shell am broadcast -f 0x20 -n "$TEST_PKG/app.smsorganizer.spike.ControlReceiver" -a app.smsorganizer.spike.PING 2>&1 | tr -d '\r')"
probe="$(adb shell am broadcast -f 0x20 -n "$TEST_PKG/app.smsorganizer.spike.ProbeReceiver" -a app.smsorganizer.spike.PING 2>&1 | tr -d '\r')"
sleep 3
adb logcat -d -s SPIKE:I > "$OUT/spike-receivers.txt" 2>&1
# Why a receiver was not reached is answered by the system's own words, not guessed: everything logged about the test package.
adb logcat -d > "$OUT/spike-receivers-full.txt" 2>&1
note "the system's lines naming the test package or either receiver (not only our own tag):"; note '```'
note "$(grep -E "$TEST_PKG|ProbeReceiver|ControlReceiver|not exported|Permission Denial" "$OUT/spike-receivers-full.txt" | cut -c1-220 | head -25)"; note '```'
note "registered receivers of the test package:"; note '```'
note "$(adb shell dumpsys package "$TEST_PKG" | tr -d '\r' | grep -iE "Receiver|stopped=|enabled=|exported" | head -12)"; note '```'
note "exported control, \`am broadcast -n\`: \`$(tr '\n' ' ' <<<"$ctl")\`"
note "non-exported probe, \`am broadcast -n\`: \`$(tr '\n' ' ' <<<"$probe")\`"
note "log lines from the two receivers:"; note '```'; note "$(grep 'receiver-reached' "$OUT/spike-receivers.txt")"; note '```'
c=0; p=0
grep -q 'name=ControlReceiver' "$OUT/spike-receivers.txt" && c=1
grep -q 'name=ProbeReceiver' "$OUT/spike-receivers.txt" && p=1
if [ "$c" -eq 0 ]; then
  note "**Q2 answer: VOID. The exported control was not reached, so the method does not deliver and nothing can be said about the non-exported one.**"
elif [ "$p" -eq 1 ]; then
  note "**Q2 answer: YES, the shell CAN reach a non-exported receiver here. A non-exported seeding receiver is not available; use instrumentation.**"
else
  note "**Q2 answer: NO, the control was reached and the non-exported probe was not. The method works and non-exported is refused.**"
fi

# ---- Q3: what the provider makes of each shape -------------------------------------------------------------------------------
note "## Q3 What the emulator's provider leaves behind"
adb logcat -c
adb shell pm grant "$PKG" android.permission.READ_CONTACTS > /dev/null 2>&1 || true
inst="$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/^instrumentation:\(.*\) (target=$PKG)\$/\1/p" | head -1)"
say "instrumentation: ${inst:-<none>}"
adb shell am instrument -w -e class app.smsorganizer.spike.ProviderShapeSpikeTest "$inst" > "$OUT/spike-instrument.txt" 2>&1
adb logcat -d -s SPIKE:I > "$OUT/spike-provider.txt" 2>&1
note "instrument result: \`$(tail -3 "$OUT/spike-instrument.txt" | tr '\n' ' ')\`"
note '```'; note "$(sed 's/^.*SPIKE *: *//' "$OUT/spike-provider.txt" | grep -v receiver-reached)"; note '```'
blank="$(grep -o 'blank-snippet-threads=[0-9]*' "$OUT/spike-provider.txt" | tail -1)"
note "**Q3 answer: ${blank:-the test produced no answer (see the instrument result above)}.** A count above 0 means the provider itself left a snippet blank over messages that exist."

# ---- Q5: the agent shape, a thread whose canonical address is base32 of the whole URI --------------------------------------
note "## Q5 An agent thread whose canonical address is the encoded URI: what the provider holds, and what the app's inbox shows"
adb logcat -c
adb shell am instrument -w -e class app.smsorganizer.spike.RbmShapeSpikeTest "$inst" > "$OUT/spike-rbm-instrument.txt" 2>&1
adb logcat -d -s SPIKE:I > "$OUT/spike-rbm.txt" 2>&1
note "instrument result: \`$(tail -3 "$OUT/spike-rbm-instrument.txt" | tr '\n' ' ')\`"
note '```'; note "$(sed 's/^.*SPIKE *: *//' "$OUT/spike-rbm.txt" | grep -v receiver-reached)"; note '```'

# ---- Q4: marking read when the app is NOT the default (the owner's setup) ---------------------------------------------------
note "## Q4 Does the provider change when the app marks a thread read after losing the role?"
# The role must be absent when the permissions are pinned, and absent when the test process starts: taking it away from a running
# process revokes what it granted and the platform kills that process. Nothing of this app is running here (the Q3 run ended).
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1; sleep 3
for perm in READ_SMS SEND_SMS RECEIVE_SMS RECEIVE_MMS RECEIVE_WAP_PUSH READ_CONTACTS READ_PHONE_STATE POST_NOTIFICATIONS; do
  adb shell pm grant "$PKG" "android.permission.$perm" > /dev/null 2>&1
done
adb shell cmd role add-role-holder --user 0 android.app.role.SMS "$PKG" > /dev/null 2>&1; sleep 3
adb logcat -c
adb shell am instrument -w -e class app.smsorganizer.spike.ReadMarkSpikeTest "$inst" > "$OUT/spike-readmark-instrument.txt" 2>&1
adb logcat -d -s SPIKE:I > "$OUT/spike-readmark.txt" 2>&1
note "instrument result: \`$(tail -3 "$OUT/spike-readmark-instrument.txt" | tr '\n' ' ')\`"
note '```'; note "$(sed 's/^.*SPIKE *: *//' "$OUT/spike-readmark.txt" | grep -v receiver-reached)"; note '```'

adb logcat -b all -d > "$OUT/spike-logcat.txt" 2>&1 || true
[ -n "${GITHUB_STEP_SUMMARY:-}" ] && cat "$REPORT" >> "$GITHUB_STEP_SUMMARY"
say "report: $REPORT"
exit 0
