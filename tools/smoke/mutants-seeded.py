#!/usr/bin/env python3
"""Mutants of tools/smoke/seeded.sh (docs/10 §4.6): each weakens one decision, and tools/smoke/test-seeded.sh must then FAIL.

A test is not credited until its mutant has been applied and seen to fail it. A mutant that does not parse (`bash -n`) is rejected
and reported as REJECTED, never counted as killed or as a survivor. Exit 0 only if every mutant was killed.
Run: python3 -I tools/smoke/mutants-seeded.py

**The identity control.** Before any mutant is judged, an UNMUTATED copy of seeded.sh, in a directory of its own, must pass test-seeded.sh; if it
does not, the runner stops with exit 3 ("harness broken"). Without it, a mutated copy that fails for a reason unrelated to its mutation (a helper
file left behind, a path that moved) reads as "killed". That happened to tools/smoke/mutants-walk.py in step 2.8n and went unnoticed; seeded.sh
has no sibling helper today, so its results were sound, but nothing would have caught the day it gained one.
"""
import os, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = open(os.path.join(HERE, "seeded.sh")).read()

MUTANTS = [
    ("zero tests accepted", '[ "$(field "$v" ran)" -ge 1 ]', '[ "$(field "$v" ran)" -ge 0 ]'),
    ("failed tests ignored", '[ "$(field "$v" failed)" = 0 ] && ', ''),
    ("crashed run ignored", ' && [ "$(field "$v" crashed)" = 0 ]', ''),
    ("rows written vs expected not compared", '[ "${written% *}" = "${written#* }" ] && ', ''),
    ("zero rows written accepted", '[ "${written% *}" -gt 0 ]', '[ "${written% *}" -ge 0 ]'),
    ("empty screenshot accepted", '[ -s "$OUT/$1.png" ] ||', 'true ||'),
    ("observer that saw nothing accepted", '[ "${n:-0}" -ge 1 ]', '[ "${n:-0}" -ge 0 ]'),
    ("dead process not a failure", '[ -n "$pid" ] ||', 'true ||'),
    ("any process crash is the app's", 'grep -qE "$OWN_CRASH" "$OUT/crash.txt"', 'grep -qE "Process:" "$OUT/crash.txt"'),
    ("the app's crash is not matched", 'grep -qE "$OWN_CRASH" "$OUT/crash.txt"', 'grep -qE "NO-SUCH-PROCESS" "$OUT/crash.txt"'),
    ("broken app exits 2, not 1", 'if [ "$failed" -ne 0 ]; then exit 1; fi', 'if [ "$failed" -ne 0 ]; then exit 2; fi'),
    ("role taken on trust", '[ "$(holder)" = "$PKG" ] && return 0', 'return 0'),
    ("no --no-streaming fallback", ' || adb install --no-streaming -r "$1" >> "$OUT/install.txt" 2>&1', ''),
    ("keyguard over the capture accepted", "grep -q 'isKeyguardShowing=true'", "grep -q 'NO-SUCH-LINE'"),
    ("no tab opened accepted", '[ "$opened" -ge 1 ]', '[ "$opened" -ge 0 ]'),
    ("looks for the wrong tab labels", 'for tab in Transactions Promotions; do', 'for tab in Transactional Promotional; do'),
    ("probe that printed nothing accepted", '''grep -q '^t=' "$OUT/probe.log" ||''', 'true ||'),
    ("missing instrumentation accepted", '[ -n "$INST" ] ||', 'true ||'),
    ("failed install accepted", 'precondition "the APKs did not install"', 'true'),
]

def main() -> int:
    survivors = rejected = 0
    with tempfile.TemporaryDirectory() as tmp:
        ctl = os.path.join(tmp, "identity", "seeded.sh")
        os.makedirs(os.path.dirname(ctl))
        open(ctl, "w").write(SRC); os.chmod(ctl, 0o755)
        control = subprocess.run([os.path.join(HERE, "test-seeded.sh")], env={**os.environ, "SEEDED_SCRIPT": ctl}, capture_output=True, text=True)
        if control.returncode != 0:
            print("IDENTITY CONTROL FAILED: an UNMUTATED copy does not pass test-seeded.sh, so no mutant result would mean anything")
            print(control.stdout[-1500:])
            return 3
        print("identity control: an unmutated copy passes every decision", flush=True)
        for name, old, new in MUTANTS:
            if SRC.count(old) != 1:
                print(f"REJECTED  {name}: pattern occurs {SRC.count(old)} times, not once"); rejected += 1; continue
            path = os.path.join(tmp, "seeded.sh")
            open(path, "w").write(SRC.replace(old, new)); os.chmod(path, 0o755)
            if subprocess.run(["bash", "-n", path]).returncode != 0:
                print(f"REJECTED  {name}: does not parse"); rejected += 1; continue
            r = subprocess.run([os.path.join(HERE, "test-seeded.sh")], env={**os.environ, "SEEDED_SCRIPT": path}, capture_output=True, text=True)
            if r.returncode != 0:
                print(f"killed    {name}")
            else:
                print(f"SURVIVED  {name}"); survivors += 1
    print(f"{len(MUTANTS)} mutants: {len(MUTANTS) - survivors - rejected} killed, {survivors} survived, {rejected} rejected")
    return 1 if survivors or rejected else 0

sys.exit(main())
