#!/usr/bin/env python3
"""Tests tools/smoke/walk.sh's verdicts against a fake `adb` that behaves like a small app (docs/07 §5, steps 2.8n and 2.8o), and
tools/smoke/uia.py and luminance.py.

The fake keeps a state (screen, tab, selection, what is blocked, moved, deleted, the search text, the theme) and answers `uiautomator dump` with
the screen that state is, in the SHAPE the real app's dumps were seen to have in CI (a message bubble is a content-description, a tab is a
description plus a text, a row's badge is a description plus a text). A tap is resolved against the bounds of what was last served, like a
real one. Each scenario breaks the "app" in one way, and the verdict walk.sh gives must be the one for that break: 1 when a screen was reached
and showed the wrong thing, 2 when something the walk had to tap was not there, 0 only when nothing is wrong.

**The fake was written by the same hand as the script, from the same beliefs**: it confirms the author's picture and nothing more. It was wrong
once already (2.8n: bubbles are descriptions) and the first run against the real app corrected it; treat a green here as "the script decides
as intended", never as "the app is right".

Run: python3 -I tools/smoke/test_walk.py   (no emulator needed; scenarios run in parallel). WALK_SCRIPT=path runs it against another copy of
the script (tools/smoke/mutants-walk.py does that, to see that each mutant is killed).
"""
import concurrent.futures
import os
import runpy
import stat
import struct
import subprocess
import sys
import tempfile
import unittest

HERE = os.path.dirname(os.path.abspath(__file__))
WALK = os.environ.get("WALK_SCRIPT", os.path.join(HERE, "walk.sh"))
UIA = os.path.join(HERE, "uia.py")
LUM = os.path.join(HERE, "luminance.py")

FAKE_ADB = r'''#!/usr/bin/env python3
import json, os, struct, sys
S = os.environ["FAKE_STATE"]
SC = os.environ.get("FAKE_SCENARIO", "ok").split(",")
def sc(name): return name in SC
SHORT = {"longco": "VM-LONGCO", "agent": "Demo Business Agent", "otp": "AD-OTPDMO"}
def kept(prefix): return [SHORT[x.split(":")[1]] for x in SC if x.startswith(prefix + ":")]

# name, tab, unread messages, preview text, block kind/value
T = [
    ("+919000000001", "personal", 3, "Hey, it is me", ("N", "9000000001")),
    ("+919000000002", "personal", 0, "Call me when you are free", ("N", "9000000002")),
    ("VM-LONGCO", "trans", 2, "Statement notice 20 of 20", ("B", "LONGCO")),
    ("Demo Business Agent", "trans", 1, "Your demo parcel is out for delivery", ("O", "agent")),
    ("AD-OTPDMO", "trans", 1, "483921 is your OTP for login", ("B", "OTPDMO")),
    ("VM-TESTBK", "trans", 2, "Rs.1,200.00 credited", ("B", "TESTBK")),
    ("VM-BLKTST", "trans", 1, "Rs.300.00 debited", ("B", "BLKTST")),
    ("AX-BLKTST", "trans", 1, "Rs.300.00 debited", ("B", "BLKTST")),
    ("AX-56767-T", "trans", 1, "Rs.300.00 debited", ("B", "56767")),
    ("BZ-SHOPLY", "promo", 1, "Big sale at Shoply", ("B", "SHOPLY")),
    ("56767", "promo", 1, "Big sale at Shoply", ("N", "56767")),
]
BODIES = {"Hey, it is me": "+919000000001", "Statement notice 1 of 20": "VM-LONGCO", "Big sale at Shoply": "BZ-SHOPLY"}
st = json.load(open(S)) if os.path.exists(S) else dict(
    mode="none", tab="personal", conv="", sel=[], sel_on=False, menu="", snack="", deleted=[], blocked=[], moved={}, read=[],
    q="", focus=False, theme="dark" if "starts_dark" in SC else "light", applied="dark" if "starts_dark" in SC else "light",
    night="auto", raw=False, contact=False, allread="all_read_at_start" in SC)
def save(): json.dump(st, open(S, "w"))

def key_of(name):
    k = [t[4] for t in T if t[0] == name][0]
    if sc("block_conflates") and k[0] in "NB": return ("X", k[1])      # a number and a brand with the same digits are one sender
    if sc("block_one_route") and k[0] == "B": return ("B", name)       # the brand is blocked by its full header, not by brand
    return k
def visible():
    out = []
    for t in T:
        hidden = key_of(t[0]) in [key_of(b) for b in st["blocked"]]
        if sc("block_keeps_self") and t[0] == "VM-BLKTST": hidden = False      # the blocked thread itself stays, its other route goes
        if sc("short_block_noop") and t[0] == "56767": hidden = False
        if sc("testbk_above") and t[0] == "VM-TESTBK" and tab_of(t) == "trans" and st.get("pos", 0) != -1: continue             # it exists, a screen up
        if sc("restore_overshoots") and t[0] == "VM-LONGCO" and st.get("pos", 0) == 1: continue                          # a page down looks different
        if sc("testbk_below") and t[0] == "VM-TESTBK" and tab_of(t) == "trans" and st.get("pos", 0) != 1: continue  # it exists, a screen down
        if sc("stays_below") and t[0] == "AX-BLKTST":                           # the other route is NOT removed, but sits below the fold
            hidden = False
            if st["blocked"] and st.get("pos", 0) != 1: continue
        if hidden or t[0] in st["deleted"]: continue
        out.append(t)
    return out
def tab_of(t):
    if sc("move_lost") and t[0] in st["moved"]: return "nowhere"          # it left Transactions and arrived nowhere
    if sc("moved_stays_above") and t[0] == "VM-TESTBK" and st.get("pos", 0) == -1 and st.get("tab") == "trans": return "trans"   # moved, yet still here, a screen up
    return st["moved"].get(t[0], t[1])
def unread(t):
    if st["allread"] and not (sc("allread_partial") and tab_of(t) == "promo"): return 0
    return 0 if t[0] in st["read"] else t[2]
def count(tab):
    # The tab ignores what OPENING a thread read, and still honours "mark everything read": a scenario must break one thing, not two sections.
    if sc("tab_count_stays"): return len([t for t in visible() if tab_of(t) == tab and (0 if st["allread"] else t[2]) > 0])
    return len([t for t in visible() if tab_of(t) == tab and unread(t) > 0])
def title(tab, name):
    n = count(tab)
    return ("%s, %d unread" % (name, n)) if n else name
def dark():
    th = st["applied"]
    if th == "system":
        if sc("system_ignores_night"): return False
        if sc("system_stuck_dark") and st.get("was_dark"): return True
        return st["night"] == "yes"
    return th == "dark"

def bubbles(name):
    if name == "+919000000001":
        b = [("Hey, it is me", "3:58 PM"), ("I can bring the documents", "3:59 PM"), ("Are we still on for tomorrow?", "4:00 PM")]
    elif name == "AD-OTPDMO": b = [("483921 is your OTP for login to DemoApp. Valid for 10 minutes.", "3:45 PM")]
    else: b = [("Rs.300.00 debited from a/c XX1234", "3:50 PM")]
    return [("", "Received: %s, %s" % x) for x in b]

def results():
    q = st["q"].strip().lower()
    if not q: return []
    if sc("search_gibberish_finds"): return [("+919000000002", "Call me when you are free")]
    out = []
    for body, sender in BODIES.items():
        if sc("search_misses:body") and q in body.lower() and q not in sender.lower(): continue
        if sc("search_misses:sender") and q in sender.lower(): continue
        if q in body.lower() or q in sender.lower(): out.append((sender, body))
    if q in "sakura demo" and st["contact"] and not sc("search_ignores_contacts"): out.append(("+919000000002", "Call me when you are free"))
    if sc("search_finds_nothing"): return []
    return out

def screen():
    m = st["mode"]
    if m == "none": return [("Home", "")]
    if m == "conv":
        n = [("", "Back"), (st["conv"], ""), ("", "More options")] + bubbles(st["conv"])
        if sc("conv_no_header"): del n[1]
        if st["conv"] == "AD-OTPDMO" and not sc("no_chip"):
            code = "111111" if sc("chip_mismatch") else "483921"
            label = "111111" if sc("chip_label_wrong") else code
            n += [("Copy " + label, "Copy code " + code)]
        if st["conv"] == "AD-OTPDMO" and sc("body_differs"): n[3] = ("", "Received: 999999 is your OTP for login to DemoApp., 3:45 PM")
        if sc("conv_missing_body") and st["conv"] == "+919000000001": del n[4]
        if st["menu"] == "conv": n += [("Why this category?", ""), ("Block sender", ""), ("Details", "")]
        return n
    if m == "settings":
        return [("", "Back"), ("Settings", ""), ("Appearance", "")] + [(l, "") for l in ("Light", "Dark", "Follow the system")]
    if m == "blocked":
        return [("", "Back"), ("Blocked", "")] + ([] if sc("blocked_list_empty") else [(b, "") for b in st["blocked"]])
    if m == "search":
        n = [("", "Back"), ((st["q"] or "Search messages"), "")]
        if st["q"]: n.append(("", "Clear"))
        r = results()
        if st["q"] and not r and not sc("search_never_says_empty"): n += [("No messages found", "")]
        for sender, body in r: n += [(sender, ""), (body, "")]
        return n
    # the inbox
    tabs = []
    if not sc("no_tabs") and not (sc("theme_breaks_inbox") and st["theme"] != "light"):
        for tab, nm in (("personal", "Personal"), ("trans", "Transactions"), ("promo", "Promotions")):
            tabs += [("", title(tab, nm)), (nm, "")]
    rows = []
    for t in visible():
        copied = sc("move_copied") and t[0] in st["moved"] and t[1] == st["tab"]   # moved, and still in the tab it left
        if tab_of(t) != st["tab"] and not copied: continue
        rows += [(t[0], ""), (t[3], "")]
        shown = (0 if st["allread"] else t[2]) if sc("row_badge_stays") else unread(t)   # the row ignores what OPENING read, not "mark everything read"
        if sc("allread_rows_promo") and st["allread"] and tab_of(t) == "promo": shown = t[2]   # the Promotions rows keep their badges (the tab counts clear)
        if shown: rows += [("", "%d unread message%s" % (shown, "" if shown == 1 else "s"))]
        if t[0] in st["sel"]: rows += [("", "Selected")]
    top = [("", "Search"), ("", "More options")]
    if st["sel_on"]: top = [("", "Leave selection"), ("%d selected" % (1 if sc("selected_count_wrong") else len(st["sel"])), ""), ("", "Archive"), ("", "Delete"), ("", "More actions")]
    extra = []
    if st["menu"] == "inbox": extra = [(x, "") for x in ("Archived", "Scheduled", "Blocked", "Mark everything read", "Settings")]
    if st["menu"] == "sel": extra = [("This conversation", ""), ("Pin", ""), ("Mute", ""), ("Mark read", ""), ("Move to Personal", ""), ("Move to Promotions", "")]
    if st["snack"]: extra += [(st["snack"], ""), ("Undo", "")]
    return top + extra + tabs + rows

def xml():
    out = ['<?xml version="1.0"?><hierarchy>']
    for i, (t, d) in enumerate(screen()):
        fl = ""
        if st["mode"] == "settings" and t in ("Light", "Dark", "Follow the system"):
            on = {"Light": "light", "Dark": "dark", "Follow the system": "system"}[t] == st["theme"] and not sc("radio_unchecked")
            fl = ' checked="%s"' % ("true" if on else "false")
        out.append('<node text="%s" content-desc="%s" bounds="[0,%d][1000,%d]"%s/>' % (t.replace("&", "&amp;"), d, i * 100, i * 100 + 90, fl))
    out.append("</hierarchy>")
    return "".join(out)

def label_at(y):
    for i, (t, d) in enumerate(screen()):
        if i * 100 <= y <= i * 100 + 90: return d or t
    return ""

def restart():
    st.update(pos=0, mode="inbox", tab="personal", conv="", sel=[], sel_on=False, menu="", snack="", q="", focus=False)
    if sc("theme_lost_on_restart"): st.update(theme="light", applied="light")
    else: st["applied"] = st["theme"]

def tap(lab):
    m = st["mode"]
    if m == "inbox":
        if st["menu"] == "inbox":
            st["menu"] = ""
            if lab == "Blocked": st["mode"] = "blocked"
            elif lab == "Settings": st["mode"] = "settings"
            elif lab == "Mark everything read": st["allread"] = True
            return
        if st["menu"] == "sel":
            st["menu"] = ""
            if lab == "Move to Promotions":
                for n in st["sel"]:
                    if not sc("move_noop"): st["moved"][n] = "promo"
                st["sel"], st["sel_on"] = [], False
                st["snack"] = "Moved to Promotions"
            return
        if lab == "Search": st["mode"] = "search"; st["q"] = ""; return
        if lab == "More options": st["menu"] = "inbox"; return
        if lab == "More actions": st["menu"] = "sel"; return
        if lab.startswith("Personal"): st["tab"] = "personal"; return
        if lab.startswith("Transactions"): st["tab"] = "trans"; return
        if lab.startswith("Promotions"): st["tab"] = "promo"; return
        if lab == "Leave selection": st["sel"], st["sel_on"] = [], False; return
        if lab == "Delete" and st["sel_on"]:
            if sc("delete_noop"): return
            gone = [n for n in st["sel"] if n not in kept("delete_keeps")]
            st["deleted"] = st["deleted"] + gone; st["pending"] = list(gone); st["sel"], st["sel_on"] = [], False
            said = len(gone) + len(kept("delete_keeps")) if sc("announces_selected") else (len(gone) - 1 if sc("announces_wrong") else len(gone))
            if not sc("delete_silent"):
                st["snack"] = "%d conversations deleted" % said if said > 1 else "Conversation deleted"
            return
        if lab == "Undo":
            back = [n for n in st.get("pending", []) if n not in kept("undo_skips")]
            if sc("undo_restores_one"): back = back[:1]
            st["deleted"] = [d for d in st["deleted"] if d not in back]; st["snack"] = ""; return
        names = [t[0] for t in T]
        if lab in names:
            if st["sel_on"]:
                if sc("sel_tap_does_not_extend"): return
                st["sel"] = [x for x in st["sel"] if x != lab] if lab in st["sel"] else st["sel"] + [lab]
            else:
                st["mode"], st["conv"] = "conv", lab
                if not sc("open_does_not_mark_read"): st["read"] = st["read"] + [lab]
        return
    if m == "conv":
        if lab == "More options": st["menu"] = "conv"; return
        if lab == "Back": st["mode"] = "inbox"; return
        if lab == "Block sender" and st["menu"] == "conv":
            st["menu"] = ""
            if not sc("block_noop"): st["blocked"] = st["blocked"] + [st["conv"]]
            if sc("block_leaves_conversation"): st["mode"] = "inbox"
        return
    if m in ("blocked", "settings"):
        if lab == "Back": st["mode"] = "inbox"; return
        if m == "settings":
            th = {"Light": "light", "Dark": "dark", "Follow the system": "system"}.get(lab)
            if th:
                st["theme"] = th
                if not sc("theme_needs_restart"): st["applied"] = th
        return
    if m == "search":
        if lab == "Back": st["mode"] = "inbox"; return
        if lab == "Clear": st["q"] = ""; return
        if lab.startswith("Search messages") or lab == st["q"]: st["focus"] = True
        return

def long(lab):
    if st["mode"] == "inbox" and lab in [t[0] for t in T] and not st["sel_on"] and not sc("no_selection"):
        st["sel_on"], st["sel"] = True, [lab]

def back():
    m = st["mode"]
    if m == "inbox" and st["menu"]: st["menu"] = ""; return
    if m == "inbox" and st["sel_on"]:
        if sc("sel_back_noop"): return
        if sc("sel_back_leaves"): st["mode"] = "none"
        else: st["sel"], st["sel_on"] = [], False
        return
    if m in ("conv", "blocked", "settings", "search"):
        if m == "conv" and sc("back_stays"): return
        st["mode"], st["menu"] = "inbox", ""; return
    if m == "inbox": st["mode"] = "none"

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
    elif "SEED:I" in a:
        w = os.environ.get("FAKE_SEED", "ok")
        if w == "zero_tests": sys.exit(0)        # no test ran, so nothing logged: a real run cannot print a count it never computed
        print("I/SEED: phase=initial rowsBefore=0 rowsAfter=32 rowsWritten=%s expected=%s" % (("32", "32") if w == "ok" else ("20", "32") if w == "short" else ("0", "0")))
    sys.exit(0)
if cmd == "exec-out":
    if "-p" in a:
        if os.environ.get("FAKE_SHOT") != "empty": sys.stdout.write("PNG")
    else:
        v = 20 if dark() else 240
        if dark() and not st.get("was_dark"): st["was_dark"] = True; save()
        sys.stdout.buffer.write(struct.pack("<IIII", 8, 8, 1, 0) + bytes([v, v, v, 255]) * 64 if os.environ.get("FAKE_RAW") != "bad" else b"junk")
    sys.exit(0)
line = " ".join(a[1:]) if cmd == "shell" else ""
if "get-role-holders" in line: print(os.environ.get("FAKE_HOLDER", "app.smsorganizer.debug"))
elif "pm list instrumentation" in line: print("instrumentation:app.smsorganizer.debug.test/androidx.test.runner.AndroidJUnitRunner (target=app.smsorganizer.debug)")
elif "am instrument" in line:
    w = os.environ.get("FAKE_SEED", "ok")
    if w != "zero_tests":
        print("INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: test=seed\nINSTRUMENTATION_STATUS_CODE: 1")
        print("INSTRUMENTATION_STATUS: class=A\nINSTRUMENTATION_STATUS: test=seed\nINSTRUMENTATION_STATUS_CODE: 0")
elif "am force-stop" in line: st["mode"] = "none"; save()
elif "am start" in line: restart(); save()
elif "content insert" in line and "raw_contacts" in line: st["raw"] = True; save()
elif "content insert" in line and "phone_v2" in line:
    if not sc("no_contact"): st["contact"] = True
    save()
elif "content query" in line and "raw_contacts" in line:
    if st["raw"]: print("Row: 0 _id=7")
elif "content query" in line and "data/phones" in line:
    if st["contact"]: print("Row: 0 display_name=Sakura Demo, data1=+919000000002")
elif "cmd uimode night" in line: st["night"] = line.split()[-1]; save()
elif "dumpsys window" in line:
    print("mCurrentFocus=Window{x u0 app.smsorganizer.debug/app.smsorganizer.MainActivity}")
    if sc("keyguard"): print("isKeyguardShowing=true")
elif "cat /sdcard/walk-ui.xml" in line:
    print("" if sc("unreadable") else xml())
elif "input keyevent KEYCODE_BACK" in line: back(); save()
elif line.startswith("wm size"):
    print("Physical size: 320x640")
elif line.startswith("input tap"):
    tap(label_at(int(line.split()[3]))); save()
elif line.startswith("input text"):
    if st["mode"] == "search" and st["focus"]: st["q"] += line[len("input text "):].strip('"').strip("'").replace("%s", " ")
    save()
elif line.startswith("input swipe"):
    p = line.split()
    if p[2] == p[4] and p[3] == p[5] and int(p[6]) >= 500: long(label_at(int(p[3]))); save()
    elif p[3] != p[5] and max(int(p[2]), int(p[4])) < 320 and max(int(p[3]), int(p[5])) < 640:     # a swipe off the screen scrolls nothing, as on a device
        pos = st.get("pos", 0)                                                  # -1 a screen above, 0 where the list opens, 1 a screen below
        below = sc("testbk_below") or sc("stays_below") or sc("restore_overshoots")
        above = sc("testbk_above") or sc("moved_stays_above")
        if int(p[3]) > int(p[5]): pos = 0 if pos < 0 else (1 if below else pos)  # a list with nothing further that way does not move
        elif pos > 0: pos = -1 if sc("restore_overshoots") else 0               # the swipe back goes further than the swipe there did
        else: pos = -1 if above else pos
        st["pos"] = pos; save()
sys.exit(0)
'''

# (test name, scenario list, extra env, expected exit). Every scenario breaks ONE thing; the verdict must be the one for that break.
CASES = [
    ("everything right is 0", "ok", {}, 0),
    # a screen was reached and showed the wrong thing: 1
    ("TC-READ-09: a thread that is not marked read on open", "open_does_not_mark_read", {}, 1),
    ("a missing message in the conversation", "conv_missing_body", {}, 1),
    ("no OTP chip", "no_chip", {}, 1),
    ("a chip that offers another code", "chip_mismatch", {}, 1),
    ("a chip code that is not the body's", "body_differs", {}, 1),
    ("a move that does not move", "move_noop", {}, 1),
    ("a move that loses the row", "move_lost", {}, 1),
    ("a move that copies the row", "move_copied", {}, 1),
    ("TC-READ-09: a tab count that ignores what was read", "tab_count_stays", {}, 1),
    ("TC-READ-09: a row badge that ignores what was read", "row_badge_stays", {}, 1),
    ("a conversation with no header", "conv_no_header", {}, 1),
    ("a chip whose label offers another code than its description", "chip_label_wrong", {}, 1),
    ("a long press that starts no selection", "no_selection", {}, 1),
    ("TC-SEL-01: undo that restores only one", "undo_restores_one", {}, 1),
    ("TC-SEL-01: delete that deletes nothing", "delete_noop", {}, 1),
    ("TC-SEL-04: back that leaves the screen", "sel_back_leaves", {}, 1),
    ("TC-SEL-04: back that does not deselect", "sel_back_noop", {}, 1),
    ("TC-SEL-01: a tap in selection mode that does not extend it", "sel_tap_does_not_extend", {}, 1),
    ("TC-SEL-01: a deletion that says nothing", "delete_silent", {}, 1),
    ("TC-SEL-01: a deletion announced with the wrong count", "announces_wrong", {}, 1),
    ("TC-SEL-01: a selection label that miscounts", "selected_count_wrong", {}, 1),
    ("TC-SEL-01: the first of three not deleted", "delete_keeps:longco,announces_selected", {}, 1),
    ("TC-SEL-01: the second of three not deleted", "delete_keeps:agent,announces_selected", {}, 1),
    ("TC-SEL-01: the third of three not deleted", "delete_keeps:otp,announces_selected", {}, 1),
    ("TC-SEL-01: undo that skips the first", "undo_skips:longco", {}, 1),
    ("TC-SEL-01: undo that skips the second", "undo_skips:agent", {}, 1),
    ("TC-SEL-01: undo that skips the third", "undo_skips:otp", {}, 1),
    ("TC-BLK-01: the blocked thread itself stays", "block_keeps_self", {}, 1),
    ("a row to act on that sits a screen down is found by scrolling, not reported missing", "testbk_below", {}, 0),
    ("a row that sits a screen UP (an Undo restoring above the view) is found by scrolling back", "testbk_above", {}, 0),
    ("a row above the view that only a swipe back overshoots into is found (run 52170145444)", "testbk_above,restore_overshoots", {}, 0),
    ("and the same must not read as gone: a moved row still in Transactions, above (the old lookup PASSED this)", "moved_stays_above,restore_overshoots", {}, 1),
    ("TC-BLK-02: the other route stays, below the fold", "stays_below", {}, 1),
    ("TC-BLK-01: an empty Blocked list", "blocked_list_empty", {}, 1),
    ("TC-BLK-03: a short code block that blocks nothing", "short_block_noop", {}, 1),
    ("TC-SRCH-01: a body word that finds nothing", "search_misses:body", {}, 1),
    ("TC-SRCH-01: a sender that finds nothing", "search_misses:sender", {}, 1),
    ("TC-THEME-01: a Dark choice that is not shown as selected", "radio_unchecked", {}, 1),
    ("TC-THEME-01: an inbox that does not read after the switch", "theme_breaks_inbox", {}, 1),
    ("TC-THEME-03: a system theme that ignores night mode", "system_ignores_night", {}, 1),
    ("TC-THEME-03: a system theme stuck dark", "system_stuck_dark", {}, 1),
    ("TC-BLK-01: a block that blocks nothing", "block_noop", {}, 1),
    ("TC-BLK-02: a block that covers one operator route only", "block_one_route", {}, 1),
    ("TC-BLK-03: a short code that blocks the header with its digits", "block_conflates", {}, 1),
    ("TC-SRCH-01: a search that finds nothing", "search_finds_nothing", {}, 1),
    ("TC-SRCH-01 control: a search that finds everything", "search_gibberish_finds", {}, 1),
    ("TC-SRCH-04: a search that ignores contact names", "search_ignores_contacts", {}, 1),
    ("TC-THEME-01: Dark that needs a restart", "theme_needs_restart", {}, 1),
    ("TC-THEME-02: a choice lost on restart", "theme_lost_on_restart", {}, 1),
    ("TC-SEL-03: mark everything read that leaves a count", "allread_partial", {}, 1),
    ("TC-SEL-03: mark everything read that leaves row badges in one tab", "allread_rows_promo", {}, 1),
    ("TC-SEL-03: an inbox with nothing unread to begin with, so an absence proves nothing", "all_read_at_start", {}, 1),
    ("TC-SRCH-01: a search that never says nothing matched", "search_never_says_empty", {}, 1),
    # something the walk had to tap was not there, or nothing could be measured: 2, never 0
    ("a back that goes nowhere", "back_stays", {}, 2),
    ("no tabs", "no_tabs", {}, 2),
    ("a keyguard", "keyguard", {}, 2),
    ("an unreadable dump", "unreadable", {}, 2),
    ("a device that starts dark, where a switch to Dark could not be seen", "starts_dark", {}, 2),
    ("a contact that could not be inserted", "no_contact", {}, 2),
    ("a failed install", "ok", {"FAKE_INSTALL": "bad"}, 2),
    ("a role that never moves", "ok", {"FAKE_HOLDER": "com.android.messaging"}, 2),
    ("a seeder that ran no test", "ok", {"FAKE_SEED": "zero_tests"}, 2),
    ("a seeder that wrote less", "ok", {"FAKE_SEED": "short"}, 2),
    ("a seeder that wrote nothing", "ok", {"FAKE_SEED": "zero"}, 2),
    ("an empty screenshot", "ok", {"FAKE_SHOT": "empty"}, 2),
    ("a brightness that cannot be read", "ok", {"FAKE_RAW": "bad"}, 2),
    ("an import probe that printed nothing", "ok", {"FAKE_IMPORT": "none"}, 2),
    # failures take priority over a section that could not be measured
    ("a failure and an unmeasured section together are 1", "open_does_not_mark_read,no_chip,back_stays", {}, 1),
]


def run_walk(scenario="ok", script=None, **env):
    with tempfile.TemporaryDirectory() as tmp:
        adb = os.path.join(tmp, "adb")
        with open(adb, "w") as f:
            f.write(FAKE_ADB)
        os.chmod(adb, os.stat(adb).st_mode | stat.S_IEXEC)
        e = {**os.environ, "PATH": tmp + os.pathsep + os.environ["PATH"], "FAKE_STATE": os.path.join(tmp, "state.json"),
             "FAKE_SCENARIO": scenario, "SMOKE_OUT_DIR": os.path.join(tmp, "out"), "WALK_WAIT": "0", "WALK_SCAN_WAIT": "0",
             "WALK_POLL": "0", "WALK_SETTLE": "0", "WALK_ROLE_ATTEMPTS": "2", "WALK_ROLE_POLL": "0", "WALK_CATCHUP_WAIT": "0"}
        e.update(env)
        r = subprocess.run(["bash", script or WALK, "/dev/null", "/dev/null"], env=e, capture_output=True, text=True, timeout=600)
        report = os.path.join(tmp, "out", "walk", "walk-report.md")
        text = ""
        if os.path.exists(report):
            with open(report) as f:
                text = f.read()
        return r.returncode, r.stdout + r.stderr, text


def run_case(case, script=None):
    name, scenario, env, want = case
    code, log, _ = run_walk(scenario, script=script, **env)
    return name, scenario, env, want, code, log


def check_cases(cases=CASES, workers=None, stop_at_first=False):
    """Runs cases in parallel; returns the list of (name, want, got, log tail) that did not give the exit they should."""
    wrong = []
    with concurrent.futures.ThreadPoolExecutor(max_workers=workers or os.cpu_count() or 2) as pool:
        futures = [pool.submit(run_case, c) for c in cases]
        for fut in concurrent.futures.as_completed(futures):
            name, scenario, env, want, code, log = fut.result()
            if code != want:
                wrong.append((name, want, code, log[-1800:]))
                if stop_at_first:
                    for other in futures:
                        other.cancel()
                    break
    return wrong


class Evidence(unittest.TestCase):
    def test_the_log_carries_the_evidence(self):
        code, log, _ = run_walk("ok")
        self.assertEqual(code, 0)
        for needle in ("PASS  TC-READ-09: the tab's unread count is gone", "Copy code 483921", "PASS  TC-MOVE-01: the row is in Promotions",
                       "PASS  TC-SEL-01: one undo restores the third", "PASS  TC-BLK-03: the DLT header that contains the same digits is NOT blocked",
                       "PASS  TC-SRCH-04", "PASS  TC-THEME-02: the choice survives a restart", "PASS  TC-SEL-03: no unread count is left under Promotions",
                       "d:Received: Hey, it is me, 3:58 PM", "group=D inboxOrder=D1,D2,D3", "brightness"):
            self.assertIn(needle, log, "the job log must carry the evidence itself: %r" % needle)

    def test_a_failure_prints_what_was_on_screen(self):
        _, log, _ = run_walk("open_does_not_mark_read")
        self.assertIn("FAIL  TC-READ-09", log)
        self.assertIn("3 unread messages", log)

    def test_a_section_that_cannot_be_measured_does_not_hide_the_next_one(self):
        _, log, _ = run_walk("back_stays")
        self.assertIn("Section not measured", log)
        self.assertIn("PASS  otp: the code the chip offers (483921) is the code in the body", log, "a later section must still have run")


class MutantPatterns(unittest.TestCase):
    def test_every_mutant_still_applies_to_the_walk(self):
        # A mutant whose pattern no longer occurs exactly once is REJECTED by the campaign, which takes two hours to say so: walk.sh changed
        # under it once (run 51089255536) and nobody was watching that job. This says it in seconds, in the job that is watched.
        runner = runpy.run_path(os.path.join(HERE, "mutants-walk.py"), run_name="not_main")
        with open(os.path.join(HERE, "walk.sh")) as f:
            src = f.read()
        stale = [name for name, edits in runner["MUTANTS"] for old, _ in edits if src.count(old) != 1]
        self.assertEqual([], stale)


class Uia(unittest.TestCase):
    def dump(self, xml):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        f.write("<hierarchy>%s</hierarchy>" % xml)
        f.close()
        self.addCleanup(os.unlink, f.name)
        return f.name

    def q(self, *args):
        return subprocess.run([sys.executable, "-I", UIA, *args], capture_output=True, text=True)

    def test_has_matches_text_or_description(self):
        f = self.dump('<node text="Personal" content-desc="Personal, 1 unread" bounds="[0,0][10,10]"/>')
        self.assertEqual(self.q("has", f, "1 unread").returncode, 0)
        self.assertEqual(self.q("has", f, "Personal").returncode, 0)
        self.assertEqual(self.q("has", f, "Transactions").returncode, 1)

    def test_an_equals_needle_is_exact(self):
        f = self.dump('<node text="AX-56767-T" content-desc="" bounds="[0,0][10,10]"/>')
        self.assertEqual(self.q("has", f, "56767").returncode, 0)
        self.assertEqual(self.q("has", f, "=56767").returncode, 1)
        self.assertEqual(self.q("has", f, "=AX-56767-T").returncode, 0)

    def test_centre_prefers_an_exact_match(self):
        f = self.dump('<node text="" content-desc="Promotions, 1 unread" bounds="[0,0][100,100]"/>'
                      '<node text="Promotions" content-desc="" bounds="[200,200][300,300]"/>')
        self.assertEqual(self.q("centre", f, "Promotions").stdout.strip(), "250 250")

    def test_a_dump_that_is_not_xml_answers_no_to_everything(self):
        f = tempfile.NamedTemporaryFile("w", suffix=".xml", delete=False)
        f.write("ERROR: null root node")
        f.close()
        self.addCleanup(os.unlink, f.name)
        self.assertEqual(self.q("usable", f.name).returncode, 1)
        self.assertEqual(self.q("has", f.name, "anything").returncode, 1)

    def test_an_empty_needle_is_an_error_not_a_match(self):
        f = self.dump('<node text="x" content-desc="" bounds="[0,0][1,1]"/>')
        self.assertEqual(self.q("has", f, "").returncode, 2)

    def test_amp_is_read_as_an_ampersand(self):
        f = self.dump('<node text="T&amp;C apply" content-desc="" bounds="[0,0][2,2]"/>')
        self.assertEqual(self.q("has", f, "T&C").returncode, 0)

    def test_checked_reads_the_node_or_its_container(self):
        f = self.dump('<node text="Dark" content-desc="" bounds="[0,20][50,60]" checked="false"/>'
                      '<node text="" content-desc="" bounds="[0,15][100,70]" checked="true"/>'
                      '<node text="Light" content-desc="" bounds="[0,200][50,260]" checked="false"/>')
        self.assertEqual(self.q("checked", f, "Dark").returncode, 0)
        self.assertEqual(self.q("checked", f, "Light").returncode, 1)
        self.assertEqual(self.q("checked", f, "Nope").returncode, 3)


class Luminance(unittest.TestCase):
    def run_on(self, data):
        f = tempfile.NamedTemporaryFile(delete=False)
        f.write(data)
        f.close()
        self.addCleanup(os.unlink, f.name)
        return subprocess.run([sys.executable, "-I", LUM, f.name], capture_output=True, text=True)

    def raw(self, v, w=40, h=40, fmt=1):
        return struct.pack("<IIII", w, h, fmt, 0) + bytes([v, v, v, 255]) * (w * h)

    def test_dark_and_light_are_told_apart(self):
        self.assertLess(int(self.run_on(self.raw(20)).stdout), 100)
        self.assertGreater(int(self.run_on(self.raw(240)).stdout), 150)

    def test_anything_else_is_an_error_not_a_number(self):
        for junk in (b"abc", b"\x89PNG" + b"0" * 100, struct.pack("<IIII", 40, 40, 1, 0) + b"0" * 50):
            self.assertEqual(self.run_on(junk).returncode, 2)


def main():
    if sys.argv[1:] == ["--patterns-only"]:      # sub-second: the one check ci.yml runs on pull requests
        suite = unittest.defaultTestLoader.loadTestsFromTestCase(MutantPatterns)
        return 0 if unittest.TextTestRunner(verbosity=1).run(suite).wasSuccessful() else 1
    suite = unittest.TestSuite()
    for case in (MutantPatterns, Uia, Luminance):
        suite.addTests(unittest.defaultTestLoader.loadTestsFromTestCase(case))
    result = unittest.TextTestRunner(verbosity=0).run(suite)
    wrong = check_cases()
    for name, want, got, tail in sorted(wrong):
        print("FAIL  %s: wanted exit %d, got %d\n%s" % (name, want, got, tail))
    print("%d scenarios, %d gave the wrong verdict" % (len(CASES), len(wrong)))
    ev = unittest.TextTestRunner(verbosity=0).run(unittest.defaultTestLoader.loadTestsFromTestCase(Evidence))
    return 0 if result.wasSuccessful() and not wrong and ev.wasSuccessful() else 1


if __name__ == "__main__":
    sys.exit(main())
