# 06. Phase-wise implementation plan

Status: v1.2 (2026-12-03). Step 0.1 is done and step 0.3 has been split into 0.3a (done) and 0.3b (waiting on 0.2); the rest is unchanged from draft v1. Each step is small enough for one pull request. A step is done only when its tests (IDs from `07-testing.md`) pass in CI.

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

#### 0.3b Accuracy test — **after 0.2**
- `accuracyTest` Gradle task reading a labelled CSV by path (`-Pcorpus=…`, `05` §9) and
  producing a confusion matrix, per-reason breakdown and the misclassified rows.
- The committed synthetic corpus at `core/testing/corpus/sample-anonymised.csv` as a
  regression suite that must stay at 100 %.
- Naruto labels ~1,000 messages to start (5,000 by phase 2b).
- **Done when:** rules-only accuracy ≥ 80 % on the real corpus.

## Phase 1: Messaging core (~5 to 6 weeks)

### 1.1 Default role and onboarding (`feature:onboarding`, `core:telephony`)
- Manifest with the four required components (stubs that log), `RoleManager` request, read-only mode, `DefaultSmsChangedReceiver`.
- **Done when:** app appears in Settings → Default apps → SMS on an API 26 and an API 36 emulator; TC-ROLE-* pass.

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
