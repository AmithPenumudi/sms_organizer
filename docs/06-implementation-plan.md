# 06. Phase-wise implementation plan

Status: v1.2 (2026-12-03). Step 0.1 is done. Step 1.1 is implemented but not
closed (its instrumented tests need a device); see the note in it. The rest is
unchanged from draft v1. Each step is small enough for one pull request. A step is done only when its tests (IDs from `07-testing.md`) pass in CI.

Time estimates assume one developer working with Claude, part-time; treat them as rough.

## Overview

```mermaid
gantt
  dateFormat  YYYY-MM-DD
  axisFormat  %d %b
  section Phase 0 Foundation
  Project skeleton & CI          :p0a, 2026-12-07, 4d
  Classifier core (JVM)          :p0b, after p0a, 5d
  Corpus tools & accuracy test   :p0c, after p0b, 4d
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
  ML fallback 2b                 :p2d, after p2c, 8d
  Daily-use hardening (14 days)  :p2e, after p2d, 14d
```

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

### 0.2 Classifier core (`core:model`, `core:classifier`)
- `Category`, `Reason`, `Classification`, `SmsInput`.
- `SenderParser`, `OtpExtractor`, rules `Classifier`, keyword JSON, `CLASSIFIER_VERSION`.
- **Done when:** TC-CL-* and TC-OTP-* and TC-SP-* pass; ≥ 90 % line coverage on the module (Kover).

### 0.3 Corpus tools and accuracy test
- `tools/corpus/anonymise.py`: reads an SMS export (from an SMS backup app's XML), replaces names/numbers, writes CSV for labelling.
- Simple labelling helper (CSV in a spreadsheet is fine).
- `accuracyTest` Gradle task producing a confusion matrix.
- Naruto labels ~1,000 messages to start (5,000 by phase 2b).
- **Done when:** rules-only accuracy ≥ 80 % on the real corpus.

## Phase 1: Messaging core (~5 to 6 weeks)

### 1.1 Default role and onboarding (`feature:onboarding`, `core:telephony`) — **implemented 2026-12-03, not yet done**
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
  TC-ROLE tests run where, and which do not run at all yet.
- **Not done, and the reason this step is not closed:** TC-ROLE-02 and TC-ROLE-03
  are written and compile but have **never been executed** — there is no
  emulator or device on the machine 1.1 was implemented on. Neither has the
  "appears in Settings → Default apps on an API 26 and an API 36 emulator" check
  in *Done when*. Both need a device before 1.1 can be called done.

### 1.2 Reading conversations and threads (`core:data`, `feature:inbox`, `feature:conversation`)
- `TelephonySmsDataSource` (SMS only), `ContactRepository`, `ObserveConversations`, `ObserveMessages`.
- Inbox list (no tabs yet), conversation screen with bubbles, date separators, SIM badge.
- **Done when:** existing inbox of the emulator (seeded via test fixtures) shows correctly; TC-READ-* pass; 10,000 seeded messages scroll at 60 fps (Macrobenchmark).

### 1.3 Receiving SMS + notifications (`core:telephony`, `core:notifications`)
- `SmsDeliverReceiver` → `ProcessIncomingSms` (classification can be a stub returning PERSONAL), multipart join, de-duplication, notification channels, Reply / Mark read actions.
- **Done when:** `adb emu sms send` messages appear within 1 s with notification; TC-RX-* pass; app killed → still receives.

### 1.4 Sending SMS + status + dual SIM
- `SendMessage`, `SmsSender`, `SmsStatusReceiver`, `SimRepository`, SIM picker in composer, failed-message retry, `HeadlessSmsSendService`, `SENDTO` handling.
- **Done when:** TC-TX-* pass on emulator; manual test on Naruto's phone with both SIMs.

### 1.5 MMS receive and display
- `MmsWapPushReceiver`, download via `SmsManager.downloadMultimediaMessage`, PDU parsing, persist to `content://mms`, show images/text.
- Highest-risk component. Study Fossify Messages / QKSMS MMS code first; check licences before copying (QKSMS is GPL-3.0, so do not copy its code into a non-GPL app; read it for understanding only).
- **Done when:** group MMS and image MMS from another phone display correctly; TC-MMS-* pass.

### 1.6 Search, delete, block
- Search screen, delete with undo, block sender (`sender_profile.blocked`, in-memory until 2.1 adds the DB).
- **Done when:** TC-SRCH-*, TC-DEL-*, TC-BLK-* pass.

**Phase 1 exit:** Naruto uses the app as the default for 7 days without losing a message.

## Phase 2: Smart inbox (MVP, ~4 weeks + 2 weeks daily use)

### 2.1 Encrypted DB and labels (`core:database`)
- `AppDatabase` with SQLCipher, `KeyManager`, entities from `04-data-storage.md`, DAOs, `LabelRepository`.
- Wire the real classifier into `ProcessIncomingSms`.
- **Done when:** TC-DB-*, TC-KEY-* pass; DB file is unreadable with plain `sqlite3`.

### 2.2 Tabs, first scan, move-to
- `ScanInbox` + `InboxScanWorker` with progress; three tabs with unread counts; "Move to…" with undo; "Why this category?" sheet.
- **Done when:** first scan of 10,000 SMS < 60 s on a mid-range device; TC-SCAN-*, TC-MOVE-* pass.

### 2.3 OTP actions and auto-clean
- Copy OTP notification action + OTP chip; `AutoCleanWorker` + settings.
- **Done when:** TC-OTPUI-*, TC-CLEAN-* pass.

### 2.4 ML fallback (2b)
- Train model on labelled corpus, `ml` module implementing `MlClassifierPort`, timeout, confidence threshold.
- **Done when:** rules + ML ≥ 95 % on the real corpus; APK size increase < 5 MB; TC-ML-* pass.

### 2.5 Hardening
- 14 days daily use, fix every bug with a regression test, battery check (no wakelocks in Battery Historian), test on one aggressive-OEM phone.
- **Phase 2 exit = v1 acceptance in `01-requirements.md` §6.**

## Phase 3: Play readiness (only if/when Naruto decides to publish)
- Privacy policy, Data safety form ("no data collected/shared"), Permissions Declaration Form (default SMS handler), store listing that states the core SMS function, closed testing track (Play needs testers for new personal accounts), target SDK bump.
- Note: Play's updated *SMS or Call Log permission* policy (preview published July 2026) takes effect **27 Jan 2027**; re-read it before submitting.

## Phase 4: Cards, reminders, rule pack
- Extraction templates per type, `card`/`reminder` tables, reminder notifications via exact alarms (`SCHEDULE_EXACT_ALARM` justification) or WorkManager, signed rule pack download (adds `INTERNET`).

## Phase 5: Later
- Encrypted Drive backup, spam tab, Hindi UI, finance summary, FTS search.

## Definition of done (every PR)

1. Code + tests in the same PR; new behaviour has a test ID added to `07-testing.md`.
2. CI green (build, unit tests, lint, detekt).
3. No new lint warnings; no message bodies in logs.
4. Docs in `docs/` updated if the design changed (and an ADR if a decision changed).
