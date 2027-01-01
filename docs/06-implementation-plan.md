# 06. Phase-wise implementation plan

Status: v1.3 (2026-12-03). Steps 0.1, 0.2 and 0.3a are done. Step 0.3b has its tooling built and verified but its accuracy gate cannot be met until a real corpus is labelled, and step 1.1 is implemented but not closed because its instrumented tests have never run on a device; both say so in their own entries. Step 0.3 was split into 0.3a and 0.3b. The rest is unchanged from draft v1. Each step is small enough for one pull request. A step is done only when its tests (IDs from `07-testing.md`) pass in CI.

Time estimates assume one developer working with Claude, part-time; treat them as rough.

## Overview

```mermaid
gantt
  dateFormat  YYYY-MM-DD
  axisFormat  %d %b
  section Phase 0 Foundation
  Project skeleton & CI          :p0a, 2026-12-07, 4d
  Classifier core (JVM)          :p0b, after p0a, 5d
  Corpus tools (0.3a)            :p0c1, 2026-12-07, 3d
  Accuracy test (0.3b)           :p0c, after p0b, 2d
  section Phase 1 Messaging core
  Default role & onboarding      :p1a, after p0c, 4d
  Read: conversations & threads  :p1b, after p1a, 6d
  Receive SMS + notifications    :p1c, after p1b, 5d
  Send SMS + status + dual SIM   :p1d, after p1c, 6d
  MMS receive & display          :p1e, after p1d, 7d
  Search, delete, block          :p1f, after p1e, 5d
  section Phase 2 Smart inbox
  Encrypted DB & labels          :p2a, after p1f, 4d
  Tabs, scan, move-to            :p2b, after p2a, 6d
  OTP actions, auto-clean        :p2c, after p2b, 4d
  Daily-use hardening (14 days)  :p2e, after p2c, 14d
  section v1.1
  ML fallback 2b                 :p2d, after p2e, 8d
```

**Correcting this plan when a step finds it wrong.** If the plan used a loose word for something never decided ("sheet", in 2.2d), **rewrite** it, and let the new word carry its reason. If the plan asserted something about behaviour or structure that turned out false (the encryption half of 2.1, §1.8), **keep the plan's words and add a marker** saying what happened and where it is recorded.

---

## Phase 0: Foundation (~2 weeks)

### 0.1 Project skeleton and CI — **done 2026-12-03**
- Create modules from `03-code-structure.md` (empty), version catalog, convention plugins, ktlint, detekt, Android Lint with `warningsAsErrors` for new code.
- GitHub Actions: `build` (assembleDebug), `test` (all JVM unit tests), `lint`, upload debug APK as an artifact on every push to `main`.
- **Done when:** CI green on an empty app that launches and shows "Hello".
- **Tests:** none beyond the build.

What shipped, and the three places it differs from the draft:

- 15 Gradle modules, five convention plugins, `gradle/libs.versions.toml`, ktlint
  1.8.0, detekt 1.23.8, Android Lint with `warningsAsErrors = true`, Kover on the
  JVM modules, and a three-job CI workflow (`build`, `test`, `lint`).
- `tools/check-module-boundaries.py` enforces the dependency table in
  `03-code-structure.md` §1, and runs in the `lint` job.
- **compileSdk is 37.2, not 36** — current AndroidX will not compile against 36.
  targetSdk stays 36. Recorded in `09-tech-stack.md` §2 and §2.1.
- **`ml/` was not created** (it belongs to phase 2.4) and `core:testing` is a JVM
  module until phase 1 needs Android fakes.
- The app's manifest gained `dataExtractionRules` and `fullBackupContent`, both
  excluding everything, so NFR-2 holds for device-to-device transfer as well as
  cloud backup. Android Lint found this gap.

### 0.2 Classifier core (`core:model`, `core:classifier`) — done 2026-12-03
- `Category`, `Reason`, `Classification`, `SmsInput`.
- `SenderParser`, `OtpExtractor`, rules `Classifier`, keyword JSON, `CLASSIFIER_VERSION`.
- **Done when:** TC-CL-* and TC-OTP-* and TC-SP-* pass; ≥ 90 % line coverage on the module (Kover).
- **Result:** 44 tests, 1 skipped, 95.7 % line coverage. `koverVerify` holds the 90 % floor and runs as part of `check` (checked by raising the bound to 99 and watching the build fail).

Deviations and decisions, all reflected in docs/05 and docs/09:

1. **A DLT brand is 2–6 characters, not exactly 6.** docs/05 §4 specified `[A-Z0-9]{6}`, so `AD-IDEA-P` and `TM-BSNL-T` fell through to UNKNOWN and were filed as Personal, throwing away the strongest signal we have. Widened the two header regexes to `{2,6}`; TC-SP-12 covers it.
2. **The committed synthetic corpus lives in `core:classifier`'s test resources**, not `core:testing` as docs/05 §9 said: `core:testing` depends on `core:classifier`, so the reverse would be a dependency cycle (docs/03 §1).
3. **TC-CL-16 (accuracy on the real labelled corpus) is deferred to step 0.3b**, which owns the corpus that lives outside git.
4. **No `MlClassifierPort`.** An interface with one implementation and no second caller is speculation; it arrives in 2.4 with the model that needs it. `classify` takes only `SmsInput`.
5. **Three bugs the code review caught, all fixed in the same step** (TC-CL-18, TC-CL-19, TC-CL-20): an OTP from a sender shape that parses as UNKNOWN was filed Personal; nested keywords counted one phrase several times, which filed a bill as Promotional; and the corpus loader split the CSV into lines before honouring quotes, so a multi-line body — which the 0.3a anonymiser emits — tore a row in half. docs/05 §3 and §6 carried the first two mistakes too and are corrected.
6. **Broadening the corpus to 43 rows found a seventh bug.** With each expectation written from docs/05's rules rather than from the code, 21 of 22 new rows agreed; the one that did not was `VM-JIO-S` "Your plan expires on 08-Dec-26. Recharge now to avoid interruption.", filed as Promotional because `recharge now` sat in `promotionalStrong`. A notice that the user's own plan is about to be cut off is a service message, so the phrase moved to the weak list (TC-CL-21). `CLASSIFIER_VERSION` stays at 1: docs/05 §10 bumps it to invalidate *stored* labels, and nothing stores one until phase 1.
7. **kotlinx-serialization-json pinned to 1.9.0**, because 1.13.0 drags in a `kotlin-stdlib` newer than AGP 9.5.3's built-in Kotlin can read (docs/09 §3).

### 0.3 Corpus tools and accuracy test — **split into 0.3a and 0.3b**

The step was split because its second half needs the `Classifier` from 0.2, while its
first half needs nothing: the corpus can be exported, anonymised and labelled (the slow,
human part) while 0.2 is still being written.

#### 0.3a Corpus tools — **done 2026-12-03**
- `tools/corpus/anonymise.py`: reads an SMS export (an SMS backup app's XML), replaces
  names/numbers/amounts, writes the `address,body,expected_category,expected_otp` CSV of
  `05-classification.md` §9 for labelling.
- `tools/corpus/validate_labels.py`: the labelling helper. Labelling itself is a
  spreadsheet; this checks the result before it is used as an oracle (columns, the three
  categories, an `expected_otp` that is really in its body and on a Transactional row, and
  a body that still holds a 9+ digit run, i.e. a number the anonymiser missed).
- `tools/corpus/README.md`: the workflow, and the statement that real and anonymised
  corpora never enter git.
- `tools/corpus/test_anonymise.py`: 51 standard-library `unittest` tests, run by the
  `lint` job in CI (no Python package is installed anywhere).
- **Done when:** the tests pass in CI and an export round-trips to a checked labelled CSV.

Four places where the scheme is narrower than the one-line summary in
`05-classification.md` §8 ("numbers → `<NUM>`, names → `<NAME>`, amounts kept as `<AMT>`"),
each because a blanket digit replacement would delete the very signal §6 scores on:

- **An OTP becomes a *different* 4–8 digit run,** not `<NUM>`. With `<NUM>` there is
  nothing for `OtpExtractor` to find and `expected_otp` cannot be labelled, so every
  TC-OTP-* corpus row would measure the wrong thing. The substitution is deterministic,
  the run is written into `expected_otp` as a *draft* (it comes from a regex, not from
  `OtpExtractor`, so the human confirms it), and no real code reaches the corpus.
- **An amount keeps its currency marker** (`Rs.<AMT>`, not `<AMT>`), and a **masked
  account keeps its mask** (`XX<NUM>`), because §6 scores +2 and +1 for those shapes.
- **A DLT header, short code and bare brand are kept verbatim.** They identify a business,
  not a person, and §3/§4 make them the strongest signal we have.
- **A phone number in the sender field keeps its shape** (fake digits, deterministic per
  number) instead of becoming `<NUM>`, or `SenderParser` would stop recognising it as a
  phone number at all. In a *body* a phone number still becomes `<NUM>`.

Also: messages the user sent (`type="2"`), MMS, and messages with an empty body or address
are dropped and counted, and a DOCTYPE in the input is refused rather than parsed.

`05-classification.md` §8 should gain a pointer to `tools/corpus/README.md` for the full
scheme; that edit is left to 0.3b to avoid colliding with the 0.2 work in that file.

#### 0.3b Accuracy test — **tooling done 2026-12-03; the gate itself needs a corpus**
- `accuracyTest` Gradle task reading a labelled CSV by path (`-Pcorpus=…`, `05` §9) and
  producing a confusion matrix, per-reason breakdown and the misclassified rows.
- The committed synthetic corpus at `core/classifier/src/test/resources/corpus/sample-anonymised.csv`
  as a regression suite that must stay at 100 % (TC-CL-15). *(The path in the original plan,
  `core/testing/corpus/`, would have been a dependency cycle — see 0.2 deviation 2.)*
- Naruto labels ~1,000 messages to start (5,000 by step 2.4, v1.1).
- **Done when:** rules-only accuracy ≥ 80 % on the real corpus.

**Status: the instrument is built and verified; the measurement is not taken.** The
≥ 80 % gate cannot be met or missed until Naruto exports and labels real messages, so this
step is honestly *half* done, and `docs/07` still shows TC-CL-16 as the outstanding one.

What was built and how it was verified:

- `CorpusCsv` reads a corpus from a resource or a path, so the committed corpus and the
  real one go through the *same* reader. A second, slightly different reader is how an
  accuracy figure ends up measuring the reader rather than the classifier (TC-COR-01..06).
- `Accuracy` computes the figures and formats the report (TC-ACC-01..07). The arithmetic
  is covered in the ordinary suite, so a corpus is needed to get a *number*, not to know
  the instrument works.
- `accuracyTest` was run three ways: with no `-Pcorpus` it skips and the build passes;
  against the committed 43-row corpus it printed 100 % and passed; against a deliberately
  mislabelled corpus it printed 20 %, named the four bad rows by number, and **failed the
  build**. A missing file fails with `corpus not found at <path>`.
- **The report never prints a message body, an address or an extracted code** (TC-ACC-04).
  `docs/06` originally asked for "the misclassified rows" and `docs/07` §4 has the result
  pasted into a pull request, which would have put anonymised real content somewhere
  public; rows are identified by number, sender kind, expected, actual and reason instead.
  Both rules are satisfied rather than traded off.

## Phase 1: Messaging core (~5 to 6 weeks)

### 1.1 Default role and onboarding (`feature:onboarding`, `core:telephony`) — **implemented 2026-12-03, one check outstanding**
- Manifest with the four required components (stubs that log), `RoleManager` request, read-only mode, `DefaultSmsChangedReceiver`.
- **Done when:** app appears in Settings → Default apps → SMS on an API 26 and an API 36 emulator; TC-ROLE-* pass.

**Implemented out of order, before 0.2 and 0.3.** The step order in this file is
a dependency order, and 1.1 has no dependency on the classifier: nothing in it
classifies anything, and step 1.3 — the first step that needs a classification —
says itself that classification can be a stub returning PERSONAL. 1.1 touches
`core:telephony`, `feature:onboarding`, `core:designsystem`, `app` and one new
interface in `core:domain`; 0.2 touches `core:model` and `core:classifier`, and
0.3 is Python under `tools/`. Disjoint. Doing it early buys the thing that gates
all of phase 1: finding out whether the app really is offered as the default SMS
app on a device, which is the one risk in phase 1 that cannot be unit-tested.

What shipped, and where it differs from the design:

- Four role components as logging stubs in `core:telephony`
  (`SmsDeliverReceiver`, `MmsWapPushReceiver`, `HeadlessSmsSendService`) and
  `app` (`MainActivity` with `SENDTO` on `sms`/`smsto`/`mms`/`mmsto`), all
  declared in the app manifest — see `02-architecture.md` §3.1 for why in one
  file. Receivers already take `goAsync()`, so step 1.3 changes their bodies and
  not their shape.
- `DefaultSmsAppRepository` (interface, `core:domain`) +
  `PlatformDefaultSmsAppRepository` (`core:telephony`): the API-level split in
  FR-M1 in one place. The interface has to be in `core:domain` because that is
  the only module both `core:telephony` and `feature:onboarding` may see
  (`03-code-structure.md` §1).
- `feature:onboarding`: `OnboardingScreen` / `Route` / `ViewModel` / `UiState`
  plus a `ReadOnlyBanner`, and read-only mode (FR-M13).
- `AppContainer` + `SmsOrganizerApp`, with exactly one dependency in it
  (ADR-0003). The rest of the graph arrives with the steps that need it.
- A minimal `SmsOrganizerTheme` in `core:designsystem` — Material 3, dynamic
  colour, dark theme — because 1.1 is the first step with a screen to render.
  Brand colours, typography and shared components still belong to 1.2.
- Permissions in the app manifest, each justified in a comment: `RECEIVE_SMS`,
  `RECEIVE_MMS`, `RECEIVE_WAP_PUSH`, `READ_SMS`, `SEND_SMS`. No `INTERNET`
  (NFR-1), asserted by TC-ROLE-04. `POST_NOTIFICATIONS`, `READ_CONTACTS` and
  `READ_PHONE_STATE` are deliberately left to the steps that first use them
  (1.3, 1.2, 1.4), so the list never claims access the code does not exercise.
- **Deviation from `08-debugging.md` §5:** that section puts the one `Log`
  wrapper in `core:model`, which cannot work — `core:model` is a pure JVM module
  (`03-code-structure.md` §1) and `android.util.Log` is Android, so a wrapper
  over it does not compile there. Step 1.1 uses an `internal TelephonyLog` in
  `core:telephony` with the same `SmsOrg/<Component>` tags. The shared logger
  needs a home that both JVM and Android modules can use (an interface in
  `core:model` with an Android implementation elsewhere is the obvious shape);
  deciding that belongs with step 1.3, which is the first step that really logs.
  `08-debugging.md` §5 is left alone until then rather than rewritten twice.
- `<uses-feature android:name="android.hardware.telephony" android:required="false" />`
  in the app manifest. The SMS permissions imply telephony hardware, and without
  the tag Android treats it as *required*. `required="false"` matches what the UI
  already does on a device with no SMS role: stay in read-only mode and say so.
  Android Lint's `PermissionImpliesUnsupportedChromeOsHardware` found this gap.
- **No `@Preview` composables.** detekt's `UnusedPrivateMember` (on, by
  `config/detekt/detekt.yml`) flags every one of them, and the fix is a shared
  config change -- `ignoreAnnotated: ['Preview']`, next to the `Composable`
  exemptions already there -- which belongs to the step that first wants
  previews, most likely 1.2 with the design system and the Roborazzi baselines
  (`07-testing.md` §3.12). Not worked around with per-function suppressions.
- `.editorconfig` added, with one property:
  `ktlint_function_naming_ignore_when_annotated_with = Composable`. detekt
  already exempts `@Composable` from `FunctionNaming`; ktlint has no such
  default, so without it every Composable in the project is an uncorrectable
  style violation. Phase 0.1 had no Composables, so 1.1 is where it first bit.
- **Robolectric** (4.17) added to the catalog, so TC-ROLE-01 runs in CI on every
  push instead of only on an emulator. The Android convention plugin now also
  passes `--add-opens=java.base/java.io` and
  `--add-exports=java.base/jdk.internal.access` to unit tests, without which
  every Robolectric test configured for API 36 dies in test-environment setup. `07-testing.md` §3.5 records which
  TC-ROLE tests run where, and which level each runs at.
- **TC-ROLE-02/03 have now run.** Both passed on 2026-12-03, twice in a row, on
  a headless API 30 `aosp_atd` x86_64 emulator, together with the *Done when*
  check that the app is offered in Settings → Default apps → SMS app, where it
  appears as "SMS Organizer" alongside `com.android.fakesystemapp`.

  Two bugs in the test had to be fixed first, both of which only a real device
  could show; `07-testing.md` §3.5 records the second and what the tests assert
  now instead.

  1. `cmd role get-role-holders`, used to remember and restore the previous role
     holder, **does not exist** — `cmd role` can add, remove and clear holders
     and nothing else. It returned the string `Unknown command:
     get-role-holders`, which passed the test's `startsWith("Error")` guard and
     was then handed to `cmd role add-role-holder` as a package name. The holder
     is now read out of `dumpsys role`, which is the only reader there is:
     `settings get secure sms_default_application` is the pre-Q mechanism and
     reads `null` on API 29+ even while a holder is set, and
     `RoleManager.getRoleHolders` is a `@SystemApi` that will not compile.
  2. Losing the role kills the app process, and with it the test.

- **API 36 checked by the instrumented tests.** TC-ROLE-02/03 pass there too, so
  both ends of the supported range have now run on a device: API 26 by the manual
  check above, API 36 by the instrumented tests, API 30 by both. API 36 found a
  third bug the other two could not: `dumpsys role` puts `fallback_enabled=true`
  between `name=` and `holders=` on Android 16, and the parse required them to be
  adjacent, so the role read returned null and both tests failed. The regex now
  tolerates intervening property lines while stopping at the block's closing
  brace -- without that bound, a release omitting `holders=` would report the
  next role's holder as the SMS role's. This is exactly the failure a review of
  the previous commit predicted, and it surfaced as a loud failure rather than a
  silent pass only because of the assertion added in response to it.

  **Still outstanding, and the only thing left in *Done when*:** the Settings →
  Default apps check on API 36. The ATD images carry no Settings app, so it
  cannot be run on the image the tests use; it was done on the API 26 `default`
  image, which does have one.

  There is decent indirect evidence for API 36 already, short of the literal UI
  check: a role cannot be granted to an app that does not qualify for it, and
  TC-ROLE-02 asserts on API 36 that our package *became* the SMS role holder, so
  the platform does regard the app as a qualifying SMS handler there. TC-ROLE-01
  separately resolves all four required components on API 36. Whether that
  substitutes for seeing the app in the picker is a judgement call, not something
  the tests settle, so the step stays open until it is either accepted or checked
  on hardware.

  Raising a non-ATD API 36 image to check it directly was tried twice and does
  not work in a container without KVM. Android 16 does not stay up under software
  emulation: `system-images;android-36;default;x86_64` reaches a healthy window
  of a few seconds (181 packages, `service check activity` found, Settings
  present) and then loses `system_server` -- `Service activity: not found`,
  `Can't find service: settings`, `pm list packages` empty, `uiautomator dump`
  silent, `adb install` failing without a message. Scripting the check to fire
  the instant the device reported healthy still lost the race. The API 36
  instrumented run that did pass took 3m28s and evidently fitted inside such a
  window, which makes it lucky rather than repeatable here.

  So this check wants hardware: an emulator on a machine with KVM, or the phone
  the app is being built for, where it is ten seconds of Settings → Default apps
  → SMS app. It is not worth more container time.

  **Raising the emulator on a machine with no KVM**, since this is not obvious
  and cost most of the time here: `aosp_atd` images are the lightest, and the
  emulator refuses software rendering unless asked in its own words —
  `ANDROID_I_WANT_MY_TCG=yes` with `-accel off -no-window -no-audio
  -no-boot-anim -gpu swiftshader_indirect`. `-accel off` alone fails with
  `Software CPU emulation (-accel off) is not supported`.

  Boot takes about three minutes on API 30 and ten on API 36, and **`sys.boot_completed`
  is not a usable ready signal** on the slower image: with it already `1`, API 36
  returned zero packages from `pm list packages` and its activity manager was
  still throwing binder exceptions, which made a Gradle run report
  `Process crashed` and another report `No compatible devices` for a device adb
  listed. Gate on the package manager answering and `service check activity`
  returning `found` instead. `cmd activity --help` is not a health probe -- it
  exits non-zero on a healthy device.

  **Manual check of the permission contract**, which the automated tests
  deliberately no longer make (`07-testing.md` §3.5). Two preconditions, or the
  table cannot be reproduced: install *without* `adb install -g` (which is how
  AGP installs the app under test — it passes `-g` only to the test APK), and
  start from a fresh install on a device where TC-ROLE-02/03 have not run, since
  those tests pin the permissions and never unpin them:

  | State | `RECEIVE_SMS` | `READ_SMS` | Permission flags |
  |---|---|---|---|
  | installed, no role | false | false | — |
  | after `cmd role add-role-holder` | **true** | **true** | `GRANTED_BY_ROLE` |
  | after `cmd role remove-role-holder` | **false** | **false** | — |

  So FR-M1's premise holds on a real system: the app is handed the SMS
  permissions with the role and loses them with it, without ever asking. The
  `GRANTED_BY_ROLE` flag is what drives the revocation, and pinning the
  permissions before the role is taken is what lets the tests survive it.

- **API 26 checked, on a real device for the first time.** The app is offered in
  Settings → Default apps → SMS app as "SMS Organizer" next to "Messaging", and
  both sides of the FR-M1 pre-Q branch behave as designed: with another app
  default the screen shows "Read-only mode" and "Set as default SMS app", and
  with `sms_default_application` pointing at us it shows "This is your default
  SMS app." and drops the banner. That path is `getDefaultSmsPackage` with no
  role framework at all, and until now only Robolectric (TC-ROLE-06) had run it.

### 1.2 Reading conversations and threads (`core:data`, `feature:inbox`, `feature:conversation`)
- `TelephonySmsDataSource` (SMS only), `ContactRepository`, `ObserveConversations`, `ObserveMessages`.
- Inbox list (no tabs yet), conversation screen with bubbles, date separators, SIM badge.
- **Done when:** existing inbox of the emulator (seeded via test fixtures) shows correctly; TC-READ-* pass; 10,000 seeded messages scroll at 60 fps (Macrobenchmark).

**Split into four steps, one per PR**, the way 0.2 and 0.3 were. The step as
written is a data layer, two screens and a benchmark, and the design system has
to grow before the screens can use it:

| Step | Scope | Tests | Status |
|---|---|---|---|
| 1.2a | Reading data layer: `Conversation`/`Message`/`Contact` in `core:model`, `MessageRepository` and `ContactRepository` in `core:domain`, `TelephonyMessageRepository` and `PhoneLookupContactRepository` (with its cache) in `core:data`, and the `READ_CONTACTS` declaration step 1.1 deferred to here | Robolectric against seeded fake Telephony and Contacts providers | **implemented 2026-12-04** |
| 1.2b | Inbox screen, and the design-system growth it needs: real components, the detekt `Preview` exemption and the Roborazzi harness 1.1 deferred | TC-READ-01..04, TC-UI-01, TC-UI-03 | **implemented 2026-12-04** |
| 1.2c | Conversation screen: bubbles, date separators, and the navigation graph the inbox needed a destination for. The SIM badge moves to 1.4 -- see below | TC-UI-02 | **implemented 2026-12-04** |
| 1.2d | Macrobenchmark: 10,000 messages at 60 fps. The 10,000 are generated in memory in a `benchmark` build type, not seeded into the device's provider -- ADR-0006 | TC-PERF-01/02 | implemented, measured 2026-12-04 |

The design system is deliberately **not** its own first step. `core:designsystem`
holds "colours, typography, shared components" (`03-code-structure.md` §1), but
the docs specify only Material 3, dynamic colour and a dark theme
(`10-best-practices.md` §5.1) plus the accessibility floor in NFR-7 -- no brand
palette, no component inventory. Building one before a screen needs it would be
inventing a design and guessing at components. `SmsOrganizerTheme` already says
the components arrive "with the inbox ... the first step that has a design to
hold them to", so they arrive in 1.2b.

Two naming notes, so the next reader does not think the docs disagree with the
code. This file calls the use cases `ObserveConversations` and `ObserveMessages`;
`02-architecture.md` §3.2 calls them `ObserveInbox(category)` and
`ObserveConversation(threadId)`, and `03-code-structure.md` §3.1 uses
`observeConversations()`/`observeMessages(threadId)` as the *repository* methods.
The repository methods take the §3.1 names and the use cases take the §3.2 names,
because §3.2 describes what they do -- `ObserveInbox` combines conversations with
labels and contacts, which is more than the repository's method. The use cases
themselves wait for 1.2b: there is nothing to combine until there is a screen,
and labels do not exist before 2.1.

`MessageRepository` in §3.1 is also declared there in full, with the write
methods for sending and receiving. 1.2a implements the two read methods only.
The rest arrive with the steps that implement them (1.3 receive, 1.4 send); a
method stubbed years before its caller is a method nobody tests.

`ContactRepository` gets the same treatment: one `lookup(address)`, because the
cache and its invalidation are the implementation's business, and the change
signal the inbox will need to re-render when a number becomes a contact waits
for 1.2b, where there is a screen to re-render. Two behaviours in
`PhoneLookupContactRepository` are worth knowing about before reading it:

- **A sender with no digits is never looked up.** Every Indian promotional and
  transactional sender is a DLT header (`AX-HDFCBK-T`), which the contacts
  provider cannot hold, so the query is skipped rather than spent.
- **A refused lookup is not cached.** `READ_CONTACTS` sits outside the SMS
  permission group, so the role does not grant it and the user can revoke it
  alone. A `SecurityException` returns no contact and leaves the cache empty, so
  granting the permission later needs no restart. Hits *and* misses are cached;
  a miss is the common case in an Indian inbox and worth remembering.

#### What 1.2b actually built

`ObserveInbox` (the use case docs/02 §3.2 names), `InboxViewModel`,
`InboxScreen` with its row and empty and loading states, `ContactAvatar` in
`core:designsystem`, and the Roborazzi harness with four committed baselines.
`MainActivity` now shows the inbox when the app holds the role and onboarding
when it does not.

Three things it does **not** do, so nobody looks for them:

- **Tapping a conversation does nothing but log.** The conversation screen is
  1.2c; the row is already wired and tested, so 1.2c only supplies the
  destination.
- **A contact's photo is not shown.** The other half of FR-M14 needs an image
  loader, and Coil arrives with MMS images in 1.5. `ConversationSummary.photoUri`
  already carries it and `ObserveInbox` already resolves it.
- **The avatar shows the first letter of the sender, so every `AX-…` DLT sender
  shows `A`.** The brand letter (`H` for `AX-HDFCBK-T`) needs `SenderParser`,
  which lives in `core:classifier`; `core:domain` can see it, so the natural home
  is `ObserveInbox` when the classifier is wired into the inbox in phase 2.1.

Two decisions worth keeping:

- **`now` is a parameter of `InboxScreen`.** A screen that reads the clock
  cannot be photographed: the baseline would change at midnight. The `Clock`
  interface docs/03 §3.1 sketches arrives when something outside the UI needs
  time.
- **The canonical-addresses table is read once per inbox read, not once per
  thread.** Thread rows carry recipient *ids*; resolving them per thread is the
  N+1 that turns 200 threads into 201 IPC round trips.

#### What 1.2c actually built

`ObserveConversation` (the use case docs/02 §3.2 names), `ConversationViewModel`,
`ConversationScreen` with its bubbles, day separators, and empty and loading
states, and `SmsOrganizerNavHost` -- the type-safe navigation graph docs/03 §3.4
specifies, with the two destinations that exist. Tapping an inbox row now opens
the thread instead of logging it, and the back arrow returns to the list.

**The SIM badge this row originally listed is not here, and has moved to 1.4.**
*(Delivered in 1.4d, along with the delivered state below.)*
It needs `SimRepository` and the subscription id on a message, both of which 1.4
owns. A badge built now could only ever say "SIM 1", which is worse than no
badge: it would read as a fact about the message rather than a placeholder.
TC-UI-02 also lists a *delivered* state, which needs the delivery reports
`SmsStatusReceiver` brings in 1.4 for the same reason; the baseline covers
sent and failed today and gains delivered there (docs/07 §3.12).

Three decisions worth keeping:

- **`now` and `zone` are both parameters of `ConversationScreen`.** `now` for
  the same reason as the inbox, and `zone` because which calendar day a message
  falls in is the one thing on this screen that depends on it -- the tests pin
  it to UTC, so a day separator cannot pass in one time zone and fail in
  another.
- **A failed send stays on the user's side of the thread.** It loses the
  outgoing colour so it is findable in a long thread, but showing it on the left
  would read as a message *from* the other person.
- **No ViewModel key per thread.** Each `NavBackStackEntry` is its own
  `ViewModelStoreOwner`, so two threads opened one after the other get a
  ViewModel each without one.

#### What 1.2d actually built

A `:benchmark` module (`com.android.test`) with two scroll benchmarks, and a
`benchmark` build type of the app for it to drive. The 10,000 messages the frame
budget is stated for are **generated in memory from a fixed seed**, not seeded
into the device's SMS provider: the device this app is developed against is a
real phone with real messages in it, and writing 10,000 fabrications there, then
deleting them again by a marker, is a destructive operation with no undo.
ADR-0006 has the full reasoning and the three things that keep the generator out
of every shipping APK.

**The budget holds.** Run on a Pixel 9 Pro (Android 17) on 2026-12-04:
`frameOverrunMs` is negative at every percentile including P99, so flinging
10,000 items missed no frame deadline at all, with CPU work at 7 ms at P99
against a 16.7 ms budget. Full figures and their caveats are in docs/07 §3.23.
Two of those caveats matter enough to repeat: it is a **60 Hz** result, which is
the rate this plan states the budget for but not the 120 Hz the same phone can
run; and TC-PERF-02 wants one re-run, because the conversation generator was
corrected after the measurement (it had been cycling seven senders through the
messages of a single thread -- the app titled the screen with all seven, which
was correct behaviour on absurd data). TC-PERF-01 is unaffected.

Running it needs a phone on USB. An emulator's frame timings measure the host
machine rather than a phone, so there is no CI job for this; what CI does
instead is build both APKs, resolve what the run would install
(`--dry-run`, which catches the build-type fallback bug that broke the first
real run) and check both APKs are signed.

Two things it deliberately does not measure, so nobody reads more into a green
run than is there:

- **The provider read path.** These benchmarks measure Compose layout,
  recomposition and scrolling. The cost of querying the provider and resolving
  10,000 canonical addresses is not in them; TC-READ-01..04 cover that path's
  correctness, and nothing covers its speed under load yet.
- **Cold start.** It would be measured on a build that skips the first provider
  query, so the number would flatter the app. docs/08 §9 now says so instead of
  implying this module covers it.

### 1.3 Receiving SMS + notifications (`core:telephony`, `core:notifications`)
- `SmsDeliverReceiver` → `ProcessIncomingSms`, multipart join, de-duplication, notification channels, Mark read action.
- **Done when:** `adb emu sms send` messages appear within 1 s with notification; TC-RX-01..06 pass; app killed → still receives.

Split into sub-steps for the same reason 1.2 was: four PRs that can each be read
in one sitting, in an order where every one of them is shippable on its own.

| Step | What | Tests | Status |
|---|---|---|---|
| 1.3a | Provider writes: `IncomingSms` and `StoredMessage` in `core:model`, `insertIncoming` with the §4.1 de-duplication and `markThreadRead` on `MessageRepository`, and the `TelephonySmsDataSource` that §3.3 always specified | TC-UC-03, provider half | **implemented 2026-12-04** |
| 1.3b | `ProcessIncomingSms` and the `Notifier` interface it calls | TC-UC-01..03 | **implemented 2026-12-04** |
| 1.3c | `core:notifications`: the five channels, `MessagingStyle`, the Mark read action | TC-RX-06 | **implemented 2026-12-05** |
| 1.3d | `SmsDeliverReceiver` for real: PDUs, multipart join, `goAsync`, and the wiring that makes a received SMS appear | TC-RX-01..05 | **implemented 2026-12-05**; TC-RX-01..05 queued in docs/07 §7 |

Three places where this step does not do what the lines above say, decided
before writing any of it:

- **The Reply action moves to 1.4.** A `RemoteInput` reply has to *send*, and
  sending is 1.4: `SendMessage`, `SmsSender` and the status `PendingIntent`s.
  Shipping a Reply button that cannot send would be worse than shipping none, so
  1.3c ships Mark read and 1.4 adds Reply beside it.
- **The classifier is the real one, not the stub this plan allowed.** "Classification
  can be a stub returning PERSONAL" was written when there was no classifier;
  there has been one since 0.2c, with TC-CL-01..17 and an accuracy gate behind
  it. And the step cannot meet its own exit criteria without it: TC-RX-06 is
  "promotional message → notification is silent", which is a question about the
  channel a verdict picks. So 1.3b classifies for real.
- **But the verdict is not persisted,** because there is nowhere to put it until
  2.1 builds the encrypted database and `LabelRepository`. It picks a channel and
  is then forgotten. The tabs, the unread counts and "Why this category?" still
  arrive with 2.2, and `senderOverride` is always null until 2.1 -- so a message
  from a sender the user has moved is notified on the category the rules give it,
  not the one the user chose. TC-UC-04 (blocked sender) needs the same table and
  waits with it.
- **TC-RX-07 (Copy OTP) is already 2.3** (done in 2.3a) in this plan, with the rest of the OTP
  actions. 1.3 routes an OTP message to the `otp` channel; the action on it is
  2.3's.

Two more, decided while building 1.3c:

- **`POST_NOTIFICATIONS` is both declared and requested here.** Declaring it is
  what §1.1 left to this step. Requesting it had to come too: Android 13+ drops
  every notification until it is granted, with no exception and nothing in the
  log, so a declared-but-never-requested permission would make TC-RX-01 fail in
  a way that looks exactly like a broken receive path. It is requested once the
  app holds the SMS role, which is the order docs/02 §4.3 sets out.
  `READ_CONTACTS` and `READ_PHONE_STATE`, which that flow groups with it, still
  belong to their own steps.
- **Tapping the notification does nothing yet.** Opening the conversation needs
  a deep link into the nav graph, and that is navigation work in `:app` and
  `feature:conversation`, not notification work. 1.3d owns the wiring step and
  takes it. Until then the notification shows and its Mark read action works.
  *(Done in 1.3d -- as an explicit intent at `MainActivity` rather than a URI
  deep link, because a deep link means an exported `<intent-filter>` any app on
  the phone could fire to choose which of the user's conversations is on screen.
  ADR-0007.)*

And one thing 1.3d has to pick up, found while reading docs/10 for this step:

- **Nothing marks `seen=1` after notifying.** docs/10 §4 requires it, so that
  some Android versions do not show their own "new message" notification beside
  ours. 1.3a inserts with `seen=0` and `markThreadRead` sets both flags, so the
  piece that is missing is a `seen`-only write after the notification is posted.
  It belongs in 1.3d, where `ProcessIncomingSms` is wired to the receiver and
  the whole path can be tested end to end on a device -- in 1.3c it would be a
  data-layer write with nothing exercising it.

  *(Done in 1.3d: `MessageRepository.markSeen`, written after the notification
  is posted and reported rather than thrown if it fails -- the flag is worth
  less than the message.)*

And three decided while building 1.3d:

- **A manifest receiver cannot be given anything.** Android instantiates it
  reflectively, with no arguments, so it has to reach the graph through the
  `Application` -- and `core:telephony` may depend on `core:model` and
  `core:domain` and nothing else (docs/03 §1), so it cannot name
  `SmsOrganizerApp`. The dependency is inverted instead: `core:telephony`
  declares `SmsReceiveHost`, `:app` implements it, and the receiver casts
  `applicationContext` to it. `core:notifications` already does the same thing
  with `NotificationActionHost`.
- **The PDU parsing is tested on the JVM, not only on a phone.** Robolectric has
  no shadow for `SmsMessage`, so `getMessagesFromIntent` runs the framework's own
  GSM decoder: a test can hand the receiver the same bytes a phone would. That is
  what makes TC-RX-02's multipart join -- the most error-prone part of this step
  -- testable in CI rather than only by sending a 500-character SMS by hand. It
  does not replace TC-RX-01..05, which are about Android delivering the broadcast
  at all, in Doze and with the process dead.
- **`MainActivity` becomes `singleTop`.** Required by the notification tap, and
  it changes `SENDTO` too: a `SENDTO` arriving while the app is in the foreground
  now reaches `onNewIntent` instead of starting a second copy of the activity.
  1.4 has to handle it there when it builds the composer; today it is logged and
  ignored either way.

### 1.4 Sending SMS + status + dual SIM
- `SendMessage`, `SmsSender`, `SmsStatusReceiver`, `SimRepository`, SIM picker in composer, failed-message retry, `HeadlessSmsSendService`, `SENDTO` handling, and the notification Reply 1.3c deferred to here.
- **Done when:** TC-TX-* pass on emulator; manual test on Naruto's phone with both SIMs.

Split for the same reason 1.2 and 1.3 were: PRs that can each be read in one
sitting, in an order where every one of them is shippable on its own.

| Step | What | Tests | Status |
|---|---|---|---|
| 1.4a | Provider writes for sending: `OutgoingSms` and `SendOutcome` in `core:model`, `insertOutgoing` and `recordSendOutcome` on `MessageRepository`, and the `TelephonySmsDataSource` half of both | TC-TX-01/02/03, provider half | **implemented 2026-12-05** |
| 1.4b | `SmsSender` (wraps `SmsManager` per subscription: divide, send multipart, attach the status `PendingIntent`s) and `SendMessage` (validate, insert to the outbox, send) | TC-TX-03, TC-TX-04 unit half | **implemented 2026-12-05** |
| 1.4c | `SmsStatusReceiver`: per-part sent and delivered results, the request-code scheme, `SENT`/`FAILED` with `error_code`, the `send_failed` notification, and `RetrySend` | TC-TX-02 | **implemented 2026-12-05** |
| 1.4d | `SimRepository` and sending from the conversation screen, with the SIM picker -- and the SIM badge and delivered state 1.2c deferred to here | TC-TX-04 | **implemented 2026-12-05** |
| 1.4e | `feature:compose`: the new-message screen, `SENDTO`/`SEND` pre-fill, and `HeadlessSmsSendService` | TC-TX-05, TC-TX-06 | **implemented 2026-12-05** |
| 1.4f | The `RemoteInput` Reply action on a conversation notification, which 1.3c deferred to 1.4 | TC-RX-08 | **implemented 2026-12-05** |

Two things this step cannot do as written, decided before starting it:

- **"Remember the last SIM per conversation" (FR-M4) cannot land in 1.4.** It
  needs somewhere to persist a per-thread choice, and the app has no store until
  `core:datastore` (1.8) or the encrypted database (2.1). The SIM picker in 1.4d
  defaults to the SIM the thread's last message used, which is readable straight
  from `sub_id` on that row and is the right answer in almost every case; the
  remembered-choice half moves to **1.8**. The difference shows only where the
  user deliberately replies on the other SIM and then comes back later.
- **Sending MMS is not here and is not v1** (FR-M5: receiving only, sending is
  v1.1), so a message too long for SMS stays a multipart SMS rather than becoming
  an MMS the way some phones' stock apps do. That is the documented behaviour,
  not a gap.

Decided while building 1.4b:

- **Nothing is wired into `AppContainer` yet, on purpose.** `SmsSender` needs the
  two status `PendingIntent`s, and the receiver that answers them -- with the
  request-code scheme that keeps one part's result from overwriting another's --
  is 1.4c. Rather than point them at a component that does not exist, the sender
  takes them as constructor parameters, the same way `SystemNotifier` takes
  `conversationIntent`. 1.4c supplies the real ones and adds the graph wiring;
  nothing calls `SendMessage` until the conversation screen does in 1.4d, so no
  user-facing behaviour is waiting on that.
- **Delivery reports are always requested.** docs/02 §4.2 writes the delivered
  step as "if report requested", which implies a user preference, and there is
  nowhere to keep one until `core:datastore` (1.8). Asking for the report always
  is the behaviour FR-M3 and FR-M20 describe; making it optional moves to **1.8**
  with the rest of the settings.
- **Getting hold of an `SmsManager` is an API-level split**, the second one in
  `core:telephony` after `PlatformDefaultSmsAppRepository`'s. Android 12
  registered `SmsManager` as a system service and added
  `createForSubscriptionId`; below that the only way in is the deprecated
  `getDefault` / `getSmsManagerForSubscriptionId` pair. The first version used
  the modern call unguarded, which lint caught -- it compiles and then throws
  `NoSuchMethodError` on every phone below Android 12, half the range NFR-6
  commits to. Both sender tests now run on API 26 and 36.
- **A blank body or recipient is refused by `SendMessage`, not by the sender.**
  Android divides an empty body into zero parts, so a row would be written that
  no status report could ever arrive about, and the bubble would sit on "sending"
  for ever. The conversation screen keeps its send button disabled anyway, but
  `HeadlessSmsSendService` (1.4e) is handed its text by whichever app drew the
  call screen, so the guard has a real caller.

Decided while building 1.4c:

- **Aggregating the parts is a `WHERE` clause, not a counter.** "All parts OK
  then SENT" needs to know when the last part has reported, and the obvious
  reading of that is state: count the parts, remember the failures. But a status
  report is a broadcast delivered to a process the system may have started for
  it alone and may kill straight after, so any count can be lost between two
  parts -- and a message stranded at `OUTBOX` never recovers, because nothing
  will ever report on it again. So a failure is written unconditionally and a
  success is written `WHERE _id = ? AND type != 5`, in one statement with no
  read-modify-write window. Every interleaving of two parts then ends at the
  same row state, and `RecordSendStatus` keeps nothing at all.
- **`SendOutcome.Sending` is what makes that guard safe.** A message that failed
  could otherwise never be marked sent again. `RetrySend` writes it -- back to
  `OUTBOX`, `error_code` cleared -- *before* it asks the radio, because a report
  arriving while the row still read FAILED would be dropped by the guard and the
  bubble would stay failed after a retry that worked.
- **The delivery report's `PendingIntent` has to be mutable** (ADR-0008). The
  delivered-or-not answer is a raw status-report PDU the platform attaches
  through the fill-in intent, and `FLAG_IMMUTABLE` makes the platform's fill-in a
  no-op -- so docs/02 §4.2's "all `PendingIntent`s are `FLAG_IMMUTABLE`" would
  have reported every delivery report, failures included, as a success. Found by
  reading what `FLAG_IMMUTABLE` actually does, not by a test: a test builds the
  intent with the extra already on it, so it cannot see this at all. Corrected in
  docs/02 §4.2.
- **The part index is in the `PendingIntent`'s data URI, not in an extra.**
  `Intent.filterEquals` -- which is what decides whether two `PendingIntent`s are
  one -- ignores extras, so two parts differing only in an extra would share a
  `PendingIntent` and part 1's result would be recorded as part 0's. The URI is
  `smsorganizer://send-status/{kind}/{messageId}/{partIndex}` and the request
  code is that string's `hashCode`, which docs/02 §4.2's "derived from `smsId`
  and part index" is satisfied by and which `String.hashCode` makes stable across
  processes.
- **The send-failure notification is tagged, not just numbered.** It is keyed on
  the message, and the per-conversation notifications are keyed on the thread;
  `_id` and `thread_id` are both SQLite rowids counted from 1, so message 42 and
  thread 42 both exist on any phone. Android keys a notification on (tag, id), so
  these go under a `send_failed` tag and the two id spaces stop colliding.
- **`Retry` only retries a message that failed.** The notification can sit in the
  shade long after the retry behind it succeeded, and Retry can be tapped twice.
  Without the check either one puts a second copy of the message on the
  recipient's phone.
- **The sending graph is wired now**, which 1.4b deliberately left undone because
  the receiver answering the status `PendingIntent`s did not exist yet.
  `AppContainer` holds `sendMessage`, `recordSendStatus` and `retrySend`, and
  `SmsOrganizerApp` implements `SmsStatusHost` as well as the two hosts it
  already did. Nothing calls `sendMessage` until the conversation screen does in
  1.4d.
- **CI caught what the local gate could not see.** `MessageRepository` gained
  `message(messageId)`, and `BenchmarkMessageRepository` in the `benchmark`
  source set implements that interface too -- but
  `testDebugUnitTest ... lintDebug` compiles no `benchmark` variant, so the
  local run was green and `:app:compileBenchmarkKotlin` failed in CI. docs/07 §5
  now lists what CI really runs, after years of describing a `check` job that
  was never built, with the commands to run before pushing. Adding a method to a
  repository interface is the change most likely to hit this, because ADR-0006
  gives every repository a second implementation only that variant can see.
- **One refactor lint forced back.** Two posts now need the POST_NOTIFICATIONS
  check, and extracting it into one helper made lint report every `notify` as
  unguarded: `MissingPermission` reads one function at a time. The four lines are
  duplicated on purpose, with a comment saying so -- the static check is worth
  more than the duplication, and a silently dropped notification is exactly the
  failure docs/08 §7 describes.

Decided while building 1.4d:

- **`SimRepository` is a `suspend` read, not a `Flow`.** Every other repository
  in docs/03 §3.1 observes, because what it reads changes while a screen is
  open. A SIM does not: changing one means opening the tray, which cycles the
  modem and takes the user out of the app. So the conversation screen reads the
  list when it opens, and the API-level split in how
  `SubscriptionManager`'s change listener is registered (an `Executor` overload
  from API 30, the calling thread's `Looper` below it) is not carried for a case
  that cannot happen while the screen is there.
- **`READ_PHONE_STATE` is declared twice, deliberately.** The app manifest is
  the one reviewable list of what this app asks for, with a justification
  against each line (docs/10 §2.3), so it is declared there. `core:telephony`
  declares it too, in a library manifest of its own -- the first one in the
  project -- because that is the module that makes the call, and without it
  lint reports `MissingPermission` on a requirement that really is met. The
  merge makes the two one entry.
- **The permission request became the group docs/02 §4.3 always described.**
  1.3c shipped `RequestNotificationPermission`, asking for one of the three that
  flow lists. 1.4d needs `READ_PHONE_STATE` asked for too -- declared but never
  requested means the picker and the badge quietly never appear, with no crash
  and nothing in the log -- and two composables each asking for one permission
  would interrupt the user twice. It is now `RequestRuntimePermissions`, asking
  for all three in one sequence. That also closes a gap: `READ_CONTACTS` was
  declared in 1.2a and had never been requested at all, so contact names only
  ever appeared for a user who had granted it in Settings by hand.
- **The chosen SIM is state, not something derived from the thread.** FR-M4's
  default is the SIM the thread's newest message used, which is readable from
  `sub_id` -- but recomputing it on every emission undoes the user's choice the
  moment any message arrives, including the one they just sent and including an
  incoming one on the other SIM. So the ViewModel combines the thread with a
  remembered choice, and the choice wins while the screen is open. Persisting it
  across visits is still 1.8.
- **A SIM the phone no longer has falls back to the first one.** A thread whose
  last message came on a SIM that has since been swapped out, and a thread from
  when the phone was single-SIM (`sub_id` -1), both name a subscription that is
  not in the list. A picker that offers a choice has to be showing one of the
  options, so the first SIM is the answer rather than "none".
- **`Message` gained `delivery`, because a bubble cannot read `status` through
  `type`.** 1.4a's `SendOutcome` already kept "did it leave" and "did it arrive"
  apart on the way in; the read path had only ever carried the first. The column
  is read by **range** rather than by equality -- it holds a TP-Status and
  `STATUS_COMPLETE` is the first value of a range, not the only one -- and a
  **null** column has to read as "nothing known", because `Cursor.getInt` on a
  null returns 0 and 0 is `STATUS_COMPLETE`. Without that line, every message in
  the inbox would have said "Delivered".
- **A failed delivery is not a failed send, and the screen says so.** "Not
  delivered" is drawn where "Not sent" would be but in the sent bubble's own
  colour, and it offers no Retry: the message did leave this phone, so retrying
  it puts a second copy on the recipient's phone for a report their network
  merely never confirmed.
- **The bubble's second line was failing the contrast floor, and had been since
  1.2c.** The time is `labelSmall` -- 11sp, body text for NFR-7's 4.5:1 -- drawn
  at 70% of the bubble's text colour, which measures **3.54:1 in light and
  3.57:1 in dark** on a received bubble. The SIM badge this step adds sits on
  the same line in the same style, so the alpha moved to 0.9, where the worst of
  the six pairings is 4.77:1 (docs/07 §3.12). Found by measuring the new
  pairings rather than by anything failing.
- **At font scale 2.0 that line has to flow.** Three labels in a `Row` inside a
  bubble of bounded width broke the time itself in half -- "12:32 P / M". A
  `FlowRow` wraps whole labels. The screenshot baseline is what showed it;
  nothing clipped either way.
- **The Retry sits outside the bubble, not in it.** The bubble replaces its
  children's semantics with one description so TalkBack reads a message as one
  thing (NFR-7), and a control inside that would be unreachable. It is an icon
  button beside the failed bubble, with its own name.
- **A mutation found a guard worth keeping.** `onSend` checks `canSend` before
  doing anything, which looks like duplicated validation -- `SendMessage`
  refuses a blank body or a missing recipient anyway. Removing it broke no test.
  It is not duplication: the draft is cleared on the way past, so without the
  guard a send that could never happen throws the user's words away. The test
  that says so is now there (docs/07 §3.8).

Decided while building 1.4e:

- **The composer moved to `core:designsystem`.** Two screens compose a message
  now, and a feature may not import another feature (docs/03 §1), so the bar --
  the SIM picker, the box and the button -- is a shared component and the
  `simLabel` that names a SIM went with it. The alternative was the picker
  written twice, drifting apart. `core:designsystem` may now depend on
  `core:model`, which is the one boundary this step changes: the module exists
  to hold shared components, and a component that takes a `Sim` is less
  trouble than a shape of its own that every screen has to map to.
- **The move is pixel-identical, and the baselines prove it.** Nothing about
  the conversation screen changed except where the file lives, so its four
  Roborazzi baselines still verify untouched. That is the check that the move
  was a move.
- **One intent parser for all three actions.** `SENDTO`, `SEND` and
  `RESPOND_VIA_MESSAGE` differ only in who sends them, so
  `ComposeRequestFromIntent` reads all three. Two readers would mean two places
  to get the opaque-URI handling wrong, and the quick reply is the one whose
  failures a user cannot see.
- **`smsto:` is an opaque URI, and that breaks the obvious code twice.**
  `Uri.getQueryParameter("body")` does not return null on one, it **throws**
  `UnsupportedOperationException` -- so a composer written that way crashes on
  the first `SENDTO` carrying a body. And `schemeSpecificPart` hands back a
  *decoded* string, so a `%26` is already a `&` before the query is split on
  `&`: a body of "tea & biscuits" arrived as "tea". The parser reads the
  **encoded** part and decodes last, once, for both halves. Both traps have a
  test of their own, because both compile and look right.
- **The `SEND` filter is a second `<intent-filter>`, not another action on the
  first.** A filter matches only when its action *and* its data match, and a
  `SEND` of `text/plain` carries a MIME type and no `sms:` URI. Folded into the
  `SENDTO` filter, it would have matched nothing anybody sends, and the app
  would simply never have appeared in the Share sheet -- with nothing to see in
  a log. `DefaultSmsRoleManifestTest` resolves it.
- **A quick reply goes out on the platform's default SIM.** The call screen has
  no picker and the `RESPOND_VIA_MESSAGE` intent names no subscription. There
  is a `SubscriptionManager` extra that some builds put on *incoming* SMS
  broadcasts, which `IncomingSmsFromIntent` reads, but nothing documents it
  here -- and guessing would bill the user for a SIM they did not choose. So
  `Message.UNKNOWN_SUBSCRIPTION`, and the platform decides.
- **The service stops itself inside the coroutine, not after launching it.**
  Android keeps the process alive for a started service, so a start that never
  stops leaks the process; stopping before the binder call to the radio has
  been made invites Android to reclaim it with the row written and nothing
  sent. Both exits are tested, and they are different exits: an intent carrying
  nothing never reaches the send at all, which a mutation had to point out.
- **The new-message button needed the list to make room for it.** The floating
  button covers the last conversation's timestamp, and a list that exactly
  fills the screen has nothing to scroll, so the row would be unreadable for
  good. The inbox list now carries bottom padding the height of the button and
  its margins. Caught by looking at the re-recorded baseline, not by a test.
- **Two mutations were left uncaught on purpose.** `sendMessage(...)?.threadId`
  cannot see a null here -- `ComposeUiState.canSend` is the exact complement of
  `SendMessage`'s own guard -- so the null branch is unreachable from this
  screen, and the `?.` is only how a nullable return is handled without a `!!`
  (docs/03 §4). And in `ComposeRoute`, clearing the one-shot event before or
  after navigating makes no difference: nothing between them suspends. Writing
  a test for either would be writing a test that asserts nothing.
- **Reply moved to its own step, 1.4f.** 1.3c deferred the `RemoteInput` Reply
  action to "1.4", and 1.4's own scope line never listed it. It is a
  notification action, a receiver path and a send, which is a sitting of its
  own -- and 1.4e is already a module, a screen, an intent parser and a
  service. Splitting it is what keeps the promise rather than quietly dropping
  it.

What 1.4f settled, with the reasoning, since the code alone does not show it:

- **The reply's `PendingIntent` has to be mutable**, and that is the only reason
  this step is not three lines. The typed text reaches the receiver through a
  fill-in intent the platform attaches, and a fill-in on an immutable
  `PendingIntent` is silently ignored -- the same trap ADR-0008 describes for the
  delivery report, where it made every delivery read as a success. Here it would
  deliver an empty reply every time, with nothing else looking wrong. It stays
  explicit and names a receiver that is not exported, which is what makes a
  mutable one safe.
- **Who to reply to travels on the intent, and so does the SIM.** The shade has no
  recipient field and no picker. The address is on the message being replied to,
  and so is the subscription it arrived on -- so the reply leaves from the number
  the sender actually wrote to, rather than from whichever SIM the platform would
  have chosen. `HeadlessSmsSendService` cannot do this and does not try (docs/02
  §4.2); here the answer is sitting on the row.
- **Reply is offered on Personal only.** Same reason `MessagingStyle` is: a DLT
  header is not a conversation, and most of them are addresses no SMS can be
  delivered to. The gate is the category rather than the sender's shape, because
  `SenderParser` -- which is what actually knows a number from a header -- is in
  `core:classifier`, and `core:notifications` may depend on `core:model` and
  `core:domain` and nothing else (docs/03 §1). An odd-shaped address classified as
  personal therefore gets a reply field that cannot be delivered through; it fails
  into the thread with Retry on it, which is a better trade than widening a module
  boundary.
- **A reply takes the notification down even when the send fails.** The platform
  leaves the reply field showing "sending" until the notification is updated or
  cancelled, so there is no option of doing nothing. `ReplyToConversation` is four
  lines of ordering -- send, then mark read in a `finally` -- and exists as a use
  case rather than as code in the receiver because that ordering is the part with
  consequences and a receiver is the one place a test cannot easily reach into.
- **One gap worth naming.** A send the radio refuses outright gets no notification
  of its own: the `send_failed` notification is posted from a status report, and a
  refusal never produces one. From the shade that means the notification
  disappears and the only trace is the failed bubble in the app. It is the same
  behaviour as pressing send on any screen, and giving the reply path its own
  failure notification would need a display name, which means a contacts read in a
  broadcast receiver. Left as it is, deliberately; row 1.4f-a of docs/07 §7.2 is where
  it gets looked at on a phone.

### 1.5 MMS receive and display
- `MmsWapPushReceiver`, download via `SmsManager.downloadMultimediaMessage`, PDU parsing, persist to `content://mms`, show images/text.
- Highest-risk component. Study Fossify Messages / QKSMS MMS code first; check licences before copying (QKSMS is GPL-3.0, so do not copy its code into a non-GPL app; read it for understanding only).
- **Done when:** group MMS and image MMS from another phone display correctly; TC-MMS-* pass.

Split, for the reason 1.2, 1.3 and 1.4 were -- and in this order on purpose,
which is the one planning decision in this step worth writing down.

| Step | What | Tests | Status |
|---|---|---|---|
| 1.5a | Reading MMS: `TelephonyMmsDataSource`, `MessageKind` and attachments in `core:model`, one merged read per thread, and Mark read covering both tables | TC-READ-05 | **implemented 2026-12-05** |
| 1.5b | Showing it: a text and image bubble in the conversation screen, who sent a group message, and the inbox snippet | TC-MMS-01 and TC-MMS-02, display halves | **implemented 2026-12-05** |
| 1.5c-i | The PDU codec: WSP primitives, the notification PDU and the downloaded message with its multipart body -- all of it pure Kotlin | TC-MMS-04 | **implemented 2026-12-06** |
| 1.5c-ii | Storing one: the MMS write path across the three tables, and the receive pipeline over it -- store, classify, notify | TC-MMS-01, store half | **implemented 2026-12-07** |
| 1.5c-iii | The Android plumbing: the WAP push, `downloadMultimediaMessage` and the download result | TC-MMS-01 | **implemented 2026-12-07** |
| 1.5d-i | A row for the message that has not arrived: the `M-Notification.ind` row, the failure written on it, and the sender it lends back | TC-MMS-03, store half | **implemented 2026-12-07** |
| 1.5d-ii | "Tap to download": what the user sees of a waiting message, and asking again | TC-MMS-03, display half | **implemented 2026-12-07** |

**Reading comes before receiving**, which is the opposite of the order the step
is written in above. Two reasons, and the second is the stronger one:

- Nothing in the download path can be *checked* without reading it back. The
  download writes rows and parts to `content://mms`, and a test that asserts on
  what it wrote would be asserting on its own `ContentValues` -- the same bargain
  1.3a made before 1.3b, where the provider write path came first so the pipeline
  above it had something real to land in.
- It is worth shipping on its own. Every MMS already on the phone -- put there by
  whatever app was the default before this one -- is **invisible** today: a thread
  shows the SMS and silently drops the rest, and the inbox snippet for an
  MMS-only conversation comes from the provider's own `snippet` column and so
  looks fine, which makes the gap hard to see and easy to misread as data loss.
  1.5a alone makes those messages appear.

The receive path is still the risky part, and splitting it off means it arrives
as its own PR with its own PDU tests rather than at the end of a change that has
already touched the model, the data layer and a screen.

What 1.5a settled:

- **`MessageKind` is part of a message's identity**, not a detail of it. Both
  provider tables count `_id` from 1, so a thread can hold an SMS 42 and an MMS
  42 -- and the conversation list keys its rows on the id, where a duplicate is a
  `LazyColumn` crash on opening the thread rather than a wrong pixel. docs/04 §3
  already keyed the label table on (kind, provider_id); this is the same fact
  arriving in the model.
- **Two queries, not the provider's union view.**
  `content://mms-sms/conversations/{id}` returns SMS and MMS in one cursor, which
  looks like exactly what a merged thread read wants, but it serves only the
  columns the two tables share -- so the part table is not in it and the body of
  every MMS would be empty. The merge is in the repository instead, which is also
  the only place that can sort the two together.
- **The SMIL part is dropped.** It is the slideshow layout every phone-built MMS
  carries. Kept, it is an attachment the user cannot open *and* its markup reads
  as the body of the message.
- **A sent MMS is read from its `to` address.** The platform writes
  `insert-address-token` as the sender of our own messages, so "the from row" is
  the wrong answer for half the rows in a thread.
- **The parts of a thread are read in one query and the addresses are not.** The
  part table takes a `mid IN (...)`; the addr table has no table-wide uri in the
  provider's URI matcher, only `content://mms/{id}/addr`. So an MMS-heavy thread
  costs one extra read per message, which is the price of knowing who sent which
  message in a group thread, and is why the parts are not read the same way.
- **Mark read has to write both tables**, or a thread whose last message was a
  photo stays bold after the user has read it: the thread's unread flag is the
  provider's own, computed from both.

What 1.5b settled:

- **Coil is pinned to 3.4.0, not the newest 3.6.3.** Coil 3.5 onwards depends on
  `kotlin-stdlib` 2.4.x, whose metadata the Kotlin 2.2.10 compiler built into AGP
  9.5.3 cannot read -- the build fails at the stdlib before it reaches a line of
  our code. This is the second library to hit it (docs/09 §3 records the same
  for kotlinx-serialization), and both unpin when AGP ships Kotlin 2.4.
- **A thread is a group when more than one person has *sent* to it.** Counted
  over the inbox rows only, because our own messages carry the address they were
  sent *to*: counting every address would read a one-to-one thread that has
  followed somebody through a change of number as a group and start naming them
  over every bubble. Groups are the only place a bubble says who sent it -- in a
  one-to-one thread the title and the side the bubble is on already answer it.
- **The name is in the data, the decision is not in the screen.**
  `ConversationDetail.senderNames` is empty for a one-to-one thread, so the
  screen has one question to ask -- is there a name for this address? -- and the
  rule it answers with lives in `ObserveConversation`, where a JVM test can get
  at it. The names and the title come out of the same lookups: one per person.
- **A picture is bounded, not stretched.** `heightIn(max = 240.dp)` with
  `ContentScale.Fit` inside the bubble's own 280 dp. Stretching to the bubble
  width instead puts bands of empty bubble down both sides of every portrait
  photo, which is most of them; and left uncapped, one photo fills the screen
  and pushes the message it answers off the bottom. 240 dp is asserted in dp by
  a unit test rather than left to a screenshot, because it is a number.
- **What cannot be shown is named, not hidden.** A video or an audio clip draws
  the word "Attachment": phase 1 has nothing to open it with, and a bubble that
  drew nothing at all would read as a message that failed to load. The same
  thinking fills the inbox snippet for a text-less MMS, where the provider's
  `snippet` column is simply empty. The inbox says "Attachment" and not "Photo"
  because the conversation list does not read the part table and so does not
  know which it is.
- **TalkBack is given the picture in words.** The bubble replaces its children's
  semantics with one description (step 1.2c), so an image cannot speak for
  itself, and an image MMS usually has no text at all -- without a "Photo" in
  that description the bubble reads out as a name, a comma and a time.

**1.5c is split again, into the codec and the plumbing**, for the same reason
1.5a came before 1.5b: one of the two halves can be tested properly and the
other cannot. Reading an MMS PDU is a pure function from bytes to a message --
every carrier quirk, every truncation, every character set is a JVM test with no
Android in it. The plumbing around it is a content provider, a system service in
another process and a broadcast, none of which a JVM test reaches. Put together
in one PR, the byte-level work would arrive inside a change whose other half can
only be checked on a phone, and a reviewer would have to take the parser on
trust. Apart, the codec is 79 tests and the plumbing is a wiring diagram.

What 1.5c-i settled:

- **We write the codec rather than take one.** There are three alternatives and
  all of them are worse. AOSP's `com.google.android.mms.pdu` is not in the public
  SDK, so taking it means vendoring a few thousand lines of it. `android-smsmms`
  vendors exactly that (Apache-2.0, so it is usable) but brings a transport layer
  and an APN database this app has no use for, against docs/09's "no third-party
  SMS library". QKSMS is GPL-3.0 and so cannot be copied into this app at all.
  What we actually need is a reader for the handful of fields a notification and
  a retrieve-conf carry -- a few hundred lines of logic -- and it is the one part
  of the receive path that can be tested exhaustively, which is a poor thing to
  delegate. Both of the Apache-2.0 sources above were read for understanding.
- **The encoding is decided by the first byte, which is what makes an unknown
  header safe.** WSP says a value beginning 0x80-0xFF is a one-octet integer,
  0x20-0x7F is text to the next NUL, 0x1F is a quoted length, and anything else
  is the length itself (WAP-230-WSP §8.4.2.1). So `WspReader.skipValue()` can
  step over a header it has never heard of *by shape*, exactly, without knowing
  what it means. The AOSP-derived parser we read logs an unknown header and then
  reads its value bytes as the next field codes; a carrier that adds one costs it
  the rest of the message. Three shapes of unknown header, and a header named in words rather
  than numbered, are tested in both parsers.
- **Two of the message's own fields are raw octets, not short-integers.** This
  cost an afternoon. `X-Mms-Message-Type` 0x82 *is* notification-ind: the 0x80 is
  not a marker, it is part of the assigned number. Read as a short-integer it
  comes out as 2, every PDU is rejected as "not a notification", and nothing in
  the failure points at the cause. `X-Mms-Message-Class` is the same.
  `X-Mms-MMS-Version` genuinely *is* a short-integer -- 0x92 means 1.2 -- which
  is what makes the trap convincing. A mutation test for each covers it now.
- **The declared length wins over where reading stopped.** Every counted value --
  From, Expiry, an encoded string, a part's headers, a content type -- ends where
  its length says it ends, and the reader seeks there rather than carrying on
  from wherever it happened to stop. Without that, one value this app half
  understands turns every field after it into nonsense; with it, a malformed
  header costs the message that header. This is tested by declaring values longer
  than what they carry, which is the only shape that tells the two apart.
- **`Content-Type` is the frame of a retrieve-conf, not just a header.** The spec
  puts it last, so the first one found ends the headers and the body begins
  immediately after. There is no length to check that against, which is why a
  PDU that stops before `Content-Type` is refused rather than read as a message
  with no parts.
- **A part's text is decoded, including its transfer encoding.** Phones send
  parts raw, but a gateway that re-encodes a text part uses base64 or
  quoted-printable, and undecoded the message shows the encoding instead of the
  words. Both are undone; the character set comes from the part's own
  `charset` parameter, so a Hindi message is read as Hindi and not as mojibake.
- **A malformed PDU is a return value, not an exception.** `parse` answers
  `null`. A carrier sending something unreadable is an ordinary event in a
  broadcast receiver, and the receive path has to keep working; every malformed
  shape that can be encoded -- including every truncation of a whole PDU, byte by
  byte -- is tested for `null` rather than for a throw.
- **Every line of it is load-bearing, and mutation testing is how that is
  known.** Sixty-two mutations were applied to the four sources one at a time,
  and the suite catches all sixty-two. Three guards and one branch came *out* of
  the parser along the way, because no PDU could tell them from the bounds check
  beneath them, and `WspReaderTest` exists only because six mutations in the
  primitives survived everything whole messages could throw at them
  (docs/07 §3.9).
- **None of the parsed objects can be logged by accident.** `MmsMessage`,
  `MmsPart` and `MmsNotification` each replace their `toString`, and `MmsPart` is
  not a data class at all: a generated `toString` prints the subject, the sender
  and the body, so one `Log.d(TAG, "$message")` anywhere in the receive path
  would put all three in logcat against CLAUDE.md. What they print instead is the shape of the message
  -- how many parts, how big, which class -- and nothing a person wrote.

What 1.5c-i did **not** do: nothing calls it yet. No WAP push reaches the
parser, nothing is downloaded and nothing is written to the provider -- that is
1.5c-ii and 1.5c-iii. There is no *writer* either, and there will not be one in
phase 1: `SmsManager.downloadMultimediaMessage` has Android's own MmsService
build and send the acknowledgement, and sending an MMS is v1.1 (FR-M5).

**1.5c-ii and 1.5c-iii split on the same seam as 1.5a and 1.5b**: storing a
downloaded message is three provider writes and a thread lookup, every one of
which a Robolectric test can make and read back; getting the bytes is a system
service in another process, a broadcast and a file handed across a process
boundary, none of which a JVM test reaches. Put together, the write path would
arrive inside a change that can only really be checked on a phone. 1.3 made the
same split and in the same order -- the provider writes of 1.3a before the
pipeline of 1.3b -- and those two shipped as one PR because the pipeline is
twenty lines over the writes. This is that again: 1.5c-ii is the writes *and*
the pipeline, 1.5c-iii is the plumbing.

What 1.5c-ii settled:

- **The message row has no address, so the conversation has to be asked for.**
  `content://sms` threads itself: the provider reads the `address` column and
  decides. `content://mms` has no such column -- the addresses are a separate
  table written *after* the row -- so `thread_id` is ours to supply, through
  `Telephony.Threads.getOrCreateThreadId`. That one call is the only reason the
  data source holds a `Context` at all, and it is why `TelephonyMessageRepository`
  now takes one instead of a `ContentResolver`.
- **Which addresses decide the conversation is AOSP's rule, minus the one lookup
  this app refuses.** The sender always; the other recipients only when there is
  more than one of them. The second half is a rule about *this* phone: a
  one-to-one message names exactly one recipient and that recipient is us, so
  threading on the pair would put a photo from a number the user has texted for
  years into a conversation of its own. AOSP then removes its own number from a
  group's recipients using `TelephonyManager.getLine1Number()`. This app does not
  read its own number -- `SubscriptionInfo` carries it and NFR-1 keeps it
  untouched (docs/10 §2.1, and the manifest says so beside `READ_PHONE_STATE`)
  -- so a group conversation we create holds one participant too many: the user
  themselves. The messages of that group still all land in the *same* thread,
  because every member's message names the same set, so nothing is split and
  nothing is lost. It is a different thread from the one the previous default app
  would have made, which is visible only on a phone that has both. Revisiting it
  means reading the SIM's own number, which is an ADR and not a bug fix.
- **De-duplication is exact here, where the SMS path has to guess.** Android
  redelivers a download result the same way it redelivers `SMS_DELIVER`, and a
  downloaded MMS carries the carrier's own `Message-ID`. So the check is one
  equality instead of 1.3a's three-column window. A message the carrier did not
  number at all is stored: deciding two unrelated photos are the same one is a
  worse failure than showing one twice.
- **`seen` cannot be set by id.** Both tables count `_id` from 1 (docs/04 §3), so
  `markSeen(42)` is ambiguous the moment there is an MMS 42. The repository
  method takes the whole `Message` now and dispatches on its `kind`. This is the
  second place that fact has changed a signature -- `MessageKind` went into the
  conversation list's key in 1.5a for the same reason -- and it will not be the
  last.
- **The order after the write is written once.** `ProcessIncomingSms` and
  `ProcessIncomingMms` differ in what they are handed and which tables it lands
  in; everything after that -- look the sender up, classify, notify, mark seen,
  in that order -- is `ClassifyAndNotify`, internal to `core:domain`. The order
  is the part of the receive path with consequences (docs/02 §4.1), and an order
  written out twice is an order that drifts.
- **What the classifier sees is the text parts and nothing else.** Not the
  subject, which almost no phone sets and which is not what the sender wrote to
  the user; not the photo, which v1 has nothing to read words out of. The join is
  the same one the read path does on the way back out, so a message is never
  classified on one body and displayed with another -- which is also why the
  SMIL layout part is in neither.
- **Two writes for a photo, one for a line of text.** The provider keeps a text
  part's content in a column and everything else in a file only it may create, so
  a photo is an insert and then an `openOutputStream` on the uri that came back.
  It is also the one thing in this step a Robolectric test could not reach
  without work: `ContentResolver.openOutputStream` goes through
  `ContentProvider.Transport`, which validates the uri against the provider's own
  context and authorities, and a fake registered with Robolectric's shadow has
  neither (`FakeTelephonyProvider.attachTo`).

Every line of it is load-bearing, on the same standard 1.5c-i was held to:
**46 mutations applied one at a time to the five sources, 46 caught**. Three
survived the first round, and all three were the same gap -- the MMS `markSeen`
had no test in `core:data`, so writing to the *SMS* table instead passed
everything. That is precisely the bug this step changed
`markSeen(messageId: Long)` to `markSeen(message: Message)` to prevent, and it
had no test behind it until the mutation said so: a use-case test can only show
that the `Message` is passed along, and deciding which of two tables an id means
is the repository's job. Two tests in `TelephonyMessageRepositoryMmsTest` close
it, one of them seeding an SMS and an MMS both numbered 42.

What 1.5c-ii did **not** do: nothing calls it. No WAP push is parsed, nothing is
downloaded, and `ProcessIncomingMms` is not in `AppContainer` yet -- it is wired
in 1.5c-iii, beside the receiver that needs it, the way 1.4b left `SmsSender`
unwired until 1.4c built the receiver that answers it.

What 1.5c-iii settled:

- **The app does not fetch the message, and that is why it has no `INTERNET`
  permission.** `SmsManager.downloadMultimediaMessage` hands the content
  location to the platform's MmsService, which makes the HTTP request over the
  carrier's MMSC in *its* process and writes the result where we tell it to.
  This was the whole design question of the step, and the answer decides NFR-1:
  every third-party MMS library does the HTTP itself, which would have put
  `INTERNET` in the manifest and broken the one promise the app makes that the
  user can check for themselves (TC-ROLE-04 fails the build over it).
- **"Where we tell it to" has to be a uri, so it is a `ContentProvider`.** The
  writer is in another process: a `File` in our cache is a path it cannot open,
  and `openFileDescriptor` across processes is exactly what a provider is for.
  `MmsPduProvider` is unexported with `grantUriPermissions="true"`, so the
  service gets one uri for one download and nothing else, and the uri's last
  segment -- which arrives from another process -- must be a 32-character hex
  token we minted. Opening the file is left to `ParcelFileDescriptor.parseMode`
  rather than a hand-written mode table, which is the same choice AOSP's own
  `FileProvider` makes and for the same reason: `"wa"` means append, and a table
  that maps it to truncate loses the caller's earlier bytes while reporting
  success.
- **A `PendingIntent` handed to the platform comes back with the platform's
  extras, not ours.** `EXTRA_MMS_HTTP_STATUS` arrives as a fill-in, so the
  intent has to be mutable above API 31 -- the lesson of ADR-0008, which 1.4c
  learned on the send path. The corollary cost a rewrite: anything of *ours* on
  that intent is at the mercy of the fill-in, so which SIM fetched the message
  and which PDU it is live in the intent's **data uri**
  (`smsorganizer://mms-download/{subscriptionId}/{token}`), where they are also
  what makes the `PendingIntent` unique per download.
- **`FEATURE_TELEPHONY_MESSAGING` is API 33, and the guard that needs it has to
  run on API 26.** `downloadMultimediaMessage` throws
  `UnsupportedOperationException` on a device with no messaging stack, so it is
  asked first -- but the feature *name* did not exist until Tiramisu, and
  `hasSystemFeature` of a name a device has never heard of is false. Guarding on
  it alone would have refused every MMS download on Android 8 through 12, which
  is most of the phones FR-M1 supports. Lint's `InlinedApi` found it; no test
  could have, because Robolectric reports whatever features the test sets.
- **Which SIM a received message arrived on is one fact, not two.**
  `Telephony.Sms.Intents` has no subscription constant at all; the key is
  `SubscriptionManager.EXTRA_SUBSCRIPTION_INDEX` (API 22) with the pre-standard
  `"subscription"` behind it for OEM builds. That reading came out of
  `IncomingSmsFromIntent` into `SubscriptionFromIntent` this step, because an OEM
  quirk learned on the SMS path should not have to be learned again on the MMS
  one.
- **The push receiver does not need `goAsync()`.** It parses a few hundred
  bytes, mints a token and makes one binder call; the work that takes time
  happens in MmsService and answers on a different receiver. The SMS path needs
  `goAsync()` because it does the storing itself. Two receivers, two budgets --
  and `MmsDownloadedReceiver` is the one that runs on the application scope.
- **The PDU is deleted whether or not anything worked.** It is a whole message
  in the clear in the cache directory (docs/04 §1), so the delete is in a
  `finally` around the parse and the store, not after them.
- **A message naming no sender is refused rather than threaded on nobody.**
  `From` is optional in the spec and a carrier may leave it for the network to
  fill in. With no address there is nothing to ask `getOrCreateThreadId` for, so
  the message would land in a conversation no screen can open. Dropping it loses
  a message, which is why it is a row in 1.5d's list and not a decision this step
  claims to have finished.

Held to the same standard as the two steps before it: **53 mutations applied
one at a time to the seven sources, 51 caught, none surviving, two rejected by
the compiler** (docs/07 §3.9 for what the first run got wrong and why). Four
things came *out* of the code because a mutation showed nothing could tell the
difference -- a mode table the platform's own `parseMode` does better, a
`Boolean` return that only chose a log string, a request code that duplicated
what the data uri already says, and an emptiness check the codec below it
already makes. That is the 1.5c-i pattern a third time, and it is the reason to
run these at all: the tests that were missing were missing around the result
`PendingIntent`, which is the one object in the step that no happy path touches.

What 1.5c-iii did **not** do, all of it 1.5d:

- **No retry, and no "tap to download".** A failed fetch is logged and the PDU
  dropped, and nothing asks again. (This bullet read "a push the carrier marked
  deferred is not fetched at all" until 1.5d-i, and that was wrong: the one push
  this step declines to fetch is an `isAutomatic` one, which is the spec's
  *message class* -- machine traffic -- and has nothing to do with deferral. See
  1.5d-i below.) Both need the same thing first: a row in the provider for a
  message that has *not* been downloaded (AOSP writes `m_type = 130` and the
  notification's own fields), so there is something to retry from and something
  for the UI to put a button on.
  Half-building that here would have been a design 1.5d owns, decided by the step
  that does not use it.
- **No acknowledgement of our own.** MmsService sends the `M-NotifyResp.ind`
  and, after a download, the `M-Acknowledge.ind`. There is no PDU *writer* in
  this app and there will not be one until sending an MMS, which is v1.1 (FR-M5).

1.5d is split for the reason 1.5a and 1.5b were, and along the same line: the
storage and the pipeline first, the screen second. A waiting message has to
exist, be read back and be completable before a button has anything to do, and
the two halves have different tests -- a provider fake and a receiver on one
side, a screenshot and a tap on the other.

What 1.5d-i settles:

- **The row goes in before the download is asked for**, not after one fails.
  That is AOSP's order and the reason for it is the user's: a message nobody can
  see is a message nobody can ask for again, and from the push alone the sender,
  the subject, the size and the expiry are all known (docs/04 §2). It also makes
  the failure path a one-column update instead of a second write path, and it is
  what gives a slow fetch something to show while it runs.
- **Two rows for one message, briefly, and the delete goes last.** The
  retrieve-conf is a new insert and the notification row is then deleted, because
  the two rows differ in their columns, their parts and their addresses -- an
  update would be an insert with extra steps and a half-written row if it failed
  part-way. Ordering the delete last means a crash leaves the waiting row
  standing, which the user can still act on; the other order loses the message
  entirely.
- **A waiting row is de-duplicated on `tr_id`, a downloaded one on `Message-ID`.**
  Android redelivers a WAP push the way it redelivers `SMS_DELIVER`, so the
  insert has to be idempotent, and the transaction id is the only identifier a
  notification carries. The two keys are different fields of different PDUs and
  neither is a substitute for the other.
- **The failure is a column, and it is read by range.** `retr_st` gets `0xC0`,
  the spec's transient-failure value, and a row counts as failed at `0xC0` and
  above rather than at that exact number: the named values in
  OMA-TS-MMS_ENC-V1_3 are the first of each range, which is the same trap the SMS
  `status` column set in 1.4d and the same reading (docs/04 §2).
- **The waiting id travels in the download result's data uri**, beside the
  subscription and the token. 1.5c-iii already established that a `PendingIntent`
  tells two downloads apart by `Intent.filterEquals` and so by the data uri, and
  that extras put on it are the platform's to fill in -- so the one place a fact
  about *this* download survives is that uri. A failed download has no PDU and
  therefore no `tr_id`, which is exactly when the id is needed.
- **`IncomingMms.from` becomes nullable, and the sender is resolved in the use
  case.** A retrieve-conf may leave `From` for the network to fill in, and the
  notification that preceded it almost always has it -- but it is in the addr
  table, and `core:telephony` cannot read the provider (docs/03 §1). So the PDU
  layer reports what the PDU says, `ProcessIncomingMms` asks the waiting row for
  a sender when there is none, and only a message with neither is dropped. That
  is the 1.5c-iii deferral closed.
- **A waiting message is not notified about.** The thread goes bold the moment
  the push arrives, and the notification is posted when the *message* arrives --
  one alert per photo. A fetch that fails leaves a bold thread and 1.5d-ii's
  bubble, which is the honest amount of noise for "something is waiting and the
  network would not give it to us".
- **Nothing retries by itself.** A failed download is not re-asked by the app:
  retrying on a timer means spending the user's mobile data without being asked,
  and doing it properly means a scheduled job and a backoff that v1 has nowhere
  to put. The user asks, which is 1.5d-ii.
- **There is no "download automatically" setting to defer against.** TC-MMS-03
  says "mobile data off", and with mobile data off the platform's own fetch
  fails -- it does not decline to start. So the deferred case and the failed case
  are one case in v1, and a real auto-download preference belongs with the rest
  of the settings in 1.8. docs/02 §4.1 said otherwise until this step and was
  wrong: `isAutomatic` is the spec's *message class*, which is machine traffic,
  and has never been about what the user allows.

Held to the same standard as the rest of 1.5: **53 mutations applied one at a
time to the five sources, 52 caught, one surviving** (docs/07 §3.9 names all
four of the first run's holes). Three of them were tests that should have been
written: the delete had no guard test although the failure write did, and
nothing pinned `retr_st`'s *spec* value -- 0xC0 could be changed to 0x80 and
every test still passed, because the constant is both what this app writes and
what it reads by range, so the round trip agreed with itself whatever the number
was. That is the trap a round-trip test cannot see and a second reader of the
provider would hit immediately. The survivor is the first in this project that
no test can catch: reading the clock twice per push instead of once changes
nothing observable, and the fix would be to add a call rather than remove one,
so it is recorded instead of closed.

What 1.5d-i does **not** do, all of it 1.5d-ii: nothing draws the waiting
message, nothing taps it, and nothing refuses a download whose `exp` has passed
-- the expiry is stored and carried into the model, and the button that hides
itself is where it is read. The inbox snippet for a thread whose last message is
waiting still says "Attachment", because the conversation list reads the
provider's own `snippet` column and nothing else (docs/04 §2); telling it apart
needs a per-thread read the inbox deliberately does not do.

What 1.5d-ii settles:

- **There is no "downloading" state, because the platform does not report one.**
  `downloadMultimediaMessage` reports the *outcome* of a fetch and never its
  progress -- no callback, no percentage, nothing between the request and the
  result broadcast. A spinner would therefore be this app inventing a fact, and
  one that would sit there for ever on a fetch whose result never arrives. What
  the tap changes instead is the stored failure: clearing `retr_st` turns
  "Download failed" back into "Not downloaded", and that arrives on the screen
  through the same provider Flow as every other change in the thread. It is
  provider-backed, so it survives rotation and process death, which a flag in a
  ViewModel would not.
- **Three states and no fourth.** `WaitingState` is ASK, FAILED, EXPIRED, and
  **EXPIRED outranks FAILED**: a message the carrier has dropped cannot be
  fetched whatever the last attempt did, and a button that cannot work is worse
  than no button. The expired bubble therefore carries no button and no size --
  how big something that is gone would have been is not information.
- **The expiry is checked twice, deliberately, and they are different checks.**
  The screen hides the button from a message it can see has expired;
  `DownloadWaitingMms` refuses one that expired while the screen was open. The
  comparison is strict (`expiresAt < now`), so a message expiring this
  millisecond is still fetched: the carrier's own `exp` is the boundary and the
  user loses nothing by our rounding the other way. The screen does not *tick* --
  it reads the clock it was given once per composition -- which is why the use
  case has to repeat the check rather than trust what the bubble was drawing.
- **The row is re-read on the tap, not carried into UI state.** The screen drew
  its bubble from a read that has already happened, and between that and the tap
  the message may have arrived, the row may be gone, or the expiry may have
  passed. So the tap carries an id and the provider is asked -- the same shape as
  `RetrySend` (step 1.4c) and for the same reason. It also keeps the MMSC url out
  of the model the screen holds: it is of no use above the data layer, and a
  carrier url in UI state is a carrier url in every screenshot of it.
- **The failure is cleared before the platform is asked.** If the clearing works
  and the asking does not, the user is offered the button again, which is right.
  The other order leaves a bubble saying the last attempt failed while a new one
  is already running, and a second tap then fetches the same message twice --
  twice the user's mobile data for one photo.
- **Clearing writes null, not 0x80.** 0x80 is the spec's "Ok", which would claim
  a fetch that has not happened; a null column reads back as 0 through `getInt`,
  which is below the failure range (docs/04 §2).
- **One assembly, two callers.** The WAP push and the button both reach the
  platform through `PlatformMmsFetcher` in `core:telephony`. The token the PDU is
  written under and the token the result names have to be the same one, and a
  second copy of that assembly is exactly how they stop being -- a result naming
  a file nothing wrote is a message fetched, paid for and never read. The push's
  entry point is a second, non-interface overload, because a push that named
  nobody has no row to name and `MmsDownloadRequest` always has one.
- **The button lives inside the bubble, under the words.** Beside it, "Download"
  wrapped to "Downlo / ad" at the bubble's own width. That moved the one TalkBack
  description off the bubble and onto an inner column, because a control inside a
  `clearAndSetSemantics` subtree disappears from the tree a screen reader walks --
  the same reason the Retry has always been outside it (NFR-7). The button keeps a
  48 dp minimum height although its padding is stripped, so the touch target is
  still a finger's (TC-UI-03).

Held to the same standard as the rest of 1.5: **45 mutations applied one at a
time to the eight sources, 41 caught on the first run, 3 missed, 1 rejected**
(docs/07 §3.9 names all four). Two of the three misses were tests passing for the
wrong reason rather than tests that were absent -- a guard on the waiting read
that could be deleted with the suite green, because the row the test inserted had
no url to fetch from either way, and a cleared `retr_st` that could be written as
0x80 ("Ok") without a single assertion changing, because 0x80 and an absent column
both read back as "not failed". That last one is 1.5d-i's 0xC0 trap from the other
side, found the same way, and it is the second time in this phase that a round
trip agreeing with itself has hidden a figure another app would read. All 45 are
caught after three tests.

What 1.5d-ii does **not** do: nothing retries by itself, which 1.5d-i settled
and this step does not reopen -- the only automatic second attempt is a carrier
re-pushing the same notification. The inbox snippet for a thread whose last
message is waiting still says "Attachment" (the conversation list reads the
provider's own `snippet` column and nothing else), and there is still no
"download MMS automatically" preference: settings are step 1.8.

What 1.5b did **not** do: nothing opens an attachment. Tapping a photo does not
open a viewer, and there is no save or share -- FR-M5 asks for them to be
*displayed* in v1, and an opener is a file-provider and a permission decision of
its own. Sending an MMS is not in phase 1 at all (FR-M5, v1.1).

### 1.6 Search, delete, block
- Search screen, delete with undo, block sender (`sender_profile.blocked`, in-memory until 2.1 adds the DB).
- **Done when:** TC-SRCH-*, TC-DEL-*, TC-BLK-* pass.

Split, for the reason 1.2 to 1.5 were: three features that share a step and
nothing else. They are in this order because searching is the only one of the
three that is purely a read -- deleting and blocking both change what the user
has, and a mistake in either is not undoable by closing the screen.

| Step | What | Tests | Status |
|---|---|---|---|
| 1.6a | Search: the two `LIKE` reads, `Search`, `feature:search`, and the thread opening at the message that matched | TC-SRCH-01..03, TC-UI-05 | **implemented 2026-12-07** |
| 1.6b | Search by contact name: finding "Sakura" when the provider only knows `+919876500000` | TC-SRCH-04 | **implemented 2026-12-07** |
| 1.6c | Delete a conversation, with undo | TC-DEL-01 | **implemented 2026-12-07** |
| 1.6d | Block a sender, by brand rather than by route | TC-BLK-01..03 | **implemented 2026-12-08** |

**1.6b is a step of its own and not part of 1.6a** because it is a different
query in the opposite direction. 1.6a matches the provider's `address` column,
which finds a bank by its DLT header -- `AX-HDFCBK-T` -- and that is what most of
an Indian inbox is addressed by. Finding a *saved* contact by name means asking
the contacts provider which numbers answer to "Sakura" and then searching the
message store for those, which is a second provider, a second permission's worth
of failure modes, and a list of numbers that has to be capped before it reaches a
`WHERE address IN (...)`. None of that belongs inside a step whose whole subject
is two `LIKE`s.

What 1.6a settles:

- **A search is a question asked once.** It is the only read in
  `MessageRepository` that is not a `Flow` (docs/03 §3.1). The inbox and a thread
  are windows onto something that changes while they are open; re-running a
  `LIKE` over the whole provider every time an unrelated message arrives would
  reorder the list under the user's finger to no purpose. A message that lands
  afterwards is found by searching again.
- **A blank query is not a search for everything.** `Search` returns an empty
  list without asking the repository, because the first thing a search screen
  does is render with an empty field and `LIKE '%%'` is a scan of every message
  on the phone. A field holding nothing but spaces is the same thing: a space is
  one tap away from empty on a phone keyboard.
- **The pattern is escaped, and the statement says so.** `%` and `_` are
  wildcards, and an Indian inbox is full of both -- "FLAT 50% OFF",
  "IMPS/P2A_123456". Unescaped, a search for `50%` matches every message
  containing "50" and a search for `_` matches the whole store. SQLite has no
  default escape character, so every `LIKE` here carries `ESCAPE '\'` as a
  literal in the statement: `ESCAPE` is grammar, not a value, and a `?` there is
  a syntax error. The backslash is escaped along with the two wildcards, or a
  query ending in one escapes the `%` the pattern appends and the search quietly
  looks for a per cent sign.
- **A photo is searched through its part table, and the layout part is kept
  out.** An MMS row has no `body` column (docs/04 §2): the words are in
  `content://mms/part`, and every MMS a phone builds also carries an
  `application/smil` part describing where the picture goes, full of words like
  `region`, `par` and `img`. Without `ct = 'text/plain'` in the selection, a
  search for any of them returns every photo message on the phone.
- **A photo is not findable by its sender**, and that is the provider's shape
  rather than a decision: the sender is in a third table addressed one message at
  a time (`content://mms/{id}/addr`), so no query matches on it across the store.
- **Each half is capped at 200 before the merge, and the merged list again after
  it.** An inbox whose SMS alone fill the cap would otherwise push every photo
  off the end. Both caps are applied while reading a cursor, not as a `LIMIT`
  smuggled into the sort order, which a provider may quote or reject.
- **The SMS half asks for `date DESC` and the MMS half for `mid DESC`.** The part
  table has no date -- a part belongs to a message and the message is what has one
  -- so the id stands in for it, which works because the provider hands ids out in
  arrival order.
- **A result names its message as `(kind, id)`.** `MessageRef` is new in
  `core:model` for it: both tables count `_id` from 1 (docs/04 §3), so an id
  alone names two messages, and tapping a photo would open its thread at whatever
  text message shares its number. The same pair is the label table's key in 2.1.
- **The route carries the kind as a *name*, not as `MessageKind`.** A type-safe
  route can carry an enum, but then the enum needs `@androidx.annotation.Keep` or
  R8 obfuscates the name its serializer writes and navigation breaks in release
  and only in release. That annotation would put an Android UI library's
  obfuscation rules on a data class in `core:model`, which depends on nothing.
  Android lint said so itself -- `MissingKeepAnnotation` -- which is how the first
  version of this was caught, in the one gate step that runs a minified build's
  rules over a debug one.
- **The screen keeps the field and the results at different speeds.** What is
  typed is state immediately, because a field that lags a finger is unusable; the
  provider is asked 250 ms after the typing stops. `SearchUiState` therefore
  carries `searched` beside `query` -- the query the results answer -- or the
  screen would read an empty list as "nothing matches" and flash that under every
  word as it is being typed.
- **The thread opens at the message, once.** After that it is an ordinary thread
  and the next message scrolls it to the bottom like any other. A reference that
  is no longer in the list -- a message deleted since the search -- opens the
  thread at its newest message rather than at nothing.
- **`formatConversationTimestamp` moved into `core:designsystem`.** The inbox and
  the results are two lists of the same thing, and a message shown as "Mon" in
  one and "7 Dec" in the other is the same kind of mistake as a thread called two
  different names.
- **`FakeTelephonyProvider` learned `LIKE`, `ESCAPE` and `OR`.** It evaluates
  them rather than ignoring them, which is what makes the escaping testable at
  all: a selection the fake cannot read is a selection the test is no longer
  checking. What it leaves open is whether SQLite's `LIKE` agrees with this one,
  which is docs/07 §7.2's row 1.6a-a and the only part of this step a phone still
  owes.

Held to the same standard as the rest of phase 1: **33 mutations applied one at
a time to the eleven sources, 28 caught on the first run, 4 survived, and 1 did
not apply at all** -- its anchor had moved, so it was rewritten rather than
counted (docs/07 §3.11 names the four survivors). All 33 are caught after two
tests added and three changed.

One of the four, together with the mutation whose anchor had moved, is the same
fact twice: **neither half's cursor cap can be seen from above it.** `TelephonySmsDataSource.search` and
`TelephonyMmsDataSource.search` each stop reading at 200 rows, and the repository
then caps the merged list at 200 as well -- so reading both cursors to the end
produces, for any input, exactly the same answer. The tests that go through the
repository cannot tell the difference, and nor could a user: what the caps buy is
the 49,800 rows never read, and the only place that is observable is from the
halves themselves. Those two tests now call them directly with a cap of five.
This is the first thing in the project whose evidence is a cost rather than an
answer, and it is worth saying that the cost is the whole reason the code is
written that way (docs/04 §7).

The second was a test passing for the wrong reason, in a way worth remembering:
the view model's `distinctUntilChanged` could be deleted with the suite green,
because the test that typed a letter and took it away again set what is typed
twice with nothing in between -- and what is typed is a `StateFlow`, which
delivers only the second of two values set without a yield. The pair the test
meant to describe never reached the code under test. A `runCurrent()` between the
two is the whole fix, and the lesson is that a conflating flow silently swallows
the setup of any test that does not let its collector run.

The third is smaller and the kind of thing only a mutation finds: every
`Conversation` route in `ConversationRouteTest` named message **1**, which is
also the id a reference that had lost its id would most plausibly fall back to,
so ignoring the route's id changed no assertion. It names two ids now. The
fourth, the prompt's words, survived because the two states that are not a list
are one composable told what to say: asserting the tag said nothing about the
sentence under it.

What 1.6a does **not** do: nothing highlights the part of a message that
matched, because `LIKE` does not return the offsets and finding them again in
the UI would be a second, different matcher that could disagree with the first.
There are no filters -- by category, by sender, by date -- and no search history:
one field, one list. Searching by contact name is 1.6b, deleting a result is
1.6c, and FTS4 is a phase-5 decision that needs its own ADR (docs/04 §7).

What 1.6b settles:

- **The lookup was never the hard part; the join was.**
  `Phone.CONTENT_FILTER_URI` answers "which numbers belong to a contact whose
  display name matches this" and is the only filter URI the platform documents
  that returns numbers at all -- `Contacts.CONTENT_FILTER_URI` matches names too
  but its rows are aggregate contacts with no number column, and `PhoneLookup`
  only goes the direction 1.2a already uses. What has no documented answer is how
  to turn a number the *user typed into their address book* into something that
  matches a column holding what *arrived on the network*. Contacts hold
  `+91 98765 00000`; `address` holds `+919876500000` this week and `09876500000`
  next (docs/04 §2 says the column is never normalised, and ADR-0002 says whose
  column it is). `WHERE address IN (...)` on raw strings misses most of what it
  should, and misses it silently.
- **The join is a number's last ten digits, as a trailing `LIKE`,** which is
  **ADR-0010** -- and it is not a new rule. `SenderParser.phoneSenderKey` already
  keys a category override on the last ten digits so `+919876543210` and
  `09876543210` are one sender (docs/05 §4). 1.6b matches that rather than
  inventing a second answer to the same question. The two constants are
  duplicated and not shared, because `:core:data` may not depend on
  `:core:classifier` (docs/03 §1) and moving a classifier internal into
  `:core:model` to share one integer is a bigger change to the module graph than
  the integer is worth; both carry a comment naming the other.
- **A number that cannot supply ten digits is left out of the selection
  entirely.** What makes a suffix valid is a fixed-length subscriber number at
  the end of every spelling of it, and a short code -- `121`, `56767` -- has no
  such tail: `%121` matches one number in a thousand. The cost is that a contact
  saved under a short code is not findable by *name*; it is still findable by
  number, because 1.6a matches `address` against the query directly.
- **How many numbers reach the selection is capped at 20, and this cap is the
  opposite end from 1.6a's 200.** A trailing `LIKE` cannot use an index, so each
  number is one more comparison against every row of a scan that was already
  happening -- and unlike a result list, that is a cost the implementation cannot
  trim after the fact. Capped while reading the contacts cursor, because no
  contacts URI documents a `limit` parameter either. **Which 20 is arbitrary**,
  and that is worth saying because 1.6a's 200 are not: those are the newest,
  because the query asks for `date DESC`. This URI documents no useful order, says
  it "doesn't sort results based on contacts frequency", and does not guarantee
  the columns one might sort on -- so a one-letter query finds *some* of the
  people it matches. By two or three characters it is a name again.
- **`search_phone_number=0`.** The filter URI matches numbers as well as names by
  default, and 1.6a already matches `address` against what was typed: leaving it
  on would answer a typed number twice, once by this app's rule and once by the
  contacts provider's, and the second answer can only find messages the first
  already found. `search_display_name=1` is the default and is sent anyway,
  because which of the two searches is being asked for is the whole point of the
  call.
- **`NORMALIZED_NUMBER` is never read**, although it is the obvious column for
  this. It is E.164 and documented nullable -- "left null if the provider fails
  to infer it" -- and under a suffix rule it cannot change the answer, because the
  last ten digits of `+919876500000` and of `098765 00000` are the same ten
  digits. Nor is `DISPLAY_NAME_PRIMARY`: what a result is *called* still comes
  from the address it arrived at, by the same `ContactNaming` rule as the inbox
  and the thread title, so a result cannot name somebody the thread it opens
  calls somebody else.
- **One list, not two.** A name search and a body/address search compose into one
  selection and one result list, ordered by time rather than by which clause
  matched. The user typed one thing into one field (1.6a's own rule), and a
  message that matches both the text and a number is one result -- which two
  queries whose answers were concatenated could not promise. The screen is
  unchanged by this step, and so are its four Roborazzi baselines.
- **The composition lives in `Search`, not in the repository.** The use case
  already holds both ports; a message repository that reached into contacts would
  be two providers in one class (docs/02 §3.2). The two reads are sequential
  because the second needs the first, and the contacts round trip is not the cost
  worth parallelising behind a view model that already waits 250 ms for typing to
  stop.
- **A revoked `READ_CONTACTS` narrows a search rather than failing it.** The name
  half answers with no numbers, the body and address halves answer as they always
  did, and nothing is cached -- so granting the permission mid-session is visible
  on the next search. The same shape as 1.2a's lookup, and the reason the name
  read is *not* cached at all is separate: a search is a question asked once, and
  the keys would be every prefix of every name ever typed, one entry per keystroke
  to save one round trip per 250 ms.
- **`FakeTelephonyProvider` needed no widening.** The selection is still all-`OR`,
  and the parser 1.6a gave it already reads a `LIKE` with no `ESCAPE` clause after
  it -- which this one has, alone in the app, because a pattern of `%` and ten
  characters that have been through `Char::isDigit` has nothing in it to escape.
  `FakeContactsProvider` did grow a second URI, and deliberately does **not**
  emulate the name matching: the platform never documents whether that filter is a
  prefix, a substring or a token, so the test asserts the URI this app asks for
  and docs/07 §7.2 carries what a phone owes.

Held to the same standard as the rest of phase 1: **27 mutations applied one at
a time to the five sources, 25 caught on the first run and 2 survived.** All 27
are caught after two tests added and one changed. None failed to compile, so
none had to be rewritten -- which is less a credit than a consequence of what
this step is: a selection built from a list, so most of what there is to break is
an off-by-one in the list rather than a reshaped type.

The first survivor is the one worth the step's name. `ADDRESS_SUFFIX_CLAUSE` is
repeated once per pattern, and **replacing `suffixes.size` with "at most one"
changed no test**: the only case that fed the selection more than one number fed
it `+919876500000` and `098765 00000`, which are one number written twice and
collapse to one pattern by design. A contact with a mobile *and* a landline --
two rows under one name, which is exactly what the phone table hands back, and
what `PhoneLookupContactRepositoryTest` had been seeding all along -- never
reached the join. The mutant found the mobile, and a search that finds a person's
mobile and silently not their landline looks like a working search. `a contact
with two numbers is searched for by both of them` is the fix, and it asserts the
statement as well as the answer.

The second is the same shape as 1.6a's cursor caps: a **cost that no answer
reveals.** Naming the results from `matches.map { it.address } + numbers` instead
of the addresses alone survived everything, because `namesFor` builds a map and
the screen only ever reads the entries for addresses that matched -- the extra
ones are a contacts round trip each, computed and thrown away. The only evidence
is the number of lookups, which is why the fix extends the guard the file already
had for the N+1 next door (`forty messages from one sender are one contact
lookup`) rather than adding a new kind of assertion.

Worth recording about the 25 that were caught the first time: the two mutations
on `SUFFIX_DIGITS` both died, and nine digits died only because of a decoy added
while writing the tests -- an address differing from the contact's in the *first*
of its ten digits (`+918876500000` against `+919876500000`, two ordinary Indian
mobiles). Without it, nine digits and ten were indistinguishable, and so would
eight have been: the constant ADR-0010 argues for would have been unpinned by
the whole suite.

What 1.6b does **not** do: a photo message is still not findable by its sender's
name, and that is the provider's shape rather than a decision -- an MMS row has no
address column, the sender lives in `content://mms/{id}/addr` one message at a
time, and so there is no column to put this `LIKE` on either (the same wall 1.6a
hit searching photos by sender). Sakura's photo is found by the words in it.
Nothing marks a result as having matched by name rather than by text: there is
still one list and no highlighting, for 1.6a's reason. There is no search by a
contact's email, nickname or organisation, no "add this number to contacts" from
a result (that is 1.7, FR-M17), and no change to the screen at all.

What 1.6c settles:

- **Undo is a delay, not a restore.** The provider delete is irreversible and it
  is not only rows -- an MMS's parts go with it, and the files behind
  `part._data` go with those, files this app may not even open (docs/04 §2.1).
  So the alternative design, delete-then-put-back, cannot put back what it took:
  `_id` and `thread_id` are the provider's to assign and a re-inserted SMS is
  **re-threaded** from its address, `Message` carries neither `date_sent` nor
  `error_code` to write back, and an MMS would have to be held in this app's
  memory, photo and all, for as long as the snackbar stood. That is a lossy copy
  presented as an undo, and it is ADR-0002 the wrong way round. Instead nothing
  is deleted while the offer is up. ADR-0009 has the whole argument and the three
  questions a deferred delete owes answers to.
- **The conversation is hidden in exactly one place.** `InboxUiState` leaves out
  the thread whose delete is pending; the provider never hears about it, so for
  those ten seconds every other app on the phone -- and this app's own search --
  still sees the messages. That is the honest reading: they have not been
  deleted.
- **If the process dies inside the window, the delete does not happen.** The
  window is a timer in `InboxViewModel` and nothing else, because there is
  nothing to persist -- the provider is untouched. The failure direction is the
  one that costs the user a tap rather than their messages, and making it durable
  needs a store this app does not have until 2.1 and a second source of truth
  about what the inbox holds, which is an ADR of its own rather than a line in
  this step.
- **A message arriving in the thread cancels the delete.** The thread comes back
  with the new message in it, and the user may delete it again having seen what
  they are deleting -- the same rule, for the same reason, that 2.5 gives
  archiving: a delete that swallowed a message the user never saw is
  indistinguishable from losing one (NFR-3). What that leaves is the gap between
  the provider's notification and the delete statement, which no API available to
  this app closes; the rule turns a ten-second exposure into a millisecond one.
- **A second delete commits the first.** Its offer has just been taken off the
  screen by the new one, and an offer the user can no longer accept has expired.
- **A thread is two deletes.** SMS under `content://sms`, MMS under
  `content://mms`, each `thread_id = ?`, because a thread is two tables with
  different column names (docs/04 §2.1). The MMS one is the **only** write to
  that table with no `m_type` guard: the user asked for the conversation, so a
  message still waiting at the carrier goes with the ones that arrived -- a guard
  would leave the thread in the inbox, bold, holding a message nobody can read.
- **The uri is `content://mms` and not the `mms-sms` union view**, which would
  serve the same delete. The part rows hanging off an MMS carry `_data` paths to
  files only the provider can remove, and AOSP removes them in that provider's
  own `delete`. Which provider is asked is the only influence this app has over
  whether a deleted photo is still on the disk, and "the photo outlived the
  conversation" is a privacy defect here, not untidiness (NFR-1). That a real
  provider keeps its side of it is docs/07 §7.2 row 1.6c-a -- the one thing in this
  step a phone still owes.
- **The thread row is the provider's.** Nothing in this app may write
  `content://mms-sms/conversations`, so a conversation stops existing when the
  provider's triggers say its last message has gone. If an OEM build leaves an
  empty row, the inbox draws it -- as **"Attachment"**, because an empty snippet
  is how an image MMS looks (step 1.5b). Nothing guesses at that: filtering the
  list on `message_count = 0` would empty the whole inbox on a provider that does
  not keep the column, which is a much worse failure than a stale row. Row 1.6c-b of
  §7.2 is what a filter would have to be justified by.
- **The notification goes with the conversation, and only if the delete worked.**
  The notification id is the thread id (docs/02 §3.4), so one left showing is a
  tappable way into a thread that is not there. The cancel is deliberately **not**
  in a `finally`, which is where `MarkConversationRead` puts its: there, a failed
  write still had to take the notification down, because the user had asked for
  the message to be read; here a failed delete means the messages are still on
  the phone and the notification still points at something real.
- **The undo bar is drawn from the state, not shown through a
  `SnackbarHostState`.** A host's own duration would be a second timer for the
  same window, and two timers for one window eventually disagree -- an offer on
  screen for a delete that has happened, or gone from one that has not. One
  number, in `InboxViewModel`, which is also what decides when the rows go.
- **The way in is a long press.** Not a swipe, which 2.5 wants for archive and
  which cannot mean two destructive things; not a control on every row, which
  there is no room for at font scale 2.0 (TC-UI-01); not selection mode, which is
  FR-M18 and step 1.7 -- and which will probably replace this menu when it lands.

Held to the same standard as the rest of phase 1: **43 mutations applied one at
a time to the eight sources, 37 caught on the first run, 6 survived, 0 rejected
by the compiler.** All but one are caught after one test added, two changed, and
two pieces of code deleted (docs/07 §3.11 names them).

Two of the six were the same lesson 1.6a learned about caps, in a different
place: **a value that is correct by coincidence cannot be seen from above it.**
`stateIn`'s initial value was written out as `InboxUiState()` while `stateFrom`
computed the identical thing for "nothing read yet", so a mutation that made
`stateFrom` never report loading changed no observable state at all -- the
initial value said "loading" anyway. The fix was not a test: it was to make the
initial value *be* `stateFrom(null, null)`, so there is one statement of what a
state is and the mutation now breaks the first assertion in the file. The other
was `withContext(io)` on the delete, which no test could see because a test
dispatcher runs the work wherever it likes; that one did get a test, and it needs
a dispatcher that reports whether it was used rather than anything about the
answer.

The third is the finding worth keeping: **the pending delete carried a field
nothing ever read.** `PendingDelete.lastMessageAt` was set on every delete and
compared against never -- what an arrival is measured against is the value the
window's own job closed over. The mutation that zeroed the field survived
because the field was dead, so the right answer was to delete it rather than to
test it, and `pending` is now a thread id. The other three were ordinary holes:
a message arriving in a *different* conversation (the test had another thread,
but never gave it a newer message), and the menu left open behind the bar.

The one survivor is **the `CancellationException` rethrow in `commit`**, and it
is left in. Without it, a window cancelled mid-delete -- by an undo or by a
second delete -- is caught by the `catch (Exception)` below it and logged as a
failed delete, and the job runs on until its next suspension point throws again.
Nothing observable comes of that but a misleading log line, and the only way to
reach it from a test is a repository that suspends inside the delete, which
means a latch in the shared fake for one assertion about a log. Worth recording
rather than worth testing -- and worth noting that
`ConversationViewModel.launchReporting` has the same shape **without** the
rethrow, which is a pre-existing question for whoever next touches it.

What 1.6c does **not** do: it does not delete a *message* (FR-M18, step 1.7),
and it does not delete from inside a conversation -- the way in is a long press
in the inbox and nothing else. Nothing is archived, blocked or muted here. There
is no multi-select, no confirmation dialogue (docs/10 §5 chose undo instead), and
no label rows are cleaned up, because the app database arrives in 2.1 and that is
the step where "message deleted in our app → label deleted in the same use case"
(docs/04 §3) becomes something to do.

What 1.6d settles:

- **A block is a sender, not a message and not a thread.** `SENDER_PROFILE.blocked`
  is where docs/04 §3 already put it, so what the user blocks is whoever sends,
  on every route they reach the phone by and in every thread they appear in.
  docs/02 §4.1 used to describe a blocked message as "labelled `blocked=true`";
  there is no such column and no label table until 2.1, and the sentence is
  corrected there.
- **The key is the brand, because `SenderParser` already says so.** `blockKey`
  is the `senderKey` overrides are stored against (TC-SP-08, TC-SP-09) plus the
  *kind* of thing it is. So `AX-HDFCBK-T`, `VM-HDFCBK-T`, `VM-HDFCBK` and a bare
  `HDFCBK` are one blocked sender (TC-BLK-02), and `+919876543210`,
  `09876543210` and `+91 98765 43210` are another. A second notion of who a
  sender is would be a second answer to the question the classifier has been
  answering since 0.2a.
- **The kind is half of the key, and TC-BLK-03 is why.** A registered DLT brand
  may be digits -- the pattern is `[A-Z0-9]{2,6}` -- so `56767` can be a short
  code *and* a brand, and `987654` is a legal brand that reads like part of the
  number `9876543210`. Two senders are the same sender when their keys are equal
  **and** their kinds agree, never because one string contains the other. An
  address of no recognisable shape gets `OTHER` and matches only itself.
- **A person-number block keys on the last ten digits**, which is
  `SenderParser`'s existing rule and the length of an Indian mobile number.
  1.6b had the same problem from the other side -- matching a contact's saved
  number against whatever the network put in `address` -- and reached the same
  answer: ADR-0010 joins on the last ten digits *because* `SenderParser` already
  keys a sender on them. So the two rules agree by construction rather than by
  luck, and the reconciliation this step expected to owe is paid. What a short
  code costs differs between them, and sensibly: 1.6b leaves one out of a
  contact-name join, because a number with no ten-digit tail has nothing to
  match on, while a block keeps it as a `NUMBER` key of its own digits -- there
  is no join there, only an equality.
- **The block is consulted once, in the tail both arrival paths share.**
  `ClassifyAndNotify` is where the message is already stored and the
  notification has not been built yet, so one line covers SMS and MMS -- and an
  MMS, whose sender is in a table of its own and may be the one its *waiting
  row* lent it (docs/04 §2), is asked about by the address the stored message is
  under. Putting it in `core:notifications` instead would have meant the rule
  living in two places, since a blocked sender is not a notification built
  differently but a notification not built.
- **Stored, never announced.** FR-M12 asks for the message to be kept, so the
  write has already happened by the time anything consults the block; nothing
  the receive path can do afterwards would unwrite it. `seen` is still set, for
  the reason docs/10 §4 gives: some Android versions post a "new message"
  notification of their own for an unseen row, which would undo the block on
  exactly those phones. `read` is not touched -- the Blocked folder shows what
  has not been looked at.
- **The Blocked folder is a filtered view, and so is the inbox.** There is no
  second store to put a blocked message in: it is in the Telephony provider like
  every other message (which also means another SMS app on the same phone shows
  it, as it shows everything). So one predicate -- `Conversation.blockedBy` --
  decides both lists, and the inbox keeps what the folder drops. A blocked
  message that still showed in the inbox would not be blocked, and two separate
  filters are two things that can disagree.
- **A thread is blocked when every one of its senders is.** One blocked member
  of a group would otherwise hide the messages of people the user has not
  blocked. Their notifications are still suppressed one message at a time, which
  is what FR-M12 actually asks for. A thread whose recipient row has gone names
  nobody and is never blocked -- an empty list answers "are they all blocked?"
  with yes.
- **Blocking is offered where the sender is unambiguous.** The overflow in a
  thread, and only in a one-to-one thread: blocking "the sender" of a group would
  have to ask which of them, and a picker is not something this step builds. The
  route leaves the thread afterwards, because the screen looks identical after a
  block and the inbox it was opened from no longer holds it.
- **Blocked messages stay searchable, which is how a block is undone.** FR-M12
  says nothing about search,
  and search reads the provider, which still holds every blocked message. That is
  deliberate: it is a second way back to a thread the inbox no longer shows,
  beside the Blocked folder itself.
- **The thread's bar moved into `components/`.** Merging 1.7a brought this
  step's overflow and that step's per-bubble actions menu into one file, which
  took `ConversationScreen.kt` to detekt's eleven-function limit. The bar and
  its menu went into `components/ConversationTopBar.kt` -- the same split 1.6c
  made in the inbox and for the same reason: what is left in the screen file is
  the frame the thread is drawn in. Nothing about the bar changed in the move,
  which is what the six conversation baselines verifying untouched says.

- **Where the Blocked folder lives.** `feature:settings`, which docs/03 §1
  already assigns "blocked senders", reached from the inbox's overflow and from
  the `Blocked` route the nav graph was holding open for it. Settings itself is
  still step 1.8.

What 1.6d does **not** do, and the first one matters to a user:

- **A block does not survive the process.** The store is
  `InMemoryBlockedSenderRepository`, because `sender_profile` arrives with the
  encrypted database in 2.1 -- which is the plan's own decision for this step,
  not an oversight. Block a spammer, reboot the phone, and the next message from
  them notifies as if nothing had happened. Nothing is lost but the setting: the
  messages were never deleted, and they are in the inbox again rather than in the
  folder. 2.1 replaces the class and the behaviour stops.
  - **Marker, step 2.1 shipped:** the behaviour did stop -- `RoomBlockedSenderRepository`
    keeps a block across a restart -- but the class was **not** replaced.
    `InMemoryBlockedSenderRepository` stays in `core:data`, with its own test, because the
    `benchmark` build uses it so that the benchmark never opens the real database. Recorded
    in `docs/02` §3.3 and `docs/adr/0006`'s `RepositoryOverrides`.
- Nothing is blocked from a notification, from the inbox row or from a number
  the user types in; there is no block list of raw keys, no "block and delete"
  and no report-as-spam. Blocking from a group thread is not offered (above).
  Unblocking is one tap in the folder, with no confirmation and no undo
  snackbar, because the thing it undoes is itself reversible in one tap.
- The label 2.1 will want for a blocked message is not written, for the reason
  every other label in phase 1 is not: there is nowhere to put it. `ScanInbox`
  classifies it later like any other unlabelled message.

Held to the same standard as the rest of phase 1: **39 mutations applied one at
a time to the thirteen sources this step touches, 35 caught on the first run, 4
survived, and none was rejected by the compiler.** All four survivors are worth
the space, because two of them were code to delete and two were holes:

- **Two were lines no test could tell the difference about, and both are now
  gone.** `blockedBy` opened with `if (addresses.isEmpty()) return emptyList()`
  -- deleting it changed nothing, because `all` on an empty list is true and
  what the function then returns is the empty list, which is its own way of
  saying "not in the folder". The thread with no recipient row left stays in the
  inbox either way. The second was a `.distinct()` on the keys: the provider's
  recipient list does not name anybody twice, so it had nothing to remove. A
  mutation that *does* duplicate the keys is caught, by the group row that
  asserts it rests on two senders -- which is the difference between removing a
  duplicate and removing the code that would have.
- **One was a real hole in the store.** Replacing `blocked.update { it + key }`
  with `blocked.value = setOf(key)` passed everything: no test blocked two
  senders through `InMemoryBlockedSenderRepository` itself, only through the
  fake. In the app that mutation means blocking a second spammer quietly
  unblocks the first. Two tests now block two senders and unblock one of them.
- **One was a real hole in the screen.** `ConversationViewModel.onBlockSender`
  could take `state.title` instead of `state.recipient` with the suite green,
  because every thread in its tests had no saved contact, so the bar's words and
  the thread's address were the same string. For a saved contact they are not,
  and blocking the *name* would store an unparseable address that blocks nobody.
  The test now opens a thread with a contact in it.

Re-run after those changes -- the two deleted lines cannot be deleted twice, so
their mutations were rewritten as the opposite change -- **all 4 are caught**,
and so are the 35 from the first run.

Two mutations the step was written to answer are worth naming because they are
the requirement: blocking on the whole header instead of the brand fails
TC-BLK-02 in four places, and matching a key by containment -- in either of the
two places that compare one -- fails TC-BLK-03. A third, suppressing the
notification *before* the message is written, is caught by the test that asserts
a blocked message is stored at all; the inverse mutation, one that stored
nothing, has no textual form here, because the write happens before the block is
consulted and this use case has no way to undo it.

### 1.7 Message actions and contacts
- Forward, copy, select several conversations or messages for delete / mark read, mark everything read, message details, add an unsaved number to contacts (FR-M17, FR-M18, FR-M20).
- Nothing here needs the app database: every one of these actions reads or writes the provider, or opens the contacts app with an intent. That is why they come before phase 2 and archive does not.
- **Done when:** TC-FWD-*, TC-SEL-*, TC-DET-*, TC-CONT-* pass.

Split, for the reason 1.2 to 1.6 were: six features that share a step and
nothing else. Nine test cases (docs/07 §3.16) is not a step, it is a phase of
one, and the bullet above hides that four of the six touch different screens.

They are in this order for the reason 1.6's three were: **reads before writes,
destructive last.** Details and copy take nothing and change nothing -- the
first draws columns the provider already holds, the second puts a body on the
clipboard. Forwarding writes a message. Adding a contact hands the user to
another app, which is a write this app cannot see the result of. Selection mode
deletes, and it goes last for a second reason as well: TC-SEL-01 ("delete
three, one undo restores all three") is 1.6c's undo window with a set in place
of a thread id, so it is cheapest once that is in `main`.

| Step | What | Tests | Status |
|---|---|---|---|
| 1.7a | Message details, and copying a message's text | TC-DET-01, TC-FWD-02 | **implemented 2026-12-08** |
| 1.7b | Forward a message to another conversation | TC-FWD-01 | **implemented 2026-12-10** |
| 1.7c | Add an unsaved number to contacts, or open the contact it already has | TC-CONT-01, TC-CONT-02 | **implemented 2026-12-10** |
| 1.7d | Selection mode: several conversations or messages for delete / mark read, and mark everything read | TC-SEL-01..04 | **implemented 2026-12-10** |

**Details and copy are one step and not two** because they are the same gesture
on the same bubble: a long press that offers both, and a menu with one item in
it would be built twice. They also share the one thing in this step that is not
a read -- `Message.sentAt`, the `date_sent` column, which details needs and
which nothing had read before (docs/04 §2).

**TC-SEL-03 cannot be fully satisfied in phase 1, and 1.7d must not pretend
otherwise.** It reads "Mark everything read clears every unread count,
including muted and archived threads". Muting is FR-M19 and archiving is
FR-M15; neither exists yet and §2.5 is where both arrive, so in phase 1 there
is no muted thread and no archived thread for the claim to be about. 1.7d
implements the half it can -- every thread the inbox holds goes read -- and
docs/07 §7.2 row 1.7d-a carried the other half until 2.5b closed it (it is now row 2.5-b). What 1.7d
must **not** do is add a `muted` or `archived` column to make the test
assertable: that is 2.5's design decision and FR-M19's own requirement, and a
flag written by the step that marks threads read is a flag nothing reads.


What 1.7a settles:

- **A message has two times, and one of them is usually missing.** `date` is
  when this phone wrote the row; `date_sent` is what the sender's network
  claims (docs/04 §2). FR-M20 asks for both, so `Message` gained `sentAt` --
  and it is `Long?` rather than `Long`, because the column is null, 0 or absent
  far more often than it is a time and `Cursor.getLong` turns all three into 0.
  A details screen that rendered that zero would say a message was sent on
  1 January 1970, which is the blank TC-DET-01 exists to forbid. The two data
  sources fold 0 in with null, each on its own side of the seconds/milliseconds
  divide.
- **The MMS column is in seconds, like its neighbour.** The same multiplication
  `date` has had since 1.5a, in the same place, for the same reason: read raw,
  a photo message is dated to roughly the year 58,000. It is one line of code
  and it is in this list because the mistake is invisible until somebody opens
  the details of an MMS.
- **A received message has no delivery status, whatever its `status` column
  says.** A delivery report is something the *sender* asks for; the column on an
  incoming row holds whatever the app that wrote the row left in it. The bubble
  has made that judgement since 1.2c, and the details screen makes it again
  rather than inheriting it, because this screen is reached without going
  through that one.
- **"No delivery report" is an answer, not an absence.** Most messages never
  had a report asked for and most carriers return none when one was, so the
  common case is the one the line has to read well in. Every value on the screen
  has words for the same reason: a blank answers nothing while looking like a
  bug, and a details screen is opened precisely when something about a message
  is in doubt.
- **The SIM has four states, not two.** A `sub_id` no SIM answers to is a SIM
  that has been taken out. No `sub_id` at all is a row nobody recorded one on --
  which is every row on a single-SIM phone and every row written before 1.4d. A
  `sub_id` with no SIM list to check it against is a refused `READ_PHONE_STATE`,
  which `SimRepository` reports as an empty list and never as an error. Saying
  "no longer in this phone" for the last one would invent a SIM that is probably
  still in the tray.
- **The sender address is shown unresolved, and that is the feature.** FR-M20
  says "as it arrived", and for an Indian inbox that is usually a DLT header
  rather than a number -- a thread titled "HDFC" is exactly where being able to
  check `AX-HDFCBK-T` is worth something. It is also the sentence worth pairing
  with CLAUDE.md's logging rule, which forbids the *other* thing: putting a full
  number in a log outside a debug build. Nothing this step adds logs anything.
- **Copy puts exactly the body on the clipboard.** No sender in front of it, no
  time after it, nothing trimmed -- and no clip *label* either, which is the
  only other string a clip carries and which some paste UIs show: the only
  labels worth having would name the sender.
- **What counts as an OTP is `OtpExtractor`'s question and is asked once.**
  `holdsOneTimeCode` in `core:domain` is three words long and delegates, because
  a second notion of "does this hold a code" would disagree with the first on
  exactly the messages that matter -- an amount, a year and a masked account
  number are the three things that extractor spends most of its rules refusing.
  What crosses the boundary is a `Boolean`: nothing above it has any business
  holding the digits.
- **The sensitive flag is a hint, and it is guarded.**
  `ClipDescription.EXTRA_IS_SENSITIVE` is API 33 and this app's minSdk is 26, so
  on most phones there is nothing to set and the copy still has to happen --
  refusing to copy would take the feature away to protect the user from their
  own paste. Android documents the flag as a rendering hint asking the clipboard
  UI to redact the text, not as security; what it buys is the preview toast and
  the clipboard history not showing somebody's bank OTP to whoever is looking at
  the screen. Whether a given OEM's preview honours it is docs/07 §7.2 row 1.7a-b.
- **The helper is in `core:designsystem` and the decision is not.** Two screens
  copy a message's words -- the bubble now, the OTP chip in 2.3 -- a feature may
  not import another feature, and the flag is the kind of thing that gets set in
  one copy of the code and forgotten in the other. The design system may not see
  `core:domain`, so what it takes is a `Boolean` somebody else decided.
- **The clipboard write is done in the screen, and that is the one departure
  from "state in, events out" in this step.** The rule's subject (docs/03 §2) is
  the ViewModel, and there is still none here. A clipboard is not state: nothing
  comes back from it, there is no failure the user can act on and nothing to
  persist, which puts it in the same family as the `AsyncImage` a bubble draws
  its photo with. Routing it through the ViewModel would buy an interface, an
  implementation of it in a module with no other reason to exist, and a fake, to
  move four lines further from the button that causes them.
- **The way in is a long press *and* a tap.** The long press is what 1.6c
  taught in the inbox. The tap is there because a long press alone is invisible
  to a screen reader unless something declares it, and a bubble has no other tap
  action in v1 for it to compete with. When 1.7d brings selection mode the long
  press starts a selection and the tap keeps the menu.
- **The dialog's body scrolls, and that was found by looking at the baseline
  rather than by thinking about it.** At font scale 2.0 five labelled rows do
  not fit the height a dialog is allowed on a short phone, and `AlertDialog`
  does not scroll its own body: the SIM and the delivery status were simply cut
  off with nothing to say so. The same look found a second thing worth writing
  down -- a `CompositionLocalProvider(LocalDensity)` wrapped around a dialog
  **does not reach inside it**, because a dialog is a window with a composition
  of its own, so the first font-scale baseline recorded was pixel-for-pixel
  identical to the light one. The scale is set on the configuration now, and the
  scroll is pinned by a `performScrollTo`, which throws when there is nothing to
  scroll.


Held to the same standard as the rest of phase 1: **42 mutations applied one at
a time to the eight sources that hold behaviour, 41 caught on the first run, 1
survived, 0 rejected by the compiler.** Two anchors had moved under ktlint's
reformatting -- a `when` branch it had wrapped in braces -- and were rewritten
rather than counted, the way 1.6a's one was. The other three files this step
touches hold no behaviour to mutate: `Message` gained a field,
`ConversationTestTags` gained three names, and `BubbleColours.kt` is 1.2c's
palette moved out of `MessageBubble.kt` unchanged, which is what kept that file
inside detekt's eleven functions when the long press needed a tenth.

The survivor is **the `isNull` check in `TelephonySmsDataSource.sentAtOf`**, and
it is left in. Removing it changes nothing any test can see, and nothing any
*cursor in this repository* can see either: `Cursor.getLong` on a null column
returns 0 on every implementation CI can produce, and `takeIf { it > 0 }` on the
next line already turns that into null. What the check buys is the case the
platform will not promise -- `Cursor.getLong`'s result on a null is documented as
implementation-defined, so an OEM provider is within its rights to throw, and
the rows it would throw on are exactly the ones this feature is about: the
carriers that send no `date_sent` at all. Reaching that from a test means a
cursor written to throw, which means teaching `FakeTelephonyProvider` a mode
that exists for one assertion. Worth recording rather than worth testing, which
is where 1.6c left its own last survivor -- and worth noting that the check also
keeps this read looking like `deliveryStatusAt` three lines below it, where the
same `isNull` is load-bearing because there 0 means "delivered".


What 1.7c settles:

- **FR-M17 is two actions, not one with a condition.** "Add an unsaved number to
  contacts, **or** open the existing contact" is a menu item whose words change,
  and the words are the feature: offering to add somebody who is already saved
  is how a user ends up with two contacts for one person, and it is wrong before
  they tap it. So what travels up from the domain is a `ContactTarget` --
  `Unsaved(number)` or `Saved(lookupUri)` or nothing at all -- and not a number
  and a flag, which would be four combinations of which two mean nothing. The
  intents are ADR-0012's; the exact pages they were taken from are quoted there,
  including the one place two current Android pages contradict each other.
- **Who may be offered it is `SenderParser`'s answer, asked once.** `AX-HDFCBK-T`
  cannot be a contact (TC-CONT-02), and neither can `VM-HDFC1-S`, whose digits
  are part of a registered brand. That second case is the one worth writing
  down: `PhoneLookupContactRepository` has used `any(Char::isDigit)` since 1.2a
  as a cheap pre-filter against a pointless IPC round trip, and read as a *rule*
  it would offer to save a bank. It is left as it is -- `:core:data` may not see
  `:core:classifier` (docs/03 §1) and a pre-filter is not a notion of what a
  sender is -- and the decision is made one layer up, where the classifier is
  visible. A short code is not a number either, which is the same answer 1.6b
  reached from the other direction (ADR-0010: no ten-digit tail to join on).
- **One rule, two surfaces, and it is a function rather than a copy.**
  `contactTargetFor` is shared by `ObserveInbox` and `ObserveConversation` the
  way `nameFor` already is, and for the same reason: an offer that appeared in
  the list and not in the open thread would be a bug nobody could explain. It is
  `internal` and tested by calling it, because from a screen all three reasons
  for no menu item look identical and only a direct test can say which one
  broke -- 1.6a's lesson about a guard applied below and repeated above.
- **It lives in `summarise`, which the Blocked folder also calls.** 1.6d made
  that function the one place a row is built so the two folders cannot disagree
  about a thread, and filling `contactTarget` only in `ObserveInbox` would have
  put a lie in the other one -- a blocked row claiming its sender has no
  contact. The Blocked screen does not offer the action; the summary is still
  true.
- **The thread's entry point is 1.6d's sender overflow, not a bubble's menu.**
  Adding a contact is about the *sender*, which is what that overflow already
  holds; Copy and Details (1.7a) and Forward (1.7b) are about one message. The
  only change to 1.6d's bar is that the menu's condition is now "either action"
  rather than Block alone, because a thread whose sender cannot be blocked may
  still be a number worth saving. The contacts item sits **above** Block, and
  above Delete in the inbox, for this step's own ordering reason: the item that
  hides or deletes goes last, where a mis-tap is least likely to land on it.
- **The hand-off is done in the screen, and that is 1.7a's departure again.**
  Nothing comes back from another app: the user may save, edit or press Back,
  and this app is not told which. There is no failure to act on and nothing to
  persist, so an event, a ViewModel method and a fake would move four lines
  further from the button that causes them. What the user sees on returning is
  the name appearing, and that arrives through the screen's ordinary `Flow`.
- **TC-CONT-01's second half needed no new code, which was worth confirming
  rather than assuming.** The contacts `ContentObserver` in
  `PhoneLookupContactRepository` has cleared the cache since step 1.2a, and the
  path it has to carry here is the awkward one: a *cached miss* -- the state the
  "Add to contacts" offer is made in, and itself a cache entry -- replaced by a
  contact that did not exist when the miss was recorded. There is now a test for
  exactly that, and it asserts the lookup uri as well as the name, because the
  uri is what flips the menu item's words. No second cache was built. What CI
  still cannot see is the round trip through a real contacts app, which is
  docs/07 §7.2's row 1.7c-a.
- **The lookup uri rides along with the name** (ADR-0012). The projection grows
  by two columns on a query that was being made anyway, which is the difference
  between offering "Open contact" for free and paying an IPC round trip per row
  to find out whether it can be offered.
- **A `startActivity` without `FLAG_ACTIVITY_NEW_TASK` needs an activity
  context, and that was found by a test rather than by thinking about it.** The
  flag is excluded deliberately -- TC-CONT-01 is about coming *back* to the
  thread, and a new task is how Back stops doing that -- and the first version
  of `ContactsAppTest` passed the application context and got
  `AndroidRuntimeException`, which is not the `ActivityNotFoundException` the
  helper catches. Both callers pass `LocalContext.current` from inside a
  composition an activity hosts, so the contract holds; the test now uses an
  activity so that it keeps holding.
- **No baseline changed, and no baseline was added, and the second half took
  longer to establish than the first.** Both of this step's controls live inside
  a menu that is closed in every existing baseline, so `verifyRoborazziDebug`
  passes with the images untouched. A baseline *of* an open menu was attempted
  and dropped: capturing the popup's node yields the screen behind it (a
  `DropdownMenu` is its own window and Robolectric does not composite it, which
  only looking at the image showed), `captureScreenRoboImage` plus a
  `waitForIdle` does draw the real menu, and the result is still not
  reproducible -- the press ripple is a platform `RippleDrawable` on the system
  clock rather than Compose's, and advancing both clocks and idling Robolectric's
  looper for five seconds still left `record` and `verify` a ring apart. A
  baseline the next run fails is worse than none, and widening the comparison
  threshold would weaken every other image in the repository. docs/07 §3.16
  carries the three failures so the next person does not rediscover them.

Held to the same standard as the rest of phase 1: **42 mutations applied one at
a time to the eight sources that hold behaviour, of which 40 were results -- 38
caught and 2 survived -- with 2 rejected by the compiler and rewritten rather
than counted.** Eight of the forty are `ContactsApp.kt`'s set run a second time:
`lint` moved `Uri.parse` to `String.toUri` after the first pass, and a mutation
figure measured against code that has since changed is not a figure. All eight
were caught again. Both rejections were the same mutation: "offer
Add when a contact already exists" cannot be written by flipping
`if (contact == null)`, because the else branch then smart-casts `contact` to
null and `contact.lookupUri` stops compiling. The third form -- which returns
nothing for an unsaved number and `Unsaved` for a saved one -- builds, and
`ContactTargetingTest` catches it by name. The files this step touches that hold
no behaviour were not mutated: `ContactTarget` is a sealed pair of data classes,
`Contact`, `ConversationSummary` and `ConversationDetail` each gained a field,
and the two test-tag objects gained names.

**Both survivors were answered, and only one of the two answers was a test.**

The first was **the `?: return null` on the lookup key** in
`PhoneLookupContactRepository.lookupUri`. Replacing it with `.orEmpty()` changed
no answer anywhere, and the reason is in the platform rather than in the test
suite: `Contacts.getLookupUri` is documented as returning null "if unable to
construct a valid lookup URI from the provided parameters" and does exactly that
for a key that is null *or* empty. The guard could not be reached, so it was
deleted rather than tested, which is where 1.6c's `PendingDelete.lastMessageAt`
ended up. `lookupUri` is now one expression that hands both columns to the
platform and lets it answer; the mutation that then became possible -- `?.toString()`
to `.toString()`, which turns a missing key into the *string* `"null"` -- is
caught.

The second is the one worth the paragraph: **`ConversationViewModel` dropping
`contactTarget` on its way from the use case to the state.** It is a
pass-through of one field, it survived the entire suite, and the shape of the
hole is the thing to notice -- `ObserveConversationTest` asserts the field on
the `ConversationDetail`, and `ConversationContactsTest` hands the screen a
state that already has it, so the one line joining them was asserted by nobody.
A mutation of it is a feature that is dead in the running app with every test
green. That got a test (`ConversationViewModelTest`), and the re-run catches it.
The inbox has no matching hole because `InboxViewModel` passes whole
`ConversationSummary` objects through and copies no fields out of them.

What 1.7c does **not** do: it does not pick a contact (FR-M7's picker is the
compose screen's, step 1.6), does not edit or delete one, and does not read a
contact's other numbers. It offers nothing for a group thread or for a thread
whose messages come from two addresses -- which of the two would be saved is not
a question this app can answer for the user -- and nothing for a sender the
contacts provider could never hold. It builds no cache: the one 1.2a wrote is
the one TC-CONT-01 depends on, and a second would be a second thing to
invalidate.

Two of the 41 are worth naming for what they say about the tests rather than
the code. **Dropping `date_sent` from the projection failed 75 of 149 tests in
`:core:data`**, not 1: `getColumnIndexOrThrow` is what the reader uses, so a
column missing from the projection takes every read of that table with it. That
is the shape a mistake in a projection really has, and it is worth knowing it is
loud rather than silent. And **"a long press no longer opens the menu" failed 15
tests**, because the tap and the long press are the same handler: the pair that
makes the menu reachable with a screen reader also means neither can be deleted
quietly.



What 1.7b settles:

- **Forwarding is not a write, so it is not a use case.** `docs/02` §3.2 listed
  a `ForwardMessage` beside `DeleteMessages` and `MarkRead`, "taking a list".
  There is no such class and ADR-0011 says why: the one argument a forward needs
  is the recipient, and at the moment the user taps Forward nobody has chosen
  one -- choosing one *is* the feature. What forwarding does is open the
  composer step 1.4e already built, with the body in it and the recipient box
  empty; the write is that screen's own `SendMessage`, once the user has typed
  somebody. FR-M18 is singular about this and plural about the rest ("forward
  *a* message"), which is also why 1.7d's selection mode lists delete and
  mark-read and not this. `docs/02` §3.2 is corrected in this PR.
- **The body is the body.** Not `Fwd:` and the body, not the sender and a colon,
  not a quote marker, not a time -- and not trimmed either. Three reasons, in
  increasing order of how much they matter: TC-FWD-01 says "with the body"; a
  prefix is a word the user did not write, in a message about to go out under
  their own name, which they then have to delete; and an SMS is billed per 160
  characters, so a prefix can turn one message into two. The test asserts
  equality rather than `contains` for exactly that reason -- every one of those
  additions passes a looser assertion.
- **No recipient is the feature, not an omission.** Pre-filling `message.address`
  would make the obvious gesture -- type nothing, press send -- post somebody's
  own message back to them. It is the one mistake in this step that would look
  like a convenience in a screenshot.
- **Both of those are decided in `:app` and tested there.** What a destination's
  arguments are is the graph's business (`docs/03` §3.4), so the decision is one
  named function, `Compose.forwarding(message)`, rather than a `Compose(body =
  ...)` written inline at its single call site. Naming it is what gives the two
  claims a layer to be asserted *at*: 1.6a's lesson is that a rule only an outer
  layer is ever asked about is a rule whose deletion nothing notices, and the
  screen cannot see which arguments a route was built with.
- **"The original thread is unchanged" is a claim about absences, and the
  absences are in three places.** Forwarding itself calls nothing: the menu item
  closes the menu and reports the message. So the claim is asserted as the four
  events this screen *has* going unused (`ConversationForwardTest`), `onSend`
  being the sharp one -- it would put a new row in the thread the user was
  reading, which is the row TC-FWD-01 forbids. The provider half is about the
  send that comes later, and it has two parts worth holding apart
  (`TelephonyMessageRepositoryForwardTest`): the forwarded row names no
  `thread_id`, so the provider threads it on *who it is going to*; and nothing
  updates or deletes a row of the thread it came from, so that thread is not
  re-dated into the top of the inbox and nothing in it is marked.
- **A forward back to the original sender is allowed and lands in that thread.**
  It is the one case that looks like a violation and is not. What TC-FWD-01
  forbids is this app pre-filling that recipient; the user choosing them is
  ordinary, and the provider puts the message where the address says. The test
  for it exists because the opposite -- special-casing it -- is a plausible
  wrong reading of the requirement.
- **v1 forwards text and only text, and that is the step's one real scope
  decision.** An attachment is not a string: its bytes are part rows
  (`docs/04` §2), carrying one means inserting a message, copying each part and
  calling `sendMultimediaMessage` -- i.e. *sending* an MMS, which v1 does not do
  at all (FR-M5: MMS is received, not sent). That is a different job from
  pre-filling a text field and it is not in phase 1. So the menu item is absent
  where it would lose something, which is `canBeForwarded`: a message whose
  whole content is its words. An SMS with a body passes; a text-only MMS passes,
  and such rows are real -- a subject, or a body too long for one SMS. A photo
  does not, **and neither does a photo with a caption**: forwarding the caption
  would send half the message with nothing saying so, and "one menu item fewer
  on a photo" is the better of the two failures. Nothing offers a Forward that
  would open an empty composer.
- **That guard has one clause and not two.** A message still at the carrier
  (step 1.5d-i) must not be forwardable either, and it needs no clause of its
  own: a waiting row has an empty body by construction, so `body.isNotBlank()`
  already answers it. Writing `waiting == null` as well would be a guard nothing
  can reach -- a mutation survivor arranged in advance, which is what 1.6c's
  dead `PendingDelete.lastMessageAt` was. It has a test instead of a clause.
- **`onForward` has no default value, and that is a choice with a cost.** A new
  parameter on `ConversationScreen` is the one change in this codebase that
  breaks branches git calls clean: a new test file on one side and an untouched
  composable on the other produces no conflict and a tree that does not compile.
  1.6d found that with `onBlockSender`; this step was told and hit it anyway on
  the merge from `main`, in the test file it had itself just written, and fixed
  it by hand. A default of `{}` would make the merge quiet and the feature dead
  -- a call site added by somebody else would draw a Forward that does nothing
  -- so the parameter stays required, as `onBlockSender` and `onRetry` are. The
  rule it leaves behind is 1.6d's: a clean `git merge` is not evidence, a build
  is.
- **The menu is its own composable now.** A third item took `MessageRow` towards
  detekt's method length, so the whole `DropdownMenu` came out as
  `MessageActions` -- the same split `RetryButton` got out of `MessageBubble` in
  1.7a, for the same reason and with the same consequence: the copy's four lines
  moved with it, so 1.7a's paragraph about doing the clipboard write in the
  screen now sits on the menu rather than on the row.

Held to the same standard as the rest of phase 1: **24 mutations applied one at a time to the four sources this step writes and the
two it leans on, 19 caught on the first run, 4 survived, 0 rejected by the
compiler.** One of the 24 had an ambiguous anchor rather than a wrong one -- the
text matched on appears in both halves of `toContentValues`, incoming and
outgoing -- so it was rewritten and re-run the way 1.6a's and 1.7a's moved
anchors were, and it is caught. Of the 23 that landed as written, 19 were caught
and 4 survived; one of those four is now a test, so the figures the step ends on
are **21 caught, 3 survived**. The two files this step touches that hold no
behaviour were not mutated: `ConversationTestTags` gained a name and
`strings.xml` gained a word.

**One survivor became a test; the other three are one finding.**

The test: `canBeForwarded` reads `body.isNotBlank()`, and `isNotEmpty()` in its
place changed no answer any test could see. A body of nothing but whitespace is
a body with nothing in it, and forwarding one opens a composer that *cannot
send* -- `ComposeUiState.canSend` wants a non-blank draft too -- so the user
would be looking at an empty box with a dead button and nothing saying why. The
code was already right; what was missing was a case, and the case is one line.

The other three are the same hole from three angles: **nothing in this
repository launches a navigation graph or a route.** Making the graph's
`onForward` do nothing survives; replacing `Compose.forwarding(message)` at its
one call site with `Compose(message.address, message.body)` survives; and
dropping the callback in `ConversationRoute`'s pass-through survives. That is
not a finding about 1.7b -- it is true of every wiring line in
`SmsOrganizerNavHost`, the three that were there before this step included --
and it is the argument for putting the decision in a *named* function: every
mutation **inside** `Compose.forwarding` is caught, so what is uncovered is
which arguments the single call site passes and not what those arguments mean.
Closing it needs a test that launches the `NavHost` with a
`TestNavHostController` and an `AppContainer`, which is a kind of test this
project does not have and should not acquire as a side effect of a menu item. It
is docs/07 §7.2 row 1.7b-a instead, where a phone answers it in one tap.

Two of the caught ones are worth naming for what they say about the tests rather
than the code. **Inverting the attachment clause failed six tests, not one**:
Forward then appears only on photo messages, so the "not offered" cases and the
"offered" ones break together -- that pair is what makes the guard's *direction*
visible and not merely its existence. And **"writing a message marks its thread
read" failed six tests in `:core:data`**, most of them nothing to do with this
step: an extra `update` is loud there, because several write tests count updates
rather than looking for one.

What 1.7b does **not** do: it does not forward an MMS as an MMS (above), it does
not forward more than one message (FR-M18 asks for one, and a selection of five
has no single body -- 1.7d must not add it on the way past), and it does not
forward to more than one recipient, because the composer takes one (step 1.4e).
There is no contact picker, so the recipient is still typed or pasted, exactly
as for any other new message. Nothing is undoable because nothing is done: until
the user sends from the composer there is no row, and after it there is an
ordinary sent message with the ordinary Retry on it. No message is marked read,
nothing is re-dated, and no notification is touched.

What 1.7d settles:

- **One undo for the whole selection, not one per row.** TC-SEL-01 asks for
  "delete three, one undo restores all three", and the cheapest reading --
  three of 1.6c's windows -- is the wrong one: three timers expire at three
  moments, so the bar would have to say something different as each ran out,
  and an Undo tapped at the wrong second would restore some of them. So the
  pending set is a `Set<Long>` behind **one** timer and one bar, and
  `isDeletePending: Boolean` became `pendingCount: Int` because the bar now has
  a number to say. Deleting a single conversation is the n = 1 case of the same
  code, which is why 1.6c's own tests still pass unchanged.
- **A message arriving spares its own thread and only its own.** 1.6c's rule
  was "a message arrives, keep the thread" -- there was one thread, so there was
  nothing to decide. With a selection there is: an SMS landing in one of three
  pending threads must not cancel the other two, because the user asked for
  those two to go and nothing has happened in them. It spares the one thread,
  immediately, and the rest are deleted when the window runs out. The
  `spared` set exists so that a second message in an already-spared thread does
  not re-emit anything.
- **The long press's second meaning cost the inbox its menu -- and 1.7c's
  shortcut with it.** This is the one place 1.7d narrows something already
  merged, so it is stated plainly rather than left in a diff. 1.7c (merged as
  e9680ab, after this step was branched) put *Add to contacts* / *Open contact*
  into the inbox row's long-press menu as well as into the thread's sender
  overflow. 1.7d takes that menu, so the inbox's copy goes: a long press cannot
  mean both "select this row" and "open a menu", and there is no other gesture
  on a row to give the menu instead. FR-M17 is **not** narrowed -- the thread's
  sender overflow carries it, which is where 1.7c itself said there is one
  menu, and TC-CONT-01 and TC-CONT-02 are asserted there by
  `ConversationContactsTest`. What is lost is reaching the contacts app without
  opening the thread. If that shortcut is wanted back, the honest place for it
  is an overflow on the inbox's selection bar when exactly one row is selected,
  which is a decision for whoever wants it and not a side effect of this step.
- **The rest of the swap is exactly as §1.6c predicted.** That section chose a long press for delete and said it "will
  probably replace this menu when [selection mode] lands". It has: a long press
  on a row now selects it, the one-item menu is **deleted** rather than left as
  a second way in, and `InboxEvent.DeleteConversation` is deleted with it. Two
  gestures for one action is how a screen grows a path no test covers.
  **That last clause was written before it was true, and it is the third false
  claim this step's own docs audit turned up** (§3.16 has the other two). The
  menu went, but the event, its branch in `InboxRoute` and
  `InboxViewModel.onDelete` all stayed -- reachable only from that dead branch
  and from ten call sites in `InboxViewModelTest`, which is production API kept
  alive by its own tests. All three are gone now and those ten tests go through
  the path a finger takes: `onToggleSelection` then `onDeleteSelected`. The
  rewiring is the risk in that change rather than the deletion, because moving
  tests onto a different entry point is how coverage quietly disappears, so the
  seven mutants on the shared delete path were scored **before** the rewiring
  and the identical seven re-scored after: 5 caught and 2 survived both times,
  none going from caught to survived. One of the two survivors was then closed
  and the other is an equivalent mutant, for 6 of 7 (1.7d `P1`-`P7`, §3.16). The
  conversation screen's version of the swap is the one 1.7a wrote down -- the
  long press selects, the tap keeps the menu -- so neither needed an ADR: both
  were the design's own prediction coming true.
- **Mark everything read is not Mark selected read with a longer list**, and
  that is a fact about this app's data and not a shortcut. Nothing counts
  unread messages: `Conversation.isRead` and `Message.isRead` are Booleans, so
  "everything" cannot be enumerated into a list to pass -- only matched, with
  `read = 0`. It is therefore `MarkAllRead()`, taking nothing, and it lives in
  the inbox's **overflow** rather than in the selection bar: it is not an action
  on a selection, and a bar that mixed "these three" with "all of them" would
  put the most far-reaching item in this step next to the most specific.
- **`MarkRead` cancels no notification; `MarkAllRead` cancels all of them.**
  Marking some of a thread's messages read must leave that thread's badge
  standing, because the rest of it is still unread -- cancelling would tell the
  user they had read something they had not. Marking everything read has no such
  problem and the opposite obligation, so it cancels in a `finally`: a write
  that half-succeeded still leaves badges for messages that are now read, and a
  badge the user cannot clear is worse than a write that failed. Send-failed
  notifications survive both, because they are about the user's own outgoing
  messages. What CI cannot settle is whether "every incoming one" is every
  badge the user can see: `activeNotifications` returns only what this app
  posted, in this process, so grouped notifications and summaries are docs/07
  §7.2 row 1.7d-b.
- **`deleteMessages` takes `MessageRef`, and `docs/03` §3.1's sketch was wrong
  about this twice.** The sketch said `delete(smsIds: List<Long>)`; 1.6c showed
  that a *thread* cannot be a list of ids, and said the signature was "still the
  right one" for FR-M18. It is not: `content://sms` and `content://mms` both
  count `_id` from 1, so a hand-picked selection of five messages needs the pair
  for the same reason a thread did. `docs/03` is corrected in this PR rather
  than annotated, because a signature that cannot be implemented is not a design
  worth keeping.
- **The empty-list guard is behaviour, not tidiness.** `IN ()` is a SQLite
  syntax error, not a match of nothing, so a bulk write handed an empty
  selection would throw rather than do nothing. Both list-taking use cases
  return early and the data sources never build a clause with no placeholders --
  and both halves are asserted, because the guard that is only in the use case
  is a guard the next caller of the repository does not get.

  That sentence was written before it was true, and the audit described in
  docs/07 §3.16 is what caught it. The data-layer half has **four** guards,
  not one -- delete and mark-read, in each of the two data sources, because
  `TelephonyMessageRepository` splits a selection by kind and hands the other
  source an empty list. Only the SMS delete was asserted. The most frequently
  reached of the four was not: almost every real selection is text only, so
  `mmsSource` is handed an empty list on almost every delete. All four are
  asserted now.
- **Both marks filter on `read = 0`.** Not an optimisation: an `update` that
  changes no row still notifies every `ContentObserver` on the table, so
  marking an already-read thread read would wake the inbox for nothing. SMS sets
  `read` **and** `seen`; MMS sets only `read`, because `seen` there is written
  per message by `markSeen` when a notification goes out (docs/04 §2.1).
- **The selection bar offers no Forward and no Archive, and a test says so.**
  Forwarding is singular (ADR-0011) and archiving a conversation is FR-M15 in
  §2.5, so neither belongs on a bar that acts on a set. An absence stated only
  in a comment is an absence that grows back.

- **The mutation run found a named test case with no test behind it, and that
  is this step's real finding.** docs/07 §3.16 claimed
  `ConversationSelectionTest` and `InboxScreenTest` held TC-SEL-04 -- back
  deselects rather than leaving the screen -- and neither did: nothing in the
  repository tested a back press at all, so `BackHandler(enabled = false)`
  survived on both screens untouched. Two more survivors were the same kind of
  thing one layer down: `SystemNotifier.cancelAllIncoming` had no test at all
  (the use case's test only counts that the notifier was *called*), and the MMS
  `read = 0` filter was claimed by a doc row that had only ever asserted the
  SMS one. All of them are closed in this PR, and two guards that turned out to
  be unreachable branches are deleted rather than left untested. The eleventh
  survivor is a fact about the driver and not about the code: screen mutations
  were scored against `testDebugUnitTest`, which runs the screenshot cases
  while comparing them to nothing, so a mutation visible only in a baseline
  could not be caught by it. The full account -- 50 applied, 39 caught, 11
  survived, 0 rejected, then 14 re-applied against the new tests for 11 caught
  and 1 survived -- is docs/07 §3.16, including the one survivor that is an
  equivalent mutant and the reason a comment in `SystemNotifier` was wrong
  about which line keeps a send failure standing.

- **It took step 1.8's hand-off and added the way into Settings**, which is
  why a step about selection mode touches `SmsOrganizerNavHost.kt`. 1.8 built
  the Settings screen and registered its route but could not add the inbox's
  overflow item, because this step was rewriting `feature:inbox` at the same
  time, and it left the item to whichever step landed second (§1.8). This is
  that item: `InboxTestTags.SETTINGS`, `InboxEvent.OpenSettings`, a third
  `DropdownMenuItem` placed after *Mark everything read*, one string, the
  `InboxRoute` branch and `onOpenSettings = { navController.navigate(Settings) }`.
  No screenshot baseline was re-recorded for it, and 1.8's reason for deferring
  it said four would have to be -- a menu is its own window and is closed in
  every committed baseline, which §1.8's bullet is corrected to say.
  **Six mutations, four caught and two survived**, and the two are the same
  structural gap for every destination this app has rather than anything about
  Settings: nothing in this repository launches a `NavHost` and there is no
  `InboxRoute` test, so neither the route's dispatch nor the `navigate()` call
  is observed by any test, here or for the six that came before. `docs/07`
  §3.22 records both survivors with the identical `OpenBlocked` mutant that
  would survive beside them, and `docs/07` §7.2 row 1.8-d -- which could not be
  run at all before this item existed -- is now the only thing that exercises
  those two layers.

What 1.7d does **not** do: it does not add a `muted` or `archived` column to
make TC-SEL-03 assertable (above), it does not give the inbox a "select all",
and it does not count anything -- the unread count TC-SEL-02 names is still
owed, and docs/07 §3.16 says so rather than letting the test read as satisfied.
Selecting a conversation and selecting a message are two independent selections
with two separate undo windows, deliberately: they act on different things and
share no state, and `MessageSelection` is the shape to copy if a third ever
appears.

### 1.8 Settings and theme (`feature:settings`, `core:datastore`)
- The Settings screen, DataStore, and the first preference in it: Light / Dark / follow the system (FR-U1), read by `SmsOrganizerTheme`, which today only follows the system.
- **The preference is read by `SmsOrganizerAppTheme` in `:app`, not by the theme this line names.** "read by `SmsOrganizerTheme`" was written before the boundary was checked: `core:designsystem` may not see `core:domain` (docs/03 §1), so the composition root collects the preference and hands the theme a `Boolean` (ADR-0013).
- Small on purpose, and early on purpose: it is the screen every later preference needs somewhere to live (auto-clean in 2.3, app lock in 2.8), and it is the cheapest thing in the backlog that the user sees.
- **Done when:** TC-THEME-* pass, including a dark screenshot baseline taken with the setting rather than the system.

Held to the same standard as the rest of phase 1: **22 mutations applied one at
a time to the six sources this step writes, 20 caught, 2 survived, 0 rejected
by the compiler once one anchor had been rewritten.** The first run came back 18
caught, 3 survived and 1 rejected; the rejected one and one of the survivors
were each dealt with and re-run, which is where the final figures come from.

**The rejected one was an anchor, not a finding.** Removing the corruption
handler by deleting its *value* left `corruptionHandler = scope = scope`, which
Kotlin will not compile -- and docs/07 §7.4 is explicit that this reads exactly
like a survivor if the harness is not watching the clock on its result files.
Rewritten to delete the whole argument and re-run: **caught**, by the test that
a settings file which cannot be *parsed* is replaced rather than poisoning every
read.

**One survivor became a test.** Deleting `selectableGroup()` from the three
choices changed nothing any test could see, because it changes nothing anybody
can *see*: it leaves no pixel, moves no tap and fires no event. What it changes
is what TalkBack says -- "2 of 3, selected" against three unrelated buttons --
which is NFR-7's business and has to be asserted as a semantics property or not
at all. It is now one line in `SettingsScreenTest`, and the mutation is caught.

**The two that are left are both answers rather than holes.**

- **`SharingStarted.WhileSubscribed(5s)` → `Lazily` in `SettingsViewModel`
  (1.8 M14).** Survived at this step, and the reason given here for leaving it --
  that testing it would pin the implementation rather than the behaviour -- was
  wrong, and has been withdrawn. The behaviour is that the provider query is
  *released* when no screen is watching, which a subscriber count on the fake
  repository's flow asks directly, with no Compose and no recomposition in it,
  and which any other way of holding the query across a rotation would satisfy
  equally. It is pinned for `InboxViewModel`, where the upstream is a
  `ContentObserver` and a debounced re-query, by `InboxUpstreamLifetimeTest`
  (docs/07 §3.11) -- where `Lazily` fails it. `SettingsViewModel` itself is
  still unpinned, on purpose; the same section says why.
- **Reordering `ThemePreference`'s three values.** This one survives *because
  the design is right*, and it is the only mutation in this step worth running
  for the survivor rather than for the catch: the stored value is the enum's
  **name**, so the order of its declarations cannot change what a user's phone
  reads back. Had the store written an ordinal, the restart tests would have
  failed on it -- which is exactly what `the theme is stored by name` asserts
  from the other side. A test that re-ordered an enum to prove it would be
  testing the compiler.

Two of the 20 are worth naming for what they say about the tests rather than the
code. **Making `isDarkTheme` ignore its argument and read the system failed 8
tests across three modules** -- the design system's resolution tests, the
settings screenshot baselines and the app's theme test -- which is the shape
this mistake really has: one function, every screen. And **mutating the
`RadioButton`'s `selected` to a constant `false` failed 3 tests, all of them
screenshots**: the semantics assertions pass, because `Modifier.selectable` on
the row is what carries the selection to a screen reader, and only the committed
images notice that the filled dot has gone. That is the pair working as
intended -- the semantics test and the baseline look at different halves of the
same row, and neither covers the other.

The two files this step adds that hold no behaviour were not mutated:
`SettingsTestTags` is six names and `strings.xml` is seven strings.

The gate (`docs/07` §5, whole repo, each command on its own with its exit code
read directly): `assembleDebug`, the two benchmark APKs, the
`connectedBenchmarkAndroidTest --dry-run`, `test verifyRoborazziDebug`,
`ktlintCheck detekt lint`, and the two Python checks -- **all green**. The test
run was made after deleting every `build/test-results` directory and with
`--no-build-cache`, so the figure below came out of tasks that were watched
executing rather than restored (`docs/07` §7.4):
**1,077 tests, 0 failures, 1 skipped** -- the pre-existing `@Ignore` on
TC-OTP-10. `main` carried 1,030, so this step adds 47.

Step **1.7c landed on `main` while this one was in flight**, and the whole gate
was run again on the merged tree rather than on the merge's silence: a clean
`git merge` is not evidence, which is the lesson 1.6d, 1.7b and 1.7c each paid
for in turn. Both conflicts were in files every step appends to -- the ADR index
and §7.2 -- and both were resolved by keeping both sides. **All seven commands
green again, 1,120 tests, 0 failures, 1 skipped**, all 94 result files produced
by that run. 1.7c's 43 tests and this step's 47 are both in that figure. The
four device rows had to be renumbered, and every reference to them in six files
moved with them. (Those were §7.2's globally-numbered rows, which is the
scheme this near-collision ended: the rows now carry step-scoped ids that no
other step can allocate, so the numbers in that sentence no longer name
anything -- see docs/10 §4 and §7.2.)

**`core:datastore` was created here**, which is what takes the module count from
17 to 18 and gives `tools/check-module-boundaries.py` an eighteenth rule. Its
whole public API is one function --
`preferencesSettingsRepository(context): SettingsRepository` -- and the
`DataStore<Preferences>` type never leaves it. ADR-0013 is the decision; what
follows is what it costs and what it deliberately leaves alone.

- **Preferences DataStore, not Proto.** `docs/02` §3.3 left the choice open
  ("Proto or Preferences") and this is the step that had to make it. What the
  app will ever keep here is a handful of independent scalars -- a theme now, an
  auto-clean interval and an app-lock flag later (FR-S8, FR-P1) -- and Proto
  would put a protobuf plugin, a `.proto` file and a generated-source directory
  into the build to hold them, with a schema change for each new preference.
  Preferences costs a string key each and no version bump. It is not a one-way
  door: the thing above it is an interface.
- **The interface is in `core:domain` and the implementation is in
  `core:datastore`,** which is the split every other repository in this app
  already has (`Notifier`, `SimRepository`, `MessageRepository`). It is what
  lets `SettingsViewModel` and `FakeSettingsRepository` talk about settings
  without a `Context`, and it is why the fake could go into `core:testing` with
  every other fake rather than being written twice. **Two rows of `docs/03` §1's
  table are corrected in this PR** as a consequence: `core:datastore` may see
  `core:domain` (it implements an interface from it), and `feature:*` may **not**
  see `core:datastore` (it has no reason to -- it sees the interface). The second
  is a boundary getting tighter, not looser.
- **`SmsOrganizerTheme` cannot read the preference, and the plan's one-line
  summary of this step says it can.** The theme is in `core:designsystem`, which
  `docs/03` §1 forbids from seeing `core:domain` -- a component that could reach
  a repository would be a screen. So the reading happens one layer up, in
  `SmsOrganizerAppTheme` in `:app`, wrapped around the whole nav graph; the
  design system gets `isDarkTheme(ThemePreference)`, which maps a value in
  `core:model` to the `Boolean` the theme already took. `docs/06` §1.8's bullet
  above keeps the plan's own words and now carries a marker saying where the
  reading really happens; what a plan line cannot describe is which module may
  import what.
- **`SmsOrganizerTheme`'s signature did not change, and that was a decision, not
  an oversight.** Changing `darkTheme: Boolean` to `theme: ThemePreference`
  would have rewritten every `SmsOrganizerTheme(darkTheme = true)` in
  `feature:inbox`, `feature:conversation`, `feature:compose`, `feature:search`
  and `feature:settings` -- four of which step 1.7d is editing in parallel, and
  two of which it owns outright. 1.7b's lesson was that a composable's signature
  is the one change in this codebase that produces a clean `git merge` and a
  tree that will not compile. The gain would have been one fewer named function.
  An *overload* is worse than either: both would have defaults for every
  parameter, so `SmsOrganizerTheme { }` -- which a dozen previews and tests write
  -- stops compiling with an ambiguity.
- **The choice is stored by name, not by ordinal.** `"DARK"`, so that adding a
  fourth `ThemePreference` or reordering the three cannot silently turn one
  user's choice into another. A name nothing answers to -- which is what a
  downgrade from a later version leaves on disk -- reads as `FOLLOW_SYSTEM`,
  FR-U1's own default, and so does a file that cannot be read at all. That last
  one matters more than it looks: the flow is collected by the theme wrapped
  around every screen in the app, so an `IOException` let through there is a
  blank app over a colour. Only `IOException` is swallowed; anything else is a
  bug and stays loud.
- **There is no loading state, and every other screen in this app has one.** The
  pair a spinner exists for -- "nothing is there" against "not read yet" -- does
  not exist for a preference: `FOLLOW_SYSTEM` is both FR-U1's default and what
  the screen shows for the frame before DataStore answers, so for a user who has
  never chosen, the placeholder and the answer are the same state.
- **The cost of that is real and is not hidden.** A user who chose Dark gets one
  frame of light at every cold start, because DataStore's first value is
  asynchronous. The fix would be a blocking first read at startup, which
  `docs/03` §4 forbids in production code -- and which is not worth an exception
  granted on a guess. It is `docs/07` §7.2 row 1.8-a instead: a phone can say
  whether it is visible, and "it looked wrong on a phone" is the reason that
  would earn the exception.
- **The window behind Compose still follows the system, not the setting.**
  `res/values/themes.xml` and `res/values-night/themes.xml` are chosen by Android
  from the night resource qualifier before any Kotlin runs, so with Dark picked
  on a light phone the window background and the system bars are light. Compose's
  `Surface` covers the window, so what is left is the startup frame and the bar
  icons. Row 1.8-c asks a phone how much of it a user actually sees; fixing it means
  deciding about edge-to-edge and the system bar appearance, which is a design
  pass and not the first preference.

**What 1.8 deliberately does not do.**

- **It does not add the Settings item to the inbox's overflow; step 1.7d did,
  and `docs/07` §7.2 row 1.8-d is runnable because of it.** `feature:inbox` was
  being rewritten by 1.7d -- selection mode -- at the same time as this step, so
  the item was left to whichever step landed second rather than written into a
  file two steps were editing. It is six files and one line each:
  `InboxScreen.kt`, `InboxTestTags.kt`, `InboxUiState.kt`, `InboxRoute.kt`, that
  module's `strings.xml`, and `SmsOrganizerNavHost.kt` in `:app`.
  **One reason given here for deferring it was wrong, and it is worth correcting
  rather than quietly dropping:** this bullet said the four inbox baselines
  would have to be re-recorded and that 1.7d was re-recording them anyway.
  Neither half holds. A `DropdownMenu` is its own window and is closed in every
  committed baseline -- which is 1.7c's finding, already written down in
  `docs/07` §3.16 -- so adding a menu item changes no pixel in any of them, and
  no baseline was re-recorded for this. The real reason to defer was the
  conflict in `feature:inbox`, which was reason enough on its own.
- **It does not put the Blocked folder inside Settings.** `docs/03` §1 has had
  both in `feature:settings` since phase 0.1, and a "Blocked senders" row here
  would be the natural second entry -- but the inbox's overflow already reaches
  it (step 1.6d) and a second path to one screen is not a feature while this
  screen holds one preference.
- **It adds no second preference.** FR-S8's auto-clean and FR-S11's OTP masking
  belong to 2.3, FR-P1's app lock to 2.8, and each needs machinery this step
  does not build. The point of 1.8 is that they each cost a row when they
  arrive.
- **It does not touch the `benchmark` build.** The benchmark APK never opens
  Settings and reads no preference; `SmsOrganizerAppTheme` resolves to
  `FOLLOW_SYSTEM` there, which is what it did before this step.

**The tests, and what each one holds** (`docs/07` §3.22 says where each TC-THEME
row lives):

| Test | Module | What would be wrong if it failed |
|---|---|---|
| `ThemeResolutionTest` (9) | `core:designsystem` | Each of the three choices against a phone in light mode *and* in dark mode -- six cases, because "Light" is only a preference if it beats a phone that is in dark mode. Then: follow-the-system flips mid-composition and a chosen theme does not, and the boolean reaches the colour scheme and changes it in place |
| `DataStoreSettingsRepositoryTest` (11) | `core:datastore` | The choice survives a restart, every one of the three does, the value on disk is the enum's *name*, a name nothing answers to and the wrong case both read as the default, a file that cannot be read is the default rather than an exception, anything that is not an IO failure still comes out, and a file that cannot be *parsed* is replaced rather than poisoning every read |
| `SettingsViewModelTest` (5) | `feature:settings` | What the screen is told before the store answers, what it is told after, that every choice reaches the store as itself, and that a choice made anywhere else still arrives -- nothing is remembered here about what was tapped |
| `SettingsScreenTest` (10) | `feature:settings` | The three choices are offered, the stored one is filled in, each row reports *its own* preference, a tap on the current choice is not swallowed, the back arrow is announced, the three are one radio group with exactly one answer, and every row is a 48 dp target |
| `SettingsRouteTest` (4) | `feature:settings` | The round trip: a tap reaches the store and the store fills the radio in; a choice already stored is filled in on open; Back goes up and stores nothing |
| `SettingsScreenshotTest` (3) | `feature:settings` | **TC-UI-09**, and **TC-THEME-04** in `settings_dark.png`: there is no `night` qualifier in the class, so the only thing making that baseline dark is the setting |
| `AppThemeTest` (5) | `:app` | The app opens in the stored theme, a phone in dark mode is followed or overridden as the choice says, and a choice changing under a running composition recolours it with nothing recreated |

The screenshot assertions are about **luminance** in `AppThemeTest` and about
images everywhere else. `SmsOrganizerAppTheme` deliberately leaves dynamic
colour on -- the app wants the user's wallpaper palette -- so on API 31+ neither
scheme is the canonical Material one and "is it `lightColorScheme()`" is not a
question with a stable answer. "Dark is darker than light" is, and it is the
claim a user would make.

**Phase 1 exit:** Naruto uses the app as the default for 7 days without losing a message.

## Phase 2: Smart inbox (MVP, ~4 weeks + 2 weeks daily use)

### 2.1 Encrypted DB and labels (`core:database`)
- `AppDatabase` with SQLCipher, `KeyManager`, entities from `04-data-storage.md`, DAOs, `LabelRepository`.
- Wire the real classifier into `ProcessIncomingSms`.
- **The classifier is already wired; 2.1 does not wire it.** "Wire the real classifier into `ProcessIncomingSms`" was written before step 1.3b did it: `AppContainer` passes `classify = classifier::classify` to both `ProcessIncomingSms` and `ProcessIncomingMms`. What 2.1 adds is saving the verdict as a label *before* the notification, and reading the sender's stored override into `SmsInput.senderOverride`.
- **Done when:** TC-DB-*, TC-KEY-* pass; DB file is unreadable with plain `sqlite3`.
  - **Marker, not a rewrite: the encryption half of this is still open.** "Unreadable with
    plain `sqlite3`" cannot be shown by any JVM test (Robolectric cannot load SQLCipher,
    `docs/07` §3.10); it is `docs/07` §7.2 row 2.1-b, and until a phone clears that row the
    plan reads as done with this part of its exit criterion unmet.

### 2.2 Tabs, first scan, move-to
- `ScanInbox` + `InboxScanWorker` with progress; three tabs with unread counts; "Move to…" with undo; "Why this category?" dialog (a dialog, not a sheet: a few lines read and dismissed, as the message details are; from the conversation's overflow, step 2.2d).
- `ReconcileWorker` (step 2.2e, ADR-0019): removes the labels of messages deleted elsewhere and recomputes the category cache of their threads, nightly and once at process start after the first scan; **and the app's own deletes drop their labels** (`ForgetLabels`, called from `DeleteConversation` and `DeleteMessages`, and from auto-clean in 2.3). It deletes only derived rows, never `sender_profile`, and refuses a mass delete. It does **not** label anything (below, `docs/04` §3).
- **Done when:** first scan of 10,000 SMS < 60 s on a mid-range device; TC-SCAN-*, TC-MOVE-*, TC-DB-03 pass.
- **The tab bar scrolls; it is never squeezed to fit** (owner's direction on 2.2b). The three tabs -- Personal, Transactions, Promotions -- are a `PrimaryScrollableTabRow`: each tab is as wide as its own label plus its unread count, the label is never shortened, abbreviated or wrapped, and the count sits **beside** the label inside the tab, not over it. At a phone's width a fixed three-way split broke "Transactions" mid-word, and at font scale 2.0 (NFR-7) three whole labels with counts fit no phone, which is the reason the row scrolls; the selected tab scrolls into view. FR-S2 says nothing about layout, so this is a new UI decision and not a change to a documented one, and it needs no ADR.
- **The 60 s is not proven by this step's tests.** "first scan of 10,000 SMS < 60 s on a mid-range device" is a device measurement (docs/07 §7.2, row 2.2-a), and so is whether the scan starts promptly: it runs as ordinary work, with no bounded wait before it starts (ADR-0018). Until that row is cleared this step's exit criterion is open, whatever the unit tests say.

### 2.3 OTP actions, auto-clean, and the call warning
- Copy OTP notification action + OTP chip (**2.3a**, `docs/07` §3.11); `AutoCleanWorker` + settings (**2.3c**, FR-S8 as amended, ADR-0021; it deletes **through `DeleteMessages` and so `ForgetLabels`**, ADR-0019: otherwise reconcile's mass-delete refusal would refuse to clean up after our own feature, every night).
- FR-S10/FR-S11: a `CallStateRepository` in `core:telephony` exposing `Flow<Boolean>`, and the warning banner above the message list, the conversation and the OTP chip.
  - **`AudioManager.getMode()`, not `TelephonyManager`.** `MODE_IN_CALL` or `MODE_IN_COMMUNICATION` needs **no permission** and is true for app-based calls as well, which is where much of this fraud actually happens. `TelephonyCallback.CallStateListener` needs `READ_PHONE_STATE` and sees cellular calls only.
  - `addOnModeChangedListener` exists from API 31; below that the mode is re-read on resume and on each incoming message, which is enough for a banner.
    - **Marker, step 2.3b:** "enough for a banner" is false for **TC-CALL-03** below API 31 (a user who hangs up with the screen already open stays under a banner), and "on each incoming message" was not built (a message arriving in the background changes no screen). NFR-5 ("No polling") rules out the obvious fix, a timer. What is built: below API 31 the mode is re-read on resume and on **the user's own interaction with the screen** (`MainActivity.onUserInteraction`, which NFR-5 names as an allowed trigger), so a banner lingers until the next touch and no longer. That fails in the safe direction: it over-warns after a call, and a banner missing during one would expose someone. TC-CALL-03 is API-conditional (`docs/07` §3.21).
  - The honest limit, which the wording has to respect: the app knows a call is in progress, not who is calling or whether they are a fraud. The banner is advice, never an accusation.
- **Done when:** TC-OTPUI-*, TC-CLEAN-*, TC-CALL-* pass.

### 2.5 Organise: archive, pin, mute
- Archive with an Archived folder, pin to the top, mute one conversation (FR-M15, FR-M16, FR-M19), all on `CONVERSATION_META`, which is why they wait for 2.2 (2.1 built the database; 2.2 creates this table, for the tabs' cached category).
- A new message in an archived thread un-archives it and notifies: an archive that silently swallowed messages would be indistinguishable from losing them (NFR-3).
- Swipe to archive, with undo, matching the delete undo from 1.6.
- **Done when:** TC-ARCH-*, TC-PIN-*, TC-MUTE-* pass.

**Split (owner-visible, agreed with the coordinator before any code):** two PRs, which share
`ObserveInbox`, `ConversationSummary`, the inbox screen and both selection bars and so **stack**
unless the owner merges between them.

| Step | Contents | Tests |
|---|---|---|
| **2.5a** | Pin and archive: the writers `conversation_meta` has waited for, the Archived folder, pinned-first ordering in every tab, swipe-to-archive with undo, the arrival rule (ADR-0022), auto-clean's pin guard, the two-scopes menu | TC-ARCH-01..03, TC-PIN-01..02 |
| **2.5b** | Mute, and the real per-conversation unread count for **every** row (FR-S2/FR-M19: three places say a number), the notification suppression, TC-SEL-03's other half | TC-MUTE-01..02, TC-SEL-03 |

What 2.5a settles:

- **Pinned threads sort by their newest message, newest first** (FR-M16). docs/04's older "`pinned_at`
  orders pinned threads among themselves" disagreed with the requirement and lost; `pinned_at` is the
  tie-break and a record. Sorted once in `ObserveInbox`, on the one list the tabs are cut from, so a
  pin is first in its tab whichever tab that is.
- **Pin and archive are per conversation; *Move to...* and *Block* are the sender's.** The two scopes
  share a menu, which is where users get them wrong, so every menu that offers both draws **two labelled
  groups**: *This conversation* (Pin, Mark read, Archive) and *All messages from this sender* (Move to
  each other tab, Block). A group thread has no sender group. The inbox's selection bar holds Archive
  and Delete as icons and the rest in an overflow: four icons left "1 selected" three lines tall at
  320 dp, which the baseline showed.
- **Archiving a pinned thread keeps the pin**; undoing it, or a message arriving, restores the thread
  pinned.
- **A new message un-archives by a write in `ClassifyAndNotify`, after notifying, fail-open**; "archived"
  is a stored flag and **not** derived from `archived_at` against the newest message, because both
  dates are this phone's clock and a clock stepped backwards would then swallow a message silently
  (ADR-0022, which also records the residual risk and why archive's undo needs no timer).
- **The Archived folder** is a screen of its own (`ObserveArchived`), reached from the inbox overflow;
  a swipe brings a thread back, with an undo. Archiving from inside a thread leaves the thread (there is
  nobody left to show an undo bar to); the way back is the folder.
- **Auto-clean never deletes in a pinned conversation** (ADR-0021's hand-off) and fails the run, rather
  than guessing, if it cannot read the pins.
- **`SwipeToDismissBox` draws its background behind the content**: drawn at rest it tinted every row
  and the existing baselines caught it (the bar's background now shows only while dragging, and the
  content has an opaque surface).

What 2.5b settles:

- **Mute is per conversation and read at arrival, failing open** (ADR-0023). `ClassifyAndNotify` asks
  `isMuted(threadId)` after storing and classifying; a muted message is stored, labelled, marked
  *seen* (so the platform does not announce it) and **not** marked read (so the thread keeps its count),
  and un-archives its thread silently. A mute that cannot be read notifies, for ADR-0015's reason.
  `sender_profile.muted` (the sender's) is not touched: muting one thread does not silence another
  thread of the same sender.
- **The unread count is a number on every row**, not a dot for some and a number for others (the
  coordinator's reading of FR-S2, FR-M19 and TC-MUTE-01, which all say a number). It is read **with the
  conversation list**: one provider query per table (`sms`, `mms`), unread **received** rows only,
  `thread_id` as the one column, counted in memory and summed per thread -- no query per thread. Drafts
  and failed sends are excluded so the number is one the user can explain; an MMS still waiting at the
  carrier counts. A count of 0 on a thread the provider flags unread is drawn as the dot, never as nothing.
- **The tab badge still counts unread conversations** (FR-S2), muted or not.
- **TC-SEL-03's other half** is closed here: muted and archived are this app's flags, not provider
  columns, so *Mark everything read* -- one statement per table with no thread named -- reaches every
  thread; `TelephonyUnreadCountTest` proves every count is 0 afterwards. docs/07 row 1.7d-a became device
  row 2.5-b.
- **Mute joins the two-scopes menu** under *This conversation* (inbox selection overflow and the
  thread's overflow). The row draws a mute mark beside the pin, and a muted row's badge is drawn quietly.

### 2.6 Scheduled send
- Pick a time, store the message in `SCHEDULED_MESSAGE`, fire with `AlarmManager`, re-arm on boot (`BOOT_COMPLETED`), edit or cancel before it fires, say so plainly when it fails (FR-M21).
- The row is **not** written to the provider until it is sent (docs/04 §3): a future-dated row in `content://sms` reads as already sent to every other app on the phone.
- Exact alarms need a justification on Android 12+; a scheduled message is one of the categories Google names, but check the policy before shipping.
- **Done when:** TC-SCHED-* pass, including one that survives a reboot.

**Split (agreed with the coordinator before any code; the ground rules are ADR-0024):** three PRs in a chain,
because the fire path and the Scheduled list are shared.

| Step | Contents | Tests |
|---|---|---|
| **2.6a** | The engine: `scheduled_message` (migration 2→3), `ScheduleMessage` / `FireScheduledMessage` / `RearmScheduledMessages`, the `AlarmManager` implementation, the alarm and re-arm receivers, the `SCHEDULE_EXACT_ALARM` line with its ADR. **No UI**: a message can be scheduled from a test and fires. | TC-SCHED-01, 02, 03, and 04's domain half |
| **2.6b** | The picker in the composer, the **Scheduled** screen from the inbox overflow (edit, cancel), the inexact-alarm notice with its button to the system page (the "disabled without the SMS role" state is not separate: see below) | TC-SCHED-04's UI half |
| **2.6c** | Failure and overdue made visible: the notifications for failed, interrupted, missed and vanished, *Send now* / *Discard* for a missed one, Retry from the list | TC-SCHED-05, the overdue boundary, role-lost, the vanished row |

What 2.6a settles (the reasons are ADR-0024's):

- **Exact when granted, inexact and said so when not.** The permission is `SCHEDULE_EXACT_ALARM`, not
  `USE_EXACT_ALARM` and not `setAlarmClock`; Play's current wording on it is **a phase-3 check, not a claim**.
- **A scheduled send is a broadcast**: one alarm per pending row, re-armed on `BOOT_COMPLETED`,
  `MY_PACKAGE_REPLACED`, a change of the exact-alarm grant and process start. No polling (NFR-5).
- **The row decides, never the alarm.** Fire is claimed with one conditional update (a double fire sends once), a
  cancelled row is kept so an absent row is never a cancel, and an alarm for the old time of an edited message arms the
  new time and sends nothing.
- **Overdue is not auto-sent past an hour** (`MISSED`), and a send that died mid-way is `FAILED` with words that say
  it may or may not have gone, never retried on its own.
- **`claimed_at` is a column docs/04's first diagram did not have**: without it a re-arm at process start cannot tell a
  send in flight in *this* process from one a dead process abandoned.
- **2.6a records the states and reports; it does not yet tell the user.** `FAILED` and `MISSED` are in the table and in
  the log, and the notification is 2.6c's: the split says so rather than letting a PR claim FR-M21's last clause.
- **A radio failure after hand-off is the existing path**: the message is an ordinary outgoing message with a failed bubble
  and Retry. A gateway failure leaves *both* a failed bubble and a `FAILED` row; retrying both would send twice, which
  2.6c's Retry must not offer (recorded, not hidden).

What 2.6b settles (each was a question the split left open, and each is a ruling or a decision recorded so a later reader
does not undo it):

- **The Scheduled screen lists `PENDING`, `FAILED` and `MISSED`; cancelled and sent are not listed.** They are tombstones with
  no text (ADR-0024), so a row for them would be a row of nothing: **their only trace is that they disappear.** `FAILED` and
  `MISSED` rows are shown, read-only, with a status line saying they did not go; what the user can do about them is 2.6c's.
- **The empty state says "No scheduled messages" and nothing more. Do not "fix" it back to a warning.** After a lost Keystore key
  the list is empty and cannot say why (docs/04 §4), and the honest-looking answer was a line about key loss on the empty
  screen. It was **ruled out in review**: most people who see that screen have nothing scheduled, so the line is alarm with
  no subject, and for the one person whose messages did vanish it still cannot say that anything was lost. The limit is
  stated where it is true of something the user can see instead: **one quiet line under a non-empty list** ("kept in this
  app's own database until they are sent") and **a line in Settings, Privacy** (kept in protected storage, lost with the
  phone's security key for it). An unreadable store is a different state and says so ("could not be read just now"), because
  a failure to read must never look like an empty list.
- **A cancel is asked first and cannot be undone.** A cancelled message keeps its row and not its text, so there is nothing to put back
  and no undo bar like the Archived folder's; the dialog says so, and names the person, never the number or the text.
- **Edit changes text, time and SIM** of a `PENDING` message, saved only for non-blank text and a time that has not passed;
  losing a race (the message sent or was cancelled while the dialog was open) says "already been sent or cancelled" and
  changes nothing.
- **The clock sits beside send**, enabled exactly when send is, and the picker is a day then a time (Material's two pickers). A
  time that has passed (including this very minute) cannot be confirmed, and **the exact-alarm notice is in the picker, before the user commits**,
  with the button to the system page; the Scheduled screen shows the same notice at the top and re-reads the grant every time
  it is resumed, because nothing is delivered to a screen when the user grants it elsewhere.
- **There is no separate "disabled without the SMS role" state.** The composer has no read-only mode: send is not gated on the role
  and neither is schedule, so the clock behaves exactly like send. Losing the role between scheduling and firing is the fire
  path's case (`FAILED`, ADR-0024) and is made visible in 2.6c.

What 2.6c-i settles (the design note was reviewed before the code, and the copy was reviewed as words before the notifier existed):

- **The double Retry is closed at the source.** `SendMessage.attempt` says whether the row was stored before a refusal; a refusal
  after that leaves the scheduled row `SENT` and quiet (ADR-0024 decision 7), so there is one failed bubble with one Retry and the
  ordinary failure notification. `FAILED` now means "never reached the provider".
- **`INTERRUPTED` is its own state** (a text column; no migration), kept apart from `FAILED` because the words differ and a blind retry
  can duplicate. The 2.6a stale-claim rule writes it.
- **One channel, `send_failed`**; docs/02's table says so and the count stays five.
- **A notification can Retry a `FAILED` message and Discard a missed or interrupted one, and can never send a missed one.** It has no
  body to re-read, so Send now (and Send again, which asks first) belong to the Scheduled screen: that is 2.6c-ii. The notification's
  **Open** goes to the Scheduled screen.
- **The copy** (exact words are in `strings.xml` and asserted in `SystemScheduledNotifierTest`): "Scheduled for 9:00 AM[ to Asha], not sent:
  the phone was off or the app could not run. It was more than an hour late, so it was not sent on its own." / "... the phone refused it." /
  "... may not have been sent: the app stopped while sending it. Check the conversation before sending it again." / "A message you
  scheduled was due, but the app has no record of it. It was not sent." No body and no number can reach it: the notifier is not given either.
- **Open question for the docs, not decided here:** the app sets no lock-screen visibility on any notification, so it follows the platform
  default (private on a secure lock screen). A privacy-first SMS app has no stated lock-screen policy in docs/01 or docs/02; message
  notifications are where that belongs, not scheduled ones.

What 2.6c-ii settles (the list's side of ADR-0024 decision 8):

- **Which buttons a row has, by state.** `FAILED`: **Retry**, **Discard**. `MISSED`: **Send now**, **Discard**. `INTERRUPTED`: **Send again**,
  **Discard**. A pending row has the cross and no button; a sent or cancelled row is not listed.
- **Send now and Send again confirm with the whole text, and the confirmation scrolls.** The row shows two lines, so a tap on it would
  send a long message partly unread. **This is where the overdue rule is actually honoured**: the user vouching for the exact words.
  Do not fold it into the tap as a saved step. Retry needs no confirmation and no text: `FAILED` means it never reached the provider and the
  content is what the user wrote. Discard asks first (it deletes the text, with no undo) and does not repeat the text.
- A row that has since moved on (a notification's Discard got there first, or it already sent) says "already been dealt with" and
  changes nothing, because every action names the state it was shown in.

### 2.7 Export and import (FR-B1..B4, ADR-0005)
- Write and read the SMS Backup & Restore XML format through the Storage Access Framework, de-duplicating on (address, date, body) so importing the same file twice is harmless.
- The warning before a plain export, and the passphrase-encrypted alternative (FR-B4).
- Import needs the role, because only the default SMS app may write to the provider.
- **Done when:** TC-BAK-* pass, including a round trip of 10,000 messages and an import of a file written by SMS Backup & Restore itself.

**Split (design note reviewed before any code):** four PRs, each a thing a user can do and a test can prove.

| Step | Contents | Tests |
|---|---|---|
| **2.7a** | Plain **SMS export**: the streaming writer, `ExportMessages`, Settings → Backup, the warning before the picker, the all-or-nothing file | TC-BAK-01's export half, the warning half of TC-BAK-04 |
| **2.7b** | **Import**: the two-pass reader (validate, then write), de-duplication, the role gate, labelling what it writes | TC-BAK-01's round trip, 02, 03, 05, 06 |
| **2.7c** | The **passphrase-encrypted** variant, both directions, with its ADR | TC-BAK-04's second half |
| **2.7d-i** | **MMS export**: the `<mms>` element, lazily read parts, the bound on one part, the counts the screen says | TC-BAK-01's export half for pictures and groups |
| **2.7d-ii** | **MMS import**: the reader, the de-duplication key on `m_id`, the provider write, labelling | TC-BAK-01..03 for pictures and group messages |

What 2.7a settles:

- **The warning names where the file can go, not only "unencrypted".** The picker offers cloud accounts the app cannot see, so a plain
  export is the moment every message, one-time codes included, can leave the phone by the user's choice. NFR-1 stays literally true (the
  app never sends); docs/01 now says a file the user exports is theirs. The warning is before the picker and cannot be skipped.
- **2.7a does not claim FR-B4's second half and does not export MMS.** The warning has no "Export with a passphrase" button yet, and **the
  result says how many picture and group messages were left out, every time there are any**: a backup that quietly leaves some messages
  out is the failure a backup exists to prevent.
- **All or nothing.** Any failure, and leaving the screen, deletes the file the picker created, so a file that exists is a complete one.
- **Streaming**: a page of 500 at a time in, one element at a time out. The test proves it structurally (page sizes and the bytes that have
  reached the stream half way), not with a heap figure.
- **Not mine, still open:** recovery after a restore from another app (docs/04). 2.7b's import labels what it writes; it does not close that.

What 2.7b settles (ADR-0025):

- **Import checks the role before it opens the file**, and says so in words, not with a disabled button: only the default SMS app may write
  messages (FR-M13).
- **Two passes. Pass 1 reads the whole file and writes nothing**, so a truncated or corrupt file changes nothing and says what is wrong
  (a line number, never the file's text). Pass 2 writes in batches of 100. A provider that stops answering part way leaves a partial import
  that **running the same file again completes**, because what is already there is skipped.
- **The key is address, exact date, exact body and box.** A phone number is compared by its last ten digits so `+91...` and `0...` are one
  sender; anything else (a DLT header, a short code, a name) is compared as the exact trimmed, case-folded string. It is held as two 64-bit
  hashes in a compact set: half a million messages is tens of megabytes, not hundreds.
- **What import writes, it labels, and never announces.** It also labels a message that was already there, is in the file and has no label.
  This is load-bearing: after a restore from another app every label is orphaned (docs/04), and an import that left its messages unlabelled
  would leave the inbox in Personal with nothing to correct it.
- **Left out, said every time there are any:** picture and group messages (2.7d) and messages in a box this version does not know. Archive,
  pin and mute are this app's own and are not in the file, so they are not restored.
- **Not claimed:** that a file written by **SMS Backup & Restore itself** imports; that is the owner's row 2.7-b, with an anonymised file.

What 2.7c settles (ADR-0026):

- **The encrypted file is this app's own format and says so beside the choice**: the warning offers "Use a passphrase" next to "Export without one" and states that a protected file opens only in this app, not in SMS Backup & Restore (FR-B4).
- **A passphrase is at least 12 characters, entered twice, with no other rule**, and the dialog says that a forgotten one cannot be recovered by anyone. Nothing is stored: no hint, no verifier (a stored verifier would let someone guess the passphrase offline).
- **A wrong passphrase and a damaged file are one error** ("the passphrase is wrong, or the file is damaged"), because the cipher cannot tell them apart and the app does not pretend to. Nothing is added to the phone either way: import's first pass decrypts and validates the whole file before it writes.
- **A file cut short fails at every segment boundary**, not only mid-segment (a construction that does not mark its last segment returns a short, authentic backup with no error).
- **The encrypted extension (`.smsorg`) is in `.gitignore` in the same change**, and docs/10 now says the list grows with every export format.
- **A version-one file is kept as a test resource** (synthetic text): it must open in every later version of the app.
- **Found on the way:** with an encrypted file the parser reported a wrong passphrase as "not well-formed XML", because it wraps what its stream throws. It now reports the stream's own reason.
- **Not built:** changing the passphrase of an existing file, a hint, remembering the passphrase, and encrypted MMS (2.7d adds MMS to both formats).

What 2.7d-i settles (ADR-0028):

- **A picture message is exported with its parts, base64, and every address, in SMS Backup & Restore's `<mms>` shape**, after the texts, counted in the header.
- **One message in memory at a time.** A page is ten messages and holds no bytes; a part's bytes are read when its message is written and dropped with it. The peak is about 2.7 times the largest part, because `XmlSerializer` takes an attribute as a `String`.
- **A part over 6 MiB (derived from a 32 MiB allocation budget, ADR-0028), or one the phone has lost, is left out of the bytes and counted; it is still written, without its bytes and marked, and its message is in the file.** The alternative, failing the whole export for one video, loses every message. The result says "N attachments were too large to include, or their files were missing", every time there are any.
- **A picture message still waiting at the carrier is not a message** (nothing is on the phone to save), is not exported, and is counted and said.
- **Base64 runs on the use case's own dispatcher** (docs/10 §6 rule 6), and a test names it.
- **Not built:** import of `<mms>` (2.7d-ii); sending; restoring drafts or the outbox as sendable.
- **Not claimed:** that SMS Backup & Restore reads what this writes. The attribute names are the format's documented ones and the writer's output is parsed by a real XML parser, but no file from that app was available to compare with: the owner's row 2.7-d.

What 2.7d-ii settles (ADR-0028):

- **A picture message is imported whole, one at a time**: its row (the box, dates in the provider's seconds, read and seen, the carrier's id, the SIM), its parts and their bytes, and every address with its type; a received one is threaded on its sender (and on everyone it names, in a group), a sent one on its recipients.
- **The key is the carrier's `m_id`, else the date to the second, the address set, the box, the text and the attachments' types and names** (ADR-0028 §6, with the assumption it rests on and the case it can collapse written down). No bytes are compared: the phone's own pictures are indexed by identity only.
- **An attachment the backup left out becomes a line of text in the message** ("[An attachment was not included in the backup: name]"), counted in the result, so a restored message does not look complete and not be.
- **A message that fails part-way is removed again**, so a re-run is not fooled by half a message with the right carrier id into thinking it is already there.
- **A received picture message is labelled when written; one already on the phone with no label is not** (an SMS is). That is the same open item as docs/04's restore from another app, and the next scan labels it only if the checkpoint says so.
- **Not claimed:** that a file written by SMS Backup & Restore imports (owner row 2.7-d), and that a real provider accepts this write sequence.

### 2.8 App lock (FR-P1)
> **Removed by step 2.23 (2026-12-28, ADR-0052).** What follows is the record of what 2.8 built; none of it is in the app.

- `BiometricPrompt` with device-credential fallback, a grace period, and the setting in the screen 1.8 built. Off by default.
- Hidden conversations (FR-P2) are deliberately **not** here: they are only worth building on a lock that has been lived with, so they sit in phase 5.
- **Done when:** TC-LOCK-* pass, including that the inbox is not in the recents screenshot while locked.

What 2.8 settles (ADR-0027; the evidence and its limits are in docs/07 §3.20):

- **Where the lock state lives:** process memory only, on a monotonic clock, so a dead process comes back **locked**. Not in the encrypted
  database (it is recreated when the Keystore key is lost, which would reset the lock to off) and not as a persisted timestamp.
  The two settings are in DataStore; an unreadable file reads as **enabled**. **A corrupt file reads as off**, because the store's
  corruption handler replaces it: stated, tested, not hidden. **A user would observe the lock silently off at the next start, told nothing**; the handler is a repo-wide storage decision and was not changed here.
- **What is behind it:** everything `MainActivity` draws, by not composing it. A notification's text is **not** covered, and Reply, Mark
  read, Copy OTP and Retry keep working from the shade: nothing without a screen consults the lock. The lock-screen visibility of a
  message notification is the open question recorded under 2.6c, not a second one: it belongs with FR-P2.
- **Grace period:** every time, 30 s, **1 min (default)**, 5 min, 15 min, in seconds in DataStore; locked iff away *longer* than it.
- **No screen lock on the phone:** the lock cannot be turned on, and one already on stays closed, naming the remedy and never suggesting
  clearing the app's data (a deliberate lockout, FR-P1 and ADR-0027 say so).
- **Deviations from the plan as written:** `MainActivity` extends `FragmentActivity` (the prompt needs it); `USE_BIOMETRIC` and
  `USE_FINGERPRINT` join the closed permission set; returning through the lock may start the app at the inbox (device row 2.8-c measures whether it is a cold start or a re-gated live process; a lost draft is pre-existing and not the lock's).

### 2.8b RBM agent senders (ADR-0029)
- Found on a real phone: RCS business messages that Google Messages mirrored into the provider as MMS from a `<name>_<id>_agent@rbm.goog` address were parsed as UNKNOWN and landed in Personal.
- `SenderKind.RBM_AGENT` (host exactly `rbm.goog`, tried after every other shape), a business sender classified by content; the key is unchanged; `ParsedSender.displayName` read from the local part and shown when there is no saved contact; `CLASSIFIER_VERSION` 2 so the stored labels are redone.
- **Done when:** TC-SP-13..16, TC-CL-30, TC-UC-30 and TC-NAME-01 pass, the golden corpus (TC-CL-15) stays at 100% with agent rows added, and device row 2.8b-a is run.
- **Cost, named:** the version bump makes every install re-scan once. **What the suffix rule rests on:** one observed id; the digit requirement is a deliberate narrowing (docs/05 §4.1).

### 2.8b-ii The encoded form of an RBM agent address (ADR-0030)
- Found on the owner's phone after 2.8b: the classification was right (the threads left Personal) but the inbox row printed an unreadable string, because the thread's canonical address holds the **base32 of the plain agent address**, and the same fact made a **Block or Move to... from the inbox store a key no message carries**.
- The encoded form is decoded (total, canonical, strict UTF-8) and put through the same whole-host test; its key is the decoded address's. No `CLASSIFIER_VERSION` change: labels use the message's plain address and were already right.
- **Done when:** TC-SP-17..21 pass, the plain and encoded forms of one agent have equal `senderKey` and `blockKey` and two agents do not, and device row 2.8b-a is re-run for the name.
- **Cost, named:** an override or block the user made from the inbox against the old encoded key is orphaned (docs/07 §3.1; ADR-0030). No migration.

### 2.8c Opening a conversation marks it read (ADR-0032)
- Reported by the owner: an unread count that would not clear on a phone where this app **is** the default. The first explanation given was wrong (the read-only no-op, run 49684110118, which is a real finding about a different case) and is withdrawn.
- Cause, **read from `main` at `8b25dee` and not run**: `MarkConversationRead` had two production call sites, `InboxViewModel.onMarkSelectedRead` and `NotificationActionReceiver`. `ConversationViewModel` never took it. **Not a regression -- a requirements gap**: no document had ever said that opening a thread marks it read, so no step built it and no test could fail.
- `ConversationViewModel` takes `MarkConversationRead` and calls it once for the opened thread; `01` FR-M10 and `02` §6 now say so. **On open, not on scroll** (the owner chose this); a message arriving into an already-open thread stays unread, which ADR-0032 records as a deliberate non-goal with its predicted consequence.
- **Done when:** TC-READ-09 passes with its four mutants (M1..M4) applied and each seen to kill its test, and device row 2.8c-a is run.
- **Status:** TC-READ-09 passes and M1..M4 (plus M2b, M3b) were each applied and seen to kill (docs/07 §3.6). **Device row 2.8c-a has not been run: this step is not done until it is.**
- **Cost, named:** FR-S8 auto-clean deletes only *read* messages, so marking on open widens what it can remove after N days. Named in ADR-0032 rather than found later.

### 2.8d The scan looks again (ADR-0033)
- Found by reading the `docs/04` restore row against the code: only the scan, an import and our own receiver write labels, and a completed scan never runs again, so a message that entered the provider by any other path (above all every message another default SMS app receives) was **never labelled**; a conversation that began after the scan has no cache entry and reads as Personal. `ExplainCategory` already names that state (`NOT_SORTED_YET`).
- `ScanInbox.catchUp()` reads each table from its own checkpoint, labels with the scan's `MessageLabeller`, moves the checkpoint, **leaves `completedAt` alone** and deletes nothing; `InboxCatchUpWorker` runs it silently, once per process, 60 s after queueing, from the same call that queues the scan and only when no scan is needed.
- **Done when:** TC-SCAN-03..09 pass with their mutants applied and each seen to kill its test, and device row 2.8d-a is run.
- **Not built, by design, at 2.8d:** a message whose id is at or below the checkpoint, and the restore's orphan labels: step **2.8f**, which waits on 2.8d-a (what the platform does with ids after a delete-all is not established). **Step 2.31 later built the first of the two**, and found that 2.8f could not have: see §2.31. **Cost, named and not measured:** two page reads per process in the background; `07` §5 says CI cannot see provider cost.
### 2.8i The first read is not held for the re-query debounce (TC-PERF-05, TC-READ-10)
- **The defect, read from `main` at `abed531`.** `TelephonyMessageRepository.observe()` registered its observer, sent its own first trigger, and sent the whole flow through `debounce(150)`, so every cold open waited the full window **before it issued its first query**. The debounce exists because one incoming SMS fires the observer several times (docs/03 §3.3); at registration no notification has arrived and there is nothing to collapse. **This is argued from what the mechanism is for, not from a timing number, and none is claimed.**
- **The fix.** One `callbackFlow` still registers the observer and then sends its first trigger, in that order within one coroutine; the triggers are typed (`INITIAL`, `CHANGE`) and `debounce { if INITIAL 0 else 150 }` gives the first none and every change the whole window. Global to `observe()`: both callers (`observeConversations`, `observeMessages`) are on the same URI and neither has a reason to delay its first read.
- **The two traps.** (1) **Registration must precede the first read**, or a change landing between them is lost and the inbox sits stale until an unrelated notification. Holding it by *program order* in one coroutine, and not by scheduling, is why `merge(flowOf(Unit), changes.debounce(...))` was rejected: it makes the order depend on dispatch order between two child coroutines. (2) **A change during the first read must not be dropped**: the debounce's upstream is conflated and its loop is suspended while the read runs, so the change is held and re-read after the window; **proved by a test that fires the change from inside the first provider query**, not left on that reading.
- **Done when:** TC-PERF-05 and TC-READ-10 pass with their mutants each seen to fail them (docs/07 §3.6, §3.23).

### 2.8e The inbox's first emission, made visible (TC-PERF-03, TC-PERF-04; docs/07 §3.23)
- **The observation this starts from.** The owner reported, of their own phone and real inbox, that opening the app felt slow, with the wait after the activity was up and before the inbox had anything in it. That is an **impression, not a measurement**, and it is quoted nowhere as a figure. They also ran `am start -W` twice, cold, and both runs reported under a second. Those two facts do not conflict: `am start -W` stops at the first frame, the first frame is the loading spinner (`state.isLoading` while the conversation list is `null`), and the app had never told the platform when it was usable (no `reportFullyDrawn` anywhere in the tree). Whatever the wait is, it is behind the spinner.
- **What was read, from `main` at `abed531`, before anything was run.** `ObserveInbox` is a five-way `combine` and emits nothing until all five upstreams have: the provider read (`observeConversations`), and four Room flows that are the first users of the encrypted database (Keystore key, SQLCipher library, open). The provider read's `observe()` sends its first trigger through `debounce(150)`, so a cold open waits that window first (the comment above it said the opposite in its first sentence and the truth in its second; fixed). The read is the threads query, the whole `canonical-addresses` table, two unread queries, and, for blank-snippet threads, `newestByThread` on each table, `bodiesOf`, `textsOf`. **`newestByThread` has no `LIMIT`**: "four queries however many threads" is true of the count and says nothing of the rows, because each of the two returns every message row of every blank thread and keeps one per thread in memory. After that `summarise` asks the contacts provider about each distinct address that contains a digit, **one at a time**, on a cold cache. A first scan is queued on every launch until one has completed (ADR-0016) and reads the same provider.
- **What was measured, and what the measurement means** (docs/07 §3.23, "Step 2.8e"). A synthetic inbox is written into the real provider of an emulator, read the way the inbox reads it through the production repositories over a resolver that records each query, and a cross of shapes is compared. **Counts are the measurement** (queries issued, rows returned by each kind of query, contact lookups). **Durations are only ever growth ratios between cells of one run**, and the report has no code path that prints one; **no figure is a phone figure**. All data is synthetic.
- **What it found.** Rows returned by the newest-per-thread queries grow **exactly** with messages per thread (x20.00 for 1 to 20) and with threads (x2.00 for 60 to 120), while the number of queries other than contact lookups does not move: the belief that the preview's cost is bounded by its query count is false of the rows. Contact lookups are one per phone-number thread, serial, and grow linearly with threads. **What it did not find** is that those rows cost seconds: at these sizes the repository's own read barely moved for x20 the rows, and in a fresh process the app's whole first emission was about fourteen times the repository's own read in the same process, so most of the first emission here is **not** the repository's provider queries, and the measurement does not say where the rest is (database open, the four Room flows, the contact loop, a debug build's first-call class verification under software emulation are all in it, unseparated). The owner's seconds are **not explained** by this step.
- **What was changed.** `reportFullyDrawn` through `ReportDrawnWhen` when the inbox stops loading (its own commit, no behaviour change): with it, `adb logcat | grep "Fully drawn"` on the owner's phone gives the number nothing could give before, and Macrobenchmark's startup metrics get the signal they were built for. Two comments that argued against themselves, and the `07` §5 sentence that bounded the preview "by the number of queries", were corrected. **Nothing was optimised.** The measurement points at one thing exactly (the missing `LIMIT`/one-row-per-thread read, shown green on a scratch variant, see 07), and that is the next PR, not this one, because it has not been shown to be where the owner's time goes.
- **Report only, and why.** The check has been seen red on the current code and green on a scratch variant of one query, on one emulator, one run each; it has not run on `main`, nor on a KVM runner. The `first-paint` job is report-only and is not a pull-request check. **Promotion waits** for the fix PR (a known-good build that is also correct) and a run of the job on `main`.
- **Done when:** the report's own tests and its mutants pass (each mutant run and killed), the instrumented test's mutants each fail it, `reportFullyDrawn` is in, the corrections are in, and device row 2.8e-a is run: that is what turns the owner's impression into a number.
### 2.8f The restore rebuild (ADR-0034)
- Closes `docs/04`'s oldest open row. A restore from another app's backup can leave the labels **wrong** (reused ids: label 5 describes another message) as well as orphaned, and an existence check cannot see wrong: detection is by **identity**, the thread each label was filed under against the thread its message is in now.
- `RebuildAfterRestore` (sample of the lowest 200 labels per table, one `_id IN (...)` read per table for id and thread, simple majority wrong, provider demonstrably alive); `LabelRebuild` (`LabelRebuildDao`: delete every label, null the cache columns, reset `scan_state`, one transaction, three tables and no others); run by `ReconcileWorker` before reconcile, which is unchanged.
- **Done when:** TC-SCAN-10..16 pass with their mutants applied and each seen to kill its test.
- **Cost, named:** the tabs read Personal until the scan finishes (the first-install state); a mass delete in another app looks like a restore when it removes most of the oldest labels and costs one re-scan. **Not covered:** a restore whose reused ids carry the same threads for more than half the sample (unfixable without a fingerprint, which row 2.8d-a decides), and a partial restore.
### 2.8g Simulating an incoming SMS on an emulator (ADR-0035)
- docs/07 §3.7 and docs/08 §6 planned a hidden "Simulate incoming SMS" screen that no step owned. The emulator spike found the shell cannot reach a non-exported component, which made a screen pointless and an exported one unsafe, so what was built is `SimulateIncomingSms`: a debug-source-set object that builds a real `SMS-DELIVER` PDU and calls `SmsDeliverReceiver.onReceive` in-process. No component, no screen, nothing in `main`.
- **Done when:** TC-SIM-01..09 pass, the APK check has been seen red on a build that leaks the injector and green on one that does not, and the instrumented cases have been seen red on a known-bad PDU builder and green on a good one (docs/07 §3.7).
- **Not covered, by design:** the `goAsync()` lifecycle (the null branch runs), MMS, `receivedAt`, and any PDU shape its author did not think of. **What this unblocks:** an alphanumeric sender's receive path on an emulator end to end; what still needs a phone is docs/07 §7 row 1.3d-h's carrier half.

### 2.8h The inbox's first paint is gated on the encrypted database (ADR-0036, TC-READ-11)
- **The question, asked narrowly.** The owner reports 5-10 seconds before a real inbox shows anything. `ObserveInbox.invoke()` is a `combine` of five flows -- the provider read and four Room-backed ones (block list, cached categories, sender overrides, organised flags) -- and `combine` emits nothing until **every** source has emitted once. So the first row waits on all five, and the four Room flows share one prerequisite: the encrypted database being open. Can the inbox show a row before that, and should it?
- **No production change, deliberately (ADR-0036, option (a)).** Seeding the "decorative" sources saves almost nothing, because gating on any one of them pays the same shared open; and it makes the first emission **wrong** -- an empty block list shows blocked threads, an empty archive set shows archived ones. Starting the open sooner is already done (`AppContainer.database` is a `lazy` that `Application.onCreate` touches through `scanInbox::isNeeded`, before any Activity). Keeping a plain index of blocked and archived thread ids outside the encrypted store was weighed and **rejected unless a measurement forces it**, and then only as a decision about disclosure: which threads the owner hid is information about the owner.
- **What shipped is the test, not a fix.** TC-READ-11, `ObserveInboxFirstPaintGateTest`, five tests in `:core:domain`, one per source: hold that source with a delegating fake and the inbox is silent; release it as a positive control and the row arrives. It pins today's behaviour as a stated property rather than an accident, so a later change that seeds a source fails on purpose.
- **Done when:** TC-READ-11's five tests pass with mutants G1-G5 (one `.onStart { emit(default) }` per source) each applied and seen to fail them, and device row 2.8h-a is run.
- **Not claimed, and the reason the step stops here:** how long the open takes on a phone, measured by itself, and whether it is still running when the inbox first collects. Nobody has timed it. If it has already finished during `Application.onCreate`, ADR-0036's premise about the open is wrong and the remaining wait is elsewhere. **The follow-on step, if a measurement ever shows the open dominates**, has its required property reserved already: **TC-READ-12, no blocked or archived thread visible in ANY emission during a cold open** -- a property about every emission, not the final one, because a flow that ends correct and flashes a blocked thread on the way passes any final-state assertion and is exactly the failure.

### 2.8j Each blank thread's newest message is read as one row, by newest date (TC-READ-13; ADR-0037)
- **The defect, measured in 2.8e.** `newestByThread` read `thread_id IN (...) ORDER BY date DESC` and kept the first row per thread, so it returned **every message row of every thread asked about**: rows grew x20.00 with messages per thread and x2.00 with threads while the query count did not move. **Not claimed: that this costs time.** 2.8e showed x20 rows moving the repository read about x1.1 to x1.2; the reason to fix it is that the work should grow with threads and not with the owner's total messages, and a bounded read exists.
- **The fix.** One query per chunk of 500 threads, `_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM <table> WHERE thread_id IN (...) GROUP BY thread_id))`, `<table>` being the provider's own `sms` / `pdu`. **By newest date, never `MAX(_id)`**: after an import or a restore ids and dates disagree, and `MAX(_id)` shows an older message's text while returning one row per thread. **That was run, not argued**: a `MAX(_id)` version fails the text tests and passes the row-count test.
- **The decision this is, recorded in ADR-0037**: `core:data` now knows two private table names and relies on the provider executing a sub-select. The per-thread `LIMIT 1` alternative was weighed and not chosen (N round trips, the shape the owner's phone already measured as unacceptable; neither timed).
- **No fallback read as first built, deliberately.** `docs/10` §4 rule 11: nobody has seen a provider refuse. One software-emulated API 34 image accepted it on both tables; **the owner's phone has not been asked (device row 2.8j-a)**. A refusal would be an `IllegalArgumentException` or `SQLiteException`; the preview's documented fail-open now catches those too (the list would otherwise have gone down with it), so it is a blank preview, not an inbox failure. If a provider refuses, the fallback returns with the refusal quoted.
- **Since 2026-12-30 there is one** (ADR-0037, amended): where the sub-select throws, returns no cursor or returns no rows, that table is read plain. The refusal was observed through `adb shell` on the owner's phone (row 2.8j-a) and, from inside the app, on an emulator without the SMS role; **not from inside the app on that phone**.
- **Done when:** TC-READ-13 passes with its mutants each seen to fail it, P1 reads green on a real provider, and device row 2.8j-a is run. **No speed-up is claimed.**

### 2.8k Stage timings of a cold open (TC-PERF-06)
- **Why:** on the owner's phone (14,320 SMS rows, 596 MMS rows, about 1,775 conversations) a cold open is `Displayed +741 ms`, `Fully drawn +8 s 693 ms` and a warm one `+423 ms`. Warm cannot say which stage is slow: the blank-snippet preview cache and the encrypted database are both process-scoped, so a warm open skips both. Two candidates (the database open, ADR-0036; the blank-preview derivation) cannot be told apart without a cold run that times them separately.
- **Scope: measure, add nothing speculative.** A debug-only `SmsOrg/Perf` logcat line per stage, **durations and counts only**: `stage=<name> t=<ms since process start> ms=<ms the stage took> <count>=<n>`. Stages: `activity.created`; `db.open` (the encrypted database object built: Keystore read, native library load, Room build; **not** the first query, which is where SQLCipher opens the file, so it is seen as the first Room source's `first.*` line); `first.provider`, `first.blocked`, `first.categories`, `first.overrides`, `first.organised` (each source's first value, from when the inbox was first collected) and `first.inbox` (rows); `derive.previews` (ms, blank threads, how many of them were already cached).
- **No body, snippet, phone number or thread id can be in a line**: the stage and count names are closed enums (`PerfStage`, `PerfCount` in `core/model`) and every value is a number.
- **Debug only:** constructed in `AppContainer` behind `BuildConfig.DEBUG`; `tools/check-no-debug-tools.py` now also fails a benchmark or release APK that contains the tag `SmsOrg/Perf`.
- **Done when:** TC-PERF-06 passes, the new mutants are killed, the tag is seen absent from benchmark and release APKs and present in the debug one, and the owner has one cold run's lines (device row 2.8k-a). **Not decided here, and no ADR:** which stage to change; that is the next step, after the numbers.

### 2.8l A provider placeholder is not a name (ADR-0038, TC-READ-14)
- **Seen on the owner's phone, 2026-12-16** (two screenshots, not reproduced elsewhere): the inbox lists a thread headed `'UNKNOWN_SENDER!'`; opened, it says "Unknown sender" over "No messages in this conversation".
- **Built:** the placeholder is dropped where `canonical-addresses` is read, so the inbox and the conversation screen both say "Unknown sender". **Not built, deliberately:** dropping the thread, or changing its preview; what a listed thread with no readable message *is* is an open position in the ADR (device row 2.8l-a).
- **Done when:** TC-READ-14's tests and mutants are green with CI run ids in `docs/07`.

### 2.8m A numeric sender's text is read (ADR-0039, TC-CL-22, TC-CL-23)
- **Observed (owner's phone, 2026-12-16, photographed):** the Personal tab holds an operator's spam warnings, a government-service alert and an alert service's threads, from eight-digit senders. Eight digits is a phone number to `SenderParser`, and `Classifier.bySender` answered `PERSONAL` / `PHONE_NUMBER` before reading the text. The owner decided the text should be scored.
- **Done:** the body of a numeric sender (no saved contact, no override, no OTP) is scored with the business scorer and **believed only when one side leads by 2 or more** (`DECISIVE_MARGIN`, the complement of docs/05 §8's "unsure" band); anything closer, a tie or no signal stays Personal. New `Reason.NUMBER_CONTENT` (and a basis and a string for "Why this category?"), `CLASSIFIER_VERSION` 2 → 3 so every install re-scans once and re-decides its Personal labels. `isContact` and a user's own move stay above all of it. docs/05 §3, §3.1, §10 and docs/04's reason list updated.
- **Not decided here, and not measured:** the effect on the owner's real corpus (run `accuracyTest -Pcorpus=…` after this; `NUMBER_CONTENT` has its own line in the per-reason breakdown); whether 2 is the right margin; eight-digit senders whose text carries fewer than two signals stay in Personal.

### 2.8n A screen is looked at (step id allocated by the coordinator; no new `TC-` id)
- **Why:** the emulator stage (2.8g and `seeded`) proved the catch-up relabels and nothing about any screen; no screen had been observed by anyone on this project. The owner's defects of 2026-12-14 were all found by looking.
- **Built:** `tools/smoke/walk.sh`, a `walk` job in `launch-smoke.yml`, `tools/smoke/uia.py` (reads a `uiautomator dump`), and a fake-`adb` test (`tools/smoke/test_walk.py`) with a mutant runner (`tools/smoke/mutants-walk.py`). It walks the **conversation screen** on a seeded thread (and TC-READ-09's badge/count clearing on leaving it), the **OTP chip**, and **Move to** from the inbox, and asserts each; **evidence is the job log** (artifacts are not reachable from a cloud session), and **a label it must tap and cannot find is exit 2, never a pass**. A report-only `ImportOrderProbeTest` asks whether an imported backup orders threads by import order.
- **Done when:** the walk's tests and every mutant are green with CI run ids in `docs/07` (§5, "The screen walk"), and the PR says what it did not walk.
- **Not built:** selection mode beyond starting it, block, search, settings, dark mode, a real tap on the chip's copy (the clipboard is not read), any look at a screenshot. **The job is not promoted to a gate**; its red/green record is not made.

### 2.8o The screens 2.8n did not walk (step id allocated by the coordinator; no new `TC-` id)
- **Why:** 2.8n looked at three screens and stated what it had not walked. This asserts four more on the same seeded inbox and the same harness, **existing ids on a real screen for the first time, not new behaviour**: selection past starting it (**TC-SEL-04**, **TC-SEL-01**), blocking (**TC-BLK-01**, **-02**, **-03**), search (**TC-SRCH-01**, **TC-SRCH-04**) and the theme (**TC-THEME-01**, **-02**, **-03**), plus mark-everything-read (**TC-SEL-03**).
- **Built:** `walk.sh` is now a set of **independent sections**, each restarting the app, so a section that cannot be measured is reported as such and the next still runs (exit 1 if any assertion failed, else exit 2 if any section was not measured, else 0). Four more senders are seeded for blocking (`VM-BLKTST`/`AX-BLKTST` for the brand rule, the short code `56767` beside `AX-56767-T` for TC-BLK-03); a saved contact is inserted through the shell **and read back** for TC-SRCH-04; the screen's **brightness** is printed into the job log (a dump has no colours) and the theme assertions are made on it. `uia.py` reads a control's checked state and an exact-match needle.
- **Corrected here, because the step touches it:** the mutant figure reported for 2.8n (24 killed) **was vacuous** (the runner left the script's helper behind), and both mutant runners now have a mandatory **identity control** (docs/07 §5, "The screen walk").
- **Done when:** the scenarios and every mutant are green with CI run ids in `docs/07`, and the PR says what it did not walk.
- **Not built, and why:** **TC-SEL-02** (an unread count dropping when messages are marked read in a thread) is **not walkable on this harness**: opening a thread already marks it all read, so there is no unread message left to select. The muted and archived part of **TC-SEL-03**; scroll-to-message on a search result (TC-SRCH-01); notification suppression for a blocked sender (TC-BLK-01); TC-THEME-04 (a baseline from the setting, which is Roborazzi's and **step 2.8p covers by baseline: the two read as halves of one gap**, this walk covering the running app and 2.8p the drawn pixels); and anything needing a phone. **The job is not promoted to a gate.**

### 2.8p The dark baselines that were never taken (`TC-UI-10`, `TC-UI-11`)
- **Why:** 53 committed baselines, and dark existed only for the *base* state of each screen. Whole screens had no dark
  baseline at all -- Archived, Scheduled, "Why this category?", the app lock, auto-clean -- and screens that had one
  had it only for themselves: `inbox_dark` holds the inbox, not its three undo snackbars, its selection bar, its scan
  or its badges. Snackbars, dialogs and the selection bar are the surfaces that carry their *own* colour roles, and
  they were exactly what nothing drew in dark. 2.8n's walk says plainly that dark mode is not what it covers; this is
  the half that pixels can cover and a walk cannot.
- **This is coverage of a decision already made, not a guard for a fault nobody has seen** (`docs/10` §4 rule 11).
  TC-THEME-04 settled in step 1.8 that dark rendering is worth pinning with an image; what 2.8p does is finish applying
  that decision to the states it was never applied to. No hardcoded colour was found first and none is claimed: the
  only `Color.Black` in the app is a Material vector path that `Icon`'s tint overrides, and there is no
  `Color.Unspecified` anywhere.
- **Built:** 24 captures across three modules -- `feature:inbox` (Archived 3, Scheduled 4, the inbox's own 7),
  `feature:settings` (app lock 3, auto-clean 2), `feature:conversation` (the why-category dialog, and 4 thread states).
  **No baseline was re-recorded.** Every `recordRoborazziDebug` ran under a `--tests` filter so only the named class
  could write, and `git status` was read after each for a modified `.png`. None ever appeared.
- **What the mutants showed, and it is not what the step assumed.** Each claim was tested by mutating one role of the
  dark scheme and reading which baselines fail (`docs/10` §4 rule 6). Three of the new captures close a **colour-role**
  gap: `inverseSurface` fails the four undo snackbars and nothing older; `error` fails `scheduled_list_dark` and
  `inbox_scanning_dark` and nothing older in that module; `surfaceContainerHigh` fails
  `settings_auto_clean_confirm_dark` and nothing else in `feature:settings`. The rest close **composition** gaps and
  say so: `secondaryContainer` was already in `inbox_dark`, `surfaceContainerHigh` already in `message_details_dark`,
  and `error` already in `conversation_dark`. Each test's comment carries the narrower claim its run supports, because
  the first draft of all three claimed more.
- **Done when:** TC-UI-10 and TC-UI-11 verify, every existing baseline verifies untouched, and each new claim has a
  mutant beside it (`docs/07` §3.12).
- **Not built:** the emulator walk (2.8o's), any new screen, any change to the comparison's strictness, and the
  font-scale half of these states -- dark was the gap that was asked for and the only one measured.

### 2.8q Say which language the classifier reads (ADR-0040)

- `docs/05` had no position on language. It now says English only in v1, and ADR-0040 records what that costs. No behaviour changes, so no test ids.

### 2.8s The emulator checks that run on pull requests (step id allocated by the coordinator; no new `TC-` id)
- **Why:** every job in `launch-smoke.yml` ran only after a merge or on a scratch branch, so a build that crashed at launch could reach `main` unremarked.
- **Scope:** `launch` and `instrumented` run on pull requests; `spike.sh` leaves the `launch` job; every other job is guarded off pull requests.
- **Done when:** each of the two has been seen red on a planted defect and green without it (`docs/07` §5, "What a red check means"), and the `walk` job has a red/green record of its own.
- **Not built:** anything that blocks a merge (a repository setting, the owner's); promotion of `walk`.

### 2.10 Per-channel notification switches (FR-S12, `TC-NOTIF-01`..`TC-NOTIF-15`, ADR-0041)
- **Why:** the app posts to five notification channels and offered no way to quiet any of them
  without leaving for Android's settings. FR-S7 already leans on the channels being the user's
  control; FR-S12 brings four of them into the app.
- **The constraint the design rests on, and it is narrower than this repo said it was.** Both of
  `MessageChannel`'s KDocs asserted Android ignores anything we say about an existing channel's
  importance. The real rule: name, description and group are updated, and importance is changed
  only if the new value is *lower* **and** the user has not altered any setting on that channel --
  so it can be lowered once, for someone who never opened it, and **never raised**. Both KDocs now
  carry that and cite the platform reference. The consequence is the same and the argument is
  stronger: a switch built on importance would be **one-way** and would fail silently and
  differently per user. **Not confirmed by a test here** -- a Robolectric test would evidence the
  shadow, not Android (`docs/07` §3.9); it belongs in a device row.
- **Built:** four switches (Personal, OTPs, Transactional, Promotional), suppressing by **not
  posting** -- `ClassifyAndNotify` consults the preference beside the block list and the mute,
  inside the same `if`. One row for `send_failed` with its reason and no switch. `MessageChannelId`
  in `core:model`; `NotificationCapability` as a `core:domain` port over `NotificationManagerCompat`
  in `:app`, the same shape as `LockCapability`.
- **Every row reads the system's state too**, and that is the half that makes the screen honest
  rather than merely present. The app's preference is a second gate and never a louder one, so a
  switch drawn from it alone would read "on" for a channel Android has blocked and nothing would
  arrive. A blocked row reads off, is inert, and says who turned it off.
- **What the mutants showed** (`docs/10` §4 rule 6), all three applied and watched to fail:
  fail-open flipped to fail-closed fails one test (`expected 1 but was 0, iterable was []`); the
  switch hoisted to a fourth early `return` fails three, and the one that catches it is the
  **un-archive**, not the "suppresses nothing else" test -- a `return` placed after `saveLabel` and
  `markSeen` leaves both intact, and the test's own comment was corrected to say so; the switch
  drawn from the preference instead of the outcome fails two.
- **Found while testing, not before:** the row's `toggleable` carried the stored preference while
  the `Switch` drew the effective one, so a screen reader would have said "on" over a switch drawn
  off. Both now carry the effective value.
- **Done when:** TC-NOTIF-01..15 pass, the 13 Settings baselines the new section changes have been
  re-recorded deliberately (each predicted by `verifyRoborazziDebug` first), and six new baselines
  pin the three states apart.
- **Not built:** a switch for `send_failed` (FR-S12 says why); per-conversation notification
  settings; anything that writes a channel's importance; a device row for the importance rule
  (the owner's queue).

### 2.11 The screen walk runs on pull requests (step id allocated by the coordinator; no new `TC-` id)
- **Why:** a defect only the walk sees (opening a thread not marking it read, TC-READ-09) left `launch` and `instrumented` green, and was found only after a merge. The owner asked for it.
- **Scope:** `walk` runs on pull requests; `seeded`, `first-paint`, `walk-verdicts` and `walk-mutants` stay off them.
- **Done when:** the check has been seen red on a pull request with a planted defect and green on one without, and its added time and flake exposure are recorded (`docs/07` §5).
- **Not built:** anything that blocks a merge.

### 2.12 What v1 acceptance asks of the test catalogue (`TC-UC-06`; step id allocated by the coordinator, no new `TC-` id)

- `docs/01` §6 criterion 4 reworded: `✓` cases pass in CI, `✓ device` cases are recorded in `docs/07` §7 with date and build. `TC-UC-06` written; `TC-ROLE-02/03`, `TC-READ-08` and `TC-UC-10` corrected to what runs.
- The owner then moved the ML model to v1.1 (ADR-0042): step 2.4 is out of phase 2, `TC-ML-01..03` and `TC-RX-05` are `v1.1`, and the v1 accuracy bar is the rules-only one. v1 still waits for the labelled corpus.

### 2.13 The message is stored before anything that can hang (`TC-RX-09`, `TC-RX-10`; ids allocated by the coordinator)

- With the ML cases gone from v1 (ADR-0042), nothing in v1 guarded the receive path. `TC-RX-09` pins that the store comes first (NFR-3). The elapsed time is `TC-RX-10`, a phone observation: no automated time bound that can fail honestly was found.

### 2.14 The walk scrolls on a real screen (step id allocated by the coordinator; no new `TC-` id)
- **Why:** `docs/07` recorded the walk's scroll as never seen on a real screen. It had never moved one: the swipes were off a 320x640 screen, and every "gone" was judged on the first screen.
- **Scope:** a fixture with rows below the fold; swipes sized from the screen; lookups that read the whole list; the fake `adb` refuses an off-screen swipe.
- **Done when:** a real run prints a row found only after scrolling and an absence confirmed only after scrolling (`docs/07` §5, "The walk's scroll on a real screen").
- **Not built:** lists longer than ten swipes; any new assertion.

### 2.23 Remove the app lock (ADR-0052)
- **Removed:** the unlock gate, the state machine and grace periods, the biometric prompt and `androidx.biometric` with its two permissions, the Settings section, screenshot and recent-apps blocking, FR-P1 and FR-P2, TC-LOCK-01..05c and stage I of docs/11.
- **Kept:** the default-SMS-app (read-only) gate and TC-ROLE-07, the encrypted database, and the now-dead `conversation_meta.hidden` column (ADR-0052).
- **Done when:** the suite is green, TC-ROLE-07 passes, and the release APK holds none of the lock's preference keys or biometric classes.

### 2.19 A blocked contact can never have a pending message (`TC-BLK-04`..`08`, `TC-BLK-10`, `TC-BLK-11`, ADR-0047; owner decisions 2026-12-28)
- Three decisions, one rule: you cannot block a contact while a message is scheduled to them (refused, with a dialog); you cannot schedule or send to a blocked contact (refused, words kept); and only a genuinely scheduled message counts (failed and interrupted ones do not, so a spammer can always be blocked).
- **The routes were enumerated from the writers**, and that enumeration is the test (`BlockedRecipientRoutesTest`): schedule, block, revive, send, fire of a legacy row, Retry; plus the stated gap for a message in flight. The guard is at the **send boundary**, because a message scheduled before the rule existed, and one revived after a failure, never pass through creation.
- The other half of the pairing with 2.18 (delete takes the scheduled message with it; block refuses while one exists).
- **Done when:** the enumeration and the 28 mutants pass (docs/07), and `BlockedRecipientWiringTest` has been seen green and red on the emulator job (docs/07). `BlockSender` is also 2.20's file: this step adds `BlockResult` and the refusal only.

### 2.18 A deleted conversation takes its scheduled messages (`TC-SCHED-12`, `TC-SCHED-13`, ADR-0046; owner decision 2026-12-28)
- Deleting a conversation that has a message scheduled to that person: the message does not send and it is gone, **pending and failed alike**. A message that falls due **inside the ten-second undo window** is held (not sent, not cancelled) and decided when the delete is: commit forgets it, undo lets it send, up to about eleven seconds late (the stated cost).
- `DeleteConversation` takes the sender and calls `ForgetScheduled`; a shared `DeleteWindow` is held by the inbox and honoured by `FireScheduledMessage`. The matching is the app's own sender key (`SenderParser.blockKey`), not a new rule.
- **Done when:** TC-SCHED-12 and TC-SCHED-13 pass with their sixteen mutants each seen to kill (docs/07). **Not run:** a real alarm re-armed for eleven seconds on a phone.
- The other half of a pairing: **block** (step 2.19) refuses while a message is pending; **delete** takes it with it.

### 2.22 An import brings an archived conversation back (`TC-ARCH-05`; ADR-0050; ids allocated by the coordinator)
- **Why:** import was a third arrival site that FR-M15 did not cover (owner decision, 2026-12-28).
- **Scope:** one shared implementation of the arrival rule (`ArrivalRule.kt`), used by `ClassifyAndNotify`, `StoreMmsNotification` and `ImportMessages`; docs/10 rule 15.
- **Done when:** `ImportArrivalTest` passes and its mutants are killed; the existing arrival tests pass unchanged.
- **Not built:** a notification on import; any change to when a received message un-archives.

### 2.20 What a block silences, and what it costs (`TC-BLK-09`, `TC-MMS-05`, `TC-MMS-06`; ADR-0048)
- **Why:** the two halves of FR-M12 disagreed. `Conversation.blockedBy` keeps a group thread with one blocked member in the inbox -- hiding it would hide messages the user never blocked -- while `ClassifyAndNotify` silenced that thread's messages one at a time. 1.6d's own comment argued for the half that is now gone.
- **Scope:** a block is judged when the message lands, not when it is announced. `IncomingMms.isGroup` (more than one recipient -- the rule the provider already threads by, now written once on the model) is passed to `ClassifyAndNotify`, which suppresses for a blocked sender **unless** the message is a group one. An SMS passes `false` explicitly: it is never a group message, and a default would make that look like an omission.
- **The push path is deliberately unchanged**, and that is the step's finding. Whether a message is a group one is known from its recipients; those arrive with the *download*; the push that announces it carries none, and the row it writes is threaded on the sender alone. So the only moment a fetch could be refused is the one moment the phone cannot tell a group message from a one-to-one one. Refusing it would make a blocked person's group messages never arrive -- and since group messages are MMS-only, the rule above would govern nothing. **No new call site:** `isBlockedFailingOpen` keeps the two callers ADR-0043 gave it.
- **The cost is accepted, not hidden:** a blocked sender's picture message is downloaded before it is judged, so "no mobile data spent on a blocked sender" is not met for MMS and will not be (docs/01 FR-M12, docs/02 §4.1, ADR-0048).
- **The manual Download / "Try again" tap fetches too** -- an explicit tap is the user asking for that one message. A coordinator's decision; recorded in ADR-0048 and asserted by construction rather than by a test, because `DownloadWaitingMms` takes no block list for a test to set (docs/07, rule 13's coverage statement).
- **Done when:** TC-BLK-09, TC-MMS-05 and TC-MMS-06 pass, and TC-BLK-09 has been seen to fail against the pre-fix code.
- **Not built:** no guard for a push that names nobody or a store that failed (`docs/10` rule 11 -- neither has a sender to ask about, and both fetch as before); no change to who may be blocked, to the Blocked folder, or to what an SMS does.

### 2.30 A local run must not silently skip what CI requires (step id allocated by the coordinator; no new `TC-` id; ADR-0056)
- **Why:** `test_device_scripts.py` and `mutants_device_scripts.py` skipped without `pwsh` unless `REQUIRE_PWSH=1`, so a run without it was green and covered less than CI's; and "the gate" had no definition, so each session ran its own, smaller list (one test script was run by nothing).
- **Scope:** `tools/gate.sh` is the single definition and CI calls it; the two scripts fail without `pwsh` (`ALLOW_NO_PWSH=1` opts out and prints `NOT A FULL RUN`); `tools/test_gate.py` makes drift detectable; `accuracyTest` prints a banner.
- **Done when:** `tools/test_gate.py` passes and each of its mutants is killed; the red case (no `pwsh`) is seen to fail.
- **Not built:** the emulator jobs are not in the gate; no change to `CorpusAccuracyTest`'s skip, which is deliberate.

### 2.9 Hardening
- 14 days daily use, fix every bug with a regression test, battery check (no wakelocks in Battery Historian), test on one aggressive-OEM phone.
- **Phase 2 exit = v1 acceptance in `01-requirements.md` §6.**

## v1.1: after v1 acceptance

Step 2.4 keeps its number and was moved out of phase 2 (ADR-0042), so that phase 2's exit still means v1.

### 2.4 ML fallback (2b)
- Train model on labelled corpus, `ml` module implementing `MlClassifierPort`, timeout, confidence threshold.
- **Done when:** rules + ML ≥ 95 % on the real corpus; APK size increase < 5 MB; TC-ML-* pass.
- **Groundwork done, the step is not (blocked on the owner's corpus):** `tools/ml/` has the training script (Model Maker, average word embedding, Python 3.11, pinned in `requirements.txt` as observed), run end to end on the synthetic corpus to a `model.tflite` (that proves the pipeline, not a model: 46 rows), and `tools/ml/README.md` is the owner's walkthrough. `tools/corpus/` was run end to end on a synthetic export in the real app's shape and four defects fixed (a spreadsheet's byte-order mark made `validate_labels.py` report a missing column; `~` was not expanded on Windows and created `~/sms-corpus/` in the working directory; a missing input still created the output directory; the README named a corpus path and a missing `accuracyTest` that were no longer true). **Not written, deliberately:** `:ml`, `MlClassifierPort`, any MediaPipe dependency in a module (docs/05 §8). **Settled since, by 2.8m:** this step's open question was that an eight-digit sender is classified as a phone number before its text is read, so as specified 2.4 would not move such rows (decision order, docs/05 §3). ADR-0039 (accepted 2026-12-17) decided that a numeric sender's body is scored by the same scorer a business sender uses and moves on a lead of `DECISIVE_MARGIN` (2), so the decision order no longer blocks it. **Still open for the owner, and the only thing blocking this step: the labelled corpus.** ADR-0039's margin has not been measured against it either.

### 2.24 A refused provider read is not a zero (step id allocated by the coordinator; no new `TC-` id; ADR-0055)
- **Why:** the device report read a refused thread-id query as an empty list, so a refusal printed as "0 rows" or "none listed".
- **Scope:** the id lists report `ERROR:` like the counts; the sections that use them say `UNANSWERABLE`.
- **Also (step 2.28 is OPEN):** a section that prints the placeholder's code points, privacy-filtered, so the stored bytes can be observed once. **No matcher is changed**, because nobody has observed that it is wrong (ADR-0038 correction).
- **Done when:** `tools/device/test_device_scripts.py` passes and `mutants_device_scripts.py` kills every mutant; the first run on a phone is the owner's and is not claimed.

### 2.16 Auto-clean stops when it cannot see contacts (owner's decision 2026-12-28; step id allocated by the coordinator)

- `AutoClean` refuses to run, and `preview` to count, without contacts access; the worker logs why.
- Settings: the switches cannot be turned on then, and a line says contacts access is needed.
- The contact rule asks `ContactRepository.isSaved`, which throws where `lookup` answers null.
- **Done when:** `AutoCleanTest` and `PhoneLookupContactRepositoryTest` show no delete without contacts, before or during a run.

### 2.17 Auto-clean reaches the Blocked folder (owner's decision 2026-12-28; step id allocated by the coordinator)

- In Blocked, age alone decides, with either existing switch on; the longer age when both are.
- Nothing there is deleted until the user has confirmed a count that included it (ADR-0045).
- **Done when:** the Blocked cases of `AutoCleanTest` and `SettingsAutoCleanTest` pass.

### 2.29 Blocking says what auto-clean will delete (owner's decision 2026-12-29; step id allocated by the coordinator)

- Block shows a count and asks, only when a run would really delete the sender's messages (ADR-0053).
- **Done when:** the step 2.29 cases of `AutoCleanTest`, `ConversationViewModelTest` and `BlockWarningDialogTest` pass.

### 2.27 An instrumented failure shows where it failed in our code (step id allocated by the coordinator; no new `TC-` id)

- `tools/smoke/instrumented.sh` printed the first four lines of a trace. It now prints an excerpt that keeps our own frames (ADR-0057).
- **Done when:** `test-instrumented.sh` shows a frame of ours from below line 4, and every mutant in `mutants-instrumented.py` fails it.

### 2.31 The catch-up does not rest on message ids only going up (step id allocated by the coordinator; `TC-SCAN-17`)
- **Why:** `content://sms` **reuses** ids after a delete, and `content://mms` does not -- observed 2026-12-30 (docs/07 row 2.8d-a). `catchUp` looked forward from a checkpoint only, so a message arriving on a reused id below the checkpoint was never looked at. Observed two-way, with a fresh id as the control: the fresh one was picked up and moved to its tab, the reused one stayed in Personal.
- **Built:** `catchUp` reads a bounded window **under** each checkpoint (`ScanInbox.REUSE_WINDOW`, 500 ids) as well as above it, and relabels the messages in it whose label cannot be about them: none stored, or one written **before the message arrived** (`LabelRepository.classifiedAtOf`, a new port method answered from the label table that is already read whole -- no schema change, no migration). A label as new as its message is left alone; the checkpoint is never moved down, and is only written when it moved.
- **Two cases, and only one was seen.** (a) A reused id with **no label** -- **what was observed**. (b) A reused id whose deleted predecessor's label is **still stored** (another app deleted it): **not observed**; it is covered because a relabel *replaces*, so the stale label is overwritten at no extra cost, and nothing was added whose only reason is (b). `classificationsOf` and `RebuildAfterRestore`'s thread comparison both miss it, and only the label's age gives it away. Both have a test; a test fixture shows the code does it and no phone has shown it happens.
- **The precondition, stated and not talked up.** Only ids at the **top** are reused (the next is max+1), so a reused id sits within as many ids of the checkpoint as there were newest messages deleted. A reuse deeper than the window is **not seen**: it takes deleting 500 of the newest messages and then receiving one. Deleting older messages frees nothing.
- **Cost: counted, not timed.** A launch used to make one empty read per table. It now makes, per table, one read of the window and the empty read above it (`TC-SCAN-05` asserts the exact reads), one `classifiedAtOf` query per page that reaches below the checkpoint, and writes nothing when nothing is stale. **No timing was taken**: JVM tests use fakes that cannot time a provider and no phone was available. Cold start on the owner's phone was 9.1-9.6 s against NFR-4's 1 s (rows 2.8e-a, 2.8k-a), so the extra reads may not be assumed free; the pass is silent, once per process and 60 s after start, which is why it is off the cold-open path -- a reason, not a measurement.
- **ADR-0061** records the choice, because it reverses a pre-commitment (docs/04 said a `label_fingerprint` column would be added if testing showed reuse) and names what the window gives up: a guarantee at any depth. **ADR-0016 is not amended** (it governs *when* a scan runs), and **ADR-0058 stays reserved and unwritten**: an ADR asserting what a platform does with ids is unfalsifiable by anything in this repository, so the observation lives in this step and in docs/07 row 2.8d-a, with its date and build (rule 15).
- **Step 2.8f does not cover this, although a comment in the code handed it the case, and that comment was wrong:** `RebuildAfterRestore` samples the lowest 200 labels per table and triggers on a simple majority being wrong; this defect produces one wrong label at the top. Wrong end of the table, and three orders of magnitude below its trigger. The sentence is removed from `ScanInbox`.
- **`label_fingerprint` (docs/04 §3) was never built, and docs/04 said in the present tense that it was.** That sentence is corrected in this step (the worse half of the find). A fingerprint would catch a reuse of any depth, at the cost of a schema change, a migration and an instrumented `TC-DB-02`; ADR-0061 records why the window was chosen.
- **Done when:** `TC-SCAN-17` passes and has been seen to fail against the pre-fix code (docs/07 §3.11, "Step 2.31").
- **Not established:** whether a Pixel's provider recycles ids the same way. The observation is an API 34 emulator's, which is why docs/07 row 2.8d-a stays open.

### 2.32 A resumed first scan reports progress honestly (step id allocated by the coordinator; `TC-SCAN-18`)
- **Why:** FR-S6 requires the first scan to show progress. A resumed scan restarts its count at 0 while the total stays the whole inbox, so the bar reports less done than is done; on a large inbox it reads as a scan that has made no progress at all. Observed 2026-12-30 in the same sitting.
- **Scope:** progress is reported against the work this run still has, or the checkpoint is counted into what is already finished. Either satisfies FR-S6; choosing between them is this step's job and needs no ADR.
- **Built -- the first option, chosen, and why.** Progress is reported **against the work this run still has**: `processed` counts from 0 and `total` is the sum over both tables of the rows above **that table's own checkpoint** (`MessageRepository.countAbove`). Counting the checkpoint into what is finished would need the same new read *and* a second count of each whole table, for a bar that would then resume at 60% instead of at 0%; the user sees "N of M" and a bar, and both are now true of this run. A fresh scan is the same code with checkpoints of 0, so its total is the whole of both tables.
- **The total's source changed, and that is a behaviour change to say out loud:** it was the sum of the conversations' message counts (an estimate of every message in every thread); it is now the provider's row count of each table above the checkpoint, which is **the number of rows the scan will walk** (it passes sent messages and waiting MMS too). The two can differ; the new one is the quantity `processed` counts in.
- **`countAbove` is new:** nothing counted rows above an id (`count(kind)` is the whole table). Two implementations that query only `_id` (`TelephonySmsDataSource`, `TelephonyMmsDataSource`), the fake, and the benchmark override (which cannot scan).
- **Unchanged on purpose:** a count that fails still reports `scanTotal` and yields a total of 0, which draws no bar (`total > 0` is what the inbox checks) and does not stop the scan.
- **Cost, counted not timed:** two `COUNT`-by-cursor queries (ids only) once per scan run, not per launch; **not timed on a device**.
- **Done when:** `TC-SCAN-18` passes and has been seen to fail against the pre-fix code (docs/07 §3.11, "Step 2.32").
- **Not cosmetic, and recorded as such because it was first called so:** FR-S6 names progress as a requirement, and a resumed scan is exactly what the walkthrough's B5 exercises, so this is that row's own result rather than an aside to it.

### 2.33 A refusal the user cannot see is a defect (step id allocated by the coordinator; `TC-CLEAN-05`, `TC-MMS-07`, `TC-TX-07`, `TC-TX-08`; ADR-0059; `docs/10` rule 16)
- **Why:** three places decline to act and tell nobody. Auto-clean's confirmed delete is discarded when the daily work already exists, so "Delete N messages now?" does not delete *now* (`AutoCleanWorker.kt`:51-53 enqueues with `ExistingPeriodicWorkPolicy.KEEP`, against `strings.xml`:56-57). An MMS download on a device with no MMS stack returns after a log line (`MmsDownload.kt`:49). A send that threw is caught and logged while the composer has already cleared the box (`ComposeViewModel.kt`:86-120), and the inbox row then previews the failed text as an ordinary unread message.
- **Each guard is correct, and that is why this is one step.** The MMS guard stops an `UnsupportedOperationException` taking the receive path down with it, and ADR-0045 requires a confirmed count before anything is deleted. What is wrong in all three is that the user cannot tell and cannot recover.
- **Scope:** one step, three tests, each red before green. `ComposeUiState` has no error field at all, so the send case needs one before it can report anything.
- **Built (2.33); ADR-0059 decides how a refusal surfaces:** words, as screen state, where the thing was asked for, with
  what can still be done beside them; never a retry the user did not ask for. `TC-CLEAN-05` needed no message: a
  confirmed count now queues one run (`AutoCleanWorker.enqueueNow`).
- **A stalled send offers Retry after 1 hour, a chosen number and not a measured one.** At that point Retry can produce
  a duplicate, because the stalled send may have gone or may still land; the warning says so.
- **A fourth instance, added 2026-12-31 from the phone sitting (`TC-TX-08`):** two threads have shown "Sending..." for months with no Retry. Same shape, same step -- refused, silent, unrecoverable.
- **Done when:** `TC-CLEAN-05`, `TC-MMS-07`, `TC-TX-07` and `TC-TX-08` pass, and each has been seen to fail against the pre-fix code.
- **Not built:** no change to what any of the three guards refuses, and no notification-action confirmation anywhere -- FR-S11's absent Copy OTP action is silence chosen on purpose (ADR-0020) and is not this defect.

### 2.34 A thread nothing will ever arrive in is not told it is waiting (step id allocated by the coordinator; `TC-SCAN-19`)
- **Why:** a thread with only sent messages shows "not been sorted yet ... shown in Personal until it is". Sorting happens when a message is classified on arrival, so a thread the user has only ever sent to has no arrival to classify and the wait never ends. Observed on the owner's phone, 29-31 Dec 2026.
- **Scope:** such a thread is not given the waiting explanation. Whether it gets a different one or none is this step's to decide.
- **Built, and wider than the report:** the dialog asked about the newest message **of any box**, and only a *received* message is ever classified. So the defect was not only "a thread of nothing but sent messages": **any thread whose newest message is the user's own reply** read as "not sorted yet" too, which is the commoner case and was not in the report. `ConversationViewModel.onWhyThisCategory` now asks about the newest **received** message, and `ExplainCategory` answers a thread with none received with its own basis, `NOTHING_RECEIVED` ("Nothing has been received in this conversation, so there is nothing to sort. It stays in Personal."), a different explanation and not none, because the user asked and a dialog that says nothing is a refusal they cannot see (step 2.33's point).
- **A waiting MMS keeps "not sorted yet"**: it is received, and it will be classified when it is downloaded, so the wait is real. Only a thread where nothing can arrive is told otherwise.
- **Done when:** `TC-SCAN-19` passes and has been seen to fail against the pre-fix code (docs/07 §3.11, "Step 2.34").
- **Not covered:** the explanation reads the newest received message's own label. A thread whose newest received message is a waiting MMS says "not sorted yet" even when older messages are labelled and the conversation sits in a tab; that is how it behaved before this step and was not changed.

### 2.35 Mark unread exists (step id allocated by the coordinator; `TC-READ-16`)
- **Why:** FR-M10 says "Mark read/unread". The read direction works; **there is no unread direction anywhere in the app**, and before this step "Mark unread" occurred zero times in `docs/07` too, so nothing claimed to cover it. Absent rather than broken (`docs/10` rule 13).
- **Scope:** mark unread on a message and on a conversation, and the row returns to unread.
- **Built:** `MarkUnread` (a selection of messages) and `MarkConversationUnread` (a thread, by its **newest received** message: one row, so the count goes to 1 and not to the length of the thread), over `MessageRepository.markMessagesUnread` and `latestReceivedOf`. The provider write sets `read = 0` and **leaves `seen` alone** (setting it back would make the platform announce the message twice).
- **Where it is offered, decided here:** the inbox's selection menu beside *Mark read*, and the message-selection bar inside a thread. **Not** on the notification (it exists because a message is unread), **not** as an inverse of *Mark everything read* (nothing asks for "everything unread"), and **not** in the open thread's overflow, because opening a thread marks it read (ADR-0032) and the next open would undo it.
- **Done when:** `TC-READ-16` passes and has been seen to fail against the pre-fix code (docs/07 §3.6 has the mutants and the CI run ids).

### 2.36 What "From" means on a message the phone sent (step id allocated by the coordinator; `TC-DET-02`; ADR-0060)
- **Why:** a sent message's details label the recipient's number "From". **FR-M20 is silent on sent messages**, so nothing is breached -- there is nothing to breach. This is a decision before it is a fix.
- **Scope:** ADR-0060 decides what the details screen names on a sent message; the fix follows it. Do not fix first and record afterwards.
- **Done when:** `TC-DET-02` passes and has been seen to fail against the pre-fix code, and ADR-0060 is accepted.

### 2.37 One scope-picker pair, not two (step id allocated by the coordinator; `TC-SEL-05`, `TC-UI-17`)
- **Why:** two findings that are one. `conversation_scope_sender` / `conversation_scope_conversation` (`feature/conversation/src/main/res/values/strings.xml`:169-170) are duplicated verbatim as `inbox_scope_*` (`feature/inbox/src/main/res/values/strings.xml`:94-95). The conversation copy draws a header with no item under it; the inbox copy says "This conversation" with two conversations selected.
- **Scope:** the duplication and both misuses. **Check whether the root cause is shared before writing the tests:** if one fix kills both, the second test must be written to fail for its own reason and not as a copy of the first.
- **The root cause is not shared, which the step checked before writing either test.** The
  conversation header tested `organise != null` — the predicate for the group above it — and was
  wrong in *both* directions (drawn over nothing; and absent over Block when a thread had no
  organise block, which an existing assertion had recorded as correct). The inbox menu never
  received the `count` its parent already had, so both its headers were fixed singulars. Neither
  fix touches the other's code: restoring the old predicate fails two tests in `ScopeHeaderTest`
  and none in `SelectionScopeTest`, and restoring the singulars fails three in
  `SelectionScopeTest` and none in `ScopeHeaderTest`.
- **The duplication was the only shared part**, and all of it is gone: `ScopeHeader` and the two
  strings now live once in `core:designsystem`. The sender plural carries no number on purpose —
  the selection counts conversations, and two can share a sender.
- **Done when:** `TC-SEL-05` and `TC-UI-17` pass, each seen to fail against the pre-fix code.
  **No baseline moved** (checked, not assumed: every committed baseline has these menus closed).

### 2.38 A test id in the code has a row in docs/07 (step id allocated by the coordinator; no new `TC-` id)
- **Why:** `TC-OTP-11` and `TC-OTP-12` are test names in `core/classifier/src/test/kotlin/app/smsorganizer/core/classifier/OtpExtractorTest.kt` with no row in `docs/07`. On `main` there are 204 `TC-` ids in test code and 260 in `docs/`, and those two were thought to be the only ones that live in code alone. **The check found a third: `TC-READ-12`**, named in a comment in `ObserveInboxFirstPaintGateTest` and only reserved in prose in `docs/07`; it now has a row marked reserved, so the id is not free. **Nothing under `tools/` checks that direction** -- the same one-way enforcement rule 14 names for `gate.sh` against `docs/07` section 5. Observed when the coordinator issued `TC-OTP-11` for a new finding, having read the ceiling from `docs/` alone; the collision was caught before it was applied, by reading the test code.
- **Scope:** a check under `tools/`, run by the gate, that fails when a `TC-` id in test code has no row in `docs/07`. **One direction only:** the ids that live in `docs/` alone are device rows and tests scheduled for a later release, which are legitimate, so a two-way check would be wrong. Give `TC-OTP-11` and `TC-OTP-12` their rows in the same step.
- **Done when:** the check is seen to fail against those two ids as they stand today, and to pass once their rows exist.

### 2.39 The largest font reaches everything (step id allocated by the coordinator; `TC-UI-18`, `TC-UI-19`, `TC-UI-20`)
- **Why:** at the largest font the Promotions tab sits off screen until the tab strip is swiped, "a.m./p.m." is clipped in the time picker, and "Allow exact times" is clipped until the dialog is scrolled. The first reads as the serious one and is not: the strip is a `PrimaryScrollableTabRow`, so the tab is reachable by the scroll step 2.2b chose for exactly this. What it earned is a guard that the scroll stays (TC-UI-18), not a change to the layout. Contrast passed everywhere measured (minimum 4.79:1), so this is layout, not colour.
- **Scope:** the three clippings. **No `TC-A11Y` family is opened here** -- it has zero instances and opening one is a convention change; if font-scale coverage keeps growing, propose the family as its own step with the convention written down.
- **Built so far: `TC-UI-19` and `TC-UI-20`.** Above Android's "Larger" step the picker takes the
  time by keyboard instead of by dial — the remedy Material names for constrained space — which
  un-clips a.m./p.m. and brings "Allow exact times" inside the dialog. Each was seen to fail
  against the pre-fix code, and the two mutants fail disjoint sets (`docs/07` §3.12).
- **The viewport they are tested at is measured, not chosen:** the defect reproduces at 560 dp of
  height at font scale 2 and not at 640 dp. The largest font *and* a larger display size together
  are what get a Pixel there. The two new baselines are the first in this repository of any
  dialog above font scale 1.0.
- **`TC-UI-18` is a guard on the scroll, not a fix for a fit.** The three tabs need about
  **630 dp** at font scale 2 — Personal 166, Transactions 228, Promotions 228, measured on a
  320 dp screen — so they cannot all be on screen at once and no layout makes them. **That is
  why the strip scrolls**: step 2.2b chose a `PrimaryScrollableTabRow` on the owner's rule that
  a tab a scroll away is a better failure than a word broken in half, and "Promotions starts
  82 dp past the edge" is that decision working rather than a defect found against it.
  So the measurement's use is to show the scroll is **load-bearing at a large font**, and
  TC-UI-18 asserts every tab is *reachable by scrolling* — never a width. Its mutant is the swap
  to a fixed `TabRow`, which fails all three of its tests; before this step nothing in the suite
  would have caught that swap.
- **Done when:** `TC-UI-18`, `TC-UI-19` and `TC-UI-20` pass, each seen to fail against the
  pre-fix code or, for TC-UI-18, against the swap its guard exists for.

### 2.40 The device report cannot see drafts, and says so (step id allocated by the coordinator; no new `TC-` id)
- **Why:** `tools/device/device-report.ps1` reports a thread holding only a draft as empty, because the shell it queries through cannot see drafts. **Row 2.8l-a instructs future runs to read `threads_zero_messages` from that script**, so the row's own method can manufacture the finding it is looking for (`docs/07` §7.4).
- **Scope:** the script either counts drafts or states that it cannot, and row 2.8l-a's instruction is corrected either way. **A number it cannot take must print as `UNANSWERABLE`, not as a zero** -- step 2.24's rule, which this is a missed instance of.
- **Done when:** `tools/device/test_device_scripts.py` covers the draft-only case and its mutants are killed.
- **What was built:** the draft thread ids are read per table; the report says how many zero-message threads are draft-only, picks a candidate with no draft for the row's detail, and counts drafts beside rows for it. **Whether the shell can read drafts is NOT established** (no phone run), so every zero is worded "none this shell can see"; the `message_count` mechanism is docs/04's, not observed here.

### 2.41 Label an unsent draft as a draft (step id allocated retroactively by the coordinator; PR #157)
- **Why:** a draft-only thread was drawn as an ordinary sent bubble, so an unsent message read as sent. Observed on the owner's phone and fixed in PR #157, which was opened **before any id was allocated**.
- **Recorded retroactively, and why that matters:** the fix is real and verified on the phone, so this is bookkeeping, not a challenge to it. But a fix that lands without a step teaches the next session that the step order is optional, which is why the id is being written down rather than left out.
- **Done when:** PR #157's tests pass; the step exists so the fix has a place in the plan.

### 2.42 The keyboard does not push the conversation off screen (step id allocated retroactively by the coordinator; PR #158)
- **Why:** opening the keyboard in a short conversation pushed the title, the Back affordance and every message off screen; also seen at the largest font. Observed on the owner's phone and fixed in PR #158, which was opened **before any id was allocated**.
- **Recorded retroactively**, for the reason given in 2.41. Verified on the phone at normal font; **not tried at the largest font**, which is where 2.39 lives.
- **Done when:** PR #158's tests pass; the step exists so the fix has a place in the plan.

## Phase 3: Play readiness (only if/when Naruto decides to publish)
- Privacy policy, Data safety form ("no data collected/shared"), Permissions Declaration Form (default SMS handler), store listing that states the core SMS function, closed testing track (Play needs testers for new personal accounts), target SDK bump.
- Note: Play's updated *SMS or Call Log permission* policy (preview published July 2026) takes effect **27 Jan 2027**; re-read it before submitting.

## Phase 4: Cards, reminders, rule pack
- Extraction templates per type, `card`/`reminder` tables, reminder notifications via exact alarms (`SCHEDULE_EXACT_ALARM` justification) or WorkManager, signed rule pack download (adds `INTERNET`).

## Phase 5: Later
- Encrypted Drive backup (FR-L4; the local export of FR-B1 ships in v1 instead -- ADR-0005), spam tab, Hindi UI, finance summary, FTS search.

## Definition of done (every PR)

1. Code + tests in the same PR; new behaviour has a test ID added to `07-testing.md`.
2. CI green (build, unit tests, lint, detekt).
3. No new lint warnings; no message bodies in logs.
4. Docs in `docs/` updated if the design changed (and an ADR if a decision changed).

### 2.43 FR-M17's inbox half, restored (owner's decision 2026-12-31; `TC-CONT-03`)
- **Why:** FR-M17 reads "Add an unsaved number to contacts, or open the existing contact, from a conversation **and from the inbox row**". Step 1.7c built the in-conversation half; step 1.7d gave up the inbox half, and section 3 of `docs/07` records that `TC-CONT-01` and `TC-CONT-02` lost it there. The requirement and the app have contradicted each other since. **The owner settled it on 2026-12-31: build it back, the requirement stands.**
- **Scope:** the action on the inbox row itself, so an unknown number can be saved without opening the thread. `TC-CONT-02`'s rule still holds -- a sender with no digits is not offered it.
- **As built:** in the selection bar's menu when **exactly one** row is selected (the long press is selection since 1.7d, which named this place). Same `contactTargetFor` answer and intents as the thread, so a saved contact gets "Open contact"; choosing either ends the selection. **Not run:** the round trip through a real contacts app from the row (`11` F9).
- **No ADR:** no decision changed. The requirement was always this; the code is coming to meet it.
- **Done when:** `TC-CONT-03` passes with its mutant applied and seen to kill it.

### 2.44 Addressing a new message to a contact (owner's decision 2026-12-31; `TC-CONT-04`)
- **Why:** FR-M7 reads "Start a new conversation to a number **or a contact**". New message offers neither a picker nor suggestions, and `docs/06` says one was never built. **The owner settled it on 2026-12-31: build the picker, the requirement stands.**
- **Scope:** choosing a contact in New message as well as typing a number. **Name the contacts-permission path in the step before writing it:** the app already degrades when contacts access is refused (step 2.17), and this screen must do the same rather than appear broken.
- **As built:** an icon at the end of the "To" box opens the **system's** contact picker for one phone number; no list or suggestions of the app's own. **Contacts permission refused:** nothing changes, because the picker grants a read of the one chosen row. **When there is no number** (no app can show the picker, or the row cannot be read) a line under the box says so and what was typed stays. **Not run:** a real picker on a phone, with contacts access granted and refused.
- **No ADR:** no decision changed.
- **Done when:** `TC-CONT-04` passes with its mutant applied and seen to kill it, and the refused-permission path is covered.

### 2.45 Two rows must not share a test id (step id allocated by the coordinator; no new `TC-` id)
- **Why:** observed on 2026-12-31. `main` carries a `TC-CONT-03` row allocated in PR #162 when the owner settled FR-M17; PR #166, built against an older `main`, adds a **second** `TC-CONT-03` row with different wording. Two rows, one id. Step 2.38's check is **deliberately one-directional** -- it asks whether an id named in test code has a row -- so it reads both rows as satisfying the same id and passes. Nothing anywhere looks at `docs/07` for a repeated id. This is the shape rule 14 names for `gate.sh` against section 5: a direction nobody enforces. The near-miss was caught by a coordinator's trial merge, not by a check, and a trial merge is not run on every branch.
- **Scope:** extend the step 2.38 checker so the gate fails when two table rows in `docs/07` carry the same `TC-` id. **Rows only.** Two *tests* in Kotlin sharing one id is the same class of fault, but it has not been observed, and rule 11 rejects a guard for a fault nobody has seen -- leave that direction unchecked and say so in the code, so the next reader knows it was a decision rather than an oversight.
- **Watch for the legitimate repeat:** an id may appear many times in prose, in a heading, or in section 7.2 beside a mutant. Only a **table row** declares a test. A check that counts prose mentions will fire constantly and be switched off, which is worse than no check.
- **No ADR:** no decision changed.
- **Done when:** a duplicated row is added locally and the gate step is **seen to fail naming the id**, then removed and seen to pass -- red before green, against the real file, not a fixture.

### 2.46 The reply box keeps its words when the send cannot be stored (TC-TX-09)
- **Why:** observed on 2027-01-01, in a temporary JVM test with a fake provider whose
  insert throws: the reply box is **cleared**, nothing is stored, and **no notice
  appears**. The words the person typed are gone and nothing tells them so. This is a
  real observation, not an inference, and it satisfies rule 11 -- but it was seen in a
  **throwaway test that no longer exists**, which is the weakest form an observation can
  take: nobody else can reproduce it from the repository as it stands.
- **Scope:** when storing an outgoing message throws, the composer **keeps its text** and
  the person is **told it was not sent**. Nothing else. Do not add a guard to the other
  throw sites on the send path -- rule 11 rejects a guard for a fault nobody has seen, and
  this step names exactly one.
- **The first task is to make the observation permanent.** Commit the test that was thrown
  away, against the real composer and the real store call, and **watch it fail on today's
  code** -- the reply box empty and no notice -- before any fix. An observation that lives
  only in a deleted test is a claim, not evidence. If the committed test passes first time,
  stop: the fault is not what was reported and the step needs rewriting, not a fix.
- **Not a device finding.** Say so in the PR. It has not been seen on a phone, and a JVM
  fake throwing is not proof that the provider throws there in practice; what it proves is
  that *if* it throws, the words are lost silently. That is enough to fix and not enough to
  claim as a field fault.
- **No ADR:** no decision changed.
- **Done when:** the committed test is seen red then green, and the PR names which throw it
  covers and which it deliberately does not.

### 2.47 The new-message screen tells the truth about what was stored (TC-TX-10)
- **Why:** `ComposeViewModel.onSend` catches **every** exception and reports
  `SendFailure.NothingSaved`, which puts the typed words back in the box and says "Not
  sent, and nothing was saved." The same file's own doc comment says what was intended:
  *"Where nothing was stored the words come back; where the row is stored and marked
  failed they stay in it, and the screen offers to open it, where its Retry is."*
  **The comment describes two paths and the catch collapses them into one.** If the
  provider stores the row and a later write throws, the person is told nothing was saved,
  gets their words back, and sends again -- **two rows, and an SMS can go twice.** An SMS
  costs money and the recipient sees both.
- **The conversation screen already distinguishes these.** Step 2.46 introduces
  `MessageNotStoredException` and pins that a post-store failure is *not* treated as
  unsaved. The compose screen has the same shape and no such distinction, and that
  asymmetry is the strongest evidence this is a gap rather than a reading error.
- **Observed by reading, not by running.** Nobody has seen it happen. Rule 11 is satisfied
  not by an incident but by the **committed test this step requires**: a fake whose store
  succeeds and whose next write throws. **Watch it fail first** -- the screen saying
  nothing was saved and the words returning. If it passes on today's code, stop and say so:
  the reading was wrong and the step should be withdrawn, not worked around.
- **Depends on step 2.46 (PR #177)**, which adds the exception this needs. Do not start
  until it is on `main`, and do not invent a second exception type beside it.
- **Scope:** the compose screen's send path only. Not the schedule path, which already
  keeps its words deliberately, and not any other throw site.
- **No ADR:** this restores the documented intent rather than changing a decision.
- **Done when:** the committed test is red then green, and the PR states that the fault was
  found by reading and has not been seen on a phone.

### 2.48 Do not invite a retry that is not there yet (TC-TX-11)
- **Why:** the composer says **"Not sent. The message is saved in its conversation, where
  you can try again."** `SendMessage`'s own comment says what actually happens: *"The row
  stays in the outbox, where **an hour makes it retryable** (ADR-0059)."* So for up to an
  hour the person follows that sentence into the thread and **finds nothing to press**, in
  the thread or on the scheduled notification. The message is wrong precisely in the window
  it is shown.
- **Not a regression from step 2.47.** The string and the hour both predate it;
  `compose_send_failed_stored` is on `main` before #180. What 2.47 changed is how often the
  stored branch is reached, so it **widened an existing hole rather than cutting one**. Say
  that in the PR: a step that claims to fix a regression it did not cause misleads the next
  reader about when the fault began.
- **Found by reading, not by running.** Rule 11 is met by the test this step requires, not
  by the report. **Watch it fail first**, and if it passes, stop and say the reading was
  wrong.
- **Scope is the words or the wait, not both.** Either the composer stops promising a retry
  that is not available yet, or the row becomes retryable at once on this path. **Do not do
  both, and do not change ADR-0059's hour without an ADR** -- the hour exists to stop a
  failing send being hammered, and that reason has not gone away.
- **Look at the scheduled notification too**, which the same sentence misleads, before
  deciding which side to change.
- **Done when:** the test is seen red then green, and the PR names which of the two it
  changed and why the other was left.

### 2.50 One test builder for ConversationViewModel, not one per class
- **Why, and it is observed, not predicted.** Six test classes in `feature/conversation`
  each keep their own private copy of the `ConversationViewModel` constructor call. When the
  constructor gains a parameter, every copy must be updated -- and a test class written on a
  branch that predates the change **merges cleanly and then does not compile**. This happened
  **twice on 1 Jan** on one PR: first `RetrySend`'s trailing clock lambda, then `markUnread`
  from step 2.35. Both were clean merges with no conflict marker; both were found only by a
  merged-tree build.
- **No `TC-` id, and that is deliberate.** This changes no behaviour, so it earns no row in
  `docs/07` -- the catalogue records what the app does, not how the tests are wired. The
  existing tests passing unchanged **is** the evidence. Do not invent an id to make it look
  like a tested change.
- **Rule 11 is satisfied by the two observations above.** Name them both in the PR, with the
  two parameters and the fact that each merged clean. A reader in March needs to know this was
  a measured cost, not a tidiness preference.
- **The builder must not hide defaults.** Each test currently states the collaborators it
  cares about. A shared builder that silently substitutes fakes for the rest would make a test
  pass while saying nothing -- the vacuous pass this project keeps finding. **Required
  collaborators stay required**; only genuinely inert ones get defaults, and the PR lists
  which and why.
- **Scope is `feature/conversation` only.** Other modules may have the same shape; do not
  touch them in this step. One module proves the pattern.
- **Done when:** the six classes share one builder, no test's meaning changed, the full module
  suite passes unchanged, and adding a parameter to the constructor would now break exactly one
  place. **Demonstrate that last claim** -- add a parameter locally, see one compile error, and
  revert it.
