#!/usr/bin/env python3
"""Tests tools/smoke/walk.sh's verdicts against a fake `adb` that behaves like a small app (docs/07 §5, step 2.8n), and tools/smoke/uia.py.

The fake keeps a state (tab, screen, whether the thread was read, whether the move happened) and answers `uiautomator dump` with the
screen that state is. A tap is resolved against the bounds of the dump it last served, like a real one. Scenarios break the "app" in
one way each, and the verdict walk.sh gives must be the one for that break: 1 when a screen was reached and showed the wrong thing, 2
when something the walk had to tap was not there, 0 only when nothing is wrong.

Run: python3 -I tools/smoke/test_walk.py   (no emulator needed). WALK_SCRIPT=path runs the tests against another copy of the script
(tools/smoke/mutants-walk.py does that, to see that each mutant is killed).
"""
import json
import os
import stat
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
WALK = os.environ.get("WALK_SCRIPT", os.path.join(HERE, "walk.sh"))
UIA = os.path.join(HERE, "uia.py")

FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, re, sys
S = os.environ["FAKE_STATE"]
SC = os.environ.get("FAKE_SCENARIO", "ok")
st = json.load(open(S)) if os.path.exists(S) else {"mode": "none", "tab": "personal", "read_a": False, "moved": False, "snack": False}
def save(): json.dump(st, open(S, "w"))

def tab_read(): return st["read_a"] and SC not in ("badge_stays", "tab_count_stays")
def row_read(): return st["read_a"] and SC not in ("badge_stays", "row_badge_stays")

def screen():
    n = []  # (text, desc)
    if st["mode"] == "none":
        return [("", "")]
    if st["mode"] == "conv_a":
        # In the real dump a bubble is a content-description, "Received: <body>, <time>", not a text node.
        n = [("+919000000001", ""), ("", "Received: Hey, it is me, 3:58 PM"), ("", "Received: Are we still on for tomorrow?, 4:00 PM")]
        if SC != "conv_missing_body": n.insert(2, ("", "Received: I can bring the documents, 3:59 PM"))
        return n
    if st["mode"] == "conv_otp":
        n = [("AD-OTPDMO", ""), ("", "Received: 483921 is your OTP for login to DemoApp. Valid for 10 minutes., 3:45 PM")]
        if SC == "body_differs": n[1] = ("", "Received: 999999 is your OTP for login to DemoApp. Valid for 10 minutes., 3:45 PM")
        if SC == "chip_mismatch": n += [("Copy 111111", "Copy code 111111")]
        elif SC != "no_chip": n += [("Copy 483921", "Copy code 483921")]
        return n
    if SC == "no_tabs":
        tabs = []
    else:
        p = "Personal" if tab_read() else "Personal, 1 unread"
        t = "Transactions" if SC == "scan_never" else ("Transactions, 3 unread" if st["moved"] else "Transactions, 4 unread")
        pr = "Promotions, 2 unread" if st["moved"] else "Promotions, 1 unread"
        tabs = [("", p), ("Personal", ""), ("", t), ("Transactions", ""), ("", pr), ("Promotions", "")]
    rows = []
    if st["tab"] == "personal":
        rows = [("+919000000001", ""), ("Hey, it is me", "")]
        if not row_read(): rows.append(("", "3 unread messages"))
        rows += [("+919000000002", ""), ("Call me when you are free", "")]
    elif st["tab"] == "trans":
        rows = [("VM-LONGCO", ""), ("Demo Business Agent", "")]
        if SC != "no_row": rows.append(("AD-OTPDMO", ""))
        if not st["moved"]: rows.append(("VM-TESTBK", ""))
    else:
        rows = [("BZ-SHOPLY", "")] + ([("VM-TESTBK", "")] if st["moved"] and SC != "move_lost" else [])
    extra = []
    if st["mode"] == "selection": extra = [("", "Leave selection"), ("", "More actions")]
    if st["mode"] == "menu": extra = [("Move to Personal", ""), ("Move to Promotions", "")]
    if st["snack"]: extra.append(("Moved to Promotions", ""))
    return extra + tabs + rows

def xml():
    out = ['<?xml version="1.0"?><hierarchy>']
    for i, (t, d) in enumerate(screen()):
        out.append('<node text="%s" content-desc="%s" bounds="[0,%d][1000,%d]"/>' % (t.replace("&", "&amp;"), d, i * 100, i * 100 + 90))
    out.append("</hierarchy>")
    return "".join(out)

def label_at(y):
    for i, (t, d) in enumerate(screen()):
        if i * 100 <= y <= i * 100 + 90: return d or t
    return ""

a = sys.argv[1:]
cmd = a[0] if a else ""
if cmd == "uninstall": sys.exit(0)
if cmd == "install":
    if os.environ.get("FAKE_INSTALL") == "bad": print("INSTALL_FAILED"); sys.exit(1)
    print("Success"); sys.exit(0)
if cmd == "logcat":
    if "IMPORTORDER:I" in a:
        if os.environ.get("FAKE_IMPORT") != "none":
            print("I/IMPORTORDER: group=A inboxOrder=A3,A2,A1 dateOrder=A3,A2,A1 matches=true")
            print("I/IMPORTORDER: group=D inboxOrder=D1,D2,D3 dateOrder=D3,D2,D1 matches=false")
        sys.exit(0)
    if "SEED:I" in a:
        w = os.environ.get("FAKE_SEED", "ok")
        print("I/SEED: phase=initial rowsBefore=0 rowsAfter=28 rowsWritten=%s expected=%s" % (("28", "28") if w == "ok" else ("20", "28") if w == "short" else ("0", "0")))
    sys.exit(0)
if cmd == "exec-out":
    if os.environ.get("FAKE_SHOT") != "empty": sys.stdout.write("PNG")
    sys.exit(0)
line = " ".join(a[1:]) if cmd == "shell" else ""
if "get-role-holders" in line: print(os.environ.get("FAKE_HOLDER", "app.smsorganizer.debug"))
elif "pm list instrumentation" in line: print("instrumentation:app.smsorganizer.debug.test/androidx.test.runner.AndroidJUnitRunner (target=app.smsorganizer.debug)")
elif "am instrument" in line:
    w = os.environ.get("FAKE_SEED", "ok")
    if w != "zero_tests":
        print("INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: test=seed\nINSTRUMENTATION_STATUS_CODE: 1")
        print("INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: test=seed\nINSTRUMENTATION_STATUS_CODE: 0")
elif "am start" in line: st.update(mode="inbox", tab="personal"); save()
elif "dumpsys window" in line:
    print("mCurrentFocus=Window{x u0 app.smsorganizer.debug/app.smsorganizer.MainActivity}")
    if SC == "keyguard": print("isKeyguardShowing=true")
elif "cat /sdcard/walk-ui.xml" in line:
    if SC == "unreadable": print("")
    else: print(xml())
elif "input keyevent KEYCODE_BACK" in line:
    if st["mode"] in ("conv_a", "conv_otp"):
        if st["mode"] == "conv_a": st["read_a"] = True
        if SC != "back_stays": st["mode"] = "inbox"
    elif st["mode"] in ("selection", "menu"): st["mode"] = "inbox"
    save()
elif line.startswith("input tap"):
    y = int(line.split()[3]); lab = label_at(y)
    if st["mode"] == "inbox":
        if lab.startswith("Personal"): st["tab"] = "personal"
        elif lab.startswith("Transactions"): st["tab"] = "trans"
        elif lab.startswith("Promotions"): st["tab"] = "promo"
        elif lab == "+919000000001": st["mode"] = "conv_a"
        elif lab == "AD-OTPDMO": st["mode"] = "conv_otp"
    elif st["mode"] == "selection" and lab == "More actions": st["mode"] = "menu"
    elif st["mode"] == "menu" and lab == "Move to Promotions":
        st["mode"] = "inbox"; st["snack"] = True; st["moved"] = SC != "move_noop"
    save()
elif line.startswith("input swipe"):
    p = line.split()
    if p[2] == p[4] and p[3] == p[5] and int(p[6]) >= 500 and label_at(int(p[3])) == "VM-TESTBK" and st["mode"] == "inbox":
        st["mode"] = "selection"; save()
sys.exit(0)
'''


def run_walk(scenario="ok", **env):
    with tempfile.TemporaryDirectory() as tmp:
        adb = os.path.join(tmp, "adb")
        with open(adb, "w") as f:
            f.write(FAKE_ADB)
        os.chmod(adb, os.stat(adb).st_mode | stat.S_IEXEC)
        e = {**os.environ, "PATH": tmp + os.pathsep + os.environ["PATH"], "FAKE_STATE": os.path.join(tmp, "state.json"),
             "FAKE_SCENARIO": scenario, "SMOKE_OUT_DIR": os.path.join(tmp, "out"), "WALK_WAIT": "0", "WALK_SCAN_WAIT": "0",
             "WALK_POLL": "0", "WALK_SETTLE": "0", "WALK_ROLE_ATTEMPTS": "2", "WALK_ROLE_POLL": "0"}
        e.update(env)
        r = subprocess.run(["bash", WALK, "/dev/null", "/dev/null"], env=e, capture_output=True, text=True, timeout=300)
        report = os.path.join(tmp, "out", "walk", "walk-report.md")
        text = ""
        if os.path.exists(report):
            with open(report) as f:
                text = f.read()
        return r.returncode, r.stdout + r.stderr, text


class Verdicts(unittest.TestCase):
    def check(self, want, scenario="ok", **env):
        code, log, _ = run_walk(scenario, **env)
        self.assertEqual(code, want, "scenario %s %s: wanted exit %d, got %d\n%s" % (scenario, env, want, code, log[-2500:]))

    # a screen was reached and showed the wrong thing: 1
    def test_everything_right_is_0(self): self.check(0)
    def test_badge_that_does_not_clear_is_1(self): self.check(1, "badge_stays")
    def test_missing_message_is_1(self): self.check(1, "conv_missing_body")
    def test_no_chip_is_1(self): self.check(1, "no_chip")
    def test_chip_offering_another_code_is_1(self): self.check(1, "chip_mismatch")
    def test_move_that_does_not_move_is_1(self): self.check(1, "move_noop")
    def test_move_that_loses_the_row_is_1(self): self.check(1, "move_lost")
    def test_tab_count_that_stays_is_1(self): self.check(1, "tab_count_stays")
    def test_row_badge_that_stays_is_1(self): self.check(1, "row_badge_stays")
    def test_chip_that_does_not_match_the_body_is_1(self): self.check(1, "body_differs")

    # an absence on the wrong screen is not an absence: back that goes nowhere must not read as "the badge is gone"
    def test_back_that_goes_nowhere_is_2(self): self.check(2, "back_stays")

    # something the walk had to tap was not there, or nothing could be measured: 2, never 0
    def test_missing_row_is_2(self): self.check(2, "no_row")
    def test_missing_tabs_is_2(self): self.check(2, "no_tabs")
    def test_first_scan_that_never_finished_is_2(self): self.check(2, "scan_never")
    def test_keyguard_is_2(self): self.check(2, "keyguard")
    def test_unreadable_dump_is_2(self): self.check(2, "unreadable")
    def test_failed_install_is_2(self): self.check(2, FAKE_INSTALL="bad")
    def test_role_that_never_moves_is_2(self): self.check(2, FAKE_HOLDER="com.android.messaging")
    def test_seeder_that_ran_no_test_is_2(self): self.check(2, FAKE_SEED="zero_tests")
    def test_seeder_that_wrote_less_is_2(self): self.check(2, FAKE_SEED="short")
    def test_seeder_that_wrote_nothing_is_2(self): self.check(2, FAKE_SEED="zero")
    def test_empty_screenshot_is_2(self): self.check(2, FAKE_SHOT="empty")
    def test_import_probe_that_printed_nothing_is_2(self): self.check(2, FAKE_IMPORT="none")

    def test_the_log_carries_the_evidence(self):
        code, log, report = run_walk("ok")
        self.assertEqual(code, 0)
        for needle in ("PASS  TC-READ-09: the tab's unread count is gone", "Copy code 483921", "PASS  move: the row is in Promotions"):
            self.assertIn(needle, log, "the job log must carry the evidence itself: %r" % needle)
        self.assertIn("d:Received: Hey, it is me, 3:58 PM", log)
        self.assertIn("group=D inboxOrder=D1,D2,D3", log, "the import probe's lines are in the log too")

    def test_a_failure_prints_what_was_on_screen(self):
        _, log, _ = run_walk("badge_stays")
        self.assertIn("FAIL  TC-READ-09", log)
        self.assertIn("3 unread messages", log)


class Uia(unittest.TestCase):
    def dump(self, body):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        f.write('<hierarchy><node text="%s" content-desc="%s" bounds="%s"/></hierarchy>' % body); f.close()
        self.addCleanup(os.unlink, f.name)
        return f.name

    def q(self, *args): return subprocess.run([sys.executable, "-I", UIA, *args], capture_output=True, text=True)

    def test_has_matches_text_or_description(self):
        f = self.dump(("Personal", "Personal, 1 unread", "[0,0][10,10]"))
        self.assertEqual(self.q("has", f, "1 unread").returncode, 0)
        self.assertEqual(self.q("has", f, "Personal").returncode, 0)
        self.assertEqual(self.q("has", f, "Transactions").returncode, 1)

    def test_centre_prefers_an_exact_match(self):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        f.write('<hierarchy><node text="" content-desc="Promotions, 1 unread" bounds="[0,0][100,100]"/>'
                '<node text="Promotions" content-desc="" bounds="[200,200][300,300]"/></hierarchy>'); f.close()
        self.addCleanup(os.unlink, f.name)
        self.assertEqual(self.q("centre", f.name, "Promotions").stdout.strip(), "250 250")

    def test_a_dump_that_is_not_xml_answers_no_to_everything(self):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False); f.write("ERROR: null root node"); f.close()
        self.addCleanup(os.unlink, f.name)
        self.assertEqual(self.q("usable", f.name).returncode, 1)
        self.assertEqual(self.q("has", f.name, "anything").returncode, 1)

    def test_an_empty_needle_is_an_error_not_a_match(self):
        f = self.dump(("x", "", "[0,0][1,1]"))
        self.assertEqual(self.q("has", f, "").returncode, 2)

    def test_amp_is_read_as_an_ampersand(self):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        f.write('<hierarchy><node text="T&amp;C apply" content-desc="" bounds="[0,0][2,2]"/></hierarchy>'); f.close()
        self.addCleanup(os.unlink, f.name)
        self.assertEqual(self.q("has", f.name, "T&C").returncode, 0)


if __name__ == "__main__":
    unittest.main(verbosity=1)
