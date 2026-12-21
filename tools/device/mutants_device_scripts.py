#!/usr/bin/env python3
"""Applies each mutant to a COPY of device-report.ps1 and requires test_device_scripts.py to FAIL on it (docs/10 §4 item 6).

A mutant whose target text is not found the expected number of times is REJECTED (exit 2): a mutation that did not apply proves
nothing and is never counted as a survivor or a kill. A survivor is exit 1. Run: python3 -I tools/device/mutants_device_scripts.py
"""

import os
import subprocess
import sys
import tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
SOURCE = (HERE / "device-report.ps1").read_text()

COUNT = "n=$(grep -c '^Row:' $Q 2>/dev/null)"
ERRORS = 'if [ "$n" -eq 0 ] && [ -n "$bad" ]; then echo "ERROR: $bad"; else echo "$n"; fi'

# (name, old, new, how many times old must occur)
MUTANTS = [
    ("rows are counted with wc -l, so 'No result found.' is 1", COUNT, "n=$(wc -l < $Q)", 2),
    ("an error line is reported as the count it happens to produce", ERRORS, 'echo "$n"', 2),
    ("a package that only starts with the name is called installed", 'grep -qx "package:$P"', 'grep -q "package:$P"', 1),
    ("the sub-select projects a body", "--projection thread_id:_id:date", "--projection _id:body", 2),
    ("the scratch file is left on the phone", "rm -f $Q", ":", 3),
    ("the MMS table is asked for under the wrong name", "FROM pdu WHERE", "FROM mms WHERE", 1),
    ("the sub-select ids are not substituted", "IN (%IDS%)", "IN (IDS)", 2),
    ("the thread token is never substituted", ".Replace('%THREAD%', \"$zt\")", ".Replace('%THREAD_X%', \"$zt\")", 1),
    ("unread counts are not sorted before uniq -c", "| sort | uniq -c", "| uniq -c", 2),
    ("an empty dumpsys notification is reported as a count of 0", '[ "$total" -eq 0 ]', '[ "$total" -eq 99999 ]', 1),
    ("notifications are counted for every package", "grep -c 'pkg=%PKG%'", "grep -c 'pkg='", 1),
    ("the unread survey asks for read messages", '--where "read=0" > $Q', '--where "read=1" > $Q', 2),
    ("the read mutation is always on", "if (-not $IncludeReadMutation) {", "if ($false) {", 1),
    ("the owner is not asked to type the thread id", 'if ($null -eq $typed -or $typed.Trim() -ne "$t") {', "if ($false) {", 1),
    ("the prompt guard is removed", "} elseif (-not (Test-CanPrompt)) {", "} elseif ($false) {", 1),
    ("the confirmation prompt is a bare Read-Host again", '$typed = Read-Safe "  thread id"', '$typed = Read-Host "  thread id"', 1),
    ("the role change is scripted", "$Adb shell am force-stop $Pkg | Out-Null\n        Start-Sleep -Seconds 2", "$Adb shell cmd role add-role-holder android.app.role.SMS $Pkg | Out-Null\n        Start-Sleep -Seconds 2", 1),
    ("an empty count is defaulted to 0 instead of reported", 'if [ -z "$n" ]; then echo "ERROR: could not read the query output"; return; fi', 'n=${n:-0}', 2),
    ("a closing brace is lost from the push helper", "  return ,$out\n}", "  return ,$out\n", 1),
]

survivors, rejected = [], []
for name, old, new, expected in MUTANTS:
    found = SOURCE.count(old)
    if found != expected:
        rejected.append(name)
        print(f"REJECTED  {name}: target found {found} times, expected {expected}")
        continue
    with tempfile.TemporaryDirectory() as d:
        mutated = Path(d) / "device-report.ps1"
        mutated.write_text(SOURCE.replace(old, new))
        env = dict(os.environ, DEVICE_REPORT_PS1=str(mutated))
        run = subprocess.run([sys.executable, "-I", str(HERE / "test_device_scripts.py")], capture_output=True, text=True, env=env)
    if run.returncode == 0:
        survivors.append(name)
        print(f"SURVIVED  {name}")
    else:
        failed = [ln for ln in run.stderr.splitlines() if ln.startswith(("FAIL:", "ERROR:"))]
        print(f"KILLED    {name}   <- {failed[0] if failed else 'a test failed'}")
print(f"{len(MUTANTS)} mutants: {len(MUTANTS) - len(survivors) - len(rejected)} killed, {len(survivors)} survived, {len(rejected)} rejected")
sys.exit(2 if rejected else 1 if survivors else 0)
