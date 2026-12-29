#!/usr/bin/env bash
# Runs the app's instrumented tests on a clean emulator and gives a verdict from what each test REPORTED, never from an exit code.
#
# Why this exists (docs/07 §3.5, §5): no job ran instrumented tests, so TC-ROLE-02/03 stayed "pass" in the catalog for several
# steps after a routing change made them impossible to pass. And a run can look green while nothing ran: `connectedAndroidTest`
# printed BUILD SUCCESSFUL with `test-result-exit-code.txt` 0 on a run whose XML said "Unable to find instrumentation target
# package", because the app cannot be uninstalled while it holds the SMS role and the reinstall left no target behind.
#
# Exit codes, so that "a test failed" and "nothing ran" are different answers:
#   0  at least one test ran, each reported OK, and none failed or errored
#   1  a test failed or the run crashed
#   2  a precondition failed, or ZERO tests were reported: that is not a pass, whatever else the run printed
set -uo pipefail

APK="${1:?usage: instrumented.sh app-debug.apk app-debug-androidTest.apk}"
TEST_APK="${2:?usage: instrumented.sh app-debug.apk app-debug-androidTest.apk}"
PKG="${SMOKE_PACKAGE:-app.smsorganizer.debug}"
OUT_DIR="${SMOKE_OUT_DIR:-build/smoke}"
mkdir -p "$OUT_DIR"
say() { printf '[instrumented] %s\n' "$*"; }

# The role blocks an uninstall (DELETE_FAILED_INTERNAL_ERROR), so it is taken off first; with no role there is nothing to keep.
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true
adb uninstall "$PKG.test" > /dev/null 2>&1 || true
adb uninstall "$PKG" > /dev/null 2>&1 || true
if ! { adb install -r "$APK" && adb install -r "$TEST_APK"; } > "$OUT_DIR/instrumented-install.txt" 2>&1; then
  say "PRECONDITION FAILED: the APKs did not install"; cat "$OUT_DIR/instrumented-install.txt"; exit 2
fi

inst="$(adb shell pm list instrumentation | tr -d '\r' | sed -n "s/^instrumentation:\(.*\) (target=$PKG)\$/\1/p" | head -1)"
if [ -z "$inst" ]; then say "PRECONDITION FAILED: no instrumentation targets $PKG"; exit 2; fi

# Raw output (-r): one STATUS block per test with the class, the test, and a code. Three packages are left out, and for different
# reasons: `spike` is a report-only probe and not a test; `perf` is driven by tools/perf/first-paint.sh, which passes it arguments
# and takes the role for it, so run here with neither it would fail a precondition that is not a defect; `seed` is a fixture driven by
# tools/smoke/seeded.sh, which holds the role for it, and fails the same precondition without it. Everything else under the
# app's package runs.
adb shell am instrument -w -r -e package app.smsorganizer -e notPackage app.smsorganizer.spike,app.smsorganizer.perf,app.smsorganizer.seed "$inst" \
  | tr -d '\r' > "$OUT_DIR/instrumented-raw.txt" 2>&1 || true
adb shell cmd role remove-role-holder android.app.role.SMS "$PKG" > /dev/null 2>&1 || true

# A test's outcome is the LAST code its block printed: 1 started, 0 ok, -1 error, -2 failure, -3 ignored, -4 assumption failed.
python3 -I - "$OUT_DIR/instrumented-raw.txt" > "$OUT_DIR/instrumented-verdict.txt" <<'PY'
import re, sys
text = open(sys.argv[1], errors="replace").read()
blocks = re.split(r"(?=^INSTRUMENTATION_STATUS: class=)", text, flags=re.M)
results = {}
for b in blocks:
    cls = re.search(r"^INSTRUMENTATION_STATUS: class=(.*)$", b, re.M)
    test = re.search(r"^INSTRUMENTATION_STATUS: test=(.*)$", b, re.M)
    code = re.search(r"^INSTRUMENTATION_STATUS_CODE: (-?\d+)", b, re.M)
    if cls and test and code:
        results[f"{cls.group(1)}#{test.group(1)}"] = int(code.group(1))
ok = sorted(k for k, v in results.items() if v == 0)
bad = sorted(k for k, v in results.items() if v in (-1, -2))
other = sorted(k for k, v in results.items() if v not in (0, -1, -2))
crashed = bool(re.search(r"Process crashed|INSTRUMENTATION_RESULT: shortMsg=", text))
print(f"ran={len(results)} ok={len(ok)} failed={len(bad)} other={len(other)} crashed={int(crashed)}")
for k in ok: print("OK   ", k)
# What to show of a stack trace (ADR-0057). Each section of it (the failure, then each cause) keeps its message, the frame that threw,
# and the first OWN frames that name our code, however deep they are: a flat cut of the first lines lost exactly those.
MESSAGE, OWN, FOREIGN, TOTAL = 8, 3, 4, 40
def excerpt(trace):
    lines = trace.strip().splitlines()
    frame = re.compile(r"\s*(at |\.\.\. \d+ more)")
    ours = re.compile(r"\s*at app\.smsorganizer\.")
    none_of_ours = not any(ours.match(l) for l in lines)
    keep, message, frames, own = [], 0, 0, 0
    for i, line in enumerate(lines):
        if line.startswith(("Caused by:", "Suppressed:")): message, frames, own = 0, 0, 0
        if not frame.match(line):
            message += 1
            if message <= MESSAGE: keep.append(i)
            continue
        frames += 1
        mine = bool(ours.match(line))
        own += mine
        if frames == 1 or (mine and own <= OWN) or (none_of_ours and frames <= FOREIGN): keep.append(i)
    out, last = [], -1
    for i in keep:
        if i > last + 1: out.append(f"... {i - last - 1} lines left out")
        out.append(lines[i]); last = i
    if last < len(lines) - 1: out.append(f"... {len(lines) - 1 - last} lines left out")
    # A long chain of causes is cut in the middle: the failure is at the top and the root cause at the bottom.
    if len(out) > TOTAL: out = out[:TOTAL // 2] + [f"... {len(out) - TOTAL} lines left out"] + out[-(TOTAL // 2):]
    return out
traces = {}
for b in blocks:
    cls = re.search(r"^INSTRUMENTATION_STATUS: class=(.*)$", b, re.M)
    test = re.search(r"^INSTRUMENTATION_STATUS: test=(.*)$", b, re.M)
    stack = re.search(r"^INSTRUMENTATION_STATUS: stack=(.*?)(?=^INSTRUMENTATION_STATUS)", b, re.M | re.S)
    if cls and test and stack:
        traces[f"{cls.group(1)}#{test.group(1)}"] = excerpt(stack.group(1))
for k in bad:
    print("FAIL ", k)
    # WHY it failed, so that a red run says so in its own log (a flaky test and a broken one look the same without it).
    for line in traces.get(k, []): print("       |", line[:240])
for k in other: print("OTHER", k, results[k])
PY
cat "$OUT_DIR/instrumented-verdict.txt"

ran="$(sed -n 's/^ran=\([0-9]*\).*/\1/p' "$OUT_DIR/instrumented-verdict.txt")"
failed="$(sed -n 's/.* failed=\([0-9]*\).*/\1/p' "$OUT_DIR/instrumented-verdict.txt")"
crashed="$(sed -n 's/.* crashed=\([0-9]*\).*/\1/p' "$OUT_DIR/instrumented-verdict.txt")"
if [ "${ran:-0}" -eq 0 ]; then
  say "NOT A PASS: zero tests were reported. A run in which nothing executed proves nothing (see the header)."; exit 2
fi
if [ "${failed:-0}" -gt 0 ] || [ "${crashed:-0}" -gt 0 ]; then
  say "FAIL: $failed test(s) failed or the run crashed"; exit 1
fi
say "PASS: $ran test(s) ran and each reported OK"
