# Interaction runbook: the combinations, on the owner's phone

For the session on the owner's machine, with the phone on `adb`. **Not to be started before the owner has agreed to it.** It covers combinations only; single features are `11-device-acceptance-walkthrough.md`, and `11` §1 (capture freely, commit nothing, report by property) governs every step here. The reasons for what is in and out are in `12-interaction-coverage.md`.

## What it costs

**Not to be started until the owner agrees to it.** The product questions were answered on 2026-12-28 (`12-interaction-coverage.md` §6.3). The build under test must include #141 and #142.

### What the owner's decisions of 2026-12-28 change here

| Decision | In this runbook |
|---|---|
| D8, sending does not un-archive (built) | **assert it**: step 3.5 |
| D1, delete removes the scheduled message (**not built**) | step 2.7: expect it to still be there until built. Record **not reached**, not failed |
| D2 and D10, auto-clean removes every old blocked message (**mostly not built**) | step 1.4: record the count only. **Once built, confirming auto-clean deletes blocked messages whatever they are, pinned, sent and undated ones included: never confirm it on this phone** |
| D3, auto-clean stops without contacts (**not built**) | step 1.6: the count will rise until built. Record **not reached** |
| D8, D11, D12 (today's behaviour) | step 3.5 (D8) and step 3.4 (D12). D11 has no step |
| D4 to D7, D9, D13 to D18 (**not built**; D5 is "a contact with a scheduled message cannot be blocked") | no step. Do not test them on the phone yet |

**About 75 to 100 minutes, in blocks you can stop between. The owner is needed for about 35 of them.** These are estimates; nothing here has been run.

| Block | What | Owner needed | Minutes |
|---|---|---|---|
| 0 | Baseline and safety export | 3 min (passphrase) | 10 |
| 1 | Auto-clean counts, never confirmed | no | 15 |
| 2 | Organise and delete, on synthetic threads | no | 20 |
| 3 | Arrivals (second phone) | yes | 15 |
| 4 | App lock | yes (unlocking) | 10 |
| 5 | A phone call | yes | 5 |
| 6 | Without the SMS role | 2 min (role dialog, if `adb` cannot) | 5 |
| 7 | Clean up and hand back | 2 min | 5 |

Each block ends with the settings it changed put back, so stopping after any block is safe. **If stopping early, run block 7.**

## Read before agreeing

1. **The local session reads screen dumps of a real inbox**, and what it reads goes to its model provider. `11` §1 allows reading; the owner should know.
2. **Budget: at most 10 deletions, Promotional only.** This plan deletes **7 messages, all synthetic, all Promotional**, and keeps 3 unused. **No real message is deleted.** If any step would need more, stop and ask.
3. **Auto-clean is never confirmed.** Confirming either switch can delete up to 1,000 real messages, and the daily work starts soon after.
4. **Opening a real unread thread marks it read**, and the app has no "mark unread". No step opens a real thread.

### Everything that writes to the phone

| Write | Where | Reversible? | If declined, unproven |
|---|---|---|---|
| Import 7 synthetic messages | block 1 | yes: they are the 7 deletions below. A kept row is a junk thread | all of blocks 1, 2 and part of 4 |
| Save the second phone's number as a contact | block 1 | yes: delete the contact | auto-clean × contacts permission (gap 7) |
| Pin, mute, archive, block on synthetic threads | block 2 | yes | the matching delete case |
| Delete 7 synthetic messages | blocks 2, 4 | **no** (they are synthetic; re-importing the file restores them) | delete × pinned, muted, archived, blocked, scheduled, lock |
| One scheduled message, one day ahead, cancelled | block 2 | yes: never sent | delete × scheduled (gap 4) |
| 3 or 4 SMS from the second phone arrive | block 3 | **not deleted by this plan**: they stay, from the owner's own number | arrival × archive, block, channel switch |
| 1 MMS from the second phone | block 3 | **no**: it stays; it is not a Promotional message | waiting MMS × archive (gap 3) |
| Archive one real thread that holds a code, if none is archived (5.2) | block 5 | yes: unarchive | masking × Archived (gap 12) |
| One SMS sent from the app to the second phone | block 3 | **no**: sent, and it stays | sending leaves a thread archived (D8) |
| One export file, encrypted | block 0 | delete the file | no safety net |

## The data each deleting step uses, and what a pass then proves

| Steps | Fixture | A pass proves | It does not prove |
|---|---|---|---|
| 2.1 to 2.6, 4.3 | a synthetic message written by the app's **Import** | the delete removes the provider row and the app's labels for a thread the classifier filed as Promotional | anything about arrival: the receiver never ran |
| 2.7 | the same, with the second phone's number | the same, and what happens to a message scheduled to that number | the same |
| block 3 (nothing deleted) | real SMS from the second phone | the arrival path | — |

**Why Import and not an instrumented seeder.** `SeedInboxTest` writes rows straight into the provider, not through the receiver, and many are not Promotional, so under the deletion limit they could never be removed. The injector that does use the receiver (`SimulateIncomingSms`, ADR-0035) has no component; its only caller is a test that sends its own fixed cases and deletes them. Receiver-path fixtures on this phone would need a small new instrumented test that takes a sender and a body, run with `adb shell am instrument` and **not** through Gradle's connected tests, which uninstall the app. That is a step to allocate, not part of this runbook.

## Settings, and why this order

Expensive changes happen once: the app lock (block 4) and the SMS role (block 6) are each turned one way and back. Contacts permission, one channel switch and call masking are each toggled once. No theme or font changes: no behaviour reads them. No reinstall, no reboot.

## Block 0. Baseline

| Step | Do | Observe |
|---|---|---|
| 0.1 | `tools/device/device-report.ps1`, no switches | build, date, role, counts. **Keep them: every result cites the build** |
| 0.2 | Check: the debug build holds the SMS role; a device screen lock exists; a second phone is at hand | if no role, do `11` stages A and B first. **Never set or change the screen lock**: without one, skip block 4 |
| 0.3 | Settings: both auto-clean switches **off**, app lock off, masking off, all four channel switches on | **if an auto-clean switch is already on, stop and tell the owner** |
| 0.4 | Export, **encrypted**, to a file (the owner types the passphrase; the session does not learn it) | it reports a count. Do not pull the file to the computer |

## Block 1. Auto-clean, by its own count

**Rule for this block: never tap inside the confirmation dialog.** Read the count from the dump, then `adb shell input keyevent BACK`, then check both switches are off. After the block, check again.

Make the file: seven `<sms>` elements, `type="1"`, `read="1"`, `date` 100 days ago. Six senders `AX-SYNTAA-P` to `AX-SYNTAF-P`; the seventh is the second phone's number. Every body: `SYNTHETIC n flat off, shop now` (no amount, no code, no account word). Push it with `adb push`.

| Step | Do | Expect |
|---|---|---|
| 1.1 | Turn on promotions, longest N, read the count, BACK | a number **P0** (record it) |
| 1.2 | Import the file (Settings, Backup). Repeat 1.1 | 7 imported; count **P0 + 7** |
| 1.3 | Pin thread AA. Repeat 1.1. Unpin | **P0 + 6** |
| 1.4 | Block thread AE's sender. Repeat 1.1 (leave it blocked for 2.5) | gap 6: **P0 + 7** means blocked messages are cleanable. Record which |
| 1.5 | Save the second phone's number as a contact. Repeat 1.1 | **one fewer than 1.4 showed** |
| 1.6 | `adb shell pm revoke app.smsorganizer.debug android.permission.READ_CONTACTS`, reopen, repeat 1.1. Then `pm grant` it back | gap 7: **a count higher than 1.5's** means saved contacts lose protection when the permission is denied |
| 1.7 | Both switches off? | yes. **Stop and report if not** |

## Block 2. Delete, crossed with organising

Find the synthetic threads with search (`SYNTHETIC`). Running total of the budget is in the last column.

| Step | Do | Expect | Deleted |
|---|---|---|---|
| 2.1 | AA: delete the conversation, **Undo** | back, same tab | 0 |
| 2.2 | AA: delete, wait 15 s; then `adb shell am force-stop`, reopen | gone, and stays gone | 1 |
| 2.3 | AB: pin it, delete it, wait | gone; no empty pinned slot | 2 |
| 2.4 | AC: mute, archive, unarchive, delete | still muted after unarchiving; gone | 3 |
| 2.5 | AE (blocked): open from the Blocked folder, delete its message | Blocked folder no longer lists it. **There is no "delete conversation" there** | 4 |
| 2.6 | AD: archive it, open from Archived, delete its message | Archived no longer lists it. **Archived offers no thread delete** | 5 |
| 2.7 | Seventh thread (second phone): schedule a message to it **one day ahead**; delete the conversation, wait; open Scheduled | gap 4: record whether the message is still scheduled. **Then cancel it** | 6 |

## Block 3. Arrivals

The owner sends from the second phone. Texts contain `flat off, shop now`, so they file as Promotional. Its contact from 1.5 makes them Personal: **delete the contact first.**

| Step | Set up, then send | Expect |
|---|---|---|
| 3.1 | Archive the second phone's thread (send one SMS first to make it) | the next one brings it back and notifies |
| 3.2 | Archive it; switch off the channel it posts on | back in the inbox, **no** notification. Switch on again |
| 3.3 | Block the sender; send | in Blocked, no notification. Unblock: **which tab is it in now, and after `am force-stop`?** (gap 5) |
| 3.4 | Archive it; turn mobile data and Wi-Fi off; send an **MMS** | the thread is back in the inbox (#142), and **nothing** announces it (ADR-0043 leaves that open). Data back on |
| 3.5 | Archive the second phone's thread; send one SMS to it from the app | D8: the thread **stays** in Archived. **A real SMS is sent**, and the sent message stays: it is not Promotional |

## Block 4. App lock (owner unlocks)

**Moot pending the app-lock removal in step 2.23: do not run this block.** Thread AF, which 4.3 would have deleted, is deleted in block 7 instead, so the total stays 7 of the 10.

**Steps 4.1 and 4.2 are about gap 1, now step 2.15: skip them unless that step asks for a phone result.**

Turn the lock on, grace **every time**.

| Step | Do | Expect | Deleted |
|---|---|---|---|
| 4.1 | Settings, Backup, **Import** a second file holding only AF's message (still on the phone); choose it in the system picker; unlock | gap 1: a working import answers "0 imported, 1 already there" and writes nothing. Record what the app shows | 0 |
| 4.2 | Same with **Export** (encrypted) | gap 1: is there a file, is it non-empty, did the app say so? Delete the file |
| 4.3 | Delete AF, and **at once** press Home; wait 15 s; return and unlock | record whether the delete happened | 7 |

Turn the lock off.

## Block 5. During a call

| Step | Do | Expect |
|---|---|---|
| 5.1 | Masking on; the second phone calls; answer | warning on the inbox |
| 5.2 | Without opening any thread, look at the list previews: inbox, **Archived** (archive a thread with a code first, or use one already there), Blocked, search results for `OTP` | codes masked in each (gap 12). Report by property |
| 5.3 | Hang up; masking off; unarchive anything archived here | |

## Block 6. Without the SMS role

While the app is not the default it shows **only the onboarding screen**: there is nothing to tap, so delete, archive and mark-read in read-only mode cannot be attempted from the app. What can:

| Step | Do | Expect |
|---|---|---|
| 6.1 | Have one notification from 3.x still in the shade (else send one). Remove the role (`07` §7.1) | onboarding only |
| 6.2 | Tap **Mark read** on the old notification; then **Reply** with a word | nothing marked read, no crash. Reply: record what the user is told. **Declining Reply avoids a real SMS** |
| 6.3 | Restore the role | inbox back; the thread still unread |

## Block 7. Clean up and hand back

Delete the AF conversation (see block 4; deletion 7); delete the contact if still there; unblock every synthetic and second-phone sender; delete the export files; check both auto-clean switches are off, lock off, channels on, masking off; `device-report.ps1` again; hand the role back to the owner's usual SMS app and confirm it (`11` stage M). **Report: "deleted N of 10 permitted, all Promotional, all synthetic".**

## Not on this phone, and why

| Left out | Reason | Where instead |
|---|---|---|
| Auto-clean deleting anything, either switch | the OTP switch deletes non-Promotional; the promotions switch takes up to 1,000 real messages; the phone has one message store, so synthetic data does not contain it | JVM (selection), emulator |
| Auto-clean after the role is lost | fixed in #141, and would need auto-clean confirmed | CI |
| Delete in read-only mode from the app's screens | unreachable: onboarding covers them | not a case |
| Hidden conversations | FR-P2 is not built (phase 5). **`11` step I7 asks for it and should not** | — |
| Simulated incoming SMS | **there is no such screen**: the 2.8g injector has no component, and only an instrumented test can call it (ADR-0035) | arrivals use the second phone. See "The data each deleting step uses" |
| Remove the screen lock with the app lock on | changes the owner's phone security; already `11` I6 | the owner's choice |
| Dual SIM, SIM removed before a scheduled send | physical | only if the owner wants it |
| Pairs already tested in CI (block × mute × channel on arrival, and the rest) | re-running by hand proves nothing new (`11` §5) | CI |

**What this does not reach:** of the gaps still open, blocks 1 to 5 observe 4, 5, 6, 7 and 12; block 3.4 checks the fix for 3 on a real carrier. Gaps 9, 10, 11, 13 and 14 are not run here and are cheap JVM tests once the owner has said what is correct. Gap 1 is step 2.15.

## Recording

One line per step: **passed**, **failed** (by property) or **not reached** (with why), with the build and date (`11` §4). A declined step is "not reached: declined". Several "record which" steps have no expected answer because no requirement gives one: bring those to the owner, do not mark them passed.
