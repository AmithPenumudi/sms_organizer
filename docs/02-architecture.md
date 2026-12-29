# 02. High-level architecture (HLD)

Status: draft v1 (2026-12-02). Read `01-requirements.md` first.

## 1. One-paragraph summary

A single native Android app written in Kotlin with Jetpack Compose. It is the phone's **default SMS app**, so Android hands it every incoming SMS/MMS and lets it write to the system SMS store (the *Telephony provider*). The Telephony provider stays the source of truth for message content. Our own encrypted database (Room + SQLCipher) stores only what Android does not know: category, why, OTP, sender overrides, and later cards and reminders. A pure-Kotlin **classifier** decides the category on the device. Nothing is sent to any server.

## 2. Architecture style

- **Layered, unidirectional data flow** (Google's recommended app architecture): UI → ViewModel → Use case (domain) → Repository → Data source.
- UI observes `StateFlow`s; events go down, state comes up.
- Domain logic that has no Android dependency (classifier, parsers, OTP extraction, models) lives in **plain Kotlin/JVM modules**, so it is fast to unit test and can never touch the UI thread or the network by accident.

```mermaid
flowchart TB
  subgraph UI["UI layer (Compose)"]
    Inbox[Inbox screen<br/>3 tabs]
    Conv[Conversation screen]
    Compose[New message screen]
    Settings[Settings / onboarding]
  end
  subgraph VM["Presentation"]
    InboxVM[InboxViewModel]
    ConvVM[ConversationViewModel]
    ComposeVM[ComposeViewModel]
    OnbVM[OnboardingViewModel]
  end
  subgraph Domain["Domain (pure Kotlin)"]
    UC1[ObserveInbox]
    UC2[SendMessage]
    UC3[ProcessIncomingSms]
    UC4[MoveConversation]
    UC5[ScanInbox]
    CLS[Classifier<br/>rules + ML port]
    OTP[OtpExtractor]
  end
  subgraph Data["Data layer"]
    MsgRepo[MessageRepository]
    LabelRepo[LabelRepository]
    ContactRepo[ContactRepository]
    SimRepo[SimRepository]
  end
  subgraph Sources["Data sources"]
    TP[(Android Telephony provider<br/>content://sms, content://mms)]
    DB[(App DB: Room + SQLCipher)]
    CP[(Contacts provider)]
    SM[SmsManager / SubscriptionManager]
    KS[Android Keystore]
  end
  subgraph System["Android system entry points"]
    R1[SmsDeliverReceiver]
    R2[MmsWapPushReceiver]
    S1[HeadlessSmsSendService]
    R3[SmsStatusReceiver]
    R4[NotificationActionReceiver]
    W1[InboxScanWorker]
  end

  Inbox --> InboxVM --> UC1
  Conv --> ConvVM --> UC2
  ConvVM --> UC4
  Compose --> ComposeVM --> UC2
  Settings --> OnbVM --> UC5
  UC1 --> MsgRepo & LabelRepo & ContactRepo
  UC2 --> MsgRepo & SimRepo
  UC3 --> CLS & OTP & MsgRepo & LabelRepo
  UC5 --> CLS & MsgRepo & LabelRepo
  UC4 --> LabelRepo
  MsgRepo --> TP & SM
  LabelRepo --> DB
  DB -.key.- KS
  ContactRepo --> CP
  SimRepo --> SM
  R1 --> UC3
  R2 --> MsgRepo
  S1 --> UC2
  R3 --> MsgRepo
  W1 --> UC5
```

## 3. Components

Each component lists its single responsibility, its inputs and outputs, and who calls it. Names match the classes we will create.

### 3.1 System entry points (`:core:telephony`)

These four are **mandatory** for Android to offer the app as default SMS app (AOSP role definition for `android.app.role.SMS`). If any is missing, the app silently does not appear in the default-app list.

| Component | Android type | Gate permission | Intent | Responsibility |
|---|---|---|---|---|
| `SmsDeliverReceiver` | BroadcastReceiver | `BROADCAST_SMS` | `SMS_DELIVER` | Turn PDUs into one message, hand to `ProcessIncomingSms`. Uses `goAsync()` and finishes within 10 s. |
| `MmsWapPushReceiver` | BroadcastReceiver | `BROADCAST_WAP_PUSH` | `WAP_PUSH_DELIVER`, mime `application/vnd.wap.mms-message` | Parse the MMS notification out of the push's `data` extra and ask `SmsManager.downloadMultimediaMessage` to fetch the message into an `MmsPduProvider` uri. Nothing else: the fetch happens in another process and answers on `MmsDownloadedReceiver`, so this one returns in microseconds and needs no `goAsync()`. Step 1.5c-iii. |
| `HeadlessSmsSendService` | Service | `SEND_RESPOND_VIA_MESSAGE` | `RESPOND_VIA_MESSAGE` | Send the quick reply chosen on the call screen via `SendMessage`, on the platform's default SIM -- the intent names none. Stops itself once the send has been handed over. Step 1.4e. |
| `MainActivity` | Activity | none | `SENDTO` on `sms`, `smsto`, `mms`, `mmsto`; `SEND` of `text/plain` | Open the compose screen pre-filled. Two filters, not one: a filter matches only when its action and its data both match, and shared text carries a MIME type and no URI. Step 1.4e. |

All four are declared in `app/src/main/AndroidManifest.xml` rather than in
`core:telephony`'s library manifest, even though three of the classes live in
that module. The role is an all-or-nothing contract and a missing or wrongly
gated component makes the app silently absent from the default-app list
(`08-debugging.md` §7), so it is worth having the whole contract — components,
gate permissions and the permission list — reviewable in one file. Added in
step 1.1 as stubs that log; TC-ROLE-01 asserts the declarations.

Supporting (not required by the role, but needed):

| Component | Responsibility |
|---|---|
| `SmsStatusReceiver` (not exported) | Receives the sent/delivered `PendingIntent`s and updates the message's `type`/`status` in the provider. |
| `NotificationActionReceiver` (not exported) | Handles Copy OTP, Mark read, Reply (`RemoteInput`) from notifications. |
| `DefaultSmsChangedReceiver` | Listens to `ACTION_DEFAULT_SMS_PACKAGE_CHANGED`. Logs the change and is the hook later steps hang "the role went away" work off. It is *not* what read-only mode in the UI reacts to — see §4.5 and `PlatformDefaultSmsAppRepository` below. |
| `PlatformDefaultSmsAppRepository` | Implements `DefaultSmsAppRepository` (interface in `:core:domain`). The only class that knows the API-level split in FR-M1: `RoleManager.ROLE_SMS` on Android 10+, `Telephony.Sms.getDefaultSmsPackage` on API 26-28. Also builds the role-request `Intent`, which cannot be on the interface because `Intent` is Android and the interface is in a pure-Kotlin module. |
| `MmsNotificationParser`, `MmsMessageParser` (internal) | The MMS PDU codec, on top of `WspReader`: the WAP push's notification into an `MmsNotification`, and the downloaded `M-Retrieve.conf` into an `MmsMessage` with its parts. Pure Kotlin on byte arrays -- no Android, no I/O -- so every carrier quirk is a JVM test (docs/07 §3.9). A PDU it cannot read is `null`, never an exception: the callers are broadcast receivers. There is no *writer*: `downloadMultimediaMessage` has Android's own MmsService build the acknowledgement. Internal to the module, because the bytes of a PDU are not a shape any other module should see. Step 1.5c-i. |
| `MmsDownloadedReceiver` (not exported) | The other half of the download: the result `PendingIntent` `MmsWapPushReceiver` handed the platform. Reads the PDU back out of `MmsPduProvider`, parses it, maps it to an `IncomingMms` and hands that to `ProcessIncomingMms` -- then deletes the PDU, whether or not any of that worked. Which SIM fetched the message and which PDU it is travel on the intent's own uri, because a `PendingIntent`'s extras are the *sender's* and the platform fills in only its own. Step 1.5c-iii. |
| `MmsPduProvider` (not exported) | A `ContentProvider` over a cache subdirectory whose whole job is to be somewhere Android's MmsService can write. `downloadMultimediaMessage` takes a uri, not a path, and the service runs in another process, so a file of ours is not reachable and a uri of ours is -- with `grantUriPermissions` and one uri per download. **This is also why the app needs no `INTERNET` permission (NFR-1): the HTTP fetch is the platform's, not ours.** The uri's last segment is treated as untrusted input and has to be a 32-character hex token, because the caller is another process. Step 1.5c-iii. |
| `InboxScanWorker` (WorkManager) | First-launch and "re-classify all" scans, in batches of 500, resumable from `scan_state`. Ordinary work, not expedited (ADR-0018); queued on **every** launch when no scan has completed (ADR-0016). |
| `ReconcileWorker` (WorkManager, nightly, and once at process start) | Removes the labels of messages the provider no longer has, for deletes made elsewhere, and brings the category cache of the threads they were in back in line (TC-DB-03). **Deletes only derived rows**, asks the provider about our label ids a page at a time, ends the run with no delete when the provider cannot answer, and refuses a run that would delete over half of all labels, or in which every label is an orphan (ADR-0019). Queued only once the first scan has completed. Ordinary work (ADR-0018). The app's own deletes drop their labels themselves (`ForgetLabels`), so this is the net for foreign deletes only. |
| `AudioModeCallStateRepository` (`core:telephony`) | `CallStateRepository`: whether the phone is in a call, from `AudioManager.getMode()` (`MODE_IN_CALL` / `MODE_IN_COMMUNICATION`), **no permission, no `TelephonyManager`**, app-based calls included (FR-S10). Pushed by `OnModeChangedListener` from API 31; below it re-read on `refresh()`, which `MainActivity` calls on resume and on user interaction (NFR-5: no polling). |
| `AutoCleanWorker` (WorkManager, daily, queued only while a switch is on) | Optional deletion of old one-time codes and old promotions (FR-S8, ADR-0021): `AutoClean.run` with the settings **as they are when it runs**, deleting through `DeleteMessages` (so labels go with the messages, ADR-0019), **never from a pinned conversation** (an unreadable pin store fails the run, ADR-0022), at most 1,000 of each kind a run. Settings shows the count and asks before any change that could delete more. |

### 3.2 Domain (`:core:domain`, `:core:classifier`, `:core:model`)

| Component | Responsibility |
|---|---|
| `Classifier` | `classify(SmsInput, Context) → Classification(category, reason, confidence, otp)`. Pure function, no I/O. Detail in `05-classification.md`. |
| `SenderParser` | Parse DLT header `AX-HDFCBK-T` into prefix/brand/suffix; normalise phone numbers; build `senderKey`. |
| `OtpExtractor` | Find the OTP in a body. |
| `MlClassifierPort` (interface) | Phase 2b: on-device model behind an interface so the classifier can be tested with a fake. |
| `ProcessIncomingSms` | Store → classify → save label → notify. Idempotent (see 3.4). |
| `ProcessIncomingMms` | The same four steps for a downloaded MMS (step 1.5c-ii). Separate from `ProcessIncomingSms` rather than one use case over a common type: what arrives is different (one `IncomingSms` against a message with parts, several addresses and a carrier's own identifier), and so is how a redelivery is recognised. What the classifier is given is the message's text parts joined -- not its subject, and not the name of a photo. |
| `ClassifyAndNotify` (internal) | The tail both of them share, once the row is stored: look the sender up, classify, notify, mark seen. One class rather than a copied sequence, because the *order* is the requirement (§4.1) and a copy of an order drifts. A classifier that throws costs the verdict and not the message; a `seen` flag that will not write costs the flag and nothing else. |
| `SendMessage` | Validate, pick SIM, insert into outbox, send, track status. |
| `Search` | One question, two providers (FR-M11, steps 1.6a and 1.6b). The message store is asked what contains the query; the contacts provider is asked which numbers answer to it as a *name*, and those go into the same selection -- so a saved contact is found by name, a bank by its DLT header, and a message matching both ways is one result. The only read in the app that is not a `Flow`: a search is a question asked once, and a blank query reaches neither provider. |
| `ObserveInbox` | Combine conversations from the provider with the blocked set, the cached category of each conversation and the sender overrides into `Flow<List<ConversationSummary>>`, **every** conversation carrying the tab it is in (`ConversationSummary.category`, by `05` §7). The tab is chosen downstream, by the screen's state, so the three tabs and their unread counts are cut from one list and cannot disagree. **It is a five-way `combine`, so its first emission waits for all five upstreams**: the provider read and the four Room flows, which are the first users of the encrypted database; the provider read adds a 150 ms debounce to its first read as to every later one (docs/07 §3.23, TC-PERF-04). |
| `ObserveConversation(threadId)` | Messages of one thread + labels + OTP chips. Also what to call the sender of each message, for a thread more than one person has sent to -- empty otherwise, so the screen asks one question rather than deciding what a group is (step 1.5b). |
| `MoveConversation` | Write a sender override and re-label that sender's messages. |
| `BlockSender`, `UnblockSenders` | Add or remove a sender in `BlockedSenderRepository` (FR-M12, step 1.6d). `BlockSender` takes the address a message arrived from and asks `SenderParser` who that is, which is the one rule in it; `UnblockSenders` takes the keys a Blocked row carries, because a thread can rest on more than one. |
| `ObserveBlocked` | The Blocked folder: the conversations `ObserveInbox` leaves out, with the keys that put them there. One predicate decides both (`Conversation.blockedBy`), so the two lists cannot show the same thread. |
| `ScanInbox` | Classify every message without a label (or with an old `classifierVersion`). |
| `ArchiveConversation`, `PinConversation`, `MuteConversation` | Write `CONVERSATION_META` (FR-M15, FR-M16, FR-M19), **per conversation** -- unlike *Move to...* and *Block*, which are the sender's (§4.4). Take a list, so a selection is one call. Archiving is undone by an incoming message, not only by the user: `ClassifyAndNotify` clears it after notifying, fail-open (ADR-0022). Archive's undo is the opposite write: no timer, no deferred write, because the flag is reversible (ADR-0022). `MuteConversation` (step 2.5b) writes only the flag: the rule is `ClassifyAndNotify` asking `isMuted` at arrival, which fails open (ADR-0023). |
| `ObserveArchived` | The Archived folder: the conversations `ObserveInbox` leaves out because the user archived them (FR-M15, step 2.5a), newest first. A filtered view like `ObserveBlocked`; one that is also blocked is in neither (blocking hides it). `ObserveInbox` puts pinned conversations first, newest first among themselves, in the one list the tabs are cut from, so they are first in every tab (FR-M16). |
| `DeleteConversation` | Deletes a whole thread and takes its notification down (FR-M10, step 1.6c). Not undoable, and nothing in it tries to be: the undo the requirement asks for is a *delay* in front of it, held by `InboxViewModel`, so by the time this runs the decision is final (ADR-0009). |
| `DeleteMessages`, `MarkRead` | The bulk message actions of FR-M18, taking a list so the UI's selection mode has one call rather than a loop (step 1.7d). **Forwarding is not one of them and has no use case at all** (ADR-0011, step 1.7b): it opens the composer with the message's body and no recipient, and the write is `SendMessage`'s once the user has chosen one. FR-M18 asks for "forward *a* message", singular, and a use case could not take the one argument that matters -- who it is going to -- because nobody has chosen it yet. |
| `MarkAllRead` | FR-M18's "mark everything read", which is not `MarkRead` with a longer list: nothing counts the unread messages, so there is no list to build. One provider statement per table (`read = 0` → `1`) and then every incoming notification cancelled, in a `finally` -- a write that half-succeeded still leaves badges standing for messages that are now read, and a badge for a message the user cannot find is worse than one write that failed (step 1.7d). `Notifier.cancelAllIncoming` leaves the send-failed notifications alone: they are about the user's own outgoing messages and have nothing to do with reading. |
| `ScheduleMessage` | Store a pending send, arm the alarm, cancel or edit before it fires (FR-M21, ADR-0024). **Per message one `AlarmManager` alarm**, exact when `SCHEDULE_EXACT_ALARM` is granted and inexact (with a notice) when not. The row is **not** in the provider until it fires (TC-SCHED-02). |
| `FireScheduledMessage`, `RearmScheduledMessages` | The fire path and the re-arm path (step 2.6a, ADR-0024). Fire claims `PENDING`→`SENDING` with one conditional update (a double fire sends once), hands the message to `SendMessage`, and then marks it `SENT` or `FAILED`; a fire that finds **no row** reports itself. Re-arm runs on `BOOT_COMPLETED`, `MY_PACKAGE_REPLACED`, the exact-alarm permission change and process start, is idempotent, and applies the overdue rule (under an hour is sent at once, over is `MISSED`). No polling (NFR-5). |
| `ScheduledProblems`, `ScheduledNotifier`, `SendScheduledNow`, `DiscardScheduled` | What the user is told and may do when a scheduled message does not go (step 2.6c, ADR-0024 decisions 7 and 8). `ScheduledNotifier` is given a saved name or none and a time, **never a body or an address**. Fail-open: a notification that cannot post is reported and changes nothing about the row. `SendScheduledNow` (Retry, Send now, Send again) and `DiscardScheduled` take the state the screen **showed**, so a stale tap does nothing. |
| `ObserveScheduled`, `ScheduleNotice` | The Scheduled screen's list (step 2.6b): `PENDING`, `FAILED` and `MISSED` rows in firing order with the recipient named as the inbox names it; cancelled and sent rows are not listed (tombstones with no text, ADR-0024). A store that cannot be read is reported as **unreadable**, never as an empty list. `ScheduleNotice` is what a composer says right after a schedule (set for a time, or could not). |
| `ExportMessages`, `ImportMessages` | Read or write the SMS Backup & Restore XML through a `Uri` the user picked, de-duplicating on import (FR-B1..B4, ADR-0005). **`ExportMessages` (step 2.7a) streams**: it reads the provider 500 messages at a time through `MessageRepository.page`, hands each to a `BackupWriter` and holds no list; the header's count comes from `MessageRepository.count`. It is all or nothing: a `BackupDestination` whose file is deleted on any failure or cancellation. The XML writer is in `core:data` (`SmsBackupXmlWriter`, over `XmlSerializer`); the Uri is the screen's, and the domain sees only a stream. **`ImportMessages` (step 2.7b, ADR-0025)** checks the role before it opens the file, then runs two passes over it: pass 1 reads the whole file and writes nothing (so a damaged file changes nothing), pass 2 writes what the provider does not already have through `MessageRepository.importSms` in batches of 100. What is "already there" is a `BackupDedup` key (address key, exact date, exact body, box) held in a compact `KeySet`, not a list of messages. The parser is `SmsBackupXmlReader` in `core:data`, behind `BackupReader`. **What import writes it labels** with a `MessageLabeller` (the one `ScanInbox` uses), and it labels already-present messages that the file holds and that have no label, which is what lets an interrupted import be finished by running the same file again. **MMS (step 2.7d, ADR-0028)**: the export writes `<mms>` after the texts, ten messages a page and **no bytes in a page**: `MessageRepository.exportableMmsPage` returns each message with its addresses and its parts' descriptions, and `readPart` reads one part's bytes only when its message is written, refusing anything over `ExportMessages.MAX_PART_BYTES` (6 MiB) without having read it all. **MMS import (step 2.7d-ii)**: `SmsBackupXmlReader` yields a sealed `ImportedMessage` (a text or a picture message, one at a time, its parts decoded when it is reached and dropped when it is written); `ImportMessages` keys a picture message by the carrier's `m_id` or, without one, by a canonical identity (`BackupDedup.MmsIdentity`: date to the second, the address set, box, text, attachments' type and name; no bytes), indexes the phone's own pictures by identity only, and writes each one whole through `MessageRepository.importMms`, which **removes the row again if a part fails**. **Encryption (step 2.7c, ADR-0026)** is a port, `BackupCipher`: it wraps a `BackupDestination` or a `BackupSource` so that the use cases above are unchanged. `TinkBackupCipher` in `core:data` is the one implementation (PBKDF2, then AES-GCM/HKDF in 4 KiB segments with a 29-byte authenticated header); it takes ownership of the passphrase `CharArray` and zeroes it once the key exists, and derives the key once however many passes read the file. |

### 3.3 Data (`:core:data`, `:core:database`)

| Component | Responsibility |
|---|---|
| `TelephonySmsDataSource` | All reads/writes of `content://sms` and `content://mms-sms/conversations`. The only class that knows column names. |
| `TelephonyMmsDataSource` | Reads `content://mms` and the two tables under it -- the parts (`content://mms/part`), which hold the body as well as the attachments, and the addresses (`content://mms/{id}/addr`). Normalises `date` from seconds to milliseconds, drops the SMIL layout part, and marks a thread's MMS read. Since step 1.5c-ii it also *writes* a downloaded one: the message row, then its parts and its addresses, whose uris carry the message id in the **path** (`content://mms/{id}/part`, `content://mms/{id}/addr`) because that is the only form the provider accepts an insert on. The one class here that takes a `Context` rather than a `ContentResolver`, because an MMS row carries no address and so `Telephony.Threads.getOrCreateThreadId` -- a `Context` call -- is the only thing that can say which conversation it belongs to (docs/04 §2). |
| `SmsSender` | Wraps `SmsManager` per subscription: divide, send multipart, attach status `PendingIntent`s. |
| `SimRepository` | Active SIMs from `SubscriptionManager` (name, slot, colour), as a `suspend` read rather than a `Flow`: changing a SIM means opening the tray, which takes the user out of the app, so the conversation screen reads the list when it opens. Implemented by `PlatformSimRepository` in `:core:telephony`. Needs `READ_PHONE_STATE`; a refusal is an empty list, never an exception. Reads the name, the slot and the colour and never the SIM's own number or ICCID (NFR-1). |
| `ContactRepository` | The contacts provider, in both directions. Phone number → contact name/photo through `PhoneLookup`, cached in memory and invalidated by a contacts `ContentObserver` **that is registered on the first lookup the platform allows and not when the repository is built** (registering it opens the contacts provider, which needs `READ_CONTACTS`, and the repository is built at launch before that permission can have been asked for; a refusal is not an error and is not remembered, so the first lookup after a grant registers it, step 2.8 follow-up, docs/08 §7). Name → that contact's phone numbers through `Phone.CONTENT_FILTER_URI`, which is what makes a search for "Sakura" a question the message store can answer (step 1.6b, ADR-0010): **not** cached, capped at 20 numbers, and asked with `search_phone_number=0` because the message search already matches `address` against what was typed. Neither direction reports a revoked `READ_CONTACTS` as an error -- every caller has the address to fall back on. Since step 1.7c the `PhoneLookup` read also carries the contact's **lookup uri**, built from `LOOKUP_KEY` and `CONTACT_ID` in the same query, because opening a saved contact (FR-M17) needs an address for it and a second round trip per row would buy nothing (ADR-0012). |
| `AppDatabase` (Room + SQLCipher) | Tables in `04-data-storage.md`. |
| `KeyManager` | Creates and unwraps the database passphrase with Android Keystore. |
| `MessageRepository` | Facade over the Telephony data sources; exposes `Flow`s driven by a `ContentObserver` on `content://mms-sms/`. **A conversation whose provider `snippet` is blank gets its preview from the thread's newest message** (docs/04 §2), remembered per thread and failing open. A thread is read from both tables and merged here, then sorted -- not through the provider's own union view (`content://mms-sms/conversations/{id}`), which serves only the columns the two tables share and so leaves out the part table, i.e. the body of every MMS in it. Mark read writes to both, because the thread's unread flag is computed from both -- and marking one message seen takes the `Message`, not its id: both tables count `_id` from 1 (docs/04 §3), so an id alone does not say which table to write to. |
| `LabelRepository` | Facade over `AppDatabase` for labels and sender overrides. |
| `ConversationMetaRepository` | What the user did to a conversation (step 2.5a): pinned, archived (muted joins in 2.5b). A port of its own, because a pin or a mute is the user's act and cannot be recomputed, where a label is derived. Observing fails **open** (an unreadable store is "nothing organised", so no conversation is hidden); `pinnedAmong` and the writes **fail**, and each caller decides what that costs (ADR-0022). |
| `BlockedSenderRepository` | Who the user has blocked (FR-M12). `RoomBlockedSenderRepository` (`core:data`, over `sender_profile.blocked`) since step 2.1, so a block survives the process; `InMemoryBlockedSenderRepository` from step 1.6d remains for the `benchmark` build only. A block that cannot be read is read as "not blocked" (the message is notified, not lost). |
| `SettingsRepository` | User settings: theme (FR-U1) since step 1.8, app lock (FR-P1) and auto-clean (FR-S8) later, and the per-channel notification switches (FR-S12) since 2.10 -- stored as the set of channels switched **off**, by `MessageChannelId.name`, so a channel added in a later version defaults to notifying with no migration. **Preferences** DataStore, not Proto (ADR-0013): a handful of independent scalars, with no protobuf toolchain in the build to hold them. Not in the encrypted database on purpose -- losing the keystore key should cost the user their theme, not the app. The interface is in `core:domain` with the other repositories and the implementation is in `core:datastore`, whose whole API is `preferencesSettingsRepository(context)`: the `DataStore` type never leaves the module. A file it cannot read emits the default rather than throwing, because the collector is the theme wrapped around every screen -- **except the app lock (step 2.8), whose unreadable file reads as ENABLED**: its default (off) would open the app, and failing closed costs one prompt (ADR-0027). |
| `AppLock`, `LockCapability` (`core:domain`), `AppLockGate` and `BiometricAppAuthenticator` (`:app`) | The app lock (FR-P1, step 2.8, ADR-0027). **`AppLock` is a pure state machine** (`UNKNOWN` → `LOCKED` → `OPEN`) on a monotonic clock, **held in memory and nowhere else**, so a process that dies comes back locked. `LockCapability` is the port that asks the platform whether a screen lock or biometric exists, asked each time and implemented in `:app` over `BiometricManager`; the Settings feature sees only the port. **`AppLockGate` wraps `MainActivity`'s whole content**: while not open, no screen is composed. `MainActivity` feeds the lock its settings and the `onStart`/`onStop` of the activity (not a rotation), and keeps `FLAG_SECURE` on while the lock is enabled. **Nothing that runs without a screen may consult the lock** -- no receiver, worker, alarm or use case is given it (TC-LOCK-05, `LockIsolationTest`). |
| `CallStateRepository` | `Flow<Boolean>`: is a call in progress (FR-S10). Reads `AudioManager.getMode()`, which needs **no permission** and is also true for app-based calls; `TelephonyManager` would need `READ_PHONE_STATE` and see cellular calls only. It can say that a call is happening, never who is calling. |
| `BackupRepository` | Serialises to and parses the SMS Backup & Restore XML; the file itself is a SAF `Uri`, so no storage permission (ADR-0005). |

### 3.4 Notifications (`:core:notifications`)

| Channel id | Name | Importance | Used for |
|---|---|---|---|
| `personal` | Personal | High | Personal messages |
| `otp` | OTPs | High | Transactional message with an OTP |
| `transactional` | Transactional | Default | Bank alerts, bills, orders |
| `promotional` | Promotional | Low (silent) | Promotions (FR-S7) |
| `send_failed` | Failed to send | High | Send failures, and scheduled messages that did not go (failed, missed, interrupted, lost; step 2.6c, ADR-0024). Posted under their own tag, so a scheduled message's id never meets a message's. |

One notification per conversation (id = threadId), grouped by channel, `MessagingStyle` for Personal. Actions: Reply, Mark read, Copy OTP (only if OTP present).

**The user can switch the first four off in Settings** (FR-S12, step 2.10, ADR-0041). The switch
suppresses by **not posting** -- `ClassifyAndNotify` consults it beside the block list and the
mute -- and never by rewriting the channel. Rewriting is not available: an existing channel's
importance is changed only if the new value is *lower* and the user has not altered any setting on
that channel, and it can never be raised, so a switch built on it would be one-way and would fail
differently per user. `send_failed` has a row and no switch, for the asymmetry FR-S12 records.

**Each row also reads what Android allows** (`NotificationCapability`, a `core:domain` port
implemented in `:app`). The app's preference is a second gate and never a louder one: it can
suppress a notification the system would have allowed and can never restore one the system blocks.
A channel the user blocked in Android's settings therefore reads off on this screen and cannot be
switched on here. **The channel ids themselves live in `core:model` as `MessageChannelId`**, because
`core:datastore` stores which are switched off and `feature:settings` draws a row for each, and
neither may depend on `core:notifications` (docs/03 §1).

**Reply** (step 1.4f) is a `RemoteInput` field in the shade, and three things
about it are load-bearing:

- **Its `PendingIntent` is mutable.** The typed text arrives through a fill-in
  intent the platform attaches, and a fill-in on an immutable `PendingIntent` is
  ignored -- ADR-0008 again, where the same mistake made every delivery report
  read as a success. Here it would deliver an empty reply every time. It is safe
  for the same reason the delivery one is: explicit, naming a receiver that is
  not exported, so nothing outside the app can get hold of it.
- **Who to reply to, and on which SIM, travel on the intent.** The shade has no
  recipient field and no picker, and the message being replied to is the only
  non-arbitrary answer to either (§4.2).
- **It is offered on Personal only**, alongside `MessagingStyle` and for the same
  reason: a bank header is not a conversation, and most of them are addresses no
  SMS can be delivered to at all.

**Opening a conversation marks it read too** (ADR-0032), through the same
`MarkConversationRead`, once when the thread is opened. A message arriving into a
thread that is **already** open stays unread and notifies: ADR-0032 records that as
a deliberate non-goal rather than an oversight, and names what it would cost. Until
ADR-0032 the open path was the one read path nothing specified, which is why a
thread the user had read kept its badge while a thread they had replied to did not.
In read-only mode the provider refuses the write and the badge stays, deliberately:
read state lives in the provider and nowhere else (`04` §2), and a local marker that
disagrees with it is worse than a count FR-M13's banner already explains.

Sending a reply marks the conversation read and takes its notification down,
whatever the radio then says -- the platform leaves the field showing "sending"
until the notification is updated or cancelled, so a refused send cannot be left
sitting there. A reply that fails is a failed row in the thread with Retry on it,
like one refused from any other screen.

## 4. Key flows

### 4.1 Incoming SMS

```mermaid
sequenceDiagram
  participant OS as Android (telephony)
  participant R as SmsDeliverReceiver
  participant P as ProcessIncomingSms
  participant T as TelephonySmsDataSource
  participant C as Classifier
  participant L as LabelRepository
  participant N as Notifier
  participant UI as Open screens (Flow)
  OS->>R: SMS_DELIVER (pdus, format, subscription)
  R->>R: goAsync, getMessagesFromIntent, join parts
  R->>P: IncomingSms(address, body, sentAt, receivedAt, subId)
  P->>T: insert into Sms.Inbox (read=0, seen=0, sub_id)
  T-->>P: smsId, threadId
  P->>L: senderOverride(senderKey)?
  P->>C: classify(address, body, isContact, override)
  C-->>P: category, reason, otp
  P->>L: upsert label(smsId, category, reason, otp, version)
  P->>N: notify(threadId, category, otp)
  T-->>UI: ContentObserver fires, Flows re-query
  R->>R: pendingResult.finish()
```

Rules for this flow:

- **Write first, classify second.** The message must be in the provider before anything that can fail. If classification crashes, the message is still saved and `ScanInbox` will label it later.
- **Idempotency.** Android can redeliver after a crash. Before inserting, check for an existing row with the same `address`, `body` and `date_sent` within ±2 s in the last 5 minutes. If found, reuse it.
- **Budget.** `goAsync()` gives ~10 s. Insert + classify + label is < 50 ms with rules; ML (phase 2b) has a 200 ms timeout and falls back to the rules result.
- **Blocked sender.** Still written to the provider (so nothing is lost) and not
  notified. What is stored is the *sender*, not a label on the message:
  `sender_profile.blocked` keyed on `SenderParser`'s brand-or-digits key
  (`04-data-storage.md` §3), which is why blocking `AX-HDFCBK-T` also silences
  `VM-HDFCBK-T` (FR-M12). The block is consulted in `ClassifyAndNotify`, after
  the write and before anything is classified or shown, so the SMS and the MMS
  paths honour it in one place. `seen` is still set: an unseen row is what some
  Android versions post their own notification for. Until 2.1 the set lives in
  memory only (step 1.6d), so a restart forgets it.
- **A blocked sender's group message is announced** (step 2.20, ADR-0048). A
  block is about that person writing to the user; a group is a conversation
  other people are in, and silencing it would silence them. `IncomingMms.isGroup`
  -- more than one recipient, the rule the provider threads by -- is what the
  receive path asks, and it is the same answer the Blocked folder has always
  given such a thread (`Conversation.blockedBy`).
- **Accepted limit: a block does not save the user's data.** A blocked sender's
  picture message is fetched before it is judged, so "no mobile data spent on a
  blocked sender" is **not** met for MMS and will not be. It cannot be: whether a
  message is a group one is known from its recipients, those arrive with the
  download, and the push that announces it carries none -- so the one moment the
  fetch could be refused is the one moment the phone cannot tell a group message
  from a one-to-one one. Refusing it would mean a blocked person's group messages
  never arrived at all. The limit sits beside the one ADR-0043 left: a waiting
  MMS does not notify, and one whose download fails is never announced.

#### An incoming MMS is the same four steps and a different arrival

`ProcessIncomingMms` (step 1.5c-ii) ends in the same order -- store, classify,
notify, mark seen, and `ClassifyAndNotify` is literally the same code for the
last four. Three things differ, and all three are the provider's doing:

- **What is stored is three writes, not one.** The message row, then its parts
  and its addresses under the id that row came back with (docs/04 §2). A part
  that is not text needs a second write of its own, through the uri the part
  insert returned, because its bytes live in the provider's storage and not in a
  column.
- **The thread has to be asked for.** An MMS row carries no `address`, so the
  provider cannot thread it the way it threads an SMS.
  `Telephony.Threads.getOrCreateThreadId` is given the sender plus -- only for a
  group -- everyone the message names, which is AOSP's own rule.
- **A redelivery is recognised exactly.** The carrier numbered the message
  (`Message-ID`), so the check is one equality rather than the ±2 s window above.
  A message with no identifier is stored: showing a photo twice is a smaller
  mistake than merging two different ones.

#### What fetches it: a push, another process, and a broadcast back

```mermaid
sequenceDiagram
  participant OS as Android (telephony)
  participant W as MmsWapPushReceiver
  participant MS as MmsService (another process)
  participant PP as MmsPduProvider
  participant D as MmsDownloadedReceiver
  participant PN as StoreMmsNotification
  participant P as ProcessIncomingMms
  OS->>W: WAP_PUSH_DELIVER (data = notification PDU, subscription)
  W->>W: MmsNotificationParser.parse; is it ours to fetch?
  W->>PN: IncomingMmsNotification(from, subject, ct_l, tr_id, exp, size)
  PN->>PN: insert the M-Notification.ind row (m_type=130, read=0)
  PN->>PN: un-archive the thread (new row, sender not blocked)
  PN-->>W: the waiting message's id
  W->>PP: mint a token, build content://<pkg>.mmspdu/pdu/<token>
  W->>MS: downloadMultimediaMessage(url, uri, result PendingIntent(sub, token, waiting id))
  MS->>MS: HTTP GET over the carrier's MMSC
  MS->>PP: write the M-Retrieve.conf PDU
  MS->>D: the PendingIntent, resultCode + MMS_HTTP_STATUS
  D->>PP: read the PDU; delete it when done
  D->>P: IncomingMms(from, text, parts, messageId, subId, ...) + the waiting id
  P->>P: store, classify, notify, mark seen (above); delete the waiting row
```

Rules for this half (step 1.5c-iii):

- **The app never makes the request.** The url out of the notification goes
  straight to `SmsManager`, which hands it to the platform's MmsService; the
  bytes come back through a provider. That is the whole reason v1 ships with no
  `INTERNET` permission (NFR-1, and TC-ROLE-04 fails the build if one appears).
- **The destination is a uri, not a file.** The writer is in another process, so
  the PDU lands in `MmsPduProvider` -- unexported, one token per download,
  `grantUriPermissions` so the service can reach that one uri and nothing else.
- **The result carries no extras of ours.** A `PendingIntent` given to the
  platform comes back with the platform's fill-ins, so the subscription and the
  token are in the intent's *data* uri, where they survive. It is mutable above
  API 31 for the same reason 1.4c's send receiver is (ADR-0008):
  `EXTRA_MMS_HTTP_STATUS` is a fill-in.
- **The PDU is deleted either way.** It is the whole of somebody's message --
  body, photo and sender -- sitting in a cache directory, so the `finally` that
  removes it runs after a store that failed as surely as after one that worked.
- **Only machine traffic is left unfetched.** The spec's "auto" message class is
  how a carrier pushes its own content to a phone, and such a push is dropped
  before anything is stored (`MmsNotification.isAutomatic`). Everything a person
  sent is fetched at once: v1 has no "download MMS automatically" setting to
  defer it with -- step 1.8 built the Settings screen and put one preference in
  it, the theme (FR-U1), and this is not one of them -- so what actually stops a
  download is a failure, and that is what the next block gives somewhere to
  live.

Rules for the row that outlives a failure (step 1.5d-i):

- **A new waiting row brings an archived thread back** (FR-M15), without a
  notification: that is still posted when the message arrives. The fetch may
  never succeed, and the row would otherwise sit unseen in Archived. A blocked
  sender's push does not un-archive, nor does a redelivered one; both the block
  lookup and the write fail open (ADR-0015, ADR-0022).
- **The row goes in before the download is asked for**, which is what AOSP does
  and the reason it does it: a message nobody can see is a message the user
  cannot ask for again. From the push arriving, the sender, the subject, the size
  and the expiry are known, and that is enough for a thread, a bold inbox row and
  a button (docs/04 §2 for the columns).
- **A failure is written on that row, not logged and forgotten.** `retr_st` gets
  the spec's transient-failure value, which is what makes "mobile data was off"
  a thing the user can retry (TC-MMS-03) instead of a line in logcat.
- **A download that works replaces the row**, as a new insert and a delete: the
  retrieve-conf has different columns, parts and addresses, so an update would be
  an insert with extra steps. The delete is the last thing, so a crash leaves the
  waiting row rather than nothing.
- **A redelivered push is not a second waiting message.** The de-duplication key
  is the carrier's `tr_id`, the same way a downloaded message's is its
  `Message-ID`.
- **The waiting row lends its sender to the download.** `From` is optional in a
  retrieve-conf and a carrier may leave it for the network to fill in; the
  notification almost always has it, and it is already stored in the addr table.
  So a message that would have been dropped for naming nobody (step 1.5c-iii)
  gets threaded on the address its own push arrived with.

**Accepted limit: a failed download is never announced (FR-M5).** For any thread, a failed
fetch posts no notification and nothing retries it. All the user gets is a bold
thread with "Download failed", which they have to happen to see; if they do not
ask again before the carrier drops the message, they never receive it. Read from
the code and docs/06 1.5d-i, not observed on a device. The owner decided on 2026-12-28 that a waiting
message does not notify: one alert per message, when it lands. So this is deliberate. Whether to
add a retry is still open.

#### What the user does about it: one button, and a second caller

```mermaid
sequenceDiagram
  participant UI as Conversation screen
  participant VM as ConversationViewModel
  participant U as DownloadWaitingMms
  participant T as TelephonyMmsDataSource
  participant F as PlatformMmsFetcher
  participant MS as MmsService (another process)
  UI->>VM: onDownload(messageId)
  VM->>U: invoke(messageId)
  U->>T: waitingMms(id) -- ct_l, sub_id, exp, guarded on m_type=130
  T-->>U: the request, or null
  U->>U: past exp? stop
  U->>T: clear retr_st (putNull)
  U->>F: fetch(request)
  F->>MS: downloadMultimediaMessage(...) -- the same call the push makes
  Note over UI: the cleared column arrives back through the thread's Flow
```

Rules for the tap (step 1.5d-ii):

- **There is no "downloading" state, because the platform does not report one.**
  `downloadMultimediaMessage` reports the *outcome* of a fetch and never its
  progress, so a spinner would be this app inventing a fact. What the tap changes
  instead is the stored failure: clearing `retr_st` turns "Download failed" back
  into "Not downloaded", through the same provider Flow as every other change on
  the screen. That survives rotation and process death, which a bit of state in a
  ViewModel would not.
- **The row is re-read, not carried.** The screen drew its bubble from a read
  that has already happened; between that and the tap the message may have
  arrived, the row may be gone, or the carrier's expiry may have passed. So the
  tap carries an id and `DownloadWaitingMms` asks the provider -- the same shape
  as `RetrySend` (§4.2), and for the same reason. It also keeps the MMSC url out
  of the model the screen holds: it is of no use above the data layer.
- **The failure is cleared before the platform is asked.** If the clearing works
  and the asking does not, the user is offered the button again, which is right.
  The other order leaves a bubble saying the last attempt failed while a new one
  is already running, and a second tap fetches the same message twice.
- **The expiry is checked twice, and they are different checks.** The screen
  hides the button from a message it can see has expired; the use case refuses one
  that expired while the screen was open. Past `exp` the fetch comes back as an
  error that would be written on the row as a fresh failure, so the honest thing
  is not to spend the user's mobile data on it.
- **One assembly, two callers.** The push and the button both reach the platform
  through `PlatformMmsFetcher`, because the token the PDU is written under and the
  token the result names have to be the same one -- and a second copy of that
  assembly is how they stop being.

### 4.2 Sending SMS

```mermaid
sequenceDiagram
  participant UI as ConversationScreen
  participant S as SendMessage
  participant T as TelephonySmsDataSource
  participant X as SmsSender
  participant SR as SmsStatusReceiver
  UI->>S: send(address, text, subId)
  S->>T: insert into Sms.Outbox (type=OUTBOX)
  T-->>S: stored row (smsId, threadId)
  S->>X: send(stored row)
  X->>X: divideMessage, then sentPI/deliveredPI per part
  X-->>SR: SENT result per part
  SR->>T: type=SENT (guarded), or type=FAILED + error_code
  X-->>SR: DELIVERED (if report requested)
  SR->>T: status COMPLETE or FAILED, from the report's TP-Status
  T-->>UI: ContentObserver, bubble shows sent/delivered/failed
```

Results never collide because **the message id, the part and which half of the
answer it is are in the intent's data URI** --
`smsorganizer://send-status/{sent|delivered}/{messageId}/{partIndex}` -- and the
request code is derived from that same string. Extras would not do: a
`PendingIntent` decides whether two intents are the same thing without looking at
them (`Intent.filterEquals` compares action, data, type, package, component and
categories), so two parts differing only in an extra would be one
`PendingIntent` and part 1's result would be written as part 0's.

Every status `PendingIntent` is explicit, with the component set to
`SmsStatusReceiver`, which is declared `android:exported="false"`. The **sent**
one is `FLAG_IMMUTABLE`. The **delivered** one is mutable, which ADR-0008
explains and which 1.4c corrected here: a delivery result is a raw status-report
PDU the platform attaches through the fill-in intent, and a fill-in on an
immutable `PendingIntent` is ignored -- so an immutable one would report every
delivery, including the ones that failed, as a success.

**A status report is one guarded `UPDATE`, not an aggregation.** "All parts OK
then `type=SENT`" above is the outcome, not the mechanism: the parts report in
any order and a process can die between two of them, so nothing counts them. A
failure is written unconditionally, and a success is written
`WHERE _id = ? AND type != 5`, so it can never overwrite a row that has already
failed; `SendOutcome.Delivered` carries the same guard on `status`. That is also
why `SendOutcome.Sending` exists: `RetrySend` puts the row back to `OUTBOX` with
no error *before* it asks the radio again, or the guard would throw away the
result of the retry it is guarding.

**Where `subId` comes from** (step 1.4d). `ConversationViewModel` reads
`SimRepository` once when the thread opens. With fewer than two SIMs there is no
choice to offer and it sends `Message.UNKNOWN_SUBSCRIPTION`, which lets the
platform use its own default -- the same answer a phone that refused
`READ_PHONE_STATE` gets. With two or more, the picker starts on the SIM this
thread's newest message used (`sub_id` on that row, FR-M4) and the user's own
choice overrides it for as long as the screen is open. Remembering a choice
across visits needs somewhere to persist it and is step 1.8.

The new-message screen (1.4e) has no thread to read a default from, so it starts
on the first SIM in slot order. `HeadlessSmsSendService` has no picker at all
and sends `Message.UNKNOWN_SUBSCRIPTION`: the call screen's intent names no
subscription, and choosing one for the user would bill them for a SIM they did
not pick. The notification's Reply (1.4f) has no picker either, but it does know
which SIM the message it is answering came in on -- it is on that row -- so it
replies from the number the sender wrote to.

**Four ways in, one path down** (1.4e, 1.4f). `ConversationViewModel`,
`ComposeViewModel`, `HeadlessSmsSendService` and `ReplyToConversation` all call
the same `SendMessage`, so a quick reply from the lock screen is in the thread, in
the outbox and reported on by the same status receiver as a message typed into the
composer. The two intent-driven ways in -- a `SENDTO`/`SEND` from another app and
the call screen's `RESPOND_VIA_MESSAGE` -- are read by one parser,
`ComposeRequestFromIntent`, because they differ only in who sends them. The
notification's Reply needs no parser: the address and the subscription are extras
this app put on its own `PendingIntent`, and only the text comes from outside.

**Dividing and the `PendingIntent`s belong to `SmsSender`, not to `SendMessage`**
(corrected in 1.4b; this diagram had them the other way round). `SendMessage`
lives in `core:domain`, a pure JVM module that can see neither
`SmsManager.divideMessage` nor `PendingIntent` (docs/03 §1) -- and dividing is
per subscription, because the alphabet the SIM will encode in decides whether a
part holds 160 characters or 70. So the use case hands over the stored row and
the sender does both.

### 4.3 First launch / onboarding

```mermaid
flowchart LR
  A[App opened] --> B{Default SMS app?}
  B -- no --> C[Explain why] --> D[RoleManager.createRequestRoleIntent ROLE_SMS]
  D -- denied --> E[Read-only mode + banner]
  D -- granted --> F[Request POST_NOTIFICATIONS, READ_CONTACTS, READ_PHONE_STATE]
  B -- yes --> F
  F --> G[Enqueue InboxScanWorker]
  G --> H[Inbox shows progress bar; tabs fill as batches finish]
```

The order matters: Play policy says SMS permissions may only be requested **after** the app is the default handler. With the role granted, Android grants the SMS permissions automatically.

**What that order does not do: it does not delay the process.** This flow is what the *screens* do. `SmsOrganizerApp.onCreate` runs first, on every launch and on a fresh install before any screen exists, and it already schedules the first scan, builds the use cases, re-arms scheduled messages and queues the clean-up (ADR-0016). **Nothing built on that path may need a runtime permission the user has not yet been asked for.** `READ_CONTACTS` and `READ_PHONE_STATE` are asked for from `MainActivity`'s composition, after launch and after the role, so at process start they are **not held**, and anything that touches their providers must degrade there rather than throw: a `SecurityException` on the start-up path is a launch crash with no UI. This was not true of the contacts repository until the follow-up to step 2.8 (it registered its observer in `init`), which is why a fresh install died before it could ask.

### 4.4 User moves a conversation ("wrong category")

1. User taps *Move to → Promotional* on a conversation from `HDFCBK`.
2. `MoveConversation` writes `sender_profile(senderKey="HDFCBK", overrideCategory=PROMOTIONAL)`.
3. It re-labels all existing messages of that sender with `reason=USER_OVERRIDE` in one transaction.
4. Future messages from any operator prefix (`AX-HDFCBK-*`, `VM-HDFCBK-*`) use the override.
5. It also sets the cached category (`conversation_meta.category`) of the threads that sender is alone in (ADR-0017), in the same transaction.
6. Undo snackbar puts all three back from a snapshot taken in that transaction: the override (or its absence), the labels exactly, and each cached category with its date.

**The move is the sender's, not the thread's**, so it is retrospective: moving one conversation re-labels every message that sender has ever sent, in all of its threads, and the next one from it lands in the new tab (TC-MOVE-02). A user who moves one thread of a shared short-code family moves the family. Undo is offered for 10 seconds.

**Why this category?** (step 2.2d) is the read-only half: the conversation's overflow asks `ExplainCategory` for what the classifier recorded for the **newest** message (`LabelRepository.classificationOf`), and the dialog names that one signal. A group answers "always Personal" without reading; a message with no label answers "not sorted yet"; a store that cannot be read shows nothing rather than either.

### 4.5 Losing the default role

Read-only mode is driven by two things, both in `PlatformDefaultSmsAppRepository`:

1. `observeIsDefaultSmsApp()` registers a receiver for `ACTION_DEFAULT_SMS_PACKAGE_CHANGED` for as long as a screen collects it, and emits the current answer immediately. This is what flips the UI while it is on screen.
2. A re-read on every `onResume`, because the user can change the default SMS app in Settings while this app is in the background, and because returning from the role dialog is itself a resume. **It is in `MainActivity`, in both states.** It used to live only in `OnboardingRoute`, which is composed only while the app is *not* default, so the one state where losing the role matters had no re-read. A process that survives losing the role (the platform usually kills it because the role's permissions are revoked, but that is its behaviour and not this design) falls back to read-only on the next resume (TC-ROLE-07).

The manifest-declared `DefaultSmsChangedReceiver` is deliberately **not** in that
path. Android 8+ restricts manifest receivers for implicit broadcasts, so relying
on it for correctness would be a bet; it logs the change for when no screen is
open, and later steps use it to react to losing the role (1.3 cancelling
notifications, 2.2 stopping a running scan).

With `isDefault=false` the UI disables send/delete and shows a banner with a
"Make default" button. No SMS permission is used while not default (Play rule) —
and in fact none is available, because Android revokes them with the role.

## 5. Threading and lifecycle

| Work | Where it runs |
|---|---|
| Compose UI | Main thread |
| Provider queries, DB, classification | `Dispatchers.IO` (injected `CoroutineDispatcher`, so tests can swap it) |
| Receiver work | `goAsync()` + an application-scoped `CoroutineScope` with `SupervisorJob` |
| Long scans | WorkManager `CoroutineWorker`, **not** expedited (ADR-0018), batches of 500, checkpoint after each batch, checkpoint per table (`scan_state.last_sms_id` / `last_mms_id`) |

## 6. Security and privacy boundaries

- No `INTERNET` permission in v1. When phase 4 adds the rule-pack download, it downloads only, verifies an Ed25519 signature, and never uploads.
- **Receiving an MMS does involve an HTTP request, and this app does not make
  it.** `SmsManager.downloadMultimediaMessage` has the platform's MmsService
  fetch the message over the carrier's MMSC and write the PDU into
  `MmsPduProvider` (§4.1, step 1.5c-iii). The request, the carrier's APN
  configuration and the acknowledgement are all the platform's; this app's part
  is a url it got from the push and a uri to put the answer in. There is no HTTP
  client in the app and no library that holds one -- which is what keeps the
  permission out of the manifest and TC-ROLE-04 passing.
- The downloaded PDU is a whole message in the clear in the app's cache, for as
  long as it takes to parse it: one file per download, in an unexported
  provider, deleted in a `finally` (docs/04 §1).
- Database passphrase: 32 random bytes, encrypted with an AES-GCM key held in Android Keystore (`setUserAuthenticationRequired(false)` so receivers can work while locked), ciphertext stored in app-private files.
- Exported components are only the four the role needs, each protected by the system-only permission listed above.
- Logs never include message bodies or full numbers in release builds (see `08-debugging.md`).

## 7. What makes this design change-friendly

- The classifier is a pure function with a version number. Changing rules bumps `CLASSIFIER_VERSION`, and `ScanInbox` re-labels only messages with an older version.
- ML is behind `MlClassifierPort`, so the model can be swapped or removed without touching callers.
- Telephony column names live in one class, so OEM quirks are fixed in one place.
- Cards and reminders (phase 4) are new tables and new use cases fed by the same `ProcessIncomingSms` pipeline; nothing existing has to change shape.
