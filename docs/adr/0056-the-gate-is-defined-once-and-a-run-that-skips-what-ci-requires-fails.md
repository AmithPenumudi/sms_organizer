# 0056. The gate is defined once, and a run that skips what CI requires fails
Date: 2026-12-29 · Status: Accepted

## Context
Two defects with one cause. (1) `test_device_scripts.py` and `mutants_device_scripts.py` **skipped** the PowerShell tests when
`pwsh` was absent, unless `REQUIRE_PWSH=1` was set, which only CI set. A local run printed `OK (skipped=4)` and
`41 killed, 0 survived`: a green that covered less than CI's, with nothing in the headline to say so. (2) "The gate" was never
defined: `docs/07` section 5 lists CI's jobs and the rule says "run the gate", so each session ran a private list, and each list
was a little smaller. The list one session used omitted the device-script tests and mutants, the ADR index, the ML tests and
the walk-pattern check, and **`tools/test_check_no_debug_tools.py` was run by nothing**, in CI or locally.

Enumerated from the code that decides to skip (grep over `*.py`, `*.kt`, `*.kts`, `*.sh` and the workflows): two
skip-on-missing-prerequisite sites (both `pwsh`), one deliberate skip (`CorpusAccuracyTest`, no corpus), one scheduled
`@Disabled` (`TC-OTP-10`). `check-powershell-parse.sh`, `instrumented.sh` and the rest already fail closed.

## Decision
- **`tools/gate.sh` is the only definition of the gate**, and `ci.yml` / `powershell.yml` call it for these checks. **Not a script
  that mirrors CI:** a second copy drifts silently. `tools/test_gate.py` fails if a workflow runs a check directly, if a group is
  defined and never run by CI, or if a test script under `tools/` is run by nothing.
- **Fail by default.** The two device scripts fail without `pwsh`. `ALLOW_NO_PWSH=1` runs the rest and prints
  `NOT A FULL RUN: SKIPPED n of m`; `gate.sh` counts it and exits **3**, never 0. CI sets nothing.
- **The deliberate skip stays**, documented, and prints a `NOT A FULL RUN` banner so the `BUILD SUCCESSFUL` is not read as a result.

## Consequences
- A session without PowerShell cannot get a green for the device scripts without saying so.
- The build, unit and static groups still need the Android SDK; `gate.sh` does not install anything.
- `gate.sh` runs every step even after a failure, so one CI run shows everything wrong.
- CI's step names changed (`Gate, tools` and so on), which matters to anyone with branch protection naming them (the checks are the jobs, which keep their names).

- **A reviewer's red run found a second prerequisite nobody had enumerated.** With `pwsh` hidden by rebuilding `PATH`, three more
  device-script tests failed, and it looked as if the opt-out's skip list were short. It was not: `pwsh` is used only by
  `ShotRunsTest` (`grep` of every use). Hiding **`rm`** alone reproduces the same three failures (they assert a scratch file was
  removed), and the rebuilt `PATH` had dropped it. The lesson stands anyway: **enumerate a prerequisite from the dependency, not
  from the class that obviously has it.** The device tests now have a test that derives the host tools the probes use from the probe
  text and fails **by name** when one is missing (seen failing: `['rm'] != []`), instead of a file-exists assertion that says nothing.
  **The reviewer's rig then showed the same mistake a second time, from the other side:** it rebuilt `PATH` from symlinks and checked
  that `rm` was *present*, not that it *worked*. The harness's own `rm` wrapper runs "only the next `rm` on `PATH`", and with no
  next one it did nothing and exited 0, so a file the test created was still there. The tests were right. A prerequisite is
  checked by its effect, which is why `assert_scratch_gone` prints where `rm` resolved to, not just that the file survived.

## Alternatives considered
- **A `gate.sh` that duplicates `ci.yml`'s steps** -- two definitions; rejected.
- **Make `CorpusAccuracyTest` fail without a corpus** -- it would fail every CI run; the corpus is real SMS.
