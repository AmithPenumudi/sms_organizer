#!/usr/bin/env bash
# Tests seeded.sh's verdicts against a fake `adb`: the script is the thing that says "the app is broken" or "the emulator was not what we
# assumed", so it is the thing to test. Run: tools/smoke/test-seeded.sh   (no emulator needed)
set -uo pipefail
HERE="$(cd "$(dirname "$0")" && pwd)"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fails=0

cat > "$TMP/adb" <<'FAKE'
#!/usr/bin/env bash
# Looks up what to answer in files named by FAKE_* variables.
all="$*"
case "$1" in
  uninstall) exit 0 ;;
  install)
    case "${FAKE_INSTALL:-ok}" in
      ok) echo Success; exit 0 ;;
      nostream) case "$all" in *--no-streaming*) echo Success; exit 0 ;; *) echo "NullPointerException freeStorage"; exit 1 ;; esac ;;
      *) echo INSTALL_FAILED; exit 1 ;;
    esac ;;
  exec-out) [ "${FAKE_SHOT:-ok}" = ok ] && printf 'PNGDATA' ; exit 0 ;;
  logcat)
    case "$all" in
      *"-b crash"*) cat "${FAKE_CRASH:-/dev/null}" ;;
      *"-s SEED:I"*) cat "${FAKE_SEEDLOG:-/dev/null}" ;;
      *"-s INBOXOBS:I"*) cat "${FAKE_OBSLOG:-/dev/null}" ;;
      *"-s SCANPROBE:I"*) cat "${FAKE_PROBELOG:-/dev/null}" ;;
    esac; exit 0 ;;
  shell)
    case "$all" in
      *"get-role-holders"*) echo "${FAKE_HOLDER:-app.smsorganizer.debug}" ;;
      *"pm list instrumentation"*) [ "${FAKE_INSTRUMENTATION:-yes}" = yes ] && echo "instrumentation:app.smsorganizer.debug.test/androidx.test.runner.AndroidJUnitRunner (target=app.smsorganizer.debug)" ;;
      *"am instrument"*)
        case "$all" in
          *SeedInboxTest*"phase later"*) cat "${FAKE_LATER_RAW:-$FAKE_SEED_RAW}" ;;
          *SeedInboxTest*) cat "${FAKE_SEED_RAW:-/dev/null}" ;;
          *ScanCatchUpProbeTest*) cat "${FAKE_PROBE_RAW:-$FAKE_OBS_RAW}" ;;
          *ObserveSeededInboxTest*) cat "${FAKE_OBS_RAW:-/dev/null}" ;;
        esac ;;
      *"cat /sdcard/seeded-ui.xml"*) cat "${FAKE_DUMP:-/dev/null}" ;;
      *pidof*) echo "${FAKE_PID-1234}" ;;
      *"dumpsys window"*) echo "mCurrentFocus=Window{x u0 app.smsorganizer.debug/app.smsorganizer.MainActivity}"; [ -n "${FAKE_KEYGUARD:-}" ] && echo "isKeyguardShowing=true" ;;
    esac; exit 0 ;;
esac
FAKE
chmod +x "$TMP/adb"

status() { printf 'INSTRUMENTATION_STATUS: class=%s\nINSTRUMENTATION_STATUS: test=%s\nINSTRUMENTATION_STATUS_CODE: %s\n' "$1" "$2" "$3"; }
{ status A seed 1; status A seed 0; } > "$TMP/ok.txt"
{ status A seed 1; status A seed -2; } > "$TMP/failed.txt"
printf 'INSTRUMENTATION_CODE: -1\n' > "$TMP/zero.txt"
{ status A seed 1; printf 'INSTRUMENTATION_RESULT: shortMsg=Process crashed.\n'; } > "$TMP/crashed.txt"
echo "I/SEED: phase=initial rowsBefore=0 rowsAfter=28 rowsWritten=28 expected=28" > "$TMP/seed-ok.log"
echo "I/SEED: phase=initial rowsBefore=0 rowsAfter=20 rowsWritten=20 expected=28" > "$TMP/seed-short.log"
echo "I/SEED: phase=initial rowsBefore=0 rowsAfter=0 rowsWritten=0 expected=0" > "$TMP/seed-zero.log"
printf 'I/INBOXOBS: t=0s thread=1 name=Demo cat=TRANSACTIONAL unread=1 isRead=false otpCodeInPreview=false previewBlank=false\nI/INBOXOBS: conversations=1 lastRead=1\n' > "$TMP/obs-ok.log"
printf 'I/INBOXOBS: conversations=0 lastRead=0\n' > "$TMP/obs-none.log"
echo 'I/SCANPROBE: t=0s isNeeded=false inbox-scan=[SUCCEEDED/1] inbox-catchup=[ENQUEUED/0] laterBank=NOT_SORTED_YET' > "$TMP/probe-ok.log"
cat > "$TMP/dump.xml" <<'XML'
<hierarchy><node text="Personal" bounds="[0,100][300,200]"/><node text="Transactions" bounds="[300,100][600,200]"/><node text="Promotions" bounds="[600,100][900,200]"/></hierarchy>
XML
printf 'FATAL EXCEPTION: main\nProcess: app.smsorganizer.debug, PID: 99\njava.lang.IllegalStateException: boom\n' > "$TMP/crash-own.txt"
printf 'FATAL EXCEPTION: main\nProcess: com.google.android.gms, PID: 99\njava.lang.IllegalStateException: other\n' > "$TMP/crash-other.txt"

run() { # name expected_exit VAR=value...
  local name="$1" want="$2"; shift 2
  rm -rf "$TMP/out"
  env PATH="$TMP:$PATH" SMOKE_OUT_DIR="$TMP/out" SEEDED_LAUNCH_WAIT=0 SEEDED_WATCH_SECONDS=0 SEEDED_ROLE_ATTEMPTS=2 SEEDED_ROLE_POLL=0 SEEDED_PROBE_SECONDS=0 FAKE_PROBELOG="$TMP/probe-ok.log" \
    FAKE_SEED_RAW="$TMP/ok.txt" FAKE_SEEDLOG="$TMP/seed-ok.log" FAKE_OBS_RAW="$TMP/ok.txt" FAKE_OBSLOG="$TMP/obs-ok.log" FAKE_DUMP="$TMP/dump.xml" \
    "$@" "${SEEDED_SCRIPT:-$HERE/seeded.sh}" /dev/null /dev/null > "$TMP/log" 2>&1
  local got=$?
  if [ "$got" -eq "$want" ]; then echo "ok    $name (exit $got)"; else echo "FAIL  $name: wanted exit $want, got $got"; sed 's/^/        /' "$TMP/log"; fails=$((fails+1)); fi
}

run "a seeded inbox that opens and is observed is exit 0"    0
grep -q "NOT a screen" "$TMP/out/seeded/seeded-report.md" && echo "ok    the report says the observer is not a screen" || { echo "FAIL  the report does not say the observer is not a screen"; fails=$((fails+1)); }
grep -q "texts on screen: Personal" "$TMP/out/seeded/seeded-report.md" && echo "ok    the dump's texts are in the report (readable in a log)" || { echo "FAIL  the dump's texts are not in the report"; fails=$((fails+1)); }
[ -s "$TMP/out/seeded/02-inbox-transactions.png" ] && echo "ok    the Transactions tab was found and captured" || { echo "FAIL  the Transactions tab was not captured"; fails=$((fails+1)); }
run "an install that only works with --no-streaming is exit 0" 0 FAKE_INSTALL=nostream
run "an install that fails is a precondition failure"        2 FAKE_INSTALL=bad
run "no instrumentation for the app is a precondition failure" 2 FAKE_INSTRUMENTATION=no
run "a role that never moves is a precondition failure"      2 FAKE_HOLDER=com.android.messaging
run "a seeder that ran no test is not a pass"                2 FAKE_SEED_RAW="$TMP/zero.txt"
run "a seeder that failed is a precondition failure"         2 FAKE_SEED_RAW="$TMP/failed.txt"
run "a seeder that crashed is a precondition failure"        2 FAKE_SEED_RAW="$TMP/crashed.txt"
run "a seeder that wrote fewer rows than asked is not a pass" 2 FAKE_SEEDLOG="$TMP/seed-short.log"
run "a seeder that wrote nothing is not a pass"              2 FAKE_SEEDLOG="$TMP/seed-zero.log"
run "a seeder that printed no count is not a pass"           2 FAKE_SEEDLOG=/dev/null
run "an empty screenshot is a precondition failure"          2 FAKE_SHOT=empty
run "an observer that ran no test is not a pass"             2 FAKE_OBS_RAW="$TMP/zero.txt"
run "an observer that failed is not a pass"                  2 FAKE_OBS_RAW="$TMP/failed.txt"
run "an observer that saw no conversation is not a pass"     2 FAKE_OBSLOG="$TMP/obs-none.log"
run "a screenshot taken over the keyguard is not a look at the app" 2 FAKE_KEYGUARD=1
echo '<hierarchy><node text="Personal" bounds="[0,100][300,200]"/></hierarchy>' > "$TMP/dump-notabs.xml"
run "a probe that ran no test is not a pass"                 2 FAKE_PROBE_RAW="$TMP/zero.txt"
run "a probe that printed no line observed nothing"         2 FAKE_PROBELOG=/dev/null
run "no category tab to open is not a pass" 2 FAKE_DUMP="$TMP/dump-notabs.xml"
run "a dead app process is exit 1, not 2"                    1 FAKE_PID=
run "a crash buffer that names the app is exit 1"            1 FAKE_CRASH="$TMP/crash-own.txt"
run "a crash of another process is not the app's verdict"    0 FAKE_CRASH="$TMP/crash-other.txt"

[ "$fails" -eq 0 ] && echo "all seeded.sh decisions as expected" || { echo "$fails failed"; exit 1; }
