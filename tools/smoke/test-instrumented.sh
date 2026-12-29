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

# Real trace shapes, printed by JUnit 4 and Compose UI test from a failing test run on the JVM (step 2.27, ADR-0057). Only our own class
# and file names are changed, and the tail is shortened. In both, the first line naming our code is BELOW line 4.
cat > "$TMP/node.stack" <<'STACK'
java.lang.AssertionError: Failed: assertExists.
Reason: Expected exactly '1' node but could not find any node that satisfies: (TestTag = 'inbox:tabs')

	at androidx.compose.ui.test.SemanticsNodeInteraction.fetchOneOrThrow(SemanticsNodeInteraction.kt:178)
	at androidx.compose.ui.test.SemanticsNodeInteraction.fetchOneOrThrow$default(SemanticsNodeInteraction.kt:150)
	at androidx.compose.ui.test.SemanticsNodeInteraction.assertExists(SemanticsNodeInteraction.kt:125)
	at androidx.compose.ui.test.SemanticsNodeInteraction.assertExists$default(SemanticsNodeInteraction.kt:124)
	at app.smsorganizer.InboxShapesTest.tabs$lambda$0(InboxShapesTest.kt:18)
	at app.smsorganizer.InboxShapesTest.within(InboxShapesTest.kt:24)
	at app.smsorganizer.InboxShapesTest.tabs(InboxShapesTest.kt:16)
	at java.base/java.lang.reflect.Method.invoke(Method.java:580)
	at org.junit.runners.model.FrameworkMethod$1.runReflectiveCall(FrameworkMethod.java:59)
	at org.junit.internal.runners.model.ReflectiveCallable.run(ReflectiveCallable.java:12)
STACK
cat > "$TMP/junit.stack" <<'STACK'
java.lang.AssertionError: expected:<1> but was:<2>
	at org.junit.Assert.fail(Assert.java:89)
	at org.junit.Assert.failNotEquals(Assert.java:835)
	at org.junit.Assert.assertEquals(Assert.java:647)
	at org.junit.Assert.assertEquals(Assert.java:633)
	at app.smsorganizer.DefaultSmsRoleTest.count(DefaultSmsRoleTest.kt:21)
	at java.base/java.lang.reflect.Method.invoke(Method.java:580)
STACK
# A wrapped failure, assembled from the lines above: the root cause and our frame in it come last.
{ printf 'java.lang.RuntimeException: wrapper-reason\n\tat org.junit.runners.model.Statement.evaluate(Statement.java:1)\n'
  for i in 1 2 3 4 5 6 7 8; do printf '\tat org.junit.rules.Frame.f%s(Frame.java:%s)\n' "$i" "$i"; done
  printf 'Caused by: '; cat "$TMP/junit.stack"; } > "$TMP/cause.stack"
# No frame of ours at all, and a message longer than the excerpt keeps.
{ printf 'java.lang.IllegalStateException: long-reason\n'; for i in $(seq 1 40); do printf 'detail line %s\n' "$i"; done
  for i in $(seq 1 30); do printf '\tat android.os.Handler.frame%s(Handler.java:%s)\n' "$i" "$i"; done; } > "$TMP/foreign.stack"
for n in node junit cause foreign; do
  { status A one 1; printf 'INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: stack='; cat "$TMP/$n.stack"
    printf 'INSTRUMENTATION_STATUS: test=one\nINSTRUMENTATION_STATUS_CODE: -2\n'; } > "$TMP/$n.txt"
done

run() { # name expected_exit VAR=value...
  local name="$1" want="$2"; shift 2
  env PATH="$TMP:$PATH" SMOKE_OUT_DIR="$TMP/out" "$@" "$HERE/instrumented.sh" /dev/null /dev/null > "$TMP/log" 2>&1
  local got=$?
  if [ "$got" -eq "$want" ]; then echo "ok    $name (exit $got)"; else echo "FAIL  $name: wanted exit $want, got $got"; sed 's/^/        /' "$TMP/log"; fails=$((fails+1)); fi
}

run "every test OK passes"                              0 FAKE_RAW="$TMP/pass.txt"
run "one failed test fails"                             1 FAKE_RAW="$TMP/fail.txt"
grep -q "boom-reason" "$TMP/log" && echo "ok    a failing test's reason is in the log" || { echo "FAIL  a failing test's reason is not in the log"; fails=$((fails+1)); }
has()  { grep -qF -- "$2" "$TMP/log" && echo "ok    $1" || { echo "FAIL  $1: '$2' is not in the log"; fails=$((fails+1)); }; }
lacks() { grep -qF -- "$2" "$TMP/log" && { echo "FAIL  $1: '$2' is in the log"; fails=$((fails+1)); } || echo "ok    $1"; }
run "a Compose assertion fails"                         1 FAKE_RAW="$TMP/node.txt"
has   "our first line, below line 4, is in the log"     "InboxShapesTest.kt:18"
has   "so are the two callers of ours under it"         "InboxShapesTest.kt:16"
has   "the reason is kept"                              "TestTag = 'inbox:tabs'"
has   "so is where it was thrown"                       "SemanticsNodeInteraction.kt:178"
lacks "framework frames between are left out"           "assertExists\$default"
lacks "framework frames after are left out"             "FrameworkMethod"
has   "and the gap is said"                             "lines left out"
run "a JUnit assertion fails"                           1 FAKE_RAW="$TMP/junit.txt"
has   "our line under four JUnit frames is in the log"  "DefaultSmsRoleTest.kt:21"
has   "a gap inside the trace is counted"               "... 3 lines left out"
run "a wrapped failure fails"                           1 FAKE_RAW="$TMP/cause.txt"
has   "the cause is named"                              "Caused by: java.lang.AssertionError"
has   "our line inside the cause is in the log"         "DefaultSmsRoleTest.kt:21"
has   "so is where the cause was thrown"                "Assert.java:89"
run "a failure with no line of ours fails"              1 FAKE_RAW="$TMP/foreign.txt"
has   "its first frames are kept"                       "Handler.java:4)"
lacks "but not all of them"                             "Handler.java:9)"
lacks "a long message is cut"                           "detail line 12"
run "a test that errored fails"                         1 FAKE_RAW="$TMP/error.txt"
run "a crash with no test reported is not a pass"       2 FAKE_RAW="$TMP/crash.txt"
run "a crash after a passing test still fails"          1 FAKE_RAW="$TMP/late-crash.txt"
run "'Unable to find instrumentation target' is not a pass" 2 FAKE_RAW="$TMP/notarget.txt"
run "zero tests reported is not a pass"                 2 FAKE_RAW="$TMP/empty.txt"
run "the last code of a test decides"                   0 FAKE_RAW="$TMP/rerun.txt"
run "an install that fails is a precondition failure"   2 FAKE_RAW="$TMP/pass.txt" FAKE_INSTALL=bad
run "no instrumentation for the app is a precondition failure" 2 FAKE_RAW="$TMP/pass.txt" FAKE_INSTRUMENTATION=no

[ "$fails" -eq 0 ] && echo "all instrumented.sh decisions as expected" || { echo "$fails failed"; exit 1; }
