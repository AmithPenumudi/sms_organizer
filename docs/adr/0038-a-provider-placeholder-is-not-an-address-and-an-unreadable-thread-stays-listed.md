# 0038. A provider placeholder is not an address, and a thread with no readable message stays listed
Date: 2026-12-16 · Status: Proposed

## Context
Seen on the owner's phone on 2026-12-16, in two screenshots a minute apart (not reproduced anywhere else yet): the inbox lists a row headed with the literal string `'UNKNOWN_SENDER!'` (single quotes and exclamation mark
included, as the provider stores it) with preview "Attachment"; opening it shows the title "Unknown sender" over "No messages in this conversation". **An earlier draft of this paragraph compared two numbers that do not compare**, and the comparison is withdrawn: it set the
provider's thread count beside the three tab badges. The badges count **unread conversations** (`InboxUiState.unreadByTab`,
FR-S2), not conversations, so the difference between them was never a count of threads the inbox fails to list. One run on the
owner's phone (2026-12-17, `docs/07` §5.3) reported 2,521 provider threads, 1,774 unread conversations across the three tabs,
and **3** threads holding no message rows at all.

Two defects are in that one row, and they are separate.

**1. The name (explained from the code, not yet run on a phone).** The inbox names a thread from the `canonical-addresses` table (`TelephonySmsDataSource.readConversations`); the conversation screen names it from the addresses of its
messages (`ObserveConversation`). The platform wrote its own placeholder into the first, so the row had an "address" and the title did not. `ContactRepository.nameFor` then shows an unsaved address as itself (`ContactNaming.kt`), so
a provider artifact reached the screen as a name. One screen said `'UNKNOWN_SENDER!'`, the other "Unknown sender"; both were the same thread.

**2. The thread.** A thread the `conversations` view lists, for which neither `sms` nor `pdu` gives a row our reader can show. **What that is, is not known**, and cannot be known from the code or from one photographed row.

## Decision
**1. The placeholder is dropped where the table is read** (`canonicalAddresses`, exact string `'UNKNOWN_SENDER!'`). A thread whose only recipient is the placeholder then has no address, and every screen already names that "Unknown sender"
(`inbox_unknown_sender`, `conversation_unknown_sender`), so the two screens agree by construction instead of by a second filter. In a group, only the placeholder goes; the other recipients stay named. TC-READ-14.
Exact match only: a looser rule (case-insensitive, or any `UNKNOWN_*`) would also hide a real address, and only the one string has been observed.

**2. A thread with no readable message stays listed.** The inbox keeps showing what the provider lists; this step does not drop it and does not change the preview. Dropping a thread changes which conversations the owner can see, on the
evidence of one row, and a thread that exists in the provider but is not shown is worse than an odd row, because the owner cannot open, block or delete what they cannot see. The row now reads "Unknown sender", which is true.

## Open position (recorded, not decided)
**What a thread with `message_count > 0` and no readable row is.** Either the thread really is empty (messages deleted, the count stale) or **our reader is wrong** and the provider holds messages we do not read, in which case the fix
is in the reader and this ADR's decision 2 should be revisited. What would settle it: **a count of such threads on a real device**, which `tools/device/device-report.ps1` on `claude/serene-pasteur-ms6be0` collects as
`threads_zero_messages`, and, for one such thread, a read of its `sms` and `pdu` rows by thread id. Until then nothing here claims the thread is empty.

## Correction (2026-12-29, step 2.28)
This ADR met the standard of docs/10 rule 15 before the rule existed: its first decision is headed "explained from the code, not yet run on a phone". What follows corrects the part that stood on the screenshots.

**The stored bytes of the placeholder have never been observed.** Decision 1's exact string is two ASCII quotes (U+0027) around
`UNKNOWN_SENDER!`; that came from two screenshots, which cannot tell U+0027 from a look-alike such as U+02BC. **`TelephonyPlaceholderAddressTest`
builds its fixture from the same constant as the code, so it passes whatever the provider stores:** it proves the filter matches the
string it was written with, and nothing about the provider. A claim in circulation that the stored value is wrapped in U+02BC has no
evidence in the repository, and is not adopted. **This ADR stays Proposed; no filter is changed.** The device report now asks the phone
for the code points (row 2.8l-a, ADR-0055); a fix, if the bytes differ, waits for that observation.

## Consequences
- The inbox row for that thread says "Unknown sender" with the avatar of a blank name, not `'UNKNOWN_SENDER!'`. Its preview still says "Attachment"; changing it is not done here.
- Another app's placeholder spelled differently is not caught. That is accepted: it is the one string observed.
- No change to which conversations are listed, so the tab counts do not move.

## Alternatives considered
- **Drop a thread the provider lists but no message backs.** Rejected for now: it hides a thread on the evidence of one row, before it is known whether the thread or our reader is wrong (above).
- **Fix only the name where it is drawn (`ConversationRow`).** Rejected: the placeholder would still be an "address" to blocking, the contact lookup and the Blocked folder; stopping it at the source gives one meaning of "no address".
- **A looser placeholder rule.** Rejected above.
