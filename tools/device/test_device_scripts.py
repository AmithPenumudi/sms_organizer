#!/usr/bin/env python3
"""Runs the device-side shell scripts embedded in device-report.ps1 against FAKE `content`, `pm` and `dumpsys` commands.

WHAT THIS DOES AND DOES NOT COVER. This file does not parse or run the PowerShell: no PowerShell interpreter is available to it.
(The coordinating session separately parsed the script with pwsh 7.4.22 and ran it against a fake adb; that is its observation,
not something this file reproduces.) The shell inside each `$Probe...` here-string can be, and is: it is
extracted, checked with `sh -n`, and run here against fakes of the three phone commands it calls. That covers the quoting and
the counting, which is where the earlier one-liners died. It does NOT cover the real `content` command's output format
beyond the `Row: N col=value` lines and "No result found." the fakes imitate, the real `dumpsys package` layout, or any of the
PowerShell. Every fixture is synthetic. Run: python3 -I tools/device/test_device_scripts.py
"""

import os
import shutil
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

HERE = Path(__file__).resolve().parent
PS1 = Path(os.environ.get("DEVICE_REPORT_PS1", HERE / "device-report.ps1"))

CONTENT_FAKE = r"""#!/usr/bin/env bash
echo "$*" >> "$FAKE_LOG"
uri=""; where=""
while [ $# -gt 0 ]; do
  case "$1" in --uri) uri="$2"; shift 2;; --where) where="$2"; shift 2;; *) shift;; esac
done
if [ "$FAKE_SCENARIO" = errors ]; then echo "Error while accessing provider: simulated refusal"; exit 1; fi
rows() { i=0; for v in "$@"; do echo "Row: $i $v"; i=$((i+1)); done; }
none() { echo "No result found."; }
case "$uri|$where" in
  'content://mms-sms/conversations?simple=true|') rows _id=1 _id=2 _id=3 _id=4 _id=5;;
  content://mms-sms/conversations*snippet*) rows _id=2 _id=4;;
  content://mms-sms/conversations*message_count*) rows _id=5;;
  'content://sms/inbox|read=0') if [ "$FAKE_SCENARIO" = unread ]; then rows thread_id=4 thread_id=9 thread_id=4 thread_id=4; else none; fi;;
  'content://mms/inbox|read=0') if [ "$FAKE_SCENARIO" = unread ]; then rows thread_id=9 thread_id=9; else none; fi;;
  'content://sms|') rows thread_id=1 thread_id=1 thread_id=2;;
  'content://mms|') rows thread_id=2 thread_id=3;;
  'content://sms|thread_id=5') case "$FAKE_SCENARIO" in nonzero) rows _id=9 _id=10;; draftonly) rows _id=9;; *) none;; esac;;
  'content://mms|thread_id=5') none;;
  'content://sms|thread_id=5 AND type=3') if [ "$FAKE_SCENARIO" = draftonly ]; then rows _id=9; else none; fi;;
  'content://mms|thread_id=5 AND msg_box=3') none;;
  'content://sms|type=3') if [ "$FAKE_SCENARIO" = draftonly ]; then rows thread_id=5; else none; fi;;
  'content://mms|msg_box=3') none;;
  'content://mms-sms/canonical-addresses|')
    # Synthetic. The placeholder is written three ways, and none of them is printed by eye: the point of the probe is that
    # an ASCII quote and U+02BC are different bytes.
    echo "Row: 0 address=+919876500000"
    echo "Row: 1 address=AX-HDFCBK-T"
    if [ "$FAKE_SCENARIO" = placeholder ]; then
      printf "Row: 2 address=\047UNKNOWN_SENDER!\047\n"
      printf "Row: 3 address=\312\274UNKNOWN_SENDER!\312\274\n"
      printf "Row: 4 address=unknown_sender\n"
      echo "Row: 5 address=UNKNOWN_SENDER9"
      echo "Row: 6 address=+919876500001UNKNOWN_SENDER"
    fi;;
  content://sms*SELECT*) rows thread_id=1 thread_id=2;;
  content://mms*SELECT*) rows thread_id=2;;
  *) echo "fake content: unexpected query: $uri | $where" >&2; exit 2;;
esac
"""

CMD_FAKE = r"""#!/usr/bin/env bash
if [ "$1 $2" = "role get-role-holders" ]; then echo "app.smsorganizer.debug"; fi
"""

PM_FAKE = r"""#!/usr/bin/env bash
if [ "$FAKE_SCENARIO" = notinstalled ]; then
  printf 'package:com.example.one\npackage:app.smsorganizer.debug.test\n'
else
  printf 'package:com.example.one\npackage:app.smsorganizer.debug\npackage:app.smsorganizer.debug.test\n'
fi
"""

DUMPSYS_FAKE = r"""#!/usr/bin/env bash
if [ "$1" = notification ]; then
  if [ "$FAKE_SCENARIO" = nonotif ]; then echo "Notification Manager state:"; exit 0; fi
  cat <<'EOF'
  NotificationRecord(0x1: pkg=app.smsorganizer.debug user=UserHandle{0} id=1 tag=null)
  NotificationRecord(0x2: pkg=app.smsorganizer.debug user=UserHandle{0} id=2 tag=null)
  NotificationRecord(0x3: pkg=com.example.one user=UserHandle{0} id=3 tag=null)
EOF
  exit 0
fi
if [ "$FAKE_SCENARIO" = notinstalled ]; then exit 0; fi
cat <<'EOF'
Packages:
  Package [app.smsorganizer.debug] (abc123):
    versionCode=1 minSdk=26 targetSdk=36
    versionName=0.1.0
    firstInstallTime=2026-12-01 10:00:00
    lastUpdateTime=2026-12-17 09:30:00
    signatures=PackageSignatures{1a2b3c4 version:3, signatures:[5f1d9e8a], past signatures:[]}
EOF
"""


def probes() -> dict[str, str]:
    text = PS1.read_text()
    found = dict(re.findall(r"^\$(Probe\w+) = @'\n(.*?)\n'@", text, re.S | re.M))
    return found


def sections(output: str) -> dict[str, list[str]]:
    result: dict[str, list[str]] = {}
    current = None
    for line in output.splitlines():
        m = re.match(r"^## (\w+)$", line)
        if m:
            current = m.group(1)
            result[current] = []
        elif current:
            result[current].append(line)
    return result


# `PWSH` names the executable (as in tools/check-powershell-parse.sh). A run without it FAILS, because CI has it and a run that
# skipped what CI runs is not the same green (step 2.30, ADR-0056). Only ALLOW_NO_PWSH=1 turns the absence into skips, and the
# run then ends with a `NOT A FULL RUN` line that tools/gate.sh counts.
PWSH = shutil.which(os.environ.get("PWSH") or "pwsh")
ALLOW_NO_PWSH = os.environ.get("ALLOW_NO_PWSH") == "1"

# $1 is the adb verb; for `pull`, $3 is the destination on the computer.
ADB_FAKE = """#!/bin/sh
[ "$1" = pull ] || exit 0
case "$FAKE_SHOT" in
  ok) printf PNG > "$3" ;;
  missing) echo "adb: error: failed to stat remote object" >&2; exit 1 ;;
  empty) : > "$3" ;;
  partial) printf P > "$3"; echo "adb: error: connection reset" >&2; exit 1 ;;
esac
"""


class PwshPresentTest(unittest.TestCase):
    def test_pwsh_is_present_unless_the_run_says_it_is_partial(self):
        if PWSH is None and not ALLOW_NO_PWSH:
            self.fail("no pwsh on this machine: the Shot tests would not run, and CI runs them. Install PowerShell, or set "
                      "ALLOW_NO_PWSH=1 to run the rest and be told NOT A FULL RUN")


    def test_every_host_tool_the_device_scripts_use_is_present(self):
        # Enumerated from the scripts themselves, not from memory of which ones matter: a missing `rm` made three tests fail on
        # a file-still-exists assertion that said nothing about why (step 2.30). A missing tool FAILS here, by name.
        candidates = ("sh", "rm", "grep", "sed", "sort", "uniq", "od", "tr", "head", "wc", "cat", "printf", "mktemp")
        used = {tool for body in probes().values() for tool in candidates if re.search(rf"(^|[\s|;(`$]){tool}(\s|$)", body, re.M)}
        missing = sorted(tool for tool in used | {"sh"} if shutil.which(tool) is None)
        self.assertEqual(missing, [], f"the device-script tests need {missing} on PATH, and it is not there")


@unittest.skipIf(PWSH is None, "no pwsh: Shot is NOT executed here (ALLOW_NO_PWSH=1)")
class ShotRunsTest(unittest.TestCase):
    """Runs the script's own `Shot` function under real PowerShell against a fake adb."""

    def shot(self, mode: str, stale: bool = False) -> str:
        with tempfile.TemporaryDirectory() as d:
            tmp = Path(d)
            adb = tmp / "adb"
            adb.write_text(ADB_FAKE)
            adb.chmod(0o755)
            if stale:
                (tmp / "shot-x.png").write_text("from an earlier run")
            function = re.search(r"^function Shot\(.*?^}$", PS1.read_text(), re.M | re.S).group(0)
            driver = tmp / "driver.ps1"
            driver.write_text("\n".join([
                "$ErrorActionPreference = 'Stop'",
                "$mutatingShotsOk = $true; $IncludeReadMutation = $true",
                f"$Adb = '{adb}'; $shotDir = '{tmp}'",
                "function Say([string] $line) { Write-Output \"SAY $line\" }",
                "function Read-Safe([string] $prompt) { return '' }",
                function,
                "Shot 'x' 'instruction'",
            ]) + "\n")
            run = subprocess.run([PWSH, "-NoProfile", "-NonInteractive", "-File", str(driver)], capture_output=True, text=True,
                                 env=dict(os.environ, FAKE_SHOT=mode, POWERSHELL_TELEMETRY_OPTOUT="1"))
            self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
            said = [ln for ln in run.stdout.splitlines() if ln.startswith("SAY ")]
            self.assertEqual(len(said), 1, run.stdout + run.stderr)
            return said[0]

    def test_a_pulled_file_is_reported_written_with_its_size(self):
        self.assertEqual(self.shot("ok"), "SAY shot-x.png written (3 bytes)")

    def test_a_pull_that_creates_nothing_is_not_written_even_with_an_earlier_file_there(self):
        for stale in (False, True):
            line = self.shot("missing", stale)
            self.assertIn("shot-x NOT WRITTEN: adb pull produced no file", line)
            self.assertIn("failed to stat remote object", line)

    def test_a_zero_byte_file_is_not_written(self):
        self.assertIn("shot-x NOT WRITTEN: the file is empty (0 bytes)", self.shot("empty"))

    def test_a_failed_pull_that_left_a_partial_file_is_not_written(self):
        self.assertIn("shot-x NOT WRITTEN: adb pull exited 1", self.shot("partial"))


class DeviceScriptsTest(unittest.TestCase):
    def setUp(self):
        self.tmp = Path(tempfile.mkdtemp())
        bindir = self.tmp / "bin"
        bindir.mkdir()
        for name, body in (("content", CONTENT_FAKE), ("pm", PM_FAKE), ("dumpsys", DUMPSYS_FAKE), ("cmd", CMD_FAKE)):
            (bindir / name).write_text(body)
            (bindir / name).chmod(0o755)
        self.bindir = bindir
        self.log = self.tmp / "invocations.log"
        self.log.write_text("")

    def assert_scratch_gone(self, name: str) -> None:
        """A scratch file still on disk after a probe that exited 0 is a silent zero in this harness: say what the machine did."""
        path = self.tmp / name
        if not path.exists():
            return
        def where(tool):
            found = shutil.which(tool)
            return f"{tool} -> {found} -> {os.path.realpath(found) if found else None}"
        self.fail(f"{name} is still there after the probe finished. Directory: {sorted(os.listdir(self.tmp))}. "
                  f"{where('rm')}; {where('sh')}; PATH={os.environ['PATH']}. Its content: {path.read_text()[:200]!r}")

    def run_probe(self, name: str, scenario: str = "normal", **tokens: str) -> tuple[dict[str, list[str]], str]:
        body = probes()[name]
        for key, value in tokens.items():
            body = body.replace(f"%{key}%", value)
        # The phone's scratch directory does not exist here.
        body = body.replace("/data/local/tmp", str(self.tmp))
        script = self.tmp / f"{name}.sh"
        script.write_text(body.rstrip("\n") + "\n")
        env = dict(os.environ, PATH=f"{self.bindir}:{os.environ['PATH']}", FAKE_SCENARIO=scenario, FAKE_LOG=str(self.log))
        run = subprocess.run(["sh", str(script)], capture_output=True, text=True, env=env)
        self.assertEqual(run.returncode, 0, run.stderr)
        return sections(run.stdout), run.stdout

    # ---- they parse -------------------------------------------------------------------------------------------------

    def test_every_probe_is_found_and_parses_with_sh_n(self):
        found = probes()
        self.assertEqual(set(found), {"ProbeIdentity", "ProbeCounts", "ProbeSubselect", "ProbeZeroThread", "ProbeUnreadByThread", "ProbeCanonical"})
        for name, body in found.items():
            path = self.tmp / f"{name}-syntax.sh"
            path.write_text(body.replace("%PKG%", "app.smsorganizer.debug").replace("%IDS%", "1,2,3").replace("%THREAD%", "5") + "\n")
            run = subprocess.run(["sh", "-n", str(path)], capture_output=True, text=True)
            self.assertEqual(run.returncode, 0, f"{name}: {run.stderr}")

    # ---- the PowerShell: a lexical sanity check, NOT a parse -------------------------------------------------------

    def test_powershell_brackets_balance_outside_the_device_scripts(self):
        # Not a parser: it catches a lost or extra brace, bracket or parenthesis, nothing subtler. Braces and parentheses
        # inside the script's own strings are written in pairs, so they do not disturb the count.
        text = re.sub(r"^\$Probe\w+ = @'\n.*?\n'@", "", PS1.read_text(), flags=re.S | re.M)
        text = "\n".join(line for line in text.splitlines() if not line.lstrip().startswith("#"))
        for opener, closer in ("{}", "()", "[]"):
            self.assertEqual(text.count(opener), text.count(closer), f"unbalanced {opener}{closer}")

    def test_every_token_a_probe_uses_is_substituted_before_it_is_pushed(self):
        text = PS1.read_text()
        for name, body in probes().items():
            for token in set(re.findall(r"%([A-Z]+)%", body)):
                self.assertIn(f".Replace('%{token}%'", text, f"{name} uses %{token}% and nothing replaces it")
        self.assertNotIn("%27", text)

    # ---- privacy: structural columns only ---------------------------------------------------------------------------

    def test_no_probe_projects_a_body_a_snippet_or_an_address(self):
        allowed = {"_id", "thread_id", "thread_id:_id:date", '"$2"', "address"}
        for name, body in probes().items():
            for projection in re.findall(r"--projection\s+(\S+)", body):
                self.assertIn(projection, allowed, f"{name} projects {projection}")
            if name != "ProbeCanonical":
                self.assertNotRegex(body, r"--projection\s+\S*(body|snippet|address)", name)

    def test_the_one_probe_that_reads_addresses_prints_only_what_it_filters(self):
        # canonical-addresses holds real numbers. The probe may read them, and may print only rows that hold UNKNOWN_SENDER
        # and no digit, as hex. The filter chain, and nothing printing the scratch file, is what keeps a number off the report.
        body = probes()["ProbeCanonical"]
        self.assertIn("grep -i 'UNKNOWN_SENDER' | grep -v '[0-9]'", body)
        self.assertIn("od -An -v -tx1", body)
        self.assertNotRegex(body, r"(cat|head|tail)\s+\$Q", "the scratch file must not be printed")
        text = PS1.read_text()
        for line in text.splitlines():
            self.assertNotRegex(line, r'^\s*Say .*\$m\b(?!\.)', f"a matched row must reach the report only as code points: {line}")

    # ---- identity ---------------------------------------------------------------------------------------------------

    def test_identity_reports_what_is_installed(self):
        sec, _ = self.run_probe("ProbeIdentity", PKG="app.smsorganizer.debug")
        self.assertEqual(sec["installed"], ["yes"])
        self.assertIn("versionCode=1", sec["version_code"][0])
        self.assertIn("versionName=0.1.0", sec["version_name"][0])
        self.assertIn("lastUpdateTime=2026-12-17 09:30:00", sec["last_update"][0])
        self.assertIn("5f1d9e8a", sec["signing"][0])
        self.assertEqual(sec["sms_role"], ["app.smsorganizer.debug"])
        self.assertIn("end_identity", sec)

    def test_a_package_that_is_only_a_prefix_of_another_is_not_installed(self):
        # Only `app.smsorganizer.debug.test` is present: a substring match would call the app installed.
        sec, _ = self.run_probe("ProbeIdentity", "notinstalled", PKG="app.smsorganizer.debug")
        self.assertEqual(sec["installed"], ["no"])
        self.assertEqual(sec["version_code"], [])
        self.assertEqual(sec["signing"], [])

    # ---- counts: a plausible number must not stand in for an error ---------------------------------------------------

    def test_counts_count_rows_and_nothing_else(self):
        sec, _ = self.run_probe("ProbeCounts")
        self.assertEqual(sec["threads_total"], ["5"])
        self.assertEqual(sec["threads_blank_snippet"], ["2"])
        self.assertEqual(sec["threads_zero_messages"], ["1"])
        self.assertEqual(sec["sms_total"], ["3"])
        # "No result found." is one line and zero rows: wc -l called it 1.
        self.assertEqual(sec["sms_unread"], ["0"])
        self.assertEqual(sec["mms_total"], ["2"])
        self.assertIn("end", sec)
        self.assertEqual(len([ln for ln in sec["zero_message_thread_ids"] if ln.startswith("Row:")]), 1)

    def test_a_refused_count_is_an_error_line_not_a_number(self):
        sec, _ = self.run_probe("ProbeCounts", "errors")
        for name in ("threads_total", "sms_total", "sms_unread", "mms_total"):
            self.assertTrue(sec[name][0].startswith("ERROR: "), f"{name}: {sec[name]}")

    def test_an_unreadable_query_output_is_an_error_not_a_zero(self):
        # Provenance, in the repo's own terms (docs/10 section 4 rule 11): this guard is for a fault seen ONLY in a harness
        # (a phone whose scratch directory cannot be written). On a real phone `> file` creates the file even when the query
        # fails, so grep returns a real 0. It has NOT been observed on a phone. It is kept because the cost is one test and
        # the alternative, defaulting an empty count to 0, would print the plausible number this script exists to avoid.
        body = probes()["ProbeCounts"].replace("/data/local/tmp", str(self.tmp / "no-such-dir"))
        script = self.tmp / "unwritable.sh"
        script.write_text(body + "\n")
        env = dict(os.environ, PATH=f"{self.bindir}:{os.environ['PATH']}", FAKE_SCENARIO="normal", FAKE_LOG=str(self.log))
        run = subprocess.run(["sh", str(script)], capture_output=True, text=True, env=env)
        sec = sections(run.stdout)
        for name in ("threads_total", "sms_total", "sms_unread", "mms_total"):
            self.assertTrue(sec[name][0].startswith("ERROR: "), f"{name}: {sec[name]}")
            self.assertNotEqual(sec[name][0].strip(), "0")

    def test_the_scratch_file_is_removed(self):
        self.run_probe("ProbeCounts")
        self.assert_scratch_gone("dr-query.out")

    # ---- the one zero-message thread (row 2.8l-a) -------------------------------------------------------------------

    def test_zero_thread_reports_two_counts(self):
        sec, out = self.run_probe("ProbeZeroThread", THREAD="5")
        self.assertEqual(sec["zt_sms"], ["0"])
        self.assertEqual(sec["zt_pdu"], ["0"])
        self.assertIn("end3", sec)
        self.assert_scratch_gone("dr-thread.out")
        self.assertNotIn("Row:", out)

    def test_zero_thread_reports_rows_that_exist_as_a_count_only(self):
        sec, out = self.run_probe("ProbeZeroThread", "nonzero", THREAD="5")
        self.assertEqual(sec["zt_sms"], ["2"])
        self.assertEqual(sec["zt_pdu"], ["0"])
        self.assertNotIn("_id=", out)  # no row content leaves the phone

    def test_zero_thread_refusal_is_an_error_line(self):
        sec, _ = self.run_probe("ProbeZeroThread", "errors", THREAD="5")
        self.assertTrue(sec["zt_sms"][0].startswith("ERROR: "))
        self.assertTrue(sec["zt_pdu"][0].startswith("ERROR: "))

    # ---- unread per thread (row 2.8c-a, badge-clear half) -----------------------------------------------------------

    def test_unread_counts_are_per_thread_and_counts_only(self):
        # The rows are interleaved (4, 9, 4, 4): without `sort`, uniq -c would split thread 4 into two groups.
        sec, out = self.run_probe("ProbeUnreadByThread", "unread", PKG="app.smsorganizer.debug")
        self.assertEqual([ln.split() for ln in sec["unread_sms"]], [["3", "thread_id=4"], ["1", "thread_id=9"]])
        self.assertEqual([ln.split() for ln in sec["unread_mms"]], [["2", "thread_id=9"]])
        self.assertNotIn("Row:", out)
        self.assertIn("end_unread", sec)
        self.assert_scratch_gone("dr-unread.out")
        self.assert_scratch_gone("dr-notif.out")

    def test_no_unread_is_an_empty_list_and_a_refusal_is_an_error_line(self):
        sec, _ = self.run_probe("ProbeUnreadByThread", PKG="app.smsorganizer.debug")
        self.assertEqual(sec["unread_sms"], [])
        self.assertEqual(sec["unread_mms"], [])
        sec, _ = self.run_probe("ProbeUnreadByThread", "errors", PKG="app.smsorganizer.debug")
        self.assertTrue(sec["unread_sms"][0].startswith("ERROR: "))
        self.assertTrue(sec["unread_mms"][0].startswith("ERROR: "))

    def test_notifications_are_counted_for_this_package_only(self):
        sec, _ = self.run_probe("ProbeUnreadByThread", PKG="app.smsorganizer.debug")
        self.assertEqual(sec["notifications"], ["2"])

    def test_a_dumpsys_that_lists_no_records_is_unanswerable_not_zero(self):
        sec, _ = self.run_probe("ProbeUnreadByThread", "nonotif", PKG="app.smsorganizer.debug")
        self.assertTrue(sec["notifications"][0].startswith("UNANSWERABLE"), sec["notifications"])

    # ---- the opt-in mutation: lexical checks on the PowerShell, NOT a parse ------------------------------------------

    def test_the_mutation_switch_is_declared_and_guards_its_section_with_a_visible_skip(self):
        text = PS1.read_text()
        self.assertRegex(text, r"\[switch\] \$IncludeReadMutation")
        # Inside the badge-clear section itself: the same condition also guards the screenshots, so a file-wide search would
        # keep passing if this section's own guard were removed.
        section = text[text.index("== badge clear"):text.index("if ($SkipShots) {")]
        self.assertIn("if (-not $IncludeReadMutation) {", section)
        self.assertRegex(section, r"SKIPPED: off by default[^\n]*-IncludeReadMutation")

    def test_the_mutation_names_the_thread_and_asks_the_owner_to_type_it_before_anything_is_opened(self):
        text = PS1.read_text()
        warn = text.index("ABOUT TO CHANGE")
        confirm = text.index("$typed.Trim() -ne")
        instruction = text.index("Open the ONE conversation whose unread badge shows")
        self.assertLess(warn, confirm)
        self.assertLess(confirm, instruction)
        self.assertIn("thread id $t in the app will mark", text)
        self.assertIn("Nothing in this script undoes that", text)

    def test_a_run_that_cannot_prompt_says_so_and_changes_nothing(self):
        # Lexical, NOT a run of the PowerShell: the guard exists, comes before the survey and the warning, and no bare
        # Read-Host is left in the mutation section (Read-Host throws under -NonInteractive).
        text = PS1.read_text()
        section = text[text.index("== badge clear"):text.index("if ($SkipShots) {")]
        self.assertIn("elseif (-not (Test-CanPrompt)) {", section)
        self.assertLess(section.index("Test-CanPrompt"), section.index("Get-UnreadSurvey"))
        self.assertLess(section.index("Test-CanPrompt"), section.index("ABOUT TO CHANGE"))
        self.assertNotRegex(section, r"(?<!-)Read-Host\b(?!\s+\$prompt)")
        self.assertIn("function Read-Safe", text)
        self.assertRegex(text, r"NOT ASKED: this run cannot prompt[^\n]*Nothing was changed")

    def test_the_report_is_written_even_when_the_run_throws(self):
        # Lexical, NOT a run: the saved report is written in a `finally`, after a `catch` that says where the run stopped,
        # and nothing else writes it (so a throw before the end cannot lose it).
        text = PS1.read_text()
        self.assertRegex(text, r"\} catch \{[^}]*ABORTED[^}]*\} finally \{[^}]*Out-File")
        self.assertEqual(text.count("Out-File"), 1)
        self.assertIn("if ($aborted) { exit 1 }", text)

    def test_no_prompt_is_a_bare_read_host_so_a_run_that_cannot_prompt_cannot_throw_there(self):
        text = PS1.read_text()
        code = "\n".join(line for line in text.splitlines() if not line.lstrip().startswith("#"))
        self.assertEqual(code.count("Read-Host"), 1, "Read-Host may appear only inside Read-Safe")
        self.assertRegex(code, r"function Read-Safe[^\n]*\n[^\n]*Read-Host \$prompt")
        self.assertIn("elseif (-not (Test-CanPrompt)) {", text[text.index("== screenshots =="):])

    def test_what_the_run_deliberately_changed_is_in_the_saved_report_and_not_only_on_the_console(self):
        text = PS1.read_text()
        self.assertIn('Note "ABOUT TO CHANGE:', text)
        self.assertIn("the owner confirmed by typing thread id", text)

    def test_no_variable_is_followed_by_a_colon_that_powershell_reads_as_a_scope(self):
        # Regression for one real fault, NOT a parse and NOT a substitute for one: `"... id $t: the thread ..."` is read as
        # a drive- or scope-qualified variable (like $env:PATH), is a syntax error, and stopped the whole script from
        # compiling. 25 string-position tests and 23 killed mutants did not see it, because none of them parses. Write
        # `${t}:` instead. Only this shape is checked; the real guard against the class is a pwsh parse (docs/07 section 5.3).
        scopes = r"(?:env|script|global|using|local|private|function|variable|alias|cert)"
        shape = re.compile(r"(?<!\{)\$(?!" + scopes + r":)(\w+):(?!:)")
        for number, line in enumerate(PS1.read_text().splitlines(), 1):
            if line.lstrip().startswith("#"):
                continue
            self.assertIsNone(shape.search(line), f"line {number}: {line.strip()[:80]}")

    def test_exactly_the_three_thread_opening_shots_are_gated_and_the_list_level_ones_are_not(self):
        # Lexical, NOT a run. The three instructions that tell the owner to OPEN a thread are marked as mutating; the list-level
        # ones (badge-before, transactions, promotions) are not, so a default run still takes them.
        text = PS1.read_text()
        shots = re.findall(r"^  Shot '([\w-]+)'.*?(\s\$true)?\s*$", text, re.M)
        gated = {name for name, flag in shots if flag}
        self.assertEqual({name for name, _ in shots}, {"badge-before", "badge-after", "unknown-sender", "otp-details", "transactions", "promotions"})
        self.assertEqual(gated, {"badge-after", "unknown-sender", "otp-details"})

    def test_a_skipped_shot_says_what_it_would_have_changed_and_how_to_enable_it(self):
        text = PS1.read_text()
        self.assertRegex(text, r"SKIPPED: it opens a thread, which marks it read[^\n]*Re-run with -IncludeReadMutation")
        self.assertIn("if ($mutates -and -not $mutatingShotsOk) {", text)

    def test_one_warning_before_the_group_is_on_the_console_and_in_the_saved_report(self):
        text = PS1.read_text()
        warn = text.index("ABOUT TO CHANGE: three of the screenshots")
        self.assertLess(warn, text.index("Shot 'badge-after'"))
        self.assertIn("Note $groupWarning", text)
        self.assertEqual(text.count("ABOUT TO CHANGE: three of the screenshots"), 1, "once, not once per shot")
        self.assertRegex(text, r"\$mutatingShotsOk = \(\$null -ne \$go -and")

    def test_the_header_says_plainly_that_a_default_run_changes_nothing(self):
        text = PS1.read_text()
        self.assertIn("What it changes on the phone: NOTHING, in a default run.", text)
        self.assertIn("-IncludeReadMutation, OFF by", text)

    def test_the_identity_section_records_which_powershell_ran(self):
        # Lexical, NOT a run. The interpreter's version and edition are in the report, inside the identity section and before
        # the package line, so a report always says whether 5.1 (Desktop) or 7.x (Core) produced it.
        text = PS1.read_text()
        section = text[text.index('Say "== build and script identity =="'):]
        self.assertIn("$($PSVersionTable.PSVersion) $($PSVersionTable.PSEdition)", section)
        self.assertLess(section.index("$PSVersionTable.PSVersion"), section.index('Say "package'))

    def test_the_role_change_half_is_not_scripted(self):
        text = PS1.read_text()
        self.assertNotRegex(text, r"add-role-holder|remove-role-holder")

    # ---- the sub-select (row 2.8j-a) --------------------------------------------------------------------------------

    def test_subselect_probe_substitutes_the_ids_and_asks_both_tables(self):
        sec, _ = self.run_probe("ProbeSubselect", IDS="3,1,2")
        log = self.log.read_text()
        self.assertIn("thread_id IN (3,1,2)", log)
        self.assertNotIn("%IDS%", log)
        self.assertIn("FROM sms WHERE", log)
        self.assertIn("FROM pdu WHERE", log)
        self.assertEqual(len([ln for ln in sec["subselect_sms"] if ln.startswith("Row:")]), 2)
        self.assertIn("end2", sec)

    # ---- the id lists: a refusal is not an empty list (step 2.24) ------------------------------------------------------

    ID_LISTS = ("blank_thread_ids", "zero_message_thread_ids", "sms_thread_ids", "mms_thread_ids")

    def test_a_refused_id_list_is_one_error_line_not_an_empty_list(self):
        sec, _ = self.run_probe("ProbeCounts", "errors")
        for name in self.ID_LISTS:
            self.assertEqual(len(sec[name]), 1, f"{name}: {sec[name]}")
            self.assertTrue(sec[name][0].startswith("ERROR: "), f"{name}: {sec[name]}")

    def test_an_answered_id_list_still_lists_its_rows_and_is_not_an_error(self):
        sec, _ = self.run_probe("ProbeCounts")
        self.assertEqual(len(sec["sms_thread_ids"]), 3)
        self.assertEqual(len(sec["mms_thread_ids"]), 2)
        self.assertEqual(len(sec["blank_thread_ids"]), 2)
        for name in self.ID_LISTS:
            self.assertFalse(any(ln.startswith("ERROR") for ln in sec[name]), name)

    def test_the_report_says_unanswerable_where_an_id_list_was_refused_and_not_zero(self):
        # Lexical only: no pwsh here to run the section (see the header of this file).
        text = PS1.read_text()
        self.assertIn("function Refusal([string] $name)", text)
        self.assertIn("$idRefusals = @('blank_thread_ids', 'sms_thread_ids', 'mms_thread_ids')", text)
        self.assertIn('if ($idRefusals) {\n  # Not zeros', text)
        self.assertIn('Say "message rows in them   : UNANSWERABLE"', text)
        self.assertIn("elseif (Refusal 'zero_message_thread_ids')", text)
        self.assertIn("if ($idRefusals) {\n  Say \"NOT ASKED: the thread ids it needs were refused above", text)

    # ---- the stored bytes of the placeholder (step 2.28) --------------------------------------------------------------

    @staticmethod
    def codepoints(hexbytes: str) -> list[str]:
        # What the report's Get-CodepointText does, in Python: UTF-8 bytes to U+XXXX.
        return ["U+%04X" % ord(c) for c in bytes.fromhex(hexbytes).decode("utf-8")]

    def test_the_canonical_probe_tells_an_ascii_quote_from_u02bc_and_prints_no_other_row(self):
        sec, out = self.run_probe("ProbeCanonical", "placeholder")
        self.assertEqual(sec["ca_searched"], ["7"])
        got = sorted(self.codepoints(ln) for ln in sec["ca_matches"] if ln.strip())
        ascii_quoted = list("U+0027 U+0055 U+004E U+004B U+004E U+004F U+0057 U+004E U+005F U+0053 U+0045 U+004E U+0044 U+0045 U+0052 U+0021 U+0027".split())
        modifier_quoted = ["U+02BC"] + ascii_quoted[1:-1] + ["U+02BC"]
        lower = ["U+%04X" % ord(c) for c in "unknown_sender"]
        self.assertEqual(got, sorted([ascii_quoted, modifier_quoted, lower]))
        self.assertIn("end_ca", sec)
        # No number, no brand, no raw placeholder text on the output; the digit rows are not printed at all.
        for text in ("9876500000", "HDFCBK", "UNKNOWN", "9876500001", "UNKNOWN_SENDER9"):
            self.assertNotIn(text, out)
        self.assertFalse((self.tmp / "dr-canon.out").exists())

    def test_the_canonical_probe_with_no_match_says_how_many_rows_it_searched_and_nothing_else(self):
        sec, _ = self.run_probe("ProbeCanonical")
        self.assertEqual(sec["ca_searched"], ["2"])
        self.assertEqual([ln for ln in sec["ca_matches"] if ln.strip()], [])

    def test_a_refused_canonical_read_is_an_error_not_zero_rows_searched(self):
        sec, _ = self.run_probe("ProbeCanonical", "errors")
        self.assertTrue(sec["ca_searched"][0].startswith("ERROR: "), sec["ca_searched"])
        self.assertEqual([ln for ln in sec["ca_matches"] if ln.strip()], [])

    # ---- drafts: a thread holding only a draft is not empty (step 2.40) ----------------------------------------------------

    def test_the_threads_holding_a_draft_are_listed_for_both_tables(self):
        sec, _ = self.run_probe("ProbeCounts", "draftonly")
        self.assertEqual(len([ln for ln in sec["draft_sms_thread_ids"] if ln.startswith("Row:")]), 1)
        self.assertIn("thread_id=5", sec["draft_sms_thread_ids"][0])
        self.assertEqual(sec["draft_mms_thread_ids"], [])
        sec, _ = self.run_probe("ProbeCounts")
        self.assertEqual(sec["draft_sms_thread_ids"], [])

    def test_a_refused_draft_read_is_one_error_line_not_an_empty_list(self):
        sec, _ = self.run_probe("ProbeCounts", "errors")
        for name in ("draft_sms_thread_ids", "draft_mms_thread_ids"):
            self.assertEqual(len(sec[name]), 1, f"{name}: {sec[name]}")
            self.assertTrue(sec[name][0].startswith("ERROR: "), f"{name}: {sec[name]}")

    def test_the_draft_selection_asks_for_drafts_and_only_drafts(self):
        self.run_probe("ProbeCounts", "draftonly")
        log = self.log.read_text()
        self.assertIn("content://sms --projection thread_id --where type=3", log)
        self.assertIn("content://mms --projection thread_id --where msg_box=3", log)

    def test_zero_thread_counts_its_drafts_beside_its_rows(self):
        sec, out = self.run_probe("ProbeZeroThread", "draftonly", THREAD="5")
        self.assertEqual((sec["zt_sms"], sec["zt_sms_draft"]), (["1"], ["1"]))
        self.assertEqual((sec["zt_pdu"], sec["zt_pdu_draft"]), (["0"], ["0"]))
        self.assertNotIn("Row:", out)
        sec, _ = self.run_probe("ProbeZeroThread", "nonzero", THREAD="5")
        self.assertEqual((sec["zt_sms"], sec["zt_sms_draft"]), (["2"], ["0"]))

    def test_a_refused_zero_thread_draft_count_is_an_error_line(self):
        sec, _ = self.run_probe("ProbeZeroThread", "errors", THREAD="5")
        for name in ("zt_sms_draft", "zt_pdu_draft"):
            self.assertTrue(sec[name][0].startswith("ERROR: "), f"{name}: {sec[name]}")

    def test_the_report_does_not_call_a_draft_thread_empty(self):
        # Lexical only: the section is PowerShell (see the header of this file).
        text = PS1.read_text()
        self.assertIn("$zeroCandidates = @($zeroIds | Where-Object { -not $draftSets.Contains($_) })", text)
        self.assertIn("} elseif ($draftRefusal) {\n  Say \"UNANSWERABLE: which zero-message threads hold only a draft", text)
        self.assertIn("} elseif ($draftRefusal -or (Refusal 'zero_message_thread_ids')) {", text)
        self.assertIn("elseif ([int] $zsms -eq [int] $zsmsD -and [int] $zpdu -eq [int] $zpduD) {\n    Say \"reading                : ONLY DRAFTS", text)
        self.assertIn("ONLY DRAFTS - every row the shell sees for this thread is a draft", text)
        self.assertIn("both 0 - no row this shell can see (drafts included only if the shell can read them: not established)", text)
        self.assertNotIn("the thread really holds no messages", text)
        self.assertIn("with no draft seen", text)



if __name__ == "__main__":
    program = unittest.main(exit=False)
    skipped = len(program.result.skipped)
    if skipped and ALLOW_NO_PWSH:
        print(f"NOT A FULL RUN: SKIPPED {skipped} of {program.result.testsRun} tests (no pwsh, ALLOW_NO_PWSH=1)")
    sys.exit(0 if program.result.wasSuccessful() else 1)
