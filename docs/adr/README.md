# Architecture decision records

One file per decision. Never edit an accepted ADR's decision; write a new one that supersedes it.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-native-kotlin-default-sms-app.md) | Native Kotlin app that is the default SMS app | Accepted |
| [0002](0002-telephony-provider-is-source-of-truth.md) | Messages stay in the Android SMS provider; app DB holds only metadata | Accepted |
| [0003](0003-manual-dependency-injection.md) | Manual DI with an AppContainer | Accepted |
| [0004](0004-rules-first-classification.md) | Rules (DLT header + keywords) first, on-device ML second | Accepted |
| [0005](0005-local-export-instead-of-cloud-backup.md) | A local export and import in v1, in SMS Backup & Restore's format, instead of waiting for cloud backup | Accepted |
| [0006](0006-benchmark-data-in-memory-not-in-the-provider.md) | The benchmark's 10,000 messages are generated in memory in a `benchmark` build type, instead of being seeded into the device's SMS provider | Accepted |
| [0007](0007-notification-tap-is-an-explicit-intent.md) | A notification tap opens a conversation through an explicit intent at `MainActivity`, not a Navigation Compose URI deep link | Accepted |
| [0008](0008-delivery-report-pending-intent-is-mutable.md) | The delivery report's `PendingIntent` is mutable, so the status report PDU reaches the receiver; every other one stays `FLAG_IMMUTABLE` | Accepted |
| [0009](0009-delete-is-deferred-not-restored.md) | Undo on a deleted conversation delays the provider delete; it does not delete and restore | Accepted |
| [0010](0010-contact-name-search-joins-on-a-ten-digit-suffix.md) | A contact-name search joins the contacts provider to the message store on a number's last ten digits, as a trailing `LIKE` | Accepted |
| [0011](0011-forwarding-is-a-prefilled-composer-not-a-use-case.md) | Forwarding opens the composer with the body and no recipient; there is no `ForwardMessage` use case, and v1 forwards text only | Accepted |
| [0012](0012-two-intents-and-a-lookup-key-that-rides-along.md) | Add-to-contacts sends `ACTION_VIEW` on a lookup uri or `Insert.ACTION` with `RawContacts.CONTENT_TYPE`, and the lookup key is read in the `PhoneLookup` query that resolves the name | Accepted |
| [0013](0013-preferences-datastore-behind-a-domain-interface.md) | User settings are a Preferences DataStore behind `SettingsRepository` in `core:domain`; the theme is resolved to a `Boolean` at the composition root | Accepted |
| [0014](0014-database-key-is-a-keystore-wrapped-random-passphrase.md) | The database passphrase is 32 random bytes wrapped by a Keystore AES-GCM key; a lost key deletes the database first and then makes a new one; SQLCipher gets a copy it keeps for the process | Accepted |
| [0015](0015-an-unreadable-block-list-fails-open.md) | A block list that cannot be read means "not blocked": the message is announced and the failure reported, because the user learning of a message outranks a preference | Accepted |
| [0016](0016-the-scan-is-driven-by-the-checkpoint-not-a-recreation-flag.md) | A scan runs whenever no scan has completed for today's rules, checked on every launch; the "database was recreated" flag is deleted | Accepted |
| [0017](0017-the-conversation-category-cache-carries-its-message-date.md) | `conversation_meta.category` is updated only by a message not older than the one it came from, so a scan cannot leave an old message's category | Accepted |
| [0018](0018-the-first-scan-is-ordinary-work.md) | The first scan is ordinary WorkManager work: no expedited request, no foreground service, two of WorkManager's four permissions removed | Accepted |
| [0019](0019-reconcile-deletes-only-derived-rows-and-the-apps-own-deletes-drop-their-labels.md) | Reconcile deletes only derived rows, refuses a mass delete and never trusts an unreadable provider; the app's own deletes drop their own labels | Accepted |
| [0020](0020-no-copy-otp-action-while-codes-are-masked.md) | While codes are masked the Copy OTP notification action is not offered (a notification cannot ask "are you sure?"), and a confirmation activity is rejected | Accepted |
| [0021](0021-auto-clean-deletes-only-what-is-provably-expendable.md) | Auto-clean deletes only what is provably expendable (only-a-code OTPs, unread/unsaved/known-date guards, no hand-filed promotions) and shows the count before it starts | Accepted |
| [0022](0022-an-archived-thread-comes-back-by-a-write-on-arrival-and-fails-open.md) | An archived thread comes back by a write on arrival, which fails open; archive is not derived from dates and its undo is not deferred | Accepted |
| [0023](0023-a-mute-is-asked-at-arrival-and-fails-open-and-the-unread-count-is-two-queries.md) | A mute is asked at arrival and fails open (a mute that cannot be read still notifies); the per-conversation unread count is one query per provider table, counted in memory, on every row | Accepted |
| [0024](0024-scheduled-send-fires-an-exact-alarm-when-granted-and-says-so-when-not.md) | A scheduled send fires an exact alarm when granted (inexact, and says so, when not); one hour overdue is not auto-sent; a vanished row, a missed time and an interrupted send are reported, never silent | Accepted |
| [0025](0025-import-writes-a-file-the-user-chose-into-the-provider-and-labels-what-it-writes.md) | Import checks the role first, validates the whole file before it writes, de-duplicates on address key, exact date, exact body and box, and labels what it writes | Accepted |
| [0026](0026-an-encrypted-export-is-this-apps-own-format-keyed-by-a-passphrase-it-never-stores.md) | An encrypted export is this app's own format (PBKDF2 into AES-GCM/HKDF streaming, header authenticated), keyed by a passphrase of at least 12 characters that the app never stores | Accepted |
| [0027](0027-the-app-lock-is-in-memory-fails-closed-and-is-consulted-only-by-the-screen.md) | The app lock is held in memory (a dead process comes back locked), an unreadable setting fails closed, a phone with no screen lock is a deliberate lockout, and nothing that runs without a screen may consult the lock | Superseded by 0052 |
| [0028](0028-mms-in-a-backup-is-the-same-xml-with-lazily-read-parts-and-a-bound-on-one-part.md) | MMS in a backup is the same XML, with parts read one message at a time, a 6 MiB ceiling on one part derived from a stated memory budget, and a part left out is still written without its bytes | Accepted |
| [0029](0029-an-rbm-agent-is-its-own-sender-kind-recognised-by-its-host.md) | A Google RBM agent address (host exactly `rbm.goog`) is its own sender kind, a business with no DLT header; its key is unchanged, its name is read from the local part and fails soft, and the classifier version rises to 2 | Accepted (superseded in part by 0030) |
| [0030](0030-an-rbm-agents-encoded-address-is-the-same-sender-and-the-key-moves.md) | An RBM agent's encoded (base32) address is the same sender as its plain one, decoded and put through the same whole-host test; its key is the decoded address's, which fixes a block or move from the inbox that matched no message, and orphans any made against the old key | Accepted |
| [0031](0031-the-rcs-bot-message-part-is-metadata-not-an-attachment.md) | The RCS bot message part (`application/vnd.gsma.botmessage.*`) is card metadata, excluded from a message's attachments in the data layer unless it is all the message has; the export still carries it | Accepted |
| [0032](0032-opening-a-conversation-marks-it-read.md) | Opening a conversation marks the whole thread read through the existing `MarkConversationRead`, on open rather than on scroll; a message arriving into an already-open thread stays unread, and the write stays a no-op while the app is not the default | Accepted |
| [0033](0033-the-scan-looks-again-above-its-checkpoint.md) | A completed scan looks again, forward only, above each table's checkpoint: silently, once per process, after a delay; it never un-completes the scan and deletes nothing | Accepted |
| [0034](0034-a-restore-is-detected-by-identity-and-the-derived-data-is-rebuilt.md) | A restore is detected by identity (a sample of labels whose message is gone or in another thread, by simple majority, only when the provider is demonstrably alive) and the derived data is discarded in one transaction and rebuilt by the ordinary scan: delete-and-rescan, not mark-and-sweep | Accepted |
| [0035](0035-incoming-sms-is-simulated-by-calling-the-real-receiver-in-process-from-the-debug-build.md) | Incoming SMS is simulated by calling the real `SmsDeliverReceiver` in-process with a real PDU from the debug build, with no component and no screen, enforced debug-only by a source test and a built-APK check | Accepted |
| [0036](0036-the-inbox-waits-for-the-encrypted-database-before-it-shows-anything.md) | The inbox waits for the encrypted database before it shows anything (status quo, measure first); a plaintext index of hidden threads is a disclosure decision and is rejected unless the open is shown to dominate | Proposed |
| [0037](0037-finding-each-blank-threads-newest-message-with-one-sub-select-per-chunk.md) | Each blank thread's newest message is found with one sub-select per chunk, by newest date (never `MAX(_id)`), relying on the provider's private table names, with a plain read where it is refused or answers nothing; per-thread `LIMIT 1` weighed and not chosen | Proposed |
| [0038](0038-a-provider-placeholder-is-not-an-address-and-an-unreadable-thread-stays-listed.md) | The provider's `'UNKNOWN_SENDER!'` is dropped where the canonical-addresses table is read, so every screen says "Unknown sender"; a listed thread with no readable message stays listed, and what it is stays an open position | Proposed |
| [0039](0039-a-numeric-senders-text-is-read-and-believed-only-when-decisive.md) | A numeric sender's text is scored with the business scorer, and believed only when one side leads by 2 or more; otherwise it stays Personal. New `Reason.NUMBER_CONTENT`; `CLASSIFIER_VERSION` 2 → 3 | Accepted |
| [0040](0040-the-classifier-reads-english-only.md) | The classifier reads English only in v1: no Hindi or other non-English keywords, OTP triggers or money verbs, and the cost of that is written down | Accepted |
| [0041](0041-a-notification-switch-suppresses-by-not-posting-and-shows-the-systems-state.md) | A per-channel notification switch suppresses by **not posting**, never by rewriting the channel's importance (which can only be lowered, only while the user has not touched it, and never raised); and every row reads the system's own state, because the app's switch is a second gate and never a louder one | Accepted |
| [0042](0042-the-ml-fallback-moves-to-v1-1.md) | The ML fallback moves to v1.1 and v1 ships on rules only; the labelled corpus is still needed to measure v1. Amends the timing in 0004 | Accepted |
| [0043](0043-a-waiting-mms-is-an-arrival-and-brings-an-archived-thread-back.md) | A waiting MMS is an arrival: a new one un-archives its thread without notifying, unless the sender is blocked, and fails open. Extends 0022 | Accepted |
| [0044](0044-auto-clean-does-not-run-when-it-cannot-ask-the-contacts.md) | Auto-clean does not run without contacts access, and asks a strict `isSaved` that throws rather than answering null. Amends 0021 | Accepted |
| [0045](0045-auto-clean-reaches-the-blocked-folder.md) | Auto-clean reaches the Blocked folder, where age alone decides; the first Blocked clean waits for a confirmed count. Amends 0021 | Accepted |
| [0046](0046-deleting-a-conversation-takes-its-scheduled-messages-and-holds-any-that-fall-due-in-the-undo-window.md) | Deleting a conversation takes its scheduled messages with it, and a message that falls due in the undo window is held | Accepted |
| [0047](0047-a-blocked-contact-can-never-have-a-pending-message-and-the-guard-sits-at-the-send-boundary.md) | A blocked contact can never have a pending message; the guard sits at the send boundary, and every route into the state is enumerated | Accepted |
| [0048](0048-a-block-is-judged-when-the-message-lands-not-when-it-is-announced.md) | A block is judged when the message lands: a blocked sender's group message notifies, and their waiting MMS is fetched before it is judged | Accepted |
| [0050](0050-an-import-is-an-arrival-and-brings-an-archived-thread-back.md) | An import is an arrival: a received, newly written message un-archives its thread (once per thread, silently, unless the sender is blocked), through the one shared rule. Extends 0043 | Accepted |
| [0052](0052-the-app-lock-is-removed.md) | The app lock, hidden conversations and screenshot blocking are removed: the lock silently dropped an encrypted import and cost more decisions than it was worth | Accepted |
| [0053](0053-blocking-says-what-auto-clean-will-then-delete.md) | Blocking warns, with a count, when auto-clean will go on to delete the sender's messages. Follows 0045 | Accepted |
| [0055](0055-a-refused-provider-read-in-the-device-report-is-unanswerable-not-zero.md) | The device report reads a refused provider query as UNANSWERABLE, never as an empty list or zero, and asks the phone for the placeholder's code points (privacy-filtered). Extends 0038 | Accepted |
| [0056](0056-the-gate-is-defined-once-and-a-run-that-skips-what-ci-requires-fails.md) | The gate is `tools/gate.sh`, run by CI and by hand; a run that skips what CI requires fails, or says NOT A FULL RUN and exits 3 | Accepted |
| [0057](0057-an-instrumented-failure-keeps-the-lines-that-name-our-code.md) | An instrumented failure's excerpt keeps the message, the throwing frame and our own frames, not the first four lines | Accepted |
| [0059](0059-a-refusal-is-said-in-words-where-it-was-asked-for.md) | A refusal is said in words, as state, where it was asked for, with what can still be done; nothing is retried unasked | Accepted |
| [0061](0061-the-catch-up-looks-a-bounded-window-below-its-checkpoint.md) | The scan's catch-up reads a 500-id window under each checkpoint and relabels messages whose label is missing or older than the message, for a reused `content://sms` id; no fingerprint column. Reverses a pre-commitment in docs/04 §3 | Accepted |

Template:

```markdown
# NNNN. Title
Date: YYYY-MM-DD · Status: Proposed | Accepted | Superseded by NNNN
## Context
## Decision
## Consequences
## Alternatives considered
```

**Gaps in the numbering are permanent: ADR-0049, ADR-0051 and ADR-0054 are retired and must not be reallocated.** Steps 2.15 and 2.21 were cancelled with the app lock, so their decisions will never be written; there is no missing decision record. Take the next number above the highest, never a gap.

**ADR-0054 is a gap with no recorded reason.** It appears in no file, no index row and no commit message in this repository's history; it was allocated and never written, and why was not written down either. It is listed as retired rather than reused because this table cannot show that it was never spoken for, and a number that may have been referred to outside the repository is not worth the saving. **Recording an unexplained gap as unexplained is the point:** the next session should not have to repeat this search.

**Reserved, and not a gap: ADR-0058.** It is named by step 2.31 and is deliberately unwritten: it would assert what the platform does with message ids, which nothing in this repository can falsify, so that observation lives in the step and its row with its date and build (rule 15). **ADR-0060** is named by step 2.36 and will be written when that step is built. **ADR-0061** was issued once and withdrawn before any document named it, and was issued again to step 2.31 (the catch-up's window under its checkpoint); **ADR-0062 is the next number free.**
