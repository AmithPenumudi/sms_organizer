# 04. How messages are stored

Status: draft v1 (2026-12-02).

## 1. Two stores, one rule

| Store | Owner | Holds | Encrypted? |
|---|---|---|---|
| **Telephony provider** (`content://sms`, `content://mms`, `content://mms-sms`) | Android | The messages themselves: sender, body, time, thread, read/seen, type (inbox/sent/outbox/failed), SIM (`sub_id`), MMS parts | By Android's full-disk/file-based encryption only |
| **App database** `smsorganizer.db` (Room + SQLCipher) | Our app | Everything *about* messages: category, reason, OTP, classifier version, sender overrides, blocked senders, conversation pins; later cards & reminders | Yes, AES-256 (SQLCipher) |
| **DataStore** `settings.pb` | Our app | User settings (auto-clean days, theme, notification options) | No (holds no message data) |

**The rule:** message content is never copied into the app database. The provider is the source of truth for messages; the app DB is a side table keyed by the provider's ids. Why:

- Switching to another SMS app, or uninstalling ours, never loses a message (NFR-9).
- No duplicate copies of OTPs and balances lying around.
- The provider is what other apps (backup tools, Google's own backup) already understand.

Exception planned for phase 4: extracted fields such as `amount`, `dueDate`, `pnr` are stored in the app DB (encrypted) because they are derived data the provider cannot hold.

### A third place, for a moment at a time

A downloaded MMS exists once more, briefly, before any of the above: as the raw
PDU the platform's MmsService writes into `MmsPduProvider` (step 1.5c-iii). It
has to, because the fetch happens in another process and a uri is the only thing
that crosses the boundary (docs/02 §4.1).

That file is a whole message in the clear -- sender, body and photo -- in the
app's cache directory, so:

- one file per download, named by a 32-character random token, in
  `cacheDir/pdu`, reachable only through an unexported provider;
- deleted in a `finally`, whether the message was stored, refused or unparseable;
- never read twice, and never the source of anything the UI shows: once parsed,
  the provider's own tables are the source of truth as everywhere else.

It is not encrypted, and nothing in v1 can encrypt it: the process that writes it
is Android's, not ours. Full-disk encryption is what protects it, which is the
same thing that protects the provider itself (§4).

## 2. What the Telephony provider gives us

Columns we use from `Telephony.Sms` (exact names, accessed only in `TelephonySmsDataSource`):

| Column | Use |
|---|---|
| `_id` | `smsId`, our key |
| `thread_id` | Conversation id (Android groups by address) |
| `address` | Sender / recipient (e.g. `AX-HDFCBK-T`, `+919876543210`) |
| `body` | Text |
| `date` | Received/sent time (ms) |
| `date_sent` | Time the sender's phone/SMSC sent it. Used for de-duplication (`02-architecture.md` §4.1) and, since step 1.7a, shown on the details screen (FR-M20). **Often absent**: null or 0, and 0 is also what `Cursor.getLong` returns for a null -- see below |
| `type` | 1 inbox, 2 sent, 4 outbox, 5 failed, 6 queued |
| `read`, `seen` | Unread badges; `seen` stops the system re-notifying |
| `status` | Delivery report status: a 3GPP TS 23.040 TP-Status, or -1 for "none asked for or none back yet". Read by **range**, not by equality (`DeliveryStatus`, step 1.4d): `< 0` none, `0..31` delivered, `32..63` the service centre is still trying, `>= 64` not delivered. `STATUS_COMPLETE`, `STATUS_PENDING` and `STATUS_FAILED` are the first value of each range, not the only one. A **null** column reads as none, which has to be said out loud: `Cursor.getInt` on a null returns 0, and 0 is "delivered" |
| `error_code` | Send failure reason |
| `sub_id` | SIM subscription id (dual SIM) |

**`date` and `date_sent` are two different clocks, and the second one is
optional** (step 1.7a). `date` is when this phone wrote the row; `date_sent` is
what the sender's network claims. A carrier may send no timestamp at all, the
platform writes a literal 0 in its place, and this app deliberately writes none
for a message the user composed (`OutgoingSms`). So the column has three ways of
saying nothing and only one of saying something, and `Cursor.getLong` collapses
the first three into **0** -- which, rendered, is 1 January 1970. `Message.sentAt`
is therefore `Long?` and the data source folds 0 and null together: a details
screen that printed the zero would be inventing a fact (TC-DET-01). `content://mms`
has the same column in **seconds**, like its `date` neighbour.

MMS: `content://mms` (`_id`, `thread_id`, `date` in **seconds**, `msg_box`, `read`, `sub_id`), parts in `content://mms/part` (`mid`, `ct`, `text`, `_data`), addresses in `content://mms/{id}/addr` (`type` 137 = from, 151 = to).

What reading that actually involves (step 1.5a):

- **The body is in the part table**, as one row per slide with `ct = text/plain`.
  Joined with a newline, because the slides of a slideshow run together as one
  sentence otherwise.
- **One part is not content.** Every MMS a phone builds carries an
  `application/smil` part holding the slideshow layout. Shown as an attachment it
  is a file the user cannot open; read as text it becomes the body of the message.
- **Another part is metadata, not content.** A mirrored RCS business message carries `application/vnd.gsma.botmessage.v1.0+json`, the description of the brand's card (ADR-0031). It is not an
  attachment: it is excluded from `Message.attachments` (the family `application/vnd.gsma.botmessage.*`), unless it is all the message has, so a bubble is never empty. The backup still reads it.
- **An attachment is addressed by `content://mms/part/{id}`**, not by `_data`:
  that column is a path inside the messaging provider's own storage, which this
  app cannot open.
- **`msg_box` is not the SMS `type` column** and does not share its values: 1
  inbox, 2 sent, 3 drafts, 4 outbox, and there is no failed box -- a failed MMS
  stays in the outbox with an error on it.
- **Which address is "the other party" depends on the direction.** The platform
  writes the literal string `insert-address-token` as the sender of a message the
  phone sent itself, so an outgoing MMS has to be read from its `to` row.
  `content://sms.address` is the other party in both directions and this has to
  match it.
- **The parts of a whole thread can be read in one query** (`mid IN (...)`); the
  addresses cannot, because the provider offers no table-wide addr uri -- only
  `content://mms/{id}/addr`. So reading a thread is one query for the messages,
  one for all their parts, and one per message for its addresses.
- **`_id` is not unique across the two tables.** Both count from 1, so a thread
  can hold an SMS 42 and an MMS 42. `MessageKind` travels with every message for
  that reason, and §3's label table keys on (kind, provider_id) for the same one.

What *writing* one involves (step 1.5c-ii), which is a different list again:

| Column | Written as |
|---|---|
| `thread_id` | From `Telephony.Threads.getOrCreateThreadId`. The row has no `address`, so unlike an SMS the provider cannot thread it for us |
| `date`, `date_sent` | **Seconds.** The one place in this app where a timestamp is not milliseconds, and the mirror of the read conversion: written raw, every message would be dated 56,000 years from now |
| `msg_box` | 1, inbox |
| `read`, `seen` | Both 0, never one |
| `sub_id` | Which SIM downloaded it |
| `m_type` | 132, `M-Retrieve.conf`. No platform constant exists for it: `PduHeaders` is not in the public SDK |
| `ct_t` | The body's own content type, e.g. `application/vnd.wap.multipart.related` |
| `m_id` | The carrier's `Message-ID`, which is what de-duplicates a redelivered download |
| `tr_id` | The transaction id that tied the WAP push to the download |
| `sub`, `sub_cs` | Only when the sender set a subject; the charset is UTF-8's MIBenum, 106 |

Parts go in under `content://mms/{id}/part` and addresses under
`content://mms/{id}/addr` -- the message id comes from the **path**, because that
is where the provider takes it from. A part carries `ct`, `seq`, `name` and `cl`,
`cid`, and then either `text` and `chset` **or** its bytes, written with
`openOutputStream` on the uri the insert returned: `_data` is a path inside the
provider's own storage and only the provider may put a file there. `seq` is -1
for the SMIL layout part and counts from 0 for the slides.

What a message that has **not** been downloaded is stored as (step 1.5d-i),
which is a row of its own and not a flag on the one above:

| Column | Written as |
|---|---|
| `m_type` | 130, `M-Notification.ind`. The row *is* the notification, and 130 is what every other messaging app reads as "the bytes are not here yet". No platform constant, for the reason 132 has none |
| `ct_l` | Where to fetch it from. The one column a retry cannot be done without |
| `tr_id` | The carrier's transaction id, and what the insert de-duplicates on: Android redelivers a WAP push the way it redelivers `SMS_DELIVER`, and a second push must not become a second waiting message |
| `exp` | **Seconds**, like `date` -- when the carrier stops holding the message. Absolute by the time it gets here: a relative expiry was resolved against the push's arrival by the parser, because a duration on its own says nothing |
| `m_size` | How big the carrier says it is, in bytes. A hint to show on the button, never a figure to allocate against |
| `retr_st` | Absent until a download fails, and `0xC0` (transient failure) after one. Read by **range** and not by equality, exactly like the SMS `status` column above: `>= 0xC0` is a failure, and the spec's named values are the first of each range rather than the only one in it. Asking again sets it back to **null**, not to 0x80 ("Ok"), which would claim a fetch that has not happened; a null column reads back as 0, below the failure range (step 1.5d-ii) |
| `date` | **Seconds**, and the moment the push arrived: a notification carries no `Date` of its own, so there is nothing else to sort it by |
| `sub`, `sub_cs` | The subject, where the notification carried one -- the one part of the message itself that arrives before the download |
| `thread_id`, `msg_box`, `read`, `seen`, `sub_id` | As a downloaded message's, and for the same reasons. Unread the moment it arrives, so the thread goes bold whether or not the fetch works |

There is no `ct_t` and there are no part rows: a notification has no body. The
sender **does** go in the addr table as a 137 row, which is what gives the row a
conversation, a name in the thread -- and a sender to lend back to a downloaded
message whose own `From` the carrier left for the network to fill in.

When the download lands, the retrieve-conf is written as a **new row** and this
one is deleted, which is what AOSP does: the two rows differ in their columns,
their parts and their addresses, so an update would be an insert with extra
steps and a half-updated row if it failed part-way.

**Reading one back to ask again** (step 1.5d-ii) is a query of its own, for
`_id`, `ct_l`, `sub_id` and `exp`, with `m_type = 130` in the `WHERE` and not
checked afterwards -- the same guard, in the same place, as the writes above,
because SQLite hands a deleted row's `_id` to the next insert. A tap whose id now
belongs to a message that has arrived therefore reads as no row at all, and so
does one whose row has no `ct_l`: there is nowhere to fetch from, which makes it
a row no attempt can do anything with. The four columns are not added to the
thread read instead: that one runs on every provider change, this one runs when a
button is tapped, and the MMSC url is of no use above the data layer.

**Which addresses decide the conversation**: the sender always, and the other
recipients only when there is more than one of them -- a one-to-one message's
single recipient is this phone. AOSP removes its own number from a group's
recipients by reading the SIM; this app does not read it (NFR-1), so a group
thread we create lists the user as a participant. Every message in that group
still names the same set and so lands in the same thread (docs/06 1.5c-ii).

Conversations: `content://mms-sms/conversations?simple=true` gives `_id` (thread id), `date`, `message_count`, `recipient_ids`, `snippet`, `read`. Recipient ids resolve through `content://mms-sms/canonical-addresses`. A recipient whose address is the platform's own placeholder `'UNKNOWN_SENDER!'` has **no address** (ADR-0038).

`snippet` is the last message's **text**, so it is empty for an MMS that is a
picture and nothing else -- which is the common MMS. The conversation list does
not read the part table, so it cannot tell a photo from a video from a vCard
either: the inbox draws a neutral "Attachment" in place of a blank line (step
1.5b) rather than guessing at "Photo".

**A blank `snippet` is not always a picture.** Whichever app holds the default SMS role owns the `threads` table and may leave `snippet` empty over a thread whose
messages are perfectly readable (observed on a phone where Google Messages is the default app: its threads open with readable text in this app, and the row said "Attachment").
So when the provider's snippet is **blank** (empty or whitespace), `TelephonyMessageRepository.observeConversations` fills it from the thread's **newest message**, either table, sent or
received: the text of an SMS, or the joined `text/plain` parts of an MMS (never its SMIL layout part). A snippet the provider did fill is **never replaced** (the one exception is a draft, below). When the newest message has no
text (a picture alone), the snippet stays blank and the row says "Attachment" as before -- an older message's words never stand in for it. It **fails open**: a message that cannot be read
leaves the snippet blank and is not remembered, so the next emission tries again. The result is remembered per thread against the thread's `date` and `message_count`, so a blank-snippet
thread costs its extra reads once per change and not once per emission. **The reads are batched per emission, not per thread**: one query per table for the newest row of *all* the blank threads at once
(`thread_id IN (...)`, selecting only thread, row id and date -- no body), one pass in memory (newest per thread, SMS winning on an equal date), then one query per table for the text of exactly the winning
row ids (`_id IN (...)`, and for an MMS the parts of exactly those messages). **At most four queries however many threads are blank** (per chunk, on a provider that answers the sub-select below; a table holding none of those threads is asked twice), where it was three per thread. **That is the number of queries, not the number of rows**: the two newest-per-thread queries have no `LIMIT`, so each returns every message row of every blank thread (measured, docs/07 TC-PERF-03). **Since step 2.8j** each returns one row per thread, the newest by `date` (ADR-0037), not every row, **where the provider will run that sub-select**. Where it throws, returns no cursor or returns no rows, that table is read plain instead, every row of the blank threads, newest kept in memory. AOSP's provider does this to a caller without the SMS role (ADR-0037); nothing is remembered.
Ids go in **chunks of 500** (`PREVIEW_CHUNK`): SQLite binds at most 999 variables per statement, 500 stays well under it and matches the batch the Room repositories already use; 501 threads is two chunks and the
short second one is a real query. It goes in the same `snippet` field the screens already read, so OTP masking during a call (FR-S11) applies to it unchanged.

**A thread whose newest message is a draft is marked as one** (FR-M6). The `snippet` of such a thread is the draft's words with nothing to say they were never sent, and `message_count`, which leaves drafts out, says only that there is one. So `observeConversations` reads the `_id` and `thread_id` of every draft (`type = 3`, `msg_box = 3`: one query per table, no body), and for the threads that hold one reads the thread id, row id and date of **every** message with a plain `thread_id IN (...)` selection, keeping the newest per thread in memory. **Not the sub-select above**: it is not answered for every caller (docs/07 row 2.8j-a, ADR-0037), and a draft left unmarked reads as sent; the rows read grow with the size of those few threads only. Where that message is a draft, the row is marked **and its preview becomes the draft's own text**, replacing even a filled snippet: the `threads` table may be another app's, and the words labelled "Draft" have to be the draft's. An inbox with no draft costs those two queries and nothing else. It fails open: a refused read leaves the rows unmarked, and only a count and the exception's type are logged.

### 2.1 What deleting a conversation touches (step 1.6c)

A conversation is not one delete, for the same reason reading one is not one
query: the thread lives in two tables and one of them has two tables under it.

| What | Where it goes | Who deletes it |
|---|---|---|
| The thread's SMS | `content://sms`, `thread_id = ?` | This app, one statement |
| The thread's MMS, downloaded (`m_type` 132) and still waiting (130) alike | `content://mms`, `thread_id = ?` | This app, one statement, **with no `m_type` guard** -- unlike every other write to this table, because here the user asked for all of it |
| Each MMS's `part` rows | `content://mms/part` | The provider, with the message they hang off |
| Each MMS's `addr` rows | `content://mms/{id}/addr` | The provider, likewise |
| **The file behind `part._data`** | The provider's own storage | The provider, and nothing else can: `_data` is a path this app may not open (§2), so there is no version of this where the app deletes the photo itself |
| The `threads` row | `content://mms-sms/conversations` | The provider's own triggers, when its last message goes. Nothing in this app may write that table |

Two consequences follow from the right-hand column, and both are worth saying
out loud because they are the difference between a deleted photo and a photo
that is merely unlisted.

- **The delete is sent to `content://mms` and not to the `mms-sms` union
  view.** Both would take the rows. Only the first is the provider that owns the
  part files, and AOSP's own implementation of it is where the `_data` files are
  removed. Which uri is asked is therefore the only influence this app has over
  whether a deleted picture message is still on the disk afterwards -- and "the
  photo survived the conversation" is a privacy defect in this app (NFR-1), not
  untidiness. That a real provider does remove the file is the one part of this
  a phone still has to confirm: docs/07 §7.2, row 1.6c-a.
- **An empty thread row is the provider's business.** AOSP removes a thread once
  its last message has gone. If an OEM build leaves one, the inbox will draw it
  -- a row with an empty `snippet`, which since step 1.5b reads as
  **"Attachment"**, because an empty snippet is how an image MMS looks (§2).
  Nothing in this app guesses at that today: filtering the conversation list on
  `message_count = 0` would hide the whole inbox on a provider that does not
  keep that column, which is a far worse failure than a stale row. It is
  docs/07 §7.2 row 1.6c-b, and the filter is what that row would justify.

What the delete deliberately does **not** narrow by: `type`/`msg_box`, `read`,
or date. The user asked for the conversation, so a failed send and a message
still in the outbox go with the rest. The status report for an outbox row that
has gone then finds no row, which is already the documented answer for
`message(messageId)` returning null (docs/03 §3.1).

Known OEM differences to handle (from Fossify/QKSMS issue history; verify on device):
- Some Xiaomi/MIUI builds add extra columns or reject unknown ones on insert: insert only the documented columns.
- `sub_id` may be `-1` on single-SIM phones.
- MMS `date` is seconds, SMS `date` is milliseconds: normalise in the data source.

## 3. App database schema (v1)

```mermaid
erDiagram
  MESSAGE_LABEL {
    TEXT kind PK "SMS or MMS"
    INTEGER provider_id PK "Telephony _id"
    INTEGER thread_id "for fast per-thread queries"
    TEXT sender_kind "BRAND | NUMBER | OTHER (SenderBlockKind)"
    TEXT sender_key "normalised sender, e.g. HDFCBK or 9876543210"
    TEXT category "PERSONAL | TRANSACTIONAL | PROMOTIONAL"
    TEXT reason "USER_OVERRIDE | CONTACT | DLT_SUFFIX | CONTENT | NUMBER_CONTENT | ML | PHONE_NUMBER | DEFAULT"
    REAL confidence "0..1"
    TEXT otp "nullable"
    INTEGER classifier_version
    INTEGER classified_at "epoch ms"
  }
  SENDER_PROFILE {
    TEXT sender_kind PK "BRAND | NUMBER | OTHER"
    TEXT sender_key PK
    TEXT override_category "nullable"
    INTEGER blocked "0/1"
    INTEGER muted "0/1"
    INTEGER updated_at
  }
  CONVERSATION_META {
    INTEGER thread_id PK
    TEXT category "cached category of the conversation"
    INTEGER category_at "date of the message the category came from (ADR-0017)"
    INTEGER pinned
    INTEGER pinned_at "tie-break and record; FR-M16 orders pinned threads by newest message"
    INTEGER archived
    INTEGER archived_at "FR-M15; cleared when a new message arrives"
    INTEGER muted "FR-M19, per conversation"
    INTEGER hidden "dead: was for FR-P2, ADR-0052"
    INTEGER last_sub_id "SIM used last time"
  }
  SCHEDULED_MESSAGE {
    INTEGER id PK
    TEXT address
    TEXT body
    INTEGER sub_id "SIM to send from"
    INTEGER fire_at "epoch ms"
    TEXT state "PENDING | SENDING | SENT | CANCELLED | FAILED | MISSED (ADR-0024)"
    INTEGER created_at
  }
  SCAN_STATE {
    INTEGER id PK "always 1"
    INTEGER last_sms_id
    INTEGER last_mms_id
    INTEGER classifier_version
    INTEGER completed_at
  }
  SENDER_PROFILE ||--o{ MESSAGE_LABEL : "sender_kind, sender_key"
  CONVERSATION_META ||--o{ MESSAGE_LABEL : "thread_id"
```

Indexes: `message_label(thread_id)`, `message_label(category, thread_id)`, `message_label(sender_kind, sender_key)`, `scheduled_message(state, fire_at)`.

**Archive, pin, mute and hide are ours, not the provider's.** The Telephony
provider has no column for any of them (`Telephony.Threads` has `archived`, but
it is not written by the platform and other apps do not agree on it), so they
live in `CONVERSATION_META` and travel with this app only. The consequence is
worth saying out loud, because ADR-0002 promises the opposite for *messages*:
switching to another SMS app keeps every message and loses every pin. An export
(FR-B1) carries messages, not this metadata, for the same reason -- the format
has no place to put it.

`SENDER_PROFILE.muted` and `CONVERSATION_META.muted` are different things on
purpose: one silences a sender wherever it appears, the other silences one
thread (FR-M19). Blocking is neither; it hides the messages (FR-M12).

**`sender_profile` and `message_label` carry the sender as a pair, `sender_kind`
and `sender_key`** (decided in step 2.1). `sender_key` alone is not unique across
the kinds of thing a sender can be: a registered DLT brand may be digits
(`[A-Z0-9]{2,6}`), so the short code `56767` and the brand of `AX-56767-T` would
be one row and are two different senders -- which is exactly what TC-BLK-03 is
about. The primary key of `sender_profile` is `(sender_kind, sender_key)`, the
same `SenderBlockKey(kind, value)` that phase 1 held in memory, and the same pair
keys the category override, which had the same collision since 0.2a. The
alternative, a `sender_key` with the kind glued on as a prefix, was rejected: it
is a second encoding of a value that already has a type, to be kept in step with
the first by every reader and writer. Both columns store the enum's *name*.

**`conversation_meta.hidden` is dead since step 2.23** (FR-P2 was removed). It is deliberately left in the schema: see ADR-0052.

**What step 2.1 built of this** (`core:database`, schema version 1):
`message_label` as drawn, and `sender_profile` with `override_category`,
`blocked`, `muted` and `updated_at`. **`muted` has no writer**: the column is
there because adding one later is a migration on the table that holds people's
blocks, and nothing reads or writes it before the mute feature. `conversation_meta`,
`scheduled_message` and `scan_state` are **not** created: each arrives with the
step that uses it, as a Room migration (`ALL_MIGRATIONS`, §5). The label table
has no `label_fingerprint` and **never had one**; see the end of "Keeping the two stores in sync" and ADR-0061.

**What step 2.2 added**: `scan_state` and `conversation_meta`, in the first
migration (`MIGRATION_1_2`, schema version 2). `scan_state` is one row, with a
checkpoint **per table** (`last_sms_id`, `last_mms_id`) because the two tables
count `_id` from 1. `conversation_meta` is created with every column drawn above,
plus `category_at` (ADR-0017), which is not in the first diagram. **Written:**
`category` and `category_at`. **No writer yet** when 2.2 shipped: `pinned`, `pinned_at`,
`archived`, `archived_at`, `muted`, `hidden`, `last_sub_id` -- 2.5 and later; they
are here because a column added later is a migration on a table that by then holds
people's pins, the reasoning `sender_profile.muted` gave in 2.1.

**What step 2.5a added**: writers for `pinned`, `pinned_at`, `archived` and `archived_at`
(`ConversationMetaDao`, `RoomConversationMetaRepository`); no migration, the columns were
there. **Every write is insert-if-absent and then an UPDATE of its own columns, never a
replace of the row**: the row also holds the cached category and its date, which the scan
owns, and a replace built for a pin would null both and refile every pinned thread under
Personal. `pinned_at` is the tie-break between two pinned threads whose newest messages
share a date and a record of when; **FR-M16 orders pinned threads by their newest message**,
not by `pinned_at` (the older wording of this column's comment said otherwise, and the
requirement wins). A message arriving in an archived thread clears `archived`
(`unarchiveOnArrival`, ADR-0022), and deleting a conversation drops its row.
**`muted` is written since 2.5b** (`setMuted`, read at arrival by `isMuted`, ADR-0023): per conversation, and distinct from `sender_profile.muted`, which still has no writer. **`hidden` and `last_sub_id` still have none** (2.8, phase 5).

**What step 2.6a added**: `scheduled_message` (Room migration 2→3), the pending sends of FR-M21, with a column the first
diagram did not have, `claimed_at`, so that a re-arm at process start can tell a send in flight in this process from one a dead
process abandoned. States: `PENDING`, `SENDING`, `SENT`, `CANCELLED`, `FAILED`, `MISSED`, `INTERRUPTED` (ADR-0024; the last added in step 2.6c, a text column, so no migration). Every state change is one
conditional `UPDATE ... WHERE state = <expected>` returning how many rows it changed, so the caller that changed a row owns the
transition: a double fire sends once and a cancel that races a fire has one winner. **Final rows are kept 30 days as tombstones**
(so an absent row never means "sent" or "cancelled") **and a `CANCELLED` or `SENT` row loses its `body` in the same statement**:
the row stays and the text does not. A `FAILED`, `MISSED` or `INTERRUPTED` row keeps its body, for Retry, *Send now* and *Send again* on the Scheduled screen (step 2.6c); **discarding one deletes the row and its text together**. The provider
row is not written until the message fires (TC-SCHED-02), so a restore from another app's backup has nothing of this table's to
orphan: it holds addresses, not provider ids.

**What `SENT` means, in the words the next step should read before it touches the state (step 2.6c): the provider owns the message now.**
It is not a delivery receipt. A message that was stored and handed over and whose radio then refused is `SENT` here, because it is an
ordinary outgoing message with its own failed bubble and Retry, and a second Retry on the scheduled row would send it twice.
**`FAILED` therefore means exactly that the message never reached the provider** (nothing was sent, no bubble exists), which is what makes a
Retry on it safe. `INTERRUPTED` is the state where nobody knows (a process died after the claim) and where a blind retry can duplicate.

**A block is stored** (step 2.1): `sender_profile.blocked`, read through
`RoomBlockedSenderRepository`, so it survives a restart. Step 1.6d's in-memory
set remains only for the `benchmark` build, which must not open the real
database. A block that cannot be *read* -- the database is the thing that can be
unavailable (§4) -- is read as "not blocked": the message is notified rather than
lost. The messages are untouched either way -- a block decides who is notified
and which folder a conversation is read into, never what is kept.

A scheduled message (FR-M21) is **not** written to the provider until it is
sent. A row in `content://sms` with a future date would show up in the thread,
be counted as a message, and be read by every other app on the phone as one
that was already sent.

Phase 4 adds: `card(id, kind, provider_id, type BILL|TXN|TRAVEL, fields JSON, due_at)`, `reminder(id, card_id, fire_at, state)`.

### Keeping the two stores in sync

| Event | What happens in the app DB |
|---|---|
| New incoming/outgoing message | Label inserted by `ProcessIncomingSms` / `SendMessage` |
| Message deleted in our app | **Labels dropped when the provider delete has run**, by `ForgetLabels` from `DeleteConversation` and `DeleteMessages` (step 2.2e, ADR-0019). The deferred provider delete (ADR-0009) does happen at a definite moment, after the undo window and in a definite use case; the earlier "no single same-use-case moment" was about the call site. A failure to drop the labels is reported and never fails the delete; reconcile catches what it missed. Auto-clean (2.3) deletes through the same path. **A message delete that returns is not proof that rows went** (the provider can answer 0 rows without throwing; `07` §5.2 observed that for an **update** without the SMS role, and a refused **delete** has not been observed on a real runtime). So when the row count is short, `DeleteMessages` asks which of the ids still exist and keeps those labels, and keeps all of them if the provider cannot say. It matters because a label dropped for a message that is still there does not come back: the message reads as Personal, the restore rebuild (2.8f) judges only labels that still exist, and the catch-up looks only above the checkpoint, so it lasts until a `CLASSIFIER_VERSION` bump or an unrelated rebuild (user overrides and blocks are untouched). Auto-clean also does not run without the SMS role (ADR-0021); neither check replaces the other, because the role can be lost mid-run. **`DeleteConversation` does not check the count, and is left so**: read-only mode composes no inbox or conversation (`MainActivity`, TC-ROLE-07), so a person cannot ask for a delete there. What is left is the role going inside the 10 s undo window while the process survives, which has not been observed (`10` §4 rule 11). The thread's cached category is recomputed from the provider's new newest message. |
| Message deleted/changed by another app or by Android | `ReconcileWorker`, nightly and once at process start after the first scan (step 2.2e): removes labels whose `provider_id` no longer exists and recomputes the cache of their threads. It asks the provider about **our** label ids a page at a time; a provider that cannot answer ends the run with no delete; a run that would delete over half of all labels (and over 100) deletes nothing and is reported (ADR-0019). **Not built: "and on app start, cheap check of max `_id` and count"**, and **not built: "labels anything new"**: reconcile labels nothing. |
| Classifier rules change | `CLASSIFIER_VERSION` bumped → `ScanInbox` re-labels rows with older version, except `reason=USER_OVERRIDE` |
| A message that enters the provider after the scan completed (another app held the SMS role; a restore) | **Step 2.8d (ADR-0033): `ScanInbox.catchUp` labels what is above each table's checkpoint**, in the background, silently, once per process. **Since step 2.31 it also reads a 500-id window under each checkpoint** and relabels what has no label or a label older than the message (a reused `content://sms` id). **Before it, nothing ever did**: only the scan, an import and our own receiver write labels, so a conversation that began after the scan had no label and no cache entry and read as Personal. **Still open: a reuse deeper than that window** (step 2.31's stated precondition) and **a restore's orphan labels**, which reconcile refuses to delete past its mass-delete refusal (below) |
| Restore from a backup made by another app | **Open (ADR-0019 §5), not recovered in 2.2.** Provider ids change, so every label is orphaned and (past the mass-delete refusal) kept; the new ids carry none; and `scan_state` says the scan completed, so nothing re-labels and the inbox sits in Personal. Reconcile does not label, and having it reset the checkpoint does not work (the old orphans are still there and over the refusal, so it would re-trigger for ever). **Closed by step 2.8f (ADR-0034): `RebuildAfterRestore` detects it by identity (a restore can leave labels *wrong*, not only orphaned, when ids are reused: label 5 now describes another message) and discards the derived rows in one transaction so the ordinary scan rebuilds them.** Not covered, and stated: a restore whose reused ids carry the same threads for more than half the sample, and a partial restore. **Step 2.7d's import of picture messages is the same: one already on the phone with no label is not labelled by it.** **Step 2.7b's import does not close this**: it labels what it writes (and what it matches), so the messages it adds are never orphaned, but a restore made by *another app's own* backup still orphans every existing label |

**Provider ids are reused after a delete** (`content://sms` on an API 34 emulator, step 2.31; `content://mms` was not), so a label can sit against a message it was not written for. **No fingerprint check exists, and before step 2.31 this paragraph said one did**: it claimed that a hash of (`address`, `date`) "is checked before trusting an old label", and `label_fingerprint` has never been in a schema or in code. What stands in its place is `ScanInbox.catchUp`'s window under each checkpoint (ADR-0061), which compares a label's `classified_at` with the message's date and so recognises a reuse within 500 ids of the top of a table, and **nothing deeper**. A fingerprint would recognise any depth, at the cost of a schema change and a migration; ADR-0061 records why it was not built.

### Settings (DataStore, not the database)

Preferences are not message data and do not belong behind SQLCipher's key: if
the keystore key is ever lost, the user should lose their theme, not be unable
to start the app. `core:datastore` holds `theme` (FR-U1: `SYSTEM | LIGHT |
DARK`) and the auto-clean
settings of FR-S8. (The app lock's two settings were removed in step 2.23, ADR-0052: a phone that had them keeps
the two keys in its file, and nothing reads them.)

## 4. Encryption and keys

```mermaid
flowchart LR
  A[First launch] --> B[Generate 32 random bytes<br/>SecureRandom]
  B --> C[Encrypt with AES-256-GCM key<br/>in Android Keystore<br/>alias smsorganizer_db_kek]
  C --> D[Store IV + ciphertext in<br/>filesDir/db.key]
  E[Every open] --> F[Read db.key] --> G[Decrypt with Keystore key] --> H[SupportOpenHelperFactory passphrase] --> I[Room AppDatabase]
```

- Keystore key: `PURPOSE_ENCRYPT|DECRYPT`, GCM, no user authentication required (receivers must work while the phone is locked), StrongBox if available.
- **The app zeroes its own copy of the passphrase; SQLCipher keeps the one it was
  given.** `sqlcipher-android` holds the array for as long as the database is
  open and re-keys every pooled connection from it, so zeroing *that* array would
  make the second connection unable to open the file. The factory is handed a
  copy, which lives in process memory for the life of the process and is never
  written anywhere. ADR-0014.
- The AAR does not load its own native library: the app calls
  `System.loadLibrary("sqlcipher")` before the first open.
- A key that is missing, unreadable as a wrapped key, or no longer opened by the
  Keystore key means the database is deleted **first** and a new key written
  second; the other order, interrupted, leaves a valid key beside a database
  nothing can open. Nothing is reported to the caller: a recreated
  database has no `scan_state`, and a scan starts whenever no completed scan is
  there, checked on every launch (ADR-0016, which replaces the `wasRecreated`
  flag step 2.1 described here).
- `android:allowBackup="false"` and `dataExtractionRules` exclude everything, because a restored DB without its Keystore key is unreadable anyway.
- If the Keystore key is lost (factory reset, some OEM bugs), the DB is deleted and rebuilt from the provider by `ScanInbox`. Sender overrides, **blocked senders**, pins and **scheduled messages** are lost with it; we accept that for v1 and add an encrypted export in phase 5. **A scheduled message is different from a block in the one way that matters: the user believes it will be sent and it will not be** -- and the reason above, "there is no screen for it", does not apply to it: the Scheduled screen (step 2.6b) exists and will simply be empty, unable to say why, because a recreated database is indistinguishable from one where nothing was ever scheduled. ADR-0016 removed `wasRecreated`, so there is no signal to hang a notice on. The one breakable silence is an alarm that fires for a row that is *absent* (a cancelled row is kept, so absence is never a cancel): it posts a failure notice (ADR-0024). Nothing tells the user a block has gone: there is no screen for it, so it is observable only as `files/db.key` and `databases/app.db` having new modification times. A block list that merely *cannot be read* is a different case and fails open: ADR-0015.

Library: `net.zetetic:sqlcipher-android` (the current, maintained artifact; the old `android-database-sqlcipher` is deprecated) with `androidx.sqlite`. SQLCipher 4.18 (Aug 2026) added Room 3 support, so we can move to Room 3 without changing the encryption layer.

## 5. Migrations

- `exportSchema = true`; schema JSON committed under `core/database/schemas/`.
- Every schema change ships with a Room `Migration` (or `AutoMigration`) and a `MigrationTest` (see `07-testing.md`, TC-DB-*).
- Never `fallbackToDestructiveMigration()` in release. Because the DB is derived data, a destructive fallback would only lose overrides, but we still treat it as a bug.

## 6. Size and performance budget

| Item | Estimate for 50,000 messages |
|---|---|
| `message_label` rows | ~50,000 × ~120 bytes ≈ 6 MB |
| First scan (rules only) | ~10 s (provider read dominates) |
| Inbox query (combine provider + labels) | < 200 ms with indexes and the conversations table |

## 7. Search

v1 searches the provider directly (`body LIKE ? OR address LIKE ?`, limited to 200 results, run on IO). This is fast enough up to ~50k messages. If it is not, phase 5 adds an FTS4 table in the encrypted DB holding *tokens only for search*, which is the single place we would duplicate content; that needs its own decision record.

**What step 1.6a built on top of that sentence**, all of it forced by the two
tables being what they are:

- **The pattern is escaped, and the statement says so.** `LIKE` reads `%` as
  "anything" and `_` as "any one character", and an Indian inbox is full of
  both: "FLAT 50% OFF", "IMPS/P2A_123456". A search for `50%` unescaped matches
  every message containing "50", and a search for `_` alone matches the entire
  store. SQLite has no default escape character, so every `LIKE` here is
  followed by `ESCAPE '\'` -- a literal in the statement, not a bound argument,
  because `ESCAPE` is grammar and a `?` there is a syntax error. The backslash
  itself is escaped along with the two wildcards, or a query ending in one would
  escape the `%` the pattern appends.
- **An MMS is searched through its part table.** The message row has no `body`
  column at all (§2), so the text lives in `content://mms/part` and the search
  asks that table for the `mid`s whose `text` matches, then reads those message
  rows. The parts are filtered to `ct = 'text/plain'`: every MMS a phone builds
  also carries an `application/smil` part describing where the picture goes,
  full of words like `region`, `par` and `img`, and without the filter a search
  for any of them returns every photo message on the phone.
- **An MMS is not searchable by sender.** The sender is in a third table,
  addressed one message at a time (`content://mms/{id}/addr`), so there is no
  query that matches on it across the store. A photo is found by its words; the
  SMS half is found by either.
- **Each half is capped at 200 before the merge, and the merged list again
  after it.** An inbox whose SMS alone fill the cap would otherwise push every
  photo off the end. The cap is applied while reading the cursor rather than as
  a `LIMIT` smuggled into the sort order, which a provider may quote or reject.
- **The SMS half asks for `date DESC`; the MMS half asks for `mid DESC`.** The
  part table has no date -- a part belongs to a message and the message is what
  has one -- so the message id stands in for it, which works because the
  provider hands ids out in arrival order. Ordering rows is SQLite's job either
  way: what this app decides is the clause it asks for, and a capped read is
  only reading the newest 200 because of that clause.
- **A result names its message as `(kind, id)`.** Both tables count `_id` from 1
  (§3), so tapping a result carries `MessageRef` and not an id, or a search
  result for a photo would open the thread at whichever text message shares its
  number.

**What step 1.6b added**, which is a second provider rather than a second
column:

- **A name is a question for the contacts provider, asked before the message
  store.** `Phone.CONTENT_FILTER_URI` is the only filter URI the platform
  documents that returns numbers, and it answers with the numbers of the
  contacts whose display name matches. `search_phone_number=0` turns off its
  number matching, because the clause above already matches `address` against
  what was typed and the contacts provider's version of that can only find
  messages this one already finds.
- **The two providers are joined on a number's last ten digits.** They agree on
  nothing else: contacts hold the number as the user typed it, `address` holds
  what arrived, and the same person arrives as `+919876500000` one week and
  `09876500000` the next. Each number becomes one `address LIKE '%<ten digits>'`
  ORed onto the same selection -- one statement, so a row that matches the text
  *and* a number is one result. ADR-0010 is the decision, including why ten, why
  a number shorter than ten digits is left out entirely, and why this is the one
  `LIKE` in the app with no `ESCAPE` after it.
- **How many numbers reach the selection is capped at 20, by the caller.** This
  is the opposite end from the 200: a trailing `LIKE` cannot use an index, so
  every number is another comparison against every row of a scan that was
  already happening, and that cost cannot be capped after the fact the way a
  result list can. Capped while reading the contacts cursor, because no contacts
  URI documents a `limit` parameter either. Which 20 is arbitrary -- that URI
  documents no useful order and says it does not sort by contact frequency --
  unlike the newest 200, which is ordered by `date DESC`.
- **A photo is not findable by its sender's name**, for the same reason it is not
  findable by its sender at all: an MMS row has no address column, so there is
  nothing to put this `LIKE` on either. The numbers reach the SMS half and stop
  there.
- **A revoked `READ_CONTACTS` narrows the search instead of failing it.** No
  numbers come back, the body and address clauses run as they always did, and
  nothing is cached -- so granting the permission mid-session is visible on the
  next search.
