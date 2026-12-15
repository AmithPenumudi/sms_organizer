# 0028. MMS in a backup is the same XML, with parts read one message at a time and a bound on one part
Date: 2026-12-15 · Status: Accepted

## Context
Steps 2.7a to 2.7c export and import SMS only and say, every time there are any, how many picture and group messages were left
out. Step 2.7d closes that. Three things about an MMS make it a different problem from an SMS, and each is a decision:
what is in the file, how much of a phone's history may be in memory at once, and what makes two MMS the same message.

## Decision
**1. The file is SMS Backup & Restore's `<mms>` element, in the same `<smses>` document.** The shape (documented by that
app, **not yet checked against a real file written by it**, which is owner row 2.7-d):

- `<mms date date_sent msg_box m_id ct_t m_type read seen sub sub_id address ...>` where `date` is epoch milliseconds, `address` is
  every participant joined with `~`, and `m_id` is the carrier's own `Message-ID`;
- `<parts><part seq ct name cl cid chset text|data .../></parts>`: a text part carries `text`, anything else carries `data`,
  **base64** of the bytes; the SMIL layout part is written as it is and is not shown to the user;
- `<addrs><addr address type charset/></addrs>`, with the types the provider uses (137 from, 151 to, 130 cc, 129 bcc).

The header's `count` is SMS plus MMS written. A waiting notification (`m_type` 130, nothing fetched yet) is **not a message**
and is not exported; it is counted and said, as "N pictures still waiting to download are not in the file".

**2. One message in memory at a time.** The provider is asked for **10 MMS a page**, not 500 (an SMS is tens of bytes and an MMS
is megabytes), and a page holds **no bytes**: each part is opened through its own `content://mms/part/<id>` only when its
message is being written, and released with it. A hand-written streaming XML writer would remove the peak below and was
**rejected**: a carrier MMS is a few megabytes at most, and a second XML writer is a larger risk than the bound.

**3. The ceiling on one part is 6 MiB, and it is derived from a budget, not chosen.** `XmlSerializer` takes an attribute as a
`String`, so one part exists in several forms at once. The arithmetic, for a part of *R* raw bytes, worst case:

| Moment | Live at once | Multiple of *R* |
|---|---|---|
| reading it (a `ByteArrayOutputStream` and its final copy) | the buffer, the copy | up to 3 |
| encoding it | the raw bytes, base64 as bytes (4/3 *R*), base64 as a `String` (4/3 *R* if the runtime stores Latin-1 compactly, 8/3 *R* if not) | up to 1 + 4/3 + 8/3 = **5** |

**The budget is 32 MiB of transient allocation for one part**, on the assumption that matters here: a 2 to 3 GB handset in
India gives an app a heap of 128 to 192 MiB, a 1 GB one 64 to 96 MiB, and the app already holds its own working set in it.
32 MiB is half the smallest of those and leaves the rest for the app. 32 MiB / 5 is 6.4 MiB, so **the ceiling is 6 MiB**
(`ExportMessages.MAX_PART_BYTES`), a fixed constant and **not** read from `Runtime.maxMemory()`: a backup must be
deterministic across devices, or the same phone's export would differ from run to run. A carrier caps an MMS at a few hundred
kilobytes to about 1 MB and rarely 3 MB, so 6 MiB is about twice the largest real attachment and excludes only what another app
inserted locally. (An earlier draft of this ADR said 24 MB, which by the table above would have asked for 120 MiB.)

**4. A part over the ceiling, or one the phone has lost, is left out of the bytes but not out of the file.** The message is
still exported with its text and its other parts, **and the part is written with its `ct`, `name`, `cl` and `cid` and no `data`,
plus an `x_omitted="1"` attribute of this app's**, so a restore can say "attachment not included in the backup" and does not
produce a message that looks complete and is not. It is counted and said in the export's result, every time. **Whether SMS Backup
& Restore tolerates a part with no `data` is unverified** (owner row 2.7-d); the plain and the encrypted file share one XML
schema, so there is no format of ours to fall back to, and if it does not tolerate it the decision is to keep the data-less
part for this app's own import and accept that the other app may skip that message. The alternative, failing the whole export, loses
every message for one video.

**5. The encrypted format wraps the same XML**, so MMS in a passphrase file needs no change of its own, and a test proves a
message with a photo survives the round trip through it.

**6. Import (step 2.7d-ii) matches an MMS by the carrier's `m_id` when it has one, and otherwise by the date to the second, the
set of addresses, the box, the text and the list of `(content type, name)` of its non-text parts; in a different hash domain from
SMS.** The date is to the second because the provider keeps seconds. **A digest of the parts' bytes was considered and rejected**:
to compare, the import would have to read every part of every MMS already on the phone, which is the whole of its picture history,
to guard a case that needs no `m_id`. What the key can still collapse: two attachments with the same type and the same name (or, for most camera
attachments, no name at all), sent to or from the same people in the same second with the same text and **no carrier id**. **This rests on an assumption, not a fact: that a received MMS carries the carrier's `Message-ID`.** The MMSC assigns one in
the retrieve-conf, so it is nearly always true, but an MMSC can omit it and the app's own parser must have recorded it. If it
is ever absent on a received message, the fallback key decides, and the collapse is **wider than "a locally inserted
message"**: most camera attachments carry no `name` at all, so "same name" is null equals null, and **two photos received in the
same second from one sender with no text and the same content type match on every field, and the second can be skipped.** The
bound is still accepted, because the alternative reads the phone's whole picture history on every import; it is stated so that
nobody assumes the MMS key matches the SMS one in strength, and so that a user who reports a missing second photo has an answer.

## Consequences
- `MessageRepository` gains an MMS page read that carries the fields an SMS-shaped `Message` does not (m_id, subject, every
  address with its type, each part's name, id and size) and a way to open one part's bytes; `ExportMessages` writes SMS first and
  MMS after, and its result gains the counts above.
- The summary line the screen shows changes from "picture and group messages were left out" to the three honest counts.
- **Two earlier drafts of this ADR were corrected in review** (24 MB, which the table above shows is 120 MiB of allocation, and a part with no trace in the file): both were wrong in ways the arithmetic exposes, which is why it is in the document.
- Sending MMS is still not a feature; an exported message's `msg_box` is kept so that a sent photo comes back as a sent photo.

## Alternatives considered
- **Load every part with its page.** Ten messages of a few megabytes each is tens of megabytes per page for no reason.
- **Write the MMS parts as separate files in a folder.** Not SMS Backup & Restore's format, and a folder is not one thing the
  user can pick, share or encrypt.
- **A smaller ceiling.** A ceiling that excludes real messages is the failure a backup exists to prevent.
