# 0025. Import validates the whole file before it writes, de-duplicates on a stated key, and labels what it writes
Date: 2026-12-14 · Status: Accepted

## Context
Step 2.7b imports the XML that step 2.7a exports and that SMS Backup & Restore writes (ADR-0005, FR-B2). It is the one
feature that writes thousands of messages into the provider at once, and five things about it are decisions and not
details: what "already there" means, what makes a file unacceptable, when anything is written, what the app does about
the rows it wrote, and who may do it.

## Decision
**1. What "already there" means (the de-duplication key).** A message in the file is a duplicate of one in the provider
when four things match: **the address key, the exact `date` in milliseconds, the exact body, and the same box**
(inbox, sent, draft, outbox, failed or queued). The same text received and the same text sent are two messages.

The **address key** is where the rule needs saying, because an Indian inbox is full of senders that are not phone numbers:
- An address is **a phone number** when, after removing spaces, dashes, dots and parentheses, it is an optional `+`
  followed by **at least seven digits and nothing else**. Its key is **its last ten digits** (all of them when there are
  fewer), so `+919876500000`, `09876500000` and `98765 00000` are one sender. This is the rule ADR-0010 uses for contact
  search.
- **Anything else is compared as the exact string, trimmed and case-folded.** That covers a DLT header (`VM-HDFCBK`,
  `AX-HDFCBK-T`: letters, so no digits to take), a short code of fewer than seven digits (`56161`), and a sender that is
  a name. They are never reduced to digits, because two different brands can share digits and a header with no digits
  would otherwise match every other one.

Two messages in the *same file* that agree on all four are one message: the second is counted as a duplicate. SMS Backup &
Restore does the same, and a message repeated to the millisecond, from the same sender, with the same text, is not a
message the user can tell apart.

The key is held as **two independent 64-bit hashes** of those four fields, in a compact open-addressing table of two
`LongArray`s, built once per import from the provider's own rows. That is 16 bytes a message and a half-full table, so
half a million messages is tens of megabytes and not a gigabyte, and a false match needs both hashes to collide
(about 10^-28 at that size). **A false match would silently skip a message that is not a duplicate, which is a lost
message (NFR-3), so one 64-bit hash was not enough.**

**2. What makes a file unacceptable, and when anything is written.** Import **reads the file twice**. Pass 1 parses it
all and writes nothing: a document that is not well-formed (truncated, not XML), whose root is not `<smses>`, or one
of whose `<sms>` elements has no `address`, `date`, `type` or `body`, or a `date` or `type` that is not a number, is
refused **with the provider untouched** (TC-BAK-06). Pass 2 inserts. A file cut off mid-way is therefore never a
half-imported one: it fails in pass 1.
- `<mms>` elements are skipped without being read and **counted**, so the result says how many picture and group messages
  are in the file and were not imported (until 2.7d).
- An `<sms>` whose `type` is outside 1 to 6 is skipped and counted: this version of Android does not know what box it is.
- A `count` attribute that disagrees with what is in the file is not an error. It is what the writer expected when it
  began, and a message can arrive during an export.

**3. Pass 2 can fail part-way, and the answer is to run it again.** The provider is not transactional across batches. A
failure in pass 2 (a permission revoked, a full disk, the role lost) leaves the rows written so far and reports how many.
**Running the same file again adds only what is missing**, because of decision 1: that is the recovery, and it is why
de-duplication is not optional. Messages are written in batches of 100 (`applyBatch`), small enough for the binder's size
limit with 1,600-character bodies.

**4. Import labels what it writes.** A message written to the provider here is not broadcast to anyone, so nothing
classifies it, reconcile labels nothing (docs/04), and the scan only runs when no scan has completed for these rules
(ADR-0016). Left alone, a restored inbox sits in Personal. So **import classifies each received message it writes and
stores its label in the same batch loop**, through the same code the scan uses (`MessageLabeller`), with **no
notification**: these are history, not arrivals. A message that matched an existing row but has **no label** is labelled
too, which is what makes an interrupted import resumable to a complete result.

**This is load-bearing in a second way.** `ReconcileLabels` refuses to delete when *every* label is an orphan (ADR-0019),
which is exactly the state a restore from another app leaves (the provider's ids all changed). Once import has written
labelled rows, the old labels are no longer all of them and the next reconcile can clear them. **A change that makes
import stop labelling would silently re-strand those labels and nothing would fail**, so a test fails when it does. It
does not close docs/04's open "restore from another app" item: that is about the labels the app already had.

**5. Who may.** Only the default SMS app can write to the provider, so import is refused, with a plain explanation and
before the file is even opened, when the app does not hold the role (FR-M13, TC-BAK-05). Export does not need it.

**6. What import does not carry.** Archive, pin and mute are not in the format and are not restored (ADR-0005). A message
that was classified here before comes back classified again by today's rules, not by what it was labelled then.

## Consequences
- An import is idempotent on the same file, and the user can run it twice by accident.
- A file with a `date` the provider disagrees with by a millisecond is a different message. That is the intended side of
  an exact key: a loose key would merge two genuinely different messages.
- Auto-clean (FR-S8) runs on the imported messages like any others. If it is on, imported old promotional messages are
  cleaned at its next run, which is the user's own setting; the result screen says so when it is.
- The scan checkpoint is not moved by import. Imported rows have ids above it, and a later *new* scan (a rule change) reads
  them like any message.

## Alternatives considered
- **Exact address match.** Simplest, and doubles every message whose address is written two ways.
- **Digits-only key for everything.** Merges unrelated brand senders (`VM-HDFCBK` and `AX-HDFCBK` have the same digits: none).
- **One 64-bit hash.** Compact, and a collision loses a message with no error.
- **Parse and insert in one pass.** Half as much reading, and a corrupt file leaves a half-imported provider.
- **Let the scan label the imported rows.** It will not run (ADR-0016), and resetting its checkpoint reclassifies the whole inbox.
