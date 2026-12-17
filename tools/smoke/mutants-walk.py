#!/usr/bin/env python3
"""Mutants of tools/smoke/walk.sh (docs/10 §4.6): each weakens one decision, and tools/smoke/test_walk.py must then FAIL.

A test is not credited until its mutant has been applied and seen to fail it. A mutant that does not parse (`bash -n`) is rejected and
reported as REJECTED, never counted as killed or as a survivor, and a pattern that does not occur exactly once is REJECTED too.
Exit 0 only if every mutant was killed. Run: python3 -I tools/smoke/mutants-walk.py
"""
import os
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(HERE, "walk.sh")) as f:
    SRC = f.read()

# (name, [(old, new), ...])
MUTANTS = [
    ("a label that cannot be found is not an error",
     [('not_measured "the label \'$1\' was not found, so the step that needs it could not be taken"', ':'),
      ('[ -n "$xy" ] || not_measured "\'$1\' has no bounds"; say "tap', 'say "tap')]),
    ("a failed assertion is not counted", [('failures=$((failures + 1))', ':')]),
    ("failures do not decide the exit", [('if [ "$failures" -ne 0 ]; then', 'if false; then')]),
    ("a failed assertion exits 2, not 1", [('say "FAIL: $failures assertion(s) failed"\n  exit 1', 'say "FAIL: $failures assertion(s) failed"\n  exit 2')]),
    ("an absence needs no guard", [('"${UIA[@]}" has "$CUR" "$guard" ||', 'true ||')]),
    ("an expectation is always met", [('if wait_for "$2"; then pass', 'if true; then pass')]),
    ("the chip is not compared with the body", [('if [ -n "$chip_code" ] && "${UIA[@]}" texts', 'if true || "${UIA[@]}" texts')]),
    ("the keyguard is not looked for", [("grep -q 'isKeyguardShowing=true'", "grep -q 'NO-SUCH-LINE'")]),
    ("a failed install is accepted", [('not_measured "the APKs did not install"', ':')]),
    ("the role is taken on trust", [('[ "$(holder)" = "$PKG" ] && return 0', 'return 0')]),
    ("a seeder that ran no test is accepted", [('[ "${ran:-0}" -ge 1 ]', '[ "${ran:-0}" -ge 0 ]')]),
    ("rows written are not compared with rows asked for", [('[ "${written% *}" = "${written#* }" ] && ', '')]),
    ("a first scan that never finished is accepted", [('wait_for "Transactions, 4 unread" "$SCAN_WAIT" ||', 'true ||')]),
    ("an empty screenshot is accepted", [('[ -s "$OUT/$1.png" ] || not_measured "the screenshot \'$1\' is empty"', ':')]),
    ("a long press is a short one", [('input swipe $xy $xy 1200', 'input swipe $xy $xy 100')]),
    ("the tab's unread count is not checked", [('"TC-READ-09: the tab\'s unread count is gone" "Personal, 1 unread"', '"TC-READ-09: the tab\'s unread count is gone" "Personal, 9 unread"')]),
    ("the row's unread badge is not checked", [('"TC-READ-09: the row\'s unread badge is gone" "3 unread messages"', '"TC-READ-09: the row\'s unread badge is gone" "9 unread messages"')]),
    ("the row leaving Transactions is not checked", [('"move: the row has left Transactions" "VM-TESTBK"', '"move: the row has left Transactions" "VM-NOSUCH"')]),
    ("the row arriving in Promotions is not checked", [('expect "move: the row is in Promotions" "VM-TESTBK"', 'expect "move: the row is in Promotions" "Promotions"')]),
    ("the chip's code is not the seeded one", [('expect "otp: the chip offers the seeded code (described)" "Copy code 483921"', 'expect "otp: the chip offers the seeded code (described)" "Copy code"')]),
    ("the conversation's header is not checked", [('expect "conversation: the header names the sender" "+919000000001"', 'expect "conversation: the header names the sender" "+91"')]),
    ("an import probe that printed nothing is accepted", [('{ grep -q \'^group=A inboxOrder\' "$OUT/import.log" && grep -q \'^group=D inboxOrder\' "$OUT/import.log"; } ||', 'true ||')]),
    ("an import probe that ran no test is accepted", [('{ [ "${iran:-0}" -ge 1 ] && [ "${ibad:-0}" -eq 0 ]; } ||', 'true ||')]),
    ("an unreadable dump is not retried or refused", [('"${UIA[@]}" usable "$CUR" && return 0', 'return 0')]),
]


def main() -> int:
    survivors = rejected = 0
    with tempfile.TemporaryDirectory() as tmp:
        for name, edits in MUTANTS:
            text, ok = SRC, True
            for old, new in edits:
                if text.count(old) != 1:
                    print(f"REJECTED  {name}: pattern occurs {text.count(old)} times, not once: {old[:70]!r}")
                    ok = False
                    break
                text = text.replace(old, new)
            if not ok:
                rejected += 1
                continue
            path = os.path.join(tmp, "walk.sh")
            with open(path, "w") as f:
                f.write(text)
            os.chmod(path, 0o755)
            if subprocess.run(["bash", "-n", path]).returncode != 0:
                print(f"REJECTED  {name}: does not parse")
                rejected += 1
                continue
            r = subprocess.run([sys.executable, "-I", os.path.join(HERE, "test_walk.py")], env={**os.environ, "WALK_SCRIPT": path},
                               capture_output=True, text=True)
            if r.returncode != 0:
                print(f"killed    {name}", flush=True)
            else:
                print(f"SURVIVED  {name}", flush=True)
                survivors += 1
    print(f"{len(MUTANTS)} mutants: {len(MUTANTS) - survivors - rejected} killed, {survivors} survived, {rejected} rejected")
    return 1 if survivors or rejected else 0


sys.exit(main())
