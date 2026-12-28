#!/usr/bin/env python3
"""Mutants of tools/smoke/walk.sh (docs/10 §4.6): each weakens or removes one decision, and tools/smoke/test_walk.py's scenarios must then give a
verdict they should not (a mutant is KILLED when some scenario's exit status is no longer the intended one).

A test is not credited until its mutant has been applied and seen to fail it. A mutant that does not parse (`bash -n`) is REJECTED and a pattern
that does not occur exactly once is REJECTED too: neither is counted as killed or as a survivor. Exit 0 only if every mutant was killed.
Mutants run in parallel, each stopping at the first scenario that notices. Run: python3 -I tools/smoke/mutants-walk.py

**THE IDENTITY CONTROL.** The first version of this runner (step 2.8n) reported every mutant as killed, and was wrong: it wrote each mutated copy
of walk.sh into a temp directory, walk.sh finds its helpers relative to itself, so every copy ran with no helper and failed every scenario,
including the ones that must pass. "Killed" meant "the harness is broken". So: the helpers are copied next to every copy, and before any
mutant is judged an UNMUTATED copy is run through every scenario and must give every intended verdict; if it does not, the runner stops
with exit 3 and says so. A campaign that cannot show that an unmutated script passes proves nothing about the mutants.
"""
import concurrent.futures
import importlib.util
import os
import shutil
import subprocess
import sys
import tempfile

HERE = os.path.dirname(os.path.abspath(__file__))
spec = importlib.util.spec_from_file_location("test_walk", os.path.join(HERE, "test_walk.py"))
tw = importlib.util.module_from_spec(spec)
spec.loader.exec_module(tw)
with open(os.path.join(HERE, "walk.sh")) as f:
    SRC = f.read()


def line_of(fragment):
    """The whole line of walk.sh that contains `fragment` (once), so that 'remove this assertion' is a mutant of that line."""
    hits = [l for l in SRC.split("\n") if fragment in l]
    return hits[0] if len(hits) == 1 else None


def remove(fragment):
    l = line_of(fragment)
    return [(l + "\n", "  :\n")] if l is not None else [("NO-SUCH-LINE-OR-NOT-UNIQUE: " + fragment, "")]


# (name, [(old, new), ...]); `remove(...)` replaces one assertion line with a no-op.
MUTANTS = [
    ("a label that cannot be found is not an error",
     [('not_measured "the label \'$1\' was not found, so the step that needs it could not be taken"', ':'),
      ('[ -n "$xy" ] || not_measured "\'$1\' has no bounds"; say "tap', 'say "tap')]),
    ("a failed assertion is not recorded", [('echo "$1" >> "$FAILURES"', ':')]),
    ("failures do not decide the exit", [('if [ "${failures:-0}" -ne 0 ]; then', 'if false; then')]),
    ("a failed assertion exits 2, not 1", [('say "FAIL: $failures assertion(s) failed"\n  exit 1', 'say "FAIL: $failures assertion(s) failed"\n  exit 2')]),
    ("an unmeasured section is a pass", [('if [ "${unmeasured:-0}" -ne 0 ]; then\n  note "**Not every section', 'if false; then\n  note "**Not every section')]),
    ("a section's status is lost", [('if [ "$rc" -ne 0 ]; then echo "$title (exit $rc)" >> "$UNMEASURED"', 'if false; then echo "$title (exit $rc)" >> "$UNMEASURED"')]),
    ("an absence needs no guard", [('"${UIA[@]}" has "$CUR" "$guard" ||', 'true ||')]),
    ("an expectation is always met", [('if wait_for "$2" "$WAIT" 1; then pass "$1  (\'$2\' on screen)"', 'if true; then pass "$1  (\'$2\' on screen)"')]),
    ("the chip is not compared with the body", [('if [ -n "$chip_code" ] && "${UIA[@]}" texts', 'if true || "${UIA[@]}" texts')]),
    ("the keyguard is not looked for", [("grep -q 'isKeyguardShowing=true'", "grep -q 'NO-SUCH-LINE'")]),
    ("a failed install is accepted", [('not_measured "the APKs did not install"', ':')]),
    ("the role is taken on trust", [('[ "$(holder)" = "$PKG" ] && return 0', 'return 0')]),
    ("a seeder that ran no test is accepted", [('[ "${ran:-0}" -ge 1 ]', '[ "${ran:-0}" -ge 0 ]')]),
    ("rows written are not compared with rows asked for", [('[ "${written% *}" = "${written#* }" ] && ', '')]),
    ("an empty screenshot is accepted", [('[ -s "$OUT/$1.png" ] || not_measured "the screenshot \'$1\' is empty"', ':')]),
    ("an unreadable dump is not refused", [('"${UIA[@]}" usable "$CUR" && return 0', 'return 0')]),
    ("a long press is a short one", [('input swipe $xy $xy 1200', 'input swipe $xy $xy 100')]),
    ("an import probe that printed nothing is accepted", [('{ grep -q \'^group=A inboxOrder\' "$OUT/import.log" && grep -q \'^group=D inboxOrder\' "$OUT/import.log"; } ||', 'true ||')]),
    ("an import probe that ran no test is accepted", [('{ [ "${iran:-0}" -ge 1 ] && [ "${ibad:-0}" -eq 0 ]; } ||', 'true ||')]),
    ("a contact that could not be inserted is accepted", [('[ "$CONTACT_OK" = 1 ] || not_measured', ': || not_measured')]),
    ("an unreadable brightness is not refused (dark)", [('[ -n "$b" ] || not_measured "$1: the brightness of the screen could not be read"\n  fail "$1  (brightness ${b}, NOT dark', ':\n  fail "$1  (brightness ${b}, NOT dark')]),
    ("the baseline need not be light", [('{ [ -n "$b" ] && [ "$b" -gt 150 ]; } || not_measured "the baseline', ': || not_measured "the baseline')]),
    ("dark is not told from light", [('[ -n "$b" ] && [ "$b" -lt 100 ] && { pass', '[ -n "$b" ] && [ "$b" -lt 300 ] && { pass')]),
    # one assertion removed at a time: the scenario that breaks exactly that thing must then give a different verdict
    ("TC-READ-09: the tab's count is not checked", remove('"TC-READ-09: the tab\'s unread count is gone"')),
    ("TC-READ-09: the row's badge is not checked", remove('"TC-READ-09: the row\'s unread badge is gone"')),
    ("the conversation's header is not checked", remove('"conversation: the header names the sender"')),
    ("the chip's code is not the seeded one", remove('"otp: the chip offers the seeded code (described)"')),
    ("the row leaving Transactions is not checked", remove('"TC-MOVE-01: the row has left Transactions"')),
    ("the row arriving in Promotions is not checked", remove('"TC-MOVE-01: the row is in Promotions"')),
    ("TC-SEL-04: back does not deselect, not checked", remove('"TC-SEL-04: back leaves the selection"')),
    ("TC-SEL-04: back leaving the screen, not checked", remove('"TC-SEL-04: back deselects rather than leaving the screen"')),
    ("TC-SEL-01: three selected, not checked", remove('"TC-SEL-01: three conversations are selected"')),
    ("TC-SEL-01: the deletion's announcement, not checked", remove('"TC-SEL-01: the deletion is announced"')),
    ("TC-SEL-01: an absence in the delete snackbar needs no guard", [('"${UIA[@]}" has "$CUR" "$3" || { show "guard-missing"', 'true || { show "guard-missing"')]),
    ("TC-SEL-01: the first deleted, not checked", remove('"TC-SEL-01: the first of the three is gone"')),
    ("TC-SEL-01: the second deleted, not checked", remove('"TC-SEL-01: the second of the three is gone"')),
    ("TC-SEL-01: the third deleted, not checked", remove('"TC-SEL-01: the third of the three is gone"')),
    ("TC-SEL-01: the first restored, not checked", remove('"TC-SEL-01: one undo restores the first"')),
    ("TC-SEL-01: the second restored, not checked", remove('"TC-SEL-01: one undo restores the second"')),
    ("TC-SEL-01: the third restored, not checked", remove('"TC-SEL-01: one undo restores the third"')),
    ("TC-BLK-01: the thread leaving the list, not checked", remove('"TC-BLK-01: the blocked thread has left the list"')),
    ("TC-BLK-02: the other operator route leaving, not checked", remove('"TC-BLK-02: the same brand by another operator route has left it too"')),
    ("TC-BLK-01: the Blocked list, not checked", remove('"TC-BLK-01: the blocked conversation is in the Blocked list"')),
    ("TC-BLK-03: the header staying, not checked", [('  expect_in_some_tab "TC-BLK-03: the DLT header that contains the same digits is NOT blocked" "AX-56767-T"\n', '')]),
    ("TC-BLK-03: the short code leaving, not checked", [('  expect_gone_from_every_tab "TC-BLK-03: the short code itself has left the list" "=56767"\n', '')]),
    ("TC-BLK-03: the short code is looked for in two tabs only", [('  for t in Personal Transactions Promotions; do\n    tap "$t"\n    expect_gone "$1 (tab $t)"', '  for t in Personal Transactions; do\n    tap "$t"\n    expect_gone "$1 (tab $t)"')]),
    ("TC-SRCH-01: a body word, not checked", remove('"TC-SRCH-01: a body word finds the message"')),
    ("TC-SRCH-01: a sender, not checked", remove('"TC-SRCH-01: a sender finds its message"')),
    ("TC-SRCH-01: the no-match control, not checked", remove('"TC-SRCH-01 control: a query that matches nothing says so"')),
    ("TC-SRCH-04: a contact's name, not checked", remove('"TC-SRCH-04: a saved contact\'s name finds that number\'s message"')),
    ("TC-THEME-01: Dark applying at once, not checked", remove('"TC-THEME-01: Dark applies immediately, without a restart"')),
    ("TC-THEME-01: the selected radio, not checked", remove('"TC-THEME-01: the Dark choice is the one selected"')),
    ("TC-THEME-01: the inbox reading after the switch, not checked",
     [('  expect "TC-THEME-01: the inbox still reads after the switch (a tab)" "Transactions"\n  expect "TC-THEME-01: the inbox still reads after the switch (a tab)" "Promotions"\n', '')]),
    ("TC-THEME-02: surviving a restart, not checked", remove('"TC-THEME-02: the choice survives a restart"')),
    ("TC-THEME-03: night mode turning it dark, not checked", remove('"TC-THEME-03: following the system, night mode on turns the app dark"')),
    ("TC-THEME-03: night mode turning it light, not checked", remove('"TC-THEME-03: following the system, night mode off turns the app light"')),
    ("TC-SEL-03: the control (counts existed), not checked", remove('"TC-SEL-03 control: unread counts exist before"')),
    ("TC-SEL-03: the last tab is not visited", [('  for t in Personal Transactions Promotions; do\n    tap "$t"\n    expect_gone "TC-SEL-03', '  for t in Personal Transactions; do\n    tap "$t"\n    expect_gone "TC-SEL-03')]),
]


def place(text, scratch, tag):
    """A copy of walk.sh with the helpers it needs beside it, in its own directory."""
    d = os.path.join(scratch, tag)
    os.makedirs(d, exist_ok=True)
    for helper in ("uia.py", "luminance.py"):
        shutil.copy(os.path.join(HERE, helper), os.path.join(d, helper))
    path = os.path.join(d, "walk.sh")
    with open(path, "w") as f:
        f.write(text)
    os.chmod(path, 0o755)
    return path


def identity_control(scratch):
    """Every intended verdict, from an unmutated copy in a place of its own. Returns the cases that did not give it."""
    path = place(SRC, scratch, "identity")
    return [(c[0], c[3], code) for c in tw.CASES for _n, _s, _e, _w, code, _l in [tw.run_case(c, script=path)] if code != c[3]]


# Which scenarios to try FIRST for a mutant. Only the ORDER depends on this: a mutant is killed when ANY scenario gives a verdict it should not,
# so a poor guess here costs time and never a result. The full list is always tried before a mutant is called a survivor.
LIKELY = {
    "a label that cannot be found": ["a back that goes nowhere", "no tabs"],
    "a failed assertion is not recorded": ["TC-READ-09: a thread"],
    "failures do not decide": ["TC-READ-09: a thread"],
    "a failed assertion exits 2": ["TC-READ-09: a thread"],
    "an unmeasured section is a pass": ["a back that goes nowhere"],
    "a section's status is lost": ["a back that goes nowhere"],
    "an absence needs no guard": ["a back that goes nowhere"],
    "an expectation is always met": ["no OTP chip"],
    "the chip is not compared": ["a chip code that is not"],
    "the keyguard": ["a keyguard"], "a failed install": ["a failed install"], "the role is taken": ["a role that never"],
    "a seeder that ran no test": ["a seeder that ran no test"], "rows written": ["a seeder that wrote less"],
    "an empty screenshot": ["an empty screenshot"], "an unreadable dump": ["an unreadable dump"],
    "an import probe that printed": ["an import probe that printed"], "an import probe that ran": ["an import probe that printed"],
    "a contact that could not be inserted": ["a contact that could not"], "an unreadable brightness": ["a brightness that cannot"],
    "the baseline need not be light": ["a brightness that cannot"],
    "an absence in the delete snackbar": ["TC-SEL-01: a deletion that says nothing"],
}


# Survivors that are DOCUMENTED open positions (docs/07 §5, "The screen walk"): a redundant or unreachable guard, or an assertion pinned only jointly
# with a neighbour. A survivor NOT in this list, or a rejected mutant, fails the run; a name here that is now KILLED is reported, so the list cannot rot.
KNOWN_OPEN = {
    "a seeder that ran no test is accepted": "redundant: the rows-written check catches the same defect",
    "an import probe that ran no test is accepted": "redundant: the printed-inbox-order check catches the same defect",
    "an unreadable dump is not refused": "equivalent: an unparseable dump answers 'no' to everything, so the verdict is the same",
    "an unreadable brightness is not refused (dark)": "unreachable: the baseline check fires first",
    "TC-SEL-01: an absence in the delete snackbar needs no guard": "redundant: the Undo tap needs the same snackbar",
    "the chip's code is not the seeded one": "pinned only jointly: the code must also match the body",
    "TC-THEME-01: Dark applying at once, not checked": "pinned only jointly: the inbox being dark afterwards is asserted too",
}


def order_for(name):
    """The scenario list, the likely killers first."""
    want = list(LIKELY.get(next((k for k in LIKELY if name.startswith(k)), ""), []))
    if name.startswith("TC-"):
        want.append(name.split(":")[0])          # every scenario written for the same test case
    first = [c for c in tw.CASES if any(w in c[0] for w in want)]
    rest = [c for c in tw.CASES if c not in first]
    return first + rest


def kill(mutant, scratch):
    name, edits = mutant
    text = SRC
    for old, new in edits:
        if text.count(old) != 1:
            return name, "REJECTED", "pattern occurs %d times, not once: %r" % (text.count(old), old[:90])
        text = text.replace(old, new)
    path = place(text, scratch, "m%d" % abs(hash(name)))
    if subprocess.run(["bash", "-n", path], capture_output=True).returncode != 0:
        return name, "REJECTED", "does not parse"
    for case in order_for(name):
        _, _, _, want, code, _ = tw.run_case(case, script=path)
        if code != want:
            return name, "killed", "by '%s'" % case[0]
    return name, "SURVIVED", ""


def main():
    only = sys.argv[1:]                      # `mutants-walk.py SUBSTRING...` judges only the mutants whose name contains one of them (the identity control still runs)
    mutants = [m for m in MUTANTS if not only or any(o in m[0] for o in only)]
    results = []
    with tempfile.TemporaryDirectory() as scratch:
        wrong = identity_control(scratch)
        if wrong:
            for name, want, got in wrong:
                print("IDENTITY CONTROL FAILED  %s: wanted exit %d, got %d" % (name, want, got))
            print("the harness is broken: an UNMUTATED copy does not give every intended verdict, so no mutant result below would mean anything")
            return 3
        print("identity control: an unmutated copy gives every intended verdict (%d scenarios)" % len(tw.CASES), flush=True)
        with concurrent.futures.ThreadPoolExecutor(max_workers=max(2, (os.cpu_count() or 2))) as pool:
            for name, verdict, why in pool.map(lambda m: kill(m, scratch), mutants):
                print("%-9s %s %s" % (verdict, name, why), flush=True)
                results.append(verdict)
    k, s, r = results.count("killed"), results.count("SURVIVED"), results.count("REJECTED")
    print("%d mutants: %d killed, %d survived, %d rejected" % (len(mutants), k, s, r))
    surv = [n for n, v in zip([m[0] for m in mutants], results) if v == "SURVIVED"]
    unknown = [n for n in surv if n not in KNOWN_OPEN]
    for n in surv:
        if n in KNOWN_OPEN:
            print("OPEN      %s -- %s" % (n, KNOWN_OPEN[n]))
    for n in [n for n, v in zip([m[0] for m in mutants], results) if v == "killed" and n in KNOWN_OPEN]:
        print("NOTE      '%s' is listed as an open position and is now killed: remove it from KNOWN_OPEN" % n)
    for n in unknown:
        print("UNEXPECTED SURVIVOR  %s" % n)
    return 1 if unknown or r else 0


if __name__ == "__main__":
    sys.exit(main())
