# 11. Device acceptance walkthrough

A single sitting that exercises the app on a real phone from **before it is
installed** to **handing the SMS role back**, in the order a real user meets it.

This document exists because `07-testing.md` §7 is a *queue of open rows* --
individual questions waiting for hardware -- and a queue does not tell you what
to do first, or that the app's very first minute is the part no automated test
can reach at all. The first launch happens **once per install**: the role
request, the permission prompt, the first scan over a real inbox. Get it wrong
and the user never reaches the second minute.

**This walkthrough does not replace §7.** It orders the work and adds the stages
no row covers. Where a stage has a §7 row or a `TC-` id, it is named; record the
result in the place that row already specifies, not twice.

---

## 1. Before you capture anything: what may be recorded, and where it may go

The phone under test holds **real messages**. A screenshot of the inbox is a
screenshot of real message bodies; a screen recording of the conversation list
is a recording of real contacts, real amounts and real phone numbers.

**Capture freely. Commit nothing.**

| | Allowed |
|---|---|
| Taking screenshots and recordings | **Yes** -- that is what this sitting is for |
| Reading them, reasoning from them, describing what they show | **Yes** |
| Keeping them on the phone or the computer during the sitting | **Yes** |
| Committing them to this repository | **NO** |
| Pasting a body, a full number or a sender's real identity into a doc, test, fixture, commit message or PR body | **NO** |
| Attaching one to a pull request, an issue or any comment | **NO** |
| Putting one in a doc, a test, a fixture or a commit message | **NO** |

**Screenshots and recordings are a thinking aid, not a deliverable.** They exist
so that you -- and whoever you are reporting to -- can *see what actually
happened* and understand it properly. That is their whole job, and it is a real
one: several defects in this app were found only by looking at a render rather
than reading a log.

**They never become evidence that is published.** They do not go in the pull
request, they do not go in a PR comment, they do not go in an issue, and they do
not get committed. What travels onward is your **written observation**, stated
by property. The capture stays on the machine and dies with the sitting.

A reviewer reading the pull request must be able to trust every claim in it
without being shown a frame of the owner's inbox -- and that is not a loss,
because an observation stated by property is checkable, while a screenshot of a
real inbox is only a screenshot that nobody may safely look at twice.

**This repository is public.** A commit that carries a real message body stays
reachable through its pull request after the branch is deleted -- fixing the
document afterwards does not unpublish it (`10-best-practices.md` §4 rule 12).
There is no recovery step, which is why this section comes before the setup.

**How to report what a capture shows:** describe the observation **by its
property**, never by its content.

- Good: *"the newest row's unread badge read 3 and the thread was muted; the
  mute glyph was present."*
- Good: *"a 6-digit code was extracted and the Copy OTP action appeared."*
- Bad: anything quoting the body, the sender's name or the number.

If a finding genuinely cannot be explained without the content, **say that and
stop** -- bring it to the coordinating session and it will be reworded into a
property, or turned into a synthetic fixture that reproduces it. A synthetic
reproduction can be committed; the original cannot.

For anything that needs a committed screenshot, use the **debug-only "Simulate
incoming SMS" screen** (step 2.8g) to produce a synthetic message, and capture
that instead. `Sakura Demo` and short code `56767` are the repo's existing
synthetic contact and illustrative short code.

---

## 2. Evidence protocol

Keep captures outside the repository -- a scratch folder on the computer, not
the checkout, so no `git add -A` can sweep them in. **They stay there.** Nothing
in this protocol ever ends with a file being uploaded, attached or committed:
the output of a capture is a sentence you write about it.

Name them by **stage and observation**, not by what they contain:
`A3-role-prompt.png`, `D2-multipart-one-row.png`, `N1-after-process-kill.mp4`.

**Record the screen for a stage only when the question is about motion or
timing** -- the first scan's progress, a notification arriving, a snackbar's
undo window, the lock's grace period. A still screenshot answers a question
about state, costs nothing to review, and carries less data.

**For every stage, record three things:** the **build** (the identity section at
the top of `device-report.ps1`'s output), the **date**, and what you observed.
A device record without a build no longer counts -- `01-requirements.md` §6
criterion 4, as rewritten by step 2.12. Two rows were lost on 2026-12-17 for
exactly this reason.

---

## 3. Setup

`07-testing.md` §7.1 is the setup, and it is not repeated here. Two things from
it that matter most:

- The debug build carries `applicationIdSuffix .debug` and **takes the SMS
  role**, so the phone stops delivering SMS to its normal app for the duration.
- **Hand the role back when you finish** (§7.1 has the command), and confirm it
  went back.

Run `tools/device/device-report.ps1` **before** stage A to capture the starting
state, and again at the end. It is read-only unless you pass
`-IncludeReadMutation`.

---

## Stage 0 -- the state before the app exists

Nothing installed yet. Write down, from the phone's own settings:

1. Which app currently holds the SMS role.
2. Roughly how many messages and threads exist (the report prints structural
   counts; no bodies).
3. Android version and OEM. **NFR-6** asks for a Pixel emulator *and* one
   aggressive-OEM phone (Xiaomi/Redmi, Oppo/Realme) -- note which this is,
   because stage N means something different on each.
4. Whether a device screen lock is set. **FR-P1** cannot be turned on without
   one, and stage K depends on this answer.

**Why this stage exists:** every later "it did X" is only meaningful against a
known starting point, and the first scan (stage C) cannot be judged without
knowing how much there was to scan.

---

## Stage A -- install and the very first launch

| # | Do | Observe |
|---|---|---|
| A1 | `./gradlew :app:installDebug`, then open the app **without** granting anything | Onboarding appears (`OnboardingScreen`). The app does not crash, does not show an empty inbox as though it were the truth, and does not claim to be working |
| A2 | Read what onboarding asks for | It explains *why* it needs the SMS role before asking, in the user's terms |
| A3 | Grant the SMS role when asked | **FR-M1.** Capture the prompt. The role is actually held afterwards (`dumpsys role`) |
| A4 | On Android 13+, the notification permission prompt | **Row 1.3c-c.** Grant it. Then **revoke it** in system Settings, send a message, and confirm `SmsOrg/Notify` logs the refusal -- Android 13+ drops every notification silently otherwise, the exact failure that looks like a broken receive path (`08-debugging.md` §7) |
| A5 | Decline the role instead (second install, or revoke and relaunch) | **FR-M13** read-only mode: a banner offers to make it default again; nothing pretends to work |

**Record a screen recording for A1-A4 as one pass.** This is the only sequence a
user sees exactly once, and it is the one no test in this repository can reach.

---

## Stage B -- the first scan

| # | Do | Observe |
|---|---|---|
| B1 | Watch the first scan run over the real inbox | **FR-S6.** Progress is shown and moves. The app is usable or honestly blocked -- not frozen with no explanation |
| B2 | Time it | FR-S6 asks for **10,000 SMS in under 60 s** on a mid-range phone. Record the actual count and the actual seconds. If the inbox is much smaller, say so -- a fast scan of 400 messages is not evidence for 10,000 |
| B3 | When it finishes, check the three tabs | **FR-S2.** Three tabs, each with its own unread count. The count is of unread **conversations**, and **every row** carries its own unread-message number (FR-M19) |
| B4 | Look for threads with a blank preview | **FR-M6.** The preview falls back to the newest message's text when the provider's snippet is blank. "Attachment" only where the newest message really has no text. The owner's inbox has ~175 blank-snippet threads, which is why this row stays on hardware |
| B5 | Kill the app mid-scan and reopen | The scan resumes or restarts cleanly; it does not leave half the inbox uncategorised and call itself done. **Step 2.8d** covers the forward gap |

---

## Stage C -- receiving

Have a second phone, or ask someone, to send to the device.

| # | Do | Observe | Ref |
|---|---|---|---|
| C1 | Send a plain SMS | Row appears within ~1 s; notification on the `personal` channel | Row 1.3d-a, **TC-RX-01** |
| C2 | Send a >160-character message (~500) | **One** row, whole body, **one** notification | Row 1.3d-b, **TC-RX-02** |
| C3 | `adb shell am kill app.smsorganizer.debug`, then send | It still arrives. The most common real failure (OEM battery killers) | Row 1.3d-c, **TC-RX-03** |
| C4 | `adb shell dumpsys deviceidle force-idle`, send, then `unforce` | It arrives. Doze does not exist off-device | Row 1.3d-d, **TC-RX-04** |
| C5 | With `SmsOrg/Rx` logging, time insert -> classify -> notify | Well inside the ~10 s `goAsync()` allows | Row 1.3d-e, **TC-RX-10** |
| C6 | Receive a promotional message | The notification is **silent** -- no sound, no heads-up, still in the shade | Row 1.3c-a, **TC-RX-06** |
| C7 | Receive an MMS with an image | It displays; group sender shown; inbox snippet correct | **FR-M5** |
| C8 | Let an MMS arrive and do **not** download it | The waiting row appears; "Tap to download" works; asking again works | Steps 1.5d-i, 1.5d-ii |
| C9 | Tap a notification with the app closed, then again with it open on another thread | The right conversation opens **both** times; Back goes to the inbox | Row 1.3d-f |
| C10 | Tap *Mark read* on a notification with no screen open | Notification goes, thread stops being bold, no activity needed | Row 1.3c-b |
| C11 | Reply from the notification | **FR-M10**, 1.4f. The reply sends and appears in the thread |
| C12 | Receive into a thread that is **already open** | It stays unread -- deliberate, **ADR-0032**. Opening a thread marks the whole thread read and takes its notification down |

---

## Stage D -- sending

| # | Do | Observe | Ref |
|---|---|---|---|
| D1 | Send a plain SMS | Sent, then delivered status | **FR-M3** |
| D2 | Send a long message (>160 chars) | One row in the thread, **three parts** on the wire for ~400 chars, inserted **once** | **TC-UC-06** |
| D3 | Send with the phone in airplane mode | It **fails visibly** and can be retried | **FR-M3**, **TC-TX-02** |
| D4 | Dual SIM: send from each | SIM badge correct; the last SIM is remembered per conversation | **FR-M4**, **TC-TX-04** |
| D5 | Start a new conversation to a number, then to a contact | **FR-M7** |
| D6 | From another app, share text / tap an `sms:` link | `SENDTO`/`SEND` pre-fill works | **FR-M8** |
| D7 | During an incoming call, use quick reply | `RESPOND_VIA_MESSAGE` | **FR-M9** |

---

## Stage E -- OTP, and the call warning

| # | Do | Observe | Ref |
|---|---|---|---|
| E1 | Receive a real OTP | Code extracted; **Copy OTP** action on the notification; OTP chip in the conversation | **FR-S4** |
| E2 | Tap Copy OTP | The clipboard holds the code | **FR-S4** |
| E3 | **While a call is in progress**, open any screen that shows an OTP | A warning appears above it: no genuine bank asks for an OTP on a call. Test a cellular call **and** an app call (WhatsApp) -- FR-S10 says any call | **FR-S10** |
| E4 | Turn on OTP masking in Settings, then repeat E3 | Codes masked until tapped in the chip, the message, and the inbox, search and Blocked previews; **Copy OTP is not offered**; one posted before the call copies nothing | **FR-S11**, **ADR-0020** |
| E5 | Note what the notification itself shows | Its text is drawn by the system and **cannot** be masked. This is a known limit, not a bug | **FR-S11** |
| E6 | Do this for your **top twenty senders** | The owner asked for this specifically. Report which senders' codes were extracted and which were missed -- **by sender type, not by name** | **FR-S4** |

---

## Stage F -- organising

| # | Do | Observe | Ref |
|---|---|---|---|
| F1 | Archive a conversation; then receive into it | It leaves the inbox; a new message **brings it back** and notifies normally | **FR-M15** |
| F2 | Pin conversations | Pinned sort above the rest, newest-first among themselves, **in every tab** | **FR-M16** |
| F3 | Mute a conversation; receive into it | No notification, no sound; **stays in the list and keeps its unread count** | **FR-M19**, **TC-MUTE-01** |
| F4 | Block a sender by number, then by DLT header | Blocked messages go to Blocked, no notification. `AX-HDFCBK-T` and `VM-HDFCBK-T` are **the same sender** -- blocking the brand, not one route | **FR-M12**, **TC-BLK-01..03** |
| F5 | "Move to..." a conversation | Category changes **and is remembered for that sender** | **FR-S5** |
| F6 | Ask a conversation why it is in its category | The category and **the one signal that decided it**, read from the newest message | **FR-S9** |
| F7 | Mark read/unread; delete a message; delete a conversation | Undo snackbar works | **FR-M10**, **TC-DEL-01** |
| F8 | Select several conversations and messages | Delete, mark read, archive, mark everything read, forward, copy | **FR-M18**, **TC-SEL-01..04** |
| F9 | Add an unsaved number to contacts, from a conversation **and** from an inbox row | Round trip to the contacts app | **FR-M17**, **TC-CONT-01/02** |
| F10 | Open message details | Exact sent/received time, which SIM, delivery status, **the sender address as it arrived** | **FR-M20**, **TC-DET-01** |
| F11 | Search by body, then by contact name | **FR-M11**, **TC-SRCH-01/04** |
| F12 | Receive from an RBM agent (host exactly `rbm.goog`) if one reaches you | Classified by content; name read from the address | **ADR-0029**, row 2.8b-a |

---

## Stage G -- scheduled send

**FR-M21** is the largest single requirement in the app and the one with the
most ways to go quietly wrong.

| # | Do | Observe |
|---|---|---|
| G1 | Schedule a message with exact alarms **allowed** | It goes **exactly** on time |
| G2 | Revoke exact-alarm permission and schedule again | It goes **within a few minutes**, and **the picker says so** before you commit |
| G3 | Edit a scheduled message -- text, time, SIM | All three editable before it fires |
| G4 | Cancel one before it fires | It does not fire |
| G5 | Schedule one, then **reboot the phone** | It survives the reboot and still fires |
| G6 | Schedule one, then **update the app** (`installDebug` over it) | It survives the update |
| G7 | Force the **missed** case: schedule, power the phone off past the time by **more than an hour**, power on | The app says it was missed, does **not** send it on its own, and offers to send now or discard |
| G8 | Watch for the other three failure cases if they occur | **failed to send**, **interrupted**, **vanished** -- each named plainly and distinguishably |

If a case cannot be forced, **say it was not reached** rather than marking it
passed. G7 and G8 are the ones that get skipped.

---

## Stage H -- export and import

| # | Do | Observe | Ref |
|---|---|---|---|
| H1 | Export everything to a file you pick | SMS Backup & Restore XML format, pictures and groups included with attachments | **FR-B1** |
| H2 | Check what the app says **before** writing a plain export | It warns the export is readable by anything, and offers a passphrase-encrypted one instead | **FR-B4** |
| H3 | Export with a passphrase | Only this app can read it -- **not** SMS Backup & Restore. That is deliberate |
| H4 | Import the plain file back | No duplicates. Attachments restored; one the backup left out is replaced by a line saying so, and counted | **FR-B2** |
| H5 | Confirm no network | The app still has **no `INTERNET` permission** | **FR-B3**, **NFR-1** |
| H6 | Import, then check labels | Labels rebuild after a restore even with replaced provider ids | Step 2.8f |

**The exported file is real message data.** It does not go in the repository, it
does not get attached to a PR, and it does not get pasted anywhere.

---

## Stage I -- app lock and hidden threads

Depends on stage 0's answer about a device screen lock.

| # | Do | Observe | Ref |
|---|---|---|---|
| I1 | With **no** screen lock set, try to turn on the app lock | It **cannot** be turned on, and says why | **FR-P1** |
| I2 | Set a screen lock, turn the app lock on | Biometric or device credential works |
| I3 | Try each grace period -- every time, 30 s, **1 min (default)**, 5, 15 | Each behaves as named. Record a recording for one |
| I4 | While locked, take a screenshot and open recent apps | Screenshots and the recents preview are **blocked** |
| I5 | **While the lock is on, receive a message** | It still arrives, is stored, classified and **notified**. The lock covers the screens, not the receiving | **FR-P1**, **NFR-3** |
| I6 | Remove the screen lock while the app lock is on | The app stays **closed**, saying so, until a screen lock is set again. Turning the lock off in Settings is never blocked | **FR-P1**, deliberate lockout |
| I7 | Move a thread behind the lock | No notification preview; not in search while locked | **FR-P2** |

---

## Stage J -- settings, channels, theme

| # | Do | Observe | Ref |
|---|---|---|---|
| J1 | Turn each of the four notification switches off, then receive that kind | The message is still **received, labelled and in its tab** -- just not announced | **FR-S12**, **TC-NOTIF-01..15** |
| J2 | Block a channel in **Android's own** settings, then look at the app's row | The row reads off, **cannot be switched on here**, and says who turned it off | **FR-S12** |
| J3 | Find the "Failed to send" row | There is **deliberately no switch** -- the row explains why and offers a deep link to Android's settings | **FR-S12**, step 2.10 |
| J4 | Switch theme: Light, Dark, follow system | Persists across a restart | **FR-U1**, **TC-THEME-*** |
| J5 | Turn on auto-clean (both switches, each with its own N) | Turning it on, or lowering N, **first shows how many would go** and changes nothing until confirmed. At most 1,000 per switch per run | **FR-S8**, **ADR-0021** |
| J6 | Check what auto-clean refuses to touch | Not unread, not undated, not from saved contacts, not in pinned threads, not a sender **you** filed, and never a code that arrived with an amount or masked account | **FR-S8** |

**J5 and J6 delete real messages.** Run them only when you accept that, and
prefer a synthetic thread. If you would rather not, **say it was not run.**

---

## Stage K -- resilience (NFR-3)

| # | Do | Observe |
|---|---|---|
| K1 | Kill the process, receive, reopen | Nothing lost, nothing duplicated |
| K2 | Reboot, then receive before opening the app | Arrives and notifies |
| K3 | Update the app over itself, then receive | Arrives -- NFR-3 names "just updated" explicitly |
| K4 | On an **aggressive-OEM** phone, leave it overnight untouched and send in the morning | This is the one NFR-6 exists for, and the one the emulator cannot answer |
| K5 | Cold-open with the real inbox | NFR-4 asks **< 1 s** after the first scan. Use the debug stage timings (step 2.8k) |
| K6 | Open a conversation | NFR-4 asks **< 300 ms** |

---

## Stage L -- accessibility (NFR-7)

| # | Do | Observe |
|---|---|---|
| L1 | Turn on **TalkBack** and walk the inbox, a conversation, and Settings | Every action has a label. **A switch row must announce what it is drawn as** -- step 2.10 found a row announcing "on" over a switch drawn off |
| L2 | Set the largest font size | Nothing clips, nothing becomes unreachable |
| L3 | Check touch targets | 48 dp |
| L4 | Check contrast in light **and** dark | >= 4.5:1 |

L1 is the one worth a recording -- TalkBack's spoken output against what is on
screen is exactly the mismatch that was found before.

---

## Stage M -- read-only mode, and handing the role back

| # | Do | Observe |
|---|---|---|
| M1 | Remove the SMS role while the app is open | It switches to read-only and shows the banner (step 2.8-era: the role is re-read on resume) |
| M2 | Try to mark something read in read-only mode | The provider refuses the write and **the count does not change** -- FR-M10 says so explicitly |
| M3 | Make it default again from the banner | **FR-M13** |
| M4 | Run `device-report.ps1` a second time | Compare with stage 0 |
| M5 | **Hand the role back to the real SMS app** | §7.1's command. Confirm with `dumpsys role`. Do not end the sitting without this |

---

## 4. Reporting

For each stage, one line per numbered step: **passed**, **failed** (with the
observation, by property), or **not reached** (with why).

"Not reached" is a real and useful result. A stage marked passed that was not
actually run is the one outcome this document is written to prevent -- the same
defect as a green CI job that tested nothing, which this repository has now
found six times.

Then:

1. Record each result in the place `07-testing.md` §7 already specifies for that
   row, with **the date and the build**.
2. Open a pull request. **Never push to `main`.**
3. Bring anything that needs a new `TC-` or §7.2 row id to the coordinating
   session -- ids are allocated centrally so parallel sessions cannot collide.
4. Report **which §7.2 rows no longer need a phone at all**. Many were deferred
   before the emulator harness existed; §7 itself says questions about what the
   Telephony provider *does* can now be answered on the emulator, and only
   timing, the owner's own large inbox, and Android 17 behaviour truly need
   hardware.

---

## 5. What this walkthrough deliberately does not cover

- **Anything already green in CI.** 205 v1-marked cases pass there; re-running
  them by hand proves nothing new.
- **The ML fallback.** Moved to v1.1 by **ADR-0042**; there is no model to test.
- **Sending MMS.** v1.1 by **FR-M5**.
- **The labelled corpus.** That is a separate task and the one thing v1 is now
  blocked on. It needs an export, the anonymiser and ~1,000 labels -- not this
  sitting.
- **Phase 4 and 5 requirements** (FR-L1..L5).
- **The tied-date tiebreaker.** `07-testing.md` records it as an open position,
  not a bug. Leave it alone.

---

## 6. How this repository works -- practices the sitting must follow

Read this **before** stage A. A session new to this repo will otherwise invent
its own standards, and they will be lower than these in specific, known ways.

### 6.1 The evidence standard: a test is not credited until its mutant fails it

`07-testing.md` §4.6. **Writing a test and watching it pass proves nothing.**
Break the thing the test is supposed to catch, run the test, and **see it fail**.
Only then is the test credited. This extends to CI jobs and to fixes.

Corollary: **red before green.** If a test passes the moment you write it, you
have tested existing behaviour, not the behaviour you meant to pin. Say so
plainly -- step 2.12's `TC-UC-06` could not fail first because the behaviour
already existed, and the session said exactly that rather than pretending.

When a mutant **cannot** be written (it will not compile, or the pattern no
longer matches), that is not a pass. Rewrite it, and do not count the attempts
that failed to compile.

### 6.2 The vacuous pass -- the defect this repo keeps finding

Six instances so far. Learn the **shape**, because it recurs in new disguises:

1. A screenshot helper reported "written" unconditionally.
2. A parse gate guarded on a reported count that was always satisfied.
3. `expect_gone` passed for a row that had merely **scrolled off screen**.
4. Two emulator scripts always exited 0.
5. A mutant whose pattern no longer matched returned REJECTED and silently
   tested nothing.
6. One refused **before being written**: a `withTimeout` bound that could not
   interrupt a blocking provider call, so it "would pass while bounding less
   than it says."

**The shape:** success and "nothing happened" are indistinguishable in the
output. Before you trust any check, ask *if this had failed outright, would I
see anything different?* If the answer is no, the check is worthless however
green it looks. This applies directly to a device sitting: a stage you did not
actually reach, marked passed, is instance seven.

### 6.3 Reading CI

- **Check job-level conclusions, not the run's.** A run can read `cancelled` at
  run level while the job under test concluded `failure` or `success`. Use
  `actions/runs/<id>/jobs`.
- From a cloud container, run **logs are readable; artifacts are not** (they
  redirect to a blob host the proxy refuses). On a local machine this does not
  apply -- you can download artifacts, which is an advantage worth using.
- `BUILD SUCCESSFUL` can hide a crashed instrumentation run. Read the results
  XML. `07-testing.md` §7.4 lists the rest of these traps, and the list is
  deliberately unnumbered because it was mislabelled twice.

### 6.4 Privacy rules that are not negotiable

- **NFR-1:** nothing about a message leaves the device. No `INTERNET`
  permission in v1.
- Device-provider queries request **structural columns only** -- `_id`,
  `thread_id`, `read`, `date`. Never add a projection returning `body`,
  `snippet` or `address`.
- **Never log message bodies or full phone numbers outside debug builds.**
- **Never commit real SMS data** -- not an export, not an anonymised CSV, not
  the labelled corpus. `tools/corpus/README.md` is explicit about this.
- The owner's phone number and device serial must never appear in a test,
  fixture, doc, commit message or PR body. See §1 above for why there is no
  undo.

### 6.5 Two rules from `10-best-practices.md` §4 that bite most often

- **Rule 11:** a guard added for a fault nobody has observed is **rejected**
  unless the PR names the observation. Do not harden speculatively. If you
  think something is fragile, observe it failing first, then fix it and cite
  the observation.
- **Rule 12:** a device-test row or evidence paragraph says what was observed
  **by its property**, never by a name that identifies the repository owner.

### 6.6 Branches, PRs and history

- Branch, commit, push, **open a PR, stop**. Merging is the owner's decision,
  even when CI is green. **Never push to `main`. Never force-push `main`.
  Never merge your own PR** unless asked.
- If a push is rejected because the remote moved, **merge `origin/<branch>` and
  push again -- do not rebase and do not force-push.**
- **The `smoke/*` branches are immutable.** There are 37 of them; they hold the
  red controls cited as evidence in merged PRs. Never delete or rewrite one.
  `smoke/2.8o-crowded` in particular must never be merged -- its copy of the
  device script is deliberately stale.
- **Push the branch before any mutant campaign**, not after.

### 6.7 Docs are ground truth

`docs/` governs, not the code. Read `01-requirements.md` and
`02-architecture.md` before changing code, plus the doc for the area you touch.
**If code must differ from the design, update the doc -- and add an ADR in
`docs/adr/` for a changed decision -- in the same PR.** One step per PR,
following `06-implementation-plan.md`, with the tests `07-testing.md` lists for
it.

**All `TC-` ids, §7.2 row ids, step ids and ADR numbers are allocated by the
coordinating session.** Do not grep for the next free number -- that is how two
parallel steps both claimed row 44 and every cross-reference in six files had to
shift. Ask.

### 6.8 Using subagents

You are on the owner's machine, so you can fan out locally in a way the cloud
sessions cannot. Worth doing -- with two cautions.

**When it pays:** several genuinely independent pieces of work, each with a
self-contained brief. Walking three unrelated stages. Reading a large doc
section to answer one question. Running a long campaign while you do something
else.

**When it costs more than it saves:** a fresh agent starts cold and re-reads
`docs/` from nothing, and `07-testing.md` alone is very large. `CLAUDE.md` says
it directly -- hand work to a session that already knows the area before
starting a new one. Two agents re-deriving the same context is slower than one
doing both jobs.

**What a brief must carry**, because a subagent cannot see your conversation:
the goal, the files by repository-relative path, the constraints from §6.4 and
§6.6 that apply, what "done" looks like, and what it must **not** do. A brief
that says "test the inbox" will produce confident nonsense.

**Never let a subagent push, open a PR, or touch a `smoke/*` branch.** Those are
yours, and the human's.

**And do not take a subagent's report at face value.** Agents report success
they did not achieve. Verify the artefact -- read the file, check the run, look
at the diff -- before you repeat its claim to anyone. Several findings in this
repo came from exactly that check.

### 6.9 Skills worth invoking here

- **`test-driven-development`** -- for any regression test a bug in this sitting
  produces. NFR-8 requires one per fix.
- **`systematic-debugging`** -- before proposing a fix for anything you observe
  failing. Diagnose, then fix.
- **`verification-before-completion`** -- before claiming any stage passed.
  Evidence before assertions, which is this whole document's premise.
- **`security-audit`** or **`/code-review`** -- if the sitting changes code that
  touches the provider, intents, exported components or the lock.
- **`karpathy-guidelines`** / **`ponytail`** -- if a fix starts growing past the
  smallest change that solves it.

Skip the planning and brainstorming skills for this: the plan is already
written, and it is this document.

### 6.10 Reporting honestly

- **"Not reached" is a result.** Report it with the reason.
- A failure is reported with the observation, by property, not softened.
- If a run was skipped, say it was skipped. If a test failed, say so and give
  the output.
- Do not report a stage as done and verified unless it is both.
