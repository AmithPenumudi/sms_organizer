# 12. Interaction coverage: which options are tested together

Status: analysis at `307b0d22` (v1 scope). It is the appendix to `interaction-runbook.md`, which says what to run on a phone. It proposes tests. It adds none, and proposes no code change (`10` §4 rule 11).

**Since then step 2.23 removed the app lock (ADR-0052).** Dimension 5, function H and every row that names the lock are history: there is nothing left to test or to forbid there.

## 1. What this shows, in one page

- Single features are well covered. **Arrival is also well covered in combination**: block, mute, archive and the channel switches are tested against each other.
- **The gaps are where one feature deletes, hides or interrupts what another owns**: the app lock and the file picker, auto-clean and the SMS role, a waiting picture message and the archive, deleting a conversation and a scheduled message.
- **13 ranked gaps were found and 6 unknowns** (number 8 is withdrawn). Since then **2 and 3 are fixed** (#141, #142) and 1 (step 2.15) was cancelled with the app lock. Of the 13, 11 were plain JVM tests; one needs an emulator and one is partly reachable on the JVM.
- There are **26 dimensions, not about 17**: 9 settings, 5 per-conversation states, 8 platform states, 4 properties of a message.

**How far to trust it.** A pair marked tested rests on a test's **name** or a citation, not on a re-read of its body. "No shared code" is from reading the code paths, not from a tool. Pairs are cross-referenced between **dimensions**; the generated cases give the value-level combinations but have not each been looked up. No mutant was run and nothing was executed for this document.

## 2. Dimensions

| # | Dimension | Values | Classes used, and why |
|---|---|---|---|
| 1 | Theme | light, dark, system | left out of every matrix: no behaviour reads it |
| 2 | Mask codes during a call | off, on | with #19 as one "masking" state where only the product matters |
| 3 | Auto-clean one-time codes + N | off, N days | off; younger than N, at N, older |
| 4 | Auto-clean promotions + N | off, N days | the same |
| 5 | App lock + grace | off; every time, 30 s, 1, 5, 15 min | every time / finite. `graceSeconds == 0` is its own branch; the four finite values differ only in the number compared (`elapsed > grace`) |
| 6–9 | Channel switches: Personal, OTPs, Transactional, Promotional | on, off | one on/off "switch for this message's channel": one mapping, one lookup |
| 10 | Pinned | no, yes | |
| 11 | Archived | no, yes | |
| 12 | Muted | no, yes | |
| 13 | Sender blocked | no, yes | plus "one member of a group" where lists are built |
| 14 | Moved by the user (override) | none, a tab | none / moved; only auto-clean cares which tab |
| 15 | SMS role | held, lost | |
| 16 | Contacts permission | granted, denied | |
| 17 | Notification permission and system channel | allows, blocks | joined: both end in nothing posted |
| 18 | Device screen lock | present, removed | |
| 19 | Call state | idle, in call | |
| 20 | Exact-alarm grant | yes, no | |
| 21 | SIMs | present, removed | |
| 22 | Reboot between scheduling and firing | no, yes | |
| 23 | Sender is a saved contact | no, yes | |
| 24 | Sender kind | DLT `-P/-T/-S/-G`, suffixless or short code, RBM agent, number, group | left out: the classifier's own tests cover it, and after classification only the category is read |
| 25 | Message kind | SMS (single or multipart), MMS, MMS not yet downloaded | |
| 26 | Holds a one-time code | no, yes | |

## 3. Combinations that cannot exist, or cannot matter

| Excluded | Reason |
|---|---|
| App lock on with no screen lock **at the time of switching on** | refused (FR-P1). "Removed afterwards" is a real state and is kept |
| Blocked × channel switch, system notification setting, masking, code | a blocked message returns before any of them is read |
| Muted × system setting, masking, code | nothing is posted either way |
| Waiting MMS × switch, notification, masking, code | it is not classified or announced |
| "Every time" grace × "within the grace period" | there is no such period |
| Theme and font size × anything | rendering only |
| Pairs marked "no shared code" below | the two are read by different code, or are independent filters |

## 4. The matrix, by function

**T** a test has the two together. **S** one mechanism serves both and one side is tested. **G** gap, ranked in §6. **?** unknown, §7.

### A. A message arrives

| Pair | Status | Evidence or reason |
|---|---|---|
| blocked × muted | **T** | ArrivalMuteTest |
| blocked × archived | **T** | ArrivalUnarchivesTest |
| blocked × switch | **T** | TC-NOTIF-05 |
| blocked × kind | **G** | gap 11 (waiting); SMS and MMS are tested |
| muted × archived | **T** | OrganiseFlowTest, ArrivalMuteTest |
| muted × switch | **T** | TC-NOTIF-05 |
| muted × kind | **T** | SMS and MMS |
| archived × pinned | **T** | a pinned archived thread comes back pinned |
| archived × switch | **T** | TC-NOTIF-02 |
| archived × system | **S** | un-archive runs after the post, whatever it did |
| archived × kind | **G** | gap 3 (waiting); SMS and MMS are tested |
| switch × system | **T** | TC-NOTIF-13 |
| switch × contact | **T** | TC-NOTIF-03, the switch follows the verdict |
| switch × kind | **T** | TC-NOTIF-01 |
| switch × code | **S** | channel comes from the verdict |
| system × kind | **S** | one post function |
| call × contact | **S** | Copy OTP is offered independently of category |
| call × kind | **S** | one post function |
| call × code | **T** | SystemNotifierTest, ProcessIncomingSmsTest |
| contact × kind | **T** | ProcessIncomingMmsTest |
| contact × code | **T** | a personal message with a code |
| kind × code | **S** | one classify path |

Excluded: blocked×pinned (block returns before pin is read); blocked×system (nothing is posted); blocked×call (nothing is posted); blocked×contact (block is decided before the contact lookup); blocked×code (nothing is posted); muted×pinned (separate columns); muted×system (either one suppresses); muted×call (nothing is posted); muted×contact (separate reads); muted×code (nothing is posted); archived×call (no shared code); archived×contact (no shared code); archived×code (no shared code); pinned×switch (sort order only); pinned×system (sort order only); pinned×call (sort order only); pinned×contact (sort order only); pinned×kind (sort order only); pinned×code (sort order only); switch×call (switched off posts nothing); system×call (nothing is posted); system×contact (no shared code); system×code (no shared code).

**Pairwise set: 12 cases** cover every value pair of the rows above, out of 352 legal combinations.

<details><summary>The cases</summary>

| # | blocked | muted | archived | pinned | switch | system | call | contact | kind | code |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | no | no | no | no | on | allows | idle | no | SMS | no |
| 2 | no | no | yes | no | off | allows | idle | yes | MMS | yes |
| 3 | yes | yes | yes | yes | on | allows | idle | yes | waiting | no |
| 4 | no | no | no | yes | off | blocks | masking | no | MMS | no |
| 5 | no | no | yes | no | on | blocks | masking | yes | SMS | yes |
| 6 | no | yes | no | no | on | allows | idle | no | waiting | no |
| 7 | yes | no | no | no | on | allows | idle | no | MMS | no |
| 8 | no | yes | no | no | off | allows | idle | no | SMS | no |
| 9 | no | no | no | no | on | allows | idle | no | SMS | yes |
| 10 | no | no | no | no | on | allows | idle | no | waiting | no |
| 11 | no | yes | no | no | on | allows | idle | no | MMS | no |
| 12 | yes | no | no | no | on | allows | idle | no | SMS | no |

</details>

### B. Auto-clean selects and deletes

Every other pair here is two independent "keep this message" filters joined by AND. No combination of two keep-filters can delete something either one alone would keep, so they are excluded and not counted.

| Pair | Status | Evidence or reason |
|---|---|---|
| switches × age | **T** | AutoCleanTest boundary and each switch its own N |
| switches × pinned | **T** |  |
| switches × archived | **T** |  |
| switches × blocked | **G** | gap 6 |
| switches × contact | **T** |  |
| switches × contacts_perm | **G** | gap 7 |
| switches × moved | **T** |  |
| switches × role | **G** | gap 2 |
| switches × kind | **T** | MMS promotion; codes by SMS |
| contact × contacts_perm | **G** | gap 7 |

**Pairwise set: 9 cases** cover every value pair of the rows above, out of 2304 legal combinations.

<details><summary>The cases</summary>

| # | switches | age | pinned | archived | blocked | contact | contacts_perm | moved | role | kind |
|---|---|---|---|---|---|---|---|---|---|---|
| 1 | codes | younger | no | no | no | no | granted | no | held | SMS |
| 2 | codes | at N | yes | yes | yes | yes | denied | to Promotions | lost | MMS |
| 3 | promos | younger | no | no | no | no | denied | no | held | SMS |
| 4 | promos | at N | yes | yes | yes | yes | granted | to Promotions | lost | MMS |
| 5 | both | younger | no | no | no | no | granted | no | held | SMS |
| 6 | both | at N | yes | yes | yes | yes | denied | to Promotions | lost | MMS |
| 7 | codes | older | no | no | no | no | granted | no | held | SMS |
| 8 | promos | older | no | no | no | no | granted | no | held | SMS |
| 9 | both | older | no | no | no | no | granted | no | held | SMS |

</details>

### C. The inbox, Archived and Blocked lists

| Pair | Status | Evidence or reason |
|---|---|---|
| blocked × archived | **T** | blocked and archived is in neither |
| blocked × pinned | **S** | filter before sort |
| blocked × muted | **T** | muting is not blocking |
| blocked × moved | **T** | a move does not unblock |
| blocked × group | **T** | one blocked member keeps the group listed |
| archived × pinned | **T** |  |
| archived × muted | **T** |  |
| archived × moved | **S** | category is not used in Archived |
| pinned × muted | **S** | independent marks on one row |
| pinned × moved | **T** | moving a pinned conversation |
| moved × group | **T** | a group is always Personal |

Excluded: archived×group (keyed by thread); pinned×group (keyed by thread); muted×moved (separate); muted×group (keyed by thread).

**Pairwise set: 6 cases** cover every value pair of the rows above, out of 96 legal combinations.

<details><summary>The cases</summary>

| # | blocked | archived | pinned | muted | moved | group |
|---|---|---|---|---|---|---|
| 1 | none | no | no | no | no | no |
| 2 | none | yes | yes | yes | yes | yes |
| 3 | all members | no | no | yes | yes | no |
| 4 | all members | yes | yes | no | no | yes |
| 5 | one member | no | yes | no | no | no |
| 6 | one member | yes | no | yes | yes | yes |

</details>

### D. Deleting a conversation (ten-second undo)

The pair that matters is **scheduled pending × delete itself** (gap 4): `DeleteConversation` never looks at scheduled messages.

| Pair | Status | Evidence or reason |
|---|---|---|
| pinned × archived | **T** | a deleted conversation's pin and archive go with it |
| pinned × arrival_in_window | **S** | the spared thread keeps its row |
| muted × archived | **S** | one forget call |
| arrival_in_window × scheduled_pending | **S** | a sent scheduled message is a newer message |
| arrival_in_window × lock | **?** | the window lives in a ViewModel; see unknown 3 |

Excluded: pinned×muted (both go with the delete); pinned×scheduled_pending (separate); pinned×lock (separate); muted×arrival_in_window (separate); muted×scheduled_pending (separate); muted×lock (separate); archived×arrival_in_window (delete is offered in the inbox); archived×scheduled_pending (covered by the scheduled pair); archived×lock (separate); scheduled_pending×lock (separate).

**Pairwise set: 4 cases** cover every value pair of the rows above, out of 64 legal combinations.

<details><summary>The cases</summary>

| # | pinned | muted | archived | arrival_in_window | scheduled_pending | lock |
|---|---|---|---|---|---|---|
| 1 | no | no | no | no | no | off |
| 2 | no | no | yes | yes | no | off |
| 3 | yes | yes | no | no | yes | locks in window |
| 4 | yes | yes | yes | yes | yes | locks in window |

</details>

### E. A scheduled message fires

Recipient blocked or archived is a gap on its own (gaps 10 and 14), not through a second dimension.

| Pair | Status | Evidence or reason |
|---|---|---|
| lateness × role | **S** | refused send is FAILED; lateness is decided first |
| lateness × exact | **T** | AlarmManagerSchedulerTest, FireScheduledMessageTest |
| lateness × reboot | **T** | 59 and 61 minutes on boot |
| role × reboot | **S** | re-arm then refused send |
| sim × reboot | **?** | subscription ids across a reboot or SIM swap; phone |
| exact × reboot | **T** | re-arm |
| reboot × notifications | **S** | posted by the same notifier |

Excluded: lateness×sim (SIM is read only when sending); lateness×recipient (separate); lateness×notifications (state is stored either way); role×sim (a lost role fails before the SIM matters); role×exact (separate); role×recipient (separate); role×notifications (separate); sim×exact (separate); sim×recipient (separate); sim×notifications (separate); exact×recipient (separate); exact×notifications (separate); reboot×recipient (separate); recipient×notifications (separate).

**Pairwise set: 6 cases** cover every value pair of the rows above, out of 288 legal combinations.

<details><summary>The cases</summary>

| # | lateness | role | sim | exact | reboot | recipient | notifications |
|---|---|---|---|---|---|---|---|
| 1 | early | held | present | granted | no | normal | allowed |
| 2 | early | lost | present | not | yes | normal | allowed |
| 3 | within 1 h | held | removed | granted | yes | normal | off |
| 4 | within 1 h | lost | removed | not | no | normal | off |
| 5 | over 1 h | held | present | granted | no | normal | allowed |
| 6 | over 1 h | lost | present | not | yes | normal | allowed |

</details>

### F. Export and import

| Pair | Status | Evidence or reason |
|---|---|---|
| direction × format | **T** | ExportFlowTest, EncryptedFlowTest |
| direction × role | **T** | import refused without the role; export needs none |
| direction × lock | **G** | gap 1 |
| direction × thread | **G** | gap 13 (import into an archived thread) |
| direction × autoclean | **T** | the import result says auto-clean is on |
| format × role | **S** | one check before either reader |
| format × lock | **G** | gap 1 (the passphrase step adds a second wait) |

Excluded: format×thread (bytes only); format×autoclean (separate); role×lock (separate); role×thread (separate); role×autoclean (separate); lock×thread (separate); lock×autoclean (separate); thread×autoclean (covered under auto-clean).

**Pairwise set: 6 cases** cover every value pair of the rows above, out of 96 legal combinations.

<details><summary>The cases</summary>

| # | direction | format | role | lock | thread | autoclean |
|---|---|---|---|---|---|---|
| 1 | export | plain | held | off | normal | off |
| 2 | export | encrypted | lost | locks while the picker is open | blocked | on |
| 3 | import | plain | lost | locks while the picker is open | normal | off |
| 4 | import | encrypted | held | off | blocked | on |
| 5 | export | plain | held | off | archived | off |
| 6 | import | plain | held | off | archived | off |

</details>

### G. Where a one-time code can be read during a call

| Pair | Status | Evidence or reason |
|---|---|---|
| surface × masking | **T** | Inbox/Conversation/Blocked/Search masking tests; gap 12 (archived) |
| surface × kind | **S** | one mask function on the body text |
| masking × kind | **S** | one mask function on the body text |

**Pairwise set: 14 cases** cover every value pair of the rows above, out of 28 legal combinations.

<details><summary>The cases</summary>

| # | surface | masking | kind |
|---|---|---|---|
| 1 | conversation | setting on, in call | SMS |
| 2 | conversation | off or idle | MMS |
| 3 | inbox | setting on, in call | MMS |
| 4 | inbox | off or idle | SMS |
| 5 | archived | setting on, in call | SMS |
| 6 | archived | off or idle | MMS |
| 7 | blocked | setting on, in call | SMS |
| 8 | blocked | off or idle | MMS |
| 9 | search | setting on, in call | SMS |
| 10 | search | off or idle | MMS |
| 11 | notification | setting on, in call | SMS |
| 12 | notification | off or idle | MMS |
| 13 | copy or forward | setting on, in call | SMS |
| 14 | copy or forward | off or idle | MMS |

</details>

### H. Coming back through the app lock

| Pair | Status | Evidence or reason |
|---|---|---|
| grace × away | **T** | AppLockTest, AppLockActivityTest |
| grace × screen_lock | **S** | the gate reads capability after locking |
| grace × entry | **T** | rotation with every time |
| away × screen_lock | **T** | TC-LOCK-02, 03 |
| away × entry | **G** | gap 1 (file picker); tap and share are covered by ADR-0027 and activity state |

Excluded: screen_lock×entry (entry state is outside the gate).

**Pairwise set: 11 cases** cover every value pair of the rows above, out of 30 legal combinations.

<details><summary>The cases</summary>

| # | grace | away | screen_lock | entry |
|---|---|---|---|---|
| 1 | every time | beyond | present | launcher |
| 2 | finite | within | present | launcher |
| 3 | finite | beyond | removed | notification tap |
| 4 | every time | beyond | removed | shared text |
| 5 | finite | within | removed | shared text |
| 6 | every time | beyond | present | rotation |
| 7 | every time | beyond | present | file picker returns |
| 8 | finite | within | present | rotation |
| 9 | finite | within | present | file picker returns |
| 10 | every time | beyond | present | notification tap |
| 11 | finite | within | present | notification tap |

</details>
## 5. Sequences pairwise cannot see

| Sequence | State |
|---|---|
| archive → SMS or MMS arrives → back in the inbox, notified | tested |
| pin → archive → arrives → back, still pinned | tested |
| archive → picture not yet downloaded arrives | tested since #142 (was gap 3) |
| delete → undo; delete → message arrives in the window | tested |
| **schedule → delete the conversation → time comes** | **gap 4** |
| schedule → reboot → fires, on time and late | tested with a stand-in for the reboot; device row 2.6-a |
| schedule → edit → old alarm fires | tested |
| lock → message arrives → unlock | a source scan keeps the receive path free of the lock; device row 2.8-b |
| **lock on → open a file picker → return after the grace period** | **gap 1** |
| block → message arrives → unblock → it is back in the list | tested for the list |
| **… → and in the right tab** | **gap 5** |
| move → undo | tested, category and date |
| channel off → message → on → next one notifies | tested |
| mute → message → unmute | tested |
| role lost → scheduled send fires | tested |
| role lost → auto-clean runs | handled since #141 (was gap 2) |

## 6. Uncovered interactions, ranked by how likely a real defect is

"Behaviour" says whether the code does something plainly wrong if the reading is right, or does something no requirement speaks to (the owner decides before a test can assert anything).

| # | Interaction | What the code does, as read | Behaviour | Needs |
|---|---|---|---|---|
| 1 | **App lock × export or import** | The system file picker backgrounds the app. Past the grace period (at once with "every time") the gate removes all content, including the three `rememberLauncherForActivityResult` registrations in `BackupRoute`. ADR-0027 records that navigation state is lost; it does not mention results from a picker. Whether the export still runs, runs unseen, or is dropped is **not known** | likely defect (**moot pending the app-lock removal in step 2.23**) | Robolectric for the gate and launcher; emulator or phone for the real picker (near row 2.8-c) |
| 2 | *Closed: auto-clean × SMS role lost* (#141) | `AutoClean` now does nothing without the role, and a delete that removes fewer rows than asked keeps the labels of what is left. `DeleteConversation` is left unchecked **on purpose, and is not an open gap** (`04` §3): read-only mode has no screen to delete from, and the only window, the role lost inside the 10 s undo delay, is unobserved (`10` §4 rule 11) | **closed** | — |
| 3 | *Closed: archived × picture not yet downloaded* (#142, ADR-0043, `TC-ARCH-04`) | A new waiting message now un-archives its thread, unless the sender is blocked. It still posts no notification, which ADR-0043 leaves open. `06` 1.5d-i's "the thread goes bold" predates Archive | **fixed** for the archive; notification open | — |
| 4 | **Delete conversation × pending scheduled message** | `DeleteConversation` does not look at scheduled messages. It will still send, to a conversation the user removed | unspecified | JVM |
| 5 | **Block → unblock × category** | A blocked arrival is stored with no label. Unblocking labels nothing. It waits for the catch-up, once per process, so the thread can sit in the wrong tab until the app is next started | likely defect | JVM |
| 6 | **Auto-clean × blocked sender** | Auto-clean never reads the block list. A blocked message is deletable only once a scan or catch-up has labelled it, so whether the Blocked folder is cleaned depends on timing | unspecified, and not consistent | JVM |
| 7 | **Auto-clean × contacts permission denied** | A refused lookup reads as "not a contact", so the protection for saved contacts is silently off. Reaches only messages labelled Transactional-with-a-code or Promotional | likely defect, narrow | JVM |
| 8 | *Withdrawn: search × blocked sender* | Blocked messages staying searchable is a documented decision (`06`, "Blocked messages stay searchable") | **not a gap**; the first version of this table had it wrong | — |
| 9 | **Group × one blocked member sends** | The arrival check is per sender: no notification, no label, no un-archive, while the group stays listed | unspecified | JVM |
| 10 | **Scheduled send × recipient since blocked** | It sends | **decided** (D5): to be made unreachable | JVM |
| 11 | **Blocked × picture not yet downloaded** | The push receiver does not consult the block list, so a blocked sender's picture is still fetched, on the user's data | unspecified | JVM |
| 12 | **Masking × Archived list** | Archived uses the same row as the inbox, which masks. No test says so | coverage only | JVM |
| 13 | **Import × archived thread** | Imported messages land in the archived thread and stay out of sight | unspecified | JVM |
| 14 | **Scheduled or composed send × archived thread** | Only arrivals un-archive; the sent message stays in Archived | unspecified | JVM |

**Phone or emulator:** 1 (in part) and 2. Everything else is a JVM or Robolectric test. None of the 13 needs the owner's phone before an emulator has been tried.

### 6.1 What the test bodies say (items 2 to 5 and 7)

"Tested" elsewhere in this document rests on names. These were read.

| # | Tests read | Verdict |
|---|---|---|
| 2 | `AutoCleanTest` "a provider that refuses the delete…", both "refused … leaves the labels" tests | **Gap holds.** Every one models refusal as a **thrown** exception. None has a delete that returns normally and removes nothing, and the fake cannot express it. The names are true only of the throwing case |
| 3 | `ArrivalUnarchivesTest`, both arrival tests | **Gap holds.** "an MMS in an archived thread" feeds a downloaded `IncomingMms` to `ProcessIncomingMms`. No test has a waiting row in an archived thread. `06` 1.5d-i's reason for not announcing a waiting message ("the thread goes bold") was written before Archive existed, and a bold row in Archived is not seen |
| 4 | `DeleteConversationTest`, all five | **Gap holds.** Nothing mentions scheduled messages, and `DeleteConversation` has no scheduled dependency. A scheduled row is tied to an address, not a thread |
| 5 | no test names a label or tab after an unblock | **Gap holds** |
| 7 | `AutoCleanTest` "a code from a saved contact is kept" | **Gap holds.** Contacts are a map in the test; a denied permission is never modelled |

Item 1 is step 2.15 and was not examined further.

The verdicts for 2 and 3 above are as read **before** #141 and #142.

### 6.2 Collapsed dimensions: is one value the dangerous one?

| Collapsed | Dangerous value | Effect |
|---|---|---|
| Grace: every time / finite | **every time** (`graceSeconds == 0`): the gate locks on every return, so item 1 would happen on every picker use. A finite value needs the user to stay in the picker longer than it, least likely at 15 minutes | rank unchanged (already first) |
| SIM: present / removed | there are three: **unspecified** (the single-SIM default, its own branch), present, removed | unknown 1 stands; add "unspecified" to any SIM case |
| Scheduled message: one "pending" | `MISSED`, `FAILED` and `INTERRUPTED` rows also keep their text and offer a send. **Pending** is the one that sends by itself | item 4 covers more: the question below asks about both |
| SMS role: held / lost | "lost, **but the app can still read**" is the only value that reaches item 2 | sharper, rank unchanged |
| Auto-clean N | none: N is only a cutoff | none |
| Sender kind: **left out** | a sender that cannot be replied to (a header) filed as **Personal** (moved there, an unrecognised shape, or a failed classification) is offered Reply on its notification | new candidate, low; what the reply then does is not observed |

So no ranked item moves. The one miss came from **leaving a dimension out**, not from collapsing one. The 68 cases were generated from the collapsed values and understate the value combinations by that much.

The behaviour marked "unspecified" above was **decided by the owner on 2026-12-28** (§6.3).

### 6.3 Decision log: the owner, 2026-12-28

Eighteen decisions, each **decided by the owner on 2026-12-28**, and one by the coordinating session, marked as such. They are requirements, not assumptions. The matrix above can be regenerated; this cannot. **`01` and the ADRs do not yet say most of them**; that is the coordinating session's to allocate. "Built" is as read on this branch with `main` merged; nothing was run.

| # | Asked | Chosen | What it costs | Built? |
|---|---|---|---|---|
| D1 | You delete a conversation that has a message scheduled to that number. Should it still send? And a failed one? | It does not send; pending or failed, it goes with the conversation | a delete now also discards something the user wrote | **no**: `DeleteConversation` knows nothing of scheduled messages |
| D2 | Should auto-clean also delete old messages in the Blocked folder? | Yes (`FR-S8` widens; see D10) | see D10 | **partly**: a blocked message that is labelled and read is deletable today |
| D3 | Contacts access is taken away. Should auto-clean stop rather than treat friends as strangers? | It does not run | clean-up silently stops until access returns | **no** |
| D4 | You block someone who is also in a group. Should their group messages notify? | Yes. Blocking is for the one-to-one thread | a blocked person can still reach you through a group | **no**: they are silenced today |
| D5 | You schedule a message, then block that person | **You cannot block while a message to them is scheduled**: a dialog says to delete it or let it send, so "should it send?" does not arise (an earlier reading, "it does not send", was mistaken). D14 says what counts as scheduled | blocking takes an extra step | **no** |
| D6 | Should a blocked sender's picture messages be downloaded? | No | unblocking does not have the picture already | **no** |
| D7 | You import a backup into an archived conversation. Should it come back? | Yes | a restore can refill the inbox with archived threads | **no** |
| D8 | You send in an archived conversation. Should it come back? | No | your reply stays out of sight in Archived | **yes**; no test says so |
| D9 | With app lock on, may you reply from a notification without unlocking? | No **Superseded 2026-12-28: step 2.23 removed the app lock (ADR-0052).** | a reply takes an unlock. It **reverses `ADR-0027` decision 6**, which `LockIsolationTest` actively guards: whoever builds it must supersede the decision and change that test, and say so plainly in the pull request | **no: it replies today, deliberately** |
| D10 | Blocked messages are stored unread and auto-clean never deletes unread ones. Should it remove **every** old blocked message? | **Yes: by age alone**, read or unread, advertisement or not | **it cannot be undone; this is the most destructive thing in `FR-S8`** | **no** |
| D11 | Retry on a failed message also sends. Should it need unlocking? | No. **Only Reply does** **Superseded 2026-12-28: step 2.23 removed the app lock (ADR-0052).** | someone holding the locked phone can make it send. The owner was shown that and chose it | **yes** (today's behaviour) |
| D12 | Should you be told about a picture that has not downloaded yet? | No. One alert per message, when it lands (step 1.5d-i stands) | **a picture whose download fails is never announced**; the only sign is "Download failed" in the thread | **yes** (today's behaviour) |
| D13 | If someone is already blocked, may you schedule or send a message to them? | **No. Refused.** The rule closes in both directions | to write to a blocked contact you unblock first | **no**: nothing on a send path reads the block list |
| D14 | Do failed or interrupted messages stop you blocking? | **No. Only a genuinely pending scheduled message does.** You can always block a spammer | a failed message to a blocked contact stays on the Scheduled screen | **no** (part of D5) |
| D15 | What if contacts access was never granted? | Auto-clean is **unavailable**, and the switches say why rather than silently doing nothing | no clean-up at all for someone who declines contacts; the owner accepted that over running without the saved-contact protection | **no** |
| D16 | Does the Blocked folder get its own switch and age? | No. It **rides the two existing switches**; with neither on, Blocked is not cleaned | Blocked cannot be cleaned on its own | **no** |
| D17 | Inside Blocked, do pinned conversations, your own sent messages and undated messages go too? | **All of them** | **an undated message has no usable date, so its age was never established: a feature whose rule is age deletes something whose age is unknown. Deliberate, not a bug** | **no** |
| D18 | With app lock on, does the call screen's quick reply need unlocking? | **Yes** **Superseded 2026-12-28: step 2.23 removed the app lock (ADR-0052).** | a quick reply during a call takes an unlock | **no: it sends today, deliberately** (`ADR-0027` decision 6: nothing without a screen consults the lock) |

**D18 reframes D9.** The rule is not "notification actions consult the lock". It is: **anywhere that composes and sends new content requires unlocking**. Retry is exempt (D11) because it re-sends content already approved. It was to be built by step 2.21, cancelled with the app lock.

**A coordinating session's decision, not the owner's (CD1), reversible if the owner disagrees:** when both auto-clean switches are on with different ages, Blocked uses the **longer** age. The deletion cannot be undone, ignores type and reaches pinned and undated messages, so an ambiguous setting should delete less.

**A second coordinating session's decision (CD2), reversible:** the 1,000-per-run cap **applies** in Blocked. It is the most destructive path in the feature (any type, by age alone, pinned, sent and undated messages included, not undoable), so it should be the most bounded, not the least. And the owner has been shown the number: the auto-clean dialog on their phone says up to 1,000 of each kind go each day, which exempting Blocked would make false.

**Why D10's rules look inconsistent and are not.** Outside the Blocked folder, auto-clean keeps unread messages and anything from a saved contact, because the user might still want them. Inside it, the user has already said they do not. So the usual refusal rules do not apply there. Do not "fix" this.

**Why D11 is asymmetric on purpose.** Retry re-sends a message the user already composed and approved; Reply composes new content. It is a decision, not a gap to close later.

**Why D14 is not the stricter reading.** Counting failed messages would look more consistent, and is wrong: the purpose of D5 is to stop a message going to someone you have just blocked, not to make blocking conditional on tidying your outbox.

**The principle in D7 and D8:** what arrives brings a thread back; what you send does not. `FR-M15` in `01` now says so. `ADR-0043` still holds, since a waiting picture is incoming.

**D1 and D5 are deliberately different answers to one tension:** deleting a conversation takes its scheduled message with it; blocking is refused while one is pending.

**Still open, for the owner**
- Should a failed picture download be retried? (D12 settles only the notification.)

**For whoever builds these, to answer and not to guess** (to be asked of the owner when the work is allocated, not before)
- D1: the delete is deferred ten seconds. What happens to a message that falls due inside that window?
- D13: what does a refusal look like from the call screen's quick reply, which has no screen of ours to show a dialog on?

**Built:** D8, D11 and D12 describe what the app does today. **The other fifteen are new work** (D2 is partly there), and cannot be asserted on a phone until built.

### 6.4 Combinations to forbid rather than define

**The standing caution: a forbidden state is only forbidden once you have enumerated every route in, and the routes are usually found in the code, not in the decision.** Three rules written on 2026-12-28 were found leaky at a seam nobody was watching: blocking's two orderings, the revival of a failed scheduled message, and the call screen outside the notification layer.

**When a feature is removed, search for what breaks if it is gone, not for what mentioned it.**

An unreachable state needs no behaviour and no test; a reachable one needs both, for good. **Forbidding a combination only works if every route into it is forbidden.** A rule that blocks one ordering and not the other does not make the state unreachable; it makes it rarer and harder to find. So each entry lists its routes, as traced in the code; a route not traced is a route not closed.

**Already unreachable**

| State | Routes | Closed by |
|---|---|---|
| deleting while the app is not the SMS app | the inbox and conversation screens; notification actions (none deletes) | only onboarding is composed (TC-ROLE-07). The role lost inside the 10 s undo window is left open, unobserved (`04` §3) |
| auto-clean running without the SMS role | the daily worker; the role going mid-run | the role check in `AutoClean`, and the short-delete check for the mid-run case (#141) |

**Decided, not built**

| State | Every route to close |
|---|---|
| a message scheduled or going to a blocked contact (D5, D13, D14) | (1) **Block** with one pending: one entry point, the conversation screen's block, so check in `BlockSender`. (2) **Schedule** to a blocked contact: `ScheduleMessage`. (3) **Revive**: block while a scheduled message has failed, been missed or interrupted (allowed, D14), then Retry, Send now or Send again, on the screen or the notification: all through `SendScheduledNow`, which puts it back to pending. (4) **Send**: conversation composer, new-message screen, call-screen quick reply and notification reply, all through `SendMessage`. (5) **Retry** on a failed bubble or its notification: `RetrySend` **does not go through `SendMessage`**. Numbers must be compared by the block key, not as typed. **So the guard belongs where a message is sent, not only where it is scheduled** |
| auto-clean running without contacts access (D3, D15) | the daily worker; the preview in Settings; turning a switch on; access revoked mid-run; access never granted |
| *Historical, superseded by step 2.23:* new content sent without unlocking (D9, D18). No call-screen guard was built; sending from there is deliberate today (`ADR-0027` decision 6) | the notification **Reply** action, including one already posted before the lock was turned on; the **call-screen quick reply** (`HeadlessSmsSendService`). The in-app screens and a shared-text intent are already behind the lock. Retry is exempt (D11) |
| a blocked sender's picture being fetched (D6) | the automatic fetch on the push; a redelivered push after a failure; the **Download** button (`DownloadWaitingMms`), if a waiting row is stored. A push naming no sender cannot be checked |

**Candidates, not decisions**

| State | Every route to close |
|---|---|
| Reply offered to a sender that cannot be replied to (§6.2) | the notification action; the conversation composer for that thread |

The app lock × file picker (gap 1) and a removed SIM cannot be forbidden this way: the picker and the SIM are outside the app's control. In the pairwise set, "recipient blocked" in function E is an impossible value once all five routes are closed. It is possible today, so the cases are left as generated.

## 7. Unknown: could not be judged from the code

1. **Scheduled send × a SIM removed or swapped**, or ids changing across a reboot. Needs a phone with two SIMs.
2. **Notifications off × a scheduled message that did not go.** FR-M21 says the app "says plainly". Whether anything outside the Scheduled screen says it was not traced.
3. **Delete's undo window × the lock engaging or the app being left.** The delete lives in a ViewModel; whether it commits, or is dropped (the safe direction), was not established.
4. **Role lost × notifications already posted:** their Reply, Mark read and Copy actions. A reply that cannot be sent is logged and tested; what the user sees is not.
5. **App lock × actions on a notification.** Reply works while locked, by design (the lock covers screens). Whether the owner expects that is a question, not a gap.
6. **Lock × a half-written scheduled edit** (`rememberSaveable` inside content that is removed): probably lost, as ADR-0027 accepts for drafts.

## 8. Checked and found not to be gaps

- **Move to Promotions × auto-clean:** a move rewrites all of the sender's labels to `USER_OVERRIDE`, which auto-clean never deletes.
- **Masking × search, Blocked, conversation, copy, forward, notification:** each tested.
- **Block, mute, archive, channel switch against each other on arrival:** tested.
- **Import × auto-clean:** the import result already says auto-clean is on.
