# 0016. A scan runs whenever no scan has completed; there is no "database was recreated" flag
Date: 2026-12-12 · Status: Accepted

## Context
ADR-0014 made `openDatabase` report whether it had discarded a database because
its key was lost (`OpenedDatabase.wasRecreated`), "so that a rescan can follow".
`docs/04` §4 repeated it. Step 2.2 builds the scan and has to decide what starts
it, and the flag has two defects as that signal:

- **It is not the only way to need a scan.** First launch has `wasRecreated =
  false` (there was no database to discard) and still needs one. A scan that
  died half-way, and a classifier whose rules changed (`CLASSIFIER_VERSION`),
  need one too. Three conditions, one flag: the other two would need their own
  checks anyway, and then the flag is the redundant one.
- **It is not durable.** It is a return value of the open call. A process that
  dies between the open and the enqueue forgets it; the database it describes
  is already recreated, so the next launch sees `false` and the labels are never
  rebuilt.

## Decision
**A scan is needed exactly when `scan_state` holds no completed scan for the
current `CLASSIFIER_VERSION`** (`ScanInbox.isNeeded`). The flag is deleted:
`openEncryptedDatabase` returns the `AppDatabase`, and `openDatabase` still
deletes the old file first and then makes the new key, but reports nothing. A
recreated database is empty, so it has no `scan_state`, so it is "needed" -- by
the same check that makes a first launch needed.

**The check is made on every launch and every resume, not only the first**
(`SmsOrganizerApp.onCreate`, `MainActivity.onResume`), and enqueues the work
with `KEEP`. A key lost on the fiftieth launch therefore rebuilds the labels on
the fiftieth launch. It costs one row read. The resume matters on the first
launch too: the scan started before the user made this the default SMS app is
refused by the provider (`SecurityException`, not retried), and the resume that
follows the role dialog is the one that can succeed.

## Consequences
- `docs/04` §4's sentence "the recovery is reported to the caller
  (`wasRecreated`)" is replaced. ADR-0014's description of the flag is
  superseded here and nowhere else; the rest of ADR-0014 stands.
- The recovery is observable only as an empty database: nothing tells the user
  that overrides and blocks were lost with the key (ADR-0015 says the same of
  blocks).
- The scan state is the single source of truth for "did a scan finish". It
  lives in the database it describes, so it cannot outlive a recreation.
- A scan that cannot start because the database is unavailable schedules
  nothing and is tried at the next launch (`scanNeeded` in logcat).

- `docs/07` §7.2 row 2.1-c **got stronger, not weaker**. It could only say that
  a rescan was not observable (`ScanInbox` did not exist); it now asks for the
  rescan -- a work request that runs on a launch that is not the first, and a
  database that grows back -- which a phone can show and no JVM test can.

## Alternatives considered
- **Keep `wasRecreated`, add the other checks beside it.** Two answers to "does
  a scan need to run" that can disagree, one of them lost on process death.
- **Persist the flag** (a `recreated` file or preference). A second store whose
  only job is to say what the first one already shows by being empty.
- **Enqueue the scan from the open itself.** `core:database` cannot see
  WorkManager or the domain (docs/03 §1), and an open that has a side effect on
  the scheduler is an open nobody can test without one.
