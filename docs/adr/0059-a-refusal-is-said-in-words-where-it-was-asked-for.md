# 0059. A refusal is said in words, where it was asked for, with what can still be done
Date: 2026-12-31 · Status: Accepted · `docs/10` rule 16, step 2.33

## Context
The app declined to act in several places and said nothing, so the user could neither tell nor recover.

## Decision
- **Words, held as screen state**, not a toast or a log line.
- **Where the thing was asked for:** the composer, the message's bubble, the waiting row.
- **With what can still be done** beside them: the words kept in the box, a way to the saved message, Retry.
- **Nothing is retried unasked.**

An action that can simply be carried out is carried out instead: a confirmed auto-clean count queues a run of its own.

| Claim | Pinned by |
|---|---|
| Confirming queues one run, after the settings are stored, beside the daily work | `SettingsAutoCleanTest`, `AutoCleanRunNowTest` |
| A send that stored nothing keeps the words and says so; editing clears the notice | `ComposeViewModelTest`, `ComposeSendFailureTest` |
| A stored, refused send says so and can be opened | `ComposeViewModelTest`, `ComposeSendFailureTest` |
| With no MMS stack the row says why, offers no download, and the failure flag is left alone | `ConversationRefusalTest`, `PlatformMmsFetcherTest`, `DownloadWaitingMmsTest` |
| A send unanswered for an hour says so, says Retry may send twice, and offers Retry; under an hour it does not | `ConversationRefusalTest`, `RetrySendTest` |
| Showing that state sends nothing; the tap asks for the retry | `ConversationRefusalTest` |
| A retry is dated by the attempt | `TelephonyMessageRepositorySendTest` |
| A picture message offers no Retry | `ConversationRefusalTest` |

### A stalled send: one hour, and it can duplicate
**One hour is a chosen number, not a measured one.** Only the radio's answer is known to be missing, so the message
may have gone, or may still go, and **Retry can then produce a duplicate**. The warning says so. A retry is the
user's tap; nothing is resent for them.

### No Retry on a picture message
Retry passes only a message id to `RetrySend`, which reads the **SMS** table. SMS and MMS ids are separate, so the
button on a failed MMS asked for whatever text message had that number, and would send it if it had itself failed:
a different message, perhaps to somebody else. **Read from the code; not observed.** The test pins that the button
is absent, not the old path.

## Not verified
- That WorkManager runs the queued work promptly on a phone.
- That a send left unanswered for an hour can still reach the recipient, and how often reports are lost.
- That no code outside the tap and the failure notification calls `RetrySend` (read from the code).
