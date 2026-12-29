#!/usr/bin/env python3
"""Mutants of tools/smoke/instrumented.sh (docs/10 §4.6): each weakens one decision, and tools/smoke/test-instrumented.sh must then FAIL.

A mutant that does not parse (`bash -n`) is rejected, never counted as killed. **The identity control:** an unmutated copy, in a directory
of its own, must pass first, or the runner stops with exit 3. Exit 0 only if every mutant was killed.
Run: python3 -I tools/smoke/mutants-instrumented.py
"""
import os, subprocess, sys, tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
SRC = open(os.path.join(HERE, "instrumented.sh")).read()

MUTANTS = [
    ("the old cut of four lines", "excerpt(stack.group(1))", "stack.group(1).strip().splitlines()[:4]"),
    ("the whole trace", "excerpt(stack.group(1))", "stack.group(1).strip().splitlines()"),
    ("our frames not looked for", "(mine and own <= OWN)", "False"),
    ("only our first frame", "OWN, FOREIGN, TOTAL = 8, 3,", "OWN, FOREIGN, TOTAL = 8, 1,"),
    ("where it was thrown dropped", "frames == 1 or ", ""),
    ("the reason dropped", "if message <= MESSAGE: keep.append(i)", "pass"),
    ("the message unbounded", "if message <= MESSAGE: keep.append(i)", "keep.append(i)"),
    ("causes not counted on their own", 'message, frames, own = 0, 0, 0', 'pass'),
    ("nothing kept without a frame of ours", " or (none_of_ours and frames <= FOREIGN)", ""),
    ("every foreign frame kept", "frames <= FOREIGN", "frames <= 999"),
    ("gaps not said", 'out.append(f"... {i - last - 1} lines left out")', "pass"),
    ("a failed test ignored", '[ "${failed:-0}" -gt 0 ] || ', ""),
    ("zero tests accepted", '[ "${ran:-0}" -eq 0 ]', '[ "${ran:-0}" -lt 0 ]'),
]


def passes(script: str, name: str) -> bool:
    with tempfile.TemporaryDirectory() as d:
        for f, text in (("instrumented.sh", script), ("test-instrumented.sh", open(os.path.join(HERE, "test-instrumented.sh")).read())):
            path = os.path.join(d, f)
            open(path, "w").write(text)
            os.chmod(path, 0o755)
        return subprocess.run([os.path.join(d, "test-instrumented.sh")], capture_output=True).returncode == 0


def main() -> int:
    if not passes(SRC, "identity"):
        print("harness broken: the unmutated script does not pass")
        return 3
    survived = 0
    for name, old, new in MUTANTS:
        if SRC.count(old) != 1:
            print(f"REJECTED  {name}: its text occurs {SRC.count(old)} times"); survived += 1; continue
        mutant = SRC.replace(old, new)
        if subprocess.run(["bash", "-n"], input=mutant.encode(), capture_output=True).returncode:
            print(f"REJECTED  {name}: does not parse"); survived += 1; continue
        killed = not passes(mutant, name)
        print(f"{'killed  ' if killed else 'SURVIVED'}  {name}")
        survived += not killed
    print(f"{len(MUTANTS) - survived}/{len(MUTANTS)} killed")
    return 1 if survived else 0


if __name__ == "__main__":
    sys.exit(main())
