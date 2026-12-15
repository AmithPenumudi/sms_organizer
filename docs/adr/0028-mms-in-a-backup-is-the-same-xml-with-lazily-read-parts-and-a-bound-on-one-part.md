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
message is being written, and released with it. `XmlSerializer` takes an attribute as a `String`, so the peak is about **2.7
times the largest single part's raw size** (the bytes, plus base64 characters at two bytes each). A hand-written streaming
XML writer would remove that and was **rejected**: a carrier MMS is a few megabytes, and a second XML writer is a larger risk
than the bound. Reading follows the same shape on import (ADR-0029 when it lands): a message's parts are decoded when it is
reached and dropped when it is written.

**3. A part over 24 MB is left out, counted and said; its message is still exported with its text and its other parts.** The
alternative, failing the whole export, loses every message for the sake of one video. The result says "N attachments were too
large to include", every time there are any. 24 MB is about eight times the largest MMS a carrier accepts today and about a
tenth of the smallest heap an Android phone gives an app, so it excludes nothing that was ever sent and bounds the peak.

**4. Base64 runs behind the dispatcher the export is given** (docs/10 §6 rule 6): encoding megabytes is the heaviest work in
this app, and a test hands the use case a counting dispatcher and asserts it was used.

**5. The encrypted format wraps the same XML**, so MMS in a passphrase file needs no change of its own, and a test proves a
message with a photo survives the round trip through it.

**6. Import (step 2.7d-ii) matches an MMS by the carrier's `m_id` when it has one, and otherwise by date, the set of
addresses, the box and the text; in a different hash domain from SMS.** Decided here so that the export writes what the import
will need, and written up in full in the import's own ADR.

## Consequences
- `MessageRepository` gains an MMS page read that carries the fields an SMS-shaped `Message` does not (m_id, subject, every
  address with its type, each part's name, id and size) and a way to open one part's bytes; `ExportMessages` writes SMS first and
  MMS after, and its result gains the counts above.
- The summary line the screen shows changes from "picture and group messages were left out" to the three honest counts.
- Sending MMS is still not a feature; an exported message's `msg_box` is kept so that a sent photo comes back as a sent photo.

## Alternatives considered
- **Load every part with its page.** Ten messages of a few megabytes each is tens of megabytes per page for no reason.
- **Write the MMS parts as separate files in a folder.** Not SMS Backup & Restore's format, and a folder is not one thing the
  user can pick, share or encrypt.
- **A smaller ceiling.** A ceiling that excludes real messages is the failure a backup exists to prevent.
