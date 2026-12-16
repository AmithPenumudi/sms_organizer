#!/usr/bin/env python3
"""Applies each mutant to a COPY of first_paint_report.py and requires test_first_paint_report.py to FAIL (docs/10 §4 item 6).

A mutant whose target text is not found exactly once is REJECTED (exit 2): a mutation that did not apply proves nothing and is
never counted as a survivor or a kill. A mutant the tests do not fail on is a SURVIVOR (exit 1). Run: python3 -I <this file>
"""

import shutil
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
MUTANTS = [
    ("P1 can never go red", "if got > c.blank:", "if got > c.blank * 10_000:"),
    ("a cell with a short log counts as measured", "and self.declared_queries == len(self.queries)", ""),
    ("an unmeasured cell is skipped by the checks and not voided", "bad = [c for c in cells if not c.measured]", "bad = []"),
    ("void exits 0", "        return \"\\n\".join(lines) + \"\\n\", 2\n", "        return \"\\n\".join(lines) + \"\\n\", 0\n"),
    ("--gate never fails", "code = 1 if (gate and red) else 0", "code = 0"),
    ("the control check is removed", "if c.blank == 0 and c.count(", "if False and c.count("),
    ("a duration is printed raw", 'return f"x{after / before:.2f}"', 'return f"{after}ms"'),
    ("P2 bound is unlimited", "if c.non_contact_queries > bound:", "if c.non_contact_queries > bound * 1000:"),
    ("P3 bound is unlimited", "if c.count(\"contact_lookup\") > numeric:", "if c.count(\"contact_lookup\") > numeric * 1000:"),
    ("growth ignores the messages axis", "    if len(ms) >= 2 and ns:\n", "    if False and ns:\n"),
    ("the threadtime log format is not read", '(?:\\(\\s*\\d+\\))?:', '\\(\\s*\\d+\\):'),
    ("mms-sms is read as mms", 'return self.uri.split("/")[0]', 'return self.uri[:3]'),
    ("a fresh-process cell stands in for its seeded twin", "and c.measured and not c.cold:", "and c.measured:"),
    ("the stage comparison divides the wrong way", "{ratio(c.ms.get('end_to_end_first_emission', 0), c.ms.get('repository_first_emission', 0))}", "{ratio(c.ms.get('repository_first_emission', 0), c.ms.get('end_to_end_first_emission', 0))}"),
]

source = (HERE / "first_paint_report.py").read_text()
survivors, rejected = [], []
for name, old, new in MUTANTS:
    if source.count(old) != 1:
        rejected.append(name)
        print(f"REJECTED  {name}: target found {source.count(old)} times, not once")
        continue
    with tempfile.TemporaryDirectory() as d:
        shutil.copy(HERE / "test_first_paint_report.py", d)
        (Path(d) / "first_paint_report.py").write_text(source.replace(old, new))
        # Compile first: a mutant that does not compile is rejected and replaced, never recorded as a survivor.
        if subprocess.run([sys.executable, "-I", "-m", "py_compile", str(Path(d) / "first_paint_report.py")]).returncode:
            rejected.append(name)
            print(f"REJECTED  {name}: does not compile")
            continue
        run = subprocess.run([sys.executable, "-I", str(Path(d) / "test_first_paint_report.py")], capture_output=True, text=True)
    if run.returncode == 0:
        survivors.append(name)
        print(f"SURVIVED  {name}")
    else:
        failed = [ln for ln in run.stderr.splitlines() if ln.startswith(("FAIL:", "ERROR:"))]
        print(f"KILLED    {name}   <- {failed[0] if failed else 'a test failed'}")
print(f"{len(MUTANTS)} mutants: {len(MUTANTS) - len(survivors) - len(rejected)} killed, {len(survivors)} survived, {len(rejected)} rejected")
sys.exit(2 if rejected else 1 if survivors else 0)
