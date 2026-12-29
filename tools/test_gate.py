#!/usr/bin/env python3
"""Tests that tools/gate.sh is the ONE definition of the gate, and that nothing can drift from it (step 2.30, ADR-0056).

Standard library only; run with `python3 -I tools/test_gate.py`. What it covers: the workflows run the gate's groups and nothing
else for these checks; every group the gate defines is run by some workflow; every test or mutant script under tools/ is run by
the gate, or by the emulator workflow, or is on a named list with a reason; a missing PowerShell FAILS the device tests and the
opt-out says NOT A FULL RUN. It does not run the gate itself (that needs Gradle and the Android SDK).
"""

import os
import re
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
GATE = ROOT / "tools" / "gate.sh"
WORKFLOWS = ROOT / ".github" / "workflows"

# Run by the emulator workflow, not by the gate, on purpose: each needs an emulator job's setup or runs only on `main`.
# A new test script must be added to the gate, or here WITH the reason; nothing may be run by nobody.
EMULATOR_WORKFLOW_ONLY = {
    "tools/perf/mutants_first_paint_report.py": "first-paint job, report only",
    "tools/perf/test_first_paint_report.py": "first-paint job, report only",
    "tools/smoke/mutants-instrumented.py": "instrumented job (added by #153 after this step was written; the drift check found it)",
    "tools/smoke/mutants-seeded.py": "seeded job, report only",
    "tools/smoke/mutants-walk.py": "walk job, the two-hour campaign (does not run on pull requests)",
    "tools/smoke/test-instrumented.sh": "instrumented job",
    "tools/smoke/test-launch-smoke.sh": "launch job",
    "tools/smoke/test-seeded.sh": "seeded job",
}


def gate_steps() -> list[tuple[str, str]]:
    out = subprocess.run([str(GATE), "--list"], capture_output=True, text=True, check=True).stdout
    return [tuple(line.split("\t")) for line in out.splitlines()]


def workflow_text(name: str) -> str:
    return (WORKFLOWS / name).read_text()


def code_lines(text: str) -> list[str]:
    return [ln for ln in text.splitlines() if not ln.lstrip().startswith("#")]


class GateDefinitionTest(unittest.TestCase):
    def test_every_group_the_gate_defines_is_run_by_a_workflow_and_none_is_invented(self):
        defined = {group for group, _ in gate_steps()}
        run = set()
        for name in ("ci.yml", "powershell.yml"):
            for line in code_lines(workflow_text(name)):
                m = re.search(r"tools/gate\.sh\s+([a-z ]+)$", line.strip())
                if m:
                    run |= set(m.group(1).split())
        self.assertEqual(run, defined, "a group is defined and never run by CI, or CI runs a group the gate does not define")

    def test_the_workflows_run_no_check_directly(self):
        for name in ("ci.yml", "powershell.yml"):
            for line in code_lines(workflow_text(name)):
                if re.search(r"\./gradlew|python3 |tools/[\w./-]+\.(sh|py)|\bpwsh\b", line):
                    self.assertIn("tools/gate.sh", line, f"{name} runs a check without the gate: {line.strip()}")

    def test_every_test_or_mutant_script_is_run_by_something(self):
        gate = GATE.read_text()
        found = [p for pattern in ("test[_-]*", "mutants[_-]*") for p in (ROOT / "tools").rglob(pattern) if p.is_file()
                 and p.suffix in (".py", ".sh") and "__pycache__" not in p.parts]
        self.assertGreater(len(found), 8, "the search found too few files to be a search")
        for path in found:
            rel = path.relative_to(ROOT).as_posix()
            if rel in EMULATOR_WORKFLOW_ONLY:
                self.assertIn(path.name, workflow_text("launch-smoke.yml"), f"{rel} is listed as emulator-only but that workflow does not run it")
            else:
                self.assertIn(rel, gate, f"{rel} is run by nothing: add it to tools/gate.sh, or to EMULATOR_WORKFLOW_ONLY with the reason")

    def test_the_emulator_only_list_has_no_stale_entries(self):
        for rel in EMULATOR_WORKFLOW_ONLY:
            self.assertTrue((ROOT / rel).is_file(), f"{rel} no longer exists")
            self.assertNotIn(rel, GATE.read_text(), f"{rel} is in the gate AND on the emulator-only list")


class NoPowerShellTest(unittest.TestCase):
    """The red case: a run with the prerequisite removed must fail, and the opt-out must say what it skipped."""

    def run_tool(self, script: str, allow: bool) -> subprocess.CompletedProcess:
        env = dict(os.environ, PWSH=str(Path(tempfile.gettempdir()) / "no-such-pwsh"))
        env.pop("ALLOW_NO_PWSH", None)
        if allow:
            env["ALLOW_NO_PWSH"] = "1"
        return subprocess.run([sys.executable, "-I", str(ROOT / script)], capture_output=True, text=True, env=env)

    def test_the_device_tests_fail_without_powershell(self):
        run = self.run_tool("tools/device/test_device_scripts.py", allow=False)
        self.assertNotEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("no pwsh on this machine", run.stdout + run.stderr)
        self.assertNotRegex(run.stdout + run.stderr, r"(?m)^NOT A FULL RUN")

    def test_the_device_mutants_fail_without_powershell(self):
        run = self.run_tool("tools/device/mutants_device_scripts.py", allow=False)
        self.assertNotEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("no pwsh on this machine", run.stdout + run.stderr)

    def test_the_opt_out_runs_the_rest_and_says_it_was_not_a_full_run(self):
        run = self.run_tool("tools/device/test_device_scripts.py", allow=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertRegex(run.stdout + run.stderr, r"NOT A FULL RUN: SKIPPED [1-9]\d* of \d+ tests")


class SummaryTest(unittest.TestCase):
    """The gate's own verdicts, against a stub step list: no Gradle needed."""

    def run_gate(self, step_lines: str) -> subprocess.CompletedProcess:
        with tempfile.TemporaryDirectory() as d:
            stub = Path(d) / "gate.sh"
            text = GATE.read_text()
            text = re.sub(r"(?s)steps\(\) \{\n  cat <<'STEPS'\n.*?\nSTEPS\n\}", lambda _: "steps() {\n  cat <<'STEPS'\n" + step_lines + "\nSTEPS\n}", text)
            text = text.replace('ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"', f'ROOT="{ROOT}"')
            stub.write_text(text)
            stub.chmod(0o755)
            return subprocess.run([str(stub), "tools"], capture_output=True, text=True)

    def test_all_passing_is_exit_0_and_says_in_full(self):
        run = self.run_gate("tools|a|true\ntools|b|true")
        self.assertEqual(run.returncode, 0, run.stdout)
        self.assertIn("2 steps: 2 passed in full, 0 FAILED, 0 NOT A FULL RUN", run.stdout)

    def test_a_failure_is_exit_1_and_later_steps_still_run(self):
        run = self.run_gate("tools|a|false\ntools|b|echo ran-b")
        self.assertEqual(run.returncode, 1, run.stdout)
        self.assertIn("ran-b", run.stdout)
        self.assertIn("1 FAILED", run.stdout)

    def test_a_step_that_says_not_a_full_run_is_exit_3_never_0(self):
        run = self.run_gate("tools|a|echo 'NOT A FULL RUN: skipped 4'")
        self.assertEqual(run.returncode, 3, run.stdout)
        self.assertIn("1 NOT A FULL RUN", run.stdout)
        self.assertIn("It is not a pass", run.stdout)

    def test_an_unknown_group_is_an_error_not_an_empty_pass(self):
        run = subprocess.run([str(GATE), "nosuchgroup"], capture_output=True, text=True)
        self.assertEqual(run.returncode, 2)


if __name__ == "__main__":
    unittest.main()
