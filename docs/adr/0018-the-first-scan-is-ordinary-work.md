# 0018. The first scan is ordinary WorkManager work, not expedited, and there is no foreground service
Date: 2026-12-12 · Status: Accepted

## Context
`docs/02` §3.3 described `InboxScanWorker` as a WorkManager `CoroutineWorker`,
"expedited for first scan, batches of 500, checkpoint after each batch".

Expedited work is the one place WorkManager's choice depends on the Android
version. From Android 12 it is an expedited job; below that it is a **foreground
service**, which needs a notification (`getForegroundInfo`), a channel, and the
`FOREGROUND_SERVICE` permission -- and from Android 14 a service type and the
matching `FOREGROUND_SERVICE_*` permission. This app's `minSdk` is 26.

## Decision
**The scan is ordinary work.** No expedited request, no foreground service, no
`getForegroundInfo`. WorkManager's merged manifest then asks for permissions
nothing uses:

- `ACCESS_NETWORK_STATE` -- for a network constraint; no work here has one and
  the app has no `INTERNET` permission (NFR-1). **Removed.**
- `FOREGROUND_SERVICE`, and `SystemForegroundService` -- **removed.**
- `WAKE_LOCK` and `RECEIVE_BOOT_COMPLETED` -- WorkManager needs the first, and
  step 2.6 (scheduled send) needs the second to re-arm after a reboot. **Kept**,
  with a sentence each in the manifest.

`ManifestPermissionsTest` pins the whole list, so a library added later cannot
widen it unseen.

Batches are 500 pages as `docs/02` says; the checkpoint moves after each; the
scan starts when the user opens the app, which is when the progress bar is on
screen, and runs to the end in the foreground of a process the user is looking at.

## Consequences
- **What this costs: the scan has no bounded time to start.** Ordinary one-time
  work runs when WorkManager's scheduler gets to it; expedited work runs at once
  or is refused. TC-SCAN-02 ("progress shows and tabs fill as batches finish") is
  watched by a user on first launch, and a delay before the first page is what
  that user would see as an empty inbox. **TC-SCAN-01's 60 s measures the work of
  the scan, not the wait before it starts, and nothing in 2.2 bounds that wait.**
  In practice unconstrained one-time work with the app in the foreground starts
  within moments, but that is an observation to make on a phone (docs/07 §7.2,
  row 2.2-a), not a guarantee this design gives.
- **If the process is killed mid-scan** the work resumes from its checkpoint at
  the next start (ADR-0016), not immediately. Expedited work would have been
  rescheduled sooner.
- The timing budget (10,000 messages in under 60 s) is a **device** question and
  an open row in `docs/07` §7.2 (2.2-a); a work request that is not expedited
  can be deferred by Doze, which a device row also has to cover.
- `docs/02`'s component table says "ordinary" where it said "expedited".

## Alternatives considered
- **Expedited with a foreground notification.** A "Sorting your inbox" notification
  on a channel of its own, the `FOREGROUND_SERVICE` permission and a service type,
  for a job that is on screen anyway.
- **`startForegroundService` from the activity.** The same permissions with
  none of WorkManager's retry, backoff or persistence.
- **A coroutine in the application scope.** Dies with the process and has no
  retry; the checkpoint would make it resumable but nothing would resume it.
