# 0043. A waiting MMS is an arrival and brings an archived thread back
Date: 2026-12-27 · Status: Accepted · Extends [0022](0022-an-archived-thread-comes-back-by-a-write-on-arrival-and-fails-open.md)

## Context
ADR-0022 decided that an archived thread comes back by a write on arrival, which fails open,
and put that write in `ClassifyAndNotify`. An `M-Notification.ind` (step 1.5d-i) is an arrival
that never reaches it: only a successful download does. A download that failed is not retried,
so the message stayed in an archived thread, against FR-M15.

## Decision
`StoreMmsNotification` applies ADR-0022's rule too:

- only for a new waiting row, so a redelivered push does not undo a later archive;
- not for a blocked sender, asked through the same function `ClassifyAndNotify` uses;
- after the row is stored, failing open: a failed write is reported, and the row is still
  returned so the download is asked for.

It posts no notification. Step 1.5d-i's rule of one alert per message, when it lands, stands.

## Consequences
- There are two write sites, where ADR-0022 names one.
- A download that succeeds runs `ClassifyAndNotify` as a new message, so a thread archived
  again in between comes back with its notification.
- **FR-M15 is still not met in full:** a waiting MMS does not "notify normally", and one whose
  download fails is never announced. Whether a waiting MMS should notify is open.
- **Resolved 2026-12-28, the owner:** a waiting MMS does not notify; step 1.5d-i's one alert per message stands, and a failed download going unannounced is accepted.

## Alternatives considered
- **Wait for the download** -- it may never succeed.
- **Notify on the push** -- reverses 1.5d-i's decision; not this change's to make.
