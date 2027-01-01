# 03. Code structure and how modules link

Status: v1.1 (2026-12-03). Updated in phase 0.1 with what was actually created.

## 1. Gradle modules

We use a small multi-module build. The reason is not scale; it is to make the important rules *impossible to break*: the classifier cannot import Android, and features cannot reach into each other.

```
sms_organizer/
├── app/                        Android application: MainActivity, navigation, AppContainer (DI), manifest
├── core/
│   ├── model/                  JVM  - data classes & enums shared everywhere (Message, Category, ...)
│   ├── classifier/             JVM  - SenderParser, OtpExtractor, rules Classifier, MlClassifierPort
│   ├── domain/                 JVM  - use cases + repository interfaces
│   ├── database/               Android - Room entities, DAOs, AppDatabase, KeyManager (SQLCipher)
│   ├── telephony/              Android - receivers, service, Telephony/MMS data sources, SmsSender, PlatformSimRepository
│   ├── data/                   Android - repository implementations (MessageRepository, LabelRepository, ...)
│   ├── notifications/          Android - channels, Notifier, NotificationActionReceiver
│   ├── datastore/              (step 1.8) Android - Preferences DataStore: theme now, auto-clean later
│   ├── designsystem/           Android - Compose theme, colours, typography, shared components (MessageComposer, ContactAvatar)
│   └── testing/                JVM/Android - fakes, test fixtures, golden SMS corpus loader
├── feature/
│   ├── inbox/                  Inbox screen + InboxViewModel
│   ├── conversation/           Conversation screen + ViewModel
│   ├── compose/                New message screen + ComposeViewModel (contact picker: step 1.6)
│   ├── search/                 (step 1.6a) Search screen + SearchViewModel
│   ├── onboarding/             Default-app request, permissions, first scan progress
│   └── settings/               Settings, blocked senders, auto-clean
├── benchmark/                  (step 1.2d) com.android.test - Macrobenchmark: drives the app from outside its process
├── ml/                         (phase 2.4) LiteRT/MediaPipe implementation of MlClassifierPort
├── tools/
│   ├── corpus/                 (phase 0.3) Scripts to anonymise and label SMS exports (never committed with real data)
│   └── check-module-boundaries.py  Enforces the table below in CI
├── docs/                       This design
├── config/detekt/detekt.yml    detekt rules (only the deviations from its defaults)
├── gradle/libs.versions.toml   Version catalog: every dependency version in one place
└── build-logic/                Convention plugins, as an included build
    └── src/main/kotlin/
        ├── AndroidConventions.kt                  compileSdk/minSdk/lint/Java level, shared
        ├── AndroidApplicationConventionPlugin.kt  smsorganizer.android.application
        ├── AndroidLibraryConventionPlugin.kt      smsorganizer.android.library
        ├── AndroidComposeConventionPlugin.kt      smsorganizer.android.compose
        ├── AndroidFeatureConventionPlugin.kt      smsorganizer.android.feature
        └── JvmLibraryConventionPlugin.kt          smsorganizer.jvm.library
```

Created in phase 0.1: every module above except `core:datastore`, `ml/` (phase
2.4) and `tools/corpus/` (phase 0.3, Python, not a Gradle module).
**`core:datastore` was created in step 1.8** and got its rule in
`tools/check-module-boundaries.py` in the same PR -- not before, because a rule
for a module that does not exist fails the check, which is why the check now
reports 18 modules and not 17. `core:testing` is a
JVM module for now because the only fakes it holds are for JVM interfaces; the
Android-side fakes get their own module when phase 1 needs them.

### Why these boundaries

| Module | May depend on | Must NOT depend on |
|---|---|---|
| `core:model` | nothing | anything |
| `core:classifier` | `model` | Android, `data`, `database` |
| `core:domain` | `model`, `classifier` | Android framework, Room |
| `core:database` | `model` | `telephony`, features |
| `core:telephony` | `model`, `domain` | features, `database` |
| `core:data` | `domain`, `database`, `telephony` | features |
| `core:designsystem` | `model` | `domain`, `data`, `database`, `telephony`, features |
| `core:datastore` | `model`, `domain` | `data`, `database`, `telephony`, features |
| `feature:*` | `domain`, `model`, `designsystem` | other features, `data`, `database`, `telephony`, `datastore` |
| `app` | everything | (it is the composition root) |

`core:testing` may depend on `model`, `domain` and `classifier`; `core:notifications` on `model` and `domain` (it implements the `Notifier` interface).

`feature:search` was created in step 1.6a. It is an ordinary feature module and
needed no new rule: the row for `feature:*` above already says what it may see.
Searching is a screen of its own rather than a mode of the inbox because the two
show different things -- a thread's last message against one matching message --
and a list that is sometimes one and sometimes the other is a list whose state
the user has to work out.

`feature:settings` got its first screen in step 1.6d, and it is not the settings
screen: the **Blocked folder** (FR-M12), which §1's table has assigned to this
module since phase 0.1. It needed no new rule either -- it draws
`BlockedConversation`s from `core:domain` and nothing else -- and it is reached
from the inbox's overflow through the `Blocked` route the nav graph had been
holding open. Settings itself arrived in **step 1.8**, and it needed no preferences library
in this module either: it reads `SettingsRepository` from `core:domain` like any
other repository.

**Two rows of §1's table changed in step 1.8, when `core:datastore` stopped
being a plan** (ADR-0013):

- `core:datastore` may see **`core:domain`** as well as `core:model`. It
  implements `SettingsRepository`, so it has to see the interface -- the row
  `core:telephony` and `core:notifications` have had since phase 0.1 for exactly
  the same reason. Nothing else about the module is public: its whole API is
  `preferencesSettingsRepository(context): SettingsRepository`, and the
  `DataStore<Preferences>` type never leaves it.
- `feature:*` may **not** see `core:datastore` any more. The old row let a
  feature reach the store directly, which would mean a ViewModel holding a
  `Context`-built DataStore and a fake of it that no module could share. A
  feature sees the interface in `core:domain`, the composition root supplies the
  implementation, and `FakeSettingsRepository` lives in `core:testing` with every
  other fake.

**`MessageChannelId` is in `core:model`, and so are the channels' names as far as
the rest of the app is concerned** (step 2.10, FR-S12). `MessageChannel` carries
Android's half -- an importance, a string resource -- and so has to stay in
`core:notifications`, which only `:app` may see. But by 2.10 three modules name
the same five channels: `core:notifications` posts to them, `core:datastore`
stores which the user switched off, and `feature:settings` draws a row for each.
So the identity, and the string Android knows each channel by, are written once
in `core:model` and `MessageChannel` keys off it. The same move `ThemePreference`
made in 1.8 and for the same reason.

The one thing this costs is the row **labels**: `feature:settings` cannot read
`core:notifications`' string resources, so it carries its own copies, which must
stay word-for-word the channel names or a user who turns "Promotional" off here
will not find that word in Android's settings. `:app` is the only module that
can see both, and `NotificationChannelContractTest` there fails if they ever
drift (TC-NOTIF-10). A comment asking two lists to be kept in step would not
have.

**`send_failed` is reachable even though the app offers no switch for it.** The
Settings section has a row for it with its reason and a link out to Android's
own notification settings, where it can be silenced like any other channel. The
row exists so the screen is honest: a user who counts four switches for five
kinds of notification would otherwise read the gap as an oversight, and the
place to tell them is the screen, not this file -- they never open this file.
What this file records is why the row is built the way it is.

**`ScopeHeader` moved into `core:designsystem` in step 2.37**, with the two strings it draws.
Both the conversation's overflow menu and the inbox's selection menu label their groups with it,
and both had written it out themselves — the same composable character for character, over
verbatim copies of the same two strings. The header exists so that nobody blocks a sender
thinking they archived a thread (docs/02 §4.4), which is a promise about *wording*, and a promise
about wording kept in two places is one that drifts. It takes a resolved `String` rather than a
`@StringRes Int`, because the inbox's copy has to be a plural over the number of selected
conversations while the conversation's is always one.

`isDarkTheme(ThemePreference)` was added to `core:designsystem` in step 1.8, for
the reason `formatConversationTimestamp` is there: it is the mapping from a
value in `core:model` to something this module draws with, and it is the one
place a mistake would make dark mean light. It is a `@Composable` because
"follow the system" has to keep following (TC-THEME-03). The module still may
not see `core:domain`, so it never learns that a *preference* is a thing that is
stored anywhere -- `SmsOrganizerTheme` still takes a `Boolean`, and who resolves
it is `:app`'s `SmsOrganizerAppTheme`.

`core:designsystem` gained its `core:model` rule in step 1.4e, when the message
composer moved there: two features draw one now, and a feature may not import
another feature, so the component is shared. It takes a `Sim` rather than a
shape of its own that each screen would map to -- `core:model` is data classes
with no dependencies, so nothing travels with it. The design system still may
not see `core:domain`: a component that could reach a repository would be a
screen.

`copyToClipboard` was added to `core:designsystem` in step 1.7a, for the reason
`simLabel` is there: two screens copy a message's words -- the bubble's own Copy
and, in 2.3, the OTP chip's button (TC-OTPUI-01) -- and a feature may not import
another feature. It takes a `Context`, a `String` and a `Boolean`, so it brings
nothing with it and the module still sees only `core:model`. **It does not
decide what is sensitive**: that is `holdsOneTimeCode` in `core:domain`, next to
the extractor that defines what an OTP is, and the design system may not see
either.

`openInContactsApp` joined it there in step 1.7c, for the same reason and with
the same shape: two screens hand the user to the contacts app -- an inbox row's
long-press menu and the thread's sender overflow -- a feature may not import
another feature, and an intent built in one copy of the code and corrected in
the other is exactly the drift this module prevents. It takes a `Context` and a
`ContactTarget`, which is `core:model`, so the module still sees nothing it did
not already. **It decides nothing**: whether a sender is a number at all, and
whether anybody is saved under it, is `contactTargetFor` in `core:domain`,
because the answer needs `SenderParser` and the contacts provider and this
module may see neither.

`holdsOneTimeCode` is a plain function in `core:domain` rather than a use case,
for the reason the paragraph above gives for `formatConversationTimestamp`: it
reads nothing, has no collaborator to swap and nothing to construct. It is in
that module because it is the one a feature may see which may in turn see
`core:classifier` -- which is an `implementation` dependency there, so
`OtpExtractor` does not escape and only the verdict crosses.

`formatConversationTimestamp` moved into `core:designsystem` in step 1.6a, out
of `feature:inbox` where 1.2b wrote it. The inbox and the search results are two
lists of the same thing, and a message shown as "Mon" in one and "7 Dec" in the
other is the same kind of mistake as a thread called two different names. It is
a plain function over `Long`, so it brings nothing with it.

**Any module's *test* code may depend on `core:testing`.** That is what the
module is for, and it is why `tools/check-module-boundaries.py` reads the
configuration a dependency is declared on: `testImplementation(projects.core.testing)`
is allowed anywhere, `implementation(projects.core.testing)` is a violation
anywhere. The fakes for `MessageRepository` and `ContactRepository` live there
from step 1.2b, because `core:domain` and `feature:inbox` both test against them.

Enforcement is in two parts:

1. **Gradle itself.** `core:model`, `core:classifier`, `core:domain` and `core:testing` are plain JVM modules, so an `import android.*` in them does not compile. This needs no checking.
2. **`tools/check-module-boundaries.py`,** run by the `lint` job in CI. It reads each module's `build.gradle.kts` and fails if a module names a project it may not depend on (both `projects.core.model` and `project(":core:model")` forms), or if a module exists with no rule. It deliberately does not see dependencies added by a convention plugin, because those are the allowed ones by construction; its job is to catch a forbidden dependency added by hand.

## 2. Package layout inside a module

Example `feature/inbox`:

```
app.smsorganizer.feature.inbox
├── InboxScreen.kt          @Composable, stateless; takes InboxUiState + callbacks
├── InboxRoute.kt           Wires ViewModel to the screen (collectAsStateWithLifecycle)
├── InboxViewModel.kt       Holds StateFlow<InboxUiState>, calls use cases
├── InboxUiState.kt         Immutable UI state + UiEvent sealed interface
└── components/             ConversationRow, CategoryTabs, OtpChip ...
```

Base package: `app.smsorganizer`. Module packages: `app.smsorganizer.core.classifier`, `app.smsorganizer.feature.inbox`, etc.

## 3. How the pieces link (interfaces and wiring)

### 3.1 Repository interfaces live in `core:domain`

```kotlin
// core/domain
interface MessageRepository {
    fun observeConversations(): Flow<List<Conversation>>
    fun observeMessages(threadId: Long): Flow<List<Message>>
    suspend fun insertIncoming(sms: IncomingSms): StoredMessage   // returns smsId, threadId
    suspend fun insertOutgoing(sms: OutgoingSms): Message
    suspend fun recordSendOutcome(messageId: Long, outcome: SendOutcome)
    suspend fun markThreadRead(threadId: Long)
    suspend fun deleteMessages(refs: List<MessageRef>)     // 1.7d, not ids
    suspend fun markMessagesRead(refs: List<MessageRef>)
    suspend fun markAllRead()
    suspend fun page(kind: MessageKind, afterId: Long, limit: Int): List<Message>   // for ScanInbox (2.2)
}

interface LabelRepository {                                        // 2.1: only what has a caller
    suspend fun save(label: MessageLabel)
    suspend fun senderOverride(sender: SenderBlockKey): Category?
    // Later, with the step that calls each: observeLabels, setSenderOverride,
    // unlabeledOrStale (2.2's scan). Keyed on SenderBlockKey, not a bare string
    // (docs/04 §3: a short code and a brand can share their digits).
}

interface Notifier {
    fun notifyIncoming(message: Message, displayName: String, classification: Classification)
    fun cancel(threadId: Long)                                     // notification id = threadId
}
interface SmsGateway { fun send(smsId: Long, address: String, body: String, subId: Int) }
interface SimRepository { suspend fun activeSims(): List<Sim> }   // 1.4d

interface SettingsRepository {                                     // 1.8
    val theme: Flow<ThemePreference>
    suspend fun setTheme(theme: ThemePreference)
}

interface Clock { fun now(): Instant }
```

`Notifier` differs from the sketch this section carried before 1.3b, in three
ways decided while writing it:

- **It takes `Message`, not `StoredMessage`.** `StoredMessage` exists to carry
  `isNew`, which answers "has this already been notified?" -- a question
  `ProcessIncomingSms` settles before it calls the notifier. Passing it on would
  hand the notification layer a flag it must not act on.
- **It takes the display name.** Resolving a number to a contact is a
  `ContactRepository` lookup, and `core:notifications` must not depend on the
  contacts provider to put a name in a title. The use case already holds the
  contact, so it passes the name it resolved.
- **`cancel(threadId)` arrived in 1.3c**, with the Mark read action that calls
  it. It is keyed on `threadId` because that is the notification id: one
  notification per conversation (§3.4).
- **`notifySendFailed(message, displayName)` and `cancelSendFailed(messageId)`
  arrived in 1.4c**, with the `send_failed` channel (§3.4) and the Retry action
  that calls the second one. They are keyed on the *message*, not the thread,
  because the thing that failed is one message and Retry has to name it -- and
  because a multipart message whose parts fail separately would otherwise stack
  up one notification per part. Keying on a message id alongside notifications
  keyed on a thread id needs more than a number: `_id` and `thread_id` are both
  SQLite rowids counted from 1, so `SystemNotifier` posts these under a
  `send_failed` tag and Android keys a notification on the (tag, id) pair.

The two sending methods differ from the sketch this section carried before 1.4a,
in three ways decided while writing them:

- **`insertOutgoing` takes an `OutgoingSms`, not three loose parameters.** The
  sketch's `(address, body, subId)` left no room for the one field that turned
  out to matter: `createdAt`. It becomes the row's `date`, which the inbox sorts
  on, and taking it from an argument rather than reading a clock inside the data
  layer is what `03-code-structure.md` §4 already requires of every other
  timestamp.
- **It returns `Message`, not `StoredMessage`.** `StoredMessage` exists to carry
  `isNew`, which answers "has Android redelivered this?" -- a question that
  cannot arise for a message this phone composed. Returning it would hand every
  caller a flag that is always true.
- **One `recordSendOutcome` in place of `markSent` and `markDelivered`.** The
  sketch's pair took a boolean each, and `markSent(id, ok = false, errorCode)`
  is three ways of saying one thing. A sealed `SendOutcome` -- `Sent`,
  `Failed(errorCode)`, `Delivered`, `NotDelivered` -- makes the illegal
  combinations unrepresentable, and keeps the knowledge that "did it leave" is
  the `type` column while "did it arrive" is `status` inside the data source,
  where every other column name already lives. It also leaves the interface room
  to grow: 1.6's `delete` and `ScanInbox`'s `page` would have pushed this
  class past detekt's function limit otherwise.

`SmsGateway` differs from the sketch above in two ways decided while writing
1.4b:

- **`send` takes the stored `Message`, not `(smsId, address, body, subId)`.**
  Those four values always come from one place -- the row `insertOutgoing` just
  returned -- and splitting them up invites the one mistake that matters here:
  an id from one message with the body of another, which writes a delivery
  report onto somebody else's bubble.
- **It is not a `suspend` function.** Handing a message to `SmsManager` is a
  binder call that returns at once; the result arrives later as a broadcast, not
  as a return value. `suspend` would suggest the caller can await the send, and
  nothing can.

`MessageRepository` gained one read in 1.4c: **`message(messageId): Message?`**.
A status report and a Retry tap both arrive carrying an id and nothing else --
they are broadcasts, often into a process started for them alone -- so there is
nowhere to pass a row in from. `null` is a real answer, not an error: the user
may have deleted the conversation while the radio was still trying.

`MmsFetcher` arrived in 1.5d-ii and is the MMS half of the same bargain
`SmsSender` makes: one method, **not suspending, returning nothing**. Asking the
platform to fetch an MMS is a binder call that returns at once and the outcome
comes back later as a broadcast, so a `suspend` signature would promise a caller
it could await the download. Its one implementation, `PlatformMmsFetcher`, lives
in `core:telephony` and is also what `MmsWapPushReceiver` calls -- two callers,
one assembly, because the token the PDU is written under and the token the result
names have to be the same one (docs/02 §4.1).

`MessageRepository` gained two more in 1.5d-ii: **`waitingMms(messageId)`**,
which returns what a second attempt needs or null, and
**`clearMmsDownloadFailure(messageId)`**. The read exists because the tap carries
an id and nothing else -- the same reason `message(messageId)` does -- and
because the MMSC url has no business above the data layer: a carrier url in UI
state is a carrier url in every screenshot of it. `MmsDownloadRequest` is the one
thing that crosses, and it is in `core:model` so that `core:telephony` can take
one without depending on `core:data`.

`MessageRepository` gained **`deleteConversation(threadId)`** in 1.6c, and it is
not the `delete(smsIds: List<Long>)` the sketch above names. Two reasons, and the
second is the real one:

- A conversation is not a list of SMS ids. It is rows in two tables whose ids
  both count from 1 (docs/04 §3), so a list of ids says nothing about which table
  to delete from -- the same fact that made `markSeen` take a `Message` rather
  than an id in 1.5c-ii, in a third place.
- The ids would have to be read first, which means reading every message of the
  thread -- bodies and all -- to delete it. `thread_id = ?` is one statement per
  table and reads nothing (ADR-0009).

Step 1.7d then settled the other half, and the sketch was wrong there too:
FR-M18's "delete these messages" is **`deleteMessages(refs: List<MessageRef>)`**,
not `delete(smsIds: List<Long>)`. The first bullet above is the whole reason --
a list of ids cannot say which of the two tables a row is in -- and it applies
to a hand-picked selection exactly as it does to a thread. The sketch has been
corrected rather than annotated, because a signature that cannot be implemented
is not a design to keep. `markMessagesRead` takes the same pair for the same
reason.

The two *do* live side by side as the sketch expected: `deleteConversation`
takes a thread and reads nothing, `deleteMessages` takes a selection the user
has already made. `markAllRead` is a third shape again and takes no argument at
all, because nothing in this app counts unread messages (`Conversation.isRead`
and `Message.isRead` are Booleans), so "everything" cannot be enumerated --
only matched, with `read = 0`.

`MessageRepository` gained **`search(query): List<Message>`** in 1.6a. It is the
only read in this interface that is not a `Flow`, and deliberately: the inbox and
a thread are windows onto something that changes while they are open, and a
search is a question asked once. Re-running a `LIKE` over the whole provider
every time an unrelated message arrives would reorder the list under the user's
finger to no purpose, and a message that lands afterwards is found by searching
again. A blank query never reaches it -- `Search` refuses one above -- because
`LIKE '%%'` is a scan of every message on the phone.

`MessageRef` and `SearchResult` arrived in `core:model` with it. A result has to
point back at one message, and `content://sms` and `content://mms` both count
`_id` from 1 (docs/04 §3): the id alone names two. `MessageRef` is that pair,
and it is also what the label table's `(kind, provider_id)` key will be in 2.1.

`SimRepository` arrived in 1.4d and is the one repository here that is not a
`Flow`. Everything else in this file reads something that changes while a screen
is open -- messages arrive, contacts are renamed, the role is taken away -- and a
SIM does not: changing one means opening the tray, which cycles the modem and
takes the user out of the app. So the conversation screen reads the list when it
opens, and the API-level split in how `SubscriptionManager`'s change listener is
registered is not carried for a case that cannot happen while the screen is
there. An empty list is a normal answer -- a single-SIM phone, a tablet, or a
refused `READ_PHONE_STATE` -- and never an error.

`Message` gained **`sentAt: Long?`** in 1.7a, beside the `timestamp` it already
had, and the pair is the same shape as `box` and `delivery`: two columns
answering two questions that look like one. `timestamp` is `date` -- when this
phone wrote the row -- and `sentAt` is `date_sent`, what the sender's network
claims. It is **nullable** and that is the whole point: the column is null, 0 or
absent far more often than it is a time, `Cursor.getLong` turns all three into 0,
and a non-null `Long` would put 1 January 1970 on a details screen and call it a
fact (FR-M20, TC-DET-01, docs/04 §2). `MessageRepository` gained nothing for it:
a column already being read by the thread query needs no new method.

`Message` gained **`delivery: DeliveryStatus`** in 1.4d, beside the `box` it
already had. The two answer different questions, which is why 1.4a's
`SendOutcome` already kept them apart: `box` is the provider's `type` and says
whether the message left this phone, `delivery` is its `status` and says whether
it reached the other one. The conversation screen draws a different word for
each, and collapsing them would put a Retry button under a message that is
sitting on the recipient's phone.

`SettingsRepository` arrived in 1.8 and is the smallest interface in this file:
one `Flow` and one write. Two things about it are decisions and not shape
(ADR-0013). It is **here** rather than in `core:datastore`, so that a ViewModel,
a use case and a fake can all name it without a `Context` -- the same split
`Notifier` and `SimRepository` have. And `theme` **never fails and never
completes**: a preferences file that cannot be read emits `FOLLOW_SYSTEM`,
because the collector is the theme wrapped around every screen in the app and a
throw there is a blank app over a colour. It grows one property per preference
as the plan reaches them (FR-S8 and FR-S11 in 2.3).

`Clock` is still unbuilt. `SendMessage` is the first use case that needs the
time, and it takes `now: () -> Long` -- the same bargain `ProcessIncomingSms`
makes with `classify`. One caller needing one timestamp does not pay for an
interface plus an implementation of it plus a fake of it; when a second caller
wants the `Instant` arithmetic the sketch implies, the interface arrives with
it.

Implementations live in `core:data` / `core:telephony` / `core:notifications`. Use cases only see interfaces, so every use case is unit-tested with fakes from `core:testing`.

### 3.2 Dependency injection

**Decision: manual DI with one `AppContainer`** (see ADR-0003). It is a plain Kotlin class created in `SmsOrganizerApp.onCreate()`:

```kotlin
class AppContainer(app: Application) {
    val dispatchers = AppDispatchers()
    private val openedDatabase by lazy { openEncryptedDatabase(app) }
    val messageRepository: MessageRepository by lazy { TelephonyMessageRepository(app.contentResolver, dispatchers.io) }
    val labelRepository: LabelRepository by lazy { RoomLabelRepository({ openedDatabase.database }, Dispatchers.IO) }
    val classifier by lazy { Classifier(mlPort = NoOpMlClassifier) }
    val processIncomingSms by lazy { ProcessIncomingSms(messageRepository, labelRepository, contactRepository, classifier, notifier) }
    // ...
}
```

The repository takes the database as a **function**, not a database, so that a failed open costs one call rather than the container's construction: `processIncomingSms` can still be built, and only what needs the database fails (`RoomLabelRepository`, `AppContainer`).

Receivers and workers reach it through `(context.applicationContext as SmsOrganizerApp).container`. ViewModels get it via a `viewModelFactory { initializer { ... } }`. If the graph grows past ~40 bindings we switch to Hilt; the interfaces make that a mechanical change.

### 3.3 Data flow into the UI

```
ContentObserver(content://mms-sms/) ──┐
                                      ├─ callbackFlow ─> MessageRepository.observeConversations()
Room DAO Flow (labels, overrides) ────┘                         │
                                                                ▼
                       ObserveInbox = combine(conversations, blocked, categories, overrides)
                                                                │
                                                     InboxViewModel.uiState (StateFlow, WhileSubscribed(5s))
                                                                │
                                                     InboxScreen (Compose, LazyColumn with keys)
```

Re-queries are debounced (150 ms) because a single incoming SMS can fire the observer several times. **The debounce is for change notifications and is not applied to the first read**: a cold open reads at once, with the observer already registered, so a change landing during that read is read again (step 2.8i; TC-PERF-05, TC-READ-10).

The 5 s in `WhileSubscribed(5s)` is a grace period: a configuration change detaches the screen's collector and attaches a new one moments later, and the window lets that happen without tearing the observer down and re-running the provider query. Past it, with no screen watching, the observer is released. `InboxUpstreamLifetimeTest` pins both sides: a value too short fails the rotation test, one that never releases fails the release test (docs/07 §3.11).

### 3.4 Navigation

Single activity, Navigation Compose with type-safe routes:

| Route | Args | Screen |
|---|---|---|
| `Inbox` | `tab: Category = PERSONAL` | Inbox |
| `Conversation` | `threadId: Long`, `openAtMessageId: Long?`, `openAtMessageKind: String?` | Conversation |
| `Compose` | `address: String?`, `body: String?` | New message (also used for `SENDTO` and shared text) |
| `Search` | `query: String?` | Search |
| `Settings` | — | Settings (step 1.8) |
| `Blocked` | — | Blocked folder (step 1.6d) |
| `Onboarding` | — | not a route: `MainActivity` shows it until the app holds the role |

`Conversation` grew its two `openAt` arguments in step 1.6a. They say which
message to open the thread at, and only a search result supplies them
(TC-SRCH-01); every other way in opens the thread at its newest message. Two
flat arguments rather than a nested `MessageRef`, because a route's arguments
are its own fields and nesting one would mean a `NavType` written by hand. The
kind travels as its *name* and not as `MessageKind`, which a route can carry
perfectly well: an enum argument has to be kept from R8 with
`@androidx.annotation.Keep` on the enum or the minified build obfuscates the
name its serializer writes -- and that annotation would put an Android UI
library's obfuscation rules on a data class in `core:model`, which depends on
nothing. Android lint says so itself (`MissingKeepAnnotation`), which is how the
first version of this was caught.

`Search` is reached from the magnifying glass in the inbox's top bar, which
supplies no query. The argument is in the route because §3.4 always said it
would be, and because the second way in -- a sender's name, tapped inside a
thread -- then needs no new plumbing.

`Compose` is reached four ways: the new-message button on the inbox, a
`SENDTO` from another app, a `SEND` of shared text, and -- since step 1.7b --
**Forward** on a message's own menu, which is the only one of the four that
supplies a `body` and deliberately leaves `address` null (ADR-0011). That last
one is built by a named function on the route, `Compose.forwarding(message)`,
rather than inline at its call site: TC-FWD-01's "with the body, no recipient"
*is* those two arguments, so naming them gives the claim a layer a test can call
directly. The `SENDTO` and the shared text arrive at
`MainActivity` as intents, are read by `ComposeRequestFromIntent` and are
handed to the graph the same way a notification tap is -- as state the
composition can see change, because `singleTop` means a second one arrives at
`onNewIntent`. Sending from it navigates to `Conversation(threadId)` with the
composer popped: only the provider can say which thread a number belongs to, so
where to go next is not known until the message has been written.

`Settings` is reached from an item in the inbox's overflow, below *Mark
everything read*. The route was registered in step 1.8 and the way in came one
step later, in 1.7d: `feature:inbox` was being rewritten there at the same time,
so the item was left to whichever step landed second rather than written into a
file two steps were editing (docs/06 §1.8). The route went into the graph
before the way in existed, because the destination existed and was tested:
holding it back is what left `Blocked` as a comment in `SmsOrganizerNavHost` for
four steps.

A notification tap opens `Conversation(threadId)`, through an **explicit intent**
at `MainActivity` carrying the thread id as an extra -- not a Navigation Compose
URI deep link, which would mean an exported `<intent-filter>` any app could fire
(ADR-0007). `MainActivity.conversationIntent` builds it and
`MainActivity.threadToOpen` reads it; `SystemNotifier` is handed the builder as a
constructor parameter, because `core:notifications` cannot name `MainActivity`.
The activity is `singleTop`, so a tap while the app is open reaches
`onNewIntent`.

## 4. Naming and code conventions

- Kotlin official style, enforced by **ktlint**; static analysis by **detekt** (config in repo).
- Line length and indentation live in **`.editorconfig`** (120 columns), which IDEs and ktlint both read.
  detekt's `MaxLineLength` must be kept equal to it: if ktlint's limit is the higher of the two it demands a
  one-line expression body that detekt then rejects as too long, and no formatting satisfies both.
- One public class per file; file name = class name.
- Use cases: verb phrase, one `operator fun invoke`. `SendMessage`, not `MessageSender`.
- UI state: `XxxUiState` data class; events: `sealed interface XxxEvent`.
- No `!!` outside tests; no `GlobalScope`; no `runBlocking` in production code.
- All time comes from the injected `Clock`; all dispatchers are injected.
- Strings in `strings.xml` (ready for Hindi later), never hard-coded in Composables.

## 5. Build configuration

- Version catalog `gradle/libs.versions.toml`; no versions in module build files.
- Convention plugins in `build-logic/` so every module gets the same compileSdk, Java target, lint and test setup.
- Build types: `debug` (applicationIdSuffix `.debug`, verbose logs) and `release` (R8 minify + shrink, no logs below WARN, signed with Naruto's keystore kept outside the repo). The debug menu and StrictMode are planned and unbuilt; `08-debugging.md` §6 lists them with the step each waits for.
- The debug build can be installed next to a release build because of the id suffix. Only one of them can be the default SMS app at a time.
