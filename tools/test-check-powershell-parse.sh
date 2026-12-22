#!/usr/bin/env bash
# Tests the VERDICT logic of tools/check-powershell-parse.sh against a FAKE pwsh (the same approach as tools/smoke/test-*.sh).
#
# What this covers: that "a file did not parse" (1) and "nothing was parsed, or fewer files than asked" (2) are different answers, and
# that no way of reporting nothing is read as a pass. What it does NOT cover: the real pwsh and the real parser. The driver
# (tools/check-powershell-parse.ps1) is parsed, for real, by the CI job that runs this, and nothing here substitutes for that.
# Usage: tools/test-check-powershell-parse.sh      (CHECK_SCRIPT=<path> runs it against another copy, for the mutants)
set -uo pipefail
HERE="$(cd "$(dirname "${BASH_SOURCE[0]}")" && pwd)"
CHECK="${CHECK_SCRIPT:-$HERE/check-powershell-parse.sh}"
TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT
fail=0

# A fake pwsh: --version prints a version; otherwise it behaves per FAKE_MODE over the files after the driver path.
cat > "$TMP/fake-pwsh" <<'FAKE'
#!/usr/bin/env bash
if [ "${1:-}" = "--version" ]; then echo "PowerShell 7.4.0 (fake)"; exit 0; fi
while [ $# -gt 0 ] && [ "$1" != "-File" ]; do shift; done
shift; shift   # -File <driver>
case "$FAKE_MODE" in
  ok)        for f in "$@"; do echo "PARSE OK $f (10 tokens)"; done; exit 0;;
  onebad)    code=0; for f in "$@"; do case "$f" in *bad*) echo "  line 5 col 3: broken"; echo "PARSE FAILED $f (1 errors)"; code=1;; *) echo "PARSE OK $f (10 tokens)";; esac; done; exit $code;;
  silent)    exit 0;;
  short)     echo "PARSE OK $1 (10 tokens)"; exit 0;;
  crash)     echo "Unhandled exception"; exit 3;;
  okbutexit) for f in "$@"; do echo "PARSE OK $f (10 tokens)"; done; exit 5;;
esac
FAKE
chmod +x "$TMP/fake-pwsh"
mkdir -p "$TMP/empty"; (cd "$TMP/empty" && git init -q .)
mkdir -p "$TMP/two"; (cd "$TMP/two" && git init -q . && : > a.ps1 && : > bad.ps1 && git add . > /dev/null 2>&1)

run() { # name expected_exit expected_text mode root [pwsh] [args...]
  local name="$1" want="$2" text="$3" mode="$4" root="$5" pw="${6:-$TMP/fake-pwsh}"; shift 6 2>/dev/null || shift $#
  local out rc
  out="$(FAKE_MODE="$mode" PWSH="$pw" CHECK_PS1_ROOT="$root" "$CHECK" "$@" 2>&1)"; rc=$?
  if [ "$rc" = "$want" ] && grep -qF -- "$text" <<<"$out"; then echo "ok    $name (exit $rc)"
  else echo "FAIL  $name: wanted exit $want and '$text', got exit $rc"; echo "$out" | sed 's/^/      /'; fail=1; fi
}

run "every file parses"                          0 "OK: 2 file(s) parse with no errors"        ok       "$TMP/two" "$TMP/fake-pwsh" a.ps1 c.ps1
run "one file does not parse"                    1 "FAILED: 1 of 2 file(s) do not parse"       onebad   "$TMP/two" "$TMP/fake-pwsh" a.ps1 bad.ps1
run "the failing file is named in the output"    1 "PARSE FAILED bad.ps1"                      onebad   "$TMP/two" "$TMP/fake-pwsh" a.ps1 bad.ps1
run "no .ps1 files at all is not a pass"         2 "no .ps1 files found"                       ok       "$TMP/empty" "$TMP/fake-pwsh"
run "no pwsh is not a pass"                      2 "no pwsh on this machine"                   ok       "$TMP/two" "$TMP/does-not-exist" a.ps1
run "a parser that reports nothing is not a pass" 2 "reported on 0 of 2 file(s)"               silent   "$TMP/two" "$TMP/fake-pwsh" a.ps1 c.ps1
run "a parser that reports on fewer files"       2 "reported on 1 of 2 file(s)"                short    "$TMP/two" "$TMP/fake-pwsh" a.ps1 c.ps1
run "a crashed pwsh is not a pass"               2 "NOT A PASS"                                crash    "$TMP/two" "$TMP/fake-pwsh" a.ps1
run "all OK but a non-zero exit is not a pass"   2 "pwsh exited 5"                             okbutexit "$TMP/two" "$TMP/fake-pwsh" a.ps1
run "with no arguments it lists tracked files"   1 "parsing 2 file(s)"                         onebad   "$TMP/two" "$TMP/fake-pwsh"

[ "$fail" = 0 ] && echo "all check-powershell-parse decisions as expected" || echo "SOME DECISIONS WERE WRONG"
exit "$fail"
