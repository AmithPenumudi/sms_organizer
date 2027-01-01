#!/usr/bin/env bash
# The gate: the ONE definition of what must pass before a change merges, and what CI runs (docs/07 section 5, "The gate", ADR-0056).
#
#   tools/gate.sh [GROUP...]     run the groups (default: all of them) and print one summary line
#   tools/gate.sh --list         print "group<TAB>step" for every step, and nothing else
#
# Groups: build, unit, tools, powershell, static. `.github/workflows/ci.yml` and `powershell.yml` run these and NOTHING else
# for these checks, so a step added here is run by CI and by every session that runs the gate, and a step cannot be in one and
# not the other. `tools/test_gate.py` fails if a workflow runs a check directly, or runs a group this file does not define.
#
# No step passes --strict to check-adr-index: ADRs merge out of order (0027 merged before 0026), so main carries a gap
# whenever a higher number lands first, and a gap is not a defect anywhere.
#
# Every step is run even after one fails, so one run shows everything that is wrong. The last line says how many steps ran,
# passed, failed and were NOT A FULL RUN (a step that printed `NOT A FULL RUN:` because something it needs was absent and the
# runner opted out with ALLOW_NO_PWSH=1). Exit: 0 all passed in full; 1 a step failed; 3 nothing failed but the run was
# incomplete. A green that covers less than CI's is exit 3, never 0.
set -uo pipefail

ROOT="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
cd "$ROOT" || exit 2

GROUPS_ALL="build unit tools powershell static"
ANDROID_BUILD_TOOLS="${ANDROID_BUILD_TOOLS:-build-tools;36.0.0}"

# ---- the steps: group, name, command -----------------------------------------------------------------------------------

steps() {
  cat <<'STEPS'
build|assembleDebug|./gradlew assembleDebug --stacktrace
build|compile the benchmarks|./gradlew :benchmark:assembleBenchmark :app:assembleBenchmark --stacktrace
build|assemble release and check no debug tool leaked|release_leak_check
build|resolve what the benchmarks would install|./gradlew :benchmark:connectedBenchmarkAndroidTest --dry-run --stacktrace
build|check the benchmark APKs are signed|benchmark_signing_check
unit|unit tests|./gradlew test --stacktrace
unit|screenshot baselines|./gradlew verifyRoborazziDebug --stacktrace
tools|module boundaries|python3 tools/check-module-boundaries.py
tools|ADR index tests|python3 -I tools/test_check_adr_index.py
tools|ADR index|python3 -I tools/check-adr-index.py
tools|debug-tool checker tests|python3 -I tools/test_check_no_debug_tools.py
tools|test id checker tests|python3 -I tools/test_check_test_ids.py
tools|every test id in code has a row in docs/07|python3 -I tools/check-test-ids.py
tools|corpus tools tests|python3 -I tools/corpus/test_anonymise.py
tools|ML training script tests|python3 -I tools/ml/test_train_text_classifier.py
tools|walk mutant patterns still apply|python3 -I tools/smoke/test_walk.py --patterns-only
tools|device report script tests|python3 -I tools/device/test_device_scripts.py
tools|device report script mutants|python3 -I tools/device/mutants_device_scripts.py
tools|gate definition tests|python3 -I tools/test_gate.py
powershell|pwsh is present|pwsh --version
powershell|parse-check tests (fake pwsh)|tools/test-check-powershell-parse.sh
powershell|parse-check mutants|python3 -I tools/mutants_check_powershell_parse.py
powershell|parse every .ps1|tools/check-powershell-parse.sh
static|ktlint|./gradlew ktlintCheck --stacktrace
static|detekt|./gradlew detekt --stacktrace
static|Android Lint|./gradlew lint --stacktrace
STEPS
}

# Needs ANDROID_HOME (the runner has it; a laptop that builds the app has it too).
release_leak_check() {
  local log
  log="$(mktemp)"
  ./gradlew :app:assembleRelease --stacktrace 2>&1 | tee "$log"
  # The grep is the second half: a finalizer that was skipped, or that found no APK, would leave the build green having looked at nothing.
  grep -E "check-no-debug-tools: .*app-release.*: looked in [1-9][0-9]* entries, 0 marker\(s\)" "$log"
  local rc=$?
  rm -f "$log"
  return $rc
}

benchmark_signing_check() {
  local apksigner="${ANDROID_HOME:?ANDROID_HOME is not set}/build-tools/${ANDROID_BUILD_TOOLS#*;}/apksigner"
  "$apksigner" verify --print-certs benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk &&
    "$apksigner" verify --print-certs app/build/outputs/apk/benchmark/app-benchmark.apk
}

# ---- running -----------------------------------------------------------------------------------------------------------

if [ "${1:-}" = "--list" ]; then
  steps | awk -F'|' '{ print $1 "\t" $2 }'
  exit 0
fi

wanted=("$@")
[ "${#wanted[@]}" -eq 0 ] && read -r -a wanted <<< "$GROUPS_ALL"
for g in "${wanted[@]}"; do
  case " $GROUPS_ALL " in *" $g "*) ;; *) echo "gate: unknown group '$g' (groups: $GROUPS_ALL)" >&2; exit 2 ;; esac
done

ci=false
[ "${GITHUB_ACTIONS:-}" = "true" ] && ci=true
ran=0; passed=0; failed=0; partial=0
failed_names=(); partial_names=()

for g in "${wanted[@]}"; do
  while IFS='|' read -r group name command; do
    [ "$group" = "$g" ] || continue
    ran=$((ran + 1))
    $ci && echo "::group::[$group] $name" || echo "== [$group] $name"
    out="$(mktemp)"
    bash -c "$(declare -f release_leak_check benchmark_signing_check); ANDROID_BUILD_TOOLS='$ANDROID_BUILD_TOOLS'; $command" 2>&1 | tee "$out"
    rc=${PIPESTATUS[0]}
    $ci && echo "::endgroup::"
    if [ "$rc" -ne 0 ]; then
      failed=$((failed + 1)); failed_names+=("[$group] $name")
      $ci && echo "::error::gate step failed: [$group] $name (exit $rc)"
      echo "-- FAILED: [$group] $name (exit $rc)"
    elif grep -q '^NOT A FULL RUN' "$out"; then
      partial=$((partial + 1)); partial_names+=("[$group] $name")
      echo "-- NOT A FULL RUN: [$group] $name"
    else
      passed=$((passed + 1))
    fi
    rm -f "$out"
  done < <(steps)
done

echo
echo "GATE: ${wanted[*]} -- $ran steps: $passed passed in full, $failed FAILED, $partial NOT A FULL RUN"
for n in "${failed_names[@]+"${failed_names[@]}"}"; do echo "  FAILED       $n"; done
for n in "${partial_names[@]+"${partial_names[@]}"}"; do echo "  NOT A FULL RUN  $n"; done
[ "$failed" -gt 0 ] && exit 1
[ "$partial" -gt 0 ] && { echo "GATE: nothing failed, but this run covered LESS than CI's. It is not a pass."; exit 3; }
echo "GATE: PASSED IN FULL"
exit 0
