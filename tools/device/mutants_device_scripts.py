#!/usr/bin/env python3
"""Applies each mutant to a COPY of device-report.ps1 and requires test_device_scripts.py to FAIL on it (docs/10 §4 item 6).

A mutant whose target text is not found the expected number of times is REJECTED (exit 2): a mutation that did not apply proves
nothing and is never counted as a survivor or a kill. A survivor is exit 1. Run: python3 -I tools/device/mutants_device_scripts.py
"""

import os
import shutil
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
    ("rows are counted with wc -l, so 'No result found.' is 1", COUNT, "n=$(wc -l < $Q)", 3),
    ("an error line is reported as the count it happens to produce", ERRORS, 'echo "$n"', 2),
    ("a package that only starts with the name is called installed", 'grep -qx "package:$P"', 'grep -q "package:$P"', 1),
    ("the sub-select projects a body", "--projection thread_id:_id:date", "--projection _id:body", 2),
    ("the scratch file is left on the phone", "rm -f $Q", ":", 4),
    ("the MMS table is asked for under the wrong name", "FROM pdu WHERE", "FROM mms WHERE", 1),
    ("the sub-select ids are not substituted", "IN (%IDS%)", "IN (IDS)", 2),
    ("the thread token is never substituted", ".Replace('%THREAD%', \"$zt\")", ".Replace('%THREAD_X%', \"$zt\")", 1),
    ("unread counts are not sorted before uniq -c", "| sort | uniq -c", "| uniq -c", 2),
    ("an empty dumpsys notification is reported as a count of 0", '[ "$total" -eq 0 ]', '[ "$total" -eq 99999 ]', 1),
    ("notifications are counted for every package", "grep -c 'pkg=%PKG%'", "grep -c 'pkg='", 1),
    ("the unread survey asks for read messages", '--where "read=0" > $Q', '--where "read=1" > $Q', 2),
    ("the read mutation is always on", "if (-not $IncludeReadMutation) {\n  Say \"SKIPPED: off by default.", "if ($false) {\n  Say \"SKIPPED: off by default.", 1),
    ("the owner is not asked to type the thread id", 'if ($null -eq $typed -or $typed.Trim() -ne "$t") {', "if ($false) {", 1),
    ("the switch section's prompt guard is removed", "} elseif (-not (Test-CanPrompt)) {\n  Say \"NOT ASKED: this run cannot prompt (non-interactive, or input is redirected), and this section", "} elseif ($false) {\n  Say \"NOT ASKED: this run cannot prompt (non-interactive, or input is redirected), and this section", 1),
    ("the confirmation prompt is a bare Read-Host again", '$typed = Read-Safe "  thread id"', '$typed = Read-Host "  thread id"', 1),
    ("the role change is scripted", "$Adb shell am force-stop $Pkg | Out-Null\n        Start-Sleep -Seconds 2", "$Adb shell cmd role add-role-holder android.app.role.SMS $Pkg | Out-Null\n        Start-Sleep -Seconds 2", 1),
    ("an empty count is defaulted to 0 instead of reported", 'if [ -z "$n" ]; then echo "ERROR: could not read the query output"; return; fi', 'n=${n:-0}', 2),
    ("the report is written in a second catch, not a finally", "} finally {\n  $report -join", "} catch {\n  $report -join", 1),
    ("the screenshot prompt is a bare Read-Host again", '$ready = Read-Safe "  press Enter when the screen is showing it"', '$ready = Read-Host "  press Enter when the screen is showing it"', 1),
    ("the screenshots do not check they can prompt", "} elseif (-not (Test-CanPrompt)) {\n  Say \"\"\n  Say \"== screenshots ==\"", "} elseif ($false) {\n  Say \"\"\n  Say \"== screenshots ==\"", 1),
    ("the change warning reaches the console but not the saved report", 'Note "ABOUT TO CHANGE:', 'Write-Host "ABOUT TO CHANGE:', 1),
    ("a variable is followed by a colon again (the syntax error that stopped the whole script)", "thread id ${t}: the thread is about to be opened", "thread id $t: the thread is about to be opened", 1),
    ("a thread-opening shot is not marked as mutating", "Stay on the list.' $true", "Stay on the list.'", 1),
    ("a list-level shot is marked as mutating", "select the Transactions tab.'", "select the Transactions tab.' $true", 1),
    ("the skip guard of a mutating shot is removed", "if ($mutates -and -not $mutatingShotsOk) {", "if ($false) {", 1),
    ("the group warning is not put in the saved report", "Note $groupWarning", "$null = $groupWarning", 1),
    ("the owner's agreement to the group is assumed", "$mutatingShotsOk = ($null -ne $go -and $go.Trim().ToLower() -eq 'yes')", "$mutatingShotsOk = $true", 1),
    ("the interpreter's version is not recorded", "$($PSVersionTable.PSVersion) $($PSVersionTable.PSEdition)", "(unrecorded)", 1),
    ("a screenshot is reported written without looking", "if ($pulled -eq 0 -and $size -gt 0) {", "if ($true) {", 1),
    ("a zero-byte screenshot counts as written", "-and $size -gt 0) {", "-and $size -ge 0) {", 1),
    ("adb pull's exit code is ignored", "$pulled -eq 0 -and ", "", 1),
    ("an earlier run's screenshot is left in place", "Remove-Item -LiteralPath $file -Force -ErrorAction SilentlyContinue", "$null = $file", 1),
    ("a refused id list is an empty list again (step 2.24)", "if [ -n \"$bad\" ]; then echo \"ERROR: $bad\"; else grep '^Row:' $Q; fi", "grep '^Row:' $Q", 1),
    ("the preview cost prints zeros for a refused id list", "if ($idRefusals) {\n  # Not zeros", "if ($false) {\n  # Not zeros", 1),
    ("a refused zero-message id read is reported as none listed", "elseif (Refusal 'zero_message_thread_ids') {", "elseif ($false) {", 1),
    ("the sub-select reads a refused id list as no thread ids", "if ($idRefusals) {\n  Say \"NOT ASKED: the thread ids it needs", "if ($false) {\n  Say \"NOT ASKED: the thread ids it needs", 1),
    ("the canonical probe prints rows with digits (real numbers)", " | grep -v '[0-9]'", "", 1),
    ("the canonical probe prints every row, not only the placeholder", "| grep -i 'UNKNOWN_SENDER' ", "", 1),
    ("the canonical probe matches case-sensitively", "grep -i 'UNKNOWN_SENDER'", "grep 'UNKNOWN_SENDER'", 1),
    ("the canonical probe prints the raw string, not its bytes", "printf '%s' \"$v\" | od -An -v -tx1 | tr -d ' \\n'", "printf '%s' \"$v\"", 1),
    ("the canonical probe prints the scratch file", "rm -f $Q\necho \"## end_ca\"", "cat $Q\nrm -f $Q\necho \"## end_ca\"", 1),
    ("a refused canonical read is reported as 0 rows searched", "elif [ \"$n\" -eq 0 ] && [ -n \"$bad\" ]; then echo \"ERROR: $bad\"\nelse echo \"$n\"; fi\necho \"## ca_matches\"", "else echo \"$n\"; fi\necho \"## ca_matches\"", 1),
    ("the canonical probe skips the count of rows searched", "n=$(grep -c '^Row:' $Q 2>/dev/null)\nbad=", "n=0\nbad=", 1),
    ("the draft threads are read as sent messages (step 2.40)", 'ids content://sms thread_id "type=3"', 'ids content://sms thread_id "type=2"', 1),
    ("the MMS draft threads are read from the wrong box", 'ids content://mms thread_id "msg_box=3"', 'ids content://mms thread_id "msg_box=2"', 1),
    ("the zero-thread probe does not count its drafts", 'ask content://sms "type=3"', 'ask content://sms', 1),
    ("a draft-only thread is still a candidate for empty", "{ -not $draftSets.Contains($_) }", "{ $true }", 1),
    ("a refused draft read still picks a thread as empty", "} elseif ($draftRefusal) {\n  Say \"UNANSWERABLE: which zero-message threads", "} elseif ($false) {\n  Say \"UNANSWERABLE: which zero-message threads", 1),
    ("a refused draft read prints a draft-only count", "} elseif ($draftRefusal -or (Refusal 'zero_message_thread_ids')) {", "} elseif ($false) {", 1),
    ("a thread of only drafts is reported as the reader missing messages", "elseif ([int] $zsms -eq [int] $zsmsD", "elseif ($false", 1),
    ("a zero reads as the thread really being empty", "both 0 - no row this shell can see (drafts included only if the shell can read them: not established)", "both 0 - the thread really holds no messages", 1),
    ("a closing brace is lost from the push helper", "  return ,$out\n}", "  return ,$out\n", 1),
]

# These are only caught by running PowerShell. Without pwsh they are reported NOT RUN, never as killed or survived.
NEEDS_PWSH = {"a screenshot is reported written without looking", "a zero-byte screenshot counts as written",
              "adb pull's exit code is ignored", "an earlier run's screenshot is left in place"}
NOT_RUN = 0
if shutil.which(os.environ.get("PWSH") or "pwsh") is None:
    # CI has pwsh, so a run without it is not the run CI does: it fails, unless the runner says it knows (step 2.30, ADR-0056).
    if os.environ.get("ALLOW_NO_PWSH") != "1":
        sys.exit("no pwsh on this machine, so mutants that need it cannot run, and CI runs them. Install PowerShell, or set "
                 "ALLOW_NO_PWSH=1 to run the rest and be told NOT A FULL RUN")
    NOT_RUN = sum(1 for mutant in MUTANTS if mutant[0] in NEEDS_PWSH)
    for name, *_ in MUTANTS:
        if name in NEEDS_PWSH:
            print(f"NOT RUN   {name} (no pwsh)")
    MUTANTS = [mutant for mutant in MUTANTS if mutant[0] not in NEEDS_PWSH]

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
if NOT_RUN:
    print(f"NOT A FULL RUN: {NOT_RUN} mutants were NOT RUN (no pwsh, ALLOW_NO_PWSH=1)")
sys.exit(2 if rejected else 1 if survivors else 0)
