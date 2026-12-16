#!/usr/bin/env bash
# Tests instrumented.sh's verdicts against a fake `adb`: the script is the thing that says pass or fail, so it is the thing to test.
# Run: tools/smoke/test-instrumented.sh   (no emulator needed)
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

cat > "$TMP/adb" <<'FAKE'
#!/usr/bin/env bash
case "$1" in
  uninstall) exit 0 ;;
  install) [ "${FAKE_INSTALL:-ok}" = ok ] && { echo Success; exit 0; } || { echo "INSTALL_FAILED"; exit 1; } ;;
  shell)
    case "$2" in
      pm) [ "${FAKE_INSTRUMENTATION:-yes}" = yes ] && echo "instrumentation:app.smsorganizer.debug.test/androidx.test.runner.AndroidJUnitRunner (target=app.smsorganizer.debug)" ;;
      am) cat "${FAKE_RAW:-/dev/null}" ;;
    esac ;;
esac
FAKE
chmod +x "$TMP/adb"

status() { # class test code
  printf 'INSTRUMENTATION_STATUS: class=%s\nINSTRUMENTATION_STATUS: test=%s\nINSTRUMENTATION_STATUS_CODE: %s\n' "$1" "$2" "$3"
}
{ status A one 1; status A one 0; status A two 1; status A two 0; } > "$TMP/pass.txt"
{ status A one 1; status A one 0; status A two 1
  printf 'INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: stack=java.lang.AssertionError: boom-reason\n\tat A.two(A.kt:1)\nINSTRUMENTATION_STATUS: test=two\nINSTRUMENTATION_STATUS_CODE: -2\n'; } > "$TMP/fail.txt"
{ status A one 1; status A one -1; } > "$TMP/error.txt"
printf 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\nINSTRUMENTATION_CODE: 0\n' > "$TMP/crash.txt"
printf 'INSTRUMENTATION_RESULT: shortMsg=Unable to find instrumentation target package: app.smsorganizer.debug\nINSTRUMENTATION_CODE: 0\n' > "$TMP/notarget.txt"
printf 'INSTRUMENTATION_CODE: -1\n' > "$TMP/empty.txt"
# A run that crashed AFTER one test passed: the test's OK must not hide the crash.
{ status A one 1; status A one 0; printf 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n'; } > "$TMP/late-crash.txt"
# A failure whose block repeats the class and test lines on later codes: only the LAST code of a test counts.
{ status A one 1; status A one -2; status A one 1; status A one 0; } > "$TMP/rerun.txt"

run() { # name expected_exit VAR=value...
  local name="$1" want="$2"; shift 2
  env PATH="$TMP:$PATH" SMOKE_OUT_DIR="$TMP/out" "$@" "$HERE/instrumented.sh" /dev/null /dev/null > "$TMP/log" 2>&1
  local got=$?
  if [ "$got" -eq "$want" ]; then echo "ok    $name (exit $got)"; else echo "FAIL  $name: wanted exit $want, got $got"; sed 's/^/        /' "$TMP/log"; fails=$((fails+1)); fi
}

run "every test OK passes"                              0 FAKE_RAW="$TMP/pass.txt"
run "one failed test fails"                             1 FAKE_RAW="$TMP/fail.txt"
grep -q "boom-reason" "$TMP/log" && echo "ok    a failing test's reason is in the log" || { echo "FAIL  a failing test's reason is not in the log"; fails=$((fails+1)); }
run "a test that errored fails"                         1 FAKE_RAW="$TMP/error.txt"
run "a crash with no test reported is not a pass"       2 FAKE_RAW="$TMP/crash.txt"
run "a crash after a passing test still fails"          1 FAKE_RAW="$TMP/late-crash.txt"
run "'Unable to find instrumentation target' is not a pass" 2 FAKE_RAW="$TMP/notarget.txt"
run "zero tests reported is not a pass"                 2 FAKE_RAW="$TMP/empty.txt"
run "the last code of a test decides"                   0 FAKE_RAW="$TMP/rerun.txt"
run "an install that fails is a precondition failure"   2 FAKE_RAW="$TMP/pass.txt" FAKE_INSTALL=bad
run "no instrumentation for the app is a precondition failure" 2 FAKE_RAW="$TMP/pass.txt" FAKE_INSTRUMENTATION=no

[ "$fails" -eq 0 ] && echo "all instrumented.sh decisions as expected" || { echo "$fails failed"; exit 1; }
