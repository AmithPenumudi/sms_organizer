#!/usr/bin/env python3
"""Applies each mutant to a COPY of tools/check-powershell-parse.sh and requires tools/test-check-powershell-parse.sh to FAIL on it
(docs/10 section 4 item 6). A mutant whose target is not found exactly once is REJECTED (exit 2), never counted as a survivor
or a kill; a survivor is exit 1. Run: python3 -I tools/mutants_check_powershell_parse.py
"""

import os
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = (HERE / "check-powershell-parse.sh").read_text()

MUTANTS = [
    ("a parser that reported on fewer files than it was given still passes", 'if [ "$reported" -ne "${#files[@]}" ]; then', "if false; then"),
    ("a failed file is not an exit 1", 'if [ "$failed" -gt 0 ]; then', "if false; then"),
    ("no .ps1 files is a pass", 'if [ "${#files[@]}" -eq 0 ]; then', "if false; then"),
    ("a missing pwsh is not caught up front", 'if ! command -v "$PWSH" > /dev/null 2>&1; then', "if false; then"),
    ("a non-zero pwsh exit is ignored once every file read OK", 'if [ "$rc" -ne 0 ]; then', "if false; then"),
    ("an OK line is not counted", "grep -c '^PARSE OK '", "grep -c '^PARSE NEVER '"),
    ("a failure line is not counted", "grep -c '^PARSE FAILED '", "grep -c '^PARSE NEVER '"),
]

survivors, rejected = [], []
for name, old, new in MUTANTS:
    found = SOURCE.count(old)
    if found != 1:
        rejected.append(name)
        print(f"REJECTED  {name}: target found {found} times, expected once")
        continue
    with tempfile.TemporaryDirectory() as d:
        mutated = Path(d) / "check-powershell-parse.sh"
        mutated.write_text(SOURCE.replace(old, new))
        mutated.chmod(0o755)
        # The driver path is resolved beside the script, so give the copy its neighbour.
        (Path(d) / "check-powershell-parse.ps1").write_text("")
        syntax = subprocess.run(["bash", "-n", str(mutated)], capture_output=True, text=True)
        if syntax.returncode:
            rejected.append(name)
            print(f"REJECTED  {name}: does not parse as bash")
            continue
        env = dict(os.environ, CHECK_SCRIPT=str(mutated))
        run = subprocess.run([str(HERE / "test-check-powershell-parse.sh")], capture_output=True, text=True, env=env)
    if run.returncode == 0:
        survivors.append(name)
        print(f"SURVIVED  {name}")
    else:
        failed = [ln.strip() for ln in run.stdout.splitlines() if ln.startswith("FAIL")]
        print(f"KILLED    {name}   <- {failed[0] if failed else 'a decision was wrong'}")
print(f"{len(MUTANTS)} mutants: {len(MUTANTS) - len(survivors) - len(rejected)} killed, {len(survivors)} survived, {len(rejected)} rejected")
sys.exit(2 if rejected else 1 if survivors else 0)
