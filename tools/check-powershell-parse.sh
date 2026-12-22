#!/usr/bin/env bash
# Parses every tracked .ps1 with PowerShell's own parser (docs/07 section 5.3) and gives a verdict from what the parser REPORTED,
# never from an exit code alone.
#
# Why: tools/device/device-report.ps1 once shipped a one-character syntax error that 25 tests and 23 killed mutants passed on,
# because none of them parse PowerShell. A lexical check is not a parse.
#
# Exit codes, so that "a file did not parse" and "nothing was parsed" are different answers:
#   0  at least one file, and every file was reported PARSE OK
#   1  at least one file was reported PARSE FAILED
#   2  a precondition failed, or the parser did not report on every file it was given: that is NOT a pass, whatever it exited with
#
# Usage: tools/check-powershell-parse.sh [file.ps1 ...]    (no arguments: every tracked *.ps1)
# PWSH names the interpreter (default: pwsh); CHECK_PS1_ROOT names the directory to list files from (default: the repo root).
set -uo pipefail

PWSH="${PWSH:-pwsh}"
ROOT="${CHECK_PS1_ROOT:-$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)}"
DRIVER="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)/check-powershell-parse.ps1"
say() { printf '[check-powershell-parse] %s\n' "$*"; }

if ! command -v "$PWSH" > /dev/null 2>&1; then
  say "PRECONDITION FAILED: no pwsh on this machine, so nothing was parsed"
  exit 2
fi

cd "$ROOT" || { say "PRECONDITION FAILED: cannot enter $ROOT"; exit 2; }
if [ "$#" -gt 0 ]; then
  files=("$@")
else
  mapfile -t files < <(git ls-files '*.ps1')
fi
if [ "${#files[@]}" -eq 0 ]; then
  say "PRECONDITION FAILED: no .ps1 files found, and a parse of nothing is not a pass"
  exit 2
fi

say "$("$PWSH" --version 2>&1 | head -1) parsing ${#files[@]} file(s)"
out="$("$PWSH" -NoProfile -NonInteractive -File "$DRIVER" "${files[@]}" 2>&1)"
rc=$?
printf '%s\n' "$out"

ok="$(printf '%s\n' "$out" | grep -c '^PARSE OK ')"
failed="$(printf '%s\n' "$out" | grep -c '^PARSE FAILED ')"
reported=$((ok + failed))

if [ "$reported" -ne "${#files[@]}" ]; then
  say "NOT A PASS: the parser reported on $reported of ${#files[@]} file(s) (exit status $rc)"
  exit 2
fi
if [ "$failed" -gt 0 ]; then
  say "FAILED: $failed of ${#files[@]} file(s) do not parse"
  exit 1
fi
if [ "$rc" -ne 0 ]; then
  say "NOT A PASS: every file was reported OK but pwsh exited $rc"
  exit 2
fi
say "OK: ${#files[@]} file(s) parse with no errors"
exit 0
