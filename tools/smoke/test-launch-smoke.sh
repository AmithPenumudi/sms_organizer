#!/usr/bin/env bash
# Tests launch-smoke.sh's decisions against a fake `adb`: the script is the thing that says pass or fail, so it is the thing to test.
# Run: tools/smoke/test-launch-smoke.sh   (no emulator needed)
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

# A fake adb whose answers come from files named by the scenario.
cat > "$TMP/adb" <<'FAKE'
#!/usr/bin/env bash
case "$1" in
  uninstall) exit 0 ;;
  install) [ "${FAKE_INSTALL:-ok}" = ok ] && { echo Success; exit 0; } || { echo "INSTALL_FAILED"; exit 1; } ;;
  logcat) if [[ "$*" == *"-b crash"* ]]; then printf '%s' "${FAKE_CRASH:-}"; fi; exit 0 ;;
  shell)
    case "$2" in
      dumpsys) printf '%s\n' "${FAKE_DUMPSYS:-}" ;;
      pidof) printf '%s\n' "${FAKE_PID:-}" ;;
      am) echo "Status: ok" ;;
    esac ;;
esac
FAKE
chmod +x "$TMP/adb"

run() { # name expected_exit  VAR=value...
  local name="$1" want="$2"; shift 2
  env PATH="$TMP:$PATH" SMOKE_WAIT_SECONDS=0 SMOKE_OUT_DIR="$TMP/out" "$@" "$HERE/launch-smoke.sh" /dev/null > "$TMP/log" 2>&1
  local got=$?
  if [ "$got" -eq "$want" ]; then echo "ok    $name (exit $got)"; else echo "FAIL  $name: wanted exit $want, got $got"; sed 's/^/        /' "$TMP/log"; fails=$((fails+1)); fi
}

CRASH=$'12-15 FATAL EXCEPTION: DefaultDispatcher-worker-2\nProcess: app.smsorganizer.debug, PID: 123\njava.lang.SecurityException: Permission Denial'
run "alive and a clean crash buffer passes"              0 FAKE_PID=4242
run "a dead process fails"                               1 FAKE_PID=
run "a crash buffer naming the app fails even if a pid exists" 1 FAKE_PID=4242 "FAKE_CRASH=$CRASH"
run "a dead process AND a crash both fail"               1 FAKE_PID= "FAKE_CRASH=$CRASH"
run "a crash of ANOTHER process does not fail the app"   0 FAKE_PID=4242 "FAKE_CRASH=$(printf 'FATAL EXCEPTION: main\nProcess: com.android.vending, PID: 9')"
run "an install that fails is a precondition, not a verdict" 2 FAKE_INSTALL=fail FAKE_PID=4242
run "an already granted permission is a precondition, not a pass" 2 FAKE_PID=4242 "FAKE_DUMPSYS=android.permission.READ_CONTACTS: granted=true"
run "an ungranted permission line does not trip the precondition" 0 FAKE_PID=4242 "FAKE_DUMPSYS=android.permission.READ_CONTACTS: granted=false"

[ "$fails" -eq 0 ] && echo "all scenarios behaved" || { echo "$fails scenario(s) failed"; exit 1; }
