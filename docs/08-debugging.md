# 08. How to run, debug and test

Status: draft v1 (2026-12-02).

## 1. Setup

| Need | How |
|---|---|
| Android Studio | Latest stable (it bundles JDK 21; the build targets Java 17) |
| SDK | compileSdk / targetSdk 36, build-tools as required by AGP |
| Emulators | Pixel 6 API 36 (Google APIs) and Pixel 2 API 26 (oldest supported) |
| Phone | Developer options → USB debugging on |
| Windows, without Android Studio | §10 — the SDK packages, `local.properties`, the PowerShell traps |

```bash
./gradlew assembleDebug                 # build
./gradlew installDebug                  # install app.smsorganizer.debug on device/emulator
./gradlew testDebugUnitTest             # all JVM unit tests
./gradlew :core:classifier:test         # just the classifier
./gradlew connectedDebugAndroidTest     # instrumented tests on the connected device
./gradlew :core:classifier:accuracyTest -Pcorpus=$HOME/sms-corpus/labelled.csv
```

## 2. Making the app the default SMS app

Normal way: open the app → onboarding → "Set as default".

Fast way for debugging (emulator or phone):

```bash
adb shell cmd role add-role-holder android.app.role.SMS app.smsorganizer.debug
adb shell cmd role get-role-holders android.app.role.SMS
# give it back to Google Messages afterwards
adb shell cmd role add-role-holder android.app.role.SMS com.google.android.apps.messaging
```

If the app does **not** appear in the Default apps list, one of the four required components is missing or wrongly declared. Check:

```bash
adb shell dumpsys package app.smsorganizer.debug | grep -A3 -E "SMS_DELIVER|WAP_PUSH_DELIVER|RESPOND_VIA_MESSAGE|SENDTO"
```

## 3. Sending test messages

| What | Command |
|---|---|
| SMS from a phone number to the emulator | `adb emu sms send 9876543210 "Your OTP is 482913"` |
| Long message | `adb emu sms send 9876543210 "$(python3 -c 'print("a"*500)')"` |
| Alphanumeric sender (`AX-HDFCBK-T`) | In an **instrumented test** on an emulator (step 2.8g, ADR-0035): `SimulateIncomingSms.deliver(context, "AX-HDFCBK-T", body)` builds a real PDU and calls the real receiver (debug build only; there is no screen and nothing to open on a phone). The emulator console still only supports numeric senders. What a real carrier puts in a real DLT PDU still needs a genuine message on a real phone (docs/07 §7, row 1.3d-h) |
| Between two emulators | Emulator port is the phone number: send from emulator 5554 to `5556` |
| Real phone | Send from another phone; for DLT senders, wait for a real bank or brand SMS |

## 4. Inspecting data

Telephony provider (needs the app or shell to have read access; the shell has it on emulators):

```bash
adb shell content query --uri content://sms/inbox --projection _id:thread_id:address:date:read:sub_id --sort "date DESC" | head
adb shell content query --uri content://sms --where "type=5"            # failed sends
adb shell content query --uri content://mms-sms/conversations?simple=true | head
adb shell content query --uri content://mms --projection _id:thread_id:m_type:ct_l:m_size:exp:retr_st
#   m_type 130 = a message still at the carrier, 132 = one that was downloaded;
#   retr_st >= 192 (0xC0) = the fetch was tried and refused; date and exp are in SECONDS
```

App database (encrypted, so Android Studio's Database Inspector **cannot** open it):

- Debug build only: Settings → Developer → *Export decrypted DB* writes a plain copy to `/sdcard/Download/smsorganizer-debug.db` using `sqlcipher_export`. Pull with `adb pull` and open in any SQLite viewer.
- Never available in release builds; the menu is in a `debug` source set.

Settings DataStore: `adb shell run-as app.smsorganizer.debug ls files/datastore`.

## 5. Logs

- Logging goes through one `Log` wrapper (`core:model/Logger`) with tags `SmsOrg/<Component>`, e.g. `SmsOrg/Rx`, `SmsOrg/Tx`, `SmsOrg/Notify`, `SmsOrg/Classifier`, `SmsOrg/Scan`.
- **Release builds:** WARN and above only; message bodies and addresses are never logged, only ids and categories (`smsId=812 cat=TRANSACTIONAL reason=DLT_SUFFIX`).
- **Debug builds:** DEBUG level; bodies are logged truncated to 20 characters.

```bash
adb logcat -s 'SmsOrg/Rx' 'SmsOrg/Tx' 'SmsOrg/Classifier'
adb logcat | grep -E "SmsOrg|AndroidRuntime"           # with crashes
```

## 6. Debug tools for the debug build

**None of these exists yet.** The table is the design, not an inventory, and the
heading used to claim otherwise -- which sent §3 and docs/07 §3.7 to a screen
that is not there. Each row now says which step brings it, so a reader can tell
"use this" from "this is planned".

| Tool | Purpose | Arrives in |
|---|---|---|
| *Why this category?* sheet (also in release) | Shows reason, DLT parse result, OTP, scores | 2.2, with the labels it reads |
| Simulate incoming SMS | Built in step 2.8g as `SimulateIncomingSms` (debug source set), **not a screen** (ADR-0035): calls the real `SmsDeliverReceiver` with a real PDU, so PDU parsing and `ProcessIncomingSms` run | **built**, instrumented tests only; the carrier half of docs/07 §7 row 1.3d-h still needs a phone |
| Re-run scan | Forces `ScanInbox` for all messages | 2.2, with `ScanInbox` |
| Export decrypted DB | See §4 | 2.1, with the encrypted database |
| StrictMode | Flags disk/network on main thread (crashes in debug) | **unassigned**; cheap, and `Application.onCreate` is the one place it goes |
| LeakCanary | Memory leaks | **unassigned**; a dependency in the debug variant and nothing else |

## 7. Common problems and where to look

| Symptom | Likely cause | Check |
|---|---|---|
| App missing from Default SMS list | Missing component/permission in manifest | §2 dumpsys command; TC-ROLE-01 |
| Messages not received after reboot / overnight | OEM battery killer, or receiver crashed | `adb logcat` for `SmsOrg/Rx`; MIUI autostart setting; `dumpsys deviceidle` |
| Duplicate messages | Redelivery after receiver timeout | Receiver took > 10 s? Check de-dup logic (TC-UC-03) |
| Sent message stuck in Outbox | `SmsStatusReceiver` not declared in the manifest, the `Application` not implementing `SmsStatusHost`, a request-code collision, or no service | `content query ... type=4`; `SmsOrg/Tx` logs `send status ignored` with the data URI and whether the host cast worked. `DefaultSmsRoleManifestTest` pins the declaration |
| Every reply typed into a notification arrives empty | The Reply action's `PendingIntent` lost `FLAG_MUTABLE`. The platform attaches the typed text as a fill-in intent, and a fill-in on an immutable `PendingIntent` is dropped without a word (ADR-0008) | `SmsOrg/Notify` logs `reply ignored for thread=... (address=true, text=false)`. `SystemNotifierTest`'s `the Reply action is mutable and Mark read is not` pins it |
| Tapping Reply does nothing at all, with no message sent | The thread id, the address or the text did not arrive on the intent | `SmsOrg/Notify` logs `reply ignored` and says which of the two was missing. A missing thread id is logged by the action guard instead, with `id=-1` |
| A reply went out on the wrong SIM | `EXTRA_SUBSCRIPTION_ID` not carried from the message being replied to, so the platform picked its own default | `SystemNotifierTest`'s `the Reply action carries who to send to and on which SIM`; on a phone, row 1.4f-a of docs/07 §7.2 |
| No Reply on a notification that looks like a person's message | It is only on the `personal` channel, by design (docs/06 §1.4f). A number the classifier read as transactional lands on another channel and gets Mark read only | `SmsOrg/Notify`, then the row's label; moving the sender to Personal (§4.4) gives it the reply field back |
| Wrong SIM used | `subId` not passed to `SmsManager`, or the picker never showed the user's choice reaching it | Unit test TC-TX-04, which now runs from the picker's tap down to the manager; log `subId` |
| `NoSuchMethodError` on `SmsManager` below Android 12, sending fine above it | The API-level split in `SmsSender` lost a branch. `createForSubscriptionId` and the system-service lookup are API 31+; below that it is the deprecated `getDefault` / `getSmsManagerForSubscriptionId` pair | `lint` fails the build on this (`NewApi`), so it should never ship; `SmsSenderTest` runs on API 26 and 36 |
| A send goes nowhere on a single-SIM phone | `sub_id` is -1 there (docs/04 §2), and `createForSubscriptionId(-1)` returns a manager bound to a subscription that does not exist rather than failing | `SmsSenderDefaultSubscriptionTest` pins the fallback to the platform's default manager |
| A Robolectric test fails with `UnsupportedOperationException: Sms is not supported` | `divideMessage` on an `SmsManager` that is not bound to a subscription. Not a bug in the code under test -- Robolectric cannot answer it, and setting the shadow's default subscription id does not help | Bind the manager with `createForSubscriptionId`, or use `ShadowDividingSmsManager` (docs/07 §3.8) if the case *is* the unbound manager |
| An MMS shows in the thread with an empty body, or with the SMIL markup as its text | The part table was not read, or the `application/smil` part was read as text (docs/04 §2). The body of an MMS is not on its message row | `TelephonyMessageRepositoryMmsTest`; on a phone, `content query --uri content://mms/part --where "mid=<id>"` |
| An MMS sits at the top of every thread, dated 1970 | `date` is in **seconds** in `content://mms` and milliseconds in `content://sms` (docs/04 §2). Normalised in `TelephonyMmsDataSource` and nowhere else | TC-READ-05's unit half; `content query --uri content://mms --projection _id:date` |
| A sent MMS is attributed to `insert-address-token` | The address was read from the `from` row (`addr.type` 137) for an outgoing message. That literal string is what the platform writes as the sender of a message this phone sent | `a sent MMS is addressed to whoever it went to` |
| `NoSuchFieldError` or a lint `NewApi` on `Telephony.Mms.Part.CONTENT_URI` or `Mms.Addr.getAddrUriForMessage` | Those constants are API 29 and 30; minSdk is 26 (NFR-6). The tables are older than the constants, so the uris are built from `Mms.CONTENT_URI` in `TelephonyMmsDataSource` | `lint` fails the build on this, which is how it was found |
| Opening a thread crashes with `Key "message:N" was already used` | A list key built from `_id` alone. Both provider tables count from 1, so one thread can hold an SMS N and an MMS N (docs/04 §3) -- the key carries `MessageKind` too | `an SMS and an MMS that share an id are both drawn` |
| MMS never downloads | Mobile data off, the carrier's APN, or the push never reached the receiver at all | `SmsOrg/Mms` logs the push, the request and the result in that order, so the missing line says which. Then mobile data and the carrier's MMS APN; docs/07 §7.2 rows 1.5c-iii-a and 1.5c-iii-b |
| Every MMS download is refused on Android 8 through 12 and works on 13 and up, with `no messaging stack` in the log | The feature guard asked for `FEATURE_TELEPHONY_MESSAGING`, which is **API 33**. A device that has never heard the name answers false, so the guard refuses every download on more than half the versions FR-M1 supports | `lint` catches it as `InlinedApi` and fails the build, which is how it was found. `MmsDownload.messagingFeature()` splits on `TIRAMISU`; `MmsWapPushReceiverTest` runs on API 26 and 36 for this |
| `UnsupportedOperationException` from `downloadMultimediaMessage` | The device has no messaging stack (a tablet, an emulator image without telephony). It throws rather than returning a code | The guard above. A `Wi-Fi only` tablet is the realistic case, and it must not take the receiver down |
| The download result arrives and the log says `status=0` whatever the carrier did | The result `PendingIntent` went out immutable, so the platform's fill-in -- which is the only place `EXTRA_MMS_HTTP_STATUS` exists -- was dropped. The same mistake as ADR-0008's delivery reports | `FLAG_MUTABLE` above API 31 in `MmsDownloadedReceiver.downloadedIntent`; `the result intent is mutable so the platform's own extras arrive` |
| Two MMS arriving close together: one is stored twice, or the second's result names the first's PDU | Two `PendingIntent`s whose intents differ **only in their extras** are the same `PendingIntent`: `filterEquals` ignores extras, so the second `getBroadcast` hands back the first one's intent. Which download a result is about therefore cannot live in an extra | It is in the intent's data uri, `smsorganizer://mms-download/{sub}/{token}`, which `filterEquals` does compare; `two downloads do not share a result intent` |
| The platform reports `RESULT_OK` and the PDU is empty, or logcat shows a `SecurityException` from the MMS service | The destination uri was not reachable from the other process: the provider is not declared, not `grantUriPermissions`, or the uri was built for the wrong authority | `adb shell dumpsys package <pkg> \| grep -A3 mmspdu`; `DefaultSmsRoleManifestTest.the MMS PDU provider is declared, unexported, and grants per-uri access` |
| A downloaded message never appears and the log says `MMS download with no host application` | The `Application` does not implement `MmsReceiveHost`. A manifest receiver gets its dependencies through that cast and nothing else -- the same failure the SMS path has a row for above | `MmsDownloadedReceiverNoHostTest`. The cast is checked rather than forced, because taking the process down after the user's data has been spent on a download is the worst of the options |
| `cache/pdu` fills up with files | The PDU is deleted after the store rather than in a `finally`, so every failure leaves a whole message in the clear in the cache (docs/04 §1) | `adb shell run-as <pkg> ls cache/pdu` -- it should be empty between downloads; `the PDU is deleted even when the message could not be stored` |
| A uri whose last segment looks harmless reaches a file outside `cache/pdu` | `Uri.getLastPathSegment` returns the segment **decoded**, so `..%2F..%2Fx` arrives as `../../x`. The caller is another process, so the segment is untrusted input and has to be matched against what we minted: 32 characters of lowercase hex, which no traversal can be | `a uri naming a file outside the directory is refused`, `a name that is the right length and not a token is refused` |
| A part-written PDU is silently truncated when the writer reopens it to append | A hand-written mode table that maps every write mode to `CREATE or TRUNCATE`. `"wa"` means append; AOSP's own `FileProvider` delegates to `ParcelFileDescriptor.parseMode`, and so does this provider | `appending to a PDU keeps the bytes already written` |
| A Robolectric test fails with `ClassCastException: Cannot cast ShadowSmsManager to ShadowDividingSmsManager`, naming no code of ours, and only when the whole suite runs | Below API 31 `SmsManager.getDefault()` is a `static final` singleton created once per sandbox, and the shadow attached to it is whichever was configured when it was first made. Two test classes with different shadow maps then share the object and disagree. `ShadowSmsManager.reset()` does not help: it clears the per-subscription map and leaves the singleton alone | Every class that makes the platform-default manager must name the same shadow -- `shadows = [ShadowDividingSmsManager::class]` -- which is why `MmsWapPushReceiverTest` does although it never divides a message. The module alone passes either way; it fails in a full `./gradlew test` |
| A Robolectric test against a provider of **ours** fails in `validateIncomingUri` | The same two failures as the fake-provider rows below, with a different fix: a provider of ours has a real class, so `Robolectric.setupContentProvider(MmsPduProvider::class.java, authority)` -- the two-argument overload -- attaches context *and* authority in one call. The one-argument overload reads the authority from the test manifest, where a library module's provider is not declared | `MmsPduProviderTest` |
| The build fails before compiling anything with `ManifestMerger2$MergeFailureException: Error parsing AndroidManifest.xml` | An XML comment containing a double hyphen. `--` is not legal inside `<!-- -->`, and the merger's message names neither the line nor the reason | `xmllint --noout app/src/main/AndroidManifest.xml` says `Double hyphen within comment` and gives the line |
| A sender blocked yesterday is notifying again today | Since step 2.1 a block is stored (`sender_profile.blocked`) and survives a restart, so this is no longer the expected cause. Before 2.1 the set was in memory and a restart emptied it. Now suspect: the database was **recreated** because its key file was lost or unreadable (docs/04 §4, ADR-0014), which also drops every block and override; or the block list could not be read at all and the lookup failed open (`SmsOrg/Db` and `SmsOrg/Rx` log `isBlocked failed` / `observeBlocked failed`) | `adb logcat -s SmsOrg/Rx SmsOrg/Db` for those two lines. If `files/db.key` and `databases/app.db` both have a recent mtime, the database was recreated: block again, and see docs/07 §7.2 row 2.1-c |
| Blocking `AX-HDFCBK-T` leaves `VM-HDFCBK-T` notifying | The key stored was the header rather than the brand, so one operator's route was blocked and not the sender (FR-M12) | `SenderBlockKeyTest.every operator route to a brand has the same key`; on a phone, docs/07 §7.2 row 1.6c-a. `SenderParser.blockKey` is the only thing that may mint a key |
| A bank went quiet after a spam number was blocked | A key matched by containment or without its kind. A registered DLT brand may be digits, so `987654` reads like part of `9876543210` and `56767` can be a short code *and* a brand | `SenderBlockKeyTest`'s two collision cases and `ObserveInboxTest.blocking a number leaves a DLT thread whose brand is those digits`. Two senders are the same only when key **and** kind are equal |
| A blocked sender's thread is gone from the inbox and not in the Blocked folder | One of the two filters, which are the same predicate read both ways (`Conversation.blockedBy`). A thread with no recipient row left is the case that looks most like this: it names nobody, so it is never blocked | `ObserveBlockedTest.the folder and the inbox between them hold every conversation, once` |
| A blocked sender still appears in search results | By design (docs/06 §1.6d). FR-P2 keeps *hidden* conversations out of search; FR-M12 does not say that about blocked ones, and while the set is in memory, search is the second way back to a thread the inbox no longer shows | -- |
| A group thread stays in the inbox although a member was blocked | By design: a thread leaves the inbox only when **every** sender in it is blocked, or the messages of people who were not blocked would go with it. Their notifications are suppressed one message at a time | `ObserveInboxTest.a group thread with one blocked member stays in the inbox` |
| No Block in a thread's overflow | The thread has more than one sender, or no messages. Blocking "the sender" of a group would have to ask which of them (docs/06 §1.6d) | `ConversationUiState.canBlockSender`; `ConversationScreenTest.a group thread offers no block` |
| A blocked message is visible in the phone's other messaging app | Expected, and not fixable in v1: a blocked message is written to the Telephony provider like any other (ADR-0002), and "blocked" is this app's own view of it | docs/04 §1 |
| Everything in one tab | DLT header not parsed (unusual format) | *Why this category?*; add the header to TC-SP tests |
| Crash on open after phone restore | Keystore key missing | TC-KEY-03 path should recreate DB |
| Message arrives but no notification | `POST_NOTIFICATIONS` refused, notifications switched off, or the channel was never created | `SmsOrg/Notify` logs the first two with the thread id; `adb shell dumpsys notification --noredact` lists the channels |
| Mark read does nothing | Receiver not declared in the manifest, or the `PendingIntent` went to the wrong thread | `SmsOrg/Notify`; the receiver and its intent are pinned by `DefaultSmsRoleManifestTest` and `SystemNotifierTest` |
| Every Robolectric test in CI fails at `classMethod`, with `AssertionError at MavenArtifactFetcher.java:130` | Not a test failure. Robolectric fetches its `android-all-instrumented` jar itself at test time, and Maven Central refused it -- `HTTP 429` (rate-limited) or no network | Search the job log for `repo1.maven.org`: the real cause is a line or two below the assertion. The `test` job caches `~/.m2/repository/org/robolectric` so a warm runner does not re-download it; a cold one still can be rate-limited, and the fix is to re-run the job |
| A screenshot test fails in CI with a bare `AssertionError at SomethingScreenshotTest.kt:NN` that passes on a re-run, on identical code | **Not a UI defect.** The capture was taken **before the first frame was drawn**: the diff artifact's `*_actual.png` is a single flat colour (it was (250, 250, 250), 150,400 identical pixels, against a baseline of 225 colours) and the compare panel is solid red. A comparison tolerance would not help and must not be added: it would also accept a screen that really draws nothing | Download the run's `screenshot-diffs` artifact and look at `*_actual.png`: one colour means this. Screenshot tests capture through `captureWhenDrawn` (`core:designsystem` test fixtures), which waits for the compose idle and for a frame with more than one colour, and **fails with "nothing was drawn"** if none appears; if *that* message is what you are looking at, see the next row (docs/07 §3.12) |
| The app **dies at launch on a fresh install**, with no screen, `FATAL EXCEPTION: DefaultDispatcher-worker-N` and **`java.lang.SecurityException: Permission Denial: opening provider ContactsProvider2 ... requires android.permission.READ_CONTACTS or android.permission.WRITE_CONTACTS`** at `ContentResolver.registerContentObserver` | **Something built on the process-start path touched a permission-gated provider before the user was asked for the permission.** The start-up path (`SmsOrganizerApp.onCreate`, through the first scan) runs before any screen, so at that moment `READ_CONTACTS` and `READ_PHONE_STATE` are **not held**. It was `PhoneLookupContactRepository`'s `init` registering a contacts `ContentObserver`; both of its query paths already caught `SecurityException`, the constructor did not, and no test built it with access refused. **Registering an observer on a provider is a provider open and needs the permission**, not only a query. Robolectric does not enforce it, which is why every JVM test passed | The stack trace names the class. Fix by making the work lazy and the refusal a quiet `null`, never by catching at the top of `onCreate`. Reproduce on a device: `adb install` a debug build, `adb shell pm revoke app.smsorganizer.debug android.permission.READ_CONTACTS`, `adb shell am start -n app.smsorganizer.debug/app.smsorganizer.MainActivity`, then `adb logcat -b crash`. **A fresh install is the only state that shows it** (a phone that has ever granted the permission does not). `PhoneLookupContactRepositoryTest` pins it with the registration refused (`building the repository while the platform refuses the observer does not throw`) |
| A screenshot test fails in CI with **`IllegalStateException: nothing was drawn into src/test/screenshots/X.png: the capture was a single flat colour on each of 50 attempts, every one followed by a redraw request`** (before this fix the message said `after 5000 ms`, which blamed time and invited raising it), in the `test` step, on code that passes on a re-run | **A frame the window never drew, not a UI defect and not a short wait.** Reproduced locally (below), the failing run's semantics tree was **complete** (the screen's nodes, text and bounds) and the window was attached, focused, visible, hardware accelerated and had no layout pending: the content was composed and laid out and nothing was drawn into the window. **Waiting never recovers it**, because no further draw is ever scheduled, so each retry reads the same stale window; that is why the helper's old 50 × 100 ms of sleeping did nothing. **Asking the view for a redraw does**: `captureWhenDrawn` now calls `invalidate()` on the compose view and the window root after every flat capture and logs `captureWhenDrawn: X.png needed a redraw request` when it had to. **Not explained:** *why* the draw was never scheduled. The helper is a **workaround over an unexplained scheduling gap in Robolectric/Compose under load**, and whoever next changes either version is standing on it; if the message above ever appears again, the redraw did not recover it and it is a different problem. **The one-colour assertion is kept and was checked against the whole set**: the 50 baselines on the branch point (53 on `main` with the app lock's three) have at least 225 unique colours, the lowest being `scheduled_empty` (225), `scheduled_unreadable` (232), `search_prompt` (412), `blocked_empty` (418), `archived_empty` (421). The margin is thinnest on the empty states; **a screen that is genuinely a single colour would need an opt-out on that one test, never the assertion removed** | Reproduce it **in the module and under load, never on the class alone** (docs/10 §4 rule 10): `./gradlew :feature:inbox:testDebugUnitTest --rerun` in a loop with the CPUs busy. Measured: class alone **0 in 20**; full module (255 tests) with 4 CPU burners **1 in 12** (`emptyScheduled`, "255 tests completed, 1 failed"); with 6 burners it failed on the first run. **The rate is not monotonic in load, and that matters for the recipe:** with **8** burners the original, unfixed helper gave **0 in 20**, so the setting that reproduced it was 4-6 burners and more contention did **not** mean more failures. Do not stop at "8 burners and it is gone": try several levels (4 and 6 first), and read the number of runs with the conditions. **What follows is a further thing not understood: the controlling variable is not load itself**, alongside why no draw is scheduled. Look for `captureWhenDrawn: ... needed a redraw request` in the test's standard error: that line is the race happening and being recovered. `ScreenshotCaptureTest` covers the retry loop without the platform and the wiring to the real view |
| Tapping a notification opens the inbox, not the conversation | The thread extra was not read: the activity is not `singleTop`, so the tap started a second copy instead of reaching `onNewIntent`, or the extra's name changed on one side only | `SmsOrg/Ui` logs the action of every intent the activity is started with; `ConversationIntentTest` pins the round trip and `DefaultSmsRoleManifestTest` pins `singleTop` |
| Every message shows a delivered tick, even ones that never arrived | The delivery report's `PendingIntent` went out immutable, so the platform's fill-in -- which is where the status-report PDU is -- was discarded, and the receiver fell back to "the broadcast happened, so it arrived". ADR-0008 | `SmsStatusIntentsTest` asserts the flag; on a handset, TC-TX-02 to a number that will not accept the message |
| A message shows as failed after a retry that clearly worked | The row was not put back to `OUTBOX` before the retry was sent, so the guard `AND type != 5` dropped the success. `SendOutcome.Sending` exists for this | `RetrySendTest.the row is back in the outbox before the radio is asked` |
| A multipart message reads as sent although one part failed | A success overwrote a failure, i.e. the guard in `recordSendOutcome` lost its `AND type != ?`. Nothing counts the parts on purpose (docs/06, 1.4c) | `TelephonyMessageRepositorySendTest.a success does not overwrite a message that has already failed` |
| Retry on a notification takes down some other conversation's notification, or vice versa | The send-failure notification was cancelled by id alone. It is keyed on `_id` and the per-conversation ones on `thread_id`, and both are rowids counted from 1 -- the `send_failed` tag is what separates them | `SystemNotifierSendFailedTest.cancelling a send failure leaves the conversation's notification alone` |
| No SIM picker and no SIM badges on a phone that has two SIMs | `READ_PHONE_STATE` refused or never requested. `SubscriptionManager` answers with nothing rather than failing, and `PlatformSimRepository` turns that into an empty list on purpose, so there is no crash and nothing in the log -- the feature is simply not there | `adb shell dumpsys package <pkg> \| grep READ_PHONE_STATE`; `RequestRuntimePermissions` is what asks, and only once the SMS role is held |
| The picker jumps back to the other SIM while the user is typing | The chosen subscription was derived from the thread on every emission instead of being remembered. Any message arriving -- including the one just sent -- then resets it | `ConversationViewModelTest.a message arriving does not move the picker off the user's choice` |
| Every message in the inbox says "Delivered" | The `status` column was read with `getInt` without checking for null first. Null comes back as 0, and 0 is `STATUS_COMPLETE` | `TelephonyMessageRepositoryTest.no status at all is not a delivery`; `content query --uri content://sms --projection _id:status` to see what is really stored |
| A message that arrived says "Not delivered", or one that did not says nothing | The `status` column was compared for equality instead of by range. It holds a TP-Status: `STATUS_COMPLETE`, `STATUS_PENDING` and `STATUS_FAILED` are the first value of three ranges (docs/04 §2) | The four `DeliveryStatus` tests in `TelephonyMessageRepositoryTest` |
| A Retry button appears on a message the recipient actually got | A failed *delivery* was drawn as a failed *send*. The message left this phone; only the report said it never arrived, and retrying puts a second copy on their phone | `ConversationScreenTest.a message that never arrived is not reported as never sent` |
| Tapping an `sms:` link in another app does nothing, or offers every app but this one | A `SENDTO` filter whose schemes do not cover the one the link used, or a `SEND` folded into the `SENDTO` filter. A filter matches only when its action **and** its data match, so a `SEND` of `text/plain` never matches a filter that also demands an `sms:` URI, and the app silently never appears in the Share sheet | `adb shell dumpsys package <pkg> \| grep -A5 SENDTO`; `DefaultSmsRoleManifestTest` resolves both filters |
| A `SENDTO` opens the composer with the recipient filled in and the message missing | The body was read with `Uri.getQueryParameter`, or from the decoded scheme-specific part. `smsto:123?body=hi` is an **opaque** URI: the first throws `UnsupportedOperationException`, and the second has already turned a `%26` into a `&` before the query is split on it, cutting the body off at the user's own ampersand | `ComposeRequestFromIntentTest`, which pins both traps as tests of the platform's own behaviour |
| A quick reply from the call screen goes nowhere, and the process dies with it | The `Application` does not implement `SmsSendHost` -- a started service gets its dependencies through that cast and nothing else | `SmsOrg/Tx` logs `RESPOND_VIA_MESSAGE with no host application`; `HeadlessSmsSendServiceNoHostTest` covers the wiring it stands for |
| The incoming-call screen asks the user to choose between two of this app's components | The activity claims `RESPOND_VIA_MESSAGE` as well as the service. Only the service may: the reply has to be sent with no UI of ours appearing (FR-M9) | `MainActivityComposeIntentTest.a quick reply from the call screen is not the activity's to open` |
| The last conversation in the inbox cannot be read under the new-message button | The list has no bottom padding, so a list that exactly fills the screen has nothing to scroll and the row stays behind the button for good | Visible in `inbox_light.png`; the padding is `LIST_BOTTOM_INSET` in `InboxScreen` |
| A received message appears but nothing is notified, with no log line | The `Application` does not implement `SmsReceiveHost` -- a manifest receiver gets its dependencies through that cast and nothing else | `SmsOrg/Rx` logs `SMS_DELIVER with no host application`; `SmsDeliverReceiverTest` covers the wiring it stands for |
| The build fails in `kotlin-stdlib` before reaching any of our code: "binary version of its metadata is 2.4.0, expected version is 2.2.0" | A dependency was taken at its newest version and it brought `kotlin-stdlib` 2.4.x with it. The Kotlin built into AGP 9.5.3 is 2.2.10 and reads metadata up to 2.3.0. Pin the library to its last release built against 2.3 or earlier -- Coil 3.4.0, kotlinx-serialization 1.9.0 (docs/09 §3) -- rather than forcing the stdlib down, which leaves a library calling stdlib functions that are not there |
| Every portrait photo in a thread has bands of empty bubble down both sides | The image was stretched with `fillMaxWidth()` and then fitted inside that box. Bound it instead -- `heightIn(max = ...)` inside the bubble's own maximum width -- and let `ContentScale.Fit` size it |
| One photo fills the screen and the reply under it is off the bottom | No height cap on the image. A phone photo is three times as tall as a bubble of text |
| An image MMS reads out to TalkBack as a name, a comma and a time | The bubble replaces its children's semantics with one description, so the image's own is dropped -- and an image MMS usually has no text. The description has to name the picture itself |
| A conversation in the inbox has a blank second line | The provider's `snippet` is the last message's *text*, and an image MMS has none (docs/04 §2) |
| A caption sits against the right edge of a message somebody else sent | The bubble's column is aligned `End` for the footer. It never showed while a bubble was exactly as wide as its text; a picture makes it wider |
| A test that asserts how big a picture is passes whatever the code says | On the JVM nothing answers a `content://mms/part/...`, so the image measures zero by zero. Install Coil's `FakeImageLoaderEngine` with a known size first |
| Every MMS notification is refused, and the log says only how many bytes it was | `X-Mms-Message-Type` was read as a short-integer. It is a **raw assigned octet**: 0x82 *is* notification-ind, so stripping the high bit yields 2, the type never matches and every PDU is dropped. `X-Mms-Message-Class` is the same; `X-Mms-MMS-Version` genuinely is a short-integer (0x92 means 1.2), which is what makes the mistake easy to make | `MmsNotificationParserTest`; the mutation `message type read as a short integer` fails 20 tests |
| An MMS parses but its subject or sender is right and everything after it is nonsense | A counted value was read without seeking to its declared end, so the next field code was read from inside the previous value. The declared length wins -- every one of From, Expiry, an encoded string, a part's headers and a content type ends where its length says | `a value declared longer than what it carries does not shift the fields after it` |
| A downloaded MMS never appears, and the log has one "unreadable MMS message" line | The headers stopped before `Content-Type`. It is the last header by spec and so the *frame* of the body, not a field that may be absent -- which is why a PDU without it is refused rather than read as empty | `refuses a message whose headers stop before the body` |
| A value's end is computed one byte short, and the field after it is read as a stray `0x00` | `val end = position + readValueLength()`. Kotlin evaluates the left side first, so `position` is read **before** the call that advances it past the length octet. Read the length into a local, then add | `MmsMessageParser.readFrom` and `readTypeWithParameters` both carry a comment saying so; it cost an hour on a PDU whose From was correct and whose next field was not |
| A part's text arrives as `=C3=A9` or as base64 | The part's `Content-Transfer-Encoding` was ignored. Phones send parts raw, but a gateway that re-encodes text uses one of those two | `decodes a part a gateway sent as base64`, `... quoted-printable` |
| A part's text arrives as mojibake | The part's own `charset` parameter was ignored and the bytes were read as UTF-8 (or as Latin-1). It is a parameter of the part's content type, not of the message | `decodes a text part in Latin-1` |
| A downloaded MMS is stored and never appears in any thread | `thread_id` was left for the provider to work out, as an SMS insert does. An MMS row carries no `address`, so there is nothing for it to work it out *from*, and the row lands in thread 0 | `Telephony.Threads.getOrCreateThreadId` is the only thing that can answer this (docs/04 §2); `a one-to-one message is threaded on the sender alone` |
| A photo from a number the user has been texting opens its own conversation | The thread was asked for with the recipients as well as the sender. The recipient of an incoming message is the user, and a set of two gets a thread of two | AOSP's rule is FROM always, TO only when there are two or more (`PduPersister.loadRecipients`); `a photo from a number the user has texted lands in that conversation` |
| A group MMS appears as one thread per person who posts to it | The thread was asked for with the sender alone. In a group every member's message names the same set, which is what keeps it one conversation | `a group message is threaded on everyone it names` |
| A stored MMS is dated about the year 58,000 | `date` written in milliseconds. The MMS tables keep **seconds** -- the same fact as the 1970 row above, in the other direction | `the date of a downloaded message is written in seconds` |
| A part insert returns null, or every part lands on message 1 | `content://mms/part` with `mid` in the values. The provider takes the message id from the **path** (`content://mms/{id}/part`, `content://mms/{id}/addr`); those are separate branches of AOSP's uri matcher and the table-wide uri is for *reading* | `a part keeps what it is called and what refers to it`; `lint` does not catch this, since both uris are built by hand |
| An attachment is in the thread but the image is blank | The bytes were put in a column. `_data` is a path inside the provider's own storage, so anything that is not text goes through `openOutputStream` on the uri the part insert returned | `an image part's bytes are written through its own uri`, `a photo written in is a photo read back out` |
| The SMIL layout shows up as the first slide of a message | `seq` written as 0. It is **-1** for the layout part and 0.. for the slides | `the layout part is sequenced before the slides` |
| A received photo marks some unrelated SMS as seen | `markSeen` taking an id. Both provider tables count `_id` from 1 (docs/04 §3), so the id has to arrive with its `MessageKind` -- which is why the repository method takes a `Message` | `a notified message is marked seen in the MMS table` |
| A Robolectric test fails at `ContentProvider.validateIncomingUri` with `Cannot invoke "android.content.Context.getUserId()" because "this.mContext" is null` | `openOutputStream` on a registered fake provider. Robolectric's `ShadowContentResolver` has no stream for the uri, so it falls through to the real `ContentResolver`, which goes through `ContentProvider$Transport` -- and that needs the provider to have a context and a matching authority. `registerProviderInternal` gives it neither | Call `attachInfo(context, ProviderInfo().apply { authority = "sms;mms;mms-sms" })` on the fake first (`FakeTelephonyProvider.attachTo`). A manifest may declare several authorities semicolon-separated, which is why one call covers all three |
| The same test then fails with `SecurityException: The authority mms does not match the one of the contentProvider: null` | The context was attached but the `ProviderInfo` had no authority. The two failures are one mistake, found one layer apart |
| A thread is bold and holds a message with nothing in it, and stays that way | That is the row for a message still at the carrier (`m_type = 130`, step 1.5d-i): the push arrived and the download did not. Nothing in the app asks again by itself, so the end state is a bubble reading "Not downloaded" or "Download failed" with a button under it (step 1.5d-ii) -- not a bug. A bubble with *nothing at all* in it is one: the row is there and the screen is not reading `waiting` off it | The `content://mms` query in §4: `m_type = 130` is the row, `ct_l` is where it would be fetched from, and `retr_st` at 192 (0xC0) or above says the fetch was tried and refused. `SmsOrg/Mms` logs the push, the request and the result in that order, so the missing line says how far it got |
| One photo appears twice in the same thread | The row that stood for the message outlived the message. Either the result lost the row's id -- it is the **third segment** of `smsorganizer://mms-download/{sub}/{token}/{waitingId}`, and it is in the data uri rather than an extra for the `filterEquals` reason two rows up -- or the delete never ran because the insert could not be read back | `a downloaded message replaces the row that stood for it` and `a provider that refuses the message keeps the row that stood for it` pin the order (the delete is last, deliberately). On a phone, the §4 query should never show a 130 and a 132 sharing a `tr_id` |
| A message that is in the thread and readable comes back as one still waiting | A download failure written onto the wrong row. SQLite reuses the ids of deleted rows, so a result that arrives late can name an id that now belongs to a message that did arrive | Both writes filter on `_id = ? AND m_type = 130`: `a download failure is not written onto a message that arrived`. The column is read by **range** (`>= 0xC0`) and not by the value we write, or a carrier's own permanent failure looks like a download still in progress -- `a failure is read by range and not by the one value we write` |
| The button says "Download failed" for ever, however often it is tapped | The stored failure is never cleared, or it is cleared after the platform is asked and the platform's own failure lands on top of it. The order is deliberate: clear `retr_st`, *then* ask (step 1.5d-ii) | `SmsOrg/Mms` logs `MMS download requested (sub=..., row=...)` per tap, so a tap that logs nothing never reached the platform and a tap that logs every time is being refused by the carrier. `the failure is cleared before the platform is asked` pins the order; the §4 query shows whether `retr_st` ever went back to null |
| A tap does nothing at all -- the words do not change and no download is logged | The provider was asked and said no row: the id is gone, the message has arrived, or the row has no `ct_l`. All three read as null out of `waitingMms`, and nothing after it runs | `a row that is no longer waiting is not fetched` and `a row with nowhere to fetch from is not worth an attempt`. On a phone, run the §4 query with the id the bubble shows: an `m_type` of 132 means the message arrived and the screen is drawing a stale read |
| The button is gone from a bubble that should have one, or still there on one the carrier has dropped | The expiry. It is seconds in the column and milliseconds in the model, and it is compared **strictly** (`expiresAt < now`), so a message expiring this millisecond is still fetched | `a message expiring this very millisecond is still worth asking for` and `an expiry the carrier never gave is not an expiry in 1970`. A row whose `exp` reads 0 has no expiry at all, not one in 1970 |
| A download the user asked for lands in the wrong file, or is never reported | Two tokens where there should be one. The uri the PDU is written into and the uri the result names are built in one place, `PlatformMmsFetcher`, precisely so they cannot drift | `the PDU is written where the result says it was`. In a debug build, `SmsOrg/Rx` logs the request with its row; the token itself is deliberately not logged |
| A search for `50%` returns most of the inbox, or a search for `_` returns all of it | The pattern was not escaped, or the `ESCAPE` clause is missing from the selection. `%` and `_` are `LIKE` wildcards and SQLite has no default escape character, so both halves are needed and neither works alone (docs/04 §7) | `a per cent sign in the query is a per cent sign` |
| A search for a word that ends in a backslash finds nothing | The escape character itself was not escaped. The pattern ends `\%`, where the backslash escapes the `%` this app appended, so the search is for a literal per cent sign at the end of a message | `a backslash in the query is looked for, not used` |
| Searching for almost any word returns every photo message on the phone | The part table was searched without filtering the content type. Every MMS a phone builds carries an `application/smil` layout part full of words like `region`, `par` and `img` | `the layout of a photo message is not its words` |
| A search finds a photo message but shows it with no sender | An MMS keeps its sender in a third table, one message at a time (docs/04 §2). The rows have to be filled in after the match, and the match itself can only ever be on the words |
| A search finds nothing on a phone whose inbox is full of matches | The query reached the provider with its spaces still on it, or the user typed only spaces. `Search` trims, and a blank query is answered without asking the provider at all |
| "No messages found" flashes under every word as it is typed | The screen read an empty result as an answer before the search had run. `SearchUiState.searched` is the query the results answer, and `isEmpty` is only true once it has caught up with the field |
| Tapping a search result opens the right thread at the wrong message | The id travelled without its `MessageKind`. Both provider tables count `_id` from 1 (docs/04 §3) -- the same fact as the `markSeen` row above, in a third place |
| Search works in debug and navigating to a result crashes in release | A type-safe route carrying an enum whose class R8 renamed. Android lint says this before the build does (`MissingKeepAnnotation`); 1.6a's answer was to carry the kind as its name instead of annotating a `core:model` class (docs/03 §3.4) |
| A conversation the user deleted comes back a moment later | The undo window never committed. It lives in `InboxViewModel` and nowhere else (ADR-0009), so losing the process or the Activity inside those ten seconds loses the delete -- by design, because the other direction loses messages | `the delete happens when the undo window runs out`. On a phone: delete a thread and background the app at once; this is expected behaviour, not a bug to fix without reopening ADR-0009 |
| A deleted conversation comes back holding one new message | A message arrived inside the undo window, which **cancels** the delete rather than being swallowed by it (NFR-3, the rule archiving gets in docs/06 2.5) | `a message arriving in the thread cancels the delete`. The thread's own `date` moving is what the window watches, so a thread re-read for any other reason does not count: `the inbox changing for some other reason does not cancel the delete` |
| Half a conversation is left after a delete | One of the two statements did not run. A thread is `content://sms` **and** `content://mms`, there is no transaction across them, and the SMS half goes first so that losing the SMS role mid-delete stops both | `the photos in a conversation go with its text`; on a phone, the §4 queries for the thread id on each table |
| A deleted conversation is still in the inbox, bold, with a line the user cannot read | A waiting MMS survived. The thread delete is the one write to `content://mms` with **no** `m_type` guard, precisely so an `M-Notification.ind` row goes with the rest | `a message still waiting at the carrier is deleted too` |
| A photo message is gone from the thread but the picture is still on the phone | The provider did not remove the file behind `part._data`, which is the only part of a delete this app cannot do itself (docs/04 §2.1). The delete is sent to `content://mms` rather than the `mms-sms` union view for exactly this reason | docs/07 §7.2 row 1.6c-a; `a deleted photo leaves no parts and no addresses behind` covers the rows, and nothing in CI can cover the file |
| A blank conversation is left in the inbox, showing "Attachment" | A `threads` row outlived its last message. Nothing in this app writes that table, so this is the provider's triggers; an empty snippet reads as "Attachment" because that is how an image MMS looks (docs/04 §2) | docs/07 §7.2 row 1.6c-b, which is also what a `message_count` filter would have to be justified by |
| A notification opens an empty conversation | The notification outlived its thread. Its id **is** the thread id (docs/02 §3.4), so `DeleteConversation` cancels it -- after the delete, never before, or a failed delete would hide a conversation that is still there | `deleting a conversation takes its messages and its notification` and `the notification is not taken down for a conversation that is still there` |

## 8. Debugging a misclassified message (the most common task)

1. Open the message → *Why this category?* Note the reason and scores.
2. Copy sender + body (debug build has a "Copy as test case" button that produces an anonymised CSV row).
3. Add the row to `core/testing/corpus/sample-anonymised.csv` with the correct category.
4. Run `./gradlew :core:classifier:test` → the golden test (TC-CL-15) fails.
5. Fix keywords/rules, bump `CLASSIFIER_VERSION`, re-run until green, then run the real-corpus `accuracyTest`.
6. Open a PR with the before/after accuracy numbers.

## 9. Performance profiling

- Scroll, with 10,000 messages: `./gradlew :benchmark:connectedBenchmarkAndroidTest`
  (Macrobenchmark module, step 1.2d). Needs a phone on USB; an emulator's frame
  timings measure the host machine. It drives the `benchmark` build of the app,
  which generates its messages in memory and reads nothing from the phone
  (ADR-0006), so it measures the UI and not the provider.
- **That task prints no results.** It writes
  `app.smsorganizer.macrobenchmark-benchmarkData.json` under
  `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<device>/`,
  and echoes the metrics to the console only with `--info`. A silent
  `BUILD SUCCESSFUL` says nothing about whether anything was measured -- it
  prints that even when the install failed. Read the JSON. Five
  `.perfetto-trace` files land beside it, one per iteration; open one in
  <https://ui.perfetto.dev> to see where a slow frame went.
- **Cold start is not measured yet.** It would be measured on that same build,
  which skips the first provider query -- a real part of startup -- so the
  number would be flattering and wrong. It waits for a build that reads real
  data (ADR-0006).
- Baseline profile: not generated yet. It belongs with the startup work above.
- First scan: `SmsOrg/Scan` logs batch timings; Android Studio Profiler for CPU.
- Battery: `adb bugreport` → Battery Historian; look for wakelocks from our package (should be none outside WorkManager).

## 10. Running a device test from a Windows machine

Device tests cannot run in CI or in a cloud container: an emulator is not
available in either, and for the Macrobenchmarks an emulator would be wrong
anyway (§9). So they run on a maintainer's own machine with a phone on USB.
This section is the path that worked, with every trap that cost time on the way.
It is written for Windows and PowerShell 5.1, which is what is actually used.

### 10.1 SDK, without Android Studio

Android Studio is the easy route and installs everything. The command-line tools
alone are enough and far smaller, which is the route taken here.

Extract `commandlinetools-win-*.zip` to
`%LOCALAPPDATA%\Android\Sdk\cmdline-tools\latest`, then install the packages
from `latest\bin`:

```
.\sdkmanager.bat "platforms/android-37.2" "build-tools/36.0.0" "platform-tools"
```

**Use the slash form, not `platforms;android-37.2`.** `sdkmanager.bat` hands its
arguments to cmd.exe, which treats `;` as a token delimiter, so the semicolon
form arrives as two separate words and every package comes back "not found" --
including, confusingly, a package called `platforms`. The slash form is
documented and works.

Two more things about that tool: `--licenses` is no longer needed, and
`--no-metrics` is not its option -- it belongs to the newer `android.bat`, and
the sdkmanager shim rejects it with "Unknown option".

**Install the build-tools version AGP actually uses, which is not necessarily
the one CI declares.** AGP 9.5.3 wants 36.0.0. CI declared 37.0.0 and passed
regardless, because AGP downloads what it needs when a licence is accepted; a
fresh machine has no such luxury and fails with "Failed to find Build Tools
revision 36.0.0". CI now declares 36.0.0 so the two agree. When AGP is upgraded,
check both.

`local.properties` is gitignored, so a fresh clone has none and the build stops
with "SDK location not found". Write it with forward slashes:

```
Set-Content local.properties 'sdk.dir=C:/Users/<you>/AppData/Local/Android/Sdk'
```

### 10.2 PowerShell 5.1 traps

| What you type | What happens | Instead |
|---|---|---|
| `a && b` | ParserError: `&&` is not a valid statement separator | Separate lines, or `;` |
| `curl ...` | `curl` is an alias for `Invoke-WebRequest`, which takes different flags | `curl.exe` |
| `Invoke-WebRequest` on a large file | Can abort partway ("Unable to read data from the transport connection") | `curl.exe -L -C -`, which resumes where it stopped |
| Any `Invoke-WebRequest` | Progress rendering dominates the transfer | `$ProgressPreference = 'SilentlyContinue'` first |
| A quoted `;` passed to a `.bat` | cmd.exe splits it into two arguments | See §10.1 |

### 10.3 Getting the phone to answer

`adb devices` printing an empty list is almost always physical: a charge-only
cable, or the phone's USB mode set to charging rather than file transfer, or USB
debugging off in Developer options.

`adb devices` printing `unauthorized` means the phone is waiting on you: the RSA
"Allow USB debugging?" dialog is on its screen, and nothing works until it is
accepted. Unlock the phone and look.

The Macrobenchmarks need API 29 or newer, which is stricter than the app's
minSdk 26, because `FrameTimingMetric` reads frame durations the platform does
not report before that.

### 10.4 Running a Macrobenchmark and finding the result

```
.\gradlew.bat :benchmark:connectedBenchmarkAndroidTest --info
```

Expect about **12 minutes** for the two benchmarks at 5 iterations each, most of
it R8 and installation rather than measurement.

`--info` is there because the task otherwise prints no metrics at all. Worse,
**it reports `BUILD SUCCESSFUL` whether or not anything was measured** -- it
printed that when the install failed outright with
`INSTALL_PARSE_FAILED_NO_CERTIFICATES`, and again on a run that measured
correctly but echoed nothing. The exit code carries no information. The JSON
does:

```
benchmark\build\outputs\connected_android_test_additional_output\benchmark\connected\<device>\app.smsorganizer.macrobenchmark-benchmarkData.json
```

The device folder has spaces in it (`Pixel 9 Pro - 17`), so quote paths. To read
the percentiles out of it, search the text rather than the object model --
`ConvertFrom-Json` parsed the file but returned empty for
`$_.metrics.frameDurationCpuMs.P50`, and chasing that is not worth the time:

```
Select-String -Path (Get-ChildItem -Recurse benchmark\build\outputs\connected_android_test_additional_output -Filter *.json).FullName -Pattern '"name"|"P50"|"P90"|"P95"|"P99"|frameDurationCpuMs|frameOverrunMs' | ForEach-Object { $_.Line.Trim() }
```

Five `.perfetto-trace` files land beside the JSON, one per iteration, for
<https://ui.perfetto.dev> when a number needs explaining rather than reporting.

### 10.5 `gradlew.bat` carries a local fix

The generated wrapper passes `-classpath "%CLASSPATH%"` alongside `-jar` on its
launch line, with `CLASSPATH` set to empty. Java ignores `-classpath` entirely
when `-jar` is given, but some JDK launchers reject the empty value first:

```
Error: -classpath requires class path specification
```

The flag has been removed from `gradlew.bat` in this repo, with a comment saying
why. **If the wrapper is ever regenerated (`gradle wrapper`), that edit is lost
and Windows breaks again** -- re-apply it, and keep the file's CRLF line endings.

## 11. A test that passes because it never ran

A JVM module (`core:model`, `core:domain`, `core:classifier`, `core:testing`)
runs `useJUnitPlatform()`. Truth depends on JUnit 4, so `junit:junit` is on the
test classpath transitively, and `import org.junit.Test` compiles there without
a word. The Jupiter engine then does not recognise it: the class runs zero
tests, writes no XML, reports no skip, and the build is green. In step 1.3b six
tests sat like that, and the only reason it surfaced was a mutation check that
should have gone red and did not.

`JvmLibraryConventionPlugin` now excludes `junit:junit` from
`testCompileClasspath`, so the wrong import is a compile error
(`Unresolved reference 'Test'`) instead of a silent skip. Android modules are
untouched -- Robolectric tests there are JUnit 4 and use `org.junit.Test`
correctly.

If a test you believe you wrote never seems to run, check which annotation it
carries, then check the result XML rather than the build's exit code:

```bash
./gradlew :core:domain:test --rerun-tasks
ls core/domain/build/test-results/test/
```

A class with no `TEST-<fqcn>.xml` file did not run. `BUILD SUCCESSFUL` does not
mean your tests passed; it means nothing failed, and a test that never ran
cannot fail.

The same lie has a second form, found in step 1.5c-iii: a mutation that does
not compile leaves the previous run's XML in place, so the harness reads zero
failures and reports a survivor. Whatever reads a result file has to check its
mtime -- docs/07 §7.4 has the rule and the two other shapes it takes.
