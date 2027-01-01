# 07. Test strategy and test case catalog

Status: draft v1 (2026-12-02).

## 1. Test pyramid

| Level | What | Tooling | Runs where | Speed |
|---|---|---|---|---|
| **Unit (JVM)** | Classifier, parsers, OTP, use cases with fakes, ViewModels | JUnit 5 (JUnit 4 where Android tooling needs it), Truth or kotlin.test, `kotlinx-coroutines-test`, Turbine for Flows | Laptop + CI on every push | Seconds |
| **Robolectric** | Receivers, notification building, `KeyManager` wiring, DAO with in-memory DB | Robolectric | CI on every push | ~1 min |
| **Integration (instrumented)** | Real Telephony provider, real SQLCipher DB, role, end-to-end receive/send on emulator | AndroidX Test, `UiAutomator`, Gradle Managed Devices | CI nightly + before merge to `main` | Minutes |
| **UI** | Compose screens | `compose-ui-test`; screenshot tests with Roborazzi (JVM) | CI on every push (Roborazzi) | ~1 min |
| **Regression** | Golden SMS corpus, screenshot baselines, migration tests, every past bug | All of the above | Every push | — |
| **Performance** | Scroll with 10,000 messages (TC-PERF, step 1.2d); cold start and first scan later | Macrobenchmark on a real phone | Manual, never in CI: an emulator's frame timings measure the host | Minutes |
| **Manual** | Real SIMs, dual SIM, MMS, OEM battery killers | Checklist in §6 | Before each release to the phone | — |

Coverage target: ≥ 90 % lines for `core:classifier`, `core:domain`; ≥ 70 % overall (Kover). Coverage is a guide, not a goal; every requirement ID must have at least one test.

Anything that cannot be answered without a phone on USB is queued in **§7**,
with the command to run it and the reason a JVM test cannot stand in. A step that
defers something to a device adds a row there in the same PR.

## 2. Conventions

- Test names describe behaviour: `` `P suffix header is promotional even with transactional words`() ``.
- Given / When / Then comments in longer tests.
- Fakes over mocks. `core:testing` provides `FakeMessageRepository`, `FakeLabelRepository`, `FakeNotifier`, `FakeSmsGateway`, `FakeClock`, `TestDispatchers`.
- Fixtures: `SmsFixtures.hdfcDebit()`, `SmsFixtures.amazonPromo()`, … built from the synthetic corpus.
- **No real personal SMS in the repo, ever.** Real corpus is passed by path (see `05` §9).
- Every bug fix adds a test whose name includes the issue number: `` `issue 42 - OTP after amount is not picked as amount`() ``.
- **A new `TC-` id is allocated by the coordinating session, not chosen by the
  step that needs it, and a grep is not an allocation.** `TC-READ-08` was taken
  twice: the second step grepped `docs/` and found it free, because the id was
  live on a branch that had not merged and `main` therefore could not show it.
  The same mistake is available to every parallel step, and a grep of `main`
  will keep finding retired and unmerged ids indistinguishable from free ones --
  `TC-READ-06` appears on no branch at all and must not be reused. Ask for an
  id; the coordinating session surveys every remote branch before answering, and
  records the answer here. (The device rows in §7.2 solved the same problem the
  other way, by making their ids step-scoped so they cannot collide; `TC-` ids
  are global because they are referenced from `01`, `02`, `05` and the code, so
  they are allocated instead.)

## 3. Test case catalog

Format: ID, requirement covered, level, case. The `v1` column says what v1 acceptance asks of the case (`01-requirements.md` §6, criterion 4):

- **`✓`**: the test must exist and pass in CI on the release commit.
- **`✓ device`**: no CI job performs the case; it needs a phone or the owner's corpus. It must be recorded as passed in §7, **with the date and the build**. A passing JVM stand-in does not count for it.
- **`v1.1`**: not asked of v1.

A `✓` case can also have a device row in §7.2. CI then covers only its off-device part, and criterion 4 does not by itself ask for the rest.

### 3.1 Sender parsing (TC-SP) — unit

| ID | Covers | Input | Expected | v1 |
|---|---|---|---|---|
| TC-SP-01 | FR-S3 | `AX-HDFCBK-T` | prefix AX, brand HDFCBK, suffix T | ✓ |
| TC-SP-02 | FR-S3 | `vm-airtel-s` (lower case, spaces around) | parsed, suffix S | ✓ |
| TC-SP-03 | FR-S3 | `JD-GOVTIN-G` | suffix G | ✓ |
| TC-SP-04 | FR-S3 | `VM-AIRTEL` (no suffix) | brand AIRTEL, suffix null | ✓ |
| TC-SP-05 | FR-S3 | `HDFCBK` | brand HDFCBK, no prefix | ✓ |
| TC-SP-06 | FR-S3 | `+91 98765 43210` | not a header; isPhoneNumber | ✓ |
| TC-SP-07 | FR-S3 | `56767` | short code | ✓ |
| TC-SP-08 | FR-S5 | `AX-HDFCBK-T` and `JK-HDFCBK-S` | same senderKey | ✓ |
| TC-SP-09 | FR-S5 | `+919876543210` and `09876543210` | same senderKey | ✓ |
| TC-SP-10 | robustness | empty string, emoji, 200-char string, `!!!`, `-` | no crash, parses to UNKNOWN (classifier then defaults to PERSONAL) | ✓ |
| TC-SP-11 | FR-S9 | `  vm-airtel-s  `, `56767`, empty | `raw` is the address exactly as the provider gave it, un-normalised | ✓ |
| TC-SP-12 | FR-S3 | `AD-IDEA-P` | DLT_HEADER, brand IDEA, suffix P — brands are up to 6 characters, not exactly 6 | ✓ |
| TC-SP-13 | FR-S3 | `example_bank_ltd_ab12cd34_agent@rbm.goog` (invented, in the shape observed) | kind `RBM_AGENT` (never `DLT_HEADER`), no prefix/brand/category, business; host compared whole, case-insensitive, address may be padded | ✓ |
| TC-SP-14 | FR-S3 | `someone@example.com`, `x@notrbm.goog`, `x@rbm.goog.evil.example`, `x@evil.rbm.goog`, `x@rbm.google`, `@rbm.goog`, `rbm.goog`, `a@b@rbm.goog` | not an agent; every earlier shape and the whole committed corpus parse as before | ✓ |
| TC-SP-15 | FR-S3 | the same agent | `senderKey` is the whole upper-cased address and the block key `(OTHER, address)`, as before the kind existed | ✓ |
| TC-SP-16 | FR-S3 | agent display names | `…_ab12cd34_agent` → *Example Bank Ltd*; no id token → kept in full; `_foodstuffs_agent` and a 5-character token not eaten; strip that would leave nothing keeps the local part; no word → `null`, never blank; other kinds → `null` | ✓ |
| TC-CL-30 | FR-S3 | agent + debit / promo / OTP; override; saved contact; the same *undecided* text (a tie) from a phone number | TRANSACTIONAL / PROMOTIONAL / TRANSACTIONAL with the code; USER_OVERRIDE wins; CONTACT wins; the phone number stays PERSONAL while the agent's tie is TRANSACTIONAL (this row said "the same debit text" until step 2.8m made a decisive text from a number readable) | ✓ |
| TC-SP-17 | FR-S3 | the base32 (unpadded, lower case) of an invented agent address; the same upper-cased and padded with spaces | RBM_AGENT with the same display name; `raw` stays as it arrived | ✓ |
| TC-SP-18 | FR-S3 | **one agent in both forms; two different agents** | equal `senderKey` and `blockKey` for the two forms of one agent; **unequal** across two agents, in all four pairings | ✓ |
| TC-SP-19 | FR-S3 | the encoding of `x@rbm.goog.evil.example`, `x@notrbm.goog`, `x@evil.rbm.goog`, `a@b@rbm.goog`, `@rbm.goog`, `x@example.com`, `rbm.goog`; valid base32 of ordinary sentences | UNKNOWN: the host test still does all the discriminating | ✓ |
| TC-SP-20 | FR-S3 | a stray trailing bit, a length no byte count gives, a truncation, `=` padding, a character outside the alphabet; bytes that are not UTF-8 (`x\xff@rbm.goog` would be an agent under a lenient decode) | UNKNOWN, never an exception | ✓ |
| TC-SP-21 | FR-S3 | empty, one character, `=`, 200 characters, emoji, NUL, 2,000 seeded random strings; RFC 4648 vectors | never throws, never an agent; the decoder is a base32 decoder | ✓ |
| TC-UC-30 | FR-S3 | a label stored at classifier version 1 for an agent message | the next scan is needed and relabels it (literal 1, so a missed version bump fails) | ✓ |
| TC-NAME-01 | FR-M14 | agent with no contact / with one / non-agent addresses / no-word local part | named from the address / the contact's name wins / unchanged / the address, never blank | ✓ |

**Evidence for the RBM agent rows (step 2.8b, docs/10 §4): 19 mutants, each one textual change restored in a `finally`, same tests green on unmutated code in the same run; 18 killed first time, 1 survived and was fixed.** Host: whole-host test replaced by `false` / `endsWith` / `contains` / case-sensitive / `size < 2` / no trim (H1-H6, all killed; `x@notrbm.goog` and `x@rbm.goog.evil.example` are what kill the last two matchers). Name: id-token regex without the digit requirement (S1, killed by `example_foodstuffs_agent`), id minimum 3 characters (S3), strip failure returning blank (S2), digit required **at the start** (S4) and **two digits** (S5) -- **S5 survived**, because every id in the tests had several digits; the boundary test (exactly one digit, exactly six characters) was added and kills both. Kind `DLT_HEADER` instead of `RBM_AGENT` (K1), key from the local part only (K2), blank name allowed (N1), underscores left in (A12), words not capitalised (A12b), `isBusiness` without the agent kind (A9, killed by the classifier tests and by TC-CL-15), `CLASSIFIER_VERSION` back to 1 (A10, killed only because the stored state in the test is the literal 1), saved contact below the agent name (A11) and the agent name dropped (A11b). **The digit requirement is what tells an id token from a word, and `_foodstuffs_agent` is the case it protects: do not simplify it to "six or more letters and digits".** **Not proven:** the suffix rule beyond one observed id; that the real owner's threads move tabs (device row 2.8b-a); no mutant exists for "content scoring applied to a phone number" (the both-directions test asserts it, nothing rebuilds the bug).

**Evidence for step 2.8m (ADR-0039, docs/10 §4): 19 mutants on the classifier plus 1 on the scan test, each one textual change restored in a `finally`, the same tests green on unmutated code in the same run; 18 killed first time, 1 survived and was fixed, 1 anchor was rejected and re-run.** Margin: strict `>` on the promotional side and on the transactional side, a margin of 1 and a margin of 3. Outcome: the promotional lead filed as Transactional, the transactional lead filed as Promotional, either branch recording `CONTENT` or `PHONE_NUMBER`, the undecided result recording `DEFAULT`, filed as Transactional (the business tie rule), or with a lower confidence, a raised confidence, the lead's sign reversed, and the numeric sender not read at all (the old rule). Scoring: the weak promotional signals dropped. **The survivor:** dropping the amount and masked-account bonuses from the transactional score, because no numeric-sender test depended on them; two tests now do, and the amount-only and mask-only mutants are each killed. **The rejected anchor:** the first strict-margin mutant matched two lines (the `-lead` line contains it); re-run on a unique anchor. The version: `CLASSIFIER_VERSION` left at 2 is killed by the pin test and, **independently**, by `ScanInboxTest`'s label stored at the literal version 2, which tests the property (a stale label is replaced) and not only the number. **One existing test changed** (`the same debit text from a phone number stays personal`): it pinned the behaviour the owner reversed, and now shows the sender-kind difference with a text that is not decisive. **What none of this measures:** the real corpus. The synthetic corpus stays at 100 % and the rule has no row in it, so a number on the owner's `accuracyTest -Pcorpus=…` run is the missing evidence.

### 3.2 OTP extraction (TC-OTP) — unit

| ID | Body | Expected OTP | v1 |
|---|---|---|---|
| TC-OTP-01 | `482913 is your OTP for login. Do not share.` | 482913 | ✓ |
| TC-OTP-02 | `Your OTP is 4821` | 4821 | ✓ |
| TC-OTP-03 | `OTP 482913 for txn of Rs 1500 at AMAZON` | 482913 (not 1500) | ✓ |
| TC-OTP-04 | `Rs 2500 debited from A/c XX1234` | null | ✓ |
| TC-OTP-05 | `Use verification code 77881122 to sign in` | 77881122 | ✓ |
| TC-OTP-06 | `Your code is 1234. Valid till 12-12-2026` | 1234 (not 2026) | ✓ |
| TC-OTP-07 | `aapka OTP 4821 hai` | 4821 | ✓ |
| TC-OTP-08 | `Meet at 1930 tomorrow` (no trigger) | null | ✓ |
| TC-OTP-09 | `PIN reset successful for card XX9876` | null | ✓ |
| TC-OTP-10 | `Your OTP is A1B2C3` | A1B2C3 | v1.1 **First seen on a real message 2026-12-31** (owner's phone): an 8-character letters-and-digits "Verification Code" got no Copy chip, where 19 of 20 numeric codes did. The limitation is user-visible, not theoretical. No new id: this row is it |
| TC-OTP-11 | `OtpExtractorTest`: bodies with nothing to find (`""`, blanks, `Your OTP is coming shortly`, `Hungry? 60% off, use code TRYNEW`, `otp`, `code ` repeated 400 times) yield nothing, and do not crash | null | ✓ **Row added in step 2.38**: the test existed with no row |
| TC-OTP-12 | `OtpExtractorTest`: `OTP 482913 for txn of Rs 1,500.00 at AMAZON` and `Your login code 998877 for INR 25,000 transfer` | 482913, 998877 (an amount written with separators is not the code) | ✓ **Row added in step 2.38**: the test existed with no row |

### 3.3 Classifier (TC-CL) — unit

| ID | Address | Body (short) | Context | Expected | v1 |
|---|---|---|---|---|---|
| TC-CL-01 | `AD-BRAND-P` | "Rs 500 credited as cashback" | — | PROMOTIONAL, DLT_SUFFIX | ✓ |
| TC-CL-02 | `AX-HDFCBK-T` | "Flat 50% off" | — | TRANSACTIONAL, DLT_SUFFIX | ✓ |
| TC-CL-03 | `JD-GOVTIN-G` | any | — | TRANSACTIONAL | ✓ |
| TC-CL-04 | `VM-AIRTEL-S` | "Your bill of Rs 499 is due on 5 Dec" | — | TRANSACTIONAL | ✓ |
| TC-CL-05 | `VM-MYNTRA-S` | "Mega sale! Flat 70% off, shop now bit.ly/x" | — | PROMOTIONAL | ✓ |
| TC-CL-06 | `VM-MYNTRA-S` | "Your OTP is 1234" | — | TRANSACTIONAL, otp 1234 | ✓ |
| TC-CL-07 | `HDFCBK` (no suffix) | "Rs 2,000 debited from a/c XX1234" | — | TRANSACTIONAL, CONTENT | ✓ |
| TC-CL-08 | `SWIGGY` (no suffix) | "Hungry? 60% off, use code TRYNEW" | — | PROMOTIONAL, CONTENT | ✓ |
| TC-CL-09 | `ABCDEF` | "Hello" (no signals) | — | TRANSACTIONAL (tie) | ✓ |
| TC-CL-10 | `+919876543210` | "Coming home late" | — | PERSONAL, PHONE_NUMBER | ✓ |
| TC-CL-11 | `+919876543210` | "Your OTP is 556677" | — | TRANSACTIONAL, otp | ✓ |
| TC-CL-12 | `AD-BRAND-P` | any | isContact | PERSONAL, CONTACT | ✓ |
| TC-CL-13 | `AX-HDFCBK-T` | any | override PROMOTIONAL | PROMOTIONAL, USER_OVERRIDE | ✓ |
| TC-CL-14 | `56767` | "Recharge now and get 2GB free" | — | PROMOTIONAL | ✓ |
| TC-CL-15 | corpus | all rows in `sample-anonymised.csv` | — | 100 % match (regression gate) | ✓ |
| TC-CL-16 | corpus | real labelled corpus via `accuracyTest -Pcorpus=…` | — | ≥ 80 % rules-only, ≥ 95 % with ML | ✓ device |
| TC-CL-17 | perf | 10,000 messages | — | < 2 s total on JVM | ✓ |
| TC-CL-18 | FR-S1 | `SBIBANKING` (10 chars, so UNKNOWN) + "123456 is your OTP" | TRANSACTIONAL, otp extracted — an OTP outranks every sender shape | ✓ |
| TC-CL-19 | FR-S1 | `BIGBAZ` + "Exclusive offer! Your bill is ready." | TRANSACTIONAL — one phrase is one signal, even when shorter keywords nest in it | ✓ |
| TC-CL-20 | FR-S1 | corpus row whose quoted body holds a newline | loads as one row, not two | ✓ |
| TC-CL-21 | FR-S1 | `VM-JIO-S` + "Your plan expires on 08-Dec-26. Recharge now to avoid interruption." | TRANSACTIONAL — a recharge CTA alone must not push a service header into Promotional | ✓ |
| TC-CL-22 | FR-S1 | an eight-digit sender (invented, not a short code) + "Flat off on everything today, shop now" / "Your bill statement is ready to view" / "Exclusive offer: flat off today, shop now"; "Rs 500 debited today"; "Alert on a/c XX1234 today"; `+919876500000` + a promotional text | PROMOTIONAL / TRANSACTIONAL / PROMOTIONAL, `NUMBER_CONTENT`, 0.7 — a number's text is read; the amount and masked-account bonuses count; a mobile number is a number too | ✓ |
| TC-CL-23 | FR-S1 | a lead of one signal either way; no signal; a tie; "Shop now, bill later"; "your payment of 500 is done, thanks"; a saved contact; a user override; an OTP; `56767` and `AX-BRAND` with the same text; **"Hi, the bill statement is attached"**; `CLASSIFIER_VERSION` | PERSONAL / `PHONE_NUMBER` / 0.9 for anything not decisive (both boundaries, both directions); CONTACT and USER_OVERRIDE win; the OTP is TRANSACTIONAL / `CONTENT`; a business sender's tie is still TRANSACTIONAL; **a non-contact who writes like a bill is TRANSACTIONAL, pinned as a known cost (ADR-0039)**; the version is 3. `ScanInboxTest` also has a label stored at the literal version 2 replaced by the next scan | ✓ |

### 3.4 Use cases (TC-UC) — unit with fakes

| ID | Case | Expected | v1 |
|---|---|---|---|
| TC-UC-01 | `ProcessIncomingSms` happy path | message inserted, label saved, notifier called once with category | ✓ |
| TC-UC-02 | Classifier throws | message still inserted, no label (`a classifier that throws saves no label`), notifier called with PERSONAL fallback, error logged | ✓ |
| TC-UC-03 | Duplicate redelivery within 2 s | one provider row, one notification | ✓ |
| TC-UC-04 | Blocked sender | inserted, **no label** (there is no `blocked` reason; `ScanInbox` labels it), no notification | ✓ |
| TC-UC-05 | `SendMessage` empty body | rejected, nothing inserted | ✓ |
| TC-UC-06 | `SendMessage` 400-char body | inserted once, gateway called with 3 parts | ✓ |
| TC-UC-07 | `MoveConversation` | override written, all sender's labels re-labelled, undo restores | ✓ |
| TC-UC-08 | `ScanInbox` resumes after crash at batch 3 | continues from checkpoint, no double labels | ✓ |
| TC-UC-09 | `ScanInbox` with version bump | re-labels stale rows, keeps USER_OVERRIDE rows | ✓ |
| TC-UC-10 | The inbox on the Promotions tab (`InboxViewModelTest`; `ObserveInbox` takes no category, the tab is filtered in the view model) | shows only that tab's conversations, in the order the repository gave them (newest first, §3.6), pinned ones ahead | ✓ |

**TC-UC-06 (step 2.12)** is `SendLongMessageTest` in `:core:telephony`: `SendMessage` with the real `SmsSender`, on API 26 and 36. The behaviour already existed, so the test passed when first written; it was seen to fail with two mutants: a row inserted per part (`List has more than one element`, and `SendMessageTest` and `SmsSenderTest` **both still passed**), and the body sent as one part (`expected: 3, but was: 1`).


#### Step 1.3b: the receive use case (JVM)

`ProcessIncomingSms` is store, classify, notify, and every one of its tests is
about what survives when the middle step misbehaves.

| Test | What it pins down |
|---|---|
| `a received message is stored, then notified once` | **TC-UC-01**: one row, one notification, in that order |
| `an unsaved sender is shown by the address it arrived from` | The DLT header is the title when there is no contact |
| `a saved contact is shown by name, and makes the message personal` | The name reaches the notifier, and `isContact` reaches the classifier -- a promotional body from a contact is still Personal |
| `a classifier that throws costs the verdict, not the message` | **TC-UC-02**: the message is stored, the fallback is PERSONAL/DEFAULT at confidence 0, and the failure is reported once |
| `a redelivered message is not notified a second time` | **TC-UC-03, notification half**: `isNew = false` stops at the notifier |
| `nothing is notified when the message could not be stored` | A failed write raises; it does not notify about a message that is not there |

TC-UC-01 and TC-UC-02 were covered **except for the label** in 1.3b, because
`LabelRepository` did not exist. Step 2.1 closed that half: see "Step 2.1,
receive-path half" under §3.10.

TC-UC-04, the blocked sender, is not 1.3b's either, for the same reason: the
block list is stored data.

These tests were written after the implementation rather than before it, so
passing proved nothing on its own. Each was therefore checked by breaking the
code it guards -- the redelivery guard, the `reportFailure` call, the contact
name, the `isContact` flag, and the `runCatching` that swallows a classifier
failure. All five mutations were caught, each by the test meant to catch it.

That check is what found the real problem. The six tests had been **running
zero times**: `core:domain` is a JVM module on `useJUnitPlatform()`, Truth drags
JUnit 4 onto the test classpath, and `org.junit.Test` therefore compiles there
and is then ignored by the Jupiter engine -- no failure, no skip, no entry in
the XML report, and a green build. `JvmLibraryConventionPlugin` now drops
`junit:junit` from `testCompileClasspath` in the four JVM modules, which turns
that import into a compile error. The Android modules keep JUnit 4, which
Robolectric needs. See `08-debugging.md` §11.

### 3.5 Default role (TC-ROLE)

Written in step 1.1. The level column matters here: only TC-ROLE-02/03 actually
need a device, so the rest were moved down the pyramid to run on every push.

| ID | Case | Expected | Level | v1 |
|---|---|---|---|---|
| TC-ROLE-01 | Manifest check | Package manager resolves all four required components for our package, each exported and gated by its system permission | Robolectric (API 26 + 36) | ✓ |
| TC-ROLE-02 | Grant role via `cmd role add-role-holder` | the app leaves read-only mode on resume: **the inbox is on screen** (`inbox:tabs`; there is no separate "you are the default" screen, the inbox is the confirmation); the app is the role holder | Instrumented (API 29+) | ✓ |
| TC-ROLE-03 | Remove role | read-only banner shown, "Set as default" offered; the app is no longer the role holder | Instrumented (API 29+) | ✓ |
| TC-ROLE-04 | Manifest permission list | no `INTERNET` permission (NFR-1) | Robolectric | ✓ |
| TC-ROLE-05 | Read-only mode follows the role, by broadcast and by re-check on resume | `isReadOnly` flips both ways; a change with no broadcast is still noticed on resume | Unit (JVM, fake repository) | ✓ |
| TC-ROLE-06 | `isDefaultSmsApp` on both sides of the Android 10 API split; role availability; request intent | `RoleManager.ROLE_SMS` on API 29+, `getDefaultSmsPackage` on API 26-28; no request intent where the role is unavailable | Robolectric (API 26 + 36) | ✓ |
| TC-ROLE-07 | The role is lost **while the inbox is on screen**, with no broadcast (docs/02 §4.5 point 2) | on the next resume the inbox is gone and the read-only banner is shown. The re-read is in `MainActivity`, outside the default/not-default branch: it used to live only in `OnboardingRoute`, composed only when the app is *not* default, so the one state where losing the role matters had no re-read | Robolectric, through the real activity (`MainActivityRoleResumeTest`) | ✓ |

Notes on where these run, so the gaps are visible rather than assumed:

- **TC-ROLE-01 was specified as instrumented and is not.** It is pure manifest
  resolution — no role has to be held — so running it on Robolectric costs
  nothing and fails in CI on every push instead of only on a nightly emulator.
  It also covers the `DefaultSmsChangedReceiver` action string, which is plain
  text in the manifest that nothing else can check.
- **TC-ROLE-02/03 need a real device or emulator and nothing else will do.** The
  role is granted with `cmd role`, and the point of them is the part a fake
  cannot have: that the role really changes hands in the platform and the UI
  follows it across a real pause/resume. **Both ran and passed on 2026-12-04, and later could not pass at all** (see the next bullet)
  on an API 30 `aosp_atd` x86_64 emulator (twice in a row) and on an API 36
  `aosp_atd` x86_64 emulator, so both ends of the range the `@SdkSuppress` allows
  are covered. See docs/06 §1.1 for how to raise either on a machine with no KVM,
  and why `sys.boot_completed` is not a usable ready signal there.
- **TC-ROLE-02/03 passed in step 1.1 and then stopped being able to pass, with no job to notice.** They waited for an
  onboarding confirmation (`onboarding:isDefaultConfirmation`). A later routing change made `MainActivity` show the
  inbox, and not onboarding, whenever the app holds the role, so that confirmation became unreachable in every shipping
  build. On 2026-12-16 a CI emulator run failed both; a semantics dump taken at the timeout showed the **inbox**
  (`inbox:empty`, `inbox:tabs`) on screen with the role held, so the node was absent and not merely late. Raising the
  timeout to 30 s changed nothing while the tag was wrong, which is how the 1 s default was ruled out as the cause. The
  tests now wait for the inbox, the dead confirmation branch and its tag are deleted, and the second failure the dump
  led to (the banner not returning after the role was removed, 30 s) was a **real gap**: nothing re-read the role on resume
  while the app was default. That is TC-ROLE-07's subject. The 30 s ceiling stays on the evidence that Compose's 1 s
  default is too tight on a software-rendered emulator in general, not as a fix for any of the above.
  **Reliability, stated plainly:** on a CI emulator `losingTheSmsRoleReturnsToReadOnlyMode` failed in 2 of 5 combined runs
  (waiting 30 s for the inbox after the grant), with the cause **unobserved**; `grantRole()` now waits for the platform to
  report the holder before the test waits for the screen, and 3 of 3 runs passed after it. That is consistent with the grant
  being the cause and is **not** a flap record. It retries the setup, never an assertion.
  **They pass again, in CI:** the `instrumented` job ran both and both passed on `main` at `5f75769d` (run 51608016739, job 159512934686, 2026-12-24, `ran=9 ok=9`). One run is not a flap record.
- **What TC-ROLE-02/03 no longer assert, and why.** They were specified to assert
  that Android grants the SMS permissions with the role and revokes them without
  it. That cannot be asserted from an instrumented test, and the first run of
  them proved it: losing the role revokes those permissions, and Android kills a
  process whose permissions have been revoked. The process it kills is the app
  under test, which is the process the test runs in, so the run dies before it
  can assert anything —

  ```
  I/ActivityManager: Killing 3808:app.smsorganizer.debug (adj 0): permissions revoked
  W/ActivityManager: Crash of app app.smsorganizer.debug running instrumentation
  ```

  reported by Gradle only as `Instrumentation run failed due to Process crashed`.
  The test now grants the app's runtime permissions up front, while it holds no
  role: granted that way they carry no `GRANTED_BY_ROLE` flag, so losing the role
  does not revoke them and does not kill the run. In exchange the tests assert
  the role holder itself (read from `dumpsys role`) rather than the permissions,
  which is what the permission check was standing in for — proof that the UI is
  not reporting a role change that did not happen. The permission behaviour is a
  recorded manual check in docs/06 §1.1 instead.

  Two routes were tried and rejected first. Revoking the permissions in the test
  to establish a baseline kills the run for the same reason. Granting them *after*
  the role is held is a no-op that leaves the role's flag in place, so the
  revocation still happens. A test APK that instrumented itself and drove the app
  through UI Automator would see all of this from outside a process that cannot be
  killed; that is the honest fix if the permission assertions are ever needed, and
  it costs the Compose test API.
- **A crashed instrumentation run can exit 0, so CI must read the XML.** Observed
  on 2026-12-04: `connectedDebugAndroidTest` printed `BUILD SUCCESSFUL` and wrote
  `test-result-exit-code.txt` as `0`, while the result XML for the same run
  recorded `tests="1" failures="1"` with `Test run failed to complete.
  Instrumentation run failed due to Process crashed.` There was no "There were
  failing tests" line. A run-level failure is not always a build failure, so any
  CI job that runs these tests has to assert on
  `app/build/outputs/androidTest-results/connected/debug/*.xml` -- that the
  expected tests are present and that `failures` and `errors` are zero -- and not
  trust the Gradle exit code alone. The same applies to reading a result by hand:
  check the XML, and check its mtime.

- `cmd role` arrived with Android 10, so TC-ROLE-02/03 are `@SdkSuppress`-ed
  below API 29. The API 26 end of the range is covered by TC-ROLE-01 and
  TC-ROLE-06 (both run on API 26) plus the manual check in docs/06 §1.1, which
  has now been run on an API 26 emulator: the app is offered in Settings →
  Default apps → SMS app, and read-only mode follows `getDefaultSmsPackage` both
  ways.
- TC-ROLE-03's "send disabled" cannot be asserted in step 1.1 because there is
  nothing to send yet. Step 1.4 asserts it off the same `isReadOnly` flag. "No
  SMS permission call made" is not observable from the test either, for the
  reason above — the permissions are pinned so the run survives. TC-ROLE-04
  covers the app never calling `requestPermissions`, and read-only mode keys off
  the role rather than off permissions (docs/02 §4.5), so the gap is narrow.

### 3.6 Reading (TC-READ) — instrumented on emulator with seeded provider

| ID | Case | v1 |
|---|---|---|
| TC-READ-01 | 3 seeded threads appear in date order with correct snippets | ✓ |
| TC-READ-02 | Unread count matches `read=0` rows | ✓ |
| TC-READ-03 | Contact name shown for a saved number | ✓ |
| TC-READ-04 | New row inserted by test → list updates within 1 s (ContentObserver) | ✓ |
| TC-READ-05 | MMS `date` in seconds and SMS `date` in ms sort correctly together | ✓ |
| TC-READ-07 | A conversation whose provider snippet is **blank** shows the text of its newest message (SMS or MMS, sent or received); a snippet the provider filled is never replaced; a newest message with no text stays blank ("Attachment"); an unreadable message leaves it blank and is not remembered | ✓ |
| TC-READ-08 | An agent thread whose canonical address is the unpadded base32 of the whole agent URI, over an MMS whose `addr` holds the plain URI: the row is named for the agent (not the encoded string), is the same sender as the plain address, and its preview is the text part (instrumented, `InboxShapesTest`; **two of the three are red until ADR-0030's decoder is on the branch**, see the paragraph below) | ✓ |
| TC-READ-09 | Opening a conversation marks the whole thread read and cancels its notification; a thread already read is not written again; a provider that refuses the write costs the badge and not the screen | ✓ |
| TC-READ-10 | A change that lands **after the observer is registered and before the first read finishes** is read again: the inbox and a thread do not sit stale until an unrelated notification (step 2.8i) | ✓ |
| TC-READ-11 | `ObserveInbox` emits nothing until **each** of its five sources (provider conversations, block list, cached categories, sender overrides, organised flags) has emitted once; releasing the held source brings the row (ADR-0036) | ✓ |
| TC-READ-12 | **Reserved, not written.** No blocked or archived thread is visible in ANY emission during a cold open. Reserved for the step that would change the first-paint gate (ADR-0036); `ObserveInboxFirstPaintGateTest` names it in a comment, and **step 2.38 gives it this row so the id is not free** | not built |
| TC-READ-13 | The newest message of each blank-snippet thread is chosen **by date**, not by id, and read as **one row per thread**: with ids and dates in different orders the preview is the newest message's TEXT (SMS, MMS, and across the two tables, seconds against milliseconds), and a thread of many messages contributes one row; where the provider throws, returns no cursor or returns no rows for that selection, a plain read gives the same previews (step 2.8j, ADR-0037) | ✓ |
| TC-READ-14 | A recipient whose provider address is the placeholder `'UNKNOWN_SENDER!'` has no address, in a group only the placeholder is dropped, and an address that merely resembles it is kept (ADR-0038) | ✓ |
| TC-READ-16 | **Mark unread** is offered on a message and on a conversation, and the row returns to unread (FR-M10's other half; step 2.35) | ✓ |

**Covered at repository level in step 1.2a (Robolectric).** The catalog puts
these on an emulator with a seeded provider, which is where TC-READ-01..04 end
up once there is a list to look at (1.2b). Step 1.2a runs the same assertions
through a real `ContentResolver` against fake Telephony and Contacts providers,
so they fail in CI on every push rather than only on a nightly emulator run:

| ID | Where it runs now | Test |
|---|---|---|
| TC-READ-01 | `:core:data` unit tests | `conversations arrive newest first with their snippet and unread flag` |
| TC-READ-02 | `:core:data` unit tests | the `isRead` assertions in the same test |
| TC-READ-03 | `:core:data` unit tests | `PhoneLookupContactRepositoryTest`, 9 cases |
| TC-READ-04 | `:core:data` unit tests | `a provider change re-emits`, plus the debounce case |
| TC-READ-05 | `:core:data` unit tests | `an MMS date in seconds sorts correctly against an SMS date in milliseconds`, step 1.5a |

**TC-READ-08, the agent thread the emulator can write (`InboxShapesTest`, run by the `instrumented` job, §5).** Three instrumented tests read, through the app's own `ObserveInbox` against the emulator's real provider, a thread shaped like one seen on a real phone: its canonical address is the unpadded base32 of the whole agent URI, over an MMS whose `addr` holds the plain URI, with a readable text part and a blank provider snippet. **Invented agent; nothing of the owner's.** **Which failures are expected, so a red job can be told from a broken one:** `theRowIsNamedForTheAgentNotForItsEncodedAddress` and `theEncodedThreadIsTheSameSenderAsThePlainAddress` are **red until ADR-0030's decoder is on the branch** (the row heading is the base32 string, and the sender key is the encoded string's, so the thread is a different sender from the plain address). `thePreviewIsTheTextPartWhenTheProviderLeftTheSnippetBlank` is green already (#84's fallback) and is there so that a later change cannot break it quietly. Record: without the decoder, run 49695448089: the two FAIL, the preview OK; with it, run 49695452977: all five instrumented tests OK. The preview test's mutant (the fallback never applied) was applied and killed it, run 49696031905. **Limit:** the shape is written from a description of the owner's phone; that the provider keeps it is observed, that it is byte-identical to Google Messages' write is not. The category (Personal against Transactional) is not asserted here: it needs a scan, and the decoder's own JVM tests cover the kind.

**TC-READ-07, the blank thread snippet (step "inbox preview").** On the owner's phone Google Messages is the default SMS app and leaves the `threads` snippet blank over threads that
open with readable text here (an MMS with `m_type=132` and a readable `text/plain` part), so the inbox said "Attachment" over real messages. `TelephonyConversationPreviewTest` (24 cases in `:core:data`, 13 of them the original per-thread set):
a blank snippet over an SMS, over an MMS's text parts, the newest across both tables (seconds against milliseconds), a message the user sent; **never** replacing a snippet the provider filled; blank
means empty *and* whitespace and a one-character snippet is kept; a newest message with no text stays blank whatever an older one said; no messages stays blank; a SMIL layout part is not preview text;
**an unreadable message leaves it blank and the inbox still draws** (injected `SecurityException`), and **is not remembered** (one repository across two emissions); a new message changes the preview
and an unchanged thread is not read again; each table is asked for `date DESC` (`FakeTelephonyProvider` records the sort clause and does not apply it, so the clause is what is asserted).
**Mutants listed before the tests, 12 run on the final code, all killed:** P1 fallback never applied; P2 applied over a provider snippet; P3 oldest instead of newest across tables; P4 MMS text ignored; P5 an older
message's text standing in for a newest with none; P6 cache keyed by thread only (stale after a new message); P7a/P7b either exception not caught; P8 whitespace read as non-blank; P9 sent messages excluded;
P12 a failed read remembered (**it survived the first test set**, which called the flow through two different repositories and so never tested the cache; the test now uses one repository across
two emissions); P14 the SMIL part counted as text (its first anchor missed after a reformat and was rejected, then re-run). **Not mutated:** the OTP masking of a derived preview (P10 in the design note):
the text goes into the same `snippet` field the screens already mask, so there is no second path to mutate, and the existing masking tests cover that field; the cache's `retainAll` (a memory bound, not behaviour).
**Not claimed:** that Google Messages' threads behave like the fake on a real phone (device row below).

**TC-READ-11, the inbox's first row waits on all five sources (step 2.8h, ADR-0036).** `ObserveInboxFirstPaintGateTest`, five tests in `:core:domain`, one per source. Each holds one source with a delegating fake
(`object : Repo by realFake { override fun observeX() = gate }`, `gate` a replaying `MutableSharedFlow`), runs `ObserveInbox` on an `UnconfinedTestDispatcher(testScheduler)` so `expectNoEvents()` means something, then
**releases the source as a positive control** and expects the row: without that, the silence could be a flow that never emits for another reason. It pins today's behaviour and does not say it is right (ADR-0036 recommends
keeping it and measuring). **TC-READ-12 (no blocked or archived thread visible in ANY emission during a cold open) is reserved for the step that would change this; it is not written.**
**Mutants G1-G5, one per source, each `.onStart { emit(default) }` on that source and each applied and seen to fail:** G1 conversations (killed by its test; it also fails 8 of `ObserveInboxTest`, which see an extra empty first
emission), G2 block list, G3 cached categories (also fails `a changed conversation list is re-emitted`), G4 sender overrides (same), G5 organised flags. **5 of 5 killed by the test written for them; none survived, none was equivalent.**
Each mutant needed `import kotlinx.coroutines.flow.onStart` added beside the call, because an extension function cannot be called by its qualified name. **Not claimed:** how long the database open takes on a phone, or whether it is
still running when the inbox first collects (device row 2.8h-a).

**TC-READ-16, Mark unread (step 2.35, FR-M10's other half).** Absent rather than broken: nothing built it and nothing could go red, so the evidence of a red is the mutants below, not a failing run of an old test. What is asserted: the two use cases (`MarkUnreadTest`, `MarkConversationUnreadTest`, `:core:domain`), the provider writes (`TelephonyMessageRepositoryMarkUnreadTest`, `:core:data`: `read` goes to 0 and **`seen` stays 1**; the same id in the other table is untouched; only rows that are read are rewritten; the newest **received** row across both tables, SMS in milliseconds against MMS in seconds, a newer sent message ignored), and the screens (`InboxSelectionTest`, `InboxRouteOrganiseTest`, `InboxScreenTest`, `MessageSelectionTest`, `ConversationSelectionTest`).
**Mutants, each applied and seen to fail.** Domain, run locally: U1 `MarkUnread` calls the *read* write (killed by `it marks exactly the messages it was given unread`); U2 the empty-selection guard removed (killed by `an empty selection never reaches the provider`); U3 the conversation uses `latestOf`, not `latestReceivedOf` (killed by two tests, because a newer sent message is there to be wrongly chosen); **U4 the conversation also calls `markThreadRead` after marking unread SURVIVED the first tests**, which asserted `markedMessagesRead` is empty and not `markedRead`, a different list; the assertion was added and U4 is now killed. Data, CI run **52993106251** on `6126982` (three mutants in one run, each killed by its own test and nothing else failing but the two screenshot baselines): D1 `seen` also set to 0, killed by `marking a text message unread clears read and leaves seen alone`; D2 the `read = 1` filter removed, killed by `only rows that are read are rewritten` (**its first version survived in principle**: the id and the filter's argument were both "1", so the test uses id 5 now); D3 the `type = inbox` filter removed, killed by `the text query asks for the newest first, received only` and `a thread with nothing received has no message to mark`. The mutant commit is in history and was reverted in the next commit (`5a4abfd`): a mutant is never a branch tip.
**Not mutated:** the screens' wiring (a menu item bound to the wrong event, the conversation bar's callback swapped for Mark read); the tests exist and assert the event and the write, but no mutant of the wiring was applied.
**Not claimed:** that a real provider recomputes a thread's own unread flag after one message goes back to `read = 0` (the inbox's count is our own query over the rows, the row's boldness may be the provider's) -- device row 2.35-a.

**TC-READ-14, a provider placeholder is not an address (step 2.8l, ADR-0038).** `TelephonyPlaceholderAddressTest`, four tests in `:core:data`: the placeholder alone leaves the thread with no address; in a group only it goes; an ordinary address is untouched; `AX-UNKNOWN-T` is kept.
**Run in CI by `workflow_dispatch` on the branch (no local Android SDK), `head_sha` checked against the branch head each time. Red before the fix: run 49856352561 at `a3e6915`, 2 of 497 failed, both the placeholder tests. Green after: run 49897461273 at `16f2d03`, `test`, `lint` and `build` all success.**
**Which tests were watched failing:** two of the four. `an ordinary address is untouched` is a **control that passed before and after**: it catches a fix that drops too much, and is not red-first evidence. The lookalike test was added **after** the red run, so its evidence is mutant M2, not a red. The coordinating session also saw the same two red in its own container on 2026-12-16 (3 tests, 2 failed, before the lookalike test existed); the CI run id above is the one anybody can re-run. **Not run:** a mutant that strips *any* address, which is what would validate the ordinary-address control.
(An earlier green `test` at `7586cdc` failed `lint` on a 121-character line; fixed in `16f2d03`.)
**Mutants:** M1 the filter absent (this is the pre-fix code, the red run above): killed by 2 tests. M2 `contains("UNKNOWN")` instead of the exact string, run 49898591058 on a throwaway branch: killed by exactly `an address that only resembles the placeholder is kept`, and nothing else failed.
**Not mutated:** the group case has no mutant of its own (a filter that dropped the whole thread's addresses would fail it, but was not applied). **TC-READ-15 is not used:** the thread itself is not changed (ADR-0038 decision 2).
**Not claimed:** that the row on the owner's phone now reads "Unknown sender" (device row 2.8l-a), or what a listed thread with no readable message is (ADR-0038, open position).

**TC-READ-09, marking read on open (step 2.8c, ADR-0032).** *(Allocated as 08 first and renumbered: #95 had already taken TC-READ-08 for the agent thread shape, on a branch this one could not see. The id went to the PR whose tests exist and whose runs are quoted; this one was a specification with no code. The same collision the step-scoped device-row ids in §7.2 were introduced to stop -- TC ids have no such rule.)* Specified after the owner reported a count that would not clear on a phone where this app **is** the default, and after
**TC-READ-09, marking read on open (step 2.8c, ADR-0032).** *(Allocated as 08 first and renumbered: #95 had already taken TC-READ-08 for the agent thread shape, on a branch this one could not see. The id went to the PR whose tests exist and whose runs are quoted; this one was a specification with no code. The same collision the step-scoped device-row ids in §7.2 were introduced to stop; §2 now carries the rule this collision produced, that a `TC-` id is allocated and not grepped for.)* Specified after the owner reported a count that would not clear on a phone where this app **is** the default, and after
the first explanation offered for it was wrong (the read-only no-op of run 49684110118, which is a real finding about a different case). The cause, **read from `main` at `8b25dee`
and never run**: `MarkConversationRead` had two production call sites, neither of them the conversation screen. **This paragraph was the specification; the record is the paragraph below it,
written by the step that built it.**

What the step must assert, in `:feature:conversation` against `FakeMessageRepository`: opening a thread calls `markThreadRead` for **that** thread id exactly once; the thread's
notification is cancelled with it (the use case already does both -- the test is that the screen reaches the use case); a thread whose messages are all read already still goes
through the same call, because the provider's own `read = 0` filter is what makes it free and a guard in the view model would be a second place to be wrong; a repository that
throws leaves the thread on screen and readable, because a badge is not worth a crash. **The arriving-message case is out of scope** (ADR-0032 Consequences) and must not be
asserted, in either direction.

**Mutants to apply, each named before the test is written** (a mutant that does not compile is rejected, not a survivor -- §4 rule 6): M1 the call deleted; M2 the call made with a
hard-coded or neighbouring thread id; M3 the call moved so it runs on every recomposition rather than once per opened thread; M4 the failure swallowed into a crash instead of a
readable screen. A test that survives its own mutant is not evidence and is not credited.

**What step 2.8c built and observed (replaces the specification above).** `ConversationViewModel` takes `MarkConversationRead` and calls it once from `init`, through the view model's existing `launchReporting`, so a refused write is logged by stage and exception and costs the badge, not the screen. Five tests in `ConversationMarkReadOnOpenTest` (its own class: `ConversationViewModelTest` is at detekt's size limit): opening marks **that** thread read once and cancels its notification; two threads opened in turn are each marked by their own id; three messages arriving into an open thread leave the count of marks at one (asserted **only** as "not marked again" -- ADR-0032 records that the badge returning for them is a deliberate non-goal, and this does not assert the reverse); a thread with nothing unread goes through the same call; a repository that throws leaves the thread on screen with its message. **Mutants, applied one at a time to `ConversationViewModel.kt` and run over the whole `:feature:conversation` suite (the same suite green unmutated), each seen to fail:** M1 call deleted (4 tests fail); M2 `threadId + 1` (4 fail) and M2b a hard-coded `7L` (killed **only** by the two-thread test, which is why it exists); M3 the call moved to every emission of the thread flow (4 fail); M3b the same *added to* the `init` call, so that only a repeat distinguishes it (killed **only** by the arriving-message test); M4 `launchReporting` replaced by a bare `viewModelScope.launch` (killed by the refused-write test). **M3b surviving the first version of the arriving-message test is what found that test vacuous**: it never suspended, so the flow was never collected; it now runs through Turbine, and M1..M4 were re-run after that change. **Not run:** the read-only no-op (Robolectric does not enforce provider permissions), a real provider's acceptance of the write, and a real shade: device row 2.8c-a is the owner's.

**What no JVM test here can settle, and so what the device row is for:** that a real provider accepts the write from the default app and that a real shade takes the notification
down. Robolectric does not enforce provider permissions (`07` §5.1), so the read-only no-op cannot be reproduced in a JVM test at all -- it is not asserted anywhere and must not
be claimed.

**Measured, and then bounded by batching: the cold-start cost of the preview.** **On 2026-12-15 the owner's phone returned 175 threads whose `snippet` is NULL or empty**, by a read-only query of
`content://mms-sms/conversations?simple=true` (equivalent command, re-runnable: `adb shell content query --uri "content://mms-sms/conversations?simple=true" --projection _id:snippet`, then count the rows
whose snippet is `NULL` or empty; the exact command line the owner ran was relayed to me as a result and not as text). The thread ids run from 811 and 617 to 3591, so a blank provider snippet is **common
on a phone that used Google Messages**, not an RCS curiosity: 175 inbox rows were saying "Attachment" over readable messages. **As first written the fix cost three one-row reads per blank thread, 525
provider queries on the first emission after process start**, before the inbox could paint, which is what the cold-start budget measures; that was not acceptable and **it was not capped** (a cap leaves
real rows saying "Attachment", which is the bug). It now costs **per emission, not per thread: at most four queries however many threads are blank** (where the newest-per-thread sub-select is answered, ADR-0037; **the queries, not the rows**: where it is not, the plain reads return every message row of the blank threads, TC-PERF-03), in chunks of 500
ids (`PREVIEW_CHUNK`; SQLite binds at most 999). **175 blank SMS threads: 4 queries** (`a hundred and seventy-five blank threads cost four queries`), and one body is read per thread, never one per message.
**RETRACTED, and it is recorded so it is not rebuilt: "instant".** A first report from the owner's phone (2026-12-15) said the inbox appeared instantly on first open with 175 blank threads; **a later report from the same phone and person said the app takes "5 to 10 seconds" to open.** The first was a first-open impression relayed as if it bounded something; it is **withdrawn**, and nothing here claims the batched cost was observed to be adequate on a real phone. **The state of the timing is UNKNOWN AND DISPUTED.** Not known: whether the 5 to 10 seconds happens on every open or some, and **its cause**: the preview derivation, the classifier-version-2 re-scan and something unrelated to either are all candidates and **none is a finding**. What the batching did is fixed and counted: 525 provider queries on the first emission became 3 or 4 (asserted by a test); that is a bound on the *number* of queries and says nothing about the milliseconds. **One measurement exists (2026-12-15, one run, a Pixel 9 Pro): `am start -W` after `am force-stop` printed `TotalTime` 841 ms, `WaitTime` 844 ms, `LaunchState` COLD.** That is **window to first frame**, and `am start -W` stops there: the first frame can be an empty inbox, so **time to content (the list filling) is NOT measured and NOT bounded by it**. The owner's 5 to 10 seconds may be the time until the list fills, which this number cannot see (the benchmark's blind spot, one layer up); the report **stands unexplained and is not contradicted** by 841 ms, and 841 ms is not "fine". Still open: what is on the screen during the wait (blank, spinner, empty list, the old list) and more runs. **Update, still observation and not diagnosis:** a second cold run measured `TotalTime` 861 ms (the first 841 ms): **two samples, both window to first frame**. The owner reports the screen shows **a loading indicator** throughout the 5 to 10 seconds, so the wait is **time to content**, in the inbox's data path and not in startup, Compose or the window. **An A/B was run:** the owner built `0e942b6` (the #85 merge, before the preview change) and **both builds are slow**, so the wait **predates the inbox preview and is not caused by it** (this does not say the preview costs nothing). The cause is **not established**; candidates (the inbox read and unread counts over both tables, the category join, the version-2 re-scan, something older) are not findings. This is the §5 gap **exercised by a real user, not closed**: CI cannot see a provider-bound wait and `am start -W` stops before the content exists. Row 2.8-f stays open.

**What is still not measured:** the wall-clock time of those queries on the owner's phone (the count was bounded and asserted, the milliseconds were not measured), and a thread whose newest MMS has many parts
(its parts are read in one query, not one per part). **Would `perf-inbox` (§7.2) catch a first-emission cost here? No.** The benchmark build's repositories are in memory (ADR-0006) and never reach
`TelephonyMessageRepository`'s provider reads: that is a gap in the gate, not in this change, and the number belongs to a device row (2.8-e).

**Mutants for the batching, listed before the tests (docs/10 §4):** B1a/B1b/B1c the last chunk dropped (thread ids, bodies, MMS ids); B2a/B2b the **last** row seen kept instead of the first under `date DESC`; B3 the SMS-wins tie
goes the MMS's way (`>=`) and B3b the older table wins (`<`); B4 a thread with no row in either table errors instead of staying blank; B5 the text fetched by thread id instead of the winning row's id (P5 through a
different door) and B5m the MMS parts asked for the wrong ids; B6 the chunk raised to 1000 (over SQLite's limit); B7 the finding query also selects the body. **Run on the final code, all killed: B1a, B1b, B1c, B2a, B2b, B3, B3b, B4, B5, B5m, B6, B7, and the earlier set re-run on the batched code: P1, P2, P4, P6 (count dropped, and date dropped), P7a, P7b, P8, P12 (for the refusal and for the no-cursor path), P14.** Three **survived or missed first time and were fixed**: P6 (count dropped: every test moved date and count together; a count-only and a date-only test were added), P12 (the refusal path had no "not remembered" test; only the no-cursor one did) and P2 (its anchor no longer matched after reformatting, rejected and re-run). **Tests in `TelephonyConversationPreviewTest`: 24.**

**Evidence for the encoded form (step 2.8b-ii): 13 mutants, each one change restored in a `finally`, same tests green on unmutated code in the same run, all killed.** E1/E1b the decoded text tested for the host by substring / suffix
(killed by the encodings of `x@rbm.goog.evil.example` and `x@notrbm.goog`); E2 the canonical re-encode check removed (stray trailing bit, bad length and truncation each reach it); E4 lenient UTF-8 (`x\xff@rbm.goog` becomes an agent);
E5 `=` padding stripped and accepted; E6 upper case not decoded; E7 lower case not decoded (the **observed** form); **E8 the key taken from the raw string instead of the decoded one** (killed by the equal-for-one-agent and unequal-for-two assertions);
E9 two `@` accepted; E12 a UTF-8 failure escaping as an exception; E16 the plain form no longer tried; E17 the last partial character of the encoder wrong. **Not separately mutated, and why:** a length no byte count produces (E3) and a stray trailing bit
are **one rule**, the re-encode comparison, so E2 is both; **a decode attempted before the earlier shapes (E11) is an equivalent mutant by the argument in ADR-0030** (no earlier shape can also decode to an `rbm.goog` address), recorded as such and not as a survivor; the display name of the encoded form is
the same function on the same decoded text, so a name mutant would be the plain-form one already killed. **Not claimed:** more than one observed encoded agent; the two truncated rows were never decoded in full.

**A named defect found by a device observation: two sources of one key (ADR-0030).** For an RBM agent the thread's canonical address (base32) and the message's own address (plain)
parsed to different keys. `Conversation.soleSender` and `blockedBy` (the inbox's Move to..., Block and the Blocked folder) read the **canonical** address; `MessageLabeller` and
`ClassifyAndNotify` read the **message** address. So a Block from the inbox row stored a key no message carries and **incoming agent messages were still labelled and notified**: it was
reachable from the UI, did nothing, and nobody would have seen it fail. No test could have: each path was right on its own input. **Checked and refuted, so nobody revives it: that these threads are treated as groups** (which would have hidden Block altogether). `ObserveConversation` counts distinct addresses over *inbox* messages, and for an inbox MMS that is the FROM row, one agent; the owner's own number (the TO row) is never read for it. **On the phone the thread's overflow menu offers Pin, Mute, Archive, "Why this category?" and Block sender, so `canBlockSender` is true**: that is the evidence, and the key mismatch above is the only block defect. **The lesson for the next author: where two code paths derive the
same key from two address sources, assert that the two sources give the same key for one real sender.** TC-SP-18 does, in both directions.

**The three limits of `FakeTelephonyProvider`, together** (so the next author sees a pattern and not three asides): (1) **it is more permissive than the platform about permissions**: Robolectric does not enforce provider permissions, so a refusal to open a provider cannot be caused (step 2.8's launch crash; device row 2.8-d); (2) **its NULL semantics were more permissive than SQL** until `satisfies` was corrected (#83): a `!=` against a NULL column matched, which turned a guard into decoration; (3) **it records the sort clause and does not apply it**, so "newest" within one table can only be tested by asserting `date DESC` was asked of both tables, and the ordering itself is the provider's. The common shape: a fake that is looser than the thing it stands for lets a test pass on a behaviour the real thing would not have. Each has a named test or device row; a fourth should be added here, not beside the test.

The repository-level TC-READ-03 goes further than the catalog line: the cache is
load-bearing (one IPC round trip per name, for every row the inbox draws), so
there are tests for a hit, a cached miss, invalidation on a contacts change, the
skipped lookup for a DLT sender with no digits, and a revoked `READ_CONTACTS`
returning no contact without poisoning the cache.

**TC-READ-03's start-up half (follow-up to step 2.8): the repository is built before `READ_CONTACTS` can have been asked for.** It registered its
`ContentObserver` in `init`, and registering one opens the contacts provider, which needs the permission: on a fresh install the app died in
`Application.onCreate`'s first scan with a `SecurityException` and no screen (docs/08 §7). The nine cases above all passed, because **Robolectric does not
enforce a provider's permission on an observer registration**, so nothing in the suite could have made it throw. The registration is now **lazy**, on
the first lookup the platform allows, with the refusal a quiet `null` that is neither cached nor remembered; it is a constructor parameter so a test
can stand in for the refusal. Six new cases in `PhoneLookupContactRepositoryTest` (25 in all): building the repository with the registration refused
does not throw; a refused lookup answers nothing, asks the provider nothing and is tried again; granting later registers it and the name comes
through with no restart; **a contact saved after the grant still invalidates the cache** (the staleness a merely-skipped registration would leave);
the observer is registered once however many lookups; a name search does not wait for it. **Choice for the staleness question, with its cost:** register
on the first successful lookup rather than skip, re-attempt after a grant, or accept staleness. Nothing is lost by waiting, because the cache holds only
answers to lookups that were allowed and a lookup is allowed only once the registration has succeeded, so before it there is nothing to invalidate;
the cost is one extra synchronised check on the first lookups, and the one `Log.d` line on the first refusal (no number, no name). **Seven mutants, all
killed** (C0-C6): C0 the original eager registration put back (killed by six tests, headed by `building the repository while the platform refuses the
observer does not throw`), C1 the guard catching the wrong exception, C2 a refusal that latches so a later grant never registers, C3 no registration at all,
C4 a refused lookup cached as a miss, C5 registering on every lookup, C6 reporting a successful registration as failed. **Not proven:** that a real phone
accepts the lazy registration the first time the permission is granted (row 2.8-d), and **ordering**: that registering *before* the query, so a contact
saved in between is not missed, is the right order cannot be shown by a mutant, because the window is a few microseconds.

#### Step 1.3a: the provider write path (Robolectric)

Storing a received message is tested at the same level and for the same reason as
reading one: the job is column names, `ContentValues` and one SQL selection, so
the test goes through a real `ContentResolver` against `FakeTelephonyProvider`
rather than through a fake repository, which would test nothing.

| Test | What it pins down |
|---|---|
| `an incoming message is written to the inbox, unread and unseen` | The columns, both date fields, and `read`/`seen` together rather than either alone |
| `the id and thread id come back from the provider, not from us` | Neither column is sent; threading is the provider's decision (docs/04 §2) |
| `a redelivery of the same message reuses the row already there` | **TC-UC-03, provider half**: one row, not two |
| `the same body from a different sender is a different message` | The check is not on body alone |
| `an identical message timestamped seconds later is a different message` | The far edge of the ±2 s window: two "Rs.500 debited" alerts are two debits |
| `an identical message from more than five minutes ago is a different message` | The far edge of the 5-minute window |
| `marking a thread read sets read and seen, and touches only unread rows` | One update, filtered on `read = 0`, so opening a 10,000-message thread does not rewrite 10,000 rows |

Four of the seven are de-duplication, which is deliberate: the provider has no
unique key for a message, so this selection is the only thing standing between a
redelivered `SMS_DELIVER` and the user seeing the message twice -- or, if it is
too eager, not seeing a message they were sent. Both edges of both windows are
therefore tested, not just the middle.

`FakeTelephonyProvider` evaluates `selection` and assigns `_id` and `thread_id`
itself, and throws on a selection it cannot parse rather than matching
everything. A fake that ignored the `WHERE` clause would pass all seven of these
whatever the repository sent.

The other half of TC-UC-03 -- *one notification* -- is 1.3b's, where there is a
use case to count notifications in.

### 3.7 Receive (TC-RX) — instrumented / emulator console

| ID | Case | v1 |
|---|---|---|
| TC-RX-01 | `adb emu sms send 5551234 "hello"` → row in inbox, notification on `personal` channel | ✓ device |
| TC-RX-02 | 500-char message (multipart) → one row, full body | ✓ |
| TC-RX-03 | App process killed (`am kill`) before SMS → still received | ✓ device |
| TC-RX-04 | Device in Doze (`dumpsys deviceidle force-idle`) → still received | ✓ device |
| TC-RX-05 | Receiver work completes < 10 s even with ML enabled | v1.1 |
| TC-RX-06 | Promotional message → notification is silent | ✓ |
| TC-RX-07 | OTP message → notification shows Copy OTP; tapping it puts OTP on clipboard | ✓ |
| TC-RX-08 | Reply typed into the notification → it is sent, lands in the thread, and the notification goes | ✓ |
| TC-RX-09 | A received SMS is **stored before anything else the receive pipeline depends on is touched** (NFR-3): every suspending dependency never returns, and no dependency at all is called before the store (`SmsStoredFirstTest`, step 2.13) | ✓ |
| TC-RX-10 | On a real phone, how long a received SMS takes from store to notification, well inside the ~10 s `goAsync()` allows (row 1.3d-e) | ✓ device |

**What `TC-RX-09` does not bound.** A green `TC-RX-09` does **not** say the receiver is timely. It bounds no elapsed time, says nothing about finishing inside `goAsync()`'s window, nothing about a slow provider insert (the duplicate query, the insert and the read-back all run before the message is safe), and nothing about process cold start or what the app's wiring builds before the pipeline is called (the test hands the receiver its own). What it does say: a receiver that hangs or is killed after the store loses a label or an alert, not the message. The time is `TC-RX-10`'s, on a phone.

**Evidence: 13 mutants, one call per dependency placed before the insert, all killed.** Nine suspending calls (`isBlocked`, `lookup`, `senderOverride`, `save`, `isMuted`, `unarchiveOnArrival`, `offerCopyOtp`, `channelEnabled`, `markSeen`) failed it by never reaching the store; four that cannot hang (`classify`, `now`, `notifyIncoming`, `reportFailure`) by being in the record. For those four the case pins the order, not survival of a hang.

It was added because the order was unguarded: with `contacts.lookup()` moved ahead of the insert, the whole of `./gradlew test` still passed (observed on `main` at `5f75769d`).

Which of these step 1.3 can actually close: **TC-RX-01..06**. TC-RX-08 is
step 1.4f's, added when the Reply action was built: 1.3c had no send path to give
it, so the case it needs did not exist to be written down. TC-RX-07 needs the
Copy OTP action, which `06-implementation-plan.md` puts in 2.3 with the rest of
the OTP work -- 1.3 gets an OTP message onto the `otp` channel, and 2.3 puts the
action on it. TC-RX-05's "even with ML enabled" cannot be measured before the ML
port exists (2b); 1.3 measures the rules path, which is the floor that number
has to clear anyway.

#### Step 1.3c: channels, the notification, and Mark read (Robolectric)

A notification is not something a fake can check: the channel it lands on, the
style it is built with and the intent its action carries are all recorded by the
platform and only *asked for* by this module. So these tests post real
notifications into Robolectric's shade and read them back out.

**The channels** (`MessageChannelTest`, 8 tests)

| Test | What it pins down |
|---|---|
| `every channel in the design is created, with the importance it specifies` | All five of docs/02 §3.4, and the importance each starts at |
| `every channel is created with a name the user can read in Settings` | A channel with no name is a blank row in the user's Settings |
| `creating the channels twice leaves five, not ten` | Safe to call on every process start, which is what it is for |
| `a personal message goes to the personal channel`, and the same for transactional and promotional | The mapping from verdict to channel |
| `an OTP outranks the category it came in on` | `Category` has no OTP value (docs/05 §1), so the channel is where that distinction gets made |
| `send_failed is not something an incoming message can land on` | It exists for 1.4; no incoming verdict reaches it |

**The notification** (`SystemNotifierTest`, 23 tests -- three added in 1.3d and
seven in 1.4f) covers one notification per
conversation keyed on `threadId`, a second message replacing rather than stacking,
`MessagingStyle` for Personal carrying the sender and the text, `BigTextStyle`
and a plain title for everything else, the channel a promotional and an OTP
message land on, the Mark read action's explicit intent and its per-thread
`PendingIntent`, `cancel` both when a notification is showing and when it is not,
and the two ways a post can be silently discarded -- permission refused, or
notifications switched off.

**TC-RX-06** ("promotional message → notification is silent") is closed as far as
a JVM test can close it: the silence lives in the channel's importance, so
`a promotional message is posted on the silent channel` plus the importance
assertion in `MessageChannelTest` is the whole of what is checkable off-device.
That a phone then actually stays quiet is a device observation, and it rides
along with TC-RX-01..05 in 1.3d.

**The action** (`NotificationActionReceiverTest`, 13 tests -- three added in
1.4c for Retry and six in 1.4f for Reply) covers Mark read doing
both halves of its job, an intent for another action being ignored, a missing
thread id being refused rather than read as thread 0, and a failed provider write
still taking the notification down. `MarkConversationReadTest` (3 tests, JVM)
covers the ordering underneath: the cancel is in a `finally`, so a provider write
that fails still clears the notification, and the failure still reaches the
caller.

Two manifest facts moved into `DefaultSmsRoleManifestTest`, because that is where
Robolectric parses the merged manifest: the action receiver is declared and not
exported, and `POST_NOTIFICATIONS` is requested. Both fail the same way when
wrong -- a Mark read that silently does nothing, and a notification that silently
never appears.

All 28 were mutation-checked, the same way 1.3b's were. Eleven breakages of the
notification code and three of `MarkConversationRead` were each caught by the
test meant to catch them. One mutation was *not* caught on the first pass:
removing the action guard from the receiver, because the wrong-action test sent
an intent with no thread id and the missing-extra guard stopped it either way.
The test now carries a valid thread id, so the action is the only thing that can
reject it.

#### Step 1.3d: the receiver, real PDUs, and the tap (Robolectric)

Robolectric has no shadow for `SmsMessage`, so `Telephony.Sms.Intents.getMessagesFromIntent`
runs the framework's **own GSM decoder** in a JVM test. That turns what looked
like an on-device-only step into a testable one: `Pdu` (test source,
`core:telephony`) builds real `SMS-DELIVER` PDUs -- 3GPP TS 23.040 §9.2.2.1, with
the §9.2.3.24.1 concatenation header -- and the parsing under test is the real
parsing, not a fake joining strings. Every sender and body in it is synthetic
(CLAUDE.md).

**Parsing** (`IncomingSmsFromIntentTest`, 9 tests)

| Test | What it pins down |
|---|---|
| `a message that arrives whole carries its sender, body and both timestamps` | The mapping to `IncomingSms` |
| `a DLT header survives as the sender it arrived as` | The Indian case: `AX-HDFCBK-T` arrives alphanumeric-encoded and must not be normalised, because docs/05 §2 specifies the classifier against that raw form |
| `a multipart message becomes one body, in order` | TC-RX-02's off-device half, and the reason this class exists |
| `a three-part message is joined whole` | 300 characters over three parts, so the join is not a two-part special case |
| `a multipart message is timestamped by its first part` | One message, one timestamp; the last part's would reorder the inbox |
| `the SIM that received it is carried, from the modern extra`, and `from the older extra some devices still send` | FR-M4 on OEM builds that still use the pre-API-22 key |
| `a single-SIM phone sends no subscription and that is not an error` | `UNKNOWN_SUBSCRIPTION`, not a crash |
| `an intent with no PDUs yields nothing rather than an empty message` | A blank row in the user's inbox is worse than a dropped broadcast |

**The receiver** (`SmsDeliverReceiverTest`, 6 tests) runs the real
`ProcessIncomingSms` behind the real receiver with real PDUs in front, so only
the provider, contacts and the notifier are fakes: a delivered SMS is stored and
notified, a multipart one becomes a single row with the whole body, `receivedAt`
comes from this phone's clock and not the sender's, an intent for any other
action -- `SMS_RECEIVED` above all, which every app gets -- is ignored even when
it carries good PDUs, a broadcast with no PDUs stores nothing, and a provider
write that fails neither notifies nor reaches the application scope, where an
exception would take the process down and lose every later message too.

**The tap** (`ConversationIntentTest`, 3 tests, `:app`) tests the round trip
either end of the notification: the intent names this app's own activity and
carries the thread, an ordinary launch or `SENDTO` asks for no conversation, and
neither does a null intent. Both halves live in `MainActivity` (ADR-0007) and the
extra is untyped, so a mismatch between them cannot fail to compile -- it shows
up as a tap that lands on the inbox. `SystemNotifierTest` gained the other end:
the content intent carries the right thread, two conversations do not share one
tap target, and the notification auto-cancels when tapped.
`DefaultSmsRoleManifestTest` gained the manifest fact behind it -- the activity
is `singleTop`, without which a tap while the app is open starts a second copy
of it and `onNewIntent` is never called.

**`seen`** is the gap docs/06 §1.3 found in docs/10 §4 and assigned here:
`marking a message seen sets seen alone, on that row alone`
(`TelephonyMessageRepositoryWritesTest`) pins the column and the `seen = 0`
filter, and three tests in `ProcessIncomingSmsTest` pin when it happens -- after
notifying, not before; not again for a redelivery that was de-duplicated; and a
write that fails costs the flag and not the message.

All 26 were mutation-checked, the same way 1.3b's and 1.3c's were, and all 15
breakages were caught: the multipart parts left unjoined, `sentAt` taken from the
last part, `receivedAt` taken from the sender's clock, the legacy SIM extra
dropped, the `SMS_DELIVER` guard removed, a use-case failure rethrown into the
application scope, the `seen` write removed, rethrown, widened to every row and
widened to also set `read`, one tap target shared by every conversation, the
content intent removed, auto-cancel turned off, a missing thread extra read as
thread -1, and the notification intent made implicit. Nothing had to be
strengthened afterwards this time.

Two things the tests here deliberately do **not** cover. `pendingResult.finish()`
cannot be observed off-device -- whether the work fits in the window `goAsync()`
allows is TC-RX-05, and a JVM test that asserts `finish()` was called asserts
only that the line is there. And the nav host's `popUpTo<Inbox>` has no test: it
is one navigation option, and a Compose navigation test to pin it would cost more
than reading it.

**What is left for the phone:** TC-RX-01..05, queued in §7 with everything else
that needs one. That Android really delivers
`SMS_DELIVER` to this receiver, that it does so with the process killed and in
Doze, and that the work finishes inside the window `goAsync()` allows are not
things a JVM test can answer -- which is the whole reason those five are marked
instrumented.

**Alphanumeric senders: built in step 2.8g (ADR-0035), and not as the screen this paragraph used to promise.** The emulator console (`adb emu sms send`) sends numeric senders only, and observably delivers unreliably, so the senders this app exists to handle (`AX-HDFCBK-T`, DLT headers, OTP headers) had only ever been exercised by JVM tests with hand-built PDUs and by a real phone. The plan was a hidden "Simulate incoming SMS" **screen** in the debug build that called `ProcessIncomingSms`, skipping PDU parsing. **That plan changed, and the reason is the spike's Q2 (§5): the shell cannot reach a non-exported component.** A screen could therefore be opened only by instrumentation, which can call the injector directly, so the screen would have bought a manifest entry, an exported-ness question, and a component to keep out of release builds, and an exported one would let any app on the phone write into the owner's inbox. **What was built instead is `SimulateIncomingSms` (`app/src/debug`, no component of any kind)**: it builds a real `SMS-DELIVER` PDU and calls `SmsDeliverReceiver.onReceive` in-process with the intent a radio-driven delivery carries, so **PDU parsing, SIM attribution and everything from `processIncomingSms` on are the real code**, which the old plan did not cover. Tests: `TC-SIM-01..09` below.

**TC-SIM (step 2.8g, ADR-0035).** What each exercises, and what it does not:

| ID | Case | Tests |
|---|---|---|
| TC-SIM-01 | The PDU builder against **the platform's own parser**: a DLT header, an alphanumeric sender of every length 1..11 (no phantom character), numbers (national, `+`, odd digit count), senders that cannot be encoded refused | `SmsDeliverPduTest` |
| TC-SIM-02 | The body: **every character of the default alphabet on its own**, 7-bit by default, UCS-2 when one character is outside it (Devanagari, the rupee sign, an emoji, the escape character itself), an empty body refused | `SmsDeliverPduTest` |
| TC-SIM-03 | Where one part becomes two, **both sides** (160/161 septets, 70/71 UCS-2 units), the fill bit after the UDH, every length across the part boundary, an emoji never split, no part over 140 octets, ten parts and not eleven; the originator's length and type octets and the numeric filler asserted on the bytes against 23.040 | `SmsDeliverPduTest` |
| TC-SIM-04 | The service-centre timestamp to the second, whatever zone the host is in | `SmsDeliverPduTest` |
| TC-SIM-05 | An alphanumeric sender through the **real receiver and use case**: stored as sent, classified by the suffix on the sender that arrived (`-T`, `-P`), notified; a long message arrives as one; another script arrives whole | `SimulateIncomingSmsTest` |
| TC-SIM-06 | What is settable and what is not: the SIM is the subscription extra; `receivedAt` is the phone's clock and **not settable**; the broadcast has a radio-driven delivery's shape; a sender that cannot be encoded delivers nothing | `SimulateIncomingSmsTest` |
| TC-SIM-07 | **The injector cannot become a parallel path**: the class it calls is the class the merged manifest registers for `SMS_DELIVER`; no component of the debug source set is declared | `SimulateIncomingManifestTest` |
| TC-SIM-08 | **Debug-only**: no shipping source set (`main`, `benchmark`, `noBenchmarkData`, `release`, in any module) names the injector, its PDU builder, its package or its log tag; the debug source set declares no manifest. **And the built APK:** `tools/check-no-debug-tools.py`, run by the build after `assembleBenchmark` and `assembleRelease`, fails if either carries the log tag or the class names | `DebugOnlyBoundaryTest`, `tools/test_check_no_debug_tools.py`, the `verifyNoDebugTools*` Gradle tasks |
| TC-SIM-09 | **On an emulator, with the real provider and real Room:** a DLT header lands in the inbox as sent (type inbox, `date_sent` to the second); a short code and a number arrive as themselves; a two-part message is one row with the whole body; another script is stored whole | `SimulateIncomingSmsInstrumentedTest` (the `instrumented` job, report only) |

**Evidence for the injector (step 2.8g, ADR-0035).** *Mutants, each one change restored in a `finally`, same tests green on unmutated code in the same run:* **29 on the PDU builder and the injector, all killed, after four first-run survivors.** Builder: the alphanumeric length field (floor instead of ceil; packed octets times two), the type octets (alphanumeric, international), the 160/161/159, 153/154, 70/71 and 67/68 boundaries, the fill bit after the UDH, the user-data length with a header, the UDHI flag, the surrogate-pair guard, the escape character admitted as 7-bit, a table entry swapped (`£`/`¥`), the month off by one, the numeric filler `F` replaced by `0`, the 11-character limit made 12, the empty-body and blank-sender guards, the ten-part limit made 9 or 11, UTF-16LE for UTF-16BE, the UCS-2 data-coding value. Injector: the receiver class swapped for another, the subscription extra dropped, the parts reversed, the wrong action, the wrong `format`, the call to the receiver removed. **Four survived the round trip and were killed by new assertions:** the platform parser **forgives** what a network does not (a part over 140 octets of user data, the alphanumeric type's NPI bit, the numeric `F` filler, and the ten-part limit expressed in terms of its own constant), so the parser round trip alone could not tell them from the real thing; they are now asserted **on the bytes against 23.040** (`no part carries more than 140 octets of user data`, the originator's length and type octets, `1530 ... are ten parts and 1531 are refused`). One mutant's anchor missed after reformatting and was rejected and re-run. *The checker:* 9 mutants of `check-no-debug-tools.py`, all killed, one (`rglob` made `glob`) after a first survival that a nested-directory test now kills.
*Red and green records, as the gate's rule asks:* **(1) APK check.** Green: `:app:assembleBenchmark` ran `verifyNoDebugToolsBenchmark` and printed `looked in 2 entries, 0 marker(s)` on a clean build. **Red:** with the injector copied into `app/src/main` and referenced from `SmsOrganizerApp.onCreate`, the same task **failed the build** (`classes.dex: SmsOrg/SimulateIncoming`, exit 1). **That red found only the log tag and not the class names, because R8 renamed them**, which is why the tag is the primary marker. **(2) Source test.** `DebugOnlyBoundaryTest` failed (`no source set that ships names the debug-only injector`) with one comment mentioning the injector in `app/src/main`, and passed when it was removed. **It was first seen GREEN on that same leak**, because a source-reading test is not an input-tracked Gradle test and a comment changes no bytecode: it was UP-TO-DATE. `app/build.gradle.kts` now declares the repository's source text as an input of every `:app` unit test (so a stale pass is not possible), and the red above is from after that. **(3) The instrumented cases on the emulator** (`instrumented` job, report only, API 34 `google_apis` x86_64): **green** on the good build, run 49773466979 (`smoke/2.8g-simulate-1`), `ran=6 ok=6`; **red** on a known-bad builder (the alphanumeric length field as packed octets times two), run 49774256917 (`smoke/2.8g-simulate-bad`), `ran=6 ok=3 failed=3`: **exactly the three alphanumeric-sender cases failed and the numeric-sender case passed**, which is the discrimination the bad builder predicts.

**What none of this covers, in these words.** `goAsync()` returns null outside a real broadcast, so **the receiver runs its null branch here, the path no real message takes**: the `goAsync` lifecycle (work finishing inside the budget, `finish()` always called) is not exercised and stays device-row material (TC-RX-02/03/05). The radio, the OS choosing this app as the `SMS_DELIVER` target and the `BROADCAST_SMS` check are not in the path. **The PDU builder makes only the shapes its author thought of, and the platform parser it is checked against is the same code the receiver uses, so a green round trip is the strongest check available and still says nothing about what a real carrier puts in a real PDU: it is not "Indian SMS is covered".** The GSM extension table (the euro sign, brackets), other TON/NPI values, status reports, class-0 messages and 16-bit concatenation references are not made. **MMS is not simulated** (a real one is a WAP-push notification and a network download, and the RBM/Google Messages shapes never go through this app's receiver at all).

### 3.8 Send (TC-TX)

| ID | Case | v1 |
|---|---|---|
| TC-TX-01 | Send to emulator number → row moves outbox → sent | ✓ device |
| TC-TX-02 | Airplane mode → row ends FAILED with retry button; retry works after | ✓ device |
| TC-TX-03 | Long message split in parts; status SENT only when all parts OK | ✓ |
| TC-TX-04 | Dual SIM picker uses chosen `subId` (manual on device; unit tests that the picker reports the subscription it would send on, that the ViewModel passes it through, and that `SmsSender` asks `SmsManager` for that subscription) | ✓ |
| TC-TX-05 | `SENDTO smsto:123?body=hi` opens composer pre-filled (unit: the intent parser, which intents the activity opens a composer for, and the screen that draws the result; on a handset, tapping a `tel:`/`sms:` link in another app) | ✓ |
| TC-TX-06 | Respond-via-message intent sends without UI (unit: the service against a real `Service` lifecycle; on a handset, an actual incoming call -- §7 row 1.4e-b) | ✓ |
| TC-TX-07 | A send that threw is reported in the composer, not only logged: the user is told rather than left with a cleared box (step 2.33, ADR-0059) | ✓ |
| TC-TX-08 | A send that never completed does not sit as "Sending..." with no way out: the user can tell and can retry (step 2.33's fourth instance) | ✓ |
| TC-TX-09 | A reply the provider would not store keeps its words in the reply box and says it was not sent (step 2.46). JVM with a fake provider that throws; not seen on a phone | ✓ |
| TC-TX-10 | A send whose row was stored is never reported as "nothing was saved", even when recording the radio's refusal fails (step 2.47). JVM with fakes; found by reading, not seen on a phone | ✓ |
| TC-TX-11 | Where a stored message cannot be retried yet, neither the new-message screen nor the notification offers a retry now (step 2.48). JVM with fakes; found by reading, not seen on a phone | ✓ |

#### Step 1.4a: the provider write path for sending (Robolectric)

Storing a message the user wrote, and recording what the radio did with it, is
tested at the level 1.3a's writes were and for the same reason: the job is column
names, one SQL selection, and the fact that **two different facts live in two
different columns**. A fake repository would check none of it, so these go
through a real `ContentResolver` against `FakeTelephonyProvider`.

`TelephonyMessageRepositorySendTest`, 8 tests:

| Test | What it pins down |
|---|---|
| `an outgoing message is written to the outbox, already read and seen` | `Sms.Outbox.CONTENT_URI`, so the provider sets `type` itself; `read`/`seen` both 1, or the thread the user just wrote in goes bold; and the row read back carrying the provider's `_id` and `thread_id` |
| `a date_sent is not invented for a message that has not been sent` | `date_sent` is the network's claim about when a message was sent. Nothing has sent this one, and the incoming de-duplication check reads that column (docs/02 §4.1) |
| `a provider that refuses the insert is reported, not papered over` | A fabricated id would be handed to `SmsManager`, and the status receiver would then write the result onto whatever row really had it |
| `a sent message leaves the outbox and loses any earlier error` | `type` to `SENT`, and `error_code` back to 0 -- a retry that succeeds otherwise keeps the old error, which is what the UI draws its Retry button from |
| `a failed send is recorded with the error the radio gave` | `type` to `FAILED` *and* the `error_code`, so the failure can say more than "failed" |
| `a delivery report completes the status without touching where the message sits` | `status`, never `type`: a delivery report that rewrote `type` would undo the send it is reporting on |
| `a delivery that failed is recorded without undoing the send` | The message did leave the phone. Writing this as a send failure would offer Retry for a message sitting on the recipient's phone |
| `an outcome is written to the one message it is about` | `_id = ?` and nothing wider. Every part of a multipart message reports separately and several messages can be in flight |

All 8 were mutation-checked and all 12 breakages were caught: the outbox swapped
for the sent box, the row written unread, the chosen SIM dropped, the body
written as the address, `date_sent` invented, `date` taken from the clock instead
of the caller, the error code left behind after a success, a failure recorded
without its code, a delivery report rewriting `type`, a failed delivery recorded
as a failed send, the selection widened to every row, and a refused insert turned
into a fabricated row.

Two of those twelve first came back as *not* caught, and both times the harness
was wrong rather than the test: one mutation added a dead expression without
removing the `put` it was meant to delete, and the other edited the middle of a
comment and left the line below it intact. A mutation that does not change
behaviour proves nothing about a test, so the rule this step adds to the practice
is to read what the mutation actually did to the file before believing a miss.

Two refactors the new methods forced, both in `core:data` and neither of them
behaviour: `TelephonySmsDataSource` crossed detekt's 11-function limit, so the
conversation-list and `canonical-addresses` reads moved to `ConversationQueries.kt`
as `ContentResolver` extensions -- everything left in the data source reads or
writes the one `content://sms` table. And `FakeTelephonyProvider.insert` grew a
third exit when it learned to refuse, so its two null paths became one.

One thing this step found rather than added: `FakeTelephonyProvider.typeFor` read
`uri.pathSegments.getOrNull(1)`, and `content://sms/outbox` has **one** path
segment. Every insert had been defaulting to the inbox and the `sent` branch had
never once matched -- invisible while only 1.3a's inbox inserts existed.

#### Step 1.4b: the use case and the `SmsManager` wrapper

Two classes, two levels. `SendMessage` is a pure-JVM use case tested against
`FakeMessageRepository` and `FakeSmsGateway`; `SmsSender` is a wrapper over
`SmsManager` and is tested through Robolectric's `ShadowSmsManager`, because what
it has to get right is which manager it asks and what it passes.

`SendMessageTest`, 5 tests:

| Test | What it pins down |
|---|---|
| `the message is written to the outbox and then handed to the radio` | Address, body, the chosen SIM and `createdAt` from the injected clock; and that the radio is handed the **stored** row, so the id every later status write needs is the provider's own |
| `a message with no text is neither stored nor sent` | Empty and whitespace-only. Android divides an empty body into zero parts, so the row would exist with no part for a report to arrive about |
| `a message with no recipient is neither stored nor sent` | The same guard, other half |
| `a send the platform refuses marks the row failed and still reports the failure` | The row is already written when the radio refuses, so the outcome has to be recorded -- otherwise the bubble sits on "sending" with no Retry -- *and* the failure is still thrown, because the caller has to log it |
| `a refused insert never reaches the radio` | Nothing sent and nothing marked: there is no row to mark, which is the whole reason the insert goes first |

The last two are what pin the order down between them, without a test that tries
to observe sequencing directly.

`SmsSenderTest`, 5 cases, plus `SmsSenderDefaultSubscriptionTest`, 1 -- each run
on **API 26 and API 36**, so 12 runs between them. Getting hold of an
`SmsManager` is an API-level split: Android 12 registered it as a system service
and added `createForSubscriptionId`, and below that the only way in is the
deprecated `getDefault` / `getSmsManagerForSubscriptionId` pair. The first
version of 1.4b used the modern call unguarded and **lint caught it** --
`Call requires API level 31 (current min is 26)`. That is a crash on every phone
below Android 12, which is half the range NFR-6 commits to, and it compiles
perfectly. Both tests mirror the split in the helper that looks the manager up,
so moving the branch in either direction leaves them reading an instance that
recorded nothing.

| Test | What it pins down |
|---|---|
| `a short message goes out as one part, on the SIM that was chosen` | The destination, one part, one sent and one delivery intent, and `scAddress` null so the SIM's own SMSC is used |
| `a long message is divided by the platform, not sent whole` | 200 characters become 2 parts, and the parts rejoin to exactly the body |
| `every part gets its own sent and delivered intent, in part order` | One intent of each kind per part, asked for by part index, and handed over **in order** -- a reversed list writes part 1's report onto part 0 |
| `a body with no parts asks for no status intents at all` | Why the guard in `SendMessage` is load-bearing rather than belt-and-braces |
| `the generic failure code is the platform's own` | `SendOutcome.Failed.GENERIC_FAILURE` still equals `SmsManager.RESULT_ERROR_GENERIC_FAILURE`. `core:model` is pure JVM and cannot see `android.telephony` (docs/03 §1), so it carries a copy; this is what keeps the copy honest |
| `with no SIM chosen the message goes out on the platform default` | `Message.UNKNOWN_SUBSCRIPTION` is -1 and `createForSubscriptionId(-1)` is accepted without complaint -- it returns a manager bound to a subscription that does not exist, which then refuses to send. A single-SIM phone reports -1 for every message (docs/04 §2), so this is the common path |

**Android divides the message; the test asserts against what it returned.** A
part is 160 characters only for GSM 7-bit: one character outside that alphabet
switches the whole message to UCS-2 and the limit drops to 70, and which
characters those are depends on the carrier's translation tables.
`divideMessage` is the only thing on the device that knows, and it knows per
subscription -- which is why it is asked after the manager is chosen, and why no
test here counts characters of its own.

All 11 cases were mutation-checked and all 18 breakages were caught: both
validation guards dropped and each dropped singly, the failed outcome not
recorded, the send failure swallowed, the timestamp taken from nowhere instead of
the clock, the chosen subscription lost on the way to the provider, the sent and
delivered lists swapped, every part reporting as part 0, only the first part
sent, an SMSC invented, the generic failure code drifting from the platform's,
and six on the API split alone -- each path binding to the subscription even when
it is -1, each path ignoring the chosen SIM, and the threshold moved far enough
in either direction to use one API on every release.

Three things about Robolectric's `SmsManager` that this step had to find out
before it could test anything:

- **`createForSubscriptionId` is cached per subscription**, and hands back the
  same instance -- so the same shadow -- every time. That is what makes "which
  SIM did it use?" observable at all: the test asks for the manager for
  subscription 2 and reads the send off its shadow.
- **`divideMessage` throws `UnsupportedOperationException: Sms is not supported`
  on a manager that is not bound to a subscription**, which is exactly the
  no-SIM-chosen case. Setting the default subscription id on the shadow does not
  help. So that one case lives in its own class with
  `ShadowDividingSmsManager`, a two-line subclass of Robolectric's shadow that
  fills in `divideMessage` and nothing else. It is deliberately **not** used by
  `SmsSenderTest`: the real dividing is what that class asserts, and a fake split
  there would assert nothing.
- **The shadow does not reproduce the framework's rejection of an empty parts
  list.** A handset throws `IllegalArgumentException`; Robolectric records the
  empty send and returns. The first version of the empty-body test asserted the
  throw and failed, which is the right outcome for a test that was asserting a
  claim it could not check. It now asserts the consequence that *is* visible
  here -- zero parts, so no status intent is ever asked for.

#### Step 1.4c: the status reports, the failure notification, and Retry

Four classes, three levels. The two use cases are pure JVM against fakes; the
status receiver and the notification go through Robolectric, because what they
have to get right is a broadcast's result code, a PDU and a notification tag;
and the manifest declaration is asserted against the merged manifest.

`RecordSendStatusTest`, 6 tests:

| Test | What it pins down |
|---|---|
| `a part that reached the network is recorded, and the user is left alone` | A notification per message that went out normally would be the app narrating itself |
| `a part that did not go out is recorded with its code, and the user is told` | The code, and the row read back -- the notification opens the conversation, which needs the `thread_id` only the provider knows |
| `a saved recipient is named, not numbered` | The same naming rule the inbox and the incoming notifications use (FR-M14), so one person is not three names |
| `a failure for a message that is no longer there is recorded and not announced` | A deleted conversation is not an error: the guarded write matches nothing and there is nothing left to open or retry |
| `a delivery report is recorded without disturbing anyone` | `status` only |
| `a delivery that failed is not announced as a send failure` | The message did leave this phone. A Retry button for it would send a second copy of something the recipient's network merely never confirmed -- and the row is not even read |

`RetrySendTest`, 5 tests:

| Test | What it pins down |
|---|---|
| `a failed message goes back to the outbox and out again` | `Sending` written, the **stored** row handed to the radio, and the failure notification taken down |
| `the row is back in the outbox before the radio is asked` | Not sequencing for its own sake: a report arriving while the row still read FAILED is dropped by the guard in `recordSendOutcome`, so the bubble would stay failed after a retry that worked |
| `a message that has not failed is not sent a second time` | Retry tapped twice, or a notification left in the shade after the retry behind it succeeded |
| `a message that is no longer there is not retried` | |
| `a retry the radio refuses goes back to failed and still reports the failure` | The row is in the outbox by then and no report will ever arrive for a refused send, so the bubble would say "sending" for ever |

`SmsStatusReceiverTest`, 10 tests. **Delivered as an ordered broadcast with an
initial result code**, which is how the platform delivers a status
`PendingIntent`: the sent result is the result code, and the result code is not
in the intent. Calling `onReceive` directly leaves it 0 for every case, which
would make the success path untestable and would silently turn each test into a
test of the failure path.

| Test | What it pins down |
|---|---|
| `a part that reached the network is recorded as sent` | |
| `a part the radio refused is recorded with the code the radio gave` | The number, not just "failed": airplane mode and no service are the two the user can act on |
| `a failure with no code of its own is still recorded as a failure` | `RESULT_CANCELED` is 0, and 0 in `error_code` means nothing went wrong -- so a failed row would claim nothing had failed |
| `each part reports separately, against the one message` | Both reports land on the one row; the part index is in the URI to keep the `PendingIntent`s apart, not to be written |
| `a delivery report that says the message arrived completes the status` | The TP-Status byte out of a real status-report PDU |
| `a delivery report that says it never arrived is recorded as not delivered` | `status` to FAILED, `type` untouched, and no send-failure notification |
| `a delivery report that is still being retried is not written down yet` | TP-Status 0x20-0x3F: the service centre is still trying and will report again. Writing FAILED now puts a failed tick on a message that is very likely about to arrive |
| `a delivery report with no status report attached is taken at its word` | Some modems attach none, and the broadcast only happens because the network answered |
| `a broadcast carrying no message id is ignored` | |
| `a broadcast for an unknown kind of report is ignored` | Neither column: a report this version does not understand is no reason to guess at `type` or `status` |

`SmsStatusIntentsTest`, 6 tests on API 26 and 36 (12 runs), over the
`PendingIntent` factory:

| Test | What it pins down |
|---|---|
| `each part of a message reports through its own intent` | The data URI and a request code derived from it. `PendingIntent` decides whether two intents are one without looking at extras, so two parts differing only in an extra would share one and part 1's result would be written as part 0's |
| `two messages do not share one report intent` | |
| `the two halves of one part's answer arrive separately` | One `PendingIntent` for both would have the delivery report overwrite the sent result |
| `a report intent is explicit, so nothing else can answer for the radio` | Component and action both set |
| `the sent intent is immutable, because the answer is not in the intent` | A result code is a parameter of `send`, not part of the intent |
| `the delivered intent can take the status report the platform fills in` | **ADR-0008.** A fill-in on an immutable `PendingIntent` is ignored, so an immutable one turns every delivery report into "it arrived" -- including the ones saying it never did |

`SystemNotifierSendFailedTest`, 10 tests. Separate from `SystemNotifierTest`
because the key is different: an incoming notification is keyed on a
conversation and these are keyed on a **message**, and the two id spaces overlap.

| Test | What it pins down |
|---|---|
| `a message that did not go out becomes one notification, identified by the message` | And a second report for the same message replaces rather than stacks |
| `a send failure and a conversation that share a number are two notifications, not one` | `_id` and `thread_id` are both SQLite rowids counted from 1, so message 42 and thread 42 both exist on any phone. Android keys a notification on (tag, id), and the tag is what separates the two spaces |
| `the failure is posted on the channel the user can silence separately` | |
| `the failure says who it was going to and what did not get there` | |
| `the failure offers Retry, aimed at the message that failed` | Action, extra and an explicit component |
| `two failed messages get two separate Retry intents` | The per-message request code, for the `filterEquals` reason again |
| `tapping the failure opens the conversation it is in` | |
| `cancelling a send failure leaves the conversation's notification alone` | Tag *and* id, or cancelling a retried message takes down the notification of whichever conversation shares its number |
| `cancelling a send failure that is not showing is not an error` | |
| `nothing is posted when the user has not permitted notifications` | |

`NotificationActionReceiverTest` gained 3 tests for the Retry action, and
`DefaultSmsRoleManifestTest` one: `the send status receiver is declared, and not
exported`. That last one is the same failure mode as 1.3c's Mark read:
`SmsManager` sends the status `PendingIntent`s to a component by name, so an
undeclared receiver leaves every sent message in the outbox for ever with no
error anywhere.

**The one thing a test could not have found.** `FLAG_IMMUTABLE` discarding the
delivery report's PDU is invisible to every test in this step, because a test
constructs the broadcast with the `pdu` extra already on it -- the fill-in that
immutability blocks only happens on a real platform. It came out of reading what
`FLAG_IMMUTABLE` is documented to do while writing the intent factory, and the
test that now exists (`the delivered intent can take the status report...`)
asserts the flag rather than the behaviour, which is as close as a unit test can
get. TC-TX-02 on a handset is what confirms the behaviour.

#### Step 1.4d: the SIMs, and sending from the conversation screen

Four levels, and each one is where a different kind of mistake lives: the
provider column that says a message arrived, the platform list of SIMs, the
state that decides which SIM the next message goes out on, and the screen that
draws all of it.

`TelephonyMessageRepositoryTest` gained 4 tests over the `status` column:

| Test | What it pins down |
|---|---|
| `a delivery report on the row reaches the message` | `STATUS_COMPLETE` as `DeliveryStatus.DELIVERED` |
| `a report that says it never arrived is not delivered` | |
| `a report the service centre is still retrying is neither` | 0x20-0x3F, the same three-way split `SmsStatusReceiver` makes on the way in |
| `no status at all is not a delivery` | -1 **and** a null column. `Cursor.getInt` on a null returns 0 and 0 is `STATUS_COMPLETE`, so the careless reading puts "Delivered" under every message in the inbox |

`PlatformSimRepositoryTest`, 8 tests, against Robolectric's
`ShadowSubscriptionManager` rather than a fake of our own -- everything worth
testing here is the platform's shape:

| Test | What it pins down |
|---|---|
| `both SIMs of a dual-SIM phone are offered, named and coloured` | |
| `the list comes back in slot order, whatever order the platform held it in` | The picker names a SIM by its slot; the platform returns them in whatever order it holds them, and a swapped SIM puts the higher subscription id on the lower slot |
| `a single-SIM phone reports one SIM` | |
| `a phone with no active subscription offers nothing` | |
| `a null list from the platform is an empty list, not a crash` | `activeSubscriptionInfoList` is a Java getter documented to return null |
| `a SIM the platform did not name comes back blank, not null` | Or the picker offers a SIM called "null". The words to use instead are the slot's, and they are a string resource, so they belong to the UI |
| `no tint from the platform is no colour, not transparent black` | `iconTint` 0 is "none set" and also fully transparent: drawn, an invisible dot |
| `a refused READ_PHONE_STATE offers no SIMs rather than failing` | The permission is outside the SMS group, so the role does not grant it and the user can say no. It costs them the picker and the badge, nothing else |

`ConversationViewModelTest` grew from 6 tests to 21, over sending, the SIM and
Retry. The ones worth naming:

| Test | What it pins down |
|---|---|
| `sending hands the radio the draft, addressed to the thread` | The recipient comes from the thread's newest message, not from a field the screen keeps |
| `the draft is cleared once it has been sent` | The bubble is what shows the message from then on; text left in the box invites a second send of the same words |
| `a send that cannot happen leaves the typed words where they are` | The guard in `onSend` is not duplicated validation. `SendMessage` refuses a blank body or a missing recipient anyway, so nothing goes out either way -- but the draft is cleared on the way past, and clearing it for a send that never happened throws the words away with nowhere to get them back. **A mutation found this**: the guard removed, every other test still passed |
| `a send the platform refuses does not take the app down` | `SendMessage` rethrows for its other callers; a `viewModelScope` coroutine that throws takes the process with it |
| `the picker starts on the SIM the thread last used` | FR-M4's default, read from `sub_id` on the newest row |
| `a SIM the phone no longer has falls back to the first one` | A picker that offers a choice has to be showing one of the options |
| `a message arriving does not move the picker off the user's choice` | The choice is state, not something derived from the thread each emission -- otherwise the next message undoes it, including the one they just sent |
| `the message goes out on the SIM the user picked` | TC-TX-04's unit half, now end to end from the tap |
| `the SIM list is read once for the whole conversation` | One binder call into the phone process per open thread |
| `retrying a failed message puts it back in the outbox and sends it again` | 1.4c's `RetrySend`, reached from the bubble rather than only from the notification |

`ConversationScreenTest` grew from 13 tests to 30: the composer (typing reaches
the state, the button disabled with nothing to send, pressing it sends), the
picker (hidden on a single-SIM phone, showing the SIM it will send on, naming an
unnamed SIM by its slot counted from 1, reporting the subscription chosen, and
saying out loud that it chooses a SIM -- the button's own text is "Airtel",
which says what it shows and not what tapping it does), the badge (shown on a
dual-SIM phone, absent on a single-SIM one, where "SIM 1" under every message
tells the user nothing), the three delivery states, and Retry (offered only on a
failed bubble, naming the right message, and reachable by name -- it sits
*outside* the bubble's `clearAndSetSemantics`, which would otherwise swallow it).

Two cases there are about not saying the wrong thing:
`a received message is never labelled delivered`, because `status` means nothing
on an incoming row and other apps leave values in it; and
`a message that never arrived is not reported as never sent`, because a failed
delivery is not a failed send -- the message did leave this phone, there is
nothing to retry, and the bubble offers no Retry for it.

All 25 mutations were caught, 24 of them straight away and one after the test it
asked for was written (the row above). They covered each of the four `status`
ranges and the null column, the SIM list unsorted, an untinted SIM, an unnamed
one, the permission check removed, a single SIM offered as a choice in three
different places, the user's choice ignored, the fallback SIM dropped, the draft
left in the box, the empty-draft guard removed, the chosen subscription lost
between the picker and the radio, the SIM list re-read per emission, a received
message labelled delivered, a failed send not saying so, a failed delivery
called a failed send, Retry on every bubble, a badge on a single-SIM phone, a
slot counted from 0, and the secondary line's alpha put back where it failed the
contrast floor -- that last one caught by the screenshot baselines, which is
what makes them more than a picture.

#### Step 1.4e: writing to somebody new, and the quick reply

The step adds the two ways into sending that are not a thread the user already
has open, and they are tested at the level each one can actually be wrong:
reading another app's intent, the state behind a screen with no thread behind
it, and a service that has to finish its work and then get out of the way.

`ComposeRequestFromIntentTest`, 19 tests on Robolectric, because `Uri` and
`Intent` **are** what is under test -- stubbing them would assert our own idea
of how a `smsto:` URI splits, which is exactly the thing that gets this wrong:

| Test | What it pins down |
|---|---|
| `a sendto URI carries the recipient and the body` | TC-TX-05's input, `smsto:123?body=hi` |
| `every scheme the manifest filters on is read the same way` | `sms`, `smsto`, `mms`, `mmsto`; a scheme the manifest claims and the parser cannot read is a crash on somebody else's tap |
| `the platform's own query parsing cannot read a smsto body` | The first trap, and the reason this class exists. `smsto:` is an **opaque** URI, and `getQueryParameter` does not return null on one -- it **throws** |
| `a decoded scheme-specific part would cut this body in half` | The second trap. `schemeSpecificPart` decodes before handing the string over, so a `%26` is a `&` before the query is split on `&`: "tea & biscuits" arrived as "tea". Found by a test that failed, not by reading the code |
| `an encoded separator in a recipient does not split it` | The same rule on the other half, after a mutation showed only one of the two was pinned |
| `a parameter that merely starts with body is not the body` | `?bodyguard=no&body=hi`. Matched by prefix, another app's bookkeeping goes out as the user's message. **A mutation found this** |
| `a body is decoded, spaces and ampersands included` | |
| `a percent-encoded recipient is decoded` | |
| `the URI's own body wins over an extra`, `the sms_body extra is read`, `shared text with no recipient is a message waiting for one` | The three places a body can arrive, and which wins |
| `shared text that is not a String is still read` | `EXTRA_TEXT` is a `CharSequence`; a selection shared out of a browser is a `Spanned`, and `getStringExtra` answers null for those |
| `the first of several recipients is taken` | An SMS URI may name several. One message to several people is group MMS, after v1 (FR-M5); the composer shows which one it kept |
| `surrounding whitespace is not part of a phone number` | |
| `an intent with neither a recipient nor a message is nothing to compose`, `a launch is not a compose request`, `no intent at all is nothing to compose` | |
| `a respond-via-message intent is read like any other` | One parser for all three actions (FR-M9) |

`HeadlessSmsSendServiceTest`, 11 tests, driving a **real `Service`** through
Robolectric rather than calling `onStartCommand` as a function: the two things
most likely to be wrong are whether the work survives the start returning and
whether the service ever stops itself, and neither is visible to a plain call.
A twelfth lives in `HeadlessSmsSendServiceNoHostTest`, which needs a different
`Application` for the whole class.

| Test | What it pins down |
|---|---|
| `a quick reply from the call screen is sent` | TC-TX-06 |
| `the reply is stored, so it is in the thread whatever the radio does` | The same `SendMessage` the composer uses, so a quick reply is an ordinary message below this file |
| `the reply goes out on the platform's default SIM` | The call screen has no picker and the intent names no subscription. Choosing one would bill the user for a SIM they did not pick |
| `a reply with no text is not sent`, `a reply with no recipient is not sent` | An empty quick reply is a thing the call screen can legitimately produce |
| `the service stops itself once the reply has gone` | Android keeps the process alive for a started service |
| `the service stops itself when the words turned out to be empty` | |
| `the service stops itself when the intent carried nothing` | A different exit: this one never reaches the send, so the stop in the coroutine's `finally` cannot be what stops it. **A mutation found this** -- the earlier pair of tests both left by the other door |
| `a radio that refuses the reply does not take the process down` | This process is also the one receiving the user's messages |
| `an application that is not a host is logged and survived` | The failure docs/08 §7 records for the other two components, in the one place the user cannot see it |

`ComposeViewModelTest`, 18 tests, over the real `SendMessage` and fake
repositories -- a fake use case would record whatever it was handed without any
of the rules that make those values wrong:

| Test | What it pins down |
|---|---|
| `an address and a body from the intent are already in the boxes` | TC-TX-05's output |
| `a recipient with nothing written to them cannot be sent`, `a message with nobody to send it to cannot be sent`, `a recipient of spaces is nobody` | |
| `sending hands the radio the recipient and the text` | |
| `the words are cleared once they have been sent` | The row is what shows the message from then on |
| `a send that cannot happen leaves the typed words where they are` | The same gap a mutation found in 1.4d, tested here before it could reappear |
| `once sent, the thread the message landed in is reported`, `the thread is reported once` | The user ends up in the thread they started, not back where they were with no sign of it |
| `a refused send does not report a thread` | The row exists and is marked failed, but opening the thread while the box still holds the words would show the message twice |
| `a dual-SIM phone starts on the first SIM` | No thread means no history to default to |
| `the message goes out on the SIM the user picked`, `the SIM list is read once for the whole screen` | |

`ComposeScreenTest` (13) covers what is drawn: the pre-filled boxes, the button
enabled only with both, typing reported, back reachable by name, the picker
hidden on a single-SIM phone, and an unnamed SIM named by its slot counted from
1 -- through the **shared** `simLabel`, so the badge under a sent bubble and the
picker cannot drift apart.

`ComposeRouteTest` (2) is the seam between the two: "navigate once, and only
once" is a property of neither side alone, and a one-shot event read as state is
the classic way to open the same screen twice.

In `:app`, `MainActivityComposeIntentTest` (7) pins which intents open the
composer -- and which must not: a notification tap carries a thread id on the
same activity, and `RESPOND_VIA_MESSAGE` belongs to the service, because an
activity claiming it too would make Android ask the user to choose between two
of our own components **on the incoming-call screen**.
`DefaultSmsRoleManifestTest` gained `shared text resolves to the same activity`:
the `SEND` filter is separate from the `SENDTO` one, because a filter matches
only when its action and its data both match, and folded together the app would
never appear in the Share sheet with nothing to see in a log.

`InboxScreenTest` gained 3, for the new-message button: it reports, it is drawn
on an empty inbox too, and it is reachable by name.

**29 mutations, 27 caught.** Four of them drove real changes rather than being
explained away: the body-prefix match above, the second exit from the service,
the recipient's own encoded-delimiter rule, and -- the one that was a design
fix rather than a missing test -- the address and the body each reading the URI
for themselves, which is now one split shared by both.

The two left uncaught are recorded rather than papered over, because both mutate
a branch with no observable behaviour behind it:

- `sendMessage(...)?.threadId` cannot see a null from this screen.
  `ComposeUiState.canSend` is the exact complement of `SendMessage`'s own guard,
  so the null branch is unreachable, and the `?.` is only how a nullable return
  is handled without a `!!` (docs/03 §4).
- In `ComposeRoute`, clearing the one-shot event before or after navigating
  makes no difference: nothing between the two calls suspends. A test for it
  would assert nothing.

#### Step 1.4f: the Reply action on a conversation notification

What is new here is almost all platform contract, and the tests are shaped by
which side of the contract can be wrong.

`ReplyToConversationTest`, 7 tests (JVM, `core:domain`). The use case is four
lines and they are all ordering, so that is what the tests are about: the reply
goes out through `SendMessage` like every other way in, on the subscription the
message it answers arrived on; replying marks the conversation read and takes its
notification down; a send the radio refuses *still* takes the notification down,
because the platform leaves the reply field showing "sending" until the
notification is updated or cancelled, and the failure still reaches the caller;
and a reply with nothing in it, or with no recipient, does none of it.

`SystemNotifierTest` gained 7, for the action as the shade sees it: the field's
result key, who the reply is addressed to and on which SIM, that the action comes
first and is the only one a bank alert does not get, that two conversations do not
share one reply target, that Wear and Auto are told what the action is and that it
opens nothing -- and that the `PendingIntent` is **mutable** while Mark read's is
not. That last one is the whole step in one assertion: the typed text arrives
through a fill-in intent, a fill-in on an immutable `PendingIntent` is dropped
(ADR-0008), so an immutable one would deliver an empty reply every single time
and nothing else would look wrong.

`NotificationActionReceiverTest` gained 6: a reply typed in the shade reaching the
right number on the right SIM, read back through `RemoteInput.addResultsToIntent`
so the test hands the receiver what the platform hands it; a missing thread id
refused rather than read as thread 0; a missing address, and the action fired with
no text at all, both doing nothing; a refused send not taking the process down;
and the dropped reply leaving a line in the log that names the thread and does
*not* contain the number or the text (CLAUDE.md).

**23 mutations, all 23 caught.** One had to be rewritten before it meant
anything: moving `addAction(markReadAction(...))` into the `notify` call left the
order unchanged, so it tested nothing -- the real mutation, adding Mark read
before Reply, is caught. The honest gap in this step is not a mutation but a
category: a reply is offered on every notification classified `PERSONAL`, and
`SenderParser` -- which actually knows a number from a DLT header -- lives in
`core:classifier`, which `core:notifications` may not depend on (docs/03 §1). An
odd-shaped address classified as personal therefore gets a reply field it cannot
deliver through; the message lands in the thread as failed, with Retry on it.
Widening a module boundary for that is a worse trade than the failed row.

### 3.9 MMS (TC-MMS) — mostly manual on a real phone

| ID | Case | v1 |
|---|---|---|
| TC-MMS-01 | Image MMS received and image displayed | ✓ device |
| TC-MMS-02 | Group MMS shows all participants, replies go to all (send in v1.1) | ✓ |
| TC-MMS-03 | Mobile data off → MMS shows "Tap to download", downloads later | ✓ device |
| TC-MMS-04 | An MMS PDU is read correctly, and a malformed one is refused rather than crashing the receiver | ✓ |
| TC-MMS-05 | A blocked sender's waiting message is fetched like anyone else's: the push path asks the block nothing (step 2.20, ADR-0048) | ✓ |
| TC-MMS-06 | The manual Download / "Try again" tap fetches a blocked sender's message too -- an explicit tap is the user asking for that one message | ✓ |
| TC-MMS-07 | On a device with no MMS stack the refused download is **visible**: the waiting row says why instead of staying silent (step 2.33, ADR-0059) | ✓ |

#### Step 1.5a: reading MMS (Robolectric)

An MMS is three tables where an SMS is one (docs/04 §2), and every assertion
here is about a join or a unit the provider will not do for us. So these go
through a real `ContentResolver` and real cursors with `FakeTelephonyProvider`
standing in for the provider, exactly as 1.2a's reads do: a fake *repository*
would be asserting on our own idea of the schema.

`TelephonyMessageRepositoryMmsTest`, 17 tests. The ones worth naming:

| Test | What it pins down |
|---|---|
| `an MMS date in seconds sorts correctly against an SMS date in milliseconds` | **TC-READ-05**, which 1.2a could not run for want of an MMS row. Read raw, every MMS is dated 1970 and sorts to the top of its thread |
| `the bot message part is not an attachment, and the picture beside it is`, `every version of the bot message type is dropped, in any case`, `other application types, including other GSMA ones, stay attachments`, `a message whose only part is the bot message keeps it, so the bubble is not empty`, `a bot message beside text only drops the metadata`, `a blank text part does not count as something to show` | **ADR-0031**: the card description of an RCS business message was drawn as the word "Attachment" above its picture. See the evidence paragraph below this table |
| `the SMIL layout part is not an attachment` | Every phone-built MMS carries one. As an attachment it is a file the user cannot open; read as text it *is* the body of the message, which is why the test asserts the body too |
| `a sent MMS is addressed to whoever it went to` | The platform writes `insert-address-token` as the sender of our own messages, so "the from row" is the wrong answer half the time. `content://sms.address` is the other party in both directions and this has to read the same |
| `an SMS and an MMS that share an id are two different messages` | Both tables count `_id` from 1 (docs/04 §3). This is why `MessageKind` exists |
| `the parts of every MMS in a thread are read in one query` | A thread of photos is where an N+1 read costs most. The part table takes a `mid IN (...)`; the addr table has no table-wide uri, so those stay one per message |
| `a thread with no MMS in it does not read the MMS tables at all` | Most threads are SMS only, and two empty queries per re-read is two IPC round trips for nothing |
| `only unread MMS rows are touched` | Asserted on the selection *arguments*: `"thread_id = ?"` contains the string `"read"` -- it is in "th-read-_id" -- so a `contains` on the column name passes with the filter gone. A mutation had to point that out |

**Evidence for the bot message part (ADR-0031): 9 mutants, each one change restored in a `finally`, same tests green on unmutated code in the same run, all killed.** Z1 the exact string `v1.0` instead of the family (a `v1.1` slips through and the word returns); Z2 and Z2b the exclusion widened to every `application/*` and to every `application/vnd.gsma.*` (a PDF, a video and a GSMA *file transfer* must stay: the reverse direction); Z3 and Z6 the only-part rule removed or the exclusion dropped altogether; Z4 case-sensitive match; Z5 a blank text part counted as something to show (the bubble would be empty); Z7 the prefix without its trailing dot; Z8 the SMIL exclusion removed. **What a message whose only part is the bot JSON shows, decided and tested: it still says "Attachment".** Excluding its only part would leave neither text nor attachment, an empty bubble, which is the outcome ruled out; a card with no picture and no text therefore stays untidy and is not blank. **The export is unchanged and a test pins it** (`the RCS bot message part is still exported though a screen no longer lists it`): the backup reads the provider's parts itself (`MmsBackupDataSource`), not `Message.attachments`, so excluding the part from a screen loses nothing from a user's export, and 2.7d's count of attachments it leaves out is unaffected. **Not claimed:** that the rendered bubble on a phone shows no word (this is the data layer; the screen's own tests are untouched and no Roborazzi baseline moved, because no screenshot fixture holds a bot part: device row 2.8-g), and any other bot payload type. **A known, unused source:** the JSON almost certainly holds the card's title and description, better preview text than "Attachment" for a card with no text; it has not been opened and is not read.


`ConversationScreenTest` gained one, `an SMS and an MMS that share an id are both
drawn`: a `LazyColumn` throws on a duplicate key, so the id alone in the key is a
**crash** on opening such a thread rather than a wrong pixel. It failed with
`Key "message:1" was already used` before the kind went into the key.

`FakeTelephonyProvider` grew the three MMS tables and learned to evaluate
`column IN (?, ?)` -- consuming its arguments by position rather than one per
clause, because that is the selection the one-query part read actually sends.

**20 mutations, all 20 caught**, one of them only after the assertion above was
rewritten.

#### Step 1.5b: showing MMS (Robolectric)

The display halves of **TC-MMS-01** (an image MMS is displayed) and **TC-MMS-02**
(a group MMS shows who sent what). The receive halves wait for 1.5c, which is
what puts a real MMS on the phone.

`ConversationScreenTest` goes 31 to 42, `ObserveConversationTest` 6 to 10,
`ConversationViewModelTest` 22 to 24, `InboxScreenTest` 10 to 12, and the
conversation baselines 4 to 5. The ones worth naming:

| Test | What it pins down |
|---|---|
| `a tall photo is capped, and keeps its shape` | The only assertion in dp on this screen. A 900x1200 photo must come out 240 by 180: capped so the message under it stays on screen, and *fitted* rather than stretched, since stretching to the bubble width puts empty bands down both sides of every portrait photo |
| `an image MMS with no text is announced as a photo` | The bubble replaces its children's semantics with one description, so a picture cannot speak for itself, and an image MMS usually carries no text -- without this the bubble reads out as a name, a comma and a time |
| `a message holding a photo and a video is not announced as two photos` | The count is of everything in the message, so the word has to be true of all of it |
| `an attachment that is not an image is named instead of drawn` | Phase 1 has nothing to play a video with. A bubble that drew nothing would read as a message that failed to load |
| `an SMS and an MMS that share an id are two different bubbles` | 1.5a put the kind in the list *key*; this is the test tag, which a test reaching for one of the two would otherwise match twice over |
| `whom we sent to does not make a thread a group` | Our own rows carry the address they went *to*. Counting every address reads a one-to-one thread that has followed somebody through a change of number as a group |
| `a sender is looked up once however many messages they sent` | The title and the names on the bubbles come out of one set of lookups, one per person, not one per message |
| `a conversation whose last message has no text says there is an attachment` | In `:feature:inbox`. The provider's `snippet` is the last message's text and an image MMS has none (docs/04 §2), so the row would have a blank second line |

An image needs an image loader, and on the JVM nothing answers a
`content://mms/part/...`. Both test classes install Coil's
`FakeImageLoaderEngine`, which answers every request with a flat colour of a
known size -- without it a picture measures zero by zero and a test of how big
one is allowed to be would pass whatever the code said.

**15 mutations, 15 caught**, after one that was missed first time round: the
`distinct()` inside `namesFor` was dead, because the only caller had already
deduplicated its list. The fix was to move the deduplication so each one is
load-bearing -- `namesFor` dedupes for the lookups, `titleFor` dedupes for the
title -- rather than to add a test for a line that was doing nothing.

#### Step 1.5c-i: the MMS PDU codec (pure JVM)

**TC-MMS-04.** `core:telephony` is an Android module, but nothing in the codec
touches Android, so these are plain JUnit tests with no Robolectric: 79 of them
over 805 lines of parser, in three classes.

Every PDU in them is **built byte by byte** by `MmsPdu`, a test-only writer, and
not one is captured from a phone. Two reasons, and the second is why it is worth
the 409 lines:

- A captured PDU is somebody's real message. CLAUDE.md forbids committing one,
  and anonymising a binary PDU means rewriting the very fields the parser reads.
- A writer produces the shapes a capture never would. The carrier that omits the
  size, the subject in UTF-8, the gateway that base64s its text, the header named
  in words, the part that declares 99 bytes and carries two, the value whose
  declared length is longer than what it holds. Those are the cases that fail in
  production, and none of them is in a capture of a message that worked.

| Class | Tests | What it covers |
|---|---|---|
| `MmsNotificationParserTest` | 26 | The WAP push: where to fetch from, who sent it, the size, absolute and relative expiry, the message class in numbers and in words |
| `MmsMessageParserTest` | 42 | The downloaded message: its headers, the multipart body, text and image parts, character sets, transfer encodings |
| `WspReaderTest` | 11 | The primitives on their own -- the shapes the spec defines that an Indian carrier's MMS never actually contains |

The ones worth naming:

| Test | What it pins down |
|---|---|
| `refuses a truncated PDU at every length rather than throwing` | A loop over every prefix of a whole PDU. A broadcast receiver that throws takes the receive path down; `parse` has to answer `null` for every one of them |
| `a value declared longer than what it carries does not shift the fields after it` | The single property behind From, Expiry, encoded strings, part headers and content types: the declared length wins. It is the only shape that tells a reader which seeks to the end from one that carries on from wherever it stopped |
| `a header named in words whose value is not text does not swallow the next field` | An application header is a name then a value (WAP-230-WSP §8.4.2.6). Read the name as a value and the parse steps into the field after it |
| `refuses a part whose header length overflows` | `0x80000000` as a uintvar. `toInt()` wraps it negative, and a negative offset into the PDU is the one arithmetic bug in a byte parser that reaches outside the array |
| `reads a part past a header whose value is the wrong shape` | A malformed header costs the message that header, not the part: the data still begins where the length said |
| `reads a content type written with no length in front of it` | Constrained-media -- the number on its own -- which is how a phone encodes a part with no parameters, and so the commonest encoding of all |
| `decodes a part a gateway sent quoted-printable` | `=C3=A9` and a soft line break. Undecoded, the message shows the encoding instead of the words |
| `turns the date into milliseconds` | The MMS tables keep seconds where the SMS table keeps milliseconds (docs/04 §2), and the conversion belongs at the edge, once |
| `refuses a message whose headers stop before the body` | `Content-Type` is the frame, not a header: there is no length to check the body against, so a PDU that lacks it cannot be read as a message with no parts |

Mutation testing was run over the codec in rounds until nothing survived.
Sixty-two mutations were applied one at a time -- a single textual change to one
of the four main sources, the module's tests run against it, the source
restored.

**Re-run in step 1.5c-iii with a harness that can tell a compile error from a
hole, the count is 60 caught, 0 surviving, 2 rejected by the compiler.** Worth
re-running twice over: that step changed `MmsMessageParser.readBody`, so three
of the sixty-two no longer matched the code and had to be re-aimed before they
meant anything, and the figure this paragraph used to give -- "62 caught" -- was
measured by the harness that read a stale result file as zero failures (§7.4).
Nothing survives either way, which is what the paragraph claimed; the two the
compiler rejects are invariants the type system holds, and counting them as
caught by a test was never right.

It moved real code rather than only adding tests:

- Three guards came **out**, because no PDU could tell them from the bounds check
  beneath them: a part-headers length check, a content-type length check, and a
  ceiling on the number of parts. A guard that cannot be shown to change an
  answer is a line a reader has to reason about for nothing.
- One branch came out for the same reason -- untyped content-type parameters were
  handled specially when stepping over them byte by byte does the same thing,
  since a parameter name can never collide with a token.
- Two parsers were made to **agree**. The notification parser stepped over a
  header named in words; the message parser refused the PDU. Both behaviours are
  defensible but the difference was an accident, and the tolerant one is right:
  a carrier that adds one should not lose the message. Neither had a test for it;
  both do now.
- `WspReaderTest` exists because six mutations in the primitives survived
  everything the two parsers could throw at them. A quoted text-string, a
  five-octet length, a long-integer declaring 31 octets: all defined by the spec,
  none of them in any MMS header an Indian carrier sends, all of them still the
  reader's job to get right or refuse. Testing the reader through whole messages
  could not reach them.
- The last survivor was the message parser tolerating a header named in words:
  the notification parser had a test for it and the message parser did not, and
  the obvious test -- an application header with a text value -- passes either
  way, because two text strings get stepped over whichever end of them the
  reader starts at. It takes a header whose value is *not* text to tell the two
  apart, and then a parser that reads the name as a value swallows the
  `Content-Type` after it and loses the body.

#### Step 1.5c-ii: storing a downloaded MMS (Robolectric)

The **store** half of TC-MMS-01 and TC-MMS-02. 1.5c-i turned a PDU into an
`MmsMessage`; this turns an `IncomingMms` into provider rows and runs the
pipeline over them. What *fetches* the PDU is 1.5c-iii, and has no seam a JVM
test can reach (docs/06).

Two classes, 33 tests.

`TelephonyMessageRepositoryMmsWritesTest`, 21 tests, through a real
`ContentResolver` against `FakeTelephonyProvider` -- the same choice 1.5a's
reads made, for the same reason: three tables, three uri shapes and a column
whose unit is not the one next door are exactly what a fake repository would
assert correctly and a provider would not.

| Test | What it pins down |
|---|---|
| `the date of a downloaded message is written in seconds` | The other direction of TC-READ-05. `content://mms.date` is seconds; written in milliseconds the photo is dated about 56,000 years from now and sorts above everything forever |
| `a one-to-one message is threaded on the sender alone` | An MMS row has no `address`, so the thread is asked for rather than derived. Naming the recipient as well -- the user's own number -- would open a second thread for every conversation |
| `a photo from a number the user has texted lands in that conversation` | The same thread id the SMS table already uses for that number. Threading an MMS correctly and threading it *into the existing conversation* are not the same assertion |
| `a group message is threaded on everyone it names` | AOSP's rule: the recipients join the set only when there are two or more of them (`PduPersister.loadRecipients`). Every member of a group names the same set, so the thread is not split per sender |
| `a text part is stored as text and not as a file` | A text part's content goes in the `text` column; only an attachment needs a stream. Written as a stream the body is a file no screen reads |
| `an image part's bytes are written through its own uri` | `_data` is a path inside the provider's storage, so the bytes go through `openOutputStream` on the uri the part insert returned -- not into a column |
| `the layout part is sequenced before the slides` | `seq` is -1 for the SMIL part and 0.. for the slides. Written as 0 the layout becomes the first slide of the message |
| `the sender and every recipient are written to the address table` | `type` 137 is from and 151 is to. These rows are what a read later uses to say who sent it (docs/04 §2) |
| `a redelivered download finds the message already stored` | The carrier's `Message-ID`, one equality. The SMS window of §4.1 does not apply and would be wrong here |
| `a message the carrier did not number is stored rather than dropped` | No identifier, no check. Two photos shown once each beats two different photos merged into one |
| `the stored message comes back with what the provider assigned` | `_id` and `thread_id` are read back, not assembled -- for the reason 1.3a's insert reads back |
| `a photo written in is a photo read back out` | The only test that runs both halves of the step's own code. The write and the read agree on the schema or neither is right |
| `the layout part is not read back as words or as an attachment` | 1.5a drops the SMIL part on the way out; this asserts that what 1.5c-ii writes is the shape that drop expects |
| `a provider that refuses the message is reported, not papered over` | `IllegalStateException`, not a fabricated id the notification then acts on |

`ProcessIncomingMmsTest`, 12 tests, with fakes -- what it pins down is an order
of four calls, and no provider's columns:

| Test | What it pins down |
|---|---|
| `the classifier is given the text parts and nothing else` | Not the subject, not a photo's file name. The classifier reads a message body (docs/05), and anything else in that string is a word nobody sent |
| `the words of a multi-slide message are joined in order` | A multi-slide MMS has one text part per slide. Classified slide by slide an OTP split across two would be found in neither |
| `a photo with no caption is classified on its sender alone` | The commonest image MMS there is. An empty body must reach the classifier rather than stop the pipeline |
| `a classifier that throws costs the verdict, not the message` | §4.1's rule, now on the MMS path: stored first, so a crash downstream loses a label and not a photo |
| `a redelivered download is not notified a second time` | The second notification is what the user actually sees of a redelivery |
| `nothing is notified when the message could not be stored` | The reverse order would notify about a message that is not there to open |
| `a notified message is marked seen in the MMS table` | Recorded with its kind, because both tables count `_id` from 1 and an id alone does not say which to write to |
| `a seen flag that cannot be written costs the flag, not the message` | The last step of four, and the least important of them |

`ProcessIncomingSms` lost its tail to `ClassifyAndNotify` in the same change and
kept all 54 of its own tests, which is what says the extraction changed nothing.

**Forty-six mutations, 46 caught** -- and, unlike 1.5c-i's, that number
survived being re-measured in step 1.5c-iii with a harness that distinguishes a
compile error from a hole (§7.4): 46 caught, none surviving, none rejected by
the compiler. It was 43 first time round, and three after the
hole they all pointed at was filled. Nothing in `core:data` touched the MMS
`markSeen` at all, so dropping its `seen = 0` filter, adding `read = 1` to it,
and writing to the **SMS** table instead all passed the whole suite. The last of
those three is the exact bug the step changed `markSeen(messageId: Long)` to
`markSeen(message: Message)` to prevent, and the change had no test behind it:
the domain test asserts that the use case passes a `Message` along, and the
repository is what decides which of two tables an id means. `marking a
downloaded message seen leaves the SMS that shares its id alone` seeds both
rows numbered 42 and asserts on both of them.

#### Step 1.5c-iii: the download, from the push to the stored message (Robolectric)

The **arrival** half of TC-MMS-01, and the first step in 1.5c where the thing
being tested is Android rather than us: a system service in another process
fetches the message and writes it into a provider of ours. What a JVM test can
reach is each end of that -- what we ask for, and what we do with what comes
back -- and nothing of the middle. The middle is docs/07 §7.2 rows 1.5c-iii-a and 1.5c-iii-b,
and the tests say so where they stop.

Four classes. `MmsWapPushReceiverTest` runs every case on **API 26 and 36**, for
the reason `SmsSenderTest` does: getting hold of an `SmsManager` is an API-level
split that compiles either way.

`MmsWapPushReceiverTest`, 14 cases on two API levels, 28 tests:

| Test | What it pins down |
|---|---|
| `a waiting message is fetched from where the carrier said` | The content location out of the notification reaches `SmsManager` unchanged. Nothing in this app parses or follows that url -- the carrier wrote it and the platform uses it |
| `the PDU is written somewhere only this app can name` | A `content://` uri on this build's own authority with a 32-hex name, not a file path. The writer is in another process, where a path of ours means nothing |
| `the platform is told where to report, and about which PDU` | The result `PendingIntent`, and that its data uri names the *same* token as the destination. Two halves of one download: get this wrong and the message is fetched, paid for and never read |
| `the message is fetched on the SIM the push arrived on` | Asserted on which `SmsManager` recorded the request. The other SIM's manager must have recorded nothing -- an MMS fetched on SIM 1 for a push that arrived on SIM 2 is on the wrong bill and in the wrong conversation |
| `a push carrying the pre-standard subscription key is not lost` | The `"subscription"` extra some OEM builds still send (`SubscriptionFromIntent`) |
| `two pushes arriving together are two separate downloads` | Two destinations, because two MMS seconds apart is ordinary and one file for both loses the first |
| `a carrier pushing its own content costs the user no data` | The spec's `auto` class is machine traffic. Fetching it spends mobile data on something no screen will ever show |
| `an advertisement is still the user's message` | The other side of that: only `auto` is dropped here. Which tab an advertisement lands in is the classifier's decision (docs/05), not a receiver's |
| `a malformed push is dropped rather than fetched`, `a push with no PDU on it ...`, `a notification with nowhere to fetch from ...` | Three ways a push can be useless, none of which may throw: a receiver that throws takes the receive path down |
| `a device with no MMS stack is not asked to fetch anything` | `downloadMultimediaMessage` throws `UnsupportedOperationException` there rather than failing quietly, and this app installs on such a device by design (`uses-feature required="false"`) |
| `a device with a radio and no messaging stack is asked only where the question exists` | The API-level split, as an assertion that **changes with the API level**: on 33+ the narrow feature is the right question and the answer is no; below it the name does not exist on the device, so the only question available is whether there is a radio at all. Asking the narrow one everywhere refuses every download on Android 8 to 12 -- which `lint` caught before any test did |
| `another app's broadcast is not ours to act on` | The action is checked. An exported receiver gated by `BROADCAST_WAP_PUSH` still receives whatever the system sends it |

`MmsDownloadedReceiverTest`, 23 tests, and the one place in the step where the
whole chain runs: a real PDU built by `MmsPdu`, written into the real
`MmsPduProvider` through a real `ContentResolver`, read back by the receiver,
parsed by 1.5c-i's codec, mapped by `IncomingMmsFromPdu` and stored by the real
`ProcessIncomingMms`. Only what it is stored *in*, the contacts and the notifier
are fakes. Delivered as an **ordered broadcast with an initial result code**,
because that is how the platform answers a `PendingIntent` whose answer is a
code; calling `onReceive` directly would read whatever `resultCode` happened to
be.

| Test | What it pins down |
|---|---|
| `a downloaded message is stored and notified` | The chain, end to end, once |
| `the carrier's own identifiers survive the hand-off` | `Message-ID` and the transaction id. The first is what 1.5c-ii de-duplicates a redelivered download on, so losing it here turns a redelivery into a second copy in the thread |
| `the message carries the SIM it was fetched on` | The PDU does not say which SIM fetched it. It travels on the result intent's uri from the push onwards, and this is where that journey ends |
| `the body's content type is kept rather than re-derived` | `ct_t`, which is how a reader tells a multipart from a bare photo |
| `a photo arrives as a part with its bytes` | And that the text the classifier sees is the caption, not the file name |
| `a saved contact names the sender of a downloaded photo` | The pipeline really is the 1.5c-ii one: the contact lookup happens on this path too |
| `two downloads are two result intents and not one` | `PendingIntent` identity is `Intent.filterEquals`, which **ignores extras**. Two downloads told apart only by an extra would be one `PendingIntent`, and the second `getBroadcast` would hand back the first one's intent |
| `a failed download stores nothing`, `a download reported successful with nothing written stores nothing` | The two shapes of failure: a code, and a code with no file behind it |
| `a failed download that did write a whole message is still not stored` | The shape of failure those two miss. A carrier can write the message *and* report a failure, and the bytes are perfectly readable -- so the two guards are only distinguishable here. Storing them means overruling the platform about its own transfer |
| `a PDU of no bytes at all is not a message` | A file that exists and holds nothing, which is what a fetch that opened the destination and then failed leaves. Not the same as no file: that one answers with an `IOException` |
| `an unreadable PDU stores nothing rather than throwing` | A carrier sending something the codec refuses is an ordinary event, and this is a broadcast receiver |
| `everyone the message named comes through`, `a subject the sender set comes through`, `when the message was sent is not when it arrived` | Three fields of `IncomingMmsFromPdu`'s mapping that the happy-path tests do not read. The recipients are what make a group message one conversation (docs/04 §2); few phones set a subject, which is why dropping it would go unnoticed; and sent and received are two different times, so collapsing them dates a message that sat at the carrier overnight to the download |
| `the result intent is mutable, so the platform's own extras arrive` | `EXTRA_MMS_HTTP_STATUS` is a fill-in, and a fill-in on an immutable `PendingIntent` is dropped without a word (ADR-0008) |
| `another app's uri is not a download of ours` | The scheme is this app's and the authority is not. A receiver that read the path segments of whatever arrived would act on another component's result |
| `a message naming no sender is refused rather than threaded on nobody` | `From` is optional in the spec. With no address there is nothing to ask for a thread with, so the message would land in a conversation no screen can open. What the user should see instead is 1.5d |
| `the PDU is deleted once the message is stored`, `... even when the message could not be stored`, `a failed download leaves no half-written PDU behind`, `a PDU the codec cannot read is not left in the cache` | Four paths through one `finally`. The PDU is a whole message in the clear in the cache directory (docs/04 §1), and the fourth -- the download worked and the message did not -- is the one the first three leave out |
| `a broadcast that does not name a download is ignored` | A result with no token on it. Nothing to read and no SIM to attribute it to |

`MmsPduProviderTest`, 12 tests, against the real provider through a real
`ContentResolver` -- `Robolectric.setupContentProvider(cls, authority)`, the
two-argument overload, because a library module's provider is not in the test
manifest and the one-argument form has nowhere to read the authority from:

| Test | What it pins down |
|---|---|
| `what the platform writes is what comes back out` | The round trip the whole step rests on |
| `two downloads do not share a file` | One token, one file |
| `a uri naming a file outside the directory is refused`, `a name that is the right length and not a token is refused` | The provider is reached from another process, so the uri's last segment is untrusted input. `getLastPathSegment` returns it **decoded**, so `..%2F..%2Fx` arrives as a path -- and a traversal that happens to be 32 characters long is why the check is on the characters and not only the length |
| `a name this app did not mint is not deleted either` | `delete` validates the same way `openFile` does. A provider that opens only what it minted and deletes anything is still a provider that deletes anything |
| `appending to a PDU keeps the bytes already written` | Why the mode is handed to `ParcelFileDescriptor.parseMode` rather than a table of our own: `"wa"` means append, and a table that maps every write mode to `CREATE or TRUNCATE` discards the caller's earlier bytes and reports success. AOSP's own `FileProvider` delegates for the same reason |
| `a PDU is gone once it has been deleted`, `deleting a PDU that is not there is not an error` | The `finally` calls this on paths where there is nothing to delete |
| `there is nothing here to query`, `the authority is this build's own`, `a name is 32 hex characters and a fresh one every time` | The provider's surface is one file, and the authority carries the build's application id so debug and release can be installed together |

`MmsDownloadedReceiverNoHostTest`, 1 test, for the reason
`HeadlessSmsSendServiceNoHostTest` exists: the `Application` is chosen per test
class, and an app that does not implement `MmsReceiveHost` has to be logged and
survived rather than cast and crashed. It is the one failure the user cannot
see -- the message was fetched and their mobile data spent on it.

`DefaultSmsRoleManifestTest` gained two, for the two components this step
declares: that the download receiver is **not** exported, and that the provider
is unexported *and* grants per-uri access -- without the grant the platform
cannot write the PDU, and with `exported="true"` any app on the phone could read
one.

**Fifty-three mutations: 51 caught, none surviving, two the compiler rejects.**
That is the third run. The first reported twenty-two survivors, and the
difference is worth writing down, because only fourteen of them were what they
looked like:

- **Two were the harness lying.** A mutation the Kotlin compiler rejects leaves
  the previous run's result XML in place, which reads as zero failures, which
  reads as a survivor (§7.4). `if (false)` where a smart cast was carrying a
  non-null type does not compile, and neither does dropping `override` from an
  abstract member -- so `IncomingMms.from` being non-null and the provider
  having to implement `query` are held by the type system, not by a test, and
  the set now says so instead of pretending they are holes.
- **Four were code that is not load-bearing**, and it came out. A hand-written
  table of file modes (the platform's `parseMode` is both shorter and right
  about `"wa"`); a `Boolean` returned by `MmsDownload.request` that only ever
  chose between two log strings; a request code derived from the result uri,
  where the uri itself is already what `filterEquals` compares; and an
  emptiness check on the PDU that cannot be told apart from the codec's refusal
  one line below. Each of those is the 1.5c-i pattern again: a mutation that
  survives is either a missing test or a line that was never doing anything.
- **One was a test aimed at the wrong thing.** The delete-path traversal named
  `../../databases/messages.db`, which does not exist, so the *unguarded*
  `File.delete()` failed anyway and the test passed with the check removed. It
  now writes a real file one level up and reaches it as `../something-else`.
  A test that cannot fail is worth less than no test, because it is counted.
- **The rest were genuine gaps**, and they clustered: nothing inspected the
  result `PendingIntent` at all -- not that it was passed, not that it was
  mutable, not that it named the same token as the destination -- and three
  fields of `IncomingMmsFromPdu`'s mapping (the recipients, the subject, when
  the message was sent) were never read by any assertion. Eight tests close
  them.

One more came out of the same run without being a survivor: the feature fake
set **both** telephony features at every API level, which made the two branches
of the API 33 split indistinguishable. Setting them the way a real phone of each
version reports them is what turns `the API 33 feature is asked for on Android 8`
from a passing mutation into eight failing tests.

#### Step 1.5d-i: the row for a message that has not arrived (Robolectric)

The **store** half of TC-MMS-03. There is nothing to tap yet -- that is 1.5d-ii
-- so what is covered here is the row itself: written before the download,
marked when the fetch fails, retired when the message lands, and read back as a
message with nothing in it but the wait.

Four classes, 50 runs: 24 new tests in `core:data`, 9 new cases in the push
receiver (×2 API levels, so 18 runs), 5 in the download receiver, 3 in the
pipeline. The suite goes from 689 to 739.

`TelephonyMessageRepositoryWaitingMmsTest`, 24 tests, through a real
`ContentResolver` against `FakeTelephonyProvider` -- a class of its own and not
more of `TelephonyMessageRepositoryMmsWritesTest`, because it is a different row
with different columns and a life of its own after the insert.

| Test | What it pins down |
|---|---|
| `a waiting message is stored as a notification and not as a message` | `m_type = 130`, and no part rows. Written as 132 the row claims to be a message, and a message with no parts is an empty bubble in the thread |
| `the row keeps everything a later attempt needs` | `ct_l`, `tr_id`, `m_size`. Without the first the row is a dead end; without the second a redelivered push becomes a second waiting message |
| `the dates on the row are in seconds` | Both `date` and `exp`, which is the second place in this app where a timestamp is not milliseconds (docs/04 §2). `date` is the push's arrival, because a notification carries none of its own |
| `a carrier that named no expiry leaves the column alone` | Absent, not 0: a 0 in `exp` is an expiry at the epoch, which would make every such message look as though the carrier had already dropped it |
| `a waiting message is in the inbox, unread, and on the SIM it arrived on` | Unread from the moment the push arrives, so the thread goes bold whether or not the fetch works -- which is the only thing that makes a failed download visible before 1.5d-ii |
| `a subject the push carried is kept, with its charset` | The one part of the message itself that arrives before the download |
| `a waiting message is threaded on its sender alone` | An MMS row carries no address, so the conversation is asked for; a notification names one party |
| `a message waiting from a number the user has texted lands in that conversation` | The same assertion 1.5c-ii makes for a downloaded message, and it has to hold a second time: a thread of its own would put "something is waiting" next to the conversation it belongs to rather than in it |
| `the sender of a waiting message is written to the address table` | 137, the from row. It is what the row shows as its sender, what the contact lookup reads -- and what a downloaded message with no `From` of its own borrows |
| `a waiting message comes back with nothing in it but the wait` | The read side: no body, no attachments, and `waiting` non-null with the size and the expiry. Also that the expiry round-trips to the second, since the column is seconds |
| `an expiry the carrier never gave is not an expiry in 1970` | `Cursor.getLong` on an absent column is 0, and 0 seconds is the epoch rather than "no expiry" |
| `a redelivered push does not become a second waiting message` | Android resends `WAP_PUSH_DELIVER` the way it resends `SMS_DELIVER`; the key is `tr_id`, and the second attempt reuses the row |
| `a push that arrives after the download finds the message, not a row` | The de-duplication deliberately does not require `m_type = 130`: a push redelivered after the fetch finished finds the *message*, with nothing waiting about it, which is how the caller knows not to fetch again |
| `a failed download is recorded on the row that stood for the message` | `retr_st`, which is what turns "mobile data was off" into something a screen can offer again |
| `a failure is read by range and not by the one value we write` | A permanent failure (0xE1) is the carrier's answer, not ours. Read by equality against 0xC0 the row would look like a download still in progress, for ever -- the same trap the SMS `status` column set in 1.4d |
| `a download failure is not written onto a message that arrived` | The `m_type` half of the `WHERE`. The provider reuses the ids of deleted rows, so a late result can name an id that now belongs to a message that is here, and writing a retrieve failure on it would turn a message the user can read into one the screen offers to download again |
| `the failure written on the row is the code the spec gives it` | 0xC0 exactly, and not a value of our own that round-trips through our own reader. The column is the carrier's `X-Mms-Retrieve-Status`, and the next SMS app the user installs reads it by the spec's ranges |
| `a retrieve status that means the fetch worked is not read as a failure` | The bottom of the range, 0x80 ("Ok"), which the platform's own MmsService does write back. A boundary one value too low would offer to download a message that is on its way |
| `retiring a row does not take a message that arrived` | The same `m_type` guard as the row above, on the write that cannot be undone: the delete |
| `a downloaded message replaces the row that stood for it` | One message in the thread afterwards, not two -- the row and the message are the same message |
| `a provider that refuses the message keeps the row that stood for it` | Why the delete goes last. The other order leaves the user with neither the message nor anything to ask for it again with |
| `a redelivered download still retires the row` | The stale row goes whichever of the two writes the message got there by |
| `a downloaded message with no sender is threaded on the one the push named` | The 1.5c-iii deferral closed: `From` is optional in a retrieve-conf, and the row has the address the push arrived with |
| `a downloaded message with no sender and no row is refused` | And when there is no row, it still is: an address is what a conversation is asked for, and a message in a conversation with nobody in it is one no screen can open |

`MmsWapPushReceiverTest` grows by 9 cases, each on both ends of the supported
range, and its host is now an `Application` implementing `MmsReceiveHost` with an
unconfined scope -- so the store and the download request both finish before
`onReceive` returns, which is the real order and not a rearrangement of it. Its
`processIncomingMms` is left `lateinit` and unset on purpose: the push path must
never reach the pipeline, and a `lateinit` nobody reads is the cheapest
assertion of that there is.

| Test | What it pins down |
|---|---|
| `the waiting message is stored before the platform is asked for it` | The order the whole step rests on: a message nobody can see is a message nobody can ask for again |
| `what the carrier said about the message is kept on the row` | Subject, size, and the expiry resolved against *this row's own* arrival time -- which is what one clock reading per push buys |
| `the row remembers which SIM the push arrived on` | The downloaded PDU does not say, so the row is the only record, and a message belongs to that SIM's conversation |
| `the platform is told which row the download belongs to` | The third segment of the result uri. A failed download brings back no PDU and so no transaction id, which is exactly when the row is needed |
| `a push whose row cannot be written is fetched anyway` | The message matters more than the row: a failed write is logged and stepped over, which is 1.5c-iii's behaviour unchanged |
| `a push that names nobody is fetched without a row` | No sender, no conversation to ask for, so no row -- and the download is still worth making, because the message usually names its own sender |
| `a redelivered push is not fetched a second time` | Fetching twice spends the user's mobile data twice on one photo |
| `a push for a message whose download failed is fetched again` | The exception to the line above, and the one retry the user does not have to ask for |
| `a push for a message that has already arrived is not fetched` | The other half of the `tr_id` lookup: the row that comes back has nothing waiting about it |

`MmsDownloadedReceiverTest` grows by 5:

| Test | What it pins down |
|---|---|
| `a failed download is written on the row that stood for the message` | Nothing was written, so there is nothing to store -- and the row is all the user has left |
| `a PDU the codec cannot read fails the row too` | A fetch that "worked" and brought back nonsense is the same outcome from the user's side as one that did not work |
| `a failed download with no row to mark changes nothing` | A download asked for without a row has nothing to write a failure on, and nothing to crash over |
| `a stored message retires the row that stood for it` | The id travels from the uri into the write, or the row stays and the thread shows the message twice |
| `a message naming no sender is threaded on the one the push named` | The receiver is the only place that knows whether there is a row to fall back on, which is why the refusal moved here out of `IncomingMmsFromPdu` |

`ProcessIncomingMmsTest` grows by 3: `the row that stood for the message is
retired by the download`, `a download that stood for no row says so` (null is a
case the write path is told about rather than left to guess at), and `a message
that names no sender is classified on the one the push named` -- which is why
the classifier is given the *stored* message's address and not the PDU's.

**No test file of their own for `StoreMmsNotification` and
`RecordMmsDownloadFailure`.** Each is one call to the repository; a test for one
would assert that a function calls the function it exists to call. Both are
exercised for real -- the real use case over the fake repository -- by the two
receiver tests, which is where the decisions around them live.

**53 mutations applied one at a time to the five sources: 49 caught on the
first run, 3 missed, 1 rejected by the compiler.** All four are worth naming,
because three of them were tests that should have existed and the fourth is the
first mutation in this project that no test *can* catch.

- *A delete can take a message that arrived.* `recordDownloadFailure` had a test
  for its `_id = ? AND m_type = 130` guard and `deleteWaiting` did not -- on the
  write that cannot be undone. `retiring a row does not take a message that
  arrived` closes it.
- *Nothing is ever retired.* Rejected by the compiler the first time, which is
  not a result: a mutation that does not build has been neither caught nor
  missed. Rewritten as `fun deleteWaiting(messageId: Long): Int = 0`, it is
  caught by two tests.
- *The failure value means success.* `RETRIEVE_STATUS_ERROR` changed from 0xC0
  to 0x80 and every test still passed, because the constant is both what we
  write and what we read by range: the round trip is consistent with itself
  whatever the number is. Nothing pinned the *spec's* figure, which is the only
  thing that matters to the next app to read this provider. Two tests now do --
  one on the value written, one on 0x80 at the bottom of the range.
- *Two clock readings for one push* **survives, and is left alone.** The push
  receiver reads the clock once and passes that one instant to both the row's
  `date` and the expiry resolution; reading it twice instead changes nothing any
  test can see, because Robolectric's clock does not advance between two
  statements and a real phone's advances by less than a millisecond. The
  mutation is not an argument for taking the local variable out -- doing that
  would *add* a call -- so it is recorded here instead of being closed with an
  assertion that could only be written against the implementation.

After the three tests, 52 of the 53 are caught.

#### Step 1.5d-ii: the bubble, the tap, and asking again (Robolectric)

The **display** half of TC-MMS-03, and the half a user can see. 1.5d-i proved the
row exists and can be read back; what is covered here is what a thread says about
it, what a tap does, and what the two refuse to do.

Seven classes, 48 runs: 7 new tests in `core:domain`, 9 in `core:data`, 7 in
`core:telephony` (× 2 API levels, so 14 runs), 7 on `waitingState`, 8 on the
screen, 2 on the ViewModel, and one new screenshot baseline. The suite goes from
739 to 787.

`DownloadWaitingMmsTest`, 7 tests over `FakeMessageRepository` and a recording
`MmsFetcher`:

| Test | What it pins down |
|---|---|
| `the platform is asked with what the row says, not what the screen knew` | The whole reason the use case re-reads: the url, the SIM and the expiry come off the provider at the moment of the tap, not out of UI state |
| `the recorded failure is forgotten, so the bubble stops saying it failed` | The only feedback a tap can honestly give, because the platform reports no progress |
| `the failure is cleared before the platform is asked` | The order, through a repository delegate that records *when* each call arrived. Cleared afterwards, a bubble says "failed" while a fetch is already running, and the second tap pays for the same photo twice |
| `a row that is no longer waiting is not fetched` | Null out of `waitingMms` ends it: the message arrived, or the row is gone, between the read the screen drew from and the tap |
| `a message the carrier has stopped holding is not fetched` | Past `exp` the fetch comes back as an error that would be written on the row as a fresh failure. Not spending the user's data on that is the point |
| `a message that expires this very millisecond is still fetched` | The boundary, and the reason the comparison is strict: `exp` is the carrier's promise, and rounding our way costs the user a message |
| `a carrier that named no expiry is always worth asking` | A null expiry is "no expiry", not an expiry of 0 -- which is the same trap as the `exp` column reading 0 (1.5d-i) one layer up |

`TelephonyMessageRepositoryWaitingMmsTest` grows by 9, in the same class as
1.5d-i's and through the same real `ContentResolver`:

| Test | What it pins down |
|---|---|
| `what a second attempt needs comes off the row` | `ct_l`, `sub_id` and `exp` in one read, with the expiry converted out of seconds. A read of its own rather than four more columns on the thread query, which runs on every provider change |
| `an expiry the carrier never gave is nothing to compare against` | Null, not the epoch. Read as an epoch expiry every such message would look dropped and the button would never appear |
| `a message that arrived has nothing left to fetch` | The `m_type = 130` half of the `WHERE`. SQLite hands a deleted row's `_id` to the next insert, so a tap's id can belong to a message that is here |
| `a url left on a message that arrived is still nothing to fetch` | The row above has no `ct_l`, so on its own it would pass with the guard taken out. This one puts a content location on the arrived row -- which the platform's own fetch does -- so the guard is what the test is standing on |
| `an id the provider has never heard of is nothing to fetch` | The empty cursor, which is a different path from a row that fails the guard |
| `a row with nowhere to fetch from is not worth an attempt` | No `ct_l`, no attempt: the url is the only thing a notification exists for |
| `a cleared failure leaves the row waiting again` | The row reading back as waiting-and-not-failed, which is the only feedback a tap can give |
| `clearing a failure empties the column rather than claiming success` | The column itself, asserted null. 0x80 is the spec's "Ok" and is *also* read as not-failed, so the line above passes either way: this is the 1.5d-i trap from the other side |
| `a failure is not cleared off a message that arrived` | The same guard on the clearing write as on the two 1.5d-i put there, for the same id-reuse reason |

`PlatformMmsFetcherTest`, 7 tests on both ends of the supported range (so 14
runs), through `ShadowSmsManager` exactly as `MmsWapPushReceiverTest` does. It
covers the same assembly as the push drives it -- which is the point: the class
exists because there are now two callers, and a second copy of the assembly is
how the two tokens stop agreeing.

| Test | What it pins down |
|---|---|
| `the carrier's url is handed over untouched, on the row's own SIM` | Nothing in this app parses or rewrites a content location, and a message that arrived on SIM 2 is not fetched on SIM 1's bill |
| `the PDU is written where the result says it was` | One token, two uris. A mismatch is a message fetched, paid for, and read out of a file nothing wrote |
| `the result names the row this attempt is for` | The third segment of the data uri, where a fact about *this* download survives the platform's fill-ins (ADR-0008) |
| `two attempts at the same message do not share a destination` | A token per attempt, so tapping "Try again" while the first answer is in flight cannot land the second answer in the first's file |
| `the PDU goes somewhere only this app can name` | A `content://` uri on our own unexported authority, 32 hex characters long -- the writer is in another process |
| `a push with no row of its own is still fetched` | The second entry point: a push naming no sender has no conversation and so no row, and the retrieve-conf usually names its own sender |
| `a device with no MMS stack is not asked to fetch anything` | The platform call throws rather than failing quietly, and from a button press that would take the screen down |

`ConversationItemsTest` grows by 7 on `Message.waitingState`, which is a pure
function of the row and the clock -- so the one interesting case, a message that
expires while the thread is open, is a test and not a wait:

| Test | What it pins down |
|---|---|
| `a message whose bytes are here is not waiting for anything` | Null for an ordinary message, which is what keeps the waiting line out of every other bubble |
| `a message the carrier has announced is worth asking for` | ASK |
| `a fetch the row says failed is worth asking for again` | FAILED, off `retr_st` read by range (1.5d-i) |
| `a message past the carrier's own expiry is gone` | EXPIRED |
| `being gone outranks having failed` | Both are true of an expired message whose last fetch failed, and only one is useful: a button that cannot work is worse than no button |
| `a message expiring this very millisecond is still worth asking for` | The same strict comparison as the use case's, in the other half of the two-place check |
| `a carrier that named no expiry has not expired` | A null expiry never reaches the comparison at all |

`ConversationScreenTest` grows by 8, and they are the first tests in this project
to need `useUnmergedTree = true`: the bubble's text sits under
`clearAndSetSemantics`, so it is invisible in the merged tree a finder walks by
default. The tests that *do not* pass it are asserting on the one description
TalkBack reads, which is the other half of the same design.

| Test | What it pins down |
|---|---|
| `a message still at the carrier says so, with how big it is` | The words and the carrier's own size figure, which is what makes spending mobile data the user's choice |
| `tapping the button asks for that message and no other` | The tag carries the row id, so a thread of waiting messages cannot wire every button to the first one |
| `a fetch that failed offers to try again` | Different words for the second attempt, because "Download" on a bubble that says "Download failed" reads as though the first tap did nothing |
| `a message the carrier no longer holds offers nothing` | No button under an expired bubble |
| `an expired message that also failed says it is gone, not that it failed` | The ranking, as the screen draws it |
| `a carrier that said nothing about the size says nothing about the size` | 0 in `m_size` is the carrier not saying, and "Not downloaded · 0 B" would read as a message with nothing in it |
| `a message that arrived has no button on it` | No download control on an ordinary MMS |
| `a waiting message reads out as one line, waiting included` | The TalkBack description. A waiting message has neither a picture nor words, so without this it reads out as a name, a comma and a time |

`ConversationViewModelTest` grows by 2: `the button on a waiting bubble asks for
that message` and `a button tapped on a row that is gone changes nothing and does
not crash` -- the second because `launchReporting` is what stands between a
provider that throws and a dead screen.

**45 mutations applied one at a time to the eight sources: 41 caught on the
first run, 3 missed, 1 rejected by the compiler.** All four are worth naming.

- *Clearing a failure writes "Ok".* `putNull` changed to `put(retr_st, 0x80)`
  and every test still passed, because 0x80 is the bottom of the *success* range
  and reads back through `waiting.failed` exactly as an absent column does. It is
  the 1.5d-i trap from the other side: what the app writes and what the app reads
  agree with each other, and the thing that disagrees is the next messaging app
  the user installs, which would see a notification row claiming its retrieve
  worked. `clearing a failure empties the column rather than claiming success`
  asserts on the column.
- *The read is not guarded on `m_type`.* `a message that arrived has nothing left
  to fetch` was passing for the wrong reason: the downloaded row it inserts has
  no `ct_l`, so `readWaiting` returned null on the missing url rather than on the
  guard, and the guard could be deleted with the suite green. `a url left on a
  message that arrived is still nothing to fetch` puts a content location on the
  arrived row first -- which the platform's own fetch does -- so the guard is
  what the test now stands on.
- *A carrier that gave no size reads as "0 B".* `takeIf { it > 0 }` widened to
  `>= 0`, and nothing noticed: every waiting fixture had a size. 0 in `m_size` is
  the carrier not saying, and "Not downloaded · 0 B" reads as a message with
  nothing in it, which is a different claim. `a carrier that said nothing about
  the size says nothing about the size` closes it.
- *The waiting line is never drawn.* Rejected by the compiler the first time,
  which is **not a result**: inverting `if (waitingLabel != null)` loses the
  smart cast the branch needs. Rewritten as the standard forced-false form
  (`waitingLabel != null && false`), which keeps the cast and drops the branch,
  it is caught by five screen tests.

After the three tests, all 45 are caught.

### 3.10 Database and keys (TC-DB, TC-KEY)

| ID | Case | Level | v1 |
|---|---|---|---|
| TC-DB-01 | DAO upsert/query/delete labels | Robolectric (in-memory), **on UNENCRYPTED Room** -- see below | ✓ for upsert and the override and block queries; query-all and delete have no caller until 2.2 and are not built |
| TC-DB-02 | Migration N→N+1 for every version (`MigrationTestHelper`) | Robolectric, **on UNENCRYPTED Room** (`MigrationUnencryptedTest`); the SQLCipher half is row 2.2-c | ✓ for 1→2 (step 2.2) |
| TC-DB-03 | Reconcile removes labels for deleted provider rows | Instrumented. The logic, the mass-delete refusal and the unreadable provider are JVM tests on **UNENCRYPTED Room** (§3.11, step 2.2e); SQLCipher and the real provider are row 2.2-e | ✓ in 2.2e (the `✓` is "in v1 scope", not "needs no device") |
| TC-KEY-01 | Same passphrase after app restart | JVM half (`KeyManagerTest`, `OpenDatabaseUnencryptedTest`) + device half (row 2.1-a) | ✓ |
| TC-KEY-02 | DB file opened without passphrase fails (not plain SQLite) | Device only (row 2.1-b) | ✓ device |
| TC-KEY-03 | Missing/corrupt key file → DB recreated and rescan scheduled, no crash | JVM half for the recreate rule + device half (row 2.1-c); **"rescan scheduled" is not observable until 2.2** | ✓ |

#### Step 2.1, database half: what a green run says and does not say

**Every Room test in 2.1 runs on plain, UNENCRYPTED Room, and says so in its
class name** (`UnencryptedLabelDaoTest`, `OpenDatabaseUnencryptedTest`,
`RoomLabelRepositoryUnencryptedTest`, `RoomBlockedSenderRepositoryUnencryptedTest`).
Robolectric cannot load SQLCipher's native library:

```
System.loadLibrary("sqlcipher")
  java.lang.UnsatisfiedLinkError: no sqlcipher in java.library.path: ...
SupportOpenHelperFactory(...) opened without the load
  java.lang.UnsatisfiedLinkError: 'long net.zetetic.database.sqlcipher.SQLiteConnection.nativeOpen(...)'
```

So the tests build the database through the same `buildAppDatabase` the app
ships, with no open-helper factory. **A green TC-DB-01 means the schema, the DAOs,
the mapping and the repositories are right. It does not mean the database is
encrypted, that the passphrase reaches SQLCipher, or that the file opens in a
second process**: those are rows 2.1-b and 2.1-c of §7.2, and only a device
answers them.

Each behaviour below was recorded as covered only after its mutant was applied
and seen to fail it (docs/10 §4.6). One mutation at a time, restored in a
`finally`; a build that did not compile was rejected and not counted (S1 was
rejected once -- Room's annotation processor refused a query with an unused
parameter -- and rewritten as S1b). "Test" is a test in the named class.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| The passphrase file is written | `KeyManagerTest.the passphrase read after a restart is the one that was made` | K1 `create()` does not write the file | killed |
| The passphrase is random and 32 bytes | `KeyManagerTest.a passphrase is 32 bytes and not the same twice` | K2 all zeros; K3 length 31 | killed (K3 survived until the test stopped reading the constant it mutates, §7.4) |
| A file that is not a wrapped key, a flipped byte, a lost Keystore key and an unknown format byte are all "no key" | `KeyManagerTest` (four tests of those names) | K4 unwrap failure rethrown; K9 format check removed | killed |
| A wrapped value of the wrong length is not a key | `KeyManagerTest.a sealed value of the wrong length is not a key` | K5 length check removed | killed |
| A file that cannot be read is an error, not a lost key | `KeyManagerTest.a file that cannot be read is an error and not a missing key` | K6 `IOException` read as "no key" | killed |
| A key is wiped when closed | `KeyManagerTest.closing a key wipes it` | K7 `close()` does nothing | killed |
| The passphrase is sealed on disk | `KeyManagerTest.the passphrase is not on disk in the clear` | K8 `wrap` returns the plaintext | killed |
| A usable key opens what is there, and the data survives | `OpenDatabaseUnencryptedTest.a restart with the same key opens the same data with the same passphrase` | D5 database deleted even with a good key | killed |
| No usable key discards the old database, and the completed scan goes with it (nothing is reported to the caller: ADR-0016) | `OpenDatabaseUnencryptedTest.an unreadable key file recreates the database, and the completed scan is gone with it`, `.a missing key file with a database present recreates it too, scan state included`, `.the first launch makes a key and deletes nothing` | W3 never deletes; W4 deletes even with a good key (both rewritten in 2.2 from 2.1's D1/D5, which named the deleted `wasRecreated`) | killed |
| The old database goes **before** the new key is written | `OpenDatabaseUnencryptedTest.the old database goes before the new key is written` | W2 key made first (2.1's D4) | killed |
| The passphrase handed to the builder is wiped, new key or read key | `OpenDatabaseUnencryptedTest.the passphrase handed to the builder is wiped once it has been used, new key or read key` | D6a, D6b `use` → `let`, re-run in 2.2 on the changed function | killed |
| The caller's open-helper factory is the one used | `AppDatabaseBuilderTest.the open-helper factory the caller passes is the one that opens the database` | B1 factory ignored | killed |
| `ALL_MIGRATIONS` is registered by the builder | `MigrationUnencryptedTest.a version 1 database opens through the builder at version 2 with its rows` (step 2.2) | B2 `addMigrations` removed | **killed in 2.2** (it was an equivalent survivor at version 1, when no migration existed). **What this proves and what it does not:** a database written at version 1 and opened through the production builder arrives at version 2 with its rows, under Android's own SQLite. It proves the schema change and that the builder registers the migration. It proves **nothing about SQLCipher migrating an encrypted file**, which Robolectric cannot open (§3.10); that half is row 2.2-c |
| Every label field is stored, under its own column | `UnencryptedLabelDaoTest.a label is stored with every field`, `.a number sender is stored as a number, ...` | M1 kind, M2 sender kind, M3 otp, M4 category, M5 thread id | killed (M2 survived until a NUMBER sender was stored) |
| A second save replaces the first | `UnencryptedLabelDaoTest.saving a message again replaces its label` | S2 `@Upsert` → `@Insert` | killed |
| An SMS and an MMS with one id are two labels (the key is both columns) | `UnencryptedLabelDaoTest.an sms and an mms with the same id are two labels` | M9 primary key is `provider_id` alone | killed |
| An unknown category name is no override | `UnencryptedLabelDaoTest.a category name nothing answers to reads as no override` | M6 always null; M7 defaults to `PERSONAL` | killed |
| An override is keyed on kind **and** key | `UnencryptedLabelDaoTest.an override is keyed on kind and not on the name alone`; `RoomLabelRepositoryUnencryptedTest.an override on a number does not move a brand with those digits` | S1b `OR` for `AND`; M8 kind used as the key | killed |
| A block keeps the sender's override; unblocking keeps it too | `UnencryptedLabelDaoTest.blocking a sender keeps the override the user gave it`, `.unblocking clears the block and keeps the override, ...` | P2 insert replaces the row | killed |
| A block is stored, only for that kind and key | `UnencryptedLabelDaoTest.blocking a sender makes it blocked, ...` | P3 stores `blocked = false` | killed |
| Unblocking clears the block | `UnencryptedLabelDaoTest.unblocking clears ...` | P5 unblock sets 1; P4 `isBlocked` ignores the flag | killed |
| **A block survives the process** | `RoomBlockedSenderRepositoryUnencryptedTest.a block survives the process` -- a **second** database object and repository over the same file | P1 `block`/`isBlocked` held in an in-memory set | killed |
| The block set is observed, and a failure to read it is "nobody blocked" | `RoomBlockedSenderRepositoryUnencryptedTest.the set is re-emitted when it changes`, `.a set that cannot be read is observed as empty and reported` | P8 unblock removed; P6 catch removed | killed |
| The time of a block is the clock's | `RoomBlockedSenderRepositoryUnencryptedTest.the time of a block comes from the clock` | P7 `now()` → 0 | killed |
| The database is not opened until a label is wanted, and a failed open fails the call | `RoomLabelRepositoryUnencryptedTest.the database is not opened until ...`, `.a database that cannot be opened fails the call ...` | R2 provider called at construction | killed |
| Label work runs on the given dispatcher | `RoomLabelRepositoryUnencryptedTest.saving runs ...`, `.reading an override runs ...` | R1 `save` off the dispatcher; R1c `senderOverride` off it | killed (R1 survived while one test made both calls) |
| An unreadable block list costs the block, not the notification | `ProcessIncomingSmsTest.a block list that cannot be read costs the block, not the notification` | L14a fails closed; L14b lookup unguarded | killed |
| The **real** repository's failed lookup reaches that guard (ADR-0015) | `BlockedLookupFailureTest.the repository lets a failed lookup through and does not answer for it`, `.a message is still stored, announced and seen when the block list cannot be read` -- the real repository over a closed database under the real `ProcessIncomingSms` | Q1 `isBlocked` swallows the failure and answers `false` | killed |

**Not claimed.** `MigrationTestHelper`'s run is on unencrypted SQLite (see B2 above). `RoomBlockedSenderRepository`'s three calls and the passphrase copy that were listed here in 2.1 are claimed since 2.2: W1 (`passphrase.copyOf()` removed) is killed by `EncryptedDatabaseCopyUnencryptedTest`, and BD1, BD2 and BD3 (each call off its dispatcher) by `RoomBlockedSenderRepositoryUnencryptedTest`. What the copy test cannot show is that SQLCipher itself *keeps* the array it was handed, which is the library's behaviour and was read from its bytecode in 2.1, not tested. A `MigrationTestHelper` run, `TC-DB-03` and the label query/delete DAO methods are not built because nothing calls them yet (reconcile, 2.2e). `muted` has no writer and no test.

TC-UC-04 (a blocked sender's message is stored, notified of nothing and gets no
label) was waiting on `sender_profile`; it is covered by L4 above and L14, and
the persistence under it by 2.1 P1.

#### Step 2.1, receive-path half (JVM)

`ClassifyAndNotify` now saves the verdict as a `MessageLabel` **before**
notifying and reads the sender's override before classifying. This half is JVM
and fully tested here; the database that implements `LabelRepository` is the
other half of the step, and its rows are above.

Each behaviour was recorded as covered only after the mutant targeting it had
been applied and seen to fail it (docs/10 §4's mutant-per-test rule). A mutation
that did not compile was rejected and rewritten, not counted: L7, L9 and L10 were
rejected once (a missing import; `run {}` has no `onFailure`) and are reported
below from their compiling forms.

| Behaviour | Test (`ProcessIncomingSmsTest` unless noted) | Mutant | Verdict |
|---|---|---|---|
| The label carries the verdict, not a placeholder | `a classified message is saved as a label carrying the verdict` | L1 label saved as `UNCLASSIFIED` | killed |
| `classifiedAt` comes from the injected clock | same | L2 `classifiedAt = 0` | killed |
| `threadId` is the stored message's | same | L11 `threadId = 0` | killed |
| `classifierVersion` is `CLASSIFIER_VERSION` | same | L12 `classifierVersion = 0` | killed |
| A thrown classifier saves nothing (TC-UC-02) | `a classifier that throws saves no label` | L3 label saved on the fallback | killed |
| A blocked sender gets no label (TC-UC-04) | `a blocked sender's message gets no label` | L4 label saved in the block branch | killed |
| A label is written for a delivered message at all | `a label that cannot be written costs the label, not the notification` and every other test that expects a label | L5 save removed | killed |
| The label is saved **before** the notification | `the label is saved before the user is told` | L5b save moved after notify | killed |
| A stored override reaches the classifier (no user can write one before 2.2; the test writes it through `LabelRepository` directly) | `a stored override for the sender decides the category` | L6 `senderOverride = null` | killed |
| An override is keyed on kind **and** value | `an override on a number does not move a brand whose name is those digits` | L7 kind forced to `NUMBER` | killed |
| An unreadable override costs the override, not the message | `an override that cannot be read costs the override, not the message` | L8 lookup unguarded | killed |
| An unwritable label costs the label, not the notification | `a label that cannot be written costs the label, not the notification` | L9 save unguarded | killed |
| A redelivery gets no second label | `a redelivered message gets no second label` | L13 redelivery guard removed | killed |
| An MMS label says MMS | `ProcessIncomingMmsTest.a downloaded message is labelled as an MMS, from the sender it was stored under` | L10 kind hard-coded to `SMS` | killed |

A redelivered message getting no second label has its mutant too (L13, the
`if (!stored.isNew)` guard replaced with `if (false)`): it is killed by
`a redelivered message gets no second label`, and by the two older redelivery
tests, which is why this test is a distinct claim and not only a restatement.

### 3.11 Inbox, scan, move, OTP UI, clean (TC-SCAN, TC-MOVE, TC-OTPUI, TC-CLEAN, TC-SRCH, TC-DEL, TC-BLK)

| ID | Case | v1 |
|---|---|---|
| TC-SCAN-01 | First scan of 10,000 seeded SMS < 60 s on Pixel 6a-class emulator/device | ✓ device |
| TC-SCAN-02 | Progress UI shows and tabs fill as batches finish | ✓ |
| TC-SCAN-03 | A message above the checkpoint of a **completed** scan is labelled and the checkpoint moves past it; each table is read above **its own** checkpoint; every page, the last short one included (step 2.8d, ADR-0033) | ✓ |
| TC-SCAN-04 | `catchUp` never un-completes a scan (`completedAt` unchanged, `isNeeded` stays false) and is for a **complete and current** scan only: unfinished, older rules, or no state reads nothing | ✓ |
| TC-SCAN-05 | Nothing above the checkpoint writes nothing (one read per table, no more); a second run finds nothing | ✓ |
| TC-SCAN-06 | A sent message and a waiting MMS pass the checkpoint without a label; a label already stored is untouched, and nothing is deleted | ✓ |
| TC-SCAN-07 | Resumable: a failure to store leaves the checkpoint on the last good page and the next run continues from it; a provider that cannot be read ends it with nothing written | ✓ |
| TC-SCAN-08 | A sender the user moved is labelled as the user chose, as the scan labels | ✓ |
| TC-SCAN-09 | **Scheduling:** the catch-up is queued when no scan is needed and it is due, never beside a scan that is needed (not even asked about), once per process (`CatchUpGate`) | ✓ |
| TC-SCAN-10 | A restore is detected in both shapes: every label's message gone with the provider full of others, and ids **reused** by other messages (every id still there, only the thread differs) (step 2.8f, ADR-0034) | ✓ |
| TC-SCAN-11 | Not a restore: labels that match; an empty provider (a user who deleted everything); a provider that counts rows and returns none; a provider that cannot be read (nothing deleted); no labels; no complete scan or one from older rules | ✓ |
| TC-SCAN-12 | The majority **both sides** (exactly half wrong is not a restore, one more is); a sample whose every thread is "not filed" does nothing; "not filed" rows are excluded from the count and not counted as agreeing | ✓ |
| TC-SCAN-13 | The sample is bounded (the lowest 200 per table, one read per table) and both tables are sampled; a second run after the rebuild does not trigger again | ✓ |
| TC-SCAN-14 | The rebuild is all or nothing: a failure leaves the run failed and the labels as they were; on real Room a failure part-way rolls back the first two statements | ✓ |
| TC-SCAN-15 | A message whose classification fails after a rebuild ends with **no** label, never a stale or wrong one (the property that makes this delete-and-rescan and not mark-and-sweep) | ✓ |
| TC-SCAN-16 | The worker queues the scan again only when labels were discarded, and a failed check never stops reconcile; the log line is counts only | ✓ |
| TC-SCAN-17 | A message arriving on a **reused** `content://sms` id, below a completed scan's checkpoint, is still labelled, whether it has no label or a label older than it: the catch-up does not rest on ids only ever going up (step 2.31) | ✓ |
| TC-SCAN-18 | A resumed first scan reports progress against work it still has to do, and does not restart at 0 against the whole inbox (FR-S6's "with progress"; step 2.32) | ✓ |
| TC-SCAN-19 | A thread with nothing received in it (only sent messages) is not told it is waiting to be sorted: nothing will ever arrive in it to classify; and a thread whose newest message is the user's own reply is explained by the message it answered, not by the reply (step 2.34). A waiting MMS keeps "not sorted yet" | ✓ |
| TC-MOVE-01 | Move conversation to Promotional → disappears from Transactional tab, appears in Promotional, survives restart | ✓ (the `walk` job covers *leaves Transactions / appears in Promotions* on a list longer than a screen, step 2.14; **not** *survives restart*) |
| TC-MOVE-02 | Next message from same brand with different prefix lands in Promotional | ✓ |
| TC-WHY-01 | "Why this category?" in a conversation's overflow names its category and the one signal that decided it (the sender is a contact, its DLT header, what it says, your own move, ...) | ✓ |
| TC-WHY-02 | A group says it is always Personal; a conversation no scan has reached says it is not sorted yet; neither reads the store as if it were an answer | ✓ |
| TC-OTPUI-01 | OTP chip copy button copies code; Android 13+ clipboard marked sensitive | ✓ |
| TC-CLEAN-01 | Auto-clean off by default; when on, deletes only OTPs older than N days **that are only a code** (ADR-0021: no amount, no account), read, received, from a sender that is not a saved contact | ✓ |
| TC-CLEAN-02 | The promotions switch deletes only Promotional-labelled, read, received messages older than its own N, from unsaved senders, and **never one the user filed there themselves** | ✓ |
| TC-CLEAN-03 | Turning a switch on, or making N smaller, shows how many messages would go and changes nothing until confirmed; **the count equals what the next run deletes** (up to the 1,000-per-kind cap); changes that can only delete less are applied at once | ✓ |
| TC-CLEAN-04 | Personal and Transactional messages, unread messages, our own sent messages and messages with no date are never deleted, by either switch | ✓ |
| TC-CLEAN-05 | Confirming "Delete N messages now?" deletes now: the request is not discarded because the daily work already exists (step 2.33, ADR-0059) | ✓ |
| TC-SRCH-01 | Search finds body text and sender; tapping result scrolls to message | ✓ |
| TC-SRCH-02 | A query containing `%`, `_` or `\` finds messages containing those characters, and not everything else | ✓ |
| TC-SRCH-03 | A photo message is found by the words in it, and not by its SMIL layout part | ✓ |
| TC-SRCH-04 | A saved contact's name finds their messages whatever format the number arrived in; a short code saved as a contact is not matched on a short tail; a revoked `READ_CONTACTS` still searches body and sender | ✓ |
| TC-DEL-01 | Delete conversation with undo; undo restores | ✓ |
| TC-DEL-02 | A delete of messages that the provider refuses leaves their labels in place, whether it throws or answers 0 rows (JVM, a fake models the silent answer; a refused delete is not observed on a real runtime) | ✓ |
| TC-BLK-01 | Blocked sender: no notification, message in Blocked list | ✓ |
| TC-BLK-02 | Blocking `AX-HDFCBK-T` also blocks `VM-HDFCBK-T`: the brand is blocked, not one operator route (FR-M12) | ✓ |
| TC-BLK-03 | Blocking a 10-digit number does not block a DLT sender that happens to contain those digits | ✓ |
| TC-BLK-04 | A blocked contact cannot be scheduled to: refused, no row, no alarm; two spellings of one number are one person (R1, ADR-0047) | ✓ |
| TC-BLK-05 | A block is refused while a message is `PENDING` to that person, and nothing is blocked; a failed, missed or interrupted message does not prevent it; an unreadable store does not stop it (R2) | ✓ |
| TC-BLK-06 | A failed, missed or interrupted message to a blocked contact is **not revived to pending** by Retry, Send now or Send again; the row stays as it was (R3) | ✓ |
| TC-BLK-07 | A send to a blocked contact (composer, new message, forward, notification reply) is refused before anything is stored or handed to the radio (R4) | ✓ |
| TC-BLK-08 | Retrying a failed message to a contact blocked since is refused and the row stays failed (R6) | ✓ |
| TC-BLK-09 | A blocked sender's **group** message is announced like anyone else's; their one-to-one message is still stored and still silent (step 2.20, ADR-0048) | ✓ |
| TC-BLK-10 | A pending message that predates the rule, to a contact blocked since, is not sent when it fires and does not stay pending (R5) | ✓ |
| TC-BLK-11 | A block is **not** refused for a message in `SENDING` (R7): a stated gap, pinned on purpose | ✓ |

**Evidence for the scan looking again (step 2.8d, ADR-0033): 15 mutants, each one change restored in a `finally`, same tests green on unmutated code in the same run, all killed.** Domain (`ScanInboxCatchUpTest`, with `ScanInboxTest`
as the baseline): C1 labels not written; C2 checkpoint not persisted; C3 read from 0 and not from the checkpoint; C4 no complete-and-current check, C4b completeness only, C4c version only (an unfinished scan and a scan from older rules
each have their own test); C5 `completedAt` rewritten (the scan would be re-dated and a lower-level change would hide); C6 one table's checkpoint used for both; C7 the last, short page dropped (`page.size < batchSize`); C9 the count wrong.
Scheduling: S1 the catch-up asked even beside a needed scan; S2 queued whether or not due; S3 the gate always true; S4 the gate false the first time; S5 the two enqueues swapped. **Three of the first scheduling anchors missed after formatting and
were rejected, then re-run on the formatted text.** **Not proven:** `InboxCatchUpWorker` itself (`doWork`, the 60 s delay, the unique name nothing observes) is untested by construction, the wrapper blind spot docs/07 §3.20 names for every worker here:
it maps `runInboxScan`'s outcome, and `runInboxScan` is the same function the scan uses; **that the pass does not show the progress bar** rests on `WorkManagerScanProgress` observing only `inbox-scan`, by reading and not by a test;
**that it runs at all on a real provider is device row 2.8d-a**; and its provider cost is **not measured** (named in ADR-0033).

**Evidence for the reused-id look-back (step 2.31, `TC-SCAN-17`).** Red first, against the unchanged `ScanInbox`: `a message on a reused id below the checkpoint is labelled, as the fresh one above it is` failed with *expected [10, 11] but was [11]* -- the fresh id labelled, the reused one not, as observed on the emulator -- and `a label older than the message it sits against is replaced` failed with *expected TRANSACTIONAL but was PERSONAL*. Then the fix, then each mutant below applied one at a time and restored in a `finally`; a mutation that did not compile would have been rejected, and none did. **Three first-run survivors, each a question about a test and not a gap in the code:** M4 survived because the fixture's top message sat *at* the checkpoint, so "stays" and "set to where the read ended" gave one answer (the test now puts the top *under* the checkpoint); an early M6 survived because the clause it removed (`id > checkpoint ||`) was redundant -- ids above the checkpoint are never in the label map, so they always read as unlabelled -- and the code was restructured so each clause carries weight; M9 survived because "a page wholly above the checkpoint costs no label query" was claimed in a comment and tested nowhere (`FakeLabelRepository.classifiedAtCalls` and a test now).

| Behaviour | Test (`ScanInboxReusedIdTest` unless noted) | Mutant | Verdict |
|---|---|---|---|
| The catch-up reads under the checkpoint at all | `a message on a reused id below the checkpoint is labelled, as the fresh one above it is` | S31-M1 window ignored (reads from the checkpoint) | killed |
| A reused id with no label is labelled; one with none is not "fresh" | same, and `an id inside the window is seen and one just past it is not` | S31-M3 an absent label counted as current | killed |
| The age boundary is the message's own date | `a label at least as new as its message is left alone`; `a label one millisecond older than its message is replaced` | S31-M2 `<` made `<=` | killed |
| Only a stale label is replaced | `a label older than the message it sits against is replaced`; `ScanInboxCatchUpTest.labels already stored are untouched` | S31-M10 staleness ignored; S31-M11 every row below the checkpoint relabelled | killed |
| A message above the checkpoint is always labelled | `a message above the checkpoint is relabelled even when its label is current` | S31-M6 only stale rows kept | killed |
| The window has a bound, tested on both sides of it | `an id inside the window is seen and one just past it is not` | S31-M1 | killed |
| Both tables | `a reused id in the MMS table is caught as well` | S31-M8 the window applied to SMS only | killed |
| The checkpoint never moves down | `looking below the checkpoint never moves it back` | S31-M4 checkpoint set to where the read ended | killed |
| A launch that finds nothing writes nothing, and costs the stated reads | `ScanInboxCatchUpTest.with nothing above the checkpoint it writes nothing` | S31-M5 checkpoint saved even unchanged; S31-M7 `passed` counted the window | killed |
| A read wholly above the checkpoint asks the label store nothing | `a read wholly above the checkpoint asks the label store nothing` | S31-M9 the early return removed | killed |
| The real label store answers each message's own label age, by table, in batches | `RoomLabelRepositoryUnencryptedTest.the time a label was written is read by message and table, and a message with no label is absent`; `...for more refs than one statement takes` (**unencrypted Room**, so schema and query behaviour only, as every test in that class) | S31-R1 every age answered as 0; S31-R2 batch size past SQLite's variable limit; S31-R3 one table only | killed |
| A failing label read ends it with the checkpoint where it was | `a label read that fails ends the catch-up with the checkpoint where it was` | S31-M12 the read failure swallowed (an unreadable store would read as "every row is stale") | killed |

**Not observed, and said once:** the second case (a stale label left by a deleted predecessor) was never seen on a device; its test is a fixture. **Not proven:** the window is a bound for cost and not a measurement of any phone; the 500-id depth, the cost of the extra read and `classifiedAtOf` per launch are **not measured on a device**; and whether a Pixel's provider reuses ids is open (docs/07 row 2.8d-a). A reused id deeper than the window is not seen (docs/06 §2.31).

**Evidence for the restore rebuild (step 2.8f, ADR-0034): 26 mutants, each one change restored in a `finally`, same tests green on unmutated code in the same run; all killed, after two first-run survivors.** Detection: R1 half counted as a majority, R1b any wrong at all; R2 "not filed" rows counted as agreeing, R3 as wrong, R3b as agreeing; R4 a missing message not counted, R5 a thread mismatch not counted (the reused-ids case); R6 the probe page removed, R7 "alive" always true, R8 the zero-count skip removed; R9 and R10 the complete-scan and has-labels guards each dropped; R11 the rebuild never called, R12 the sample unbounded, R13 the wrong classifier version. Room: R15 the `@Transaction` removed (the part-way failure test then leaves the labels half-gone), R16 the cache not nulled, R17 labels not deleted, R18 the scan restarted as completed, R19 a user column (`pinned`) touched. Provider read: R20 the last chunk dropped, R21 a body selected, R21b the thread wrong. Worker: R22 the scan not queued, R23 the answer false after a rebuild, R24 a failed check answering true, R25 a failure not reported, R26 any outcome but NOT_NEEDED treated as a rebuild. **Two survivors first time, both dealt with:** **R10 (has-labels guard dropped) survived** because the only "no labels" test had a full provider, so the outcome was NOT_NEEDED either way; it now has an empty provider as well and asserts the provider is not asked. **R14 (`judged > 0 &&` dropped) was an equivalent mutant**: `wrong` is counted only among the judged, so `wrong * 2 > judged` is already false at 0, and the redundant guard was removed from the code instead of being left to look load-bearing. **Not proven:** that SQLCipher accepts the transaction (row 2.2-e's limit: this is unencrypted Room); what the platform does with ids after a delete-all (row 2.8d-a); the per-night cost of the check on a large inbox (unmeasured, bounded by id lists); and that `ReconcileWorker.doWork` itself runs the check before reconcile (the wrapper blind spot docs/07 §3.20 names: `runRestoreCheck` is tested, the call order in `doWork` is by reading). **The 2.8d-a result lands here:** if it shows the platform reuses ids, the label fingerprint `docs/04` conditions on "testing shows reuse" becomes justified work with an observation behind it and the residual risk in ADR-0034 can be closed.

**Evidence for the resumed scan's progress (step 2.32, `TC-SCAN-18`).** Red first, against the unchanged `ScanInbox`: `a resumed scan reports progress against the work it still has` failed with *expected [(2, 4), (4, 4)] but was [(2, 8), (4, 8)]* -- half done and reporting half. The fake's conversation count stays at 8 in that test on purpose, so the total cannot pass by coming from there. Each mutant below applied one at a time and restored in a `finally`; none failed to compile.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A resumed scan's total is the work this run has, not the whole inbox | `ScanInboxTest.a resumed scan reports progress against the work it still has` | S32-M1 total counted from id 0 | killed |
| Each table against **its own** checkpoint (fixture asymmetric on purpose: swapped checkpoints give 5, not 4) | `...the total is every table's rows above that table's own checkpoint` | S32-M2 checkpoints swapped | killed |
| Both tables are in the total | same, and `...a fresh scan counts the whole inbox, from zero` | S32-M3 SMS only | killed |
| Progress counts from zero | `...a resumed scan reports progress against the work it still has` | S32-M6 `processed` starts at the checkpoint | killed |
| A fresh scan counts the whole inbox from id 0 | `...a fresh scan counts the whole inbox, from zero` (also asserts the two `countAbove` questions) | S32-M1, S32-M3 | killed |
| A total that cannot be counted draws no bar and the scan still finishes | `...a total that cannot be counted draws no bar and does not stop the scan` | S32-M4 failure unguarded; S32-M5 failing total `Int.MAX_VALUE`; S32-M7 failure not reported | killed |
| The provider counts rows **above** the id and not the id itself | `TelephonyMessageRepositoryPageTest.countAbove counts the rows above the id, and not the id itself` | S32-D1 SMS `>=` | killed |
| Each table asks its own provider table | `...countAbove asks one table and not the other` | S32-D2 MMS `>=`; S32-D3 tables swapped; S32-D5 id argument ignored | killed |
| A count reads the id column only | `...countAbove reads only the id column` | S32-D4 SMS reads full rows | killed |

**Not proven:** the inbox's bar and "N of M" text are drawn from `ScanProgress` by `InboxScreenTest`, which this step did not change; that the bar now *looks* right on a resumed scan is a device observation (walkthrough B5) and was not made. `countAbove`'s time on a large table is **not measured**.

**Evidence for the "Why this category?" of a thread with nothing received (step 2.34, `TC-SCAN-19`).** Red first, against the unchanged code: `ExplainCategoryTest.a thread with nothing received is not told it is waiting to be sorted` failed (the answer was `NOT_SORTED_YET`). **The ViewModel tests below were not run against the pre-fix code** (the Android test classpath could not be resolved at the time; they were written in a form that asserts what the old code does not do); they are scored by mutants S34-V1 and S34-V2, which reproduce the pre-fix behaviour, and both fail them. They live in `ConversationWhyViewModelTest`, a class of its own because `ConversationViewModelTest` is at detekt's size limit. Each mutant was applied one at a time and restored in a `finally`; none failed to compile. **One first-run survivor, a real gap:** S34-M5 (the null check placed before the group check) survived because no test had a *group* with nothing received; `a group with nothing received is still a group` was added and kills it.

**What was seen and what was read.** The 29-31 Dec sitting observed a thread of **only sent** messages showing the waiting sentence. That the same sentence appears on **any thread whose newest message is the user's own reply** was **not seen on a phone**: it follows from reading `ConversationViewModel.onWhyThisCategory`, which asked about `messages.lastOrNull()` of any box while only a received message is ever classified, and it is demonstrated by a test that fails against the old code (`a reply sent last does not hide the label of the message it answered`). A failing test is a sound demonstration of a logic defect; it is not a sighting.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A thread with nothing received gets its own basis, not "not sorted yet" | `ExplainCategoryTest.a thread with nothing received is not told it is waiting to be sorted` | S34-M1 null latest still answers NOT_SORTED_YET; S34-M3 wrong category | killed |
| The group rule comes first, even with nothing received | `ExplainCategoryTest.a group with nothing received is still a group` | S34-M5 null checked before group | killed |
| An unlabelled received message still says "not sorted yet" | `ExplainCategoryTest.a message with no label yet is not sorted, and is shown under Personal` | S34-M4 unlabelled answers NOTHING_RECEIVED | killed |
| A sent-only thread is asked about no message | `ConversationWhyViewModelTest.a thread with only sent messages is not told it is waiting to be sorted` | S34-V1 newest of any box; S34-V2 filter inverted | killed |
| A reply sent last does not hide the label of the message it answered (the commoner case, derived from code) | `ConversationWhyViewModelTest.a reply sent last does not hide the label of the message it answered` | S34-V1; S34-V2 | killed |
| The newest received message is the one asked about, not the oldest | `ConversationViewModelTest.asking why reads the newest message's label and puts the answer in the state` | S34-V4 first instead of last | killed |
| A waiting MMS keeps "not sorted yet" (it will be classified when downloaded) | `ConversationWhyViewModelTest.a thread whose only received message is still waiting to download is still waiting to be sorted` | S34-V3 waiting excluded | killed |
| The dialog shows words of its own, none borrowed | `ConversationWhyScreenTest.a thread with nothing received is told there is nothing to sort`; `...every basis is explained in its own words` | S34-V5 string borrowed from "not sorted" | killed |

**Not covered:** a thread whose newest *received* message is a waiting MMS says "not sorted yet" even when older messages are labelled and the conversation sits in a tab (unchanged behaviour, stated in docs/06 §2.34). The string is English only (one locale exists). The screenshot baselines for the dialog use other bases and were not regenerated; `verifyRoborazziDebug` passes.

**Mutant ids belong to the step's table.** `R1`, `D1` and `M1`..`M8` each name
different mutants in different steps, so an id means what the table it sits in
says, and any reference from outside that table carries the step: "2.2c M7".
The one deliberate exception is a mutant re-scored across steps, which keeps its
id (`B2`, killed in 2.2 after surviving at version 1).

#### Step 2.2a, the scan engine (TC-UC-08, TC-UC-09, TC-DB-02; TC-SCAN-01 is open)

`ScanInbox` labels the messages that arrived before the app could, from a
checkpoint it keeps in `scan_state`; `InboxScanWorker` runs it. What each
behaviour rests on, with the mutant that was applied and seen to fail it
(docs/10 §4.6). One textual change at a time, restored in a `finally`; a build
that did not compile was rejected and not counted. The Room tests run on
**UNENCRYPTED** SQLite (§3.10); the domain tests use the real classifier.

**The device half is closed (row 2.2-b, recorded in §7.3).** On the owner's phone (Pixel 9 Pro, Android 17 / API 37), debug build `0.1.0`/`1` signing `d01cf40c`, installed 2026-12-27 23:34:17, from `main` at `7dd3572`: with the role withheld the provider refused the read with a `SecurityException` and the app logged `scanDenied failed` without retrying it; with the role granted an `InboxScanWorker` run reported `SUCCESS`. The worker's *start* line had already left the log buffer, so only its finish was seen.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| Every received message of **both** tables is labelled once, as itself (thread, sender key, version, time, OTP, message date) | `ScanInboxTest.every received message of both tables is labelled once, as itself` | S12 SMS only; S16 override not passed; S17 `messageDate = now()` | killed |
| A sent message and a waiting MMS get no label; the checkpoint passes them | `...a sent message and a waiting mms get no label...` | S6 sent labelled; S7 waiting labelled | killed |
| A page is one transaction; the checkpoint moves after it | `...a page is written in one transaction...` | S10 one write per message; S1 checkpoint never saved; S2 saved at the page's first id | killed |
| The two tables have their own checkpoints | `...the two tables have their own checkpoints`, and every test that reads both tables | S15 the two checkpoint fields swapped | killed by three assertions. **It used to be killed only by the test JVM running out of memory**, because the cursor was read back out of the checkpoint each time round and a crossed field made the scan never end -- a statement about production, not about the harness. The cursor is now a local that only grows (`after`), so no checkpoint field can send the scan round for ever; the one way left to is not advancing the cursor, which is S19 |
| A runaway scan fails a test and does not hang or exhaust the run | every `ScanInboxTest` test, through `FakeMessageRepository`, which fails after 1,000 page reads | S19 the cursor never advances | killed by eleven assertions (before the fake counted, it was killed by a JVM crash: a timeout or an out-of-memory is noise, a red test is evidence). The production guard against a provider that ignores the cursor is the `check` below; S19 breaks the guard's own reference, so only the fake's bound can see it |
| A page that does not move past the checkpoint ends the scan | `...a page that does not move past the checkpoint ends the scan instead of repeating it` | S18 guard removed | killed |
| **TC-UC-08** A scan that dies at batch 3 resumes there; nothing is labelled twice | `...a scan that dies at batch 3 resumes there and labels nothing twice` | S1, S2 as above; S13 progress counter reset | killed |
| A completed scan with today's rules does nothing; one is needed when none completed, none ran, or the rules changed | `...a completed scan with today's rules does nothing`, `...a scan is needed when none completed, none ran, or the rules changed` | S3 never marked complete; S4 version ignored; S14 `completedAt` ignored | killed |
| **TC-UC-09** A rules change rescans from the start and replaces old labels | `...a rules change rescans from the start and replaces the old labels` | S5 stale checkpoint resumed | killed |
| **TC-UC-09** A sender the user moved is labelled as the user chose | `...a sender the user moved is labelled as the user chose...` | S16 override not passed | killed |
| A sender's override and a contact lookup are asked once each | `...asked once each, not once per message` | S8 override never cached; S9 contact never cached | killed |
| A message the classifier cannot read is skipped and reported; the scan finishes | `...a message the classifier cannot read is skipped...` | S11 classify unguarded | killed |
| A label that cannot be stored ends the scan, checkpoint where it was | `...a label that cannot be stored ends the scan...` | (S1-S3 above) | killed |
| Progress is reported after every page, against the rows the scan will walk (since step 2.32; before it, the conversations' message counts) | `...progress is reported after every page...` | S13 | killed |
| `page` reads one table above the checkpoint, at most a page, in id order | `TelephonyMessageRepositoryPageTest` (5 tests) | P1 `>` → `>=` (SMS); P4 (MMS); P2 SMS cap dropped; P5 MMS cap dropped; P3 tables swapped; P6 sorted descending | killed (the MMS cap test found a **real bug**: a column index named `size` shadowed the list's, so the cap never ran) |
| The conversation's category moves only forward in time; ties go to the later write | `ConversationCacheUnencryptedTest` (an older message arriving later; ties; each thread its own) | G2 `<` for `<=`; G3 `IS NULL` dropped; G4 `>=`; G5 no cache write; G6 no meta row; G8 date not written | killed |
| A verdict does not displace the user's, in the label **or the cache** | `...a verdict does not displace the user's, in the label or in the cache` | G1 guard removed; G7 label skipped but cache still moved | killed |
| The skip is per message: it holds back neither a newer message in the thread nor the rest of the batch | `...a refused verdict leaves the thread free to follow its newer messages`, `...a refused write in a batch does not stop the writes after it` | G9 `continue` → `return` | killed |
| **TC-DB-02** A version 1 database opens through the builder at version 2 with its rows, and the new tables work | `MigrationUnencryptedTest` | B2 builder forgets the migrations; MG1, MG2 the migration omits a table | killed (B2 re-scored; scope in §3.10) |
| The scan checkpoint round-trips, and survives a restart | `RoomScanStateRepositoryUnencryptedTest` | R1 `save` does nothing | killed |
| **A recreated database on a later launch needs a scan** (ADR-0016) | `RoomScanStateRepositoryUnencryptedTest.a completed scan is not needed again, until the database is recreated on a later launch` | (S4/S14: `isNeeded`) | killed |
| A batch is stored whole, with the message date | `RoomLabelRepositoryUnencryptedTest.a batch is stored whole and moves the conversation's category` | R2 date written as 0 | killed |
| A failed scan is retried; a refused read is not; cancellation is neither | `InboxScanWorkerTest` | A1 refused read retried; A2 attempt limit off by one; A3 cancellation swallowed | killed |
| A scan is queued whenever none completed, at **every** start | `ScanSchedulingTest` | A4 always queued; A5 never queued; A6 a check that cannot be answered queues anyway | killed |
| The manifest asks for exactly the permissions it has a sentence for | `ManifestPermissionsTest` | A7 `ACCESS_NETWORK_STATE` left merged; A8 a permission added | killed |

**Not claimed in 2.2a.** That the worker publishes its progress to WorkManager
(`setProgress`) and that `enqueue` uses `KEEP`: both are one line in a class that
needs a `Context`, and the first reader of the progress is the tabs (step 2.2b),
which is where it gets a test. That the scan is fast: **the 60 s of TC-SCAN-01 is
open, row 2.2-a**, and the plan says so. That a migration works under SQLCipher
(row 2.2-c).

#### Step 2.2b, tabs, unread counts and the scan's progress (TC-SCAN-02, FR-S2)

The inbox is three tabs, each with its own unread count, and a progress bar while
the first scan runs. A conversation's tab is decided by `05` §7's three rules
(`ConversationCategory.categoryIn`); the unread count is of **conversations**
(`docs/01` FR-S2 says so, and says FR-M19's per-conversation count is another
number, arriving with 2.5). Each behaviour below was recorded as covered only
after its mutant had been applied and seen to fail it (docs/10 §4.6); one change
at a time, restored in a `finally`, and a mutation that did not compile was
rejected and rewritten (C7 and R4 once each).

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A conversation takes the cached category of its latest message | `ConversationCategoryTest.a conversation takes the cached category...` | C5 cache ignored; O2 the join drops the cache | killed |
| A conversation no label has reached is **Personal**, not hidden | `...nothing has labelled yet is Personal, not hidden` | C6 defaults to Transactions | killed |
| The sender's override beats the cache, and moves only that sender's conversations | `...the sender's override beats the cache`, `...moves that sender's conversations and no other` | C4 override ignored; O1 the join drops the overrides | killed |
| An override is keyed on kind **and** value, in both directions (TC-BLK-03) | `...an override on a number does not move a brand...`, `...an override on a brand does not move a short code...` | C7 kind forced to BRAND (it survived until the second direction was tested) | killed |
| A group is always Personal, including one whose second recipient has no address | `...a group is always Personal...`, `...a group whose second recipient has no address...` | C1 rule removed; C2 recipient count ignored | killed |
| A tab fills as the scan's batches land | `...a tab fills as the scan's batches land`, `InboxViewModelTest.a conversation moves tab as a scan reaches it` | (O1, O2) | killed |
| The screen opens on Personal and shows only the chosen tab | `InboxViewModelTest.the inbox opens on Personal...`, `...choosing a tab shows that tab's conversations` | U3 no filter; U6 tab never set | killed |
| Each tab counts **its own** unread conversations, and not the read ones | `InboxViewModelTest.each tab counts its own unread conversations...` | U1 read ones counted; U8 every count to Personal | killed |
| The counts of the tabs not on screen are still counted | `...the counts of the tabs not on screen are still counted` | (U3) | killed |
| A conversation waiting out its delete is in no tab's count | `...a conversation waiting out its delete is in no tab's count` | U2 hidden ones counted | killed |
| Choosing a tab ends a selection | `...choosing a tab ends a selection...` | U5 selection kept | killed |
| An empty tab is not an empty phone | `...an empty tab is not an empty phone`, `InboxScreenTest.an empty tab says so by name...` | U9 always "has conversations"; T7 the empty-tab state never shown | killed |
| The scan's progress reaches the state, and goes when the scan does | `...the scan's progress reaches the state...` | U7 progress dropped | killed |
| The three tabs are offered, the open one is selected, a tap asks for that tab | `InboxScreenTest` (3 tests) | T2 a tap always asks for Personal | killed |
| **The tab row scrolls** (owner's rule) | `InboxScreenTest.the tab row scrolls, which a fixed row does not` (the row has a scroll action; a fixed `TabRow` has none) and `...a tab off the edge is reached by scrolling the row, and tapping it selects it` (200 dp, font scale 2.0) | TS1 a fixed `PrimaryTabRow` | killed, by **each** of the two on its own. This is the half a baseline cannot hold: a baseline is re-recorded by whichever step next touches the screen, and a crushed row would become the new picture with nothing red |
| **A label is never shortened** | the baselines `inbox_scanning.png` and `inbox_font_scale_2.png`, **and nothing else** | -- | **Not asserted.** The semantics node carries the full string whether or not its pixels are clipped, and Robolectric's text metrics are placeholders, so no assertion can see a clipped or wrapped label. That half is the baseline's alone, and it was seen in a picture (the first baseline had "Transactio/ns"), not in a failing test |
| Every label is whole text on one line, on a narrow screen | `...every tab's label is whole and on one line, on a narrow screen` | TS2 `maxLines = 2`; TS3 `softWrap` left on | **survived, and equivalent**: in a scrollable row a tab has unbounded width, so neither can change the layout. The two are kept as defence, and the assertion is a guard against a *change of container*, which TS1 above is what catches. A width/overflow assertion (`didOverflowWidth`) was tried and **removed**: Robolectric's text metrics are placeholders (an 8-character label measured 9 px), so it failed on the correct code and "killed" the fixed row for the wrong reason |
| The count sits **beside** the label and does not cover it | `...a tab's count sits beside its label and does not cover it` | TS4 negative spacing (the count over the label, as the first version drew it) | killed |
| A tab shows its count only above zero, and announces name and count as one phrase | `...a tab with unread conversations shows its own count...`, `...announces its name and its count together` | T1 badge drawn at zero | killed |
| While the scan runs the screen shows how far; before it reports, without numbers; with no scan, no bar; no tabs while loading | `InboxScreenTest` (4 tests) | T3 bar never drawn; T6 never determinate; T5 tabs over a spinner | killed |
| The category flows read what was stored, re-emitted as scans land; a database that cannot be read is "nothing labelled" and says so | `RoomLabelRepositoryUnencryptedTest` (4 tests) | R3 failure not caught; R4 every override read as BRAND | killed |
| **A conversation row with no category (step 2.5's pins) is not a category and hides nobody** | `...a conversation row with no category is not a category...` | D1 the `WHERE category IS NOT NULL` removed (it survived until this test: no row without a category exists until 2.5 writes one. **How it was found:** by inserting, with raw SQL, the row step 2.5 will write -- a `conversation_meta` row with a pin and no category -- which nothing in this step writes, and asking what the tabs would do with it) | killed |
| An override row with no category is not an override | `...the sender overrides observed are the ones stored...` | D2 the `WHERE` removed | killed |
| A work state means what the bar draws | `WorkManagerScanProgressTest` | A9 queued shown as no scan; A10 running shown without numbers | killed |

**One equivalent mutant, recorded and not killed.** C3, dropping
`addresses.size > 1` from the group rule, changes nothing observable: addresses
are the recipients that resolved, so they are never more numerous than the
recipients, and `recipientIds.size > 1` is true whenever the other is. The
condition is kept because it costs nothing and a conversation built without
recipient ids (a test, a future source) would otherwise read as one-to-one.

**Not claimed in 2.2b.** That the worker's `setProgress` reaches
`WorkManagerScanProgress` through a real WorkManager: `scanProgressOf` is tested,
the `getWorkInfosForUniqueWorkFlow` call that feeds it is not (it needs an
initialised WorkManager), and it is one line. TC-SCAN-02's "tabs fill as batches
finish" is claimed for the state it drives (a labelled conversation moves tab) and
not for a scan running on a phone, which is row 2.2-a.

**Screenshot baselines.** Every inbox baseline now has the tab row, so
`inbox_light`, `inbox_dark`, `inbox_font_scale_2`, `inbox_empty`, `inbox_delete_undo`
and `inbox_selection` were re-recorded, and `inbox_scanning.png` is new: the three
tabs with counts, Transactions open, and the bar at 4,000 of 10,000. The tab row
is **scrollable**: the first version split the width three ways, and at a phone's
width "Transactions" broke mid-word with its badge drawn over the last letter
(seen in that baseline, not in an assertion). At 320 dp the selected tab is
scrolled into view, which is why `inbox_scanning.png` shows "Personal" cut at the
left edge.

#### Step 2.2c, Move to... with undo (TC-MOVE-01, TC-MOVE-02, FR-S5)

"Move to..." in the selection bar moves the **sender**, not the thread: one
transaction (`AppDatabase.moveSender`) writes the override, re-labels every label
of that sender as `USER_OVERRIDE`, and sets the cached category of the threads
that sender is alone in (ADR-0017 said `MoveConversation` must write the cache
itself, because the scan's guard skips a `USER_OVERRIDE` label). The undo restores
all three **from a snapshot taken in the same transaction**: the override (or its
absence), the labels exactly, and each thread's cached category *with its date*,
including a thread that had no cache row, which undo leaves without one. The move
is made at once and the bar offers undo for 10 s; a second move replaces the
offer. Mutants applied one at a time, restored in a `finally`; each test was green
on the unmutated code in the same run (docs/10 §4.6); a mutant that did not
compile was rejected.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| **Undo puts the cached category and its date back** (the state nothing else reaches) | `SenderMovesUnencryptedTest.undo puts the conversation's cached category and its date back exactly` | V1 cache restore dropped; V2 category restored, date not | killed |
| Undo of a thread that had **no cache row** leaves it without a category | `...undo of a move on a thread that had no cache row...` | V10 snapshot says Personal for a missing row; V6 `createConversation` dropped | killed |
| Undo restores the labels exactly, reason and certainty included | `...undo puts the labels back exactly...` | V3 labels not restored; V14 restore through the guarded insert | killed |
| Undo of a first move removes the override; of a second brings back the first's | `...undo of a first move removes the override`, `...undo of a second move brings back the first move's override` | V4 override not restored; V5 override cleared | killed |
| A move writes the override, so the next message from the sender is read as moved (TC-MOVE-02) | `...a move writes the override...`, `MoveConversationFlowTest` (a different prefix lands in the moved tab as `USER_OVERRIDE`) | V9 override not written | killed |
| A move re-labels that sender's labels only | `...a move re-labels every label of that sender...` | V8 re-label dropped; V12 `WHERE ... OR ...`; V16 old reason kept | killed |
| The cache moves for threads the sender is **alone** in, and not for shared ones, and the date stays | `...a move changes the cached category...`, `...a thread that another sender is also in keeps...` | V7 cache not set; V13 shared threads moved | killed |
| A move is **all or nothing** | `...a move is all or nothing` (a trigger fails the last write) | V11 no transaction | killed |
| A move does not unblock a blocked sender | `...a move does not unblock a blocked sender` | V15 `setOverride` writes `blocked = false` | killed |
| A sender with several threads selected is moved once; groups and conversations already there are not moved; undo is last-first | `MoveConversationTest` | D1 `distinct` removed; D2 `category != to` removed; D3 undo not reversed; D4 | killed |
| The offer is made, goes with its window, and is taken back by undo | `InboxViewModelTest` (move, undo, window) | M1 offer kept after undo; M2 window never ends; M6 undo never runs; M8 window 10x | killed |
| A second move gets **a whole window of its own** and its undo takes back only the second | `...a second move gets a whole window...`, `...a second move replaces the offer...` | M3 first window not cancelled | killed (**the first version of the suite let it survive**: the test of the replaced offer never waited long enough for the old window to end) |
| A selection of groups makes no offer; a move that fails (any exception) makes no offer and does not crash | `InboxViewModelTest` | M5 offer when nothing moved; M7 catches `IllegalStateException` only | killed (M7 survived until a test threw a different exception) |
| Selection ends on a move; only the selected rows are moved | `InboxViewModelTest` | M9, M10 | killed |
| The menu is offered only when something can move, with the other tabs only, and a choice asks for that tab | `InboxScreenTest` | U1, U2, U5, U6 | killed |
| The undo bar says where it went and its button asks to undo | `InboxScreenTest.after a move the screen says where it went...` | U4 button sends nothing | killed |

**Two not killed.** M4 (undo does not cancel the offer's window) is equivalent
given a move cancels the previous window: the stale window can only write `null`
over a `null`, and any later move cancels it first. It is kept as defence and not
claimed. U3 (the bar drawn even with no move) does not compile -- the null check
is what makes `moved` non-null below it -- so it was rejected, as in step 1.5c-iii.

**Not claimed in 2.2c.** That a move survives a process death under SQLCipher, and
its undo there: `SenderMovesUnencryptedTest` runs on Android's SQLite (Robolectric
cannot load SQLCipher, §3.10); that is row 2.2-d. The two screenshots
(`inbox_selection.png` re-recorded with the Move to... button, `inbox_move_undo.png`
new) were looked at; neither asserts anything the tests above do not.

#### Step 2.2d, "Why this category?" (TC-WHY-01, TC-WHY-02, FR-S1)

A read-only dialog from the conversation's overflow (FR-S9, which asked for a *per-message* answer: this is the conversation's, and `docs/01` now says so and leaves the per-message half to the owner). It reads back what the
classifier **recorded for the conversation's newest message** (the message the tab
was decided by, ADR-0017) and names the one signal: your own move, a saved
contact, the DLT header, what the message says, the model, a phone number, or
nothing at all. It classifies nothing, so it cannot disagree with the tab by
re-deciding. **A dialog and not a sheet**, as `MessageDetailsDialog` is and for its
reason (a few lines read and dismissed); `docs/06` §2.2 said "sheet" and now says
dialog. Mutants as in 2.2c (ids belong to this table; a kill needs the test green
on the unmutated code in the same run); X1 was rejected once (Room refused an
unused parameter) and rewritten.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| Each recorded reason is its own basis | `ExplainCategoryTest.each reason the classifier records is its own basis` (one message per reason: a verdict never displaces the user's, so a shared message would keep answering "your choice") | W5 override read as contact; W6, W7, W8 pairs swapped | killed |
| The category is the label's, from the **newest** message | `...the category is the label's...`, `...an older message's label is not the answer`, `ConversationViewModelTest.asking why reads the newest message's label...` | W3 always Personal; Y1 first message instead of last | killed |
| An unlabelled conversation says it is **not sorted yet**; a thread with no message **no longer does** (step 2.34: it says nothing was received) | `...a message with no label yet...`, and since 2.34 `...a thread with nothing received is not told it is waiting to be sorted` in place of `a thread with no message is not sorted either` | W4 says DEFAULT; W10 null latest crashes | killed |
| A **group** is the group rule and reads nothing | `...a group is always Personal and reads nothing`, `ConversationViewModelTest.a group thread's answer...` | W1 reads first; W2 rule dropped; Y2 group never detected | killed |
| An unreadable store is an error, not "not sorted yet": no dialog, no crash | `...an unreadable store is an error...`, `...a store that cannot be read shows no answer...` | W9 failure swallowed; Y5 not guarded | killed |
| The label is looked up by kind **and** id, and its reason survives the mapping | `RoomLabelRepositoryUnencryptedTest.the classification of a stored message is read back...` (an SMS and an MMS with the same id) | X1 id only; X2 reason lost | killed |
| **After a move the reason is the user's own** (FR-S9: not what the content rules said before it), and after an undo it is what the classifier said | `ExplainAfterMoveUnencryptedTest` (the real move, store and use case, on unencrypted Room) | 2.2d V8 re-label dropped; V16 old reason kept; V3 labels not restored on undo; V14 undo through the guarded insert | killed (these ids are 2.2c's V-mutants re-run against this test, and carry the step) |
| The answer reaches the state, and dismissing clears it | `ConversationViewModelTest` (3 tests) | Y3 dismiss does nothing; Y4 show does nothing; Z7 not passed to the state | killed |
| The item is in the overflow only with something to explain, and asks once | `ConversationWhyScreenTest` | Z1 offered with no messages; Z2 tap does nothing | killed |
| The dialog names the category as the tab does, gives each basis its own words, and Close dismisses | `ConversationWhyScreenTest` | Z3 Close does nothing; Z4 two categories share a name; Z5 two bases share words; Z6 dialog always drawn | killed |

**Not claimed in 2.2d.** That `ConversationRoute` and `SmsOrganizerNavHost` hand
the dialog's events to the ViewModel: no test builds either (the same gap 1.6d
recorded for Block), and each is one line. The wording itself is the strings'
and the baselines' (`why_category_light.png`, `why_category_font_scale_2.png`,
both looked at); no test asserts a sentence is *good*. That the read works under
SQLCipher is row 2.2-d, extended.

#### Step 2.22, an import is an arrival (TC-ARCH-05; ADR-0050)

**Tests:** `ImportArrivalTest` (9: received un-archives and writes nothing else; sent does not; a duplicate
does not; blocked does not and an unblocked sender still does; once per thread; a blocked message does not spend
the thread's arrival; pictures, both boxes; a store that cannot be written; an unreadable block list fails open).
`ArrivalUnarchivesTest` and its neighbours are **unchanged** and cover the two other sites on the same functions.
**Mutants (12, `core:domain` tests, each applied to the real file and restored; all killed):** the import
hook removed for text (J1) and for pictures (J2); a sent message counted (J3, J12); no once-per-thread (J4); a
blocked message spending the thread (J5); the shared block check dropped (J6, killed by an import test **and**
an MMS-notification test); the shared write not failing open (J7) or not reporting (J8); the MMS site (J9) and
the received-message site (J10) detached from the shared rule; the shared check no longer failing open (J11).
J5 is killed only by the picture-message test with a blocked sender first, J4 only by the three-in-a-thread test.

#### Step 2.2e, reconcile and the app's own deletes (TC-DB-03; ADR-0019)

Reconcile deletes rows from the encrypted database on the strength of what the
provider says, so what matters is what it refuses to believe. Mutants as before
(ids belong to this table; a kill needs the test green on unmutated code in the
same run; a mutant that did not compile is rejected). **What a wrong mutant costs**
is the design's own question, and `docs/adr/0019` answers it: a label is derived
data; `sender_profile` is not, and nothing here can reach it.

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A label whose message is gone is deleted; one whose message is there is kept | `ReconcileLabelsTest.a label whose message is gone...` | E1 predicate inverted | killed |
| A label is looked for in **its own table** | `...a label is looked for in its own table` | E2 kind ignored | killed |
| Labels are read and asked about a page (500) at a time | `...labels are read a page at a time...` | E9 page of 1,000 | killed |
| **A provider that fails ends the run before anything is deleted**, even on a later page | `...a provider that fails...`, `...dies on the second page...` | E8 failure swallowed as "none exist" | killed |
| **A provider that says nothing exists deletes nothing** above the floor | `...says nothing exists...` | E7 refusal removed | killed |
| The refusal's two sides: over half *and* over 100 refuses; exactly half does not; at the floor a table that lost most of itself is cleaned; above it a minority is | `just over half...`, `exactly half...`, `at the floor...`, `a table above the floor that lost a minority...` | E3 `>=`; E4 reversed; E5 floor inclusive; E6 floor +1 | killed |
| **Every label an orphan is refused, whatever the count**; all-but-one is deleted; an empty table is a clean run | `...when every label is an orphan...`, `...when one label's message exists...`, `...a single label whose message is gone is kept...`, `...an empty table...` | E43 rule removed; E44 all-but-one refused too; E45 empty table refused; E46 refuses every delete | killed |
| A message arriving mid-run keeps its label: **the label page is read before the provider is asked** | `...a message that arrives while the run is in progress...` | E47 labels re-read after the provider answered | killed |
| Every affected thread's cache follows its new newest message and its date; a thread with nothing left is emptied, not deleted; an untouched thread is not touched; an unanswerable thread is left alone and reported | `ReconcileLabelsTest` (4), `DeleteForgetsLabelsTest.deleting the newest message sets the cache...`, `...a newest message with no label empties the cache` | E10 not refreshed; E14 stale date for an unlabelled newest; E15 date 0; E16 failure not reported; E13 only the first batch | killed (E13 and the two unlabelled-newest mutants **survived the first suite**: tests added for more orphans than a batch, and E14 was first rejected as not compiling and rewritten) |
| The result says what it did | `...a label whose message is gone...` | E11, E12 | killed |
| **The app's own deletes drop their labels once the provider has answered**, and not before; a failing label store never fails the delete | `DeleteForgetsLabelsTest` | E17-E24 | killed |
| The SQL: page boundary and order, kind and id, a thread's labels together, the cache of one thread only, batches under SQLite's variable limit | `RoomLabelMaintenanceUnencryptedTest` | E25-E30 | killed, except **E26** (see below) |
| **Reconcile cannot reach `sender_profile` or a conversation's user columns**, in the worst run (every label an orphan) | `...deleting every label leaves sender_profile and the conversation user columns as they were` | E31 reconcile path also clears overrides; E32 cache write deletes the conversation row | killed |
| The provider reads: which ids exist (table asked), the newest of a thread with its date in ms, and **a null cursor is an error and not "no rows"** | `TelephonyMessageRepositoryReconcileReadsTest` | E33-E37 | killed (E33 and E36 were first rejected / badly anchored and rewritten) |
| What an attempt means, and when it is queued: refusal is a logged failure, a denied read is not retried, nothing is queued while the scan is needed or the check fails | `ReconcileWorkerTest` | E38-E42 | killed |

The floor (100 orphans) left a hole the coordinator named: a lying provider on a
table of 100 labels or fewer would take every label. **A second refusal closes it: if
every label asked about is an orphan, nothing is deleted, whatever the count.** It
heals itself (a provider that is really empty leaves invisible stale labels, and the
moment one message exists they go); E43-E46 pin both boundaries.

**One survivor, recorded and not claimed.** E26 (the page query without its
`ORDER BY provider_id ASC`) changes nothing observable: the query filters on
`kind` and `provider_id`, which are the table's primary key, so SQLite reads it in
that order whatever the clause says. The clause stays as the contract the cursor
(`after = page.last()`) relies on. **E30** (one batch of 50,000) and **E13** survived
until a delete larger than SQLite's variable limit and a run with more orphans than
a batch were tested.

**Not claimed in 2.2e.** (1) *(Withdrawn.)* The first version of this list said no
single mutant could reverse the order of "read our labels, then ask the provider"; that was read, not tried. E47 (re-reading the labels after the provider has
answered) is one textual change, compiles, and is killed.
(2) **SQLCipher and the real provider**: row 2.2-e. (3) **A foreign backup
restore is not recovered** (ADR-0019 §5; `docs/04`). (4) The nightly schedule
itself, and `ReconcileWorker`'s `Context` wiring (`doWork`, `enqueue*`): no test
builds a WorkManager, the same gap `InboxScanWorker` has. (5) The refusal means a
real mass delete made in another app leaves its orphan labels in place, harmless
and a few bytes each.

#### Step 2.3a, the OTP actions: Copy OTP and the chip (TC-RX-07, TC-OTPUI-01; FR-S4)

An incoming message whose label holds a one-time code offers **Copy OTP** on its
notification, and shows a **chip with the code and a copy button** under its bubble
in the conversation. Both copy exactly the code, marked sensitive where the platform
has the flag, through the one function that sets it (`core:designsystem`, step 1.7a).
The chip's data is `ObserveConversation`'s join of the label's `otp`
(`docs/02`), so the notification and the chip cannot disagree about what a code is.
The code travels in the notification action's intent (the notification already shows
the message it is in) and is never logged. Mutants as before (ids belong to this
table; a kill needs the test green on unmutated code in the same run; a mutant that
did not compile was rejected and rewritten).

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A message with a code offers Copy OTP, carrying that code, aimed at this conversation, explicit; a message without one does not | `SystemNotifierTest` (Copy OTP, 5 tests) | A1 offered with no code; A5 code not in the intent; A6 no thread | killed |
| Two conversations copy their own codes; a second code replaces the first under the button | `...two conversations copy their own codes`, `...a second code in the same conversation replaces...` | A2 one PendingIntent for all; A3b flag lost | killed |
| Copy OTP sits after Reply and before Mark read | `...still offers Copy OTP, after Reply and before Mark read` | A4 after Mark read | killed |
| The receiver hands the host exactly the code, marks nothing read, copies nothing for a blank code or with no thread | `NotificationActionReceiverTest` (3 tests) | B1 blank copied; B2 no thread needed; B3 also marks read; B4 host never asked | killed |
| The detail carries the thread's codes, re-emitted as labels arrive; another thread's are not in it | `ObserveConversationTest` (3 tests) | C1 dropped; C2 wrong thread; C3 never arrive | killed |
| The codes are the labels that hold one, by message **and table**; a move does not take the code off; a store that cannot be read draws no chips and says so | `RoomLabelRepositoryUnencryptedTest` | D1 every thread; D2 labels without a code; D3 table ignored; D4 failure not failed-open | killed |
| The codes reach the screen's state (a pass-through a mutant has dropped before) | `ConversationViewModelTest.the codes of a thread's messages reach the state` | V1 not passed | killed |
| The chip shows the code, copies **exactly** the code marked sensitive, belongs to its own table's message, and two chips copy their own | `ConversationOtpChipTest` | U1 chip for every message; U2 not sensitive; U3 copies the whole body; U4 button does nothing; U5 tag ignores the table; U6 code hidden; U7 looked up by id only | killed |

**Not claimed in 2.3a.** (1) The notification shade delivering the `PendingIntent`
and the clipboard UI hiding the code: row 2.3-a. (2) `SmsOrganizerApp.copyOtp` (the
toast below Android 13) and `ConversationRoute`'s wiring have no test, the gap
earlier steps recorded for their one-line wiring. (3) **Masking the chip, and the
call warning above it, are 2.3b**: this chip is shown plainly. (4) The chip's look is
the baseline's (`conversation_otp_chip.png`, looked at), not an assertion.

#### Step 2.3b, the call warning (TC-CALL-01..06; FR-S10, FR-S11)

While the phone is in a call, every screen that can show a one-time code (the
inbox, a conversation, search, the Blocked folder, the composer) shows a warning
above it: no genuine bank, delivery service or company asks for a code on a call.
"In a call" is `AudioManager.getMode()` (`MODE_IN_CALL`, `MODE_IN_COMMUNICATION`):
no permission and app-based calls included. Optional and off by default (FR-S11,
Settings): codes are masked until tapped, and the Copy OTP notification action is
not offered (ADR-0020). **No polling (NFR-5)**: from API 31 the platform pushes
changes; below it the mode is re-read on resume and on the user's own touch of the
screen (`docs/06` §2.3 marker). Mutants as before (ids belong to this table; a kill
needs the test green on unmutated code in the same run).

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| A quiet phone is no call; a cellular call and an app-based call are; ringing is not (TC-CALL-02, 04) | `AudioModeCallStateRepositoryTest` | K1 app-based not a call; K2 cellular not a call; K3 anything but normal; K7 no audio service reads as a call | killed |
| **The end of a call is pushed from API 31 and noticed on refresh below it; nothing is re-read by itself, however long it waits (TC-CALL-03, NFR-5)** | `...below API 31 nothing is re-read until asked` (a minute of virtual time), `...from API 31 a call that ends is pushed...`, `...a call that ends is noticed on refresh` | K4 push not listened to; K5 refresh does nothing; **K6 a one-second poll** | killed |
| A refresh that changes nothing says nothing | `...a refresh that changes nothing says nothing` | K8 | killed |
| An audio service that fails is "no call" | `...an audio service that throws is not a call` | K9 | killed (**survived the first suite**; a seam for the failure was added) |
| **The warning needs no permission (TC-CALL-06)**: through the app's own call state, with `READ_PHONE_STATE` actually denied | `CallStatePermissionTest` | P8 call state gated on that permission | killed |
| The banner shows during a call and never on a quiet phone; its words are advice and accuse nobody | `CallWarningBannerTest` | B1 shown with no call; B2 accusing words; B3 no mention of banks | killed |
| **Each screen shows it** (TC-CALL-01) | `InboxCallWarningTest`, `ConversationCallWarningTest`, `SearchCallWarningTest`, `BlockedCallWarningTest`, `ComposeCallWarningTest` (each both ways) | BA1-BA5 the banner dropped from that screen | killed |
| The activity re-reads the mode on resume and on a touch (below API 31); the provider hands the call and the masking to every screen | `CallStateRefreshTest` | P3 touch does not re-read; P4 resume does not; P5 provider says no call; P6 never masking; P7 masking for a call alone | killed |
| Masking is a call **and** the setting, each alone is no; it follows both as they change | `OtpMaskingTest` | L1 call alone; L2 setting alone; L3 either | killed |
| What is hidden: the code, every occurrence, a fixed-length mask, not an amount | `OtpMaskingTest` | L4 first only; L5 leaks the length; L6 nothing hidden | killed |
| **The bubble, the chip and what the bubble hands on are masked until a tap; the first tap shows and copies nothing; a reveal ends with the call; the bubble's Copy and Forward act on the masked words** (TC-CALL-05) | `ConversationOtpMaskingTest` (9 tests) | MK1 never hidden; MK2 bubble not masked; MK3 menu acts on the unmasked message; MK4 reveal outlives masking; MK6 masked tap copies; MK7 chip description names the code; MK8 chip shows the code; **MK13 hidden by the label only** | killed (MK7 and MK13 **survived the first suite**: a chip description that spoke the code, and a message the scan had not yet labelled) |
| Inbox, search and Blocked previews are masked, and plain with masking off | `InboxOtpMaskingTest`, `SearchOtpMaskingTest`, `BlockedOtpMaskingTest` | MK9-MK11 not masked; MK12 masked always | killed |
| The Copy OTP action is not offered while masked, and is when it is not (the same message, only the flag differs); the pipeline asks at the moment the message arrives; a tap on an older notification copies nothing during a call | `SystemNotifierTest`, `ProcessIncomingSmsTest`, `CopyOtpDuringCallTest` (each condition alone and together) | L7 always told yes; L8 flag ignored; P1 tap guard dropped; P2 inverted | killed |
| The setting: off by default, stored, survives a restart, independent of the theme; the switch shows and asks for the opposite | `DataStoreSettingsRepositoryTest`, `SettingsMaskOtpTest` | S1 asks for the same state; S2 state ignores it; S3 not stored | killed |
| **The Settings screen scrolls**, so the switch below the theme choices is reachable at double font size (NFR-7) | `SettingsMaskOtpTest.at double font size the switch is still reachable` | S4 the scroll removed | killed. **Found by looking at the re-recorded `settings_font_scale_2.png`, not by an assertion:** the Privacy section was simply not on the screen and nothing could scroll to it; the assertion was written after |

**One equivalent mutant, recorded and not claimed.** MK5 (hide every message while
masking, labelled or not) changes nothing observable: hiding a body with no code
leaves it as it was. It stays as the guard that a message holding a code is hidden
even before the scan has labelled it.

**Not claimed in 2.3b.** (1) **A notification's own text**: the system draws the
message in the shade and on the lock screen, and an app cannot hide part of it
(ADR-0020; FR-S11 and the Settings row say so). (2) **A VoIP call that does not set
`MODE_IN_COMMUNICATION`** is invisible to this app; no permission-free signal exists
(row 2.3-b). (3) The call state **below API 31 lingers until the next touch or
resume** (the safe direction: it over-warns). (4) The drafted text in the composer
is not masked, only warned above. (5) `ConversationRoute`'s and the nav graph's
wiring of the settings switch are the one-line gap earlier steps recorded. (6) The
banner's look is not baselined.

#### Step 2.3c, auto-clean (TC-CLEAN-01..04; FR-S8, ADR-0021)

Two independent switches in Settings, each with its own N, both off by default,
deleting old one-time codes and old promotions from the provider with **no undo**
(ADR-0009). So every predicate is tested **in both directions** (the message that
should go goes; the same message with one thing changed stays), and the guard that is
not a predicate -- the count the user confirms -- is tested as hard as any of them.
Mutants as before (ids belong to this table; a kill needs the test green on unmutated
code in the same run).

**Why the OTP switch may match very few messages in an Indian inbox.** A message is
cleaned as a code only if it is *only* a code: so many codes arrive with an amount
("OTP 482913 for txn of Rs 1500") or an account ("a/c XX1234 debited") that most of a
real inbox's codes are kept, and a low count is **the conservative direction working,
not a bug to widen** (over-keeping costs bytes, under-keeping costs records). Only the
owner's corpus can say the real fraction; it lives on his machine (CLAUDE.md).

| Behaviour | Test | Mutant | Verdict |
|---|---|---|---|
| "Only a code": a bare code is; an amount (every spelling), a masked account or any transaction word keeps it; no code is not a code | `StandaloneCodeTest` | C1 amount not a record; C2 account not a record; C3 transaction word not a record; C4 code not required; C5 records ignored | killed |
| An old, read, received, bare code from a stranger is cleaned; **each guard is the same message with one thing changed**: too new, unread, sent, no date or a negative one, saved contact, unlabelled, a code with an amount, a label that is Personal or Promotional, a label with no code | `AutoCleanTest` (OTP, 10 tests) | A1 sent cleaned; A2 unread cleaned; A3 unknown date is old; A7 contact cleaned; A8 one lookup for every address; A9 non-transactional code; A10 label with no code; A11 code with an amount | killed |
| Promotions: an old, read, received Promotional message is cleaned; **the user's own filing, a promotion with a code, an amount, an account or a transaction word, one too new / unread / sent / undated / from a contact stay** | `AutoCleanTest` (promotions, 5 tests) | A12 any label but Promotional; A13 with a code; **A14 the user's own filing cleaned**; A15 a record cleaned | killed |
| **Personal and Transactional messages are never selected by either switch, however old** (the worst inversion) | `...personal and transactional messages are never selected...` | A12 | killed |
| The switches are independent, each with its own N; both off selects nothing however much is eligible | `AutoCleanTest` (3 tests) | A16 OTP switch ignored; A17 promotions switch ignored | killed (**A16 survived the first suite**: the "switch alone" test used messages exactly at the cutoff, so the boundary kept them and the switch never decided; older messages were used) |
| The cutoff of **each** switch: exactly at its N is kept, a millisecond older goes | `...a message exactly at its own switch's cutoff...` | A6 promotions inclusive; (A4, A5 below) | killed (**A6 survived the first suite**) |
| An N below its minimum is lifted, in the one place settings become a cutoff | `...an N below its minimum is lifted to it`, `AutoCleanWorkerTest` | A20 not lifted; W3 not lifted at run time | killed (**the first version lifted it in `run` and `preview` and not in `select`**, which this test found) |
| **The preview is the run**: the count equals what the run then deletes; a preview deletes nothing | `...the preview counts exactly what the run then deletes`, `...a preview deletes nothing` | **A21 the run selects differently**; A24 a preview deletes | killed |
| At most 1,000 of each kind per run, deleted in batches of 500; the preview still says how many there are | `...a run deletes at most the cap...` | A18, A19 no cap; A22 one batch | killed |
| MMS rows are read and carry their own table's id | `...an mms promotion is selected by its own table's id` | A23 MMS not read | killed |
| An unreadable label store or a refused delete is an error and deletes nothing | `AutoCleanTest` (2 tests) | -- | passes |
| Turning a switch on or making N smaller **confirms first and stores nothing until then**; cancel changes nothing; a larger N or a switch off is stored at once; the count is asked for the settings chosen; a count that cannot be worked out changes nothing and says so (codes and promotions alike) | `SettingsAutoCleanTest` (view model, 14 tests) | E1-E6 the enlargement rule; V1 stored before confirmed; V2 shrinking asks; V3 a failed count stores; V4 cancel does not clear; V5/V6 the wrong settings; V7 state hides them | killed (E4, E5, U1, U4 **survived the first suite**: promotions and the OTP switch's own tap were not tested) |
| The screen: switches show what is stored and ask for the opposite; day choices only for a switch that is on and each changes its own N; the confirmation says how many (singular and plural) and its buttons confirm or cancel | `SettingsAutoCleanTest` (screen) | U1-U5 | killed |
| Stored: off by default; every field survives a restart; each in its own key; an N below its minimum is **lifted on read and on write**; independent of the theme and masking; an unreadable file is off | `DataStoreSettingsRepositoryTest` | D1 keys swapped; D2 not lifted on read; D3 on by default; D4 not lifted on write; E7, E8 minimums | killed (D4 **survived** until the on-disk value was asserted) |
| The batched label read, past SQLite's variable limit (40,000 refs), by table | `RoomLabelRepositoryUnencryptedTest` | R1 SMS only; R2 one batch | killed (R2 **survived** until 40,000 refs) |
| What an attempt means: settings read **when the work runs**; nothing cleaned for a switch turned off since it was queued; a refused provider is not retried; the daily work exists exactly while a switch is on | `AutoCleanWorkerTest` | W1 cleans with nothing on; W2 refused retried; W4 retries without end; W5 queued when off; W6 requeued on every change | killed |

**Two equivalent mutants, recorded and not claimed.** A4 and A5 (the cutoff
comparison made inclusive in the shared pre-filter, or in the OTP rule) change
nothing: each is guarded by the other layer's strict comparison at the same
boundary (the pre-filter uses the more recent of the two cutoffs, which is the OTP
switch's). The strict comparison in both places is the rule; the redundancy is cheap.

**Not claimed in 2.3c.** (1) **A clock set years ahead** is bounded by the 1,000-per-kind
cap and nothing else: no guard against it is built (ADR-0021 says why). A clock set
behind, or a message dated after now, deletes nothing. (2) The promotions switch
refuses any promotion with an amount, so it matches fewer messages than "promotions"
suggests (most marketing mentions a price); widening it is an ADR, not a predicate
tweak. (3) A real provider's dates and read flags, a real delete, WorkManager's queue
and the dialog on a phone: row 2.3-c. (4) A pinned conversation (step 2.5) is not yet a
guard because pins do not exist; ADR-0021 says to add it. (5) The settings route's
wiring of the three events has no test of its own (the recurring one-line gap).

**A draft never reads as sent (FR-M6, docs/04 §2; found on a phone on 2026-12-30: two threads holding only a draft drew it as an ordinary sent bubble with a time).** No new TC ids. `ConversationScreenTest` (the bubble and its spoken description say "Draft", and it offers no Retry), `MessageDetailsTest` (no sent time for a draft), `InboxScreenTest` and `BlockedScreenTest` (the row says "Draft: …", a wordless draft included; the Archived screen draws the inbox's row), `SearchScreenTest` and `SearchTest` (a matching draft is marked), `ObserveInboxTest` (the mark reaches the row) and `TelephonyDraftPreviewTest` (which thread is marked: newest across both tables, an older draft marks nothing, the draft's own text replaces the provider's snippet, a provider that refuses sub-selects still gets drafts marked, a refused read marks nothing). **Not shown:** any of it on a device or emulator, so what a real provider puts in `snippet` and `date` for a draft is unobserved.

**TC-SRCH-01..03 run from step 1.6a**, across four modules, because searching
is four things in a line:

| Where | What it holds |
|---|---|
| `TelephonyMessageRepositorySearchTest` (`:core:data`) | The two `LIKE` selections against the real SQL, through `FakeTelephonyProvider`: what matches, what the escaping stops matching, the SMIL part that must not match, the merge, and the cap |
| `SearchTest` (`:core:domain`) | What a result is called, what it points back at, and the queries that are never sent -- a blank one above all |
| `SearchViewModelTest` (`:feature:search`) | The typing pause, and what the screen is told while an answer is on its way |
| `SearchScreenTest` and `ConversationScreenTest` | The three states of the screen, and the half of TC-SRCH-01 after the tap: the thread opens at the message that matched |

`FakeTelephonyProvider` learned `LIKE`, its `ESCAPE` and `OR` for this step. It
evaluates them rather than ignoring them -- a selection the fake cannot read is a
selection the test is no longer checking -- so TC-SRCH-02's cases fail here
rather than on a phone. What that leaves open is whether SQLite's own `LIKE`
agrees with this one, which is §7.2's row 1.6a-a.

**TC-SRCH-04 runs from step 1.6b**, in three of those same four places, because
finding a contact by name is a second provider rather than a second column:

| Where | What it holds |
|---|---|
| `PhoneLookupContactRepositoryTest` (`:core:data`) | The contacts half: that a name resolves to *every* number saved under it, the filter URI asked for and its `search_phone_number=0`, a name with a `/` in it staying one path segment, the cap of 20, a revoked `READ_CONTACTS` resolving to nothing, and that nothing about a name search is cached |
| `TelephonyMessageRepositorySearchTest` (`:core:data`) | The join, against the real SQL: that one saved number finds `+919876500000`, `09876500000` and `9876500000`; that a different ten digits does not match however much of the front it shares; that punctuation in the saved number is dropped; that a short code is left out of the selection entirely; that one number saved twice is one clause; that a row matching both the text and a number is one result; and that a photo is not found by its sender's name |
| `SearchTest` (`:core:domain`) | That what was typed goes to the contacts provider as a name and the numbers it returns reach the message store -- and that a blank query reaches *neither* provider |

Three things about how it is tested are worth stating, because each is a place
where an easier test would have been worthless:

- **The contacts filter's matching is not emulated.** The platform documents
  that `Phone.CONTENT_FILTER_URI` filters on display names and never says whether
  that is a prefix, a substring or a token. `FakeContactsProvider` therefore keys
  its rows on the exact filter term, and the test asserts the **URI this app
  asks for** -- the same reason `PhoneLookup`'s number matching is pinned by its
  URI rather than reimplemented. A fake that chose one of the three would be
  asserting on a platform behaviour this repo invented. §7.2 carries what a phone
  owes.
- **The suffix rule is tested through a real `LIKE`.** `FakeTelephonyProvider`
  needed no widening for 1.6b: the selection is still all-`OR`, and the parser
  1.6a gave it already reads a `LIKE` with no `ESCAPE` clause after it. So
  `%9876500000` is matched by this repo's reading of SQLite's `LIKE` and not by a
  Kotlin `endsWith` standing in for one.
- **One of the assertions is on the selection rather than the answer.** `one
  number saved twice is one clause in the selection` checks the statement text,
  because de-duplicating the suffixes changes no answer anywhere: two identical
  patterns return the same rows as one. What they cost is a comparison per row of
  a scan no index can serve, and that is only visible in the statement
  (ADR-0010). It is the same shape of evidence as 1.6a's two cursor caps.

Two of 1.6a's assertions are about the *query* rather than its answer: that the
SMS half asks for `date DESC` and the MMS half for `mid DESC`. Ordering rows is
SQLite's job, and a fake that sorted them would be testing SQLite; what this app
decides is the clause, and a read that keeps the first 200 rows of a cursor is
only keeping the newest 200 because of it.

Two more are about a *cost* rather than an answer, which is new here. Each half
stops reading its cursor at 200 rows and the repository caps the merged list at
200 as well, so reading either cursor to the end gives, for every input, the same
list -- no test above the halves can tell the difference, and nor can a user.
`the SMS half stops reading at the cap it was given` and its MMS twin therefore
call the two data sources directly with a cap of five. They exist because a
mutation that deleted each cap survived everything else; the thing they protect
is the 49,800 rows never read (docs/04 §7).

1.6b's two survivors, for the record, were the **count** of suffix clauses in
the selection and the **set of addresses** the naming pass looks up. Repeating
the clause "at most once" instead of once per pattern passed the whole suite,
because the only test that gave the join more than one number gave it two
spellings of the *same* number, which collapse to one pattern by design -- a
contact with a mobile and a landline never reached it, and the mutant finds the
mobile, which looks like a working search. `a contact with two numbers is
searched for by both of them` closes it, asserting the statement as well as the
answer. The second survivor changed no answer at all: naming results from the
matched addresses *plus* the numbers the name resolved to builds map entries
nothing reads, at one contacts round trip each, so the only evidence is the
lookup count -- `resolving a name costs no contact lookup beyond the matches`
extends the guard `forty messages from one sender are one contact lookup`
already established next door.

One test here exists because of a mutation that *was* caught, which is worth
saying: nine digits instead of ten dies only against an address differing from
the contact's in the **first** of its ten digits. `+918876500000` and
`+919876500000` are two ordinary Indian mobiles, and without that decoy in `a
number that is not the contact's is not matched on its tail`, eight, nine and
ten digits were all indistinguishable to the suite -- the constant ADR-0010
argues for would have been unpinned by every test in the repo.

1.6a's four mutation survivors, for the record, were those two caps, the view
model's `distinctUntilChanged` (whose test set the typed query twice without
letting the collector run in between, so a conflating `StateFlow` swallowed the
pair the test was describing), the words of the prompt state (asserted by tag
only, and the two states that are not a list are one composable told what to
say), and the id in a `Conversation` route (every route in the test named message
`1`, which is also what a reference that had lost its id falls back to).

**TC-DEL-01 runs from step 1.6c**, and it is in three places because deleting a
conversation is three different claims:

| Where | What it holds |
|---|---|
| `TelephonyMessageRepositoryDeleteTest` (`:core:data`) | What a delete actually removes: both tables, every box, a waiting MMS as well as a downloaded one, the parts and addresses that go with a photo -- and that the selection names `thread_id` and the uri names `content://mms` rather than the union view |
| `DeleteConversationTest` (`:core:domain`) | That the notification goes with the messages, and that it does **not** go when the provider refuses -- the one place this differs from `MarkConversationRead`, which cancels in a `finally` |
| `InboxViewModelTest` (`:feature:inbox`) | The undo window itself: hidden but not deleted, deleted when the window runs out, kept when undo is tapped, kept when a message arrives in the thread, and committed when a second delete replaces the offer |
| `InboxScreenTest`, `InboxScreenshotTest` | The gesture, the bar and its Undo -- and a baseline of the bar, which is the only visible thing the step adds |

**TC-CONT-01 and TC-CONT-02 lost their inbox half in step 1.7d.** 1.7c
asserted them twice -- once on the thread's sender overflow
(`ConversationContactsTest`) and once on the inbox row's long-press menu
(`InboxScreenTest`) -- and 1.7d takes that menu for selection. The four inbox
cases are deleted rather than left passing against a menu nobody can open; the
conversation-screen half is untouched and is what covers both IDs. docs/06
§1.7d says what was given up and where it could come back.

**It came back in step 2.43** (`TC-CONT-03`), in the selection bar's menu: `InboxScreenTest` holds the two
offerings and the intents, `InboxSelectionTest` the exactly-one rule and the header sender. Nine mutations,
applied one at a time over `:feature:inbox`'s unit tests, were all killed: offered for the first of several;
only the shown rows counted; never put in the state; not passed to the bar; contacts app not opened; selection
not ended; the two labels swapped; the tap ignored; a header sender treated as a number.

**The gesture changed in step 1.7d**, and TC-DEL-01 is now reached through
selection mode: a long press on a row selects it and the bar's bin deletes
what is selected. The one-item menu 1.6c put on a row is gone, because a long
press cannot mean both "select this" and "open a menu" -- which docs/06 §1.6c
said it would when it chose the gesture. Everything else about the case is
unchanged, the undo window included: deleting one conversation is now the
n = 1 case of TC-SEL-01 and is asserted as such.

The window is driven with **virtual time**: `advanceTimeBy` on the scheduler
`Dispatchers.setMain` hands `runTest`, never a real delay. A test that slept
would be a ten-second test, and one that slept a little less than the window
would be a flaky one -- so both edges are asserted a millisecond apart.

Two things about those tests are there to stop them passing for the wrong
reason, and both are 1.6a's lessons applied rather than rediscovered:

- Every one of them puts a **collector on `uiState` first**, through a
  `collecting()` helper. `uiState` is `WhileSubscribed`, so with nobody
  collecting, the provider is never read and the undo window never sees an
  arrival: the assertions would be about an inbox that was never loaded.
- The arrival test calls **`runCurrent()` after setting the conversation list**.
  The window is a collector of a `StateFlow`, and two values set without a yield
  between them arrive as one -- which is exactly how 1.6a's
  `distinctUntilChanged` test came to describe a pair that never reached the
  code under test.

1.6c's six mutation survivors, for the record: the `stateIn` initial value and
`stateFrom` saying the same thing about "still loading" by coincidence (fixed by
making one of them *be* the other, not by a test); `withContext(io)` on the
delete, invisible from its answer, now pinned by `the delete runs on the
dispatcher the repository was given` -- which asks a dispatcher whether it was
used, because nothing about the rows can say; `PendingDelete.lastMessageAt`,
which was dead data and was deleted rather than tested; a message arriving in a
*different* conversation, which the "some other reason" test now covers; the
long-press menu left open behind the undo bar; and the `CancellationException`
rethrow in `commit`, which is the one still standing -- reaching it needs a
repository that suspends inside the delete, which means a latch in the shared
fake for one assertion about a log line.

What `FakeTelephonyProvider` needed for this step: **nothing**. It has evaluated
`delete` selections and cascaded an MMS's parts and addresses since 1.5d-i, which
is what the waiting row's retirement needed, and a conversation's delete is the
same two things at thread scope. What it cannot say is whether a real provider
removes the **file** behind `part._data` -- §7.2 row 1.6c-a -- or whether a thread row
outlives its last message (row 1.6c-b).

**TC-BLK-01..03 run from step 1.6d**, and the step is one question asked in
four places:

| Where | What it holds |
|---|---|
| `SenderBlockKeyTest` (`:core:classifier`) | Who a blocked sender *is*: every operator route to one brand reduced to one key, a number to its last ten digits, and the two cases that need the kind -- a brand made of digits, and an address of no recognisable shape |
| `BlockSenderTest`, `ProcessIncomingSmsTest`, `ProcessIncomingMmsTest` (`:core:domain`) | What blocking stores, and the receive half of TC-BLK-01: stored, marked seen, never notified -- for a photo as well as for text |
| `ObserveInboxTest` and `ObserveBlockedTest` (`:core:domain`) | The two folders, and that they are one predicate: what the inbox drops is what the Blocked folder holds, group threads and nameless threads included |
| `InMemoryBlockedSenderRepositoryTest` (`:core:data`) | The store itself, which is all there is until 2.1: two senders blocked at once, a kind that is part of the key, and a block reaching a list that is already open |
| `BlockedViewModelTest`, `BlockedScreenTest`, `ConversationScreenTest`, `ConversationViewModelTest`, `InboxScreenTest` | The folder's three states and its Unblock, the overflow that blocks a thread and the two threads that are not offered one, and the way into the folder |

**TC-BLK-09, TC-MMS-05 and TC-MMS-06 run from step 2.20**, and the three are
one decision seen from three places (ADR-0048):

| Where | What it holds |
|---|---|
| `ProcessIncomingMmsTest` (`:core:domain`) | TC-BLK-09: a blocked sender's group message is notified, their one-to-one message is not, and an unblocked sender's group message is -- the third so the first is known to be about the block and not about groups |
| `MmsWapPushReceiverTest` (`:core:telephony`) | TC-MMS-05: the push path fetches a blocked sender's waiting message. It asks the block list nothing, and this test is what stops that being quietly reversed |
| `DownloadWaitingMmsTest` (`:core:domain`) | TC-MMS-06, by construction rather than by assertion -- see below |

**TC-BLK-09 was written red and seen to fail**: `expected 1, but was 0`
notifications against the pre-fix code, with the other tests in its class green,
so the gap was the behaviour and not the fixture. The pre-fix code silenced it
because `ClassifyAndNotify` asks the block about the sender and an incoming MMS
is stored under its `FROM` row, whoever else is in the thread.

**Evidence for what a block silences (step 2.20, ADR-0048): 7 mutants, each one change restored
in a `finally`, same tests green on unmutated code in the same run, all killed.** C1 the group
exemption dropped, so a block silences a group again (TC-BLK-09); C2 the block dropped and only
the group test left, so every sender is silenced in a one-to-one thread; C3 the MMS path
saying no message is ever a group; C4 the MMS path saying every message is one, so a block never
silences a photo; C5 the SMS path claiming its messages are group messages (10 failures, which
is why `isGroup = false` is passed there explicitly rather than defaulted); C6 one recipient
counting as a group (`to.isNotEmpty()`), so a one-to-one photo is never silenced; C7 the thread
built by a second, divergent notion of a group (`to.size > 2` in `TelephonyMmsDataSource`) --
killed by `:core:data`'s own tests, which is what says writing `isGroup` once on the model
rather than twice is load-bearing and not tidiness.

**Read C1 against C2 rather than reading either alone.** Dropping the block entirely fails **52**
tests; dropping only this step's group exemption fails **one**. That asymmetry is the evidence
that TC-BLK-09 does its own work: a step-specific change with a step-specific signature. Had C1
also taken 52 tests down, the campaign would have proved that the block is well covered and
nothing whatever about this step -- the kill would have been somebody else's test doing the
catching.

**TC-MMS-06 is an absence, and `docs/10` rule 13 asks what the search covered.**
The claim is that nothing in the manual-tap path consults the block list, and
the search behind it is the whole population rather than a sample. A fetch can
be asked for in exactly **two** places in production code -- every call of
`MmsFetcher.fetch`: `MmsWapPushReceiver` (the push, TC-MMS-05) and
`DownloadWaitingMms` (the tap). The tap's chain is `ConversationViewModel
.onDownload` -> `DownloadWaitingMms`, and that use case is constructed in
`AppContainer` as `DownloadWaitingMms(messageRepository, PlatformMmsFetcher(...))`
-- a provider, a fetcher and a clock, and no `BlockedSenderRepository` -- so
there is no block for a test to set and no branch for one to take. That is the decision, not an
oversight: it is recorded here and in ADR-0048 so a later reader does not add
the check believing it was forgotten. Were the use case ever given the block
list, this row becomes an ordinary test with a blocked sender in it.

Three things about these are worth saying out loud.

**The enumeration (step 2.19, TC-BLK-04..08, 10, 11; ADR-0047).** One case per route into "a blocked contact with a pending message", found from the writers (`block`, `gateway.send`, `revive`, `add`) and not from memory: `BlockedRecipientRoutesTest` (13, against the real `BlockedRecipientGuard` over the block list), seven in `BlockSenderTest`, four in `ConversationBlockedRecipientTest`, two in `ComposeViewModelTest`, one in `ScheduledViewModelTest`, and `BlockedRecipientWiringTest` (instrumented: the container's own doors, which only run where the real Keystore is). **Mutants (docs/10 §4.6), 28, each applied to the real file and run over the whole module, each seen to fail:** G1..G12 on the guards (each door removed or moved **after** its side effect: the row stored, the outcome recorded, the row revived, the row added; the guard inverted, comparing the raw address, and failing closed), U1..U7 on the screens (draft not restored, no notice, blocked reported as a plain failure), H1..H9 on the block (never refuses, refuses after blocking, counts a message in flight, counts any pending message of the same kind, an unreadable store stops the block, a refused block still leaves the screen / shows no dialog / cannot be dismissed, a successful block does not leave). **The wiring test, on the emulator job (API 34):** green with the real wiring, run 52457166467 (`ran=11 ok=11`); and with `AppContainer`'s `SendMessage` wired to an allow-all guard it fails, run 52457171229 (the send reached the provider and was refused by the platform with a `SecurityException`, where the guard would have refused first). **Not run, and not claimed:** the dialog and the notices on a real screen (Compose is not rendered by these tests).

**TC-BLK-03 is a test about a collision that looks unlikely until it is
spelled out.** A registered DLT brand may be digits (`[A-Z0-9]{2,6}`), so
`987654` is a legal brand and reads like part of the number `9876543210`, and
`56767` can be a short code *and* a brand. Both cases are in
`SenderBlockKeyTest` and both are a mutation away: matching keys by containment,
or dropping the kind, passes every other test in the suite.

**The two folders are tested as complements, not as two lists.** `the folder and
the inbox between them hold every conversation, once` reads both through the
same four conversations and asserts the partition. It is the assertion that
makes "filter the Blocked list and forget the inbox" a change no test can miss,
and it is cheaper than the pair of near-identical suites that would otherwise be
needed.

**1.6d's four mutation survivors, for the record**, since two of them changed
the code rather than the tests. `blockedBy`'s empty-addresses guard and its
`.distinct()` were both lines nothing could observe the deletion of -- the first
because an empty key list is already this function's "not blocked", the second
because the provider's recipient list holds no duplicates -- and both are gone.
The other two were holes: `InMemoryBlockedSenderRepository` had no test that
blocked *two* senders, so replacing the set instead of adding to it passed
(`blocking a second sender keeps the first`, `unblocking one sender leaves the
others blocked`), and `ConversationViewModel` could block `state.title` instead
of `state.recipient`, because no test had a saved contact in the thread and the
two strings were the same (`blocking a saved contact's thread blocks their
number, not their name`).

**What a blocked message is still in is the provider.** Nothing here asserts
that a blocked message is hidden from search, because it is not: FR-M12 does not
say so, and
while the blocked set lives only in memory, search is the second way back to a
thread the inbox no longer shows.

**How long the inbox holds the provider query -- `InboxUpstreamLifetimeTest`
(`:feature:inbox`).** The inbox's upstream is the expensive one in the app: a
provider `ContentObserver` and a 150 ms debounced re-query (docs/03 §3.3), so it
is where the grace period buys something and where it is pinned -- **for
`InboxViewModel` only**. `SettingsViewModel`, `BlockedViewModel`,
`ConversationViewModel` and `SearchViewModel` carry the same
`WhileSubscribed(SUBSCRIPTION_GRACE_MS)` and no test of their own, so
`Lazily` there still survives. That is scoped, not forgotten: one test through
the expensive upstream replaces an argument for leaving it untested, and a test
per ViewModel would be the same claim asserted five times. If one of them ever
acquires an upstream as costly as the inbox's, it gets its own.

It asks the fake's `MutableStateFlow.subscriptionCount` -- whether the observer
is running -- and not how sharing is configured, so any implementation that
holds the query across a rotation and releases it when nobody is watching
passes. It is **not** a test that `WhileSubscribed` works; that is
kotlinx.coroutines'.

| Test | Claim | Discriminates? |
|---|---|---|
| `a screen that is watching keeps the provider query live` | One subscriber while a screen collects, none before | No: `Lazily` also subscribes |
| `a rotation does not tear the provider query down` | Detach and reattach inside the grace period never reaches zero | **Only against too short a period**: fails on **M14c** (1 s), passes under `Lazily` and cannot tell it apart |
| `the provider query is released once no screen has watched for the grace period` | Zero subscribers after the screen has been gone well past it | **Yes. Fails on M14a, M14b (`Lazily` on either layer) and M14d (60 s).** The only one that can |
| `a screen arriving after the release restarts the query and sees what is true now` | The restart re-subscribes and shows the list as it is now, not as it was | Its precondition is the release, so it fails on the same three |

Mutants, applied one at a time and run with `--no-build-cache cleanTest`: **M14a**
`SharingStarted.WhileSubscribed(SUBSCRIPTION_GRACE_MS)` → `Lazily` on
`conversations`, **M14b** the same on `uiState` -- both are the mutant step 1.8
scored as M14 and left surviving -- **M14c** the grace value 5 000 → 1 000 and
**M14d** 5 000 → 60 000. All four caught. `InboxViewModel` shares in **two**
layers, each with its own grace, so the observer goes after roughly ten seconds,
not five; the test waits eleven and does not assert the arithmetic.

### 3.12 UI / screenshot (TC-UI)

| ID | Case | v1 |
|---|---|---|
| TC-UI-01 | Inbox screenshot: light, dark, font scale 2.0 (Roborazzi baselines) | ✓ |
| TC-UI-02 | Conversation screenshot with sent/failed/delivered states. Sent and failed from step 1.2c; delivered, the SIM badge and the composer arrived in **1.4d**, which brought the delivery reports and the SIM list that make them exist | ✓ |
| TC-UI-04 | New-message screenshot: light, dark, font scale 2.0, and empty. Step **1.4e** | ✓ |
| TC-UI-05 | Search screenshot: light, dark, font scale 2.0, and the empty field. Step **1.6a** | ✓ |
| TC-UI-06 | Message details screenshot: light, dark, and font scale 2.0. Step **1.7a**. Captured as the dialog's own node -- a dialog is a window of its own, and `onRoot` is the thread behind it | ✓ |
| TC-UI-07 | Blocked folder screenshot: light, dark, font scale 2.0, and nothing blocked. Step **1.6d** | ✓ |
| TC-UI-08 | Selection mode screenshot: the inbox with rows selected, and a thread with messages selected. Step **1.7d**. Two selected rather than one in both, because the plural is what the bar says most of the time and a baseline at one would never show it | ✓ |
| TC-UI-09 | Settings screenshot: light, dark, and font scale 2.0. Step **1.8**. The dark one is taken from the *setting* on a phone in light mode, which is TC-THEME-04 | ✓ |
| TC-UI-10 | Dark baselines for the screens that had none: Archived (3), Scheduled (4), "Why this category?", the app lock (3, removed in 2.23), auto-clean and its confirmation dialog (2). Step **2.8p** | ✓ |
| TC-UI-11 | Dark baselines for the states whose screen had a dark base and they did not: the inbox's three undo snackbars, selection bar, pinned row, scan and unread badges (7); the conversation's selection mode, OTP chip, MMS and MMS-waiting (4). Step **2.8p** | ✓ |
| TC-UI-12 | Archived folder screenshot: the folder with threads in it, empty, and the un-archive undo (3). Step **2.5a**. `ArchivedScreenshotTest`; the dark half is TC-UI-10 | ✓ |
| TC-UI-13 | Scheduled screen screenshot: the list, empty, the exact-alarm notice, and a file it cannot read (4). Step **2.6b**. `ScheduledScreenshotTest`; the dark half is TC-UI-10 | ✓ |
| TC-UI-14 | App-lock section screenshot: on, off, and the state where the phone has no screen lock to gate on (3). Step **2.8**. `LockScreenshotTest`; the dark half is TC-UI-10 | ✓ |
| TC-UI-15 | Auto-clean screenshot: the Settings section and its confirmation dialog (2). Step **2.3c**. `SettingsScreenshotTest`; the dark half is TC-UI-10 | ✓ |
| TC-UI-16 | "Why this category?" screenshot: light and font scale 2.0 (2). Step **2.2d**. `ConversationScreenshotTest`; the dark half is TC-UI-10 | ✓ |
| TC-UI-17 | The conversation overflow's *sender* header is drawn when, and only when, the sender group has an item in it — both directions. Step **2.37**, `ScopeHeaderTest` | ✓ |
| TC-UI-18 | At font scale 2 every tab is still reachable: the strip scrolls, the last tab can be scrolled to, clicked and chosen. **Reachability, never a width** — three labels need ~630 dp of a 320 dp screen and no layout fits them, which is why step 2.2b made the strip scroll. Step **2.39**, `TabReachabilityTest` | ✓ |
| TC-UI-19 | At font scale 1.3 and above the schedule picker takes the time by keyboard, not by dial, so its a.m./p.m. control is not clipped; below that the dial stays. Step **2.39**, `SchedulePickerFontScaleTest` and two baselines | ✓ |
| TC-UI-20 | "Allow exact times", and the notice above it, are wholly inside the dialog without scrolling at the largest font. Step **2.39**, `SchedulePickerFontScaleTest` | ✓ |
| TC-UI-03 | All icons have content descriptions (Compose semantics test) | ✓ |

**The Settings screen's baselines also carry FR-S12's notification section** since step 2.10, and the three states that must look different from each other are pinned by **TC-NOTIF-15** (§3.24), not by a TC-UI id. Adding the section changed 13 existing Settings baselines, which were re-recorded deliberately: each was predicted by `verifyRoborazziDebug` first, and the set that changed was exactly the set predicted. **Two of them were the auto-clean confirmation *dialogs*, which looks wrong until it is measured** -- a dialog should not care what is behind it. The differing pixels are rows 394-469 of a 470-row image, the strip below the dialog card: `captureDialog` captures the dialog *window*, which spans the screen, so the scrimmed content behind it is in the image. Worth writing down because it is the **opposite** of 1.7c's finding that a `DropdownMenu` is its own window and closed in every baseline (§7.4) -- "it is a separate window" does not by itself say whether the screen behind it is in the picture.

**TC-UI-18 guards a decision, not a fit.** The three tabs need about 630 dp at font scale 2
(Personal 166, Transactions 228, Promotions 228, measured at 320 dp) and cannot all be shown.
Step 2.2b already answered that with a scrolling strip, on the owner's rule that a tab a scroll
away beats a word broken in half — so the measurement's use is to show the scroll is load-bearing
at a large font, and the test asserts only that every tab can be reached by it. The mutant is the
swap to a fixed `TabRow`: it fails all three of TC-UI-18's tests, and nothing else in the suite
noticed it.

**TC-UI-19 and TC-UI-20 (step 2.39), and three things the measurements changed.**

**The viewport is measured, not chosen.** The owner reported both at the largest font on a
Pixel, which in dp is taller than any screen these fail on at default display size — but
enlarging the *display* size shrinks the dp viewport, and the report is the two settings
together. Driving the pre-fix code at font scale 2 and varying the height: TC-UI-20 fails at
**560 dp** and passes at **640 dp** and above. The tests run at 560. Robolectric's own 320×470
default was tried first and is worse than useless here: at that size the screen crops the dialog
whatever the dialog does, so everything fails and nothing is learned.

**They are independent, which the first run denied.** At 320×470 a single mutant failed both,
and the step was about to record them as one cause with two symptoms. At the measured size each
mutant fails only its own id: making the dial unconditional fails two tests in TC-UI-19 and none
in TC-UI-20; pushing the notice down with padding alone fails three in TC-UI-20 and none in
TC-UI-19. The first answer was an artefact of a screen too short to tell them apart.

| Mutant | TC-UI-19 | TC-UI-20 |
|---|---|---|
| the dial used at every font scale (the pre-fix code) | **2 failed** | 0 failed |
| the notice pushed below the fold by padding alone | 0 failed | **3 failed** |

**`assertIsDisplayed` is not enough for "is it on screen", and a baseline is what proved it.**
TC-UI-20's first version used it and went green while "Allow exact times" was still cut off the
bottom of the dialog — the assertion passes for a node that is merely *partly* within the window.
It now compares the node's bounds against the dialog's own. This is the second time a screenshot
has caught an assertion that agreed with the code for the wrong reason.

**Why one of these is an image at all.** Clipping is the one thing the semantics tree cannot see:
a label cropped to half its width reports the same text as one drawn whole. So TC-UI-19's
*mechanism* is asserted in Kotlin and its *pixels* in `picker_time_font_scale_2.png` and
`picker_exact_notice_font_scale_2.png` — the first baselines in this repository of any dialog
above font scale 1.0, which is why a suite of 80-odd images had nothing to say about the screen
the owner reported.

**TC-UI-12 to TC-UI-16 claim baselines that already existed.** They record no new test and no new capture: the 14 images they name were recorded between steps 2.2d and 2.8, have been compared by `verifyRoborazziDebug` on every pull request since, and would have failed one the day a screen changed. What was missing was the row that says so, which is why 2.8p could document those screens' dark halves (TC-UI-10) while their light halves were claimed by no id at all. **The shape is now five steps deep (2.2d, 2.3c, 2.5a, 2.6b, 2.8):** a step adds a baseline beside the code it belongs to and does not add the §3.12 row, so the table reads as the coverage and is not it. **The check that would catch it** -- every file under a `screenshots/` directory named by some row of this table -- is not written, and is not written here either: it is recorded as an open position rather than claimed.

**The dark half (TC-UI-10, TC-UI-11, step 2.8p), and which of it is a colour role rather than a composition.**
Before 2.8p, dark existed only for the base state of each screen: `inbox_dark` held the inbox and not its snackbars,
its selection bar, its scan or its badges, and five screens had no dark baseline at all. Snackbars, dialogs and the
selection bar carry their own colour roles, which is why they are the ones worth the files. Which claim each new
baseline actually earns was measured, by mutating one role of the dark scheme at a time and reading which baselines
fail, and the answer narrowed the claim twice:

| Dark role mutated | Baselines that fail | What that says |
|---|---|---|
| `inverseSurface` | the four undo snackbars (3 inbox, 1 Archived) | New. No dark baseline held a snackbar |
| `error` (in `feature:inbox`) | `scheduled_list_dark`, `inbox_scanning_dark` | New there. Nothing older in that module held error text |
| `surfaceContainerHigh` (in `feature:settings`) | `settings_auto_clean_confirm_dark` | New. The dialog that asks before deleting messages |
| `secondaryContainer` (in `feature:inbox`) | nine new **and `inbox_dark`** | Already covered. The selection bar is a composition gap, not a role gap |
| `surfaceContainerHigh` (in `feature:conversation`) | `why_category_dark` **and `message_details_dark`** | Already covered. A second dialog, not a new role |
| `error` (in `feature:conversation`) | two new **and `conversation_dark`** | Already covered: a failed send was in the base capture |

The three rows that read "already covered" are the point of running the mutants rather than asserting the gap. Each
test's comment carries the narrower claim, because the first draft of all three claimed every new capture was a role
drawn in dark nowhere.

**No baseline was re-recorded for 2.8p.** Every `recordRoborazziDebug` ran under a `--tests` filter naming one class,
and `git status` was read for a modified `.png` after each. A blanket record over the repo would have been the easy
way to produce these files and would have silently rewritten the other 53.

**A screenshot is captured only once something has been drawn (`captureWhenDrawn`, step "ci: screenshot first frame").** On 2026-12-14
CI failed `scheduled_empty` on a tree that had passed on another run, byte for byte. The diff artifact showed why: the captured image
was **one colour, (250, 250, 250), across all 150,400 pixels** (the window's background), where the baseline has 225 colours. It was a frame
captured before the first draw, a harness race and not a rendering difference, so no comparison tolerance could be sized for it: one wide enough
to accept it would accept a screen that draws nothing. The comparison is therefore **left exactly as strict as it was**, and the helper
(in `core:designsystem` test fixtures, used by every screenshot test) waits for the compose idle, takes a throwaway capture, and hands the node to
Roborazzi only when that has more than one colour; after 50 tries of 100 ms it **fails saying nothing was drawn**, which is also what a screen that
really draws nothing deserves. Tests: a flat bitmap is flat and a two-colour one is not (both ends of the bitmap, so a check of only the first pixel
fails); a screen with content goes through at once; a screen that draws nothing **fails with the file's name in the message**; and a screen that is blank for
250 ms and then draws is waited for, which is the race itself. Eight mutants, all killed (G1 to G8; G5, "it never waits", is killed by the race test and by
nothing else). **Not proven:** why the first frame was late. The log shows `HWUI: Using FreeType backend` about 18 s before the failure, which is
first-use native initialisation in a fresh test JVM on the runner, and it cannot be reproduced on a fast machine (30+ local runs); that is a
hypothesis. If the guard's own failure ("nothing was drawn ... single flat colour") ever appears in CI, the race is longer than five seconds and
it is a different problem. The Gradle test logging now prints a failed test's full message in the log: the log had said only `AssertionError at
File.kt:63` and the reason was in an artifact.

**What that guard then did, and the fix (step "ci: capture race", docs/08 §7).** The guard's own failure appeared in CI within a day, on every open
PR, in the module's full run: **the race is not "longer than five seconds", it is a frame that is never drawn**, which no amount of waiting
recovers. Reproduced locally, **never on the class alone (0 in 20), 1 in 12 on the full `feature:inbox` module with four CPU burners**; the failing
run's tree was complete and the window healthy, and `invalidate()` on the compose view recovered the capture on the next attempt. `captureWhenDrawn` now
asks for a redraw after each flat capture (the retry loop is `firstDrawnAttempt`, tested with no platform: `ScreenshotCaptureTest`, 14 tests,
mutants R1-R9 killed, and **R12** (the old time-based wording `after N ms` put back in the failure message) killed by `a screen that draws nothing fails, saying so`; R10 changes only the log condition and survives, and two mutants that did not compile were rejected). Same load, 8 burners, 20
full-module runs: **with the fix 0 failures, the flat capture occurring three times and recovered each time**; **the original helper under the same load also gave 0 failures in 20, so that before/after comparison proves nothing** and the three recovered captures are the direct evidence. **Not explained:** why the draw is not
scheduled. **Not proven:** that the rate is zero (0 in 20 is about 88% likely to be seen at a rate of one in ten even if the fix did nothing; the three
recovered captures are the direct evidence).

**TC-UI-01 and TC-UI-03 run from step 1.2b**, on Robolectric, in
`:feature:inbox` unit tests:

| Baseline | What it covers |
|---|---|
| `inbox_light.png` | The seeded inbox: a DLT transactional sender, a promotional one, a saved contact, an unread OTP, and a thread with no recipient left |
| `inbox_dark.png` | The same, dark |
| `inbox_font_scale_2.png` | The same at font scale 2.0 (NFR-7). A conversation row is where dynamic font size breaks first: two lines of text, a time and an unread dot in one row. Since step 2.2b it is recorded with **Promotions open**, so the baseline shows the tab row scrolled to the third tab with every label whole and its count beside it -- not three crushed tabs |
| `inbox_empty.png` | The empty state, which must not be confused with loading |
| `conversation_otp_chip.png` | Step 2.3a: the OTP chip under a bank's code |
| `settings_auto_clean.png`, `settings_auto_clean_confirm.png` | Step 2.3c: the clean-up section with both switches on, and the count the user confirms |
| `inbox_pinned.png`, `inbox_pinned_font_scale_2.png`, `inbox_archive_undo.png`, `inbox_selection.png` (re-recorded), `archived_list.png`, `archived_unarchive_undo.png`, `archived_empty.png` | Step 2.5a: a pinned row, pinned and unread at font scale 2, the archive's undo bar, the selection bar with Archive and the overflow, and the Archived folder in its three states |
| `inbox_unread_counts.png`, `inbox_muted_font_scale_2.png` | Step 2.5b: a count, a count over 99, a muted-and-pinned row with a quiet badge, and the dot for a thread whose count could not be read; and a muted, pinned, unread row at font scale 2 |
| `inbox_move_undo.png` | Step 2.2c: the offer to take a move back, after moving a conversation to Promotions |
| `why_category_light.png`, `why_category_font_scale_2.png` | Step 2.2d: the "Why this category?" dialog, at normal and double font scale |
| `inbox_scanning.png` | Step 2.2b: the three tabs with unread counts, Transactions open, and the first scan's progress bar (TC-SCAN-02) |

They live in `feature/inbox/src/test/screenshots/` and are committed, so a diff
in a PR shows the UI change as a picture. Dynamic colour is off in all four:
otherwise the baseline would carry the host's wallpaper palette and the
comparison would depend on the machine that recorded it.

Two things to know before trusting a green run:

- **`./gradlew test` runs the screenshot tests and compares nothing.** Only
  `verifyRoborazziDebug` compares, and `recordRoborazziDebug` rewrites the
  baselines. CI runs the verify task as a step of its own for that reason.
- **Font scale 2.0 squeezes the snippet**, because the time column keeps its
  width. Nothing overlaps or clips, which is the accessibility floor, but the
  baseline is a starting point rather than a design we are happy with.

TC-UI-03 is the unread dot: it is the one thing in a row with no text of its
own, so it carries the content description TalkBack reads. The avatar
deliberately has none -- the name is the next thing in the row, and describing
it would make a screen reader say the sender twice.

**TC-UI-02 runs from step 1.2c**, the same way, in `:feature:conversation`:

| Baseline | What it covers |
|---|---|
| `conversation_light.png` | A seeded dual-SIM thread across two days: a received message long enough to wrap, a delivered reply, a failed send carrying "Not sent" and its Retry, one still "Sending", a SIM badge on every bubble, and the composer with its SIM chooser |
| `conversation_dark.png` | The same, dark |
| `conversation_font_scale_2.png` | The same at font scale 2.0 (NFR-7). The list auto-scrolls to the newest message, so the baseline shows the bottom of the thread with nothing clipped |
| `conversation_empty.png` | The empty state, which must not be confused with loading. The composer is there with its send button disabled: there are no messages, so there is no address to reply to |
| `conversation_mms_waiting.png` | Step **1.5d-ii**: one thread holding all three things a message that has not been downloaded can say -- "Not downloaded · 240 kB" with a Download under it, "Download failed · 1.9 MB" in the error colour with Try again, and "No longer available" with no button at all. All three at once because they differ by a word and a colour, and what a baseline is for here is that they are *distinguishable* |
| `conversation_mms.png` | Step **1.5b**: a group thread of MMS -- a photo with a caption under it, a video named rather than played, and the sender's name over each bubble. Two messages and no reply of ours, because the thread opens at its newest message and a third would push the first one's name off the top |

They live in `feature/conversation/src/test/screenshots/`, with dynamic colour
off for the same reason as the inbox. Both screens' zones are pinned to UTC in
the tests, so a day separator cannot pass on one machine and fail on another.

Three things worth knowing about these four:

- **The baselines are a contrast test, not only a picture.** Everything on a
  bubble's second line -- the SIM, the state and the time -- is `labelSmall`,
  which is 11sp and therefore body text as far as NFR-7's 4.5:1 goes. Step 1.2c
  drew it at 70% of the bubble's text colour, and measured against the six
  pairings that line can appear in, the worst of them (a received bubble,
  `onSurfaceVariant` on `surfaceVariant`) was **3.54:1 in light and 3.57:1 in
  dark** -- a failure that was already there on the timestamp and that 1.4d's
  SIM badge would have joined. At **0.9** the worst of the six is 4.77:1 and the
  rest run from 5.03:1 to 10.95:1. A mutation putting the alpha back to 0.7 is
  caught by all three populated baselines.
- **The colours that are not the canonical Material 3 pairings were measured,
  not assumed.** "Not sent" is `error` on `errorContainer`: **5.14:1 light,
  5.34:1 dark**. "Not delivered" is `error` on `primaryContainer`, because the
  message did leave the phone and keeps our side's colour: **5.07:1 light,
  5.46:1 dark**. All four clear 4.5:1. If the error colours are ever retuned,
  measure again rather than trusting the role names.
- **Font scale 2.0 is what forced the bubble's second line to flow.** In a plain
  `Row` the three labels overflowed a bubble of bounded width and the time broke
  mid-token -- "12:32 P / M". A `FlowRow` wraps whole labels instead. Nothing
  clipped either way, which is the accessibility floor, but the baseline is what
  showed it.

**TC-UI-04 runs from step 1.4e**, in `:feature:compose`:

| Baseline | What it covers |
|---|---|
| `compose_light.png` | A `SENDTO` that has just landed on a dual-SIM phone: both boxes filled, the send button enabled, the picker drawn |
| `compose_dark.png` | The same, dark |
| `compose_font_scale_2.png` | The same at font scale 2.0. This screen breaks differently from the conversation: the composer holds a SIM chooser, a growing box and a button on one line, and above it the recipient field has to keep its label and its value apart |
| `compose_empty.png` | What the user sees having tapped the new-message button, with the send button disabled |

They live in `feature/compose/src/test/screenshots/`, dynamic colour off. No
clock is pinned here -- unlike the conversation, nothing on this screen is a
time.

**TC-UI-05 runs from step 1.6a**, in `:feature:search`:

| Baseline | What it covers |
|---|---|
| `search_light.png` | Three matches of the shapes this list holds: a saved contact, a photo message whose words came out of its part table, and a DLT sender whose message is four lines of a bank statement -- which is what the two-line limit exists for |
| `search_dark.png` | The same, dark |
| `search_font_scale_2.png` | The same at font scale 2.0. This screen breaks differently again: the field shares the bar with two icon buttons, and each row is a name, two lines of message and a time |
| `search_prompt.png` | What the user sees having tapped the magnifying glass, before typing. It must not be confused with "No messages found", which is a claim about the phone made with no question asked |

They live in `feature/search/src/test/screenshots/`, dynamic colour off, with
the clock pinned for the reason the inbox's is: a row shows a time.

The inbox baselines were **re-recorded in 1.6a** for the magnifying glass in the
top bar, and nothing else about the four changed.

`conversation_mms.png` is the one baseline with no real image in it. Coil is
pointed at a `FakeImageLoaderEngine` that answers every request with one flat
colour, so the picture in the baseline is a rectangle. Committing a photo and
decoding it on the JVM would make the baseline depend on the machine's decoder,
and what this one is for is the *layout* a picture puts a bubble in. How tall a
portrait photo is allowed to get is a number rather than a picture, and
`ConversationScreenTest` asserts it in dp instead.

The four earlier conversation baselines were **not** re-recorded in 1.5b. The
step changed how a bubble lays its text out -- the body now leans the way the
bubble does, because a caption under a wide photo was ending up against the
right edge of a *received* bubble -- and those four verifying untouched is what
says the change only shows where a picture is.

The inbox baselines were **re-recorded in 1.4e** for the new-message button.
That re-recording is what showed the button covering the last conversation's
timestamp, with no way to scroll it clear on a list that exactly fills the
screen; the list now carries bottom padding the height of the button. Nothing
else about the four changed.

The conversation baselines were **not** re-recorded, and that is the point:
1.4e moved the composer out of `feature:conversation` into
`core:designsystem`, and the four baselines verifying untouched is what says
the move was only a move.

**TC-UI-07 runs from step 1.6d**, in `:feature:settings`:

| Baseline | What it covers |
|---|---|
| `blocked_light.png` | The three shapes this folder holds: a promotional DLT brand, an unsaved 10-digit number, and a group thread every member of which is blocked -- whose row rests on two keys and whose last message is a photo, so it draws "Attachment" |
| `blocked_dark.png` | The same, dark |
| `blocked_font_scale_2.png` | The same at font scale 2.0. This screen breaks differently from the inbox: each row is a name, two lines of message, a time **and** a button, all competing for one width. Nothing clips; the text truncates and Unblock keeps its place |
| `blocked_empty.png` | Nothing blocked, which must not be confused with a folder still being read -- and which is the one place in the app that says where blocking is done, since this screen cannot do it |

They live in `feature/settings/src/test/screenshots/`, dynamic colour off, with
the clock pinned for the reason the inbox's is: a row shows a time.

The inbox baselines were **re-recorded in 1.6d** for the overflow beside the
magnifying glass, and nothing else about the four changed. Four of the six
conversation baselines were re-recorded for the overflow in that screen's bar --
and the two that were **not** are the interesting half: `conversation_empty.png`
has no thread to block and `conversation_mms.png` is a group, and a group is
exactly where this step does not offer a block. The baselines say so without a
word.

**TC-UI-09 runs from step 1.8**, in `:feature:settings` beside TC-UI-07:

| Baseline | What it covers |
|---|---|
| `settings_light.png` | The screen as it ships: an Appearance header, the three choices of FR-U1 as one radio group with Light filled in, and the line that says what following the system means |
| `settings_dark.png` | The same with Dark chosen -- **and it is dark because of the choice**. There is no `night` qualifier anywhere in `SettingsScreenshotTest`, so Robolectric's phone is in light mode for every test in the class. This file is TC-THEME-04 |
| `settings_font_scale_2.png` | Follow-the-system chosen, at font scale 2.0. This screen breaks differently again: a radio and its label must stay on one line and clear of the rows above and below, under a header and above an explanation long enough to wrap at any size |

They live in `feature/settings/src/test/screenshots/`, dynamic colour off for the
reason every other baseline has it off. No clock is pinned: nothing on this
screen is a time, so there is no empty state either -- a preference always has a
value, and the value is the default until the user picks another.

**The light and the dark baseline are a pair, and that is what TC-THEME-04
actually tests.** A mutation that makes `isDarkTheme` ignore its argument and
read the system records `settings_dark.png` light; one that always answers dark
records `settings_light.png` dark. Either way a committed image stops matching.
Neither would be caught by a baseline recorded with `darkTheme = true` written
out by hand, which is what every other dark baseline in this repository is and
is exactly why this step was given a test id of its own.

### 3.13 ML (TC-ML), phase 2b — v1.1 (ADR-0042)

| ID | Case | v1 |
|---|---|---|
| TC-ML-01 | Fake port low confidence → rules result kept | v1.1 |
| TC-ML-02 | Port timeout → rules result kept within 200 ms | v1.1 |
| TC-ML-03 | Real model loads from assets and classifies 100 messages < 5 s on device | v1.1 |

### 3.14 Corpus reader (TC-COR) — unit

`CorpusCsv` is shared by the committed synthetic corpus and by the real corpus `accuracyTest` reads from a path. A second, slightly different reader is how an accuracy figure ends up measuring the reader instead of the classifier.

| ID | Req | Input | Expectation | Auto |
|---|---|---|---|---|
| TC-COR-01 | corpus | the four documented columns | address, body, category and OTP parsed; a blank OTP is null | ✓ |
| TC-COR-02 | corpus | a quoted body holding a comma and a newline | one row, body intact — the shape `anonymise.py` emits | ✓ |
| TC-COR-03 | corpus | a doubled quote inside a quoted field | one literal quote | ✓ |
| TC-COR-04 | corpus | two data rows | numbered 2 and 3, as a spreadsheet shows them | ✓ |
| TC-COR-05 | corpus | a category outside the three | error names the row number and **not** the body | ✓ |
| TC-COR-06 | corpus | a corpus at a file path | reads the same as from a resource | ✓ |

### 3.15 Accuracy report (TC-ACC) — unit

The real corpus lives outside git, so what is tested in the ordinary suite is the measuring instrument: the arithmetic, the breakdowns and the privacy of the output. A corpus with a known number of deliberate mistakes stands in for it, which is why TC-CL-16 needs a corpus to get a *number*, not to know the instrument works.

| ID | Req | Input | Expectation | Auto |
|---|---|---|---|---|
| TC-ACC-01 | corpus | 5 rows, 1 unclassifiable | 4/5 correct, accuracy 0.8 | ✓ |
| TC-ACC-02 | corpus | accuracy exactly 0.8, and 0.75 | 0.8 meets the gate (it is ≥), 0.75 does not | ✓ |
| TC-ACC-03 | corpus | one mismatch | reported by row number, sender **kind**, expected, actual and reason | ✓ |
| TC-ACC-04 | NFR-2 | the printed report | contains no message body, no address and no extracted code; still names the row | ✓ |
| TC-ACC-05 | corpus | mixed categories | confusion matrix counts labelled against classified | ✓ |
| TC-ACC-06 | corpus | rows decided by different signals | per-reason breakdown shows which signal is failing | ✓ |
| TC-ACC-07 | FR-S4 | an OTP row and a false positive | OTP counted separately from category accuracy | ✓ |

### 3.16 Message actions (TC-FWD, TC-SEL, TC-DET, TC-CONT) — step 1.7

| ID | Case | v1 |
|---|---|---|
| TC-FWD-01 | Forward a message: the composer opens with the body, no recipient, and the original thread is unchanged | ✓ |
| TC-FWD-02 | Copy a message puts exactly its body on the clipboard; a message holding an OTP is marked sensitive (Android 13+) | ✓ |
| TC-SEL-01 | Select three conversations, delete: all three go, one undo restores all three | ✓ |
| TC-SEL-02 | Select several messages in a thread, mark read: unread count drops by that many | ✓ |
| TC-SEL-03 | Mark everything read clears every unread count, including muted and archived threads | ✓ |
| TC-SEL-04 | Leaving selection mode (back) deselects rather than leaving the screen | ✓ |
| TC-SEL-05 | The selection menu's scope headers say how many conversations they act on: the singular at one, "These 3 conversations" at three, and a sender line that pluralises **without** a count. Step **2.37**, `SelectionScopeTest` | ✓ |
| TC-DET-01 | Message details show sent time, received time, SIM and delivery status; a message with no delivery report says so rather than showing a blank | ✓ |
| TC-DET-02 | A **sent** message's details name the recipient as the recipient, not as "From" (step 2.36, ADR-0060) | ✓ |
| TC-CONT-01 | "Add to contacts" on an unsaved number opens the contacts app pre-filled; returning shows the new name without a restart (the contacts observer invalidates the cache) | ✓ |
| TC-CONT-02 | "Add to contacts" is not offered for a sender with no digits (`AX-HDFCBK-T` cannot be a contact) | ✓ |
| TC-CONT-03 | "Add to contacts" on the **inbox row** (selected, from the selection menu) saves an unsaved number without opening the thread; a saved one is offered "Open contact" -- FR-M17's inbox half, restored in step 2.43; a sender with no digits is offered neither, nor is a selection of two or more | ✓ |
| TC-CONT-04 | New message addresses a message to a **chosen contact** as well as to a typed number, and degrades rather than breaks when contacts access is refused -- FR-M7, step 2.44 | ✓ |

**TC-CONT-04 runs from step 2.44**: `PhoneLookupContactRepositoryTest` (the picked row, separators, refusal),
`ComposeViewModelTest`, `ComposeScreenTest` and `ComposeRouteTest` (what is launched and what comes back, on a
stand-in activity registry). Twelve mutations, one at a time over both modules' unit tests, were all killed:
separators kept; a blank number accepted; a refused read thrown; failure not said; number not put in the box;
typing not clearing the message; the icon dead; the message never drawn; a contact picked instead of a number;
the result dropped; a missing picker not said; a missing picker crashing. **No real picker was run**: that the
system grants the read with `READ_CONTACTS` refused is the platform's documented behaviour, not something CI shows.

**TC-SEL-05 and TC-UI-17 look like one finding and are two** (step 2.37). The brief asked
whether the root cause was shared before the tests were written, and it is not:

- The **conversation** overflow drew its sender header on `organise != null` — the predicate for
  the group *above* it. That got the header wrong in both directions: present over nothing when a
  thread had pin and archive but nothing to do to its sender, and absent over Block when a thread
  had the reverse. The second direction was recorded as correct by an existing assertion in
  `ConversationOrganiseTest`, which step 2.37 corrected.
- The **inbox** selection menu never passed its `count` down to the menu, so both of its scope
  headers were fixed singulars while the selection is N conversations. The bar's own title
  already pluralised, three lines above, which is why nobody saw it: you have to open the menu
  with more than one row selected.

Neither fix touches the other's code, and the mutants confirm it rather than the reading alone:
restoring the old predicate fails two tests in `ScopeHeaderTest` and none in `SelectionScopeTest`;
restoring the fixed singulars fails three in `SelectionScopeTest` and none in `ScopeHeaderTest`.
What *was* shared is pure duplication — `conversation_scope_*` and `inbox_scope_*` were verbatim
copies, and `ScopeHeader` itself was a private composable written out twice, character for
character. All three now live once in `core:designsystem`.

**The sender plural deliberately carries no number.** The selection counts conversations, and two
selected threads can share a sender, so "All messages from these 2 senders" would be a number the
app cannot back up. The plural changes the wording and leaves the count out.

**No baseline moved**, and that was checked rather than assumed: `verifyRoborazziDebug` passes
untouched on both modules, because every committed baseline has these menus closed — the same
property 1.7c recorded about `DropdownMenu` being its own window.

**TC-SEL-01, TC-SEL-02 and TC-SEL-04 run from step 1.7d**, and the one thing
worth saying before the table is that **TC-SEL-02 cannot be asserted as
written**. It reads "unread count drops by that many", and there is no unread
count anywhere in this app: `Conversation.isRead` and `Message.isRead` are
Booleans (docs/03 §3.1), and a badge that counts is 2.1's label table at the
earliest. So what 1.7d asserts is the write the test is really about -- that
exactly the selected messages are marked read, in one call, and nothing else is
-- and the wording stays here as a reminder that the count it names is still
owed. The same honesty applies to TC-SEL-03: §7.2 row 1.7d-a carried (until step 2.5b, when it became row 2.5-b) its muted and
archived half until 2.5 brings those features.

| Where | What it holds |
|---|---|
| `TelephonyMessageRepositoryBulkActionsTest` (`:core:data`) | What a bulk write really touches: the refs split by table and each table asked once, `IN (?, ?)` built to match, the MMS delete sent to `content://mms` and not the union view, SMS setting `read` **and** `seen` where MMS sets only `read`, both filtered on `read = 0` so a no-op update cannot notify the observer, and an empty list writing nothing at all -- `IN ()` is a syntax error, not an empty match, asserted in **all four** places the repository's split can produce one (delete and mark-read, against each data source) |
| `DeleteMessagesTest`, `MarkReadTest`, `MarkAllReadTest` (`:core:domain`) | Which of the three touches notifications and which does not: `MarkAllRead` cancels every incoming one in a `finally`, `MarkRead` cancels nothing (it is about some of a thread's messages, so clearing the badge would lie about the rest), and the two list-taking ones return early rather than writing an empty list |
| `InboxViewModelTest`, `InboxSelectionTest` (`:feature:inbox`) | One undo for a whole selection: every chosen thread hidden at once, all of them deleted when the window runs out, all kept when Undo is tapped -- and the sparing rule, where a message arriving in one selected thread takes **that** thread out of the pending set immediately and leaves the others to be deleted |
| `MessageSelectionTest` (`:feature:conversation`) | The same window inside a thread, with no sparing rule because nothing arrives *into* a message: toggle, clear, the ten seconds, undo, a second delete superseding the first, and a failed write swallowed rather than crashing after the gesture is over |
| `ConversationSelectionTest`, `InboxScreenTest` | The gestures and the two bars: long press starts a selection, a tap extends it only once one is live and otherwise opens the message menu, the last deselection ends selection mode, back leaves the selection (TC-SEL-04), and the selection bar offering **neither** Forward nor Archive |
| `ConversationActionsTest` | The other half of the gesture swap, asserted in the file that owns the menu: a long press offers no menu at all |
| `SystemNotifierSendFailedTest` (`:core:notifications`) | That *Mark everything read* takes the conversation notifications down and leaves a **send failure** standing: the two kinds share an id space and `cancelAll()` would clear both, taking away the only thing telling the user a message of theirs never went |
| `InboxScreenshotTest`, `ConversationScreenshotTest` | TC-UI-08, each screen in selection mode |

Three things about those tests are there to stop them passing for the wrong
reason.

- **Back is asserted as a pair of cases per screen, and both read
  `isFinishing`.** `BackHandler(enabled = state.isSelecting)` has two ways to
  be wrong and one case cannot see both: "back clears the selection" still
  passes with the handler enabled unconditionally, and "back leaves the screen"
  still passes with it never enabled. Only the pair pins the condition. Both
  look at the activity rather than only at what is drawn, because TC-SEL-04's
  claim is *rather than leaving the screen* -- a screen that cleared the
  selection and also closed would satisfy any assertion made on the bar alone.
  These cases need `createAndroidComposeRule<ComponentActivity>()`, not
  `createComposeRule()`: the handler registers on the activity's
  `OnBackPressedDispatcher`, and without the activity there is nothing to
  dispatch to or to ask whether it is finishing.
- **The menu is asserted on its items, never on `ConversationTestTags.MENU`.**
  That tag is the *bar's* overflow button, which is on screen whenever the
  thread's own bar is -- so "the menu opened" written against it passes however
  the gesture behaved, and "the menu did not open" passes in selection mode for
  the unrelated reason that the whole bar has been replaced. Both directions
  were written that way first and both passed; the case that found it was a
  third one, in `ConversationActionsTest`, that failed because it expected the
  absence. The assertions name `copy(kind, id)` and `details(kind, id)`
  instead, which exist only while a bubble's menu is open.
- **The pending set is asserted through what is drawn, not only through the
  fake.** A delete that left the rows on screen would be caught, but so would
  the opposite mistake: `FakeMessageRepository.deleteConversation` also removes
  the thread from the list it serves, so a test cannot pass with the rows merely
  hidden by the undo state while nothing was ever written (1.6c's rule, and the
  reason that fake does two things).

1.7d's mutation run, in full, because its result is the most useful thing this
step produced: **50 mutations applied, 0 rejected, 39 caught, 11 survived.**
The eleven fell into five groups.

1. **A named test case with nothing behind it.** `BackHandler(enabled = false)`
   survived in `ConversationScreen`, and the table above already claimed
   TC-SEL-04. Reading why showed the gap was wider than the mutation: nothing
   in the repository tested a back press at all, so the inbox's identical
   handler was equally unasserted -- it was simply never mutated, and would
   have survived too. A doc that claims coverage it does not have is worse than
   a gap, because it is the reason nobody looks. Closed with the pair of cases
   described above, in `ConversationSelectionTest` **and** `InboxScreenTest`,
   the inbox's half on the strength of the reading rather than of a mutant.
2. **A method with no test at all.** Both mutations of
   `SystemNotifier.cancelAllIncoming` survived -- dropping the `tag == null`
   filter, so send failures are cancelled too, and dropping the cancel itself.
   `MarkAllReadTest` asserts that the use case *calls* it (`FakeNotifier`
   counts), which says nothing about what the real notifier then does. Now
   tested in `SystemNotifierSendFailedTest`, in that file rather than
   `SystemNotifierTest` because the claim is about the seam between the two
   notification kinds. Dropping the cancel is caught. **Dropping the filter is
   not, and chasing that is what produced this step's best finding**: the
   comment on `cancelAllIncoming` credited the filter with keeping send
   failures standing, and it does no such thing. `NotificationManager.cancel`
   with an id alone means `cancel(null, id)` and cannot reach a notification
   posted under a tag, so the protection is the **tag** on
   `notifySendFailed`. The filter is a readability no-op. It stays, the
   comment is corrected to say which line actually protects what, and `N1` is
   recorded here as an equivalent mutant rather than dressed up as covered --
   no test can distinguish it, because there is no behaviour to distinguish.
3. **A filter asserted on one of the two tables.** Deleting the MMS
   `read = 0` filter survived while the SMS one was caught: the row above
   claimed "both filtered on `read = 0`" and only one was. Separate statements
   against separate uris need separate assertions. The same run showed
   `markAllRead`'s sweep could be keyed on `seen` instead of `read` with every
   test still green; the case that separates them is a row that is **read but
   unseen**, which the `sms()` helper could not express because it set `seen`
   from `read`.
4. **Five guards against states the UI cannot reach**, and they split two ways.
   `MessageSelection.deleteSelected` and `InboxViewModel.startDelete` keep
   theirs, because an empty delete there would `cancel()` a window already open
   and clear the pending set -- a delete still waiting out its undo would
   quietly never happen, which is now asserted on both screens.
   `markSelectedRead` and `onMarkSelectedRead` **lost** theirs: an empty list
   reaches `MarkRead`, which drops it, and an empty `forEach` is an empty
   `forEach`, so both guards were branches no test could reach. The asymmetry
   is commented in both files so it does not grow back. The eleventh,
   `onMarkEverythingRead` leaving the selection standing, is reachable only
   from the ViewModel and is asserted there.
5. **One that the run could not have caught, because of how the run was
   driven.** Replacing the selected row's `if (isSelected)` tint with
   `if (false)` survived `:feature:conversation:testDebugUnitTest`, which is
   the target every conversation-screen mutation was scored against -- and
   that task *runs* the Roborazzi cases while comparing them to nothing.
   `verifyRoborazziDebug` is what compares, and it was outside the driver's
   target for every mutation. So this is a statement about the harness and not
   about the screen: the tint is covered, by `conversation_selection`, and
   `a selected message says it is selected` covers the half a baseline cannot
   (the `selected` semantics a screen reader reads). Confirmed by applying the
   mutation and running `verifyRoborazziDebug` on its own rather than left as
   an inference; the next driver should score screen mutations against
   `test verifyRoborazziDebug`, not `test`.

**The mutations were then re-applied against the new tests, because a green
suite is not evidence that it catches anything.** Fourteen in that second run:
the eleven survivors, re-scored (`C13` against `verifyRoborazziDebug` this
time), plus the inbox's own `BackHandler` and both screens' `enabled = true`
direction, which the first run never tried. **11 caught, 1 survived, 0
rejected, and 2 reported no anchor** -- those two being `C3` and `I9`, whose
guards no longer exist, which is the confirmation that they were deleted rather
than merely commented. The one survivor is `N1`, for the reason above. Both
`enabled = true` mutants died, so the pairing described earlier is doing the
job claimed for it and not half of it.

**Then the claims in this section were audited against the test names behind
them, mechanically, and that found a second false claim.** The method was to
match each assertion this section makes to a test method by name rather than
to re-read the prose -- because the prose is what was wrong the first time.
Thirteen named test classes all exist. Of twenty-five specific claims, three
apparent misses were artefacts of the audit itself (the screenshot cases are
`conversationInSelectionMode()` and `inboxInSelectionMode()`, camelCase rather
than backticked, and `MarkAllRead`'s `finally` is covered under a
differently-worded name). The fourth was real, and it is the same species as
TC-SEL-04: the row above credited this file with "an empty list writing
nothing at all", and docs/06 said "both halves are asserted", when the data
layer has **four** such guards -- delete and mark-read, in each data source,
because `TelephonyMessageRepository` splits a selection by kind and hands the
other source an empty list -- and exactly one was asserted. The unasserted
three included the one reached most often, since almost every real selection
is text only. All four are now asserted and all four mutants die (`G1`-`G4`,
4 applied, 4 caught). **Twice in one step a docs claim about coverage was
false in a way only a mechanical check caught, and both times the prose was
written by whoever wrote the tests.** That is the argument for the audit being
part of the step and not a flourish: §5's gate cannot see a claim that no test
was ever written for.

**The audit's third finding was a claim in docs/06 rather than in this
section, and closing it meant deleting production code.** §1.7d said the
inbox's one-item delete menu was replaced by selection mode "and
`InboxEvent.DeleteConversation` is deleted with it". The menu was; the event
was not, nor its branch in `InboxRoute`, nor `InboxViewModel.onDelete`. Nothing
in the app emitted the event: the only things reaching that code were the dead
`when` branch and ten call sites in `InboxViewModelTest`. That is the shape
worth naming -- **production API that only its own tests keep alive, which no
coverage figure can show as dead** -- and it is why the audit matched claims to
test names in both directions rather than only looking for claims with no test.

All three are deleted, and the ten tests now delete a row the way the screen
does, by selecting it. **The rewiring was the risk, not the deletion**, since
tests moved onto a different entry point can keep passing while testing less:
`onDelete` took its undo baseline as an argument and `onDeleteSelected` reads
it off the rows on screen, so a test whose rows had not loaded would silently
get `Long.MAX_VALUE` for every thread and never exercise sparing at all. So
seven mutants on the shared path were scored **before** the rewiring and the
same seven after:

| | What it breaks | Before | After |
|---|---|---|---|
| `P1` | the empty-delete guard that protects an open window | caught | caught |
| `P2` | a thread already spared is spared again | survived | survived |
| `P3` | the same message counts as an arrival | caught | caught |
| `P4` | a second gesture no longer commits the first | caught | caught |
| `P5` | a spared thread is deleted anyway | caught | caught |
| `P6` | a thread off screen gets a baseline anything beats | survived | **caught** |
| `P7` | a spared row does not come back until the window ends | caught | caught |

**Nothing went from caught to survived**, which is the only evidence that the
rewiring kept the tests' teeth. The two that survived the first run are
different from each other:

- **`P6` is now caught, and the first attempt at catching it did not.** The
  `?: Long.MAX_VALUE` fallback is for a selected thread that is no longer on
  screen -- a real state, because the inbox re-emits for every provider change,
  so a row can vanish between the long press and the tap on Delete. The first
  test selected a thread, removed it from the rows and asserted the delete went
  through; it passed, and the mutant survived it, because with the thread
  absent from every later emission `hasNewerMessage` finds no row of that
  thread and returns false under **either** baseline. The test was asserting an
  outcome both versions produce. It now has the thread come back mid-window,
  which is the only emission that tells `Long.MAX_VALUE` from `0` apart, and
  the mutant dies. A green test is not evidence until the mutant is re-applied
  to it -- this section says that twice already, and this is the third time it
  was the author who needed telling.
- **`P2` is an equivalent mutant and stays.** Dropping `threadId !in spared`
  lets an already-spared thread be spared a second time, and both halves of
  that are idempotent: `spared += threadId` on a set it is already in changes
  nothing, and `pending.value - threadId` on a value it has already been
  removed from changes nothing. There is no observable difference to assert, so
  the guard is a short-circuit rather than a protection -- the same verdict, for
  the same reason, as `N1`'s tag filter.

Nothing is left recorded as an accepted survivor except `N1` and `P2`, neither
of which is a gap. That is a different outcome from 1.7a, which accepted one for want of a
throwing cursor: of this step's eleven, nine are now caught by a test that was
watched failing against the mutant, two were dead code and are gone, and one
has no behaviour to catch.

**TC-DET-01 and TC-FWD-02 run from step 1.7a**, across four modules, because
what a bubble's long press offers is two unrelated claims that happen to share a
menu: what the provider knows about a message, and what ends up on the
clipboard.

| Where | What it holds |
|---|---|
| `TelephonyMessageRepositorySentAtTest` (`:core:data`) | The second date column: that `date` and `date_sent` come back as *different* values and not each other's, that a null and a 0 both read as "nothing" rather than as 1 January 1970, and that the MMS half is in **seconds** like its neighbour |
| `MessageDetailsTest` (`:feature:conversation`) | Which fact goes on which line and which of them is missing: the two times by direction, the four states a SIM can be in, and a received message having no delivery report whatever its `status` column holds |
| `SensitiveBodyTest` (`:core:domain`) | That "is this a one-time code" is `OtpExtractor`'s question and not a second one -- an amount is the case that separates the two |
| `SensitiveClipboardTest` (`:core:designsystem`) | The clipboard write itself, against a real `ClipboardManager`: exactly the text and nothing with it, no label, the flag set when it should be, and **the API-33 guard**, which is why this test chooses the level it runs at |
| `ConversationActionsTest` (`:feature:conversation`) | The two of them through the screen: the long press, the menu, what reaches the clipboard, and the five lines of the dialog |
| `ConversationScreenshotTest` | TC-UI-06, the dialog in light, in dark and at font scale 2.0 |

Three things about those tests are there to stop them passing for the wrong
reason.

- **Both times are asserted together, never one of them.** Either column holds
  a plausible moment, so a test that checked only `sentAt` would pass just as
  well with the two swapped -- which is the one mistake this screen can make
  that nobody looking at it could see.
- **The clipboard guard is tested at its own layer.** `ConversationActionsTest`
  runs at one API level and can see that an OTP is flagged and a plain message
  is not; whether the version check exists at all is only visible from a test
  that chooses the level, which is 1.6a's lesson about a guard applied below and
  repeated above.
- **`MessageBubble` clears its own semantics**, so a bubble's words are only
  findable with `useUnmergedTree = true`. The dialog's are not: it is the one
  place in this screen where a word in the merged tree is the dialog's line and
  not the bubble's, and the "Delivered" assertion depends on exactly that.

The four-state SIM is worth naming, because two of the states look like one
absence and are not. `NotRecorded` is no `sub_id` on the row, which is every row
on a single-SIM phone (`sub_id` is -1, docs/04 §2) and every row written before
1.4d. `Gone` is a `sub_id` no SIM in the phone answers to -- the SIM has been
taken out. `Unknown` is a `sub_id` with no SIM list to check it against, which is
what a refused `READ_PHONE_STATE` looks like (`SimRepository` reports it as an
empty list and never as an error), and saying "no longer in this phone" for it
would be inventing a SIM that may well still be in the tray.

What `FakeTelephonyProvider` needed for this step: **nothing**. It has served a
projection a test's rows do not carry since 1.2a -- a missing column comes back
null, which is exactly the case `date_sent` needed. What it cannot say is
whether Indian carriers populate the column at all, which is §7.2's row 1.7a-a.

1.7a's one mutation survivor, for the record: **the `isNull` check in
`TelephonySmsDataSource.sentAtOf`**. `Cursor.getLong` on a null column returns 0
on every cursor CI can produce, and the `takeIf { it > 0 }` beside it already
turns 0 into null, so deleting the check changes no answer. What it protects is
the case the platform declines to promise -- `getLong`'s result on a null is
documented as implementation-defined -- on exactly the rows this feature is
about, the ones with no `date_sent`. Reaching it needs a cursor written to
throw, and so a mode in `FakeTelephonyProvider` that exists for one assertion.
Left in and recorded, the way 1.6c left its `CancellationException` rethrow.

**TC-CONT-01 and TC-CONT-02 run from step 1.7c**, across five modules, because
"add an unsaved number to contacts, or open the existing contact" is four
claims that live at four different heights: who may be offered it, which of the
two it is, what intent that becomes, and whether the name comes back without a
restart.

| Where | What it holds |
|---|---|
| `PhoneLookupContactRepositoryTest` (`:core:data`) | The lookup uri read out of the same `PhoneLookup` row as the name, built from `CONTACT_ID` and `LOOKUP_KEY`; a contact the provider gives no key for; and **the whole of TC-CONT-01's second half** -- a cached miss replaced by a saved contact, with its uri, after the contacts observer fires |
| `ContactTargetingTest` (`:core:domain`) | Who may be offered the action and which of the two it is: a DLT header, a header *with digits in it*, a bare brand, a short code, a group, forty messages from one person, a contact with no uri |
| `ContactsAppTest` (`:core:designsystem`) | The intent itself -- action, MIME type, data uri, the number extra, no `NEW_TASK` -- and that a phone with no contacts app is survived |
| `ObserveInboxTest`, `ObserveConversationTest` (`:core:domain`) | That a row and an open thread both carry the answer, from the one shared function |
| `InboxScreenTest` (`:feature:inbox`) | The row's long-press menu: which wording is drawn, that the other is not, that a DLT sender gets neither, and that tapping it starts that intent |
| `ConversationContactsTest` (`:feature:conversation`) | The same for the thread's sender overflow, plus the two things sharing a menu with 1.6d's Block changes: that the menu now opens for *either* action, and that Block one row below is not what a tap hits. Its own class, the way `ConversationActionsTest` is: adding these to `ConversationScreenTest` pushed it past detekt's `LargeClass` |

Four things about those tests are there to stop them passing for the wrong
reason.

- **Each state has a test tag of its own, and every test asserts the absence of
  the other.** One tag would let "offer Add for a contact that already exists"
  pass, and that mutation is the requirement: FR-M17 is two actions, and a menu
  that offers the wrong one is wrong before the user taps it.
- **The sender-kind guard is tested by calling `contactTargetFor` directly.**
  From a screen all three reasons for no menu item look identical -- not a
  number, nobody to be about, no uri -- so a screen test cannot tell which one
  deleting the guard broke. This is 1.6a's lesson again, and the case that makes
  it concrete is `VM-HDFC1-S`: a DLT header whose brand contains digits, which
  the cheap `any(Char::isDigit)` pre-filter inside `PhoneLookupContactRepository`
  lets through and `SenderParser` does not.
- **The intent is asserted and never launched for real.** What is this app's is
  the action, the type, the data uri and the extras. Whether a contacts app
  pre-fills its form from them is that app's contract with the platform, and
  §7.2 carries the row.
- **There is no baseline of either menu, and that is a finding rather than an
  omission.** Both of this step's controls live inside a menu that is closed in
  every existing baseline, so nothing drawn changed and `verifyRoborazziDebug`
  passes untouched -- which is correct and also means a screenshot test can say
  nothing about this step unless the menu is opened for it. Opening one was
  tried and abandoned, through three failures worth recording so the next person
  does not repeat them. (1) `onNode(isPopup()).captureRoboImage` captures
  **nothing**: a `DropdownMenu` is a window of its own and Robolectric does not
  composite it into a node capture, so the first recording was the list *behind*
  the menu and the conversation's was a 1.7 kB crop of the app bar -- found by
  looking at the images, not by a test failing, which is the trap 1.7a hit with
  the font-scale dialog. (2) `captureScreenRoboImage` does capture every window
  and shows the real menu, but needs a `waitForIdle` between the gesture and the
  capture, because every assertion in a screen test syncs the composition and a
  capture does not. (3) Even then the image is **not reproducible**: the ripple
  a press leaves is a platform `RippleDrawable` on the system clock rather than
  Compose's, and advancing both clocks -- and idling Robolectric's main looper
  for five seconds -- still leaves `record` and `verify` disagreeing by a ring
  across the row or a dot on the overflow button. A baseline that the next run
  fails is worse than none, and loosening the comparison threshold to absorb it
  would weaken every other baseline in the repository. What the menus are held
  to instead is `InboxScreenTest` and `ConversationScreenTest`, which assert the
  wording drawn, the wording *not* drawn, and the intent each one sends.

What `FakeContactsProvider` needed for this step: **four columns instead of
two**, and a `SavedContact` row in place of a name-and-photo pair, so that a
test can be a provider that answers with a name and no lookup key. Nothing
about matching changed -- it still keys on the exact filter term, for ADR-0010's
reason.

**1.7c's two mutation survivors, for the record.** Neither is left standing.
The first was a `?: return null` on the contact's lookup key, which could not
change an answer because `Contacts.getLookupUri` already returns null for a null
or empty one -- deleted rather than tested, the way 1.6c deleted
`PendingDelete.lastMessageAt`. The second was **`ConversationViewModel` dropping
`contactTarget` between the use case and the state**, and it is the more useful
find: the domain test asserts the field on the `ConversationDetail` and the
screen test is handed a state that already carries it, so the single line
joining them was asserted by nobody and a mutation of it is a feature that is
dead in the app with the whole suite green. `ConversationViewModelTest` covers
it now. The inbox has no such hole -- `InboxViewModel` passes whole summaries
through without copying fields out of them -- which is worth knowing before the
next step adds a field to either state.

**What the contacts observer does and does not prove in CI.** TC-CONT-01 says
the new name shows "without a restart", and that is asserted at the repository:
a miss is cached, `notifyChange` fires, and the next lookup answers with the
contact. What CI cannot show is the *round trip* -- a real contacts app writing
a real contact, and the real provider notifying this process. That is §7.2's
row 1.7c-a, and it is the only part of this step with no CI answer.

**TC-OTPUI-01 above was not implemented by 1.7a; step 2.3a implemented it (§3.11, "Step 2.3a").** It was
2.3's row -- the OTP chip needs the label store 2.1 brings -- and the only part
of it that exists today is the clipboard helper this step wrote, which was put
in `core:designsystem` for that reason: when the chip arrives it copies through
the same function and inherits the same flag.

**TC-FWD-01 runs from step 1.7b**, across three modules, because its one
sentence makes three claims and they are not decided in the same place. The
composer's two arguments are the graph's; the menu item and what it does *not*
do are the screen's; and what a forwarded message does to the thread it came
from is the provider's.

| Where | What it holds |
|---|---|
| `ForwardRouteTest` (`:app`) | What the composer is opened with: **exactly** the body, and **no recipient**. Those two claims are the two arguments of `Compose.forwarding` (ADR-0011), so this is the layer that decides them and the layer the test calls |
| `ConversationForwardTest` (`:feature:conversation`) | The menu item: that it reports the message the menu was opened on, that it closes the menu, that it **sends nothing, drafts nothing, retries nothing and fetches nothing**, and the four content cases the MMS scope decision turns on |
| `TelephonyMessageRepositoryForwardTest` (`:core:data`) | The provider half of "the original thread is unchanged": the forwarded row names no `thread_id`, so the provider threads it on **who it is going to**; and no `update` or `delete` reaches the thread it came from, so nothing there is marked or re-dated |

Four things about those tests are there to stop them passing for the wrong
reason.

- **The body is asserted by equality, never by `contains`.** `Fwd: `, a quote
  marker, a `From:` line and a trailing timestamp all pass a looser assertion,
  and each of them is a word the user did not write in a message about to go out
  under their name -- on a channel billed per 160 characters. One test also
  forwards a body with leading spaces and newlines in it and asserts them back
  unchanged, because `trim()` is the tidy-looking version of the same mistake.
- **"No recipient" is asserted twice, in two shapes:** that the route's address
  is null, and that the sender's number is not in the *body* either. The second
  is what a "From: +91…" line would be -- the recipient smuggled in as text.
- **The absences are asserted together.** "Unchanged" is a claim about every
  event this screen has, not about the one that is easiest to break, so the test
  wires all four of them to one list and asserts the list is empty. `onSend` is
  the sharp one: it would put a new row in the thread the user was reading,
  which is exactly the row TC-FWD-01 forbids.
- **A forward back to the original sender is tested, and it is allowed.** It is
  the case that looks like a violation and is not: what TC-FWD-01 forbids is the
  app pre-filling that recipient, not the user choosing them, and when they do
  the message belongs in that thread because the address says so. The opposite
  -- special-casing it -- is a plausible wrong reading of the requirement, so
  there is a test holding the right one.

The MMS scope decision (docs/06 §1.7b) is four cases on the screen, and they are
four tests rather than one parameterised one because the interesting one is the
third:

1. An SMS with a body is offered Forward.
2. A text-only MMS is too. `canBeForwarded` tests the content, not the table.
3. A photo **with a caption** is not -- forwarding the caption would send half
   the message with nothing saying so.
4. A message still at the carrier is not, and the test says *why*: a waiting row
   has an empty body by construction, so the empty-body clause already answers
   it and no clause of its own exists to be deleted.

Case 1's negative also has a check nobody should have to think about twice: when
Forward is absent, the test asserts Details is still **there**, so the absence is
the guard and not a bubble that ignored the gesture.

What `FakeTelephonyProvider` needed for this step: **nothing**, for the second
step running. It already threads an inserted SMS on its address exactly as the
provider does, which is the whole of what makes the recipient claim assertable,
and it already records every `update` and `delete`, which is the whole of what
makes the absence claim assertable.

1.7b's mutation survivors, for the record: **three, and they are one finding.** Nothing
in this repository launches a navigation graph or a route, so the graph's
`onForward` doing nothing, its call site bypassing `Compose.forwarding`, and
`ConversationRoute` dropping the callback all survive. Every mutation *inside*
`Compose.forwarding` is caught, which is the argument for having named it: what
is uncovered is which arguments the one call site passes, not what they mean. It
is true of every wiring line in `SmsOrganizerNavHost` and not only this step's,
and §7.2 row 1.7b-a is where a phone answers it in one tap. A fourth survivor is
gone rather than recorded: `body.isNotBlank()` against `isNotEmpty()` changed no
answer any test could see until the whitespace case above was written, and that
is the one real hole this run found.

### 3.17 Organise (TC-ARCH, TC-PIN, TC-MUTE) — step 2.5

| ID | Case | v1 |
|---|---|---|
| TC-ARCH-01 | Archive a conversation: it leaves the inbox, appears in Archived, survives a restart | ✓ |
| TC-ARCH-02 | **A new message in an archived thread un-archives it and notifies.** An archive that silently swallows messages is indistinguishable from losing them (NFR-3) | ✓ |
| TC-ARCH-03 | Swipe to archive shows an undo that puts it back where it was | ✓ |
| TC-ARCH-04 | A new waiting MMS in an archived thread brings it back to the inbox (no notification until it downloads, ADR-0043) | ✓ |
| TC-ARCH-05 | **Importing a received message into an archived conversation brings it back**, silently, once per thread; a sent message, a duplicate and a blocked sender's message do not; a store that cannot be written still imports and reports (ADR-0050) | ✓ |
| TC-PIN-01 | Pinned threads sort above the rest, newest-first among themselves, in every tab | ✓ |
| TC-PIN-02 | Pinning survives a restart and an app update | ✓ |
| TC-MUTE-01 | A muted conversation produces no notification and no sound, and still counts its unread messages | ✓ |
| TC-MUTE-02 | Muting a conversation does not mute the sender's other threads; blocking the sender is a different thing (FR-M12) | ✓ |

#### Step 2.5a, pin and archive (TC-ARCH-01..03, TC-PIN-01..02; FR-M15, FR-M16, ADR-0022)

**Tests:** `ObserveOrganisedTest` (what the inbox and the folder show, and in what order),
`ArrivalUnarchivesTest` (both arrival paths, order, failure injection, blocked, redelivery; a
waiting MMS push un-archives without notifying: TC-ARCH-04, red before the fix),
`PinArchiveUseCasesTest`, `AutoCleanTest` (pins), `DeleteConversationTest`,
`ObserveConversationTest`, `RoomConversationMetaUnencryptedTest` (19, on **unencrypted** Room),
`InboxOrganiseTest` / `ArchivedViewModelTest` (ViewModels), `InboxOrganiseScreenTest` /
`ArchivedScreenTest` / `ConversationOrganiseTest` (screens), `InboxRouteOrganiseTest` /
`ConversationRouteOrganiseTest` (a tap through the real route, ViewModel and use cases to a write),
`OrganiseFlowTest` (real classifier, Room, `ProcessIncomingSms`, `ObserveInbox`).

**Evidence (docs/10 §4.6): 75 mutants (three re-anchored after a compile rejection, a formatter move and a fix), ids belong to this table.** 71 killed, 4 recorded below (S14+S15 also run together: killed). A mutant was
counted only if its test was green on unmutated code in the same run. **Every fail-open guard had
its failure injected**: an un-archive write that throws (the notification and `markSeen` still happen),
an unreadable pin store (auto-clean deletes nothing; the inbox shows everything), a database that
cannot be read (`observeOrganised` empty and reported), a meta store that cannot be written during
a delete (reported, the delete stands). **Reverse directions of two-sided rules:** archived leaves the
inbox *and* a non-archived thread is not in the folder; pinned first *and* the rest keep their order;
an arrival un-archives *and* a blocked sender's does not *and* a redelivery does not; a pin is on its
row *and* not on its neighbour; a pin for auto-clean keeps *and* an unpin releases; archive keeps the
pin *and* pin keeps the archive.

| Finding | Test that now covers it | Result |
|---|---|---|
| **A write for a pin must not replace the row**, which also holds the scan's category and its date | `pinning a conversation keeps its category...` (through the tabs, as the inbox reads it), `a label arriving after a pin does not undo it`, `OrganiseFlowTest`; R6 (no insert-before-update) killed, and the pin-without-category row 2.2's D1 anticipated is asserted to hide nobody | killed |
| **S4 survived, and writing its test found a real defect.** The swipe's `state.reset()` never brought a swiped row back: a failed archive would have left it dragged off screen. Now `snapTo(Settled)` | `swiping a row from the start asks to archive it` asserts the row is displayed at x = 0 afterwards, with a state that never removes it | killed (after the fix) |
| **S5 survived**: the pin test counted pins, and one pinned row beside one unpinned gives 1 either way | the test names the row each pin is in | killed |
| **R7 (batch too large) survived at 2,500 threads**: SQLite's variable limit is higher than that | 40,000 threads | killed |
| **The swipe background tinted every row at rest**: found by the *existing* baselines changing, before any test of mine could (all seven re-recorded files differed) | the background shows only while dragging; `inbox_light`/`dark`/... unchanged | fixed |
| **The selection bar crushed "1 selected" to three lines at 320 dp** with four action icons: found by the `inbox_selection` baseline | Mark read moved to the overflow (`MARK_SELECTED_READ` in the menu) | fixed |
| **R1 (un-archive touches every row)** is only visible as a re-emission to every watcher on every received message | `an arrival in a thread that is not archived writes nothing a watcher would see` | killed |

**Recorded limits and equivalents (each after its mutant was attempted):**
- **P24** `.distinct()` on the pinned lookup: only the number of ids asked, never the answer. Equivalent.
- **R12** the pin/archive write not in one transaction: a crash between the insert-if-absent and the
  UPDATE leaves rows with default flags, which are invisible, so the outcome is the same; the
  transaction is there for speed (40,000 inserts), which no test asserts. Limit.
- **S14 and S15** (the swipe background drawn at rest; the row losing its opaque surface) each survive
  alone because each hides the other: redundant guards of one behaviour, the A4/A5 shape of 2.3c. **The
  experiment that separates "redundant" from "uncovered": both applied at once fail 12 of the baselines**
  (every inbox and archived-folder one), so the behaviour is covered and only the mechanism is double.
  What no baseline sees is the opaque surface *mid-drag*; that is row 2.5-a.
- **Not tested, by construction:** `AppContainer` wiring is not exercised by any JVM test; a missing
  `organised` argument does not compile (no default), which is the evidence, and the rest is row 2.5-a.
  `SmsOrganizerNavHost`'s `Archived` destination and the overflow's way into it likewise.

#### Test-fake correction: `FakeTelephonyProvider` treated NULL as different from `''` (not SQL)

`FakeTelephonyProvider` evaluated `body != ''` as **true** for a row whose body is NULL; SQLite says a comparison with NULL is NULL, and NULL is not true. A test of any rule that depends on how a
missing value compares would have passed for the wrong rows. It now treats a comparison with NULL as not true, for every operator and for `IN`. `FakeTelephonyProviderNullSemanticsTest`
(5 cases) pins it, including the case that separates "NULL is read as empty" from "NULL matches nothing" (`!= 'x'` must still skip a NULL row). **Four mutants, all killed (F1-F4):** F1 NULL
read as `''` in a comparison, F2 the same inside `IN`, F3 the **original bug rebuilt** (a NULL is "not equal"), F4 NULL matches everything. All 365 `:core:data` tests pass with the corrected fake.
This is the second fake found to be more permissive than the platform it stands for (the first: Robolectric does not enforce a provider's permission on an observer registration, docs/08 §7).

**A guard in `markAllRead` was merged (#79) and reverted here.** It was `read = 0 AND body != ''`, written to spare empty-body placeholder rows another app was assumed to leave in the SMS table. A
read-only query on the owner's phone found **no empty-body SMS rows**, and the guard had a cost nobody had measured: a genuinely empty-bodied SMS row could no longer be marked read, leaving an unread
badge the user could not clear. `markAllRead` is the unconditional `read = 0` sweep again (docs/10 §4 rule 11).

#### Step 2.5b, mute and the unread count (TC-MUTE-01..02, TC-SEL-03; FR-M19, FR-S2, ADR-0023)

**Tests:** `ArrivalMuteTest` (both arrival paths, order, failure injection, blocked, redelivery, the
sender's other thread), `MuteConversationTest`, `ObserveOrganisedTest` (mute marks and counts on every
row, inbox and folder), `ObserveConversationTest`, `RoomConversationMetaUnencryptedTest` (mute added),
**`TelephonyUnreadCountTest`** (8, through a real `ContentResolver`), `InboxOrganiseTest` /
`InboxOrganiseScreenTest` / `InboxRouteOrganiseTest` (mute, the badge, the mark),
`ConversationOrganiseTest` / `ConversationRouteOrganiseTest`, `OrganiseFlowTest` (real classifier and
Room: silent across a restart; a second thread of the sender stays audible).

**Evidence (docs/10 §4.6): 39 mutants, ids belong to this table, 39 killed** (one, Q13, survived its
first run because `ObserveConversation` had no domain test of `isMuted`: the feature test covered it but
was not in that mutant's filter; one was added). **Every fail-open guard had its failure injected**: a mute
store that throws still notifies and reports `isMuted`, and reading it failing closed (Q3) or propagating
(Q5) is killed. **Reverse directions:** muted is silent *and* unmuted is not (Q1/Q2); a muted thread
is un-archived *and* still silent (Q6); a blocked sender never asks the mute; a mixed selection mutes
*and* an all-muted one unmutes (Q27/Q28); 99 shows whole *and* 100 shows 99+ (Q31); a count of 0 on an unread
thread draws the dot *and* a read thread draws nothing (Q30).

| Finding | Test that covers it | Result |
|---|---|---|
| **The count must be summed across the tables, not overwritten**: a thread holding unread SMS *and* unread MMS | `a thread with unread SMS and unread MMS counts both`; Q20 (overwrite) and Q22 (MMS dropped) | killed |
| **The count is one query per table, never per thread** | `it is one query per table, whatever the number of threads`: 40 threads, exactly two unread queries, neither naming a thread | covered |
| **Drafts and failed sends are not unread messages** | `only received messages are counted`; Q14/Q18 (sent box) killed | killed |
| **A muted message is marked seen but not read**: seen so the platform does not announce it, not read so it keeps its count | `a muted message is still classified and labelled, and marked seen but not read`; Q7 killed | killed |
| **An empty marks row added a gap to every row**: found by *the existing baselines changing* before any test of mine could | the marks row is only emitted when there is a mark; Q34 killed by the screenshot suite | fixed |
| **TC-SEL-03's other half** (muted and archived threads) | `marking everything read clears every count...`: muted and archived are this app's flags, not provider columns, so the one statement reaches every thread | covered; docs/07 row 1.7d-a became device row 2.5-b |

**Recorded limits:** none new. The count query's cost on a *large* real inbox (the shape is cheap; the
number is a phone's) and what a real `read` flag does on a message arriving mid-sweep are row 2.5-b.
`AppContainer` and `SmsOrganizerNavHost` wiring for `MuteConversation` is compile-checked (no default
argument) and otherwise a phone's.

### 3.18 Scheduled send (TC-SCHED) — step 2.6

| ID | Case | v1 |
|---|---|---|
| TC-SCHED-01 | A message scheduled for +2 min sends at that time and appears in the thread once, with the right SIM | ✓ |
| TC-SCHED-02 | **A scheduled message is not in `content://sms` before it fires**, so no other app reads it as sent | ✓ |
| TC-SCHED-03 | It survives a reboot: the alarm is re-armed from `BOOT_COMPLETED` | ✓ |
| TC-SCHED-04 | Cancelling before it fires removes it; editing changes body, time or SIM | ✓ |
| TC-SCHED-05 | A send that fails (no service) is shown as failed and can be retried, not silently dropped | ✓ |
| TC-SCHED-06 | **Overdue, both sides of the hour** (ADR-0024): a message found 59 minutes late is sent, one found 61 minutes late is `MISSED` and **never sent on its own**; exactly an hour sends | ✓ |
| TC-SCHED-07 | A fire that **finds no row** reports itself (a cancelled row is kept, so absence is never a cancel or a send); an alarm for a `CANCELLED` or already-sent row does nothing, quietly | ✓ |
| TC-SCHED-08 | **A double fire sends once** (alarm and re-arm, two broadcasts): the claim is one conditional statement with one winner | ✓ |
| TC-SCHED-09 | An alarm for the **old time of an edited message** arms the new time and sends nothing; the edited text and SIM are what goes | ✓ |
| TC-SCHED-10 | **Exact when the user has allowed it, inexact and still armed when not**; both wake the phone and fire while idle | ✓ |
| TC-SCHED-11 | A fire the provider refuses (role lost), a radio that refuses, and a store that fails *after* the send: each is `FAILED` or left `SENDING`, **never marked sent and never sent twice** | ✓ |
| TC-SCHED-12 | **A deleted conversation takes its scheduled messages with it** (step 2.18, ADR-0046): when the delete commits, a pending message to that person is cancelled (alarm down) and a failed, missed or interrupted one is deleted with its text; a message to anyone else, a message in flight and the final rows are untouched; a group forgets nothing; a delete the provider refused forgets nothing | ✓ |
| TC-SCHED-13 | **A message that falls due in the undo window is held** (step 2.18, ADR-0046): not claimed, not sent, armed again for just after the window; on commit the re-armed alarm finds nothing pending, on undo it sends; the hold is released only after the delete has taken the scheduled messages, and an undo or an arriving message releases it | ✓ |

Rows 06 to 10 and the engine half of 11 are step **2.6a**; what the user is *told* in each failure (the notifications, *Send now* / *Discard*) is **2.6c**, and the picker and list are **2.6b**.

#### Step 2.18, a deleted conversation takes its scheduled messages (TC-SCHED-12, 13; FR-M21, ADR-0046)

**Tests:** `ForgetScheduledTest` (6), `DeleteWindowTest` (5), `FireHeldByDeleteTest` (8) and three more in `DeleteConversationTest`, in `core:domain`; `InboxDeleteScheduledTest` (5), through the real `InboxViewModel`, in `:feature:inbox`.
**Mutants (docs/10 §4.6), 16, each applied to the real file and run over the whole module's suite (green unmutated), each seen to fail:** F1 nothing forgotten; F2 pending not cancelled; F3 did-not-go not discarded; F4 matches everyone; F5 matches by raw address (killed only by the two-spellings test); F6 the delete never forgets; F7 forgets before the provider delete (killed by the refused-delete test); F8 held check removed (now also killed by both *Send now* tests: the manual caller of the fire path); F9 held message not re-armed; F10 the held check after the claim (killed by the "not claimed" assertions); F11 release frees all holds (killed only by the counted-holds test); F12 held by raw address; F13 the inbox never holds; F14 undo does not release; F15 released before the delete (killed only because the forget callback asks "still held?" at the moment it runs); F16 the sender not passed to the delete. Two first drafts of the mutants did not apply (a reflowed anchor) or compile (a wrong field name) and were corrected and re-run, not counted.
**Not run, and not claimed:** that a real alarm re-armed for 11 s fires on a phone, and that the inbox's real undo bar and these holds agree on a device; the timing is virtual in every test here. *Send now* (`SendScheduledNow`) reaches the same fire path and is held by it; that is asserted by two tests in `FireHeldByDeleteTest`, not assumed.

#### Step 2.6a, the scheduled-send engine (TC-SCHED-01..04, 06..11; FR-M21, ADR-0024)

**Tests:** `ScheduleMessageTest` (15), `FireScheduledMessageTest` (19), `RearmScheduledMessagesTest` (13) in `core:domain`;
`RoomScheduledMessageUnencryptedTest` (11, on **unencrypted** Room) and the migration test from a real **version 2**
file; `AlarmManagerSchedulerTest` and `ScheduledReceiversTest` in `core:telephony`; `ScheduledSendFlowTest` in `:app`
(real Room, real use cases and `SendMessage`; only the provider, the radio and the alarm clock are fakes), which is where
"survives a reboot" is made: a second database object over the same file is the process after boot, and a new
`FakeAlarmScheduler` is an alarm clock that has forgotten everything.

**Evidence (docs/10 §4.6): 58 mutants, ids belong to this table. 57 killed; one recorded (A4).** (50 for the engine; 8 more, B1 to B9, for the tombstone rule added in review.) A mutant was counted only
if its test was green on unmutated code in the same run. **Every fail-open guard had its failure injected**: an alarm the
platform refuses (the row stays `PENDING`, reported), a store unreadable at process start (reported, no throw: it runs in
the application scope), one row that cannot be armed (the others still are), a provider that refuses the write, a radio that
refuses, a store that fails **after** the send. **Reverse directions:** cancel *and* a cancelled row does not send; edit
moves the alarm *and* the old time does not fire; 59 minutes late sends *and* 61 does not; 59 seconds early sends *and* 61
does not; a claim 3 minutes old is abandoned *and* one 1 minute old is left alone; boot arms `PENDING` *and* nothing else.

| Finding | Test that now covers it | Result |
|---|---|---|
| **T11 survived: the state check in the fire path was a double guard whose second half hid a behaviour.** Without it a *cancelled* row reached the claim and was skipped, but an **early alarm for a cancelled row re-armed an alarm for it** | `an early alarm for a message that is not pending sets nothing and says nothing` | killed |
| **A1 survived: Robolectric can say exact from inexact (`windowLengthMs`)**, and the test only looked at the time | the exact test asserts a zero window and the fallback test asserts a non-zero one | killed |
| **A5 survived: the inexact fallback was never asserted to wake the phone or fire while idle**, so a fallback to plain `set` would have lost messages in Doze | `the inexact fallback also wakes the phone and fires while idle, and is not exact` | killed |
| **A9 survived: the receiver test used the first id**, so a receiver that always fired message 1 passed | a decoy row first, and the test asserts the decoy is untouched | killed |
| **A cancelled or sent message keeps its row and loses its text** (a privacy review of the first cut, which kept every body for 30 days: a cancelled message is content the user decided against, in a table they cannot see). **B7 survived** because nothing moves a row to `SENDING` through `transition`, so a rule applying to it was untested | the Room tests read the column **from the file**, not the model, for cancelled, sent, failed, missed and sending; the domain fake mirrors the rule and is mutated too (B8, B9) | killed |
| T17, D2, D9 were first written as mutants that do not compile (a Room `@Query` with an unused parameter is a compile error, and a literal `Unit` call was not valid) | recast as tautologies that keep the parameter used | killed |
| **Limits named in the constants** (`OVERDUE_LIMIT_MS`, `EARLY_TOLERANCE_MS`, `STALE_CLAIM_MS`) | tests that reference a constant cannot see a mutant that changes it, so there are literal-minute tests for each (T14, T15, T29 killed) | killed |

**Recorded equivalent (after the experiment that separates it from an uncovered behaviour):**
- **A4** the `PendingIntent` request code (`id.toInt()` replaced by 0) survives alone because the data uri
  `sms-organizer-scheduled://<id>` already makes two alarms two `PendingIntent`s. **Both dropped together fail four tests**
  (two messages become one alarm), so the behaviour is covered and only the mechanism is double: the A4/A5 shape of 2.3c.

**Not claimed, and why:** the `SecurityException` fallback inside `arm` (a grant revoked between the check and the call) cannot be
produced under Robolectric; the manifest wiring of the three re-arm actions is asserted from the merged manifest
(`ScheduledSendFlowTest`) but that the platform *delivers* them is row 2.6-a; and **no notification exists yet**, so every `FAILED`,
`MISSED` and "row gone" is a table state and a report, which is why FR-M21's last clause is **not** claimed by this PR.

#### Step 2.6b, the picker and the Scheduled screen (TC-SCHED-04's UI half; FR-M21, ADR-0024)

**Tests:** `ScheduleTimeTest` (11), `SchedulePickerDialogTest` (10, including clicking the day cells) in `core:designsystem`;
the clock's tests in `ComposeScreenTest`, `ComposeViewModelTest` and `ConversationViewModelTest`; `ObserveScheduledTest` (6) in
`core:domain`; three more in `RoomScheduledMessageUnencryptedTest` for the actionable query (states, order, and following a
cancel and an edit); `ScheduledViewModelTest` (12), `ScheduledScreenTest` (24), `ScheduledRouteTest` (the real view model over fakes,
and **resume re-reads the exact-alarm grant**) and `ScheduledScreenshotTest` (4 baselines) in `feature:inbox`; the overflow's
Scheduled entry in `InboxOrganiseScreenTest` and `InboxRouteOrganiseTest`; the Privacy line in `SettingsScreenTest`.

**Evidence (docs/10 §4.6): 66 mutants, ids belong to this table, all killed.** (U52, "the empty state loses the key-loss line", was retired when the ruling removed that line; U65 is its reverse.) All were **re-run after the long composables were split for detekt**, since the refactor moved the code they sit in. A mutant counted only if its test was green on
unmutated code in the same run. The first pass killed 55 of 63; the 8 survivors were uncovered behaviours, each given a test and
re-run (U22 to U58 below), and four more mutants (U64 to U67) were added for the copy that a review ruling changed. **Both
directions** of each two-sided rule: a past time is refused *and* a future one confirms, *and* so is exactly now; a past day cannot be picked *and*
today and a later day can; the exact notice shows when exact alarms are off *and* is absent when on; cancel is offered for
pending *and* not for failed or missed; the footer is on a list *and* not on an empty or unreadable one.

| Finding | Test that now covers it | Result |
|---|---|---|
| **U22 survived:** the composer read "exact allowed" once instead of when the picker opens | both answers through the screen's own lambda | killed |
| **U29, U30 survived:** nothing clicked a day, so *which days are selectable* was untested (the initial selection is not validated by `selectableDates`) | the picker tests click the 13th (gone: the choice stays), the 14th (today: taken) and the 17th | killed |
| **U35 survived:** "today" in the time formatter was read in UTC | 23:00 UTC is already the next morning in India, so 10:00 there is *today*, not *Tomorrow* | killed |
| **U50 survived:** an edit whose time had passed could be saved | a pending row already due cannot be saved | killed |
| **U56, U58 survived:** the edit tests never changed the time, so reporting the old one passed | the edit picks another day and the saved time is that day with the same clock time | killed |
| **U57 survived:** the edit tests never changed the SIM | choose the other SIM, save, assert the id | killed |
| **U66 survived:** the footer was asserted by tag only, and the unreadable state does not use the tag | the text is asserted absent on the empty and the unreadable states | killed |

**Rulings that changed the copy (reviewed, not decided here):** the empty state says nothing beyond "No scheduled messages" (the
key-loss line is under a non-empty list and in Settings, Privacy) and the NFR-2 sentence is the short one without auto-clean.
`ScheduledScreenTest` asserts that an empty screen contains neither "security key" nor "lost", so the warning cannot drift back.

**Not claimed:** that the system page for exact alarms opens (it is a no-op below API 31 and the platform's above), how the pickers look on a
phone with a large font, and the notification half of FR-M21 (2.6c). Row 2.6-a is now runnable: the UI exists.

#### Step 2.6c-i, what the user is told when a scheduled message does not go (TC-SCHED-05; FR-M21, ADR-0024 decisions 7 and 8)

**Tests:** `FireScheduledMessageTest` (29) and `RearmScheduledMessagesTest` (17) for what is told and when; `SendScheduledNowTest` (8) and
`DiscardScheduledTest` (6); `RoomScheduledMessageUnencryptedTest` for revive, discard, the listing of `INTERRUPTED` and its purge, on
**unencrypted** Room; `SystemScheduledNotifierTest` (19, read back out of the shade) and the scheduled cases in
`NotificationActionReceiverTest` (21); `ScheduledSendFlowTest` (11, real Room: TC-SCHED-05 end to end, a message found two hours late, the
radio refusing after the hand-off, an interrupted send and its discard); `ConversationIntentTest` for the Scheduled intent.

**Evidence (docs/10 §4.6): 54 mutants, ids belong to this table, all killed** (3 survived the first pass and were given tests; one anchor did not
match after formatting and was re-run with the right text). **The invariant tested in both directions:** a refusal *before* the row is stored is a
`FAILED` row, no bubble and one scheduled notice; a refusal *after* it is a `SENT` row, one failed bubble, the ordinary failure notification
and **no** scheduled notice, and a second Retry is refused. A message 61 minutes late is told as missed and 59 is sent and told nothing, both at
fire and at start. A saved name is in the words and an unsaved number never is. Retry works from `FAILED` and **not** from `MISSED`; Discard
works from the state it was shown in and from no other; a double tap sends once. **Every fail-open guard had its failure injected**: a
notifier that throws, an alarm that will not cancel, a notification that will not come down. **The privacy claim is tested at the type
level and at the shade**: `ScheduledNotifier` has no body or address parameter, and a test that gives the fire path a body and a number
asserts neither reaches the notice.

| Finding | Test that now covers it | Result |
|---|---|---|
| **V32 survived:** the revive tests started from a row that was never claimed, so keeping the stale claim stamp passed | a row that was claimed, interrupted and revived has no claim | killed |
| **V44 survived:** a vanished notice was only ever given no time, so a defensive branch had no test | a vanished notice handed a name and a time is still the lost one and names nobody | killed |
| **A notification must not offer Send now** (the decision, not a finding) | no action on any notice contains "Send"; missed and interrupted carry Open and Discard only; Retry on a notice cannot send a missed message | killed (V37, V38, V48) |

**Not claimed, and why:** that the **Open** action lands on the Scheduled screen from a cold start and from a running app
(`MainActivity.onNewIntent` and the nav graph are wiring a JVM test does not drive; the intent's shape is tested, row 2.6-b is the phone), how
the notices look and sound on a real lock screen, and that a notification posted from a **receiver with no activity** is delivered after a reboot.
The list's *Retry*, *Send now* and *Send again* buttons are step 2.6c-ii.

#### Step 2.6c-ii, the list's Retry, Send now, Send again and Discard (TC-SCHED-05's UI half; FR-M21, ADR-0024 decision 8)

**Tests:** in `feature:inbox`, `ScheduledViewModelTest` (every action, its lost race and its store failure), `ScheduledScreenTest` (which buttons
each state has and **does not** have, both questions, and the long-text scroll) and `ScheduledRouteTest` (the real view model over the real use
cases: a confirmed Send now sends once and leaves the list; a confirmed Discard deletes the row and its text).

**Evidence (docs/10 §4.6): 24 mutants, ids belong to this table, 23 killed, one recorded.** The first run was on the version before the review
ruling that Send now confirms with the whole text, so **the set was re-run on the final code**. **Both directions:** Retry offered for `FAILED`
and **not** for `MISSED` or `INTERRUPTED`; Send now for `MISSED` and not `FAILED`; a pending row offers none; the questions are asked for Send
now, Send again and Discard and **not** for Retry; the text is shown for the two that send and **not** for Discard; Keep it sends and deletes
nothing; a stale tap changes nothing. A mutant that makes the question show the wrong text (W25) and one that removes its scrolling (W24) are
both killed: the second needed a test that the question *has* a scroll action, because the text assertion alone passes either way.

**Recorded equivalent:** **W18** (a direct action reports the state `FAILED` instead of the state the row was shown in) survives because the
only action that is sent directly is Retry, and Retry is only offered on a `FAILED` row, so the two are the same value today. It is a guard
for a future direct action, not behaviour; the questions' states are asserted (W1, W15, W16).

**Not claimed:** how the buttons and the scrolling question look at font scale 2 (NFR-7) on a phone.

### 3.19 Export and import (TC-BAK) — step 2.7, ADR-0005

| ID | Case | v1 |
|---|---|---|
| TC-BAK-01 | Export 10,000 messages, import into an empty provider, every message comes back with its address, body, date and box | ✓ |
| TC-BAK-02 | Importing the same file twice adds nothing the second time (de-duplicated on address, date, body) | ✓ |
| TC-BAK-03 | A file written by SMS Backup & Restore itself imports correctly — the point of using its format | ✓ |
| TC-BAK-04 | A plain export warns before writing; the encrypted export cannot be read without the passphrase | ✓ |
| TC-BAK-05 | Import is refused with an explanation when the app is not the default SMS app | ✓ |
| TC-BAK-06 | A truncated or corrupt file fails with a message, imports nothing, and leaves the provider as it was | ✓ |

#### Step 2.7a, the plain SMS export (TC-BAK-01's export half and TC-BAK-04's warning; FR-B1, FR-B4, ADR-0005)

**Tests:** `ExportMessagesTest` (core:domain: paging, header count, progress, MMS left out, an unknown box skipped, and every failure path removing
the file); `SmsBackupXmlWriterTest` (core:data: the document read back with a real XML parser, every box, escaping, control characters,
lone surrogates, a streaming check and ten thousand messages); `ExportFlowTest` (`:app`: the real use case and the real writer, 10,000
synthetic messages and 25 MMS in, a parsed document out, and a provider that stops answering leaves no file); in `feature:settings`,
`BackupViewModelTest`, `BackupScreenTest`, `BackupRouteTest` (a recording `ActivityResultRegistry`: the picker opens only after the warning is
accepted, once, with a dated name) and `UriDestinationTest` (a fake document provider: a failed export deletes the document, and that clean-up
never throws); and the Backup entry in `SettingsRouteTest`.

**Evidence (docs/10 §4.6): 50 mutants, ids belong to this table.** 47 were killed on the first run and the three survivors were closed:
**Y17** (the writer's own `flush`) was **redundant, not uncovered**: `XmlSerializer.endDocument` flushes by contract, the line was removed, and a
comment says why; **Z4** (a second file exported while one runs) needed a test that counts writers opened; **Z11** (the picker opened while the
warning is still up) was killed once the route test existed (the first run did not name that test in its filter, which is itself the lesson: a
mutant's filter must include every test of the file it mutates). **Both directions:** the picker opens after Accept and **not** after Cancel or
while the warning shows; a second export cannot start while one runs; MMS are counted as left out and **not** written; a bad character is replaced and
**a valid emoji pair is not**; tab and newline are kept and the other controls are not.

**Streaming is proved structurally, not by a heap figure** (heap size is flaky and proves little): the provider is asked for pages of 500 and
never more, each page starting where the last ended; and the writer's output stream has received most of the document **before** the document is
finished. A heap measurement would not be more honest, only less stable.

**Not claimed:** that **SMS Backup & Restore itself** opens what this writes. The attributes are the ones that format documents and the writer's
output is parsed by a real XML parser, but a file this app wrote has never been opened by that app. That is the owner's row 2.7-a. **Import and
TC-BAK-01's round trip are step 2.7b.** FR-B4's second half (the passphrase) is step 2.7c, and picture and group messages are step 2.7d: the screen says
so, with a count, every time any exist.

#### Step 2.7b, import (TC-BAK-01's round trip, 02, 05, 06; FR-B2, FR-M13, ADR-0025)

**Tests:** `BackupDedupTest` (core:domain: the address key for a formatted number, a brand sender, a short code and a name, **the seven-digit threshold from both sides**, every part of the key, and two independent hashes); `ImportMessagesTest` (core:domain: the role gate, an unreadable file writing nothing, a file bad after message 300 writing none, batches of 100, de-duplication across number formats, a millisecond, the box and a within-file duplicate, what is labelled and what is not, a provider with more than one page, an interrupted import finished by running it again, cancellation, progress); `SmsBackupXmlReaderTest` (core:data: synthetic files, truncation mid-element and between elements, every box, defaults, `<mms>` counted and skipped, reasons that never quote the file, and a round trip with the writer including 10,000); `ImportFlowTest` (`:app`: the real writer, reader and use case: 10,000 exported and imported, a second import adding nothing, half already there, no role, a cut-off file, a file that is not a backup); in `feature:settings`, `BackupViewModelTest`, `BackupScreenTest` and `BackupRouteTest` (the import picker opens only with the role, once, for any file type).

**TC-BAK-01..06 mapping.** 01 export and import round trip: `ImportFlowTest`. 02 a second import adds nothing: `ImportFlowTest` and `ImportMessagesTest`. 03 a file written by SMS Backup & Restore itself: **not claimed here**, the reader is written to the attributes that format documents and tested on synthetic files; it is the owner's row 2.7-b. 05 refused without the role, nothing opened: `ImportMessagesTest`, `ImportFlowTest`, `BackupViewModelTest`, `BackupRouteTest`. 06 a truncated or corrupt file: `SmsBackupXmlReaderTest`, `ImportMessagesTest` (nothing written) and `ImportFlowTest`.

**Evidence (docs/10 §4.6): 63 mutants, ids belong to this table.** 55 were killed on the first run, with a baseline mutant per module green in the same run. The survivors, each closed: **D6** (six digits treated as a number) needed a test on **both sides** of the seven-digit line with separators only a number ignores (`12 34 56` is not `123456`, `123 45 67` is `1234567`): the suite had tested a five-digit code and a full number and nothing next to the line; **I14** (the next provider page starts at the first id) needed a provider with more than one page; **I7** (every received message labelled, in the file or not) needed a message the provider has and the file does not; **V4** (the picker clearing any phase) and **V9** (unsupported always mentioned) needed their other direction. **I6** (a sent message labelled as well) was a **redundant guard, not an uncovered one**: `MessageLabeller` itself leaves anything but a received message alone, so the test of the box in the import was removed and a comment says why. **V5** was rejected for its anchor (a reformat had moved it) and re-run on the new text. The mutants that sit in code the second round changed were run again on the final code. **Both directions:** a number in four spellings is one sender and two different short codes are two; a message a millisecond off, or sent instead of received, is **not** a duplicate; a message in the file is labelled and one the file does not hold is **not**; one that has a label is left alone.

**Off the main thread (fix to 2.7a and 2.7b).** The two use cases ran in `viewModelScope`, which is Main: the provider's pages were read off it, but the XML was serialised, parsed and written to the file on the main thread, which would have frozen the screen on a real inbox. `BackupViewModel` now runs both on an injected `io` dispatcher; `BackupViewModelTest` counts the dispatches (an export and an import each go through it) and both mutants (the `withContext` removed from each) were killed. The 10,000-message tests are JVM tests and could not have shown this; row 2.7-a/2.7-b on a phone is where a frozen screen would show.

**Not claimed:** that **SMS Backup & Restore's own file** imports (row 2.7-b), that a **real provider** accepts a batch of 100 (`applyBatch` is exercised only against a fake; the provider's behaviour, including its refusal to write when the app is not the default, is row 2.7-b), and that the de-duplication holds across a **time-zone or locale** difference in how another app wrote dates (the key is the exact epoch value in the file). **Pictures and group messages are left out and counted every time (step 2.7d).**

#### Step 2.7c, the passphrase-encrypted export and import (TC-BAK-04's second half; FR-B4, ADR-0026)

**Tests:** `PassphrasePolicyTest` (core:domain: twelve characters entered twice, both sides of each, code points and not UTF-16 units); `TinkBackupCipherTest` (core:data: round trip with the real settings, the header and the magic, a new salt every time, a wrong passphrase, a flipped byte in the body and in the salt, **a cut at every segment boundary and at the end, the last segment removed**, an empty export, the iteration count refused outside 100,000..10,000,000 **before** the key is derived and accepted at both limits, a newer version, a file that is not one of ours, the key derived **once** for two opens, a changed file refused, the passphrase array, the working copy and the key zeroed, NFKC folding and its limits, and **a version-one file kept as a resource that must keep opening**); `EncryptedFlowTest` (`:app`: the real export, writer, cipher, reader and import: an encrypted export holds none of the text and imports with the passphrase, a second import adds nothing, a wrong passphrase or a file cut short adds nothing and says wrong-or-damaged, a plain file is not taken for an encrypted one); `SmsBackupXmlReaderTest` (a stream's own reason is reported, not "not well-formed XML"); in `feature:settings`, `BackupViewModelTest`, `BackupScreenTest` and `BackupRouteTest` (the warning's two answers, the dialog's copy, a refused passphrase says why, the encrypted picker opens once with `.smsorg`, an encrypted import asks for its passphrase before anything is read, and every passphrase handed to the view model is cleared).

**Evidence (docs/10 §4.6): see the mutant table in the PR.** Both directions: eleven characters are refused and twelve are not; a plain file is never offered a passphrase and an encrypted one is never read as XML; the passphrase of one export is not used by the next.

**Not claimed:** that `PBKDF2WithHmacSHA256` exists and takes a tolerable time on a **phone** at API 26 and later (it was run only on a build machine, about 250 ms at 600,000 iterations), that the passphrase field's input method does not keep what was typed (a keyboard app can; the field is a `SecureTextField` and is never saved to the instance state), and that **SMS Backup & Restore cannot open** an encrypted file (that is true by construction and is the limit FR-B4 states). Row 2.7-c.

#### Step 2.7d-i, MMS in the export (TC-BAK-01's export half for pictures and groups; FR-B1, ADR-0028)

**Tests:** `ExportMessagesTest` (core:domain: picture messages after the texts in id order and in the header, ten to a page, **a part's bytes read only when its message is written and never for a text part**, an oversize or lost part counted with its message still written, a waiting message counted and not written, an unwritable one skipped, the dispatcher used, a failure mid-MMS removing the file, progress counting both, the 6 MiB bound); `TelephonyMessageRepositoryMmsExportTest` (core:data, through a real `ContentResolver`: the carrier's id, subject, dates in milliseconds, a waiting notification not a message, paging, parts in sequence with names and text and no bytes, every address with its type, the two counts, **a part read whole when it fits, and one byte over the bound refused**); `SmsBackupXmlWriterMmsTest` (core:data, read back with a real parser: attributes, the `~`-joined address, `addr` elements, text and base64 parts, a part with no bytes left out, `text_only`, boxes 1 to 4 only, a replaced character counted once, markup and a newline surviving); `ExportFlowTest` (`:app`: a three-address message with a 3 MB photo and an oversize video through the real writer, parsed and decoded back to the same bytes); `EncryptedFlowTest` (a photo in a passphrase file: no readable text, the same bytes after decrypting); in `feature:settings`, `BackupScreenTest` (waiting, attachments left out and a clean export, said or not said).

**Evidence (docs/10 §4.6): 33 mutants and 3 baselines (one per module, green in the same run).** 30 were killed on the first run. **D6** (waiting counted as downloaded) and **D8** (a blank carrier id kept) survived because the tests used numbers that happened to match (two downloaded and two waiting) and no blank id; the first now uses 4 and 1, the second has a case, and both were killed on the re-run. **D5** (the bounded read going one byte past its limit) is **equivalent**, and the claim can be checked: `readPart` asks `readAtMost` for `maxBytes + 1` bytes and then decides `data.size > maxBytes`. With the mutant, `readAtMost` reads up to `maxBytes + 2` bytes. A stream of `maxBytes` or fewer bytes ends before either limit, so both versions return the same bytes; a stream of `maxBytes + 1` or more bytes returns `maxBytes + 1` (original) or `maxBytes + 2` (mutant), and in both `size > maxBytes` is true, so the answer is `TooLarge` and the bytes are dropped. The only difference is one byte more allocated for a part that is refused anyway. It was applied and the suite stayed green; if you can name an input where the two answers differ, the claim is wrong. **A reviewer's catch before any of this ran:** an earlier ceiling of 24 MB would have been 120 MiB of allocation, which is why the ADR now carries the arithmetic and a test pins both the constant and that five copies of it fit the 32 MiB budget. **Both directions:** a part at the bound is read and one byte over is refused; a part that has bytes is not marked and one without is; a text part's bytes are never read and a photo's are.

**The memory shape is asserted structurally, not by a heap figure**: the provider is asked for pages of ten, and the fake records that each part's bytes are read after the page was returned and for non-text parts only. The peak (about 2.7 times the largest part) is an argument from how `XmlSerializer` works, not a measurement; a phone with a 20 MB video is row 2.7-d.

**Not claimed:** that SMS Backup & Restore reads the file (row 2.7-d); the **missing file** path at the provider (`FileNotFoundException` to `PartRead.Missing`) is exercised in the domain through the fake and not against a provider that really raises it; and the time a real inbox with many pictures takes.

#### Step 2.7d-ii, MMS in the import (TC-BAK-01..03, 05 and 06 for pictures and groups; FR-B2, ADR-0028)

**Tests:** `SmsBackupXmlReaderMmsTest` (core:data: every field, part and address read, the text `null` as absent, texts and pictures in file order, an omitted part, a part with bytes never omitted, a file with only the `~`-joined `address`, base64 with line breaks accepted and bad base64 refused **naming the line and not quoting the file**, a missing date or box refused, a part with no content type refused, an unknown box and a waiting notification counted as unsupported, all four boxes, a file cut inside a picture message, markup and a newline surviving); `BackupDedupTest` (the picture key: the carrier id alone, the date to the second and no finer, people as a set in any spelling of a number, box, words and each attachment's type and name, the attachments as a set, **the nameless-photos collapse the ADR names**, a picture key never equal to a text's, an imported message and the same one on the phone having one key); `ImportMessagesTest` (a picture written whole and labelled when received, not when sent, the carrier id matched and a different one not, the fallback key both ways, the same message twice in a file, a picture not matching a text, the phone's pictures read in pages, omitted attachments counted, a file bad after a picture writing nothing, a provider that stops part-way finished by running it again, progress counting pictures); `TelephonyMessageRepositoryMmsImportTest` (core:data, real `ContentResolver`: the row in the provider's units, the thread for each of a one-to-one message, a group, a sent one and the platform's sender token, every part with its sequence, text and bytes, every address with its type, an omitted attachment as a line and no file, what comes back, a refused row, **and a message that fails part-way removed again**); `ImportFlowTest` (`:app`: 30 group messages with 50 KB photos and an oversize video through the real export, writer, reader and use case: bytes identical, three addresses and the subject kept, the omitted video marked, and a second import adding nothing); in `feature:settings`, `BackupScreenTest` (pictures imported, attachments omitted, a clean import saying neither).

**Evidence (docs/10 §4.6): 35 mutants and 5 baselines (one per module and one for the screen, green in the same run).** 29 were killed on the first run. The survivors, each closed: **R4** (a missing `read` read as unread) needed a file with no `read` attribute, which is what restores a badge-free inbox; **D5** (the platform's sender token taken as a recipient) never ran because every test message named a recipient, and needed one that named only senders; **D9** (a words part keeping the file's character set) was invisible because the fixture's set was already 106, so the fixture now says 0 and the words must come out as 106; **D4** (a one-to-one message threaded with everyone) was **rejected for its anchor** (a reformat had moved the text) and re-run on the new text; **I7** (a received picture not labelled) produced no result because the mutant did not compile cleanly, and was rewritten and re-run. All were killed on the re-run. **Both directions:** a missing `read` is read and `read="0"` is not; a carrier id matches and another does not; the same second matches and the next does not; a part with bytes is never omitted and one without can be; a message that fails part-way is removed and one that succeeds is not.

**Not claimed:** that SMS Backup & Restore's own file imports (row 2.7-d); that a real provider accepts the write sequence (row, then part rows and a file per part, then address rows); that a message already on the phone without a label is labelled (it is not, for a picture message); the memory peak of a 6 MiB attachment on a low-RAM phone (an argument from ADR-0028's table, not a measurement); and the time a real picture history takes.

### 3.20 App lock — removed

TC-LOCK-01..05c were removed with the feature (step 2.23, ADR-0052); the ids are not reused and the section number is kept so later ones do not move. `ManifestPermissionsTest` now asserts that neither biometric permission is requested.

**A migration test that existed and was dropped.** 2.23 first removed `conversation_meta.hidden` (schema 3 → 4) and proved it on the CI emulator against a real SQLCipher file (`EncryptedMigrationTest`, instrumented): seeded pins, archive and mutes survived, and a migration failing after the old table was dropped rolled back. Green run 52454919480 (`ran=11 ok=11`); red run 52454923653 on `smoke/2.23-migration-bad` (`ran=11 ok=9 failed=2`: the row copy removed, and a failure that commits first). The owner then kept the column (ADR-0052), so the migration and its test went. **The next migration here should start from that test** (commit `c8716a78`).

### 3.21 Call-aware OTP warning (TC-CALL) — step 2.3

| ID | Case | v1 |
|---|---|---|
| TC-CALL-01 | With a call in progress, the inbox and the conversation show the warning above the messages | ✓ |
| TC-CALL-02 | The warning appears for an app-based call too (`MODE_IN_COMMUNICATION`), not only a cellular one | ✓ |
| TC-CALL-03 | It disappears when the call ends, without reopening the screen. **API 31+: pushed by the platform. Below 31: at the next resume or touch of the screen** (NFR-5 forbids a timer; docs/06 §2.3 marker) | ✓ |
| TC-CALL-04 | No call, no warning: it never shows on a quiet phone | ✓ |
| TC-CALL-05 | With FR-S11 on, OTP codes are masked during a call and revealed by a tap; with it off, nothing is hidden. The Copy OTP notification action is not offered while masked (ADR-0020) | ✓ |
| TC-CALL-06 | The warning needs no permission: it still works with `READ_PHONE_STATE` denied | ✓ |

### 3.22 Theme (TC-THEME) — step 1.8

| ID | Case | v1 |
|---|---|---|
| TC-THEME-01 | Light, Dark and Follow system each apply immediately, without restarting the app | ✓ |
| TC-THEME-02 | The choice survives a restart | ✓ |
| TC-THEME-03 | Follow system flips with the system setting while the app is open | ✓ |
| TC-THEME-04 | A dark screenshot baseline taken from the *setting*, not from the system theme (docs/07 §3.12) | ✓ |

**Where each of the four lives**, as built in step 1.8. The theme is decided in
three places on its way to the screen -- a file, a `when`, and the composable
wrapped around the app -- and each row below is tested at the place that decides
it, not once at the end through all three:

| ID | Test | Module |
|---|---|---|
| TC-THEME-01 | `ThemeResolutionTest` (the choice decides the colour scheme, and changes it in place), `AppThemeTest` (the running app recolours, nothing recreated), `SettingsRouteTest` (the tap reaches the store and the store fills the radio in) | `core:designsystem`, `:app`, `feature:settings` |
| TC-THEME-02 | `DataStoreSettingsRepositoryTest` -- a real DataStore over a real file, written by one instance and read by a second one built over the same file | `core:datastore` |
| TC-THEME-03 | `ThemeResolutionTest`: follow-the-system flips mid-composition, and a *chosen* theme does not | `core:designsystem` |
| TC-THEME-04 | `SettingsScreenshotTest` -- `settings_dark.png`, recorded with the phone in light mode (§3.12) | `feature:settings` |

Three things these tests deliberately do not claim:

- **"Survives a restart" is a scope being cancelled, not a process dying.** A
  DataStore's life is the scope it was built with, so the test ends one and
  builds another over the same file. A real cold start -- the process gone, the
  page cache cold, Android having killed the app rather than the user leaving it
  -- is §7.2 row 1.8-b.
- **"Follows the system" is tested from the `Configuration` down.**
  `RuntimeEnvironment.setQualifiers` changes Robolectric's resources without
  dispatching `onConfigurationChanged`, which is what refreshes a composition on
  a phone, so the two mid-composition tests provide `LocalConfiguration`
  themselves. That the platform really publishes a new one when the user flips
  dark mode in the shade is row 1.8-c.
- **Nothing here tests the window behind Compose.** `res/values-night/themes.xml`
  is chosen by Android from the night qualifier before any Kotlin runs, so with
  Dark chosen on a light phone the window background and the system bars are
  still light (ADR-0013). Row 1.8-c.

**The way into the screen arrived with step 1.7d, and only its first layer is
tested.** Step 1.8 built and tested the screen and registered its route, but
nothing in the app reached it; the inbox's overflow item is 1.7d's, because
`feature:inbox` was being rewritten there at the time (`docs/06` §1.8).
`InboxScreenTest` holds two cases for it -- `the overflow opens Settings`,
which asserts `InboxEvent.OpenSettings` and nothing else, and `Settings is
offered by name, not only by tag`, which exists because a test that finds the
item by its test tag would pass on an item with no label for a screen reader to
read. Four mutations die against that pair: the item deleted, the item present
but inert, the item wired to nothing at the screen's own call site, and the item
left with an empty label.

**Two mutations there survive, and they are a structural gap rather than a
missing test.** Deleting `InboxEvent.OpenSettings -> onOpenSettings()` from
`InboxRoute`, and replacing `onOpenSettings = { navController.navigate(Settings) }`
in the nav graph with `{}`, both leave every test in the repository green. The
reason is the one §3.16 already names for forwarding: **nothing in this project
launches a `NavHost`**, and there is no test of `InboxRoute` either, so neither
layer is observed by anything. This is not specific to Settings -- it is true of
all seven destinations, and the identical mutant on `OpenBlocked` would survive
the same way. Closing it means a navigation test that drives the real graph,
which is its own piece of work and not a line in this step; until then §7.2 row
48 is the only thing that exercises those two layers, which is part of why it is
a device row.

### 3.23 Performance (TC-PERF) — step 1.2d

The frame budget in `docs/06` §1.2: 10,000 messages scroll at 60 fps.

| ID | Case | v1 | Measured |
|---|---|---|---|
| TC-PERF-01 | Inbox: 10,000 conversations, fling down and back up, frame durations inside the 16.7 ms budget at P90 and P99 | ✓ device | **pass** (2026-12-04) |
| TC-PERF-02 | Conversation: one thread of 10,000 messages, the same | ✓ device | **pass**, re-run pending (2026-12-04) |
| TC-PERF-03 | The inbox's first emission **over the real provider**: queries issued, rows returned per kind of query and contact lookups, for a seeded inbox of N threads x M messages with a blank snippet over a chosen share. Counts, not durations | report only | **P1 red** on the unfixed read (Step 2.8e); **P1 green after step 2.8j**, on the API 34 `google_apis` x86_64 emulator's real provider, in this container, 2026-12-16 (not a CI run; no run id): see Step 2.8j. P2, P3, P4 green |
| TC-PERF-04 | The same cells compared as **growth ratios** on the threads axis and the messages axis, and the whole first emission against the repository's own read. Ratios only; no figure is a phone figure | report only | observed, **not a claim** (see Step 2.8e) |
| TC-PERF-05 | The first conversation list and the first read of a thread arrive with **no virtual time spent** (not held for the 150 ms re-query window), and a change after it still waits the whole window (step 2.8i). A JVM test on virtual time, not a timing figure | ✓ | **pass** |
| TC-PERF-06 | A cold open reports its stages **as numbers only**: each of the inbox's five sources and the inbox itself once (not on later emissions), measured from when the inbox was first collected and in whole milliseconds, with the row count; the blank-preview derivation with how many threads were blank and how many were already cached and the exact span it took; nothing at all when no thread is blank; the log line's form; and the tag absent from benchmark and release APKs | ✓ | `ObserveInboxStageTraceTest`, `TelephonyPreviewStageTraceTest`, `LogcatStageTraceTest`, `tools/test_check_no_debug_tools.py`; the APK half is the red/green record below. The durations themselves are measured on a phone (§7.2 row 2.8k-a) |

Both live in `:benchmark`, a `com.android.test` module, and run with:

```
./gradlew :benchmark:connectedBenchmarkAndroidTest
```

#### Measured, 2026-12-04

Pixel 9 Pro, Android 17, 5 iterations per benchmark, 4 flings each, release-like
`benchmark` build (R8, non-debuggable, profileable). Fixture at commit `3a80a2e`.

| Benchmark | `frameDurationCpuMs` P50 / P90 / P95 / P99 | `frameOverrunMs` P50 / P90 / P95 / P99 |
|---|---|---|
| `inbox` | 3.75 / 5.23 / 5.79 / **7.08** | −11.47 / −9.95 / −9.35 / **−7.84** |
| `conversation` | 3.60 / 5.05 / 5.65 / **7.02** | −11.53 / −10.01 / −9.31 / **−8.02** |

**The budget holds.** `frameOverrunMs` is how far a frame missed its deadline,
so negative is time to spare: every percentile is negative, including P99. Not
one frame in a hundred came close to the 16.7 ms deadline while flinging 10,000
items, with CPU work at 7 ms at P99 -- under half the budget.

Three things to keep straight about what these figures do and do not say.

- **They are a 60 Hz result.** A frame's total duration is
  `deadline + frameOverrunMs` and cannot be negative, so the deadline was at
  least 11.5 ms: that rules out 120 Hz (8.33 ms) and 90 Hz (11.1 ms), leaving
  60 Hz (16.7 ms). The phone presented at 60 Hz throughout, which is exactly the
  rate `docs/06` §1.2 states the budget for, so the measurement answers the
  question asked -- but it is not evidence about 120 Hz, which the same phone can
  run. The figures suggest 120 Hz would be *marginal*: P99 total frame duration
  works out at 8.8 ms (inbox) and 8.7 ms (conversation) against an 8.33 ms
  deadline, so roughly one frame in a hundred would drop. Proving or fixing that
  is a separate measurement on a build that forces the high refresh rate.
- **TC-PERF-02's fixture has since changed.** These figures were measured before
  the conversation generator was corrected: it had been cycling seven senders
  through the messages of a single thread, which titled the screen with all
  seven and put identical bodies on both sides. The fix gives the thread one
  correspondent and draws outgoing bodies from a shorter pool, which changes the
  text layout work on half the bubbles. TC-PERF-02 wants one re-run on the
  current fixture before its number is final (§7, row 1.2d-a). TC-PERF-01 is unaffected -- the
  inbox generator was not touched -- so its figure stands.
- **The run prints nothing.** `connectedBenchmarkAndroidTest` writes
  `app.smsorganizer.macrobenchmark-benchmarkData.json` under
  `benchmark/build/outputs/connected_android_test_additional_output/benchmark/connected/<device>/`
  and echoes the metrics to the console only under `--info`. A silent
  `BUILD SUCCESSFUL` is not evidence that anything was measured; the JSON is.
  Five `.perfetto-trace` files land beside it, one per iteration, for when a
  number needs explaining rather than reporting.

Four things to know before trusting -- or asking for -- a number here.

- **It needs a phone on USB.** Macrobenchmark frame timings from an emulator
  measure the host machine's scheduler, so an emulator run cannot support a
  60 fps claim. There is no CI job for this and `check` does not run it. CI does
  run everything short of the device: both APKs are built, and
  `connectedBenchmarkAndroidTest --dry-run` resolves what would be installed.
  That second step exists because building the APKs passes while the run is
  broken -- it never resolves `benchmarkTestedApks`, where a missing build-type
  fallback made every library module fail to resolve the first time this was run
  on a real machine.
- **The 10,000 messages are fabricated in memory, not seeded into the phone's
  SMS provider** (ADR-0006). The app's `benchmark` build type is handed
  in-memory repositories holding 10,000 of each, generated from a fixed seed so
  one run is comparable with the last. Nothing is read from or written to the
  provider, and that build never asks for the SMS role.
- **So this measures the UI, not the data layer.** Compose layout,
  recomposition and scrolling under 10,000 items. The cost of querying the
  provider and resolving 10,000 canonical addresses is *not* in these numbers.
  §3.6's TC-READ-01..04 cover that path's correctness. Its **cost** was uncovered until step 2.8e: TC-PERF-03/04 below read the real provider on an emulator and report counts and growth, **not** a phone's time, and a green TC-PERF-01/02 is still not evidence about it.
- **Read the result as percentiles, not as fps.** 60 fps is a 16.7 ms budget per
  frame. What matters is `frameDurationCpuMs` and `frameOverrunMs` at P90 and
  P99, because a scroll that misses one frame in fifty is a scroll that visibly
  stutters, and a median will not show it.

The benchmark build carries its own `applicationId`
(`app.smsorganizer.benchmark`), so it installs beside the real app rather than
over it, and cannot be mistaken for it. That the fabricating code is in that APK
and in no other is checked rather than assumed: a distinctive string from the
generator is present in the benchmark APK's dex and absent from the release and
debug APKs'.

**Cold start is not measured here.** It would be measured on this same build,
which skips the first provider query -- a real part of the app's startup -- so
the number would be flattering and wrong. It waits for a build that reads real
data (docs/08 §9, ADR-0006).

#### Step 2.8e: the inbox's first emission over the real provider (TC-PERF-03, TC-PERF-04)

**Why it exists.** The owner reported that opening the app felt slow, with the seconds *after* the activity was up and before the inbox had rows; `am start -W` reported
under a second, which is consistent (it stops at the first frame, and the first frame is the loading spinner). That report is an impression and is not quoted as a figure
anywhere. No existing check could see this: the benchmark build reads no provider (ADR-0006), and what the JVM tests assert is the *number* of provider queries.

**What it runs.** `InboxFirstPaintCostTest` (`app/src/androidTest/kotlin/app/smsorganizer/perf/`), driven by `tools/perf/first-paint.sh`, which takes the SMS role, runs one cell per
`am instrument` call and writes `build/perf/`. A cell is `threads,perThread,blankPercent` (and `,cold`). Per cell the test (1) clears the provider and seeds `threads` threads of
`perThread` messages from synthetic senders (one in four a phone number, the rest distinct digit-free headers), blank over the first `blankPercent` of them; (2) reads the inbox
**end to end** through the app's own `observeInbox` to its first emission; (3) reads it through the **production** `TelephonyMessageRepository` and `PhoneLookupContactRepository` over a
resolver (`ContentResolver.wrap`) that records every query's authority and first path segment, selection template (placeholders only), rows returned and duration. Nothing logged is a
body or an address, and **a contacts query's number is dropped from its path** (the first version logged it, synthetic or not; found on the first real run and fixed before anything
was kept). A cell with `,cold` skips seeding and reads what the provider already holds **in a fresh process**: the only cell in which the encrypted database is opened inside the
measurement, because the app has long since opened it in every seeded one.

**A blank snippet is made the way the owner's shape is, not by writing the column.** Writing `snippet` through `content://mms-sms/conversations/<id>` is refused (it updates the
`pdu` table, which has no such column: `no such column: snippet`), so a blank thread is one whose newest message is an `m_type=132` row with **no subject** and a text part (docs/01 §3
records that shape), after ordinary received SMS. The provider then leaves the snippet empty by its own rule. That route, and the assertion that follows it, are why a run cannot
report a smaller inbox than it was asked for.

**What it asserts (a failed run is never a pass).** The provider holds the requested threads, rows and **blank** threads after seeding; the app's first emission has every thread; every
blank thread has a preview after the read; the recorder saw the conversation-list query, saw the preview queries when some thread is blank, and **saw none when none is**. These are
about whether the measurement measured. Whether the numbers are acceptable is the report's, and it is report-only.

**The report** (`tools/perf/first_paint_report.py`). Checks, over counts: **P1** the two newest-per-thread queries return at most one row per blank thread each; **P2** queries other
than contact lookups stay within 4 + 4 per 500 blank threads; **P3** at most one contact lookup per phone-number thread; **P4** a cell with no blank snippet issues no preview query. It then
prints growth **as ratios between cells of one run** and a verdict, and **exits 2 (VOID) for a cell that did not measure**, which is never read as a pass. It has no function that prints a
duration (the one formatter is `ratio`), and a test asserts no output line matches a number followed by a unit of time.

**Observed, this container, once** (API 34 `google_apis` x86_64 image under software emulation with no KVM, four vCPUs, synthetic data; the cross is 60 and 120 threads by 1 and 20
messages, all blank, plus a 120 x 20 control with none blank, and a fresh-process read of that control (the script's default cross reads the all-blank 120 x 20 inbox in a fresh process instead, which has a seeded twin of the same shape; the report pairs them by shape). It is smaller than the 500/1000 by 1/40 asked for because seeding goes through the provider
one row at a time at about a third of a second a row here, which would be hours; the report reads whatever cells it is given, and the CI job runs this same cross):

| Cell | queries | rows returned by the two newest-per-thread queries | contact lookups |
|---|---|---|---|
| 60 threads x 1 | 22 | 60 | 15 |
| 60 x 20 | 23 | **1,200** | 15 |
| 120 x 1 | 37 | 120 | 30 |
| 120 x 20 | 38 | **2,400** | 30 |
| 120 x 20, none blank | 34 | 0 (no preview query issued) | 30 |

- **Rows follow messages per thread, exactly (x20.00 for 1 to 20 at both thread counts) and threads (x2.00 for 60 to 120); the number of queries other than contact lookups does not move
  (7 to 8 in every blank cell).** This is the finding, and it is a **count**: it confirms by measurement what reading `newestByThread` predicted, that "four queries however many threads" bounds
  the queries and not the rows. P1 is **red**.
- **Contact lookups are one per phone-number thread (15 of 60, 30 of 120), serial, and double with threads (x2.2).** P3 is green: this is one per number, not an N+1 per message, and it is still a
  lookup per number on a cold cache.
- **It does not show that the rows cost seconds.** x20 the rows moved the repository's own read by x1.08 and x1.20, and the end-to-end read by x1.14 and x1.90 on the same axis, which disagree with
  each other: a single un-repeated run is not evidence about time growth, and these ratios are **not** a claim. At these sizes a provider round trip dominates, not the rows.
- **In a fresh process the app's whole first emission was about fourteen times the repository's own read in the same process (x13.7 and x14.3, two runs); in the seeded process x2.4 to x6.1.** So on this
  emulator most of the first emission is **not** the repository's provider queries. What the rest is is **not separated**: the encrypted database open, the four Room flows the `combine` waits for, the
  serial contact loop, the 150 ms debounce, and a debug build's first-call class verification under software emulation are all in it. **That is a statement about this image and this build, not about the owner's
  phone**, and it is why this step does not claim the preview is the cause.

**Seen red and green (docs/10 §4 item 6).** Each mutant was applied, the APKs rebuilt, the cell run on the emulator, and the change reverted; a mutant that did not compile would have been rejected, and none was.

| Mutant | Cell | Result |
|---|---|---|
| test: seeding leaves no thread blank | 6 x 3, all blank | **FAIL**: blank threads expected 6, was 0 |
| test: the recorder is not wired in | 6 x 3, all blank | **FAIL**: the recorder saw no preview queries |
| production: `withPreviews` never derives | 6 x 3, all blank | **FAIL**: 6 conversations still without a preview |
| production: previews derived for every thread | 6 x 3, none blank | **FAIL**: preview queries issued with none blank (2) |
| production: `PREVIEW_CHUNK = 1` (one thread per query, the 525-query shape) | 6 x 3, all blank | test passes **by design** (it asserts the run measured, not the count); the report's **P2 goes red** |
| scratch variant, not committed and **not a correct fix** (the SMS newest query as `_id IN (SELECT MAX(_id) ... GROUP BY thread_id)`, which takes the highest id, not the newest date) | 6 x 3, all blank | **P1 green** (6 rows for 6 blank threads, from 12), the other three green; the provider accepted the sub-select on API 34 |

**Do not reach for that sub-select as the fix, and do not read P1 green as correctness.** `MAX(_id)` is the newest *insert*, not the newest *date*, and the two stop agreeing whenever messages are written out of date order: an import or restore writes messages that carry their original dates under newly assigned, higher ids. On such an inbox it would pick the wrong message and show the wrong preview, **and still pass P1**, because P1 counts rows and cannot see a wrong row. (Step 2.8f and ADR-0034 are the work that repairs exactly that inbox: a restore is detected by identity and the derived labels rebuilt.) A fix needs a test that seeds ids and dates in different orders and asserts the *text* shown.

The unmutated build on the same cell passes and reports P1 red. The report itself has 17 tests and 14 mutants (`tools/perf/mutants_first_paint_report.py`, in CI), each run and killed; its first
version had a survivor (a cold-cell mutant, because its fixture had the same timings as its twin and sat last in the list), strengthened until killed.

**What this does not establish.** P1 has been seen red on the current code and green on a scratch variant: **once each, on one emulator, one cell size**; it has not run on `main`, on a KVM runner, or on a
different API level. **It is not promoted**: the `first-paint` job is report-only and not a pull-request check, and promotion waits for a correct fix and a run on `main`. Android 17 and the owner's
real inbox (mixed senders, a history of tens of thousands of messages, what Google Messages leaves in the part table, a scan running at the same time) are not here. The first scan racing a cold open is read from
the code and **not measured**. An absolute time on a phone is the owner's: row 2.8e-a.

#### Step 2.8i: the first read is not held for the re-query debounce (TC-PERF-05, TC-READ-10)

`observe()` in `TelephonyMessageRepository` (two callers: `observeConversations` and `observeMessages`) registered its observer, sent its own first trigger, and put the whole flow through
`debounce(150)`, so a cold open waited the window before its first query. The debounce's documented reason (docs/03 §3.3) is a burst of change notifications; the first read answers none.
**No timing figure is claimed: the argument is that the delay is applied by a mechanism whose purpose does not cover the case.** The fix is in docs/06 step 2.8i; the tests are in
`TelephonyMessageRepositoryFirstReadTest` (Robolectric, virtual time).

| ID | What it asserts | How a wrong version fails it |
|---|---|---|
| TC-PERF-05 | The first conversation list, and the first read of a thread, arrive when `testScheduler.currentTime == 0`; a change after the first read arrives at exactly the 150 ms window | M0 (the plain `debounce(150)` back) fails all three; M3 (no window for changes) fails the third |
| TC-READ-10 | A change fired **from inside the first provider query** is read again, for the inbox and for a thread, and an observer is already registered when that first query runs | M1b (registration lags the first read) and M2 (changes ignored until the first read finishes) fail it |

**Each mutant was applied, the unit tests run, and the change reverted** (`:core:data:testDebugUnitTest`, this file and `TelephonyMessageRepositoryTest`). None failed to compile.

| Mutant | Result |
|---|---|
| M0 `debounce(REQUERY_DEBOUNCE_MS)` for every trigger | **killed**: the two virtual-time-zero tests and the window test fail |
| M1b the first trigger is sent, then `delay(1)`, then the observer is registered | **killed**: the two lost-change tests fail, and so do the two existing re-query tests |
| M2 the observer ignores changes until the first read has finished | **killed**: both lost-change tests fail |
| M3 `debounce { 0L }` (no window for changes either) | **killed**: the window test, both lost-change tests and the existing burst test fail |
| M1 as first written: a single `yield()` between the trigger and the registration | **survived, and is equivalent on this scheduler, not a kill target**: one hop is not enough to put the first query ahead of the registration, so the order the test asserts still holds. It is recorded because it is the plausible-looking reorder and it was **not** detected, which is why M1b (a `delay`, which does reorder) is the mutant that counts, and why the test also asserts the order directly (an observer is registered when the first query runs) rather than resting on a mutant |

**"At once" and a change in the same instant.** It was predicted that `debounce`'s conflated upstream would let a change offered with the first trigger overwrite it and put the first read behind the window. **A characterisation of the operator (not of the repository, which cannot be made to inject that change) showed otherwise**: the first trigger arrives at virtual time 0 and the change after the window, both. The prediction was wrong and the test says so; it was seen to fail with the per-element window removed. Single-threaded test dispatcher only.

**What this does not establish.** It is JVM-only, on `StandardTestDispatcher`: how the real `io` dispatcher interleaves the producer and the collector is not tested, which is the reason the
registration and the first trigger are held in one coroutine rather than by a test of scheduling. The saving is the window once per cold open of each observed flow, and **is not measured**.

#### Step 2.8j: one row per blank thread, by newest date (TC-READ-13, TC-PERF-03's P1; ADR-0037)

`newestByThread` (both tables) now asks for `_id IN (SELECT _id FROM (SELECT _id, MAX(date) FROM <table> WHERE thread_id IN (...) GROUP BY thread_id))` (`NewestPerThread.kt`). The decision, the
alternative weighed (one query per thread with `LIMIT 1`) and the cost of relying on the provider's private table names are ADR-0037. **No speed-up is claimed**: 2.8e did not show the rows cost time.

**What a green P1 does and does not say, with the demonstration.** P1 counts the rows the two newest-per-thread queries return. A `MAX(_id)` version of the selection **returns one row per thread, so
P1 is green on it, and shows the wrong message**: it was run against the tests below, the two text tests failed (SMS: expected `newest by date, lowest id`, was `older by date, highest id`; MMS the same) and the one-row-per-thread
test **passed** under it. A row count cannot see a wrong row. So P1 green is evidence the read is bounded and **is not evidence it is right**; TC-READ-13's text assertions are.

**TC-READ-13** (`TelephonyMessageRepositoryNewestPerThreadTest`, Robolectric, a **real SQLite** behind `SqliteTelephonyProvider` using the provider's real table names, because `FakeTelephonyProvider` can only apply a
Kotlin re-implementation of the selection and a test the fake alone ran would test the fake): ids and dates are seeded in **different orders**, as an import or a restore leaves them. Four tests: newest SMS by date with the lowest
id; the same for MMS; an SMS and an MMS of one thread compared across the two tables (seconds against milliseconds), each winning when it is later; one row per thread however many messages it holds (20 each, three threads: one query, three
rows). The fake was taught this one selection, and these tests are what keep the two in agreement.

**Mutants, each run and seen to fail** (`:core:data` unit tests; none failed to compile):

| Mutant | Result |
|---|---|
| `MAX(_id)` in place of newest-by-date | **killed by the two text tests**; the one-row test **passes** under it, which is the point above |
| the narrow selection replaced by the old unbounded `thread_id IN (...)` | **killed** by the one-row-per-thread test |
| `MIN(date)` (the oldest row) | **killed** by both text tests (and by the existing preview tests, because the fake refuses a selection it cannot read: that part is the fake's refusal, not semantics) |

**Seen on a real provider, and what that covers.** On the API 34 `google_apis` x86_64 emulator (software-emulated, this container, 2026-12-16; **not a CI run**) the real provider accepted the selection on **both** `sms` and `pdu`: 6
threads of 3 messages, all blank, returned 6 rows from each (12 SMS rows and 6 MMS rows before), previews non-blank, no refusal logged. Cell 60 threads x 20 messages: 60 + 60 rows (1,140 + 60 on the same shape before, from the 2.8e cross).
P1 **green**, P2, P3, P4 green. With `PREVIEW_CHUNK = 1` (one thread per query, the 525-query shape) on the fixed read: P2 still red, P1 green. **One emulator, one API level, one image (software-emulated, in one container).** The owner's provider, a vendor's, and
Android 17 are not covered, and **that is why there was no fallback read at this step**: nobody had seen one refuse (docs/10 §4 rule 11). A refusal is an `IllegalArgumentException` or `SQLiteException`; the preview's documented fail-open was widened to catch them (`a selection the provider rejects leaves the snippet blank and the inbox still draws`; **its mutant, removing those two catch clauses, was run and fails it**), because uncaught they would take the whole conversation list down. Device row 2.8j-a asks the owner's phone.

**The fallback (2026-12-30, ADR-0037 amended).** `TelephonyConversationPreviewTest`, against the fake: previews are filled when the sub-select is refused, when it comes back with no rows, with what `adb shell` saw (no rows from `sms`, an exception from `mms`), with what AOSP gives a caller without the role (no cursor, an exception), and past the chunk size; and a refusal is not remembered. No new TC id. **Seen from inside the app** on the API 34 emulator, by a temporary instrumented probe that is not committed: without the role `sms` returned no cursor, `mms` threw `SELECT token not allowed in query` and the preview was the newest text; holding it, both sub-selects were answered. **Not seen:** any refusal from inside the app on the owner's phone.

**Not established:** that this is faster on any phone. **Ties** on date inside one thread return either row.

#### Step 2.8k: stage timings of a cold open (TC-PERF-06)

**What it is for.** A cold open on the owner's phone is `Fully drawn +8 s 693 ms` and a warm one `+423 ms`, and warm cannot tell the two candidates apart, because the preview cache (`TelephonyMessageRepository.previews`) and the encrypted database are both process-scoped. This adds the cold-run timings that can. **It measures; it changes nothing the user sees.**

**What it records, and what it cannot.** `SmsOrg/Perf` lines, durations and counts only (the enums are closed and every value is a number, so there is nowhere for a body, a number or a thread id): `activity.created`, `db.open`, `first.provider|blocked|categories|overrides|organised`, `first.inbox` (rows) and `derive.previews` (blank, cached, ms). **`db.open` is the object being built, not the file being opened**: Room opens the file on the first query, so the time until the database is *usable* is the first of the three Room sources' `first.*` lines, and the gap between `db.open` and that line is the first query (SQLCipher key derivation included). Not measured: the provider query inside `first.provider` (it is one number for the whole read), and anything after `first.inbox` (composition).

**Evidence.** *Mutants, one change each, restored in a `finally`, the same tests green on unmutated code in the same run (harness: baseline, then each, then restore):* **inbox, 9 killed** (every emission reported; the inbox reported every emission; start at zero; microseconds for milliseconds on a source and on the inbox; row count zero; wrong stage on the inbox; a source mislabelled; a source not timed). **Previews, 6 killed**, **after two first-run survivors** (timing started after the derivation; microseconds for milliseconds): the test asserted only `> 0` and a multiple of 4, which both pass. It now advances a fake clock 3 ms per provider query and asserts the span is exactly 3 ms times the queries made between the two readings. **Log line, 5 killed**, after one first-run survivor that was an equivalent choice of mutant (reversing counts that the test gave in reverse): a second test gives them in declared order, and both identity and reversal are killed. **Checker, 2 killed** (tag dropped; tag misspelt). **APK check:** the tag is present in the debug APK (`classes19.dex: SmsOrg/Perf`) and absent from benchmark and release (`looked in 2 entries, 0 marker(s)` each); with the `BuildConfig.DEBUG` condition replaced by `true`, **both** the benchmark and the release build failed (`classes.dex: SmsOrg/Perf`, 1 marker) and the change was reverted.

**Not proven.** No duration is claimed: JVM tests use a fake clock, and the real figures are a phone's (row 2.8k-a). That R8 removes the logger relies on `BuildConfig.DEBUG` being a constant false in these build types, which the APK check observed, not the tests. `first.provider` includes whatever `observeConversations` does before its first value, including the preview derivation: read it with `derive.previews`, not instead of it.

**Measured on the owner's phone (row 2.8k-a, and with it rows 2.8h-a and 2.8-f).** 2026-12-28, Pixel 9 Pro, Android 17 (API 37), debug build `0.1.0`/`1` signing `d01cf40c` installed 2026-12-27 23:34:17, from `main` at `7dd3572`; 2,546 conversations, 14,479 SMS rows, 175 blank-snippet threads. **Five cold opens**, each `am start -W` reporting `Status: ok` and `LaunchState: COLD`, `TotalTime` 638-670 ms. Stage durations across the five, in milliseconds: `activity.created` 0; `db.open` 77-130; `derive.previews` 25-34 (`blank=175`, `cached=0`); `first.provider` 242-330; the three Room sources and `first.categories` 1247-1799; `first.inbox` 4549-5411 at `rows=2546`, logged at t=5141-6008 from process start.

**Which stage is the slow one: none of the candidates.** `db.open` is under a seventh of a second, and the first Room `first.*` line lands at t=1849-2328, so the first query with SQLCipher key derivation costs about 1.4-1.9 s and **has finished roughly three seconds before the inbox first emits** -- ADR-0036's question (row 2.8h-a) is answered in the negative: the database is not still opening when the inbox collects. `derive.previews` is 25-34 ms over 175 blank threads, so the preview derivation is not the cost either. What remains is the interval **after every source has answered and before the inbox emits**: 2818, 3554, 3682, 3871 and 3994 ms across the five runs, 55-73 % of `first.inbox`, covered by no stage this instrumentation defines. **The cause is not attributed here** (docs/10 §4 rule 11): these numbers locate it, they do not name it. Row `perf-inbox` asks about the combine in `ObserveInbox` from the other direction and is the place to settle it.

**Row 2.8-f's "5 to 10 seconds", resolved: both figures were true of different things.** The window is on screen in about 0.66 s (`TotalTime` 638-670 ms) while the list does not hold the inbox until 5.1-6.0 s after process start, so a user timing "when it opens" and `am start -W` measure opposite ends of the same cold open. A **warm** open -- process alive, activity recreated -- displayed at +100 and +102 ms, was fully drawn at +485 and +415 ms, and re-emitted the inbox in 280-345 ms with `derive.previews` at 0 ms and `cached=175`. A **hot** open, nothing recreated, was 31-34 ms and produced **no** `SmsOrg/Perf` line, which is how a hot start is told from a warm one rather than from its number. The `Fully drawn +8 s 693 ms` and `+423 ms` above predate this build and are superseded by these.

**One non-measurement, recorded because it looked like one.** Three warm runs taken by calling `am start` while the activity was **already foregrounded** reported `Status: ok`, `TotalTime: 0`, `LaunchState: UNKNOWN (0)` and no stage line, because nothing was recreated: a zero that means "nothing happened" and reads as a very fast warm open (§7.4). The warm figures above were taken by backgrounding with `KEYCODE_HOME` first.

### 3.24 Per-channel notification switches (TC-NOTIF) — step 2.10

FR-S12 (ADR-0041). Test classes in `core:domain`, `core:datastore`, `:app` and `feature:settings`.

| ID | Case | v1 |
|---|---|---|
| TC-NOTIF-01 | A message on a channel the user switched off is stored and **not announced**, by both arrival paths; one still on notifies | ✓ |
| TC-NOTIF-02 | The switch suppresses the notification **and nothing else**: the label is saved, the row marked seen (not read), and an archived thread still comes back | ✓ |
| TC-NOTIF-03 | The switch is asked about the verdict this message was classified as — the same one the notification is built from | ✓ |
| TC-NOTIF-04 | A preference that cannot be read **notifies**, reports the failure, and still stores and labels the message (fails open) | ✓ |
| TC-NOTIF-05 | Precedence: a blocked sender and a muted thread each answer before the switch is asked; a switched-off channel does not stop either being asked | ✓ |
| TC-NOTIF-06 | A channel switched off survives a restart; switching one back on removes only it | ✓ |
| TC-NOTIF-07 | Stored by `MessageChannelId.name`, never by ordinal | ✓ |
| TC-NOTIF-08 | A stored name this version does not know is dropped, not fatal, and left on disk so an upgrade restores the choice | ✓ |
| TC-NOTIF-09 | An unreadable or corrupt preferences file means **nothing** is switched off; a non-IO failure still propagates | ✓ |
| TC-NOTIF-10 | Each Settings row label is word-for-word the Android channel name, and each channel's Android id comes from the shared `MessageChannelId` | ✓ |
| TC-NOTIF-11 | `send_failed` is not switchable, no arriving message maps to it, and switching one channel off silences exactly the verdicts that post on it | ✓ |
| TC-NOTIF-12 | Four switches, on until chosen, each stored independently; the screen shows what the store says, not what was tapped | ✓ |
| TC-NOTIF-13 | A channel **Android** blocks reads off, is not tappable, and says who turned it off; the app being blocked entirely is one banner, not five notes; the system state is re-read when the screen returns | ✓ |
| TC-NOTIF-14 | "Failed to send" is a row with a reason and **no switch**, and nothing on the screen can switch it off | ✓ |
| TC-NOTIF-15 | Screenshots, light and dark, of the three states that must look different: switched off here, blocked by Android, the whole app blocked (6) | ✓ |

**What the mutants showed** (`docs/10` §4 rule 6). Each was applied to the shipped
code and watched to fail; none is a prediction.

| Mutant | Tests that failed | What it printed |
|---|---|---|
| `channelAllows`'s `getOrDefault(true)` → `getOrDefault(false)` (fail-open → fail-closed) | 1 — TC-NOTIF-04's "notifies, and says so" | `expected: 1 / but was: 0 / iterable was: []` on `notifier.shown` |
| The switch hoisted out of the `if` into a fourth early `return` | 3 — the un-archive (TC-NOTIF-02), and both halves of TC-NOTIF-05 | the archived thread stayed archived; the switch was asked before the mute |
| `Switch(checked = wanted)` instead of `wanted && systemAllows` | 2 — both halves of TC-NOTIF-13 | the blocked row read **on** |
| One row label changed from "Promotional" to "Promotions" | 1 — TC-NOTIF-10 | the two modules' strings no longer matched |

**The second mutant is worth reading twice, because it corrected this step's own
claim.** The test named "suppresses the notification and nothing else" does
**not** catch it: a `return` placed after `saveLabel` and `markSeen` leaves both
of those intact. What always goes is the **un-archive**, because it is the only
one of the three that happens *after* the notification. The test's comment
originally claimed a `return` would take all three; it now says which one it
really takes, and which test catches it.

**What no test here covers, stated rather than implied.** That Android really
does refuse to raise an existing channel's importance is cited from the platform
reference, not tested. A Robolectric test would evidence the shadow's behaviour
and not Android's — §3.9's closed loop, and exactly the kind of platform rule a
shadow simplifies. `NotificationSettingsTest` therefore sets the system state as
a value rather than reading it from a shadow: what it tests is that the *screen*
says the right thing about each state. That `PlatformNotificationCapability`
reads the real state correctly is a device row.


## 4. Regression strategy

1. **Golden corpus** (TC-CL-15): synthetic CSV in the repo; must stay 100 %. Every misclassification Naruto reports becomes an anonymised row here.
2. **Accuracy trend** (TC-CL-16): CI cannot see the real corpus, so Naruto runs `accuracyTest` locally before merging classifier changes; the result is pasted into the PR description. The report is safe to paste by construction — it prints counts, row numbers and sender *kinds* only, never a body, an address or an extracted code (TC-ACC-04), so a misclassified row is looked up by number in the local corpus. A drop of more than 0.5 points blocks the merge.
3. **Screenshot baselines** (TC-UI): Roborazzi compares against committed images; intended UI changes update the baseline in the same PR.
4. **Migration tests** (TC-DB-02) for every schema version ever shipped.
5. **Bug = test.** No bug fix merges without a test that failed before the fix.

## 5. CI pipeline (GitHub Actions)

**The gate (step 2.30, ADR-0056).** "Run the gate" means **`tools/gate.sh`**, with no arguments: every check CI runs before a merge, in five groups (`build`, `unit`, `tools`, `powershell`, `static`), and nothing else. **It is the only definition of what CI runs** (what the gate *should* contain is this section's to say, and nothing checks `gate.sh` against it: a check named here and missing from `gate.sh --list` is an omission to add, docs/10 rule 14): `ci.yml` and `powershell.yml` run `tools/gate.sh <group>` and no check of their own, so a step cannot be in CI and not in the gate. `tools/test_gate.py` fails if a workflow runs a check directly, if a group is defined and never run by CI, or if a `test*` / `mutants*` script under `tools/` is run by neither the gate nor the emulator workflow (the second list is named in the test, with a reason for each). It ends with one line: how many steps passed **in full**, failed, or were **NOT A FULL RUN**. **Exit 0 is a pass in full; 1 a failure; 3 means nothing failed but the run covered less than CI** (a step needed something the machine lacks and the runner opted out with `ALLOW_NO_PWSH=1`). **A green that covers less than CI's is never exit 0.** The emulator jobs in `launch-smoke.yml` are not part of the gate (they need an emulator, and several are report-only). **One skip is deliberate and stays:** `accuracyTest` without `-Pcorpus=` skips its one test, because the corpus is real SMS and never in git or CI; it prints `NOT A FULL RUN: accuracyTest was given no -Pcorpus` first, so the `BUILD SUCCESSFUL` after it is not read as a measurement. The other `Disabled` test (`TC-OTP-10`) is a scheduled feature, not a missing prerequisite. Before this step the local gate that sessions ran by hand was a private list that omitted the device-script tests and mutants, and `tools/test_check_no_debug_tools.py` was run **by nothing at all**.

What `.github/workflows/ci.yml` actually runs, as of step 1.4c. The single
`check` job this section described until then was never built that way; three
jobs were, so that they fail independently and in parallel.

| Job | Trigger | Steps |
|---|---|---|
| `build` | every push / PR | `assembleDebug`; then **`:benchmark:assembleBenchmark :app:assembleBenchmark`**; then **`:app:assembleRelease`** (its finalizer `verifyNoDebugToolsRelease` fails the build if the release APK carries the debug-only injector, and the step greps for the checker's `0 marker(s)` line so a check that looked at nothing is not a pass); then `:benchmark:connectedBenchmarkAndroidTest --dry-run` (resolves `benchmarkTestedApks`, which assembling does not); then `apksigner` on both benchmark APKs |
| `test` | every push / PR | `test`, then `verifyRoborazziDebug` -- separate because `test` alone runs the screenshot tests without comparing anything (§3.12) |
| `lint` | every push / PR | **runs `tools/gate.sh tools` then `tools/gate.sh static`, which are these steps (ADR-0056):** `tools/check-module-boundaries.py`, `tools/check-adr-index.py` (and its tests), `tools/corpus/test_anonymise.py`, `tools/ml/test_train_text_classifier.py` (data preparation only; training needs TensorFlow and the owner's corpus and is never run in CI), `tools/device/test_device_scripts.py` and `tools/device/mutants_device_scripts.py` under the runner's `pwsh`, which **fail without it** (they used to skip unless `REQUIRE_PWSH=1` was set; step 2.30) (§5.3; they run `Shot` against a fake `adb`, and no other device-script function), `ktlintCheck`, `detekt`, `lint` |
| `powershell` (`.github/workflows/powershell.yml`) | every push to `main` / PR, and by hand | `pwsh --version` (so a runner without it fails loudly); `tools/test-check-powershell-parse.sh` and `tools/mutants_check_powershell_parse.py` (the verdict logic against a **fake** `pwsh`, seven mutants, all killed); then `tools/check-powershell-parse.sh`, which runs PowerShell's own parser (`tools/check-powershell-parse.ps1`, `Parser::ParseFile`) over **every tracked `*.ps1`** and fails on any error. **A parse that reported on no file, or on fewer files than it was given, is exit 2, never a pass.** It parses its own driver too. Added because `tools/device/device-report.ps1` once shipped a one-character syntax error that 25 string-check tests and 23 killed mutants passed on (§5.3). **Seen red on a known-bad file and green on a good one** (the repository's standard for a check, §5), on the runner's own PowerShell 7.6.11, one run each: **green** run 51064879783 (2 files parsed, 165 and 1,368 tokens, `OK: 2 file(s) parse with no errors`); **red** run 51064942171 on a scratch branch (`smoke/pwsh-parse-bad`, the `.ps1` as of `2ef880c`), failing in the parse step with `line 545 col 54: Variable reference is not valid`, which is exactly the error found by hand. The scratch branch `smoke/pwsh-parse-bad` is **deliberately kept**: it carries a known-bad `.ps1`, so that the job can be seen red again, and it **must never be merged** (do not delete it). **The wrapper owns the verdict**: the driver also exits 1 when a file fails to parse, but the wrapper never relies on that alone (it counts the lines the driver reported), so the decision must not be moved into the driver's exit code. **The job parses on PowerShell 7.6.11 only.** Both `.ps1` files were scanned for syntax that only parses on 7.x (`??`, the ternary, `&&`/`\|\|`, `$PSStyle`, `-Parallel`, `using namespace`) and none was found, which is **not** "parses on 5.1": nothing available here can produce a 5.1 parse. One run each is not a flakiness measurement, and it has not yet run on `main`. Whether it is a **required** check is branch protection, the owner's setting, not this file's. It checks that every tracked PowerShell file **parses**; it does not run any of them |
| `instrumented` (`.github/workflows/launch-smoke.yml`, second job) | **runs on pull requests and can go red there (step 2.8s); cannot block a merge**, see "What a red check means" below. Also pushes to `main`, `smoke/**` and by hand. Replaces "not built" for the instrumented tests; nightly Gradle Managed Devices stay the plan for a wider matrix, and §7 the queue meanwhile | `tools/smoke/test-instrumented.sh` (the script's verdicts and its stack excerpt against a fake `adb`) and `tools/smoke/mutants-instrumented.py` (13 mutants behind an identity control, all killed; ADR-0057); then a clean API 34 emulator: `tools/smoke/instrumented.sh` installs the debug and test APKs, runs every instrumented test under `app.smsorganizer` **except** the `spike` probe package, and decides from what **each test reported** (`am instrument -r`), never from an exit code. **Zero tests reported is exit 2, not a pass**; a crash after a passing test is still a failure. Seen red on a build known to be bad and green on one that is not: see below |
| `launch` (`.github/workflows/launch-smoke.yml`) | **runs on pull requests and can go red there (step 2.8s); cannot block a merge**, see "What a red check means" below. Also pushes to `main`, `smoke/**` scratch branches (which exist to prove it can fail) and by hand | `tools/smoke/test-launch-smoke.sh` (the script's pass/fail logic against a fake `adb`); then a clean API 34 emulator: install the debug APK with **nothing granted**, launch `MainActivity`, wait ten seconds, **fail if the process is gone or the crash buffer names the app** (exit 1), and treat a failed install or an already-granted permission as a failed *precondition* (exit 2), never as a pass |
| `first-paint` (`.github/workflows/launch-smoke.yml`, third job) | **report only; gates nothing.** **Cannot fail a pull request: it does not run on one.** Pushes to `main`, `smoke/**` and by hand | `tools/perf/test_first_paint_report.py` and `mutants_first_paint_report.py` (the report's own tests, and 14 mutants that must each fail them); then a clean API 34 emulator: `tools/perf/first-paint.sh` seeds a synthetic inbox of the cross of cells in §3.23 into the real provider, reads it as a cold open does, and writes counts, growth ratios and a verdict to the run's summary and to `first-paint-logs`. **Counts are the measurement; no duration is printed and no figure is a phone figure.** **Not yet run in CI**: its first run is the evidence that it works there |
| `seeded` (`.github/workflows/launch-smoke.yml`, fourth job) | **report only; gates nothing.** **Cannot fail a pull request: it does not run on one.** Pushes to `main`, `smoke/**` and by hand | `tools/smoke/test-seeded.sh` (the script's verdicts against a fake `adb`) and `tools/smoke/mutants-seeded.py` (19 mutants that must each fail them); then a clean API 34 emulator: `tools/smoke/seeded.sh` seeds a synthetic inbox through instrumentation, opens the app on it, saves a screenshot and a `uiautomator` dump of the inbox and of each tab, reads the app's own `ObserveInbox`, then inserts two messages **after** the first scan and watches whether the scan moves them. Exit 1 = the app is broken on a non-empty inbox, exit 2 = a precondition failed or nothing was measured (zero tests, zero rows, an empty screenshot, no conversation observed). See "The seeded-inbox stage" below for what it proves and does not. |
| `walk` (`.github/workflows/launch-smoke.yml`, fifth job) | **runs on pull requests and can go red there (step 2.11); cannot block a merge**, see "What a red check means" below. Unlike `seeded` it asserts. Also pushes to `main`, `smoke/**` and by hand | `tools/smoke/test_walk.py` (a fake `adb` that behaves like a small app, one scenario per way the app can be wrong: 64 scenarios) and `tools/smoke/mutants-walk.py` (58 mutants, **behind a mandatory identity control**; **the "24 mutants killed" this row used to carry, from step 2.8n, was vacuous** -- see "The screen walk"); the scenarios in the separate `walk-verdicts` job and the mutants in `walk-mutants` (a couple of hours on four CPUs), neither with an emulator; then a clean API 34 emulator: `tools/smoke/walk.sh` seeds the inbox and walks nine sections (conversation screen with TC-READ-09, OTP chip, Move to, blocking, a short-code block, search, settings and dark mode, selection, mark-everything-read), asserting what each shows. Exit 1 = a screen was reached and showed the wrong thing; exit 2 = not measured (a label it had to tap was not found, a keyguard, an unreadable dump, a seeder that wrote less). Every dump's text and every PASS/FAIL line is in the job log. See "The screen walk" below. |
| `release` | **not built.** Arrives with the first tag | |

**The emulator job's next stage: seeding a synthetic inbox (PR 1 is a spike, report only).** Every defect found by the owner's phone in the week of
2026-12-14 was found by a person looking at a screen and by none of the eight steps above. The job grows stages after the launch check, in the same
workflow, on the same emulator. **PR 1 asserts nothing and changes no verdict:** `tools/smoke/spike.sh` runs three probes and writes what it saw to the
run's summary and to `launch-smoke-logs` (`spike-report.md`). The three questions, and what was run to answer each:

1. **Can the SMS role be granted without a dialog?** `cmd role add-role-holder --user 0 android.app.role.SMS <package>`, then `dumpsys role` to see the
   holders. (`DefaultSmsRoleTest` already uses `cmd role`; there is no `get-role-holders` subcommand.) What this costs: the role dialog and the
   "become default" screen stay untested here, and they are device-row material.
2. **Can `adb shell am broadcast -n` reach a NON-exported receiver?** Two receivers in the **test APK** (never installed outside a test run), identical
   but for `android:exported`; the exported one is the control, because a negative on the other means nothing unless the method can deliver at all. This
   decides whether a seeding receiver may exist in a debug build **the owner runs on a daily phone**: if the shell can reach a non-exported receiver,
   the receiver cannot be non-exported, and seeding is done by instrumentation, never by an exported receiver (any app on the phone could then write
   into the owner's inbox).
3. **Does the emulator's provider leave a thread's snippet blank over readable messages** (TC-READ-07)? `ProviderShapeSpikeTest` writes synthetic SMS,
   a captioned MMS, an image-only MMS and an RBM-agent MMS with a bot-message part, as the default app, and logs what the *provider* made of each
   (counts and flags, never text). If it does not, "blank preview" is not emulator territory and the next PR shrinks to the unread badge alone.

**The spike's answers (PR #89, run 49660449854 on `smoke/emulator-seed-spike`, job 152957296071, 2026-12-15, API 34 `google_apis` x86_64; read from the job log, because the `launch-smoke-logs` artifact is on a host this session cannot reach):**
1. **Q1, the role without a dialog: yes.** `cmd role add-role-holder --user 0 android.app.role.SMS app.smsorganizer.debug` printed nothing, and `dumpsys role` went from `holders=com.google.android.apps.messaging` to `holders=app.smsorganizer.debug`.
2. **Q2, can `am broadcast -n` reach a NON-exported receiver: NO.** "The control was reached and the non-exported probe was not. The method works and non-exported is refused": the exported control logged `receiver-reached name=ControlReceiver exported=true`, the non-exported `ProbeReceiver` logged nothing, and both `am broadcast` commands printed `Broadcast completed: result=0`, which is why that line proves nothing about delivery. **What this settles:** a non-exported receiver is not reachable from the shell, so the shell cannot seed an inbox through one; **what it does not license:** an exported component. The rule above stands: seeding is done by instrumentation, never by an exported receiver.
3. **Q3, does the provider leave a thread's snippet blank over readable messages: yes.** `blank-snippet-threads=3`: the three MMS threads (captioned, image-only, RBM-agent) came back `snippetBlank=true` and the three SMS threads `snippetBlank=false`; an `update` of the snippet was refused (`blank-snippet-by-update=refused:SQLiteException`). So "blank preview" **is** emulator territory.

**What this will never be, and so what always needs a real phone and a real inbox:** any data shape nobody has seen yet (the owner's inbox is the
corpus nobody else has); Google Messages, or any other app, as the default SMS app, and whether the platform refuses a write from an app that is not;
RCS and whatever another app mirrors into the provider; a vendor's own provider changes and permission screens; real GPU, font and compositor output
(a word drawn over a picture is Roborazzi's and the owner's, **not** approximated by comparing node bounds, which would report green without
checking the named thing); absolute time on a phone (a software-rendered emulator gives growth with size and a step between commits, a floor, and
**no figure here is a phone figure**); notification behaviour on a real device; an inbox of tens of thousands of threads of mixed history.
**Every new shape the phone shows becomes one more fixture**, and a check enters the gate only after it has been seen red on a build known to be bad
and green on one that is not, as `launch` did.

**The `instrumented` job's red/green record** (2026-12-16, API 34 `google_apis` x86_64, GitHub-hosted KVM runner):

| Build | Run | Verdict from the job's own log |
|---|---|---|
| `smoke/instrumented-bad`: `main` plus the job, without the role fix (#93) | 49694488630 | `ran=2 ok=0 failed=2`: `DefaultSmsRoleTest#grantingTheSmsRoleLeavesReadOnlyMode` FAIL, `#losingTheSmsRoleReturnsToReadOnlyMode` FAIL; exit 1 |
| `smoke/instrumented-good`: the same plus #93 | 49694494607 | `ran=2 ok=2 failed=0`: both OK; exit 0 |

That is the standard `launch` met: red on a build known to be bad, green on one that is not. **It does not make the job a gate.** Until it has run on `main` without flapping it stays report-only, and TC-ROLE-02/03 stay "re-run needed" in §3.5 and §7.3 until #93 is on `main` and a run of `main` is quoted there. **What this job still cannot say:** one API level, one image, and the tests it runs are only those that exist (two, today); a defect on a shape nobody has seeded is still the owner's phone's to find.

### What a red check means (steps 2.8s and 2.11)

**`launch`, `instrumented` and `walk` run on pull requests. These checks can go red on a pull request, but cannot block a merge.** That is all "gate" means on this project. Blocking needs both a `required_status_checks` rule naming the
checks **and** the ruleset's enforcement enabled, and neither is a change this project's sessions make. The ruleset "Protect main" (read by the coordinator, 2026-12-22) has enforcement disabled and holds three rules
(`deletion`, `non_fast_forward`, `pull_request`), none of them a status-check rule; it has no bypass actors. Its `required_approving_review_count` is 0 with `require_extra_approval_for_unattributed_changes` true; what
that combination does here is **not verified**.

**Every other job cannot fail a pull request, because it does not run on one**: `seeded` (asserts nothing about what
the app shows), `first-paint` (a report: `first-paint.sh` does not pass `--gate`, so a red check in it exits 0; it goes red only on a void run or a failed precondition), `walk-mutants` (hours), and `walk-verdicts` (about 12
minutes in CI). A green tick on a pull request therefore says **nothing** about what those would have found.

`spike.sh` left the `launch` job: its questions were answered (PR #89) and its probes assert nothing. The one thing it did was exit 2 if the APKs did not install; `launch-smoke.sh` still does that for the debug APK, seen below.
The test APK's install is `instrumented.sh`'s precondition (exit 2).

**Step 2.11 put `walk` on pull requests**, at the owner's request.

*What it catches that the other two do not.* On a planted defect (opening a thread no longer marks it read, TC-READ-09) `walk` failed and `launch` and `instrumented` passed: seen twice, in [51152734623](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152734623) and, through the `pull_request`
trigger itself, in [52128237880](https://github.com/AmithPenumudi/sms_organizer/actions/runs/52128237880) (job `screen walk`: 52 PASS, 2 FAIL; control PR #132, a draft, closed unmerged; branch `smoke/2.11-bad-walk` kept). Green through the same trigger: [52128297039](https://github.com/AmithPenumudi/sms_organizer/actions/runs/52128297039) (54 PASS, 0 FAIL).

*What it costs in waiting.* The jobs run side by side, but `walk` is much the longest, so it sets when a pull request is fully checked. On [52128297039](https://github.com/AmithPenumudi/sms_organizer/actions/runs/52128297039) all checks were done **3 min 27 s** after the push without `walk`
(the last was `lint`) and **14 min 25 s** with it (`walk` itself ran 14 min 19 s): **about 11 minutes later**. That change touched no Kotlin, so CI was quick. On three pull requests that did, CI's last job finished
about 4.5, 6.4 and 8 minutes after the push, which would make the extra wait **about 6 to 10 minutes**; that is arithmetic on separate runs, not a measurement of one. Every pull request pays it, including a docs-only one.

*What it does to the chance of a spurious red.* There are now three emulator jobs on a pull request instead of two, so there is one more chance per run of an infrastructure failure such as the corrupt emulator download below.
**The rate of that is unmeasured, and so is the combined one.** `walk` also has its own way to go red without the change being at fault: it exits 2, red, when it could not measure, and its rows' order varies between runs. The
scroll written for that (run 50873367826) had not been seen to fire on a real screen when this was written (it could not: see step 2.14 below), which was one of the two reasons for holding `walk` back in step 2.8s. Read the log before believing a red.

**Closed by step 2.14, and the reason given here was wrong.** This said the scroll had never executed on a real screen because **the shipped fixture cannot produce** a row below the first screen. That was true of the fixture and **was not why it never fired**:
the swipe started at x=540, y=1800 on a screen 320 pixels wide and 640 high, so it could not have scrolled on any fixture. See "The walk's scroll on a real screen (step 2.14)".

**Red and green, step 2.8s** (API 34 `google_apis` x86_64, KVM runner; the planted defects are on `smoke/2.8s-*` branches, **kept and never merged**):

**Every run below reads `cancelled` at run level, because the other, long jobs were stopped on purpose once the job under test had concluded. The evidence is the conclusion of the job named in each row.**

| Job | Build | Run | What the job's own log said |
|---|---|---|---|
| `launch` | green: the branch | [51152766796](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152766796) | passed |
| `launch` | `smoke/2.8s-bad-install`: APK truncated to 1000 bytes | [51152708681](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152708681) | `PRECONDITION FAILED: the APK did not install`, exit 2 |
| `launch` | `smoke/2.8s-bad-launch`: `MainActivity` throws on a fresh launch | [51152714128](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152714128) | `FAIL: the crash buffer names the app`, exit 1 (`instrumented` failed in the same run too) |
| `instrumented` | green: the branch | [51152766796](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152766796) (attempt 2) | passed |
| `instrumented` | `smoke/2.8s-bad-role`: the app never sees itself as the default SMS app | [51152729166](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152729166) | `ran=9 ok=4 failed=5`, all five role-dependent, exit 1 (`screen walk` and `first-paint` also failed) |
| `walk` (record only) | green: `main` at `c249d0b3` | [51152883085](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152883085) | 54 PASS, 0 FAIL, every section measured |
| `walk` (record only) | `smoke/2.8s-bad-walk`: opening a thread no longer marks it read | [51152734623](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51152734623) | 52 PASS, 2 FAIL, both TC-READ-09 (the tab's count and the row's badge stayed), exit 1 |

**A way these checks go red that is not the app.** Attempt 1 of the green `instrumented` job failed before any test ran: the emulator package download was corrupt (`Error reading Zip content`), and the one job was re-run.
A red check on a pull request is read from its log before it is believed, and an infrastructure failure is re-run, not worked around. How often this happens is **not measured**, and it wants watching before anything is ever required to pass.

### A Robolectric jar that 404s is the container, not the diff (step 2.10)

`CallStateRefreshTest`, `ManifestPermissionsTest` and `AudioModeCallStateRepositoryTest` fail in a cloud session's container when the Robolectric API-28 `android-all` jar cannot be fetched. **That is the session's
network, not the change under test**, and step 2.10 settled it three ways on one branch: the diff touched none of the three classes; a jar **already in that container's `~/.m2`**, and therefore certainly published,
also 404s from there; and CI's own `test` job passed on the identical commit
([run 51555898001](https://github.com/AmithPenumudi/sms_organizer/actions/runs/51555898001/job/159338969600) on `aec1fc7`).

**Confirm the classes are untouched and let CI rule; do not spend the time fetching the jar.** The 2.10 session tried the download six times before checking whether a known-good artifact 404s too. That check takes a
minute and ends the question, and it generalises: when a dependency will not resolve, ask first whether *anything* resolves, because a network answer and a coordinates answer look identical in a single failed fetch.

### The seeded-inbox stage (`seeded`, report only)

`launch` opens the app on an empty inbox; every defect the owner found in the week of 2026-12-14 was found on a screen with messages on it. `seeded` opens it on a
non-empty one. **It asserts nothing about what the app shows and gates nothing.** It enters the gate only after a run has been seen **red on a build known to be wrong
and green on one that is not**, and that run is recorded here. **That record does not exist yet** (see "Red/green record" below).

**What it does.** `app.smsorganizer.seed.SeedInboxTest` (a fixture, in the test APK) writes, as the default SMS app, 28 SMS rows and one MMS: a bank-style sender with a DLT
header (two messages), an OTP, a promotional sender, two plain numbers (three unread on one), one thread of **20** messages (the `newestByThread` shape), and an RBM agent
(ADR-0029, ADR-0030) as a base32-addressed MMS thread. Everything is invented; the senders are DLT-shaped and name no brand. `tools/smoke/seeded.sh` then opens the app, saves
`01-inbox-personal`, `02-inbox-transactions`, `02-inbox-promotions` (a PNG and a dump each) and a report to `build/smoke/seeded/`, reads the app's own inbox through
`ObserveSeededInboxTest` (one `INBOXOBS` line per conversation: category, unread count, name, whether the OTP code is still in the preview), seeds two more messages and watches
for `WATCH_SECONDS` whether they leave Personal. That last part is the question step 2.8d (ADR-0033) is meant to answer and that nothing but JVM tests has asserted.

**The fixture has no `TC-` id and is not a test of the app.** It asserts only that it seeded what it was asked to; a `TC-` id is a claim about the app's behaviour, and a fixture
that checks itself would inflate the record. A test that asserts something the *app* does on the seeded inbox gets an id, allocated by the owner of the catalogue.

**What it proves, when green:** the debug build installs, takes the role, survives a first scan over 28 rows and an RBM-shaped MMS thread, is still running with an empty crash
buffer after the inbox, the Transactional tab and the Promotional tab were opened, and the model the screens are drawn from returned at least one conversation. Exit 0 is
**"the stage ran"**, not "the inbox looks right".

**What it does not prove.** (1) **A screenshot is evidence only once a person has opened it, and a cloud session may not be able to** (§5.1: artifacts are served from a host the proxy refuses). So the
screenshots are uploaded for a person with a browser, **and nothing the stage reports depends on them**: the texts each dump holds and the `INBOXOBS` lines are in the job log,
which a session can read. A capture taken with the keyguard up is a precondition failure (exit 2), not a screenshot. (2) `INBOXOBS` is the **model, not a screen**: it can say which tab a conversation is in and not how anything is drawn.
(3) **Opening a thread clears its badge (TC-READ-09, ADR-0032) is not exercised**: it needs a tap into a thread and a read-back of the row, which the stage does not do. (4) Selection
mode, Move to..., blocking, search, settings and dark mode are not walked. (5) Seeding is raw provider writes: it is **not** the receive path (`SimulateIncomingSms` is), and a message
that arrives through the radio is not tested here. (6) One API level, one image, no Google Messages, no real inbox. (7) Wall-clock seconds from a software-emulated image are not phone
figures: the report asks for the **order** of the lines, and the 20-message thread's cost is in rows returned (§3.23), never in the emulator's milliseconds.

**What was run on the script's own logic** (a cloud session, 2026-12-16): `tools/smoke/test-seeded.sh`, 25 checks against a fake `adb`, and `tools/smoke/mutants-seeded.py`, 19 mutants each applied to a copy of `seeded.sh` and each to be seen failing those tests (19 killed, 0 survived, 0 rejected as not parsing, on the final script). That is evidence about **the script's verdicts**, not about the app.

**A way this stage lied to itself, found by its own first run: it exited 0 while observing nothing.** The first version looked for tabs named "Transactional" and
"Promotional"; the app's own strings are "Transactions" and "Promotions" (`inbox_tab_transactions`, `inbox_tab_promotions`). It found neither, wrote "not found, so not
opened" into the report, and **the job went green** (run 49913692160): every tab but the first was silently unvisited, and the report still ended "7 conversation(s) observed".
A stage that reports success while it has looked at a third of what it was built to look at is the §5 pattern again. **It is now exit 2 when no category tab could be opened**,
the labels are the app's own, and the tab row is scrolled once when a tab is off screen (it scrolls, `InboxTabs.kt`). Neither a test nor a mutant existed for this until the run
exposed it; both do now. **The general rule:** a stage that is meant to look at N things must fail when it looks at none of the ones it was added for, not only when something
crashes.

**A trap, and the best one this stage found: a seeded sender one character off the DLT shape is classified *correctly*, and the result looks exactly like a labelling bug in a feature
that was just shipped.** Two late senders with a seven-character brand sat in Personal after a catch-up that had demonstrably run, and the first reading was that step 2.8d did not reach
provider-inserted messages. It was test data. **The giveaway is `Reason.DEFAULT`, not a missing label:** an unlabelled conversation reads `NOT_SORTED_YET` through `ExplainCategory`, a
sender the parser cannot read reads `DEFAULT`, and `ObserveInbox` shows `PERSONAL` for both. The `ScanCatchUpProbeTest` reading is what told them apart and is the first thing to reach for
next time. **Read `SenderParser` before seeding a header** (two letters, a hyphen, a brand of two to six letters or digits, optionally `-T|S|P|G`); `SeedInboxTest` now asserts that every
sender it writes parses as something other than `UNKNOWN`, so this cannot recur silently. The corrected senders (`AX-LATEBK`, `BZ-LATEPR`) and what they did are recorded below.

**What the first runs observed** (the `seeded` job on `smoke/seeded-inbox-stage`, runs 49913692160, 49918749983 and 49923751281, API 34 `google_apis` x86_64, GitHub-hosted KVM
runner, read from the job logs; **no screenshot was opened by the session that wrote this, so every screen statement is a `uiautomator` dump's text**; one image, three runs, report only):

- The seeded inbox opened, the app stayed alive, the crash buffer was empty. The Personal, Transactions and Promotions dumps carried the seeded rows; the Promotions tab's own
  badge text read "Promotions 1" only once that tab was open (the tab row scrolls; whether it was off screen before is not established).
- `ObserveInbox` (the **model**, not a screen) put the DLT-style bank sender, the OTP and the 20-message thread in Transactional, the promotional sender in Promotional, the two plain
  numbers in Personal, and the RBM agent (ADR-0029/0030) in Transactional **under the name "Demo Business Agent"**, not in Personal.
- **The OTP row showed its code in the list** (the dump text and the model's preview). FR-S11 masks only while a call is in progress and only when the setting is on, so this is the
  specified behaviour; whether it should be is a product decision and no test asserts masking in the list.
- **Two messages inserted after the first scan (step 2.8d, ADR-0033) stayed in Personal, and that was the seeder's doing, not the app's.** The probe (`ScanCatchUpProbeTest`, read-only,
  ending in one hand-called `catchUp()`) read, from WorkManager and `ExplainCategory`: `isNeeded=false`; `inbox-scan` SUCCEEDED; `inbox-catchup` ENQUEUED then SUCCEEDED 60 s later; the two
  late threads had a **written label whose basis is `DEFAULT`**, not "not sorted yet"; and a hand-called `catchUp()` labelled 0 messages (the checkpoint was already past them). So the
  catch-up ran and labelled them. **They came out `DEFAULT`/Personal because the seeded senders were not valid headers:** `SenderParser` reads `^([A-Z]{2})-([A-Z0-9]{2,6})$` (brand of two to
  six characters), and `AX-LATERBK` and `BZ-LATERPR` have seven, so they parse as `UNKNOWN`, which the classifier labels `DEFAULT`. The early senders (`VM-TESTBK`, `BZ-SHOPLY`, six) parse and
  were classified by content. The rules were working. See "A trap" below.
- **With valid senders (`AX-LATEBK`, `BZ-LATEPR`; run 49930231276) the catch-up did move them.** In the watch that began right after the late insert, both threads read `PERSONAL` at
  t=1s and `TRANSACTIONAL` and `PROMOTIONAL` at t=61s, their label basis `CONTENT` (the same as the first scan gives the early senders), with `inbox-catchup` ENQUEUED at t=1s and
  SUCCEEDED by t=61s. **That is one positive observation of step 2.8d on one API 34 image, read from the model and not a screen**, and it shows the price named in ADR-0033: a message
  that arrives after the first scan sits in Personal for the catch-up's 60-second delay (a process start's worth, not a measurement) before it moves. It does **not** cover a message
  at or below the checkpoint, a conversation that began before it and was never labelled, or any message that arrives through a radio rather than a provider write.
- **The provider, read directly, keeps a thread's date as the time of the write and its snippet as the last message written**, not the newest by date (a message written as 184 minutes
  old sits in a thread row 4 minutes old; `threadSnippetIsLastWritten=true`). The app shows what the provider holds. A real arrival is in time order, so this is mostly the seeder's
  doing; whether a backup import (FR-B2) writes in that order on a real phone is not established.

**Red/green record: not yet recorded.** Until a `smoke/**` run of this job has been seen to fail on a build that is wrong on a seeded inbox and pass on one that is not, it stays
report-only, as `launch` and `instrumented` did before it.

### The screen walk (`walk`, step 2.8n)

`seeded` looked at the model; nothing had looked at a screen. `walk` asserts three: the **conversation screen** of a seeded thread (it opens, shows its messages, names its sender, and on leaving
it **the thread's unread badge and its tab's count are gone: the emulator half of TC-READ-09**), the **OTP chip** (present, offers `483921`, and that is the code in the body), and **Move to**
(a long press, "More actions", "Move to Promotions": the row leaves Transactions and is in Promotions). **No new `TC-` id**: the walk uses the existing TC-READ-09 and refers to
TC-OTPUI-01 and the Move-to cases' subject without claiming them; an id is allocated, not grepped for.

**The evidence is the job log.** GitHub Actions artifacts cannot be fetched from a cloud session (§5.1), so a screenshot is saved for a person with a browser and **nothing the walk decides
depends on it**: every step prints the texts and content-descriptions the `uiautomator` dump holds, and every assertion prints `PASS`/`FAIL` with what it looked for.

**A label not found is not a pass.** Run 49913692160 of the `seeded` stage looked for tabs the app does not have and exited 0. So here: a label the walk must *tap* and cannot find is exit 2
(not measured); an **absence** (a badge gone, a row left a tab) is asserted only **next to a guard** that must be on the same screen (a missing node on the wrong screen is not an absence: a
test, `back_stays`, is a "back" that goes nowhere and must be exit 2); a dump that does not parse is not an empty screen; and the first scan having finished is a precondition, not an assumption.

**What the first real runs showed** (runs 50094577752 and 50101487266 on `smoke/2.8n-screen-walk`, API 34 `google_apis` x86_64, KVM runner; **every statement is a `uiautomator` dump's text from the
job log; no screenshot was opened**; one image): the second run passed all 17 assertions and the three screens behaved as asserted. In the first run the walk failed one assertion, and **the
assertion was wrong, not the app**: it looked for the code in a *text* node, and the real dump exposes a message bubble as a **content-description** (`Received: <body>, <time>`). The fake `adb`
had been written by the same hand with the same belief, so the fake and the script agreed with each other and were both wrong: **a fake that models the app as its author imagined it can only
confirm the author's picture**, and it took one run against the real app to correct it (the fake now mirrors the real dump). Neither the tests nor their mutants could have found it.

**A lead found alongside, and not fixed here: after an import, message dates play no part in the inbox order.** `ImportOrderProbeTest` runs the app's real `ImportMessages` on a synthetic
file of six threads in two orders, and reads the provider and then the app's inbox. **Two runs** (50101487266 and 50110410619, the second on the merged head); read this in that light.

1. **Repeated in both runs, all six threads each: the provider stamps every imported thread row "now".** `providerThreadAgeMin=0` for threads whose newest message was 1, 5 and 10 days old
   (`newestMessageAgeMin` 1440, 7200 and 14400). This is its own fact and does not depend on the file: on this provider, message dates cannot order an imported inbox.
2. **Repeated: a thread's preview is the last message written**, not the newest by date (`providerSnippetIsNewestByDate=false` for all three threads of group A, whose file wrote the newer
   message first; `true` for group D, whose file wrote it last).
3. **After an import, message dates play no part in the inbox order, and the order that results is not reproducible on this provider.** Group A (the file writes the oldest thread first) came
   out `A1,A2,A3` in every run, against a date order of `A3,A2,A1`. Group D (the file writes the newest thread first) came out `D3,D2,D1`, then `D2,D1,D3`, then `D3,D2,D1` (runs 50101487266,
   50110410619, 50135736800) from the same file and the same code. **An earlier version of this paragraph said the inbox follows the order threads are written, and that D was right by
   coincidence; that is withdrawn, after the second run contradicted it.** *The tie, observed in the third run:* the probe logged each thread's provider stamp in milliseconds relative to the start
   of the import, and **all six threads, in both groups, carry exactly the same stamp (`-380` ms, that is, 380 ms before the import began)**: a six-way tie, so nothing in the stamps orders them.
   That fits an unstable order among them and is all it says. **Not established:** why the stamp precedes the import (a whole-second truncation of the clock is a guess, untested), and what the app's
   sort does with equal stamps (not read). One run of the stamps; one emulator provider.
4. **Not established:** what order SMS Backup & Restore or any other real backup app writes its file in, so **no claim is made that a real restore is mis-ordered**; and anything beyond **one emulator
   provider** (an API 34 `google_apis` image): a phone vendor's provider may behave differently. It would be its own step if it reaches a real inbox.

**A correction, and the reason this section now has an identity control: the mutant figure first recorded here ("24 of 24 killed", step 2.8n, PR #116) was vacuous.** `mutants-walk.py` wrote each mutated
copy of `walk.sh` into a temporary directory, `walk.sh` finds `uia.py` relative to itself, and so every copy ran with no helper, read every dump as unreadable, and failed the scenario that must pass.
"Killed" meant "the harness is broken". It was found by the control that had been missing: **an unmutated copy of the script, run through the same scenarios, did not give the intended verdicts.** What that
claim never established is that any single assertion in `walk.sh` is pinned by a test. Not affected: the fake-`adb` scenarios themselves (they run on the real tree), the real-emulator runs, and the
`seeded.sh` mutants (`mutants-seeded.py` has no sibling helper; an unmutated copy passes). **Both runners now stop with exit 3 ("harness broken") unless an unmutated copy gives every intended verdict
first**; `mutants-seeded.py` has the same control although its results were sound, because nothing would have caught the day `seeded.sh` gained a helper.

**Step 2.8o walks nine sections** (each restarts the app and runs on its own, so a section that cannot be measured is reported as such and the next still runs; **the exit is 1 if any assertion failed, else
2 if any section was not measured, else 0**). Existing ids, on a real screen for the first time, no new `TC-` id: the conversation screen and **TC-READ-09**; the OTP chip; Move to; **TC-SEL-04**
(back deselects rather than leaving) and **TC-SEL-01** (three conversations selected, deleted, one undo restores all three); **TC-BLK-01** and **-02** (blocking a sender hides the thread and the same brand
by another operator route; the Blocked list holds them) and **TC-BLK-03** (blocking the short code leaves the DLT header that contains the same digits in the list); **TC-SRCH-01** (a body word, a
sender, and a query that matches nothing, so that "found" is not vacuous) and **TC-SRCH-04** (a saved contact's name finds that number's message; the contact is inserted through the shell **and read back**, because
a shell insert into the SMS provider exits 0 and stores nothing, §5.1); **TC-THEME-01..03** (Dark applies at once, survives a restart, "Follow the system" follows `cmd uimode night`; **a dump has no colours, so the screen's
mean brightness is printed into the log and asserted on: about 236-241 light, 28-33 dark**); and **TC-SEL-03** (mark everything read clears every count). **Not walked:** **TC-SEL-02** (not walkable here: opening a
thread already marks it all read, so there is no unread message left to select), the muted and archived part of TC-SEL-03, scroll-to-message on a search result, notification suppression for a blocked sender,
TC-THEME-04 (Roborazzi's, by baseline, step 2.8p: the walk covers the running app and 2.8p the drawn pixels, **two halves of one gap**), and anything needing a phone.

**What the first real runs showed** (CI runs 50754581590 and 50798275533 on `smoke/2.8o-screen-walk-2`, API 34 `google_apis` x86_64, KVM runner; every statement is a `uiautomator` dump's text or a printed
brightness from the job log, **no screenshot was opened**). The first run: **50 PASS, 1 FAIL, one section not measured, and both were this script's own sequencing**. The Undo snackbar of TC-SEL-01
**does not stay**: it was gone between two of my checks, each of which re-dumps a slow emulator, so the guard was missing and the section was not measured, and the three threads were then **really deleted**,
which is why the later search for a body word in one of them found nothing (the FAIL). The second run, after the three were judged on one dump taken at once, Undo tapped straight after, and the section moved
after every section that needs the data: **54 PASS, 0 FAIL, every section measured**, and the body search finds it. **Three of those passes are not established by that run (step 2.14): TC-BLK-01 and TC-BLK-02 "left the list", and "move: the row has left Transactions"** (now TC-MOVE-01). Transactions held seven threads there and about six were drawn, and each absence was judged on the first screen only, so a row that had not gone could have been the undrawn one. The same holds for runs 50754581590 and 50861289261. **What was wrong is the evidence, not necessarily the behaviour**: all three have JVM tests. The other passes stand (TC-SEL-03 reads the tab strip's unread count too; the TC-SEL-01 rows had just been on screen; TC-READ-09 is a two-row list). Other things the dumps showed, offered as observations and not as findings: the Blocked
list shows both operator routes of a blocked brand; a saved contact's name is the row's name and the search result's; and the same thread reads "12:17 PM" in the inbox but "9:17 AM" in search, which
fits the provider stamping a thread "now" (the import-order finding above) while search shows the message's own date. **A destructive step (a delete with an undo window) is judged on one dump and runs last among the
sections that need its data.**

**Recorded as an observation of its own, not only as a test defect (run 50754581590):** the walk expected the Undo snackbar to still be on screen at its third check and it was not, and **three seeded conversations were
really deleted**. By design the snackbar stays ten seconds and the delete reaches the provider after that (ADR-0009), and the walk's checks, each of them a dump, a screenshot and a brightness read on a slow emulator,
outlasted it. So the assumption that failed was the test's. **Open position, no claim:** whether ten seconds is long enough for a person on a slow phone is ADR-0009's decision and the owner's; on a seeded emulator
inbox it cost nothing, on a real inbox it would be three conversations.

**The first controlled mutant campaign for the walk (identity control passed): 58 mutants, 37 killed, 21 survived, 0 rejected.** That is the number; what follows is what the survivors were. They are
information about what the scenarios pin, and the campaign was run on the scenarios as they stood.
- **Masked by a neighbouring assertion** (the scenario broke two things at once, so removing one assertion changed no verdict): the TC-READ-09 tab count and row badge; the move's "left Transactions" and "arrived in
  Promotions"; the conversation header; the chip's label against its description; "three selected" and the three "gone" checks of TC-SEL-01; TC-BLK-01's thread leaving; TC-SRCH-01's no-match control; the
  TC-SEL-03 control and its last tab. **This is the same failure mode as the vacuous campaign in a different costume: a harness agreeing with itself, caught by a control, and caught twice.** Two scenarios (`block_keeps_self`, `tab_count_stays`) had also broken a later
section's assertion, so a second failure masked the first, and two mutants "survived" for a reason that was the fake's and not the script's. **Scenarios that break exactly one of each were added after the survivors were seen** (`tab_count_stays`, `row_badge_stays`, `move_lost`, `move_copied`, `conv_no_header`,
  `chip_label_wrong`, `selected_count_wrong`, `announces_selected` with `delete_keeps:*`, `block_keeps_self` narrowed to the one thread, `search_never_says_empty`, `all_read_at_start`, `allread_rows_promo`),
  each modelling a defect the app could have (the counts and the badges are separate computations; a move can lose or copy a row), **not a case chosen to move the figure.**
- **A real gap:** "the baseline must be light" was pinned by no scenario; **`starts_dark`** (a device already in night mode, where a switch to Dark could not be seen) was added.
- **Open positions, left as they are: guards that are redundant or unreachable.** The seeder's and the import probe's "ran at least one test" checks (a second, independent check catches the same defect: the rows
  written, the printed inbox order); the refusal of an unreadable dump (an unparseable dump answers "no" to everything, so the verdict is the same and only the message differs); the brightness guard inside the dark
  check (the baseline check fires first); the guard in the delete snackbar's absence checks (the Undo tap needs the same snackbar); **TC-THEME-01's "Dark applies immediately" and the chip's "described" code,
  pinned only jointly with a neighbour** (the inbox being dark afterwards; the code matching the body). A survivor of this kind is a statement that two checks guard one thing, and nothing more.

**The rerun of the 21 survivors against the extended scenarios** (64 scenarios, identity control passed first; run in two parts because a scenario was found to mask its own assertion after the first part had begun):
**14 killed, 7 still surviving, 0 rejected.** The seven are exactly the open positions above and are now listed in the runner (`KNOWN_OPEN`, each with its reason): the two "ran at least one test" checks,
the refusal of an unreadable dump, the brightness guard inside the dark check, the guard in the delete snackbar's absence checks, the chip's "described" code, and "Dark applies immediately". A name in that list
that gets killed is reported so the list cannot rot, and **a survivor that is not in it fails the run**. The two TC-READ-09 mutants (the tab count and the row badge) survived the first part of the rerun and
were killed in the second, **after a scenario had to be corrected because it had also broken the later mark-everything-read check and hidden them**: a scenario must break one thing, and the audit that now lists the
assertions each scenario fails is how that was looked for. **What this does not establish:** a mutant killed in the first campaign was killed against the scenarios as they stood then, and a few scenarios were
changed afterwards, so **"every mutant killed except seven" is the claim of a full campaign on the final scenario set, which runs as the `walk-mutants` job and is not claimed here until a run of it is quoted.**
**What the one CI run of that job (run 50861289261, on the head merged with `main`) established before it was cancelled** (at 58 minutes, by the force-push of the branch during the history rewrite, not by a failure):
the identity control passed on the runner, and **21 of the 58 mutants were judged: 17 killed, 4 survived, and all four are among the seven documented open positions** (the seeder's and the import probe's "ran at
least one test" checks, the unreadable-dump refusal, the brightness guard in the dark check); no unexpected survivor among them. **The other 37 were not judged**, so this is partial evidence and not the full
campaign, and a complete run of `walk-mutants` is still to be quoted here.
**The complete run (run 50873367826, on `d428428a`, the rewritten base): `walk-mutants` succeeded. The identity control passed (64 scenarios), and of 58 mutants 51 were killed, 7 survived, 0 were rejected.**
The seven are exactly the documented open positions (the seeder's and the import probe's "ran at least one test" checks, the unreadable-dump refusal, the brightness guard in the dark check, the chip's code
being the seeded one, the delete snackbar's absence guard, TC-THEME-01's "Dark applies at once"); none is unexpected. **This is a full campaign, but on the scenario set of that head (64 scenarios).** Two
scenarios were added afterwards (`stays_below` and `testbk_below`, below), so **a full 58-mutant campaign on the final scenario set has still not been quoted**; the two new mutants (the swipe in the absence
check, and the scroll in the lookup) were each applied and seen to fail their scenario locally.
**The same run's `walk` job was red, for one named reason:** section 3 failed `move: the row to move is in Transactions ('VM-TESTBK' NOT on screen after 45s)` and reported 3 as not measured (48 PASS, 1 FAIL).
The Transactions dump held six rows while the tab said "Transactions, 7 unread" (a count of threads, not messages: seven threads and nine messages read 7 in an earlier run), and all six read the same 6:59 PM.
**What is established:** a seventh Transactions thread was counted and not drawn, the rows are in a provider tie whose order changes from run to run, and the conversation's time is the provider's thread date, not its
oldest message's (an earlier probe on VM-TESTBK read thread age 4 min against a newest message of 49). **What is not established:** that the missing row was VM-TESTBK and that it sat below the fold; no dump after a
scroll has been seen. The lookup now looks one screen down once and says so in the log when that is what found the row; an absence is also re-checked below the fold. **No assertion was relaxed.** If a run
still cannot find the row after scrolling, that is not a fixture problem and goes to the owner.
**Checked later and found false (step 2.14): the lookup and the re-check described in this paragraph never scrolled a real screen** (the swipe was off it), so the diagnosis could not have been tested by that code, and "a row found after scrolling" could not have been printed.

**Three runs of one fixture, three different row sets** (what the red run turned out to be, `Transactions` crowded as it was in 50873367826):

| run | threads counted | rows drawn | `VM-TESTBK` | section 3 |
|---|---|---|---|---|
| 50873367826 | 7 | 6 | not among them | FAIL, not measured |
| an earlier 2.8o run (walk2-job2) | 7 | 7 | 2nd | pass |
| 51078859949 (`smoke/2.8o-crowded`, crowded again on purpose) | 7 | 6 (`AX-56767-T` out) | 4th | pass; **"found after scrolling" never printed** |

**What this establishes:** the rows on screen, and their order, differ between runs of the same fixture, and with seven threads where about six fit, whichever thread lands last is not drawn. **What it does not establish:**
that the row missing in 50873367826 was `VM-TESTBK`, or that scrolling finds it: **the failure did not reproduce, so the scroll fix is exercised by the fake `adb` (`testbk_below`) and not yet by a real screen.** A green
run on the shipped (five-row) fixture is not evidence for the scroll either, because there the row is on the first screen. `smoke/2.8o-crowded` is the control that was run for this and is **kept on purpose and never merged** (it predates PR #121, so its copy of the device script is not current: that is why it must not be merged).

**Why the order is unstable, and a fix that was tried and withdrawn.** The provider stamps a thread "now", at the write, whatever date the message carries (earlier probes), so a seeder that writes back to back ties
every thread. A pause of 1.1 s before each new sender should have given each thread its own stamp. **Run 51085524485 (`095edbbc`) did not support it:** the walk's first section was not measured
(`'Personal, 1 unread' is not on screen`; 47 PASS, 0 FAIL, one section unmeasured). **What is established:** the pause was the only change, and section 1 had passed on every earlier run. **What is not:** why. The likely
cause is that the seeding then outlasted the app's first scan, so late rows waited for the 60 s catch-up (ADR-0033) as Personal, but **the run printed no dump of that screen, so this is a diagnosis and not an
observation**, and no `threadStamps` line was read from it. The pause is withdrawn; the seeder writes back to back again and **the threads tie**. The walk now prints the provider's `threadStamps` (threads, distinct
stamps, span) after seeding, report only, so a run says whether they tie instead of this page inferring it.
**Run 51089255536 (`26225043`, the shipped tree) printed it: `threadStamps threads=11 distinct=2 spanMs=1000`. Eleven threads held two distinct stamps one second apart: the tie is observed, not inferred, and
the provider's stamp looks to be whole seconds** (a span of exactly 1000 ms, two values). That bears on how a fix should be shaped: **a sort key of a few tens of milliseconds, which was suggested for a later step, is not
available from the provider's thread date on this evidence**, so a seeding redesign (its own step, not 2.8o) has to find another way to order the threads, or a pause of at least a second per sender that stays inside
the app's first scan, which run 51085524485 shows the simple version did not. The walk in that run passed (54 PASS, 0 FAIL, every section measured; no "found after scrolling" line, as on any five-row fixture).

**The absence check was a vacuous pass, and this fix for it did not work on a device (step 2.14: the swipe was off the screen).** `expect_gone` passed when the needle was merely not in the dump, and a dump holds only what is visible, so a row scrolled out of view read as "gone": "the
row has left Transactions" could be reported for a row that never moved. The check looked at nothing and said yes (the same defect class as the vacuous mutant campaign). It now looks one screen further down before it
passes, and the scenario `stays_below` (the other operator route is not removed, only below the fold) fails the old check and passes the new.

**An open position, and it has a cost:** on equal dates the conversation list has no stated tiebreaker, so the order of tied threads is unspecified. No one has seen it affect a real inbox, where ties to the second are rare. **It is not harmless to the walk, which gates every pull request:**
the seeded threads in one group share a stamp, so their order varies between runs, and that is why run 52170145444 failed `TC-SEL-01`'s third check while the same commit passed in 52167596257 (and why run 50873367826 failed section 3). The
walk now reads the whole list, so it no longer depends on where a tied row lands; a new check that did (a first-row or order claim) would be intermittent. Reading the whole list is **not an answer to whether the app's order is defined**.

**A campaign can lose coverage while looking green-to-whoever-did-not-look (run 51089255536).** A mutant patches a line of `walk.sh`; if that line is edited, the pattern no longer matches, the mutant is **REJECTED** and
tests nothing. The scroll fix of step 2.8o edited the line "an expectation is always met" patches, and the campaign on that tree read **58 mutants: 50 killed, 7 survived, 1 rejected** and failed. It was not read before the
merge: the job takes about two hours and does not run on pull requests. **The guard:** `test_walk.py` checks that every mutant pattern occurs exactly once in `walk.sh`, and `ci.yml` runs that one check on every pull request
(`--patterns-only`, under a second). Seen failing with the stale pattern put back, passing with the fix. **The full campaign on the final scenario set, repaired (run 51152934354, job `walk mutants`, `56624aef`): 66 scenarios, identity control passed, 58 mutants: 51 killed, 7 survived, 0 rejected** (this replaces "still not been quoted" above). **Before merging a change to `walk.sh`, read the job list of its run, not only the walk job.**

#### The walk's scroll on a real screen (step 2.14)

**The two lines that close the step**, from [run 52153275438](https://github.com/AmithPenumudi/sms_organizer/actions/runs/52153275438), job `screen walk`, at `a9683c0c`:

```
[walk] 'VM-TESTBK' was not on the first screen; found after scrolling one screen down
[walk] 'VM-TESTBK': absence confirmed only after scrolling (the list continued past the first screen)
```

That run: 54 PASS, 0 FAIL, every section measured. The same lines appear for `VM-BLKTST` (found), and the absence lines for `VM-BLKTST` and `AX-BLKTST`, so **TC-BLK-01 and TC-BLK-02 are established below the fold by this run**. Before it, they were
established only on a list that fits one screen. On `main` since step 2.8o no tab exceeded one screen, so **no current pass is known to have been wrong, whenever the list fits**; that is not the same as there being none.

**The fixture.** `Transactions` is longer than one screen, with `VM-TESTBK`, `VM-BLKTST` and `AX-BLKTST` at the bottom. The provider stamps a thread "now", to the second, and the list is newest first, so those are written first, four filler senders
next and the rest last, with a pause of 1.1 s between the groups.

**Vacuous pass number seven: a fake more permissive than the real thing turns a device bug into a green suite.** Both swipes started at 540,1800; the runner's screen is 320x640. **The fake `adb` accepted any coordinates**, so every test and every mutant
was green while no swipe on a device moved anything. The earlier six were checks that did not run; this one ran correctly against a stub that could not refuse an impossible input (the same family as §3.9's closed loop). The fake now ignores a swipe
outside 320x640, and with the old coordinates `testbk_below` and `stays_below` fail. **Two different situations before this step, not one:** until the end of step 2.8o `expect_gone` did not scroll at all; after it, it swiped off the screen.

**A second defect with the same symptom: the lookup only ever looked downwards.** A list keeps its first visible row, so a row Undo restores before it is out of sight **upwards**. Run 52150706836 failed `TC-SEL-01: one undo restores the third` that
way. Lookups then looked one screen down and one screen up (and that was wrong too: see below); they now read the whole list. Fixing the coordinates alone would not have fixed this.

**A third defect, in the fix for the second (found by the coordinator reading run 52170145444, whose `screen walk` job failed while the job being read passed).** The two-way lookup swiped down, swiped back, then swiped up. A swipe back
is not the inverse of a swipe: near the top it overshot to the top and brought the row into view, and the "up" swipe, unable to move, returned "not found" **without reading that screen**. `TC-SEL-01: one undo restores the third` failed with
`AD-OTPDMO` in the very dump the failure printed. The same commit (`888ec616`) passed in run 52167596257: the three rows share a stamp, so which of them is top, and so restored above the view, varies between runs. **Not the 45 s wait** (the
row was on screen after it) **and not the emulator** (the graphics messages in that log appear in the passing run too). **The same hole let an absence pass**: with a moved row still in the list above the view, that code reports TC-MOVE-01 as passed (scenario
`moved_stays_above,restore_overshoots`, which the new code fails). The lookup now goes to the top of the list and reads every screen to its end, with slow swipes that do not fling past rows; a list that does not end in ten swipes is not measured.
Before step 2.14 no walk run had failed that third check: the list fitted the screen. **The rule this adds: read every job of a run**, not the run's conclusion and not the one job you care about.
**The load-bearing evidence for this fix is two fake-`adb` scenarios, `testbk_above,restore_overshoots` (presence) and `moved_stays_above,restore_overshoots` (absence), not a green run**: in the real run on `cc1edee4` (52194020473) the three rows tied in an order that
would also have passed before, so that green is not proof of the fix. The campaign on the same head (run 52196886036, every job succeeded): 69 scenarios, identity control passed, 58 mutants: 51 killed, 7 survived, 0 rejected.

**Does looking further weaken anything?** Every `expect` in `walk.sh` was examined and none means "visible without scrolling" (none is about layout, order or pinning). The four that came closest: TC-SEL-04's "back deselects rather than leaving
the screen" (it means we are still on the inbox, which a swipe on another screen cannot fake); "the header names the sender" (a header does not scroll); "the move is acknowledged" (a snackbar, outside the list); "the menu offers Move to
Promotions" (a menu, outside the list). The tab labels are outside the list too.

**The wait for the catch-up, and that the walk fails closed.** The pauses mean some rows are written after the app's first scan and wait for its 60 s catch-up, so the walk leaves the app open **75 s** before section 1. That is a fixed wait, not a
measured bound, and no assertion changed. If it is not enough the walk goes red: an unmeasured section exits 2 and a failed assertion exits 1. The line `( restart_app ) && sleep` swallows its own failure, which is survivable because every section
restarts the app and waits for it again, and records what it cannot measure. Seen: run 52150706836 had a version of that line which never launched the app; sections 1 and 2 were not measured and **the job failed**.

**What it does not prove.** The copy action of the chip (the clipboard is not read), the conversation screen's send path,
a thread of more than three messages, and **TC-READ-09 on a phone (device row 2.8c-a, which this does not clear)**. A row's text and tab labels are the app's own strings; a screen that draws
them wrongly (clipping, contrast, a count right in the dump and wrong on glass) is not seen by a dump. **On pull requests since step 2.11** (see "What a red check means"); it cannot block a merge. The fake-`adb` tests above are evidence about the script's verdicts, not about the app.

**A local gate that is not this list is not a gate.** Step 1.4c added
`message(messageId)` to `MessageRepository` and ran
`testDebugUnitTest test detekt ktlintCheck lintDebug` -- all green, 321 tests --
and CI's `build` job then failed to compile, because
`app/src/benchmark/.../BenchmarkData.kt` implements that interface too and
**nothing in that command compiles the `benchmark` variant**. The same hole
swallows `lintDebug` in place of `lint`, which is every variant, and
`verifyRoborazziDebug`, which is the only step that compares a screenshot. So
before pushing, run what CI runs:

```bash
./gradlew assembleDebug
./gradlew :benchmark:assembleBenchmark :app:assembleBenchmark
./gradlew :benchmark:connectedBenchmarkAndroidTest --dry-run
./gradlew test verifyRoborazziDebug
./gradlew ktlintCheck detekt lint
python3 tools/check-module-boundaries.py && python3 -I tools/corpus/test_anonymise.py && python3 -I tools/ml/test_train_text_classifier.py
python3 -I tools/test_check_adr_index.py && python3 -I tools/check-adr-index.py
```

`tools/check-adr-index.py` reads `docs/adr/` and fails when an ADR has no row in `docs/adr/README.md`, when a row names no file, or when a number is used twice. It exists because ADR-0025 merged with no row and nothing noticed for a step, and because two sessions reached for the same number at once. **A gap in the numbering only warns, on every branch and on `main`**: ADRs merge out of order (0027 merged before 0026), so a gap is the plan and not a defect, and no CI job passes `--strict`, which is there for a person to run on purpose.

Adding a method to a repository interface is the change most likely to land
here, because `RepositoryOverrides` (ADR-0006) gives every one of them a second
implementation that only the `benchmark` variant can see.

**Which of these a change needs.** The eight steps are the gate for a change that touches Kotlin or resources the app ships. A change confined
to docs and test-only text gates on `ktlintCheck detekt lint` plus the modules it touches (with `verifyRoborazziDebug` where a screenshot is in
them), **and must say which it ran**: a gate claim narrower than it sounds is the same defect as a stale result file.

**A second gap this gate cannot see: anything whose cost is in the Telephony provider.** The only build that measures timing is the `benchmark` build, and its repositories are in memory (ADR-0006): it
never reads the provider, so **no step above and no Macrobenchmark can see a cost that lives in a provider read**. Found by the inbox preview (TC-READ-07): as first written it made three one-row provider
queries per blank-snippet thread, **525 on the owner's 175 blank threads, on every cold start before the inbox could paint**, and it would have passed all eight steps and the benchmark green. It was caught
only because the owner measured their own phone. **So the inbox's real first-paint cost is unmeasured by CI, by the device rows and by the benchmark**: what is asserted instead is the *number of provider
queries* (a count in a JVM test against the recording fake, `TelephonyConversationPreviewTest`), which bounds **the queries and not the work: where the newest-per-thread sub-select is not answered (ADR-0037) the plain reads return every message row of every blank thread, so the rows read grow with messages per thread and the count cannot see it** (measured on the unbounded read, step 2.8e, TC-PERF-03). A regression whose cost is in the provider, and not in the
number of queries, is invisible here. A device-measured first paint (a macrobenchmark that reads the real provider on a phone with a real inbox) is the thing that would close it; it is not built. **What exists since step 2.8e:** the app reports when the inbox is usable (`reportFullyDrawn`, so `adb logcat | grep "Fully drawn"` on a phone gives the number, row 2.8e-a), and the `first-paint` job reads the real provider of an emulator and reports counts and growth ratios (§3.23) -- never a phone's time, and report-only. The gap is narrowed, not closed.

**A gap this gate cannot see: no step installs the app on anything.** `assembleDebug` builds an APK and the JVM and Robolectric tests exercise code, but nothing
launches the app as a freshly installed one with no runtime permission granted, which is the state of every first run. A launch crash on that path passed every step
above: the contacts repository's `init` threw a `SecurityException` that Robolectric cannot raise (docs/08 §7). **What now catches it: the `launch` job above, on pull requests since step 2.8s.** It installs the debug APK on a clean API 34 emulator with nothing granted,
launches `MainActivity`, waits ten seconds, and fails if the process is gone or `adb logcat -b crash` names the app. It would also catch the next launch crash, whatever its cause.

**It was made to prove itself before it gates anything (a green light never seen to turn red is not evidence).** Two scratch branches, three runs each: **`smoke/bad-no-fix`**
(`main` before the contacts fix, plus the workflow) and **`smoke/good-with-fix`** (the same plus the fix). **The known-bad build went red 3 times out of 3**, and on **all three the
crash buffer held the owner's crash**: `SecurityException: Permission Denial: opening provider ContactsProvider2 ... requires READ_CONTACTS`, from
`PhoneLookupContactRepository.<init>` (`PhoneLookupContactRepository.kt:54`, `AppContainer.kt:143`), on a `DefaultDispatcher` worker, within a second of launch. **The known-good build
passed 3 times out of 3** with the process alive and the crash buffer empty. Runs (GitHub Actions run ids): bad 49593538739, 49594930960, 49595746310; good 49593545123, 49594937655,
49595752781. Run time about three and a half minutes each. The script's own logic was tested first against a fake `adb`, and that test **caught a bug of mine**: the first version
failed on *any* process's `FATAL EXCEPTION`, which would have turned another app's crash on the emulator image into a red job.

**What this does not show.** Three runs a side is **not a flakiness measurement**: it shows the job is not flapping at that rate, not that it never will. It ran on **one image (API 34,
`google_apis`, x86_64)**, not the owner's Android 17, and the crash it was proved on is the one *known* crash. It checks only that the app **launches and survives ten seconds with nothing
granted**: it does not grant a permission, reach a screen, or run a worker to completion, so it says nothing about what happens after the user grants contacts (row 2.8-d). **Step 2.8s later put it on pull requests**, after it had run on `main` with no failed run. Nothing requires it. If it flaps, the honest outcome is to say so here and take it off pull requests, not to leave it red and ignored.

### 5.1 An emulator inside a cloud session

A cloud session can run an Android emulator in its own container, so a change
can be checked against the **real Telephony provider** instead of
`FakeTelephonyProvider`. `tools/emulator/cloud-emulator.sh` brings one up. Every
command in it was run and seen to work; everything below was observed, not
assumed.

**What it is for: the three `FakeTelephonyProvider` limits** recorded in §3 --
Robolectric does not enforce provider permissions, the fake's NULL semantics
were looser than SQL, and it records the sort clause without applying it. All
three are the same defect, a fake more permissive than the thing it stands for,
and all three are answerable here against the real provider.

**What it is not for: timing, and both named gate gaps stay open.** The
container has no hardware virtualisation (`emulator -accel-check` reports
`KVM requires a CPU that supports vmx or svm`), so the emulator runs in pure
software emulation and refuses to start without `ANDROID_I_WANT_MY_TCG=yes`.
Its timings measure the host, which is why §1 keeps Macrobenchmark on a real
phone. **The provider-cost gap and the first-paint cost are exactly as
unmeasured as they were before this existed.**

**The receive path, proven once.** On API 34, with the debug APK installed and
holding the SMS role, `adb emu sms send AX-HDFCBK-T "Rs.2,500 debited from a/c
XX1234 ... OTP 448120 ..."` produced the provider row
`_id=1, address=AX-HDFCBK, read=0, type=1`, and the app showed **Transactions
with a badge of 1** and `Nothing in Personal yet`. That is the 1.3 receive path
and 2.2's classification exercised against the platform, not a fake.

**Seeding limits, each one observed.**

- **`adb emu sms send` is not a dependable seeding route here.** Across four
  boots it delivered **once**, on the first attempt of the first boot; every
  later attempt returned `OK` at the emulator console and never arrived. On a
  freshly wiped boot, four sends (two alphanumeric senders and a numeric
  control) all failed, and `logcat` held **no `InboundSmsHandler` or
  `SMS_DELIVER` line at all**, so the platform's inbound stack was not
  processing them. The cause is not known. **Seed by instrumentation instead**,
  from the test APK running as the app's own uid.
- `content insert --uri content://sms` from the adb shell is **accepted with no
  error and inserts nothing** -- the platform rule that only the default SMS app
  may write, visible directly. It is not a seeding route either.
- **Rows survive a restart of the same AVD.** `-no-snapshot` does not wipe
  userdata. This is written down because it caused a misreading in the first
  draft of this section: a row left over from an earlier boot was read as the
  result of a later send, and a sender-truncation "finding" was written from it
  that the evidence never supported. **Boot with `-wipe-data` before anything
  that reads the provider**, or check `_id` against what was there before.
- `cmd role add-role-holder` prints `java.util.concurrent.TimeoutException`
  whether or not it took effect, so **its exit status says nothing**. It is also
  slow to take: on a freshly wiped device six attempts over a minute all left
  the holder unchanged, and it succeeded about two minutes later. **Poll
  `cmd role get-role-holders` until it reports what you asked for, and fail
  loudly if it never does.** This is **not** a software-emulation artefact:
  the same unreliability turned up independently on the KVM runner, where
  `DefaultSmsRoleTest` failed 2 of 5 runs waiting for a screen that only appears
  once the role is held, and stopped failing once the test re-issued the grant
  and polled for the holder. Two independent observations, one of them on fast
  hardware, so treat a single `cmd role` call as something that may silently not
  happen.
- Driving the UI by hand was **unreliable**: taps and swipes were dropped,
  `screencap` once wrote a zero-byte file, and `uiautomator dump` failed
  outright. Instrumented tests, not `input tap`, are the way to reach a screen.

- **A shell `content insert` into the SMS provider exits 0, prints nothing and stores nothing.** Observed a second time, on an API 34 `google_apis` image in a cloud session
  (an empty `content query` after `adb shell content insert --uri content://sms/inbox ...` with the app holding the SMS role): the shell is not the default SMS app, and the
  provider drops its write without an error. **The exit status is 0, which is what makes it dangerous**: a seed script written on this route reads success and produces an
  empty inbox that looks fine. Seed from instrumentation, as the app's uid, and check the row count afterwards (`SeedInboxTest` fails when it wrote fewer rows than it was asked to).
- **`com.android.phone` is ANR-killed under load, and the symptom is `Failed to find provider info for sms` from whatever is seeding.** It looks exactly like a code defect and is
  not one. `com.android.phone` hosts the Telephony provider; on a software-emulated image it was killed with `bg anr` repeatedly (guest load average above 12) while Gradle had just
  run or the emulator had just been resumed, and any provider call in that window failed. **The answer is to wait until `service check package` and `activity` hold and
  `com.android.phone` has stayed up, and retry; not to debug the code.** The same load kills the app process itself (`ActivityManager: Killing ... bg anr`, reported by the
  instrumentation as `Process crashed` with nothing in the crash buffer) and, in one boot, crash-looped `com.android.systemui` until the keyguard never cleared: every screenshot
  was an identical black PNG and `uiautomator dump` failed with `null root node`. **That boot could not produce any screen**, and the screen pass moves to the KVM job.
- **A setup that leaves something out costs the next session an hour.** `tools/emulator/cloud-emulator.sh setup` did not install `build-tools;36.0.0`, and Gradle fails with
  `Failed to find Build Tools revision 36.0.0` without it; it does now. A container with no SDK needs the command-line tools unzipped into `$ANDROID_HOME/cmdline-tools/latest` first.
  Retry note, not a finding: Maven Central returned HTTP 429 once during a build, and a rerun with `--max-workers=2` succeeded.
- **`actions/upload-artifact` succeeds and the artifact cannot be opened from a cloud session; the run's log can.** Artifacts are redirected to
  `productionresultssa<N>.blob.core.windows.net` and the agent proxy refuses that with 403. The host number varies with the storage account, so an allowlist entry would not fix
  it. The job goes green, the artifact exists, and nobody in a container can read it: an artifact is evidence only once a person has opened it. **Run logs, by contrast, are
  readable**: `gh api repos/<owner>/<repo>/actions/runs/<id>/logs` returns a valid zip, so a verdict a job **prints** can be checked from a cloud session. **So a finding must not
  depend on an artifact**: put the verdict, or the evidence, in the job log (as `launch` and `powershell` do), and upload images only for a person with a browser.
- **A screenshot that is a valid, identical, all-black PNG on every capture is a success-shaped failure.** `screencap` exits 0 and writes a non-empty file while the keyguard is up
  over the app (`dumpsys window` says `isKeyguardShowing=true`, the app window still has focus) and `uiautomator dump` fails with `null root node`. Seen on a boot where
  `com.android.systemui` crash-looped ("crashed too many times, killing!"). **Check `isKeyguardShowing` before believing any pixel**; `seeded.sh` does, and treats it as exit 2.
- `adb install` can fail with a `NullPointerException` in the storage service on this image where `adb install --no-streaming` works, and either can fail with `Broken pipe` when
  `system_server` restarts mid-command: wait for the services to hold, then retry.

**API 36 does not work here, though it is what we target.** The
`system-images;android-36;default;x86_64` image boots, but its `system_server`
restarts repeatedly under software emulation -- an `IActivityManager` NPE, then
`Can't find service: window`, then `DeadObjectException`. Seen at the 2048 MB
default and again at 4096 MB. (`gsm.sim.state` was empty on API 34 boots too,
including the one boot that did deliver a message, so it is not an indicator of
anything here and no claim rests on it.) **API 34 is
therefore the image, the same one the `launch` job uses, and behaviour that
differs only on API 35 or 36 is not seen here.** Cold boot: about 5.5 minutes at
2048 MB, about 4 at 4096.

**A way a check can lie, found here: `connectedAndroidTest` reported
`BUILD SUCCESSFUL` on a run in which no test executed.** The result XML held
`tests="1" failures="1"` with
`Unable to find instrumentation target package: app.smsorganizer.debug`, and
`test-result-exit-code.txt` held `0`. The cause: **the app cannot be uninstalled
while it holds the SMS role** (`DELETE_FAILED_INTERNAL_ERROR`), so the
reinstall that `connectedAndroidTest` performs left no target behind. After
handing the role to `com.android.messaging` the same command ran the tests and
reported `BUILD FAILED` with `tests="2" failures="2"`. **Read the XML under
`app/build/outputs/androidTest-results/`; a green `connectedAndroidTest` is not
evidence that a test ran.** `cloud-emulator.sh release` is the step that avoids
it.

**`DefaultSmsRoleTest` fails on an emulator, and the two obvious causes are
both excluded.** Both tests fail with
`ComposeTimeoutException: ... isDefaultConfirmation ... after 1000 ms` -- the
three `waitUntilExactlyOneExists` call sites pass no `timeoutMillis`, so they
take Compose's 1 s default. That looks like a slow device and is not:

- **Raising the timeout does not fix it.** On the KVM runner (API 34
  `google_apis`, run 49681193417) all three sites at **30 s still failed 2 of
  2**, on the same node. A 1 ms mutant failed after 1 ms, which proves the
  parameter is wired through and no more than that.
- **The role had moved.** A follow-up run (49682106028) sampled `dumpsys role`
  during the test: the app **held the SMS role for about 60 s** and
  `MainActivity` was the top resumed activity, and the 30 s wait still expired
  with no `isDefaultConfirmation` node. So the flaky `cmd role` behaviour above
  is not the cause either.

**Cause found, by a `printToLog` of the semantics tree on timeout** (run
49688009431): with the role held, the tree is the **inbox** -- `inbox:empty`,
`inbox:tabs`, `inbox:search`, `inbox:menu`. The node is not mistagged; the whole
screen is a different one. `MainActivity` composes `SmsOrganizerNavHost` when
`isDefaultSmsApp` is true and `OnboardingRoute` only when it is false, while
`onboarding:isDefaultConfirmation` is the "you are default" branch **inside**
`OnboardingScreen`. **That branch is unreachable in every shipping build, and
both tests wait for it, so neither could ever pass against the current
routing.** A test that waits for `InboxTestTags.TAB_ROW` passes the same wait,
and a mutant naming a tag never on screen fails 2 of 2 (run 49689581122).

**A third way a check can lie, and the most expensive kind.** TC-ROLE-02/03 were
recorded as passing on the owner's phone at step 1.1 and were never run again.
A later step moved the routing, which made them impossible to pass, and
**nothing noticed, because no job runs instrumented tests** (the `instrumented`
row above is still not built). A green record of a device run is evidence about
the build it ran on and nothing after it. Two live elements were also lost in
the same silence: the confirmation `Text` became dead UI, and the resume
re-read of the role that `docs/02` §4.5 asks for is only wired inside
`OnboardingRoute`, which is composed only while the app is **not** default --
so while it *is* default, `onResume` re-reads call state and never the role.

**A fourth way a check can lie: a test whose subject is a file it reads,
rather than code it calls, passes stale unless that file is a declared input.**
Found at step 2.8g: `DebugOnlyBoundaryTest` stayed green (UP-TO-DATE) after a
comment naming the injector was added to `app/src/main`, because a comment
changes no bytecode and the file was not an input of the test task. The same
family as `cleanTest` being a no-op and UP-TO-DATE restoring stale XMLs. `:app`
unit tests now declare the repository's source text as an input. **Audited:**
grepping every `src/test` and `src/testDebug` source set for the pattern that
creates the hazard (`settings.gradle.kts`, `rootDir`, `user.dir`, `absoluteFile`)
finds `DebugOnlyBoundaryTest` (and, until step 2.23, `LockIsolationTest`), both in
`:app`, so `:app` is the only module with such a test and the declaration covers
both. (Roborazzi golden paths are a different mechanism, tracked as the module's
resources; `GoldenCorpus` loads the corpus as a classpath resource, which Gradle
tracks; `accuracyTest` carries `outputs.upToDateWhen { false }`, the established
precedent here.) **A cost, written down so nobody reverts it:** the input is
repo-wide (`**/src/**`), which `LockIsolationTest` needed (it read `core/model`,
`core/domain` and `feature/settings` sources; narrowing it now is a separate change), so every `:app` test task re-runs
whenever any source file in any module changes, and `:app` tests will essentially
never report UP-TO-DATE. That is the correct trade; narrowing the input to `:app`
would silently restore this hole.

**A third gate gap, now closed in CI: the release-leak check existed and nothing ran it.**
The app has a `release` build type (minified, unsigned; `benchmark` is `initWith(release)`),
and `verifyNoDebugToolsRelease` checks its APK for the debug-only injector. The local
eight-step gate builds benchmark and never release, and neither did CI, so the
guarantee that the injector is absent from a shipped build rested on the benchmark
build alone. CI's `build` job now runs `:app:assembleRelease` (the checker is its
finalizer) and greps the log for `looked in N entries, 0 marker(s)` on an
`app-release` APK, so a finalizer that was skipped or looked at nothing is not a green.
**No signing is needed and none is added:** the release type deliberately has no
keystore (docs/10 §2.4), the APK is `app-release-unsigned.apk`, and the checker reads
the dex of an unsigned APK. *What release catches that benchmark does not, checked in `app/build.gradle.kts`:*
`benchmark` is `initWith(release)`, so minification, shrinking, R8 rules, manifest
merging and library variants (`matchingFallbacks` picks `release`) are the same; there
is no `src/release`, no build-type manifest and no `releaseImplementation`. **The one
real difference is a source set: `src/noBenchmarkData` is compiled into debug and
release and never into benchmark**, so a debug-only tool placed there (the obvious home
for "code shared by debug and release") is invisible to the benchmark check and visible
only to this one. *Proven both ways:* green on the clean branch, run 49845317885 (head
`a2e6a62`; `looked in 2 entries, 0 marker(s)`); **red** on `smoke/ci-release-only`, run
49848219627 (head `77e1cc9`, workflow unmodified), which moves the injector into
`src/noBenchmarkData` and references it from `repositoryOverrides()`: the benchmark
step stayed **green** (`app-benchmark.apk: looked in 2 entries, 0 marker(s)`) and the
release step went **red** (`app-release-unsigned.apk: classes.dex: SmsOrg/SimulateIncoming`,
1 marker). For a leak in `src/main` the two checks are not independent (the benchmark
one is first: run 49845313110, red at "Compile the benchmarks"), which is why this
case, and not that one, is what the release step is for. Not covered: the inverse
direction (benchmark-only code in release, the fabricated-message generator) has no
checker.
*Cost:* the release step
took **2 min 16 s** in the green run (16:24:23 to 16:26:39) with the Gradle cache restored;
the `build` job's whole duration on `main` varied from 1 min 25 s to 4 min 26 s across
three recent runs, so that spread is larger than the step and the step is the number to
trust. Not covered: the local gate still does not build release; CI does.

**What the 2.8g evidence does and does not claim.** The mutants (29 builder and
injector, 9 checker) and the known-bad / known-good emulator pair (runs
49774256917 and 49773466979) are evidence about **the checker and the builder**,
which meets the promotion standard for the checker. The `instrumented` job
itself stays report-only; nothing here promotes the job. And green here means
**this app handles the PDUs we can construct**, never **this app handles Indian
carrier SMS**: the builder makes only the shapes its author imagined, so no
device row may be retired on the strength of it.

**The second failure was a real app gap, and is closed.** With the right tag, a
30 s wait still failed `onboarding:readOnlyBanner` after `remove-role-holder`
and a resume, 3 runs in a row, and at 1 s likewise -- so the timeout was ruled
out for that one too. The cause was that **nothing re-read the role on resume
while the app was default**: the only re-read lived in `OnboardingRoute`, which
is composed only while it is *not*. The fix moves it into `MainActivity` outside
that branch (`docs/02` §4.5 point 2), and the mutant is the test itself -- with
the re-read removed the banner wait fails 2 of 2 on the emulator, and a
Robolectric test through the real activity fails the same way. The harness
pinning permissions, and a lost broadcast, are both excluded as the cause; the
broadcast path was not tested in isolation and is not needed, since the re-read
is what flips the screen. See §3.5 TC-ROLE-07.

**Another way a check can lie, general to every coroutine-timing test here: a test on virtual time that awaits an item has already advanced the clock it meant to measure.** Turbine's
`awaitItem` suspends, `runTest` skips the delay, and the item arrives having "cost" nothing: so a test that only awaits the first emission **passes on a flow that holds it for the whole
150 ms re-query window**, the defect step 2.8i fixes. Any assertion about elapsed time must read the scheduler (`testScheduler.currentTime`) at the moment the item lands, never infer it
from the item having arrived. The same shape hides a mutant: a single `yield()` between the first trigger and the observer's registration was **not** detected, because one hop does not reorder
them on a test dispatcher (it is equivalent there), and only a `delay` does. Both are the same fault, measuring a property of ordering with an instrument that does not move it.

**Two operational rules.** Build **before** starting the emulator: Gradle and
the emulator share the container's four CPUs, and running both at once ANR'd the
system UI. And set `settings put global hide_error_dialogs 1`, because software
emulation misses frame deadlines often enough that Android raises ANR dialogs
that have nothing to do with the app.

**This is not a gate and nothing requires it.** It is a thing a session does by
hand when a question needs the real provider. The `instrumented` row in the
table above is still not built.

### 5.2 What two emulator probes observed (quoted; nothing here is asserted by a job)

Two probes were run on the CI emulator in `smoke/**` branches and closed (#91, #92); their code stays on the branches
`smoke/emulator-read-mark-probe` and `smoke/emulator-rbm-shape-probe`. What they **observed**, under what conditions, and
nothing about what it explains. API 34 `google_apis` x86_64 image, the GitHub-hosted KVM runner; one API level, one image;
synthetic data only.

- **The write returns normally and the provider reports `rows=0`, while the app is not the default SMS app** (run 49684110118).
  A thread of 2 unread SMS and 1 unread MMS was seeded while the app held the role; the role was then handed to the previous
  holder; the app's own `markConversationRead` was called, and the same write was also made directly on `content://sms` and
  `content://mms`. `markConversationRead` returned with no exception; both direct updates returned `rows=0` with no exception;
  every row read back as unread (`read0x2` SMS, `read0x1` MMS), unchanged. **That is the whole finding.** It was not run on a
  phone, on another API level, or against another provider build. It says nothing about why a count does not clear on a phone
  where the app *is* the default.
- **A thread whose canonical address is the unpadded base32 of an agent URI, over an MMS whose `addr` holds the plain URI,
  was kept by the provider, and the app's inbox showed the encoded string as the row heading, the text part as the preview, and
  category `PERSONAL`** (run 49690881021, on `main` without the decoder of ADR-0030). The provider's own snippet for it was
  blank, and both forms of the address were present as canonical addresses side by side. The shape was written by the raw
  provider API from a *description* of the owner's phone: that the provider keeps it is observed, that it is byte-identical to
  Google Messages' write is not. **Superseded by `InboxShapesTest` (`app/src/androidTest/kotlin/app/smsorganizer/InboxShapesTest.kt`, #95), which asserts the heading and the
  sender key instead of printing them, red until the decoder is on the branch.** Re-derive nothing from the closed PR.

### 5.3 One pass of structural measurements on the owner's phone

`tools/device/device-report.ps1` runs the device checks this app cannot answer
anywhere else: the owner's phone is the only place with a real inbox at scale,
and the owner runs it, because a cloud session cannot reach it. It writes
`device-report.txt` and six `shot-*.png` beside itself.

**Why a script and not pasted commands.** Three of the one-liners this replaces
failed on quoting, twice, in ways that printed a plausible answer rather than an
error: `content query --where` needs a predicate with spaces, PowerShell will
not pass one through `adb shell` intact, and `--%` hands the pipe to PowerShell
instead of the phone, so `| wc -l` ran on the wrong machine. The script pushes a
small shell file and lets the **device's** shell do the quoting and the
counting. The lesson is the §5 one again: a command that cannot match the thing
sought still prints something.

**What it reads, and the limit on that.** Every query asks for `_id`,
`thread_id` or `read`, and the section 1b probe also for `date`, and nothing
else. No body, no snippet and no address is read, printed or written to a file.
A refused sub-select is recorded as the provider's own error line, which can
echo the query and so the thread ids inside it; thread ids are the provider's
own row numbers, not addresses. That is a property of the projections, which
is why the script says so at the top of itself: it will be run long after this
paragraph is read, by someone holding the only copy of the data it touches.

**What it is for.** The provider counts (threads, blank-snippet threads,
zero-message threads, SMS and MMS rows, unread) and, from them, the number of
message rows that live inside the blank-snippet threads. That last figure is the
number of rows the cold open's preview derivation returns from SQLite, because
`newestByThread` has no `LIMIT` (§3.23, TC-PERF-03): the script prints it as
**rows per preview**, where `1.0` is what a bounded query would read and
anything above it is what step 2.8j would remove. It then launches the app twice
cold and twice warm and reports `Displayed` and `Fully drawn` for each, and
echoes any `SmsOrg/Perf` line, which is silent until step 2.8k is in the build.
It also asks this provider whether it honours step 2.8j's bounded sub-select,
over the MMS table under its real name `pdu` (device row 2.8j-a). That it is
honoured is observed on one API 34 emulator and nowhere else, and that query
carries a predicate with spaces, nested parentheses and quoted names -- which is
exactly the shape that failed three times when pasted into PowerShell, so it
goes through the pushed shell file like the rest. **Only the row count and any
error line are recorded**: the projection returns ids and dates, and neither
reaches the report.

**Which build, which copy: the identity section.** Two device rows (2.8j-a and 2.8k-a) were **still open after the 2026-12-17 run for the same reason**: what was on the phone was not what the row
assumed. The copy of the script that ran did not contain the section 1b probe, so the provider was never asked; the build on the phone predated step 2.8k, so no `SmsOrg/Perf` line was emitted. Each
cost a whole phone session, and **neither was visible in the report**: it printed its sections and said nothing about the fact that the probe or the build could not answer. The report now opens with
`== build and script identity ==`, before any probe, and says:

- whether the package is **installed at all**, its declared `versionName` and `versionCode`, and **when that build was last installed** (`lastUpdateTime`). The declared version is `0.1.0` / `1` in every build, so
  it **cannot tell builds apart**, and the report says that beside the line; the install time is what does. A build stamp the app itself reports would need module code and is not done here;
- the platform's own short id of the **signing certificate** (the `signatures` line of `dumpsys package`), so "signed by a third keystore" is a line in the report and not a discovery. Its exact layout varies by Android
  version; where `dumpsys` prints no such line the report says `UNANSWERABLE` and does not guess;
- **which PowerShell ran the script**: `$PSVersionTable.PSVersion` and `PSEdition` on the first line of the section (`Desktop` is Windows PowerShell 5.1, `Core` is 7.x), so a report carries its own interpreter the way it carries its own commit;
- the script's own provenance: the first 12 hex digits of the file's SHA-256 (a copy outside a checkout still has one; Windows line-ending conversion changes it, so a mismatch is not proof of a different script),
  the **git commit it was run from** (`git rev-parse --short HEAD` in the script's own folder, and whether the file differs from it), and `script commit: UNKNOWN - not run from a checkout` when that cannot be had;
- the **probes this copy carries**, by name and row. A report whose identity section lacks the probe a row needs came from a copy that has not got it, and **a report with no identity section at all came from a copy
  that predates it**.

**Every section says whether it could ask.** A silent empty section is what made 2.8k-a look answered, so: a provider count the device could not get is `UNANSWERABLE (<the error line>)`, not `-1` or a plausible number; the
provider section says whether its device script ran to its end marker; `== sub-select, accepted or refused ==` says `NOT ASKED` (no thread ids) or `NOT ANSWERED` (the device script stopped early) before it says
`N rows` or `REFUSED`; `== launch ==` prints `no SmsOrg/Perf lines - installed build predates step 2.8k` when no stage line appears, and `NOT ASKED` when the package is not installed. **The counts themselves changed:**
they count only `Row:` lines, because `wc -l` counted the one line `No result found.` as a row and an error line as one too, which is exactly a plausible number standing in for an answer. The figures in the 2026-12-17 table below were
taken with `wc -l`, which read the single line `No result found.` as one row: **a true zero would therefore have been recorded as 1**, never as 0. What clears the table is that **no count in it is 1** (the smallest is 3, the threads with no message rows), so none of its figures can be a disguised zero. A zero in a future report is now a real 0, and an error is an `ERROR:` line.

**Row 2.8l-a also reads the placeholder's stored code points (step 2.28, open; ADR-0055).** The report prints how many rows of `canonical-addresses` it read, then, for rows holding `UNKNOWN_SENDER` and no digit only, the code points (`U+0027 U+0055 ...`), never the string. Record that output in the row. **No row has been read on a phone, so what the provider stores is unobserved**, and `TelephonyPlaceholderAddressTest` is green by construction (its fixture is the code's own constant); a fix waits for the observation. **Step 2.24:** a refused thread-id read is `UNANSWERABLE`, not zero rows; `test_device_scripts.py` has 7 new tests, `mutants_device_scripts.py` 11 new mutants (all killed), against **fake** `content` only. Run with PowerShell 7.4.22 (then with `REQUIRE_PWSH=1`, which step 2.30 removed: requiring `pwsh` is now the default) (not by the author, whose container has none): 42 tests OK, 0 skipped; 45 mutants, 45 killed. No run against a phone.

**Step 2.40: the report tells a draft-only thread from an empty one, as far as the shell can see.** `ProbeCounts` lists the thread ids that hold a draft in each table; the report prints `of them, draft-only` and `with no draft seen` under `threads zero messages`, and the zero-thread detail picks a thread with no draft and prints rows and drafts for both tables. A row set that is all drafts reads `ONLY DRAFTS ... not empty, and the app's reader is missing nothing`; a refused draft read is `UNANSWERABLE`. **Tests:** `test_device_scripts.py` (6 new, against fake `content` including a draft-only scenario) and 8 new mutants, all killed (49 in all). **Not run on a phone, and the PowerShell was not executed here.**

**Row 2.8l-a's second half is scripted.** From the threads the provider lists with no messages, the script picks one and reports **the number of rows in `sms` and in `pdu` for that thread id, and nothing else**: no body,
no address, no date, no id but the thread id. Both 0 means the thread really holds no message; either non-zero means this app's reader is missing messages, which is the row's actual question.

**What it changes on the phone, and what it refuses.** **A default run changes nothing on the phone.** The script's own commands only **read** the provider (and read `dumpsys` output), and **`-IncludeReadMutation` is the single
opt-in for everything that writes**: one switch, one meaning (the owner's decision). It covers (1) the badge-clear section (row 2.8c-a, below) and (2) **the three screenshots that tell the owner to open a thread**,
`badge-after`, `unknown-sender` and `otp-details`, because opening a thread in the app marks it read and takes its notification down (FR-M10). Without the switch each of those three prints its own `SKIPPED` line saying what it
would have changed and how to enable it (no silence, no gap in the numbering); with it, **one** `ABOUT TO CHANGE` warning before the group (console and saved report) and a typed `yes` are needed, and anything else skips the three.
`badge-before`, `transactions` and `promotions` are list-level and are in every run; **`badge-before` is the pair of `badge-after`**, so a default run gets the "before" picture and the "after" needs the switch. (An earlier
draft of this paragraph said "read-only" and that was not true of the whole run, because those three shots already asked the owner to open threads; they were ungated until this change.) Device rows that would need a seeded inbox, a
delete-all, a fresh install with the role withheld, or a role change are **not** scripted, and §7.2 says so on each: 2.2-a (seeds 10,000 SMS into the real inbox) and 2.8-d (the app receives nothing while the
role is withheld; 2.2-b was the same case and is now cleared in §7.3), 2.8d-a part (1) (a delete-all of a real thread), and the second half of 2.8c-a.

**The one opt-in change: `-IncludeReadMutation` (row 2.8c-a, badge-clear half).** Without the switch the section prints **one line** saying it was skipped, that it marks one thread read, that nothing undoes it, and how to
enable it. With it, the script: (1) surveys the provider's **unread count per thread id**, SMS inbox plus MMS inbox, as counts only (the projection is `thread_id`, counted on the phone with `sort | uniq -c`), and the number of
notifications this package has posted (counted on the phone; `UNANSWERABLE` when `dumpsys notification` lists no records at all, never a plausible 0); (2) **proposes a thread but does not choose silently**: the smallest unread
count that no other thread shares, because the owner can see a badge number and not a thread id, so "the conversation whose badge shows K" is explicit only when K is unique (if none is unique it says `NOT ASKED`);
(3) **checks first that it can prompt at all** (`Read-Host` throws under `-NonInteractive` and with redirected input): a run that cannot says `NOT ASKED: this run cannot prompt ... Nothing was changed` before it surveys or changes anything, and a prompt that fails is a stated skip, not an exception; then prints, **before** any instruction, `ABOUT TO CHANGE: opening thread id T ... will mark its K unread message(s) READ ... Nothing in this script undoes that`, and requires the owner to **type the thread id** to go on;
(4) asks them to open that one conversation and come back; (5) surveys again, then does `am force-stop` and a relaunch and surveys a third time. The report is **the before/after counts per thread id** (T: K, then 0, then 0),
any other thread whose count changed (`ALSO CHANGED`, which means another thread was opened or a message arrived), the notification counts, and the SMS role holder (this app, or not: with another holder a thread open
cannot write, FR-M13, and an unchanged count is then expected). The screenshots are not the evidence; the provider's counts are. **The second half of the row, "make another app the default and repeat", is not scripted:**
it is a role change, not a read mutation: while another app holds the role this app stops receiving the owner's messages, and getting the role back is a system dialog. It stays an open position in the row.

**What has and has not been run.** The shell inside each device script (`$ProbeIdentity`, `$ProbeCounts`, `$ProbeSubselect`, `$ProbeZeroThread`, `$ProbeUnreadByThread`) is extracted and run by `tools/device/test_device_scripts.py` under `sh -n`
and against **fake** `content`, `pm`, `dumpsys` and `cmd` commands (35 tests), and `tools/device/mutants_device_scripts.py` applies thirty-four mutants, each of which must fail it. **The fakes imitate `Row: N col=value`,
`No result found.` and one `dumpsys package` layout; the real ones are not run.** **The PowerShell:** the coordinating session reports that it **parses with no errors under `pwsh` 7.4.22** (the real parser, both before and
after this change) and that it **ran the script end to end against a fake `adb`** with `-SkipShots`, exit 0, with the new sections and their `NOT ASKED` / `UNANSWERABLE` labels printing as designed. That is their observation and
is not reproduced by anything in this repository; the bracket-balance and token tests here are the stand-ins that remain in the test file. **Executed only against a fake `adb`, by the coordinating session (`pwsh` 7.4.22):** the whole `-IncludeReadMutation` section, in **three** branches. (At head `fd70db4`) the refusal branch (an empty line at the prompt: candidate thread and
unread count, the `ABOUT TO CHANGE` warning, `SKIPPED ...: nothing was changed`) and the confirm branch (role-holder note, notification count, the before / after-opening / after-restart counts for the thread and, because the fake's
counts did not change, **`NOT cleared in the provider` with its three possible reasons, not a pass**: the behaviour worth recording, an unchanged count is reported as unexplained and not as success; it also exercised the role-holder
`UNANSWERABLE` branch). (Re-run at head `559f28b`, which parses with 0 errors, 2,845 tokens, and again ran the confirm path under a pseudo-terminal, ending in the same `NOT cleared in the provider (...)`) the **cannot-prompt branch**: under `-NonInteractive -IncludeReadMutation` the guard printed `NOT ASKED: this run cannot prompt ... Nothing was changed` before any survey or warning,
exit 0, report still written. **A detail of how it was reached:** the guard also blocks a **piped** stdin (`Console.IsInputRedirected`), so a piped run takes that `NOT ASKED` path and **only a real terminal reaches the confirmation**;
the confirm path was exercised under a pseudo-terminal (`script -qec`). Two details of those runs belong to the fake and are not findings (it returned the same unread rows for the SMS and the MMS inbox, so the candidate's count was
doubled, and it printed nothing for `cmd role`). **It has still never met a real `adb`, a real provider, or a phone on which this app holds the SMS role.**

**The report is always written, and says what was changed.** The whole run is inside `try` / `catch` / `finally`, with the one write of `device-report.txt` in the `finally`: a throw anywhere (a phone unplugged mid-run, a prompt
that cannot be read) still saves what had been measured, ends it with an `ABORTED: the script stopped before it finished: <message>` line, and exits non-zero. Before this, the report was written on the last line, so any earlier throw lost
the whole phone session, the same class of loss as the two rows left open on 2026-12-17. The `ABOUT TO CHANGE` warning is also put **into the saved report** (it used to reach the console only), and so is the owner's typed
confirmation, because the saved report is what gets pasted here as evidence and a before/after pair without the statement that the run marked a thread read would not say what had happened. The screenshot prompts get the same
treatment as the switch's: a run that cannot prompt says `NOT ASKED` for the screenshots, and a prompt that fails is `shot-<name> NOT TAKEN`, not an exception. (**The screenshot instructions themselves are unchanged**: whether the three that
open a thread should sit behind the switch is the owner's open question.) **What is still unforced inside `Read-Safe`:** its `catch` branch, a prompt that throws after the can't-prompt guard has passed. In particular the path where the **second** prompt ("press Enter when back") fails mid-section, which prints the `WARNING: could not wait for the owner`, has not been run; neither has the confirmation prompt returning `$null`. **Observed against the fake `adb` (coordinating session, `pwsh` 7.4.22, on the `.ps1` as of `2ef880c` with the one-character fix below applied, which is the script at `4847743`):** the `finally` path with **a forced throw at the device
check** (exit 1, `device-report.txt` exists and ends `ABORTED: the script stopped before it finished: No device in 'adb devices'...` then `(everything above this line is what had been measured)`); the same with **a throw mid-run** (the fake `adb` removed
after six calls, so a `CommandNotFoundException`: exit 1, the report exists, **four sections of measurements survived** above the same `ABORTED` shape); **both** report lines for the change (a pty confirm run's saved report holds one `ABOUT TO CHANGE`
line and one `the owner confirmed by typing thread id ...` line); and the cannot-prompt guard again (`-NonInteractive -IncludeReadMutation` exits 0 with `NOT ASKED`). The coordinating session later ran the screenshot gating three ways under a pseudo-terminal at `9765ac5` (default: three `SKIPPED`; switch and `yes`: all six attempted; switch and `no`: three `SKIPPED` with the other reason), and that run found the defect described below. **Still executed by nothing:** `Read-Safe`'s `catch` branch (a prompt that
throws after the guard passed, including the second prompt's `WARNING: could not wait for the owner`), the screenshot fail-safe path itself, git provenance on a copy outside a checkout, and a real `adb`, a real provider's
and a real `dumpsys`'s output (including the signing line's layout on the owner's Android version). The first run on a phone is the first execution of those.

**What the string checks missed, said plainly.** Head `2ef880c` contained one character that stopped the whole script from compiling: `Say "... thread id $t: the thread ..."`, where PowerShell reads `$t:` as a scope- or drive-qualified variable (like `$env:PATH`) and
`:` is not a valid name character. **25 tests and 23 killed mutants did not see it, and it was pushed**, because every one of them is a lexical check on a string's position or presence and none of them parses PowerShell; the limit was stated in this file and in
the PR from the start, and it was exactly the limit that bit. A real `pwsh` parse found it at once, and the fix is `${t}:`. It is the third instance of the pattern this script exists to prevent: **2.8j-a lost to an unverified copy of the script, 2.8k-a lost to an
unverified build, and a push that would have cost a phone session on the first line it ran.** A regression test now checks for exactly this shape (a variable followed by a colon) and a mutant reintroduces it; **that is another string check and is not the guard**. The guard
against the class is a real parse of every `.ps1` on every push, which is the `powershell` workflow (§5 table; it is its own PR, and until it merges nothing in CI parses PowerShell). The string test stays, labelled as what it is.

**Windows PowerShell 5.1, said no more strongly than the evidence allows.** The script has been parsed on 7.x (`pwsh` 7.4.22 and 7.6.11) and **never on 5.1**, and nothing available to the repository can produce a 5.1 parse. The coordinating session scanned both `.ps1` files for syntax that only parses on 7.x (null-coalescing, the ternary, the `&&` and `||` pipeline chains, `$PSStyle`, `ForEach-Object -Parallel`, `using namespace`) and found none; **"no 7.x-only syntax found" is not "parses on 5.1"**. What closes it with data is the new first line of the identity section: the owner's next run says which edition they have.

**A screenshot it said it had taken and had not.** Until this change `Shot` ran `screencap` and `adb pull`, threw away what they printed, never read the exit code, and then said `shot-<name>.png written` unconditionally. The coordinating session's first run with screenshots enabled (a pseudo-terminal, a fake `adb`) produced a report listing **six** screenshots and **no `shot-*.png` file at all**. For three of them the owner would already have had threads marked read, which cannot be undone, and been told the evidence was there. The path had been executed by nothing. This is the third unexecuted path to turn out broken (2.8j-a's probe missing from the copy run, 2.8k-a run against a stale build, now this), which is the argument for executing a path rather than reasoning about it.

`written (<n> bytes)` is now said only when `adb pull` exited 0 **and** a non-empty file is on the computer; otherwise `shot-<name> NOT WRITTEN:` with the reason and what `adb` said. The old file of the same name is deleted first, so an earlier run's picture cannot pass, and so is the phone's temporary copy. **The PNGs land next to the report** (`-Out`'s folder), not wherever the script was run from. Four tests run the script's own `Shot` function under `pwsh` against a fake `adb` (written; no file; zero bytes; failed pull with a partial file), and four mutants cover them. They need `pwsh`: without it they now **fail** (step 2.30); `ALLOW_NO_PWSH=1` skips or reports `NOT RUN` and prints `NOT A FULL RUN`, and CI sets nothing, so there they cannot be skipped. This runs `Shot` alone, not the whole script, and not on 5.1 or with a real `adb`.

**What it leaves on the phone.** Each device script it pushes is removed with `adb shell rm -f` after it runs, and each scratch file a device script writes (`dr-query.out`, `dr-thread.out`, `dr-unread.out`, `dr-notif.out`) is
removed by that script at the end of the step that wrote it (a test checks the first four and a mutant that leaves one is killed). **Limit:** a run that is interrupted (the cable pulled, the phone locked mid-step) can leave
`dr-*.sh` or `dr-*.out` in `/data/local/tmp`. They hold structural columns only (row numbers, thread ids, `read`), never a body or an address, and `adb shell rm -f /data/local/tmp/dr-*` clears them. **One guard is
seen only in a harness (`docs/10` §4 rule 11, said in those words):** a count that comes back empty because the scratch file could not be written is reported as `ERROR: could not read the query output` and not as 0
(defaulting it to 0 would be exactly the plausible number this script exists to avoid). It was found with a fake that has no `/data/local/tmp`; on a real phone `> file` creates the file even when the query fails, so the case
has **not** been observed on one.

**Before running it on the owner's machine:** PowerShell sends its own usage telemetry to Microsoft unless `POWERSHELL_TELEMETRY_OPTOUT=1` is set (the coordinating session's run attempted it and this container's proxy refused).
It carries no script content and no phone data, so this is a note and not a leak; set it first anyway, given what the script touches. The script's usage comment says so.

**What it is not.** It is not a gate and nothing runs it automatically. The
screenshots are taken behind a prompt, so the figures and the images come from
whatever the phone was showing, which is the owner's word, not the script's. A
warm launch here finishes in a fraction of a cold one and **that difference does
not locate the cost**: the repository that caches derived previews is held for
the life of the process, so the database open and the preview derivation both
sit on the cold side of it and cannot be told apart by this script. Step 2.8k
exists because of that.

**What one run reported (2026-12-17, the owner's phone, a pre-2.8j build).**
Counts, not content; the device's serial is deliberately not recorded here.

| Reported | Value |
|---|---|
| Provider threads | 2,521 |
| Threads with a blank snippet | 175 |
| Threads with no message rows at all | 3 |
| SMS rows / MMS rows | 14,337 / 596 |
| Unread SMS rows in the inbox | 6,184 |
| Message rows inside the blank-snippet threads | 665 |
| Biggest blank-snippet thread | 60 rows |
| **Rows per preview** | **3.8** (1.0 is what step 2.8j's bounded read returns) |
| Cold launch, twice | displayed +663 ms / +618 ms; fully drawn +6 s 736 ms / +5 s 928 ms |
| Warm launch, twice | displayed +108 ms / +115 ms; fully drawn +407 ms / +407 ms |

**What this settles, and what it does not.** It settles the *size* of the
unbounded preview read on one real inbox: 3.8 rows returned for every row
needed, 665 against 175. That is a real multiple and it is **far smaller than
the x20.00 the emulator showed in step 2.8e**, because that cell was built with
20 messages per thread while this phone's blank threads hold 3.8 on average.
Step 2.8j is still right, and the saving it makes on this phone is 490 rows out
of 14,337 -- **so no part of the 6-second cold open is attributed to it here**.

It does **not** settle which stage is slow: the build in this run predates step
2.8k, so no `SmsOrg/Perf` line was emitted and row 2.8k-a stays open. Nor does
it answer row 2.8j-a: the copy of the script in that run did not contain the
section 1b sub-select probe, so the provider was never asked whether it accepts
the one-row-per-thread selection. Both need a second run on a build and a script
from `main`.

## 6. Manual release checklist (real phone, before each install)

- [ ] Install over previous version; existing labels and overrides kept.
- [ ] Receive SMS on SIM 1 and SIM 2; SIM badge correct.
- [ ] Send from SIM 1 and SIM 2.
- [ ] Receive an image MMS.
- [ ] Bank OTP: notification Copy OTP works from lock screen.
- [ ] Phone restarted → first SMS after boot received.
- [ ] Battery: Settings → Battery → app usage normal after 24 h.
- [ ] On Xiaomi/Oppo-type phones: app allowed in autostart / no battery restriction (document the steps on the settings screen).

## 7. Device test queue -- what is waiting for a phone

Everything in this repository that cannot be answered by a JVM or Robolectric
test, collected so one session with a phone on USB can clear it. It is a
**living list**: a step that defers something to a device adds a row here in the
same PR, and whoever runs it records the date and the result in the step's own
section above rather than only ticking the box.

**Some rows no longer need the owner's phone.** A question about what the
Telephony provider *does* -- permissions, NULL semantics, sort order -- can be
answered on the emulator a cloud session can run (§5.1). A question about **how
long something takes** cannot: that emulator has no hardware virtualisation and
its timings measure the host. Rows about timing, about the owner's own 175
blank-snippet threads, and about Android 17 behaviour stay here.

Why a list at all: each of these needs a phone, a cable and twenty minutes of
attention, and that is a worse fit for "at the end of every step" than for one
sitting. The cost of deferring is that the rows below are the only part of this
app whose behaviour is **unverified**, so the list is kept short and visible on
purpose.

### 7.1 Setup, once per session

```bash
adb devices                      # one device, "device" not "unauthorized"
./gradlew :app:installDebug
adb shell cmd role add-role-holder android.app.role.SMS app.smsorganizer.debug
adb shell dumpsys role | grep -A2 'android.app.role.SMS'   # confirm the holder
adb logcat -c && adb logcat -s SmsOrg/Rx SmsOrg/Notify SmsOrg/Ui
```

The debug build carries `applicationIdSuffix .debug`, so it can hold the role
while the user's real SMS app is a release build of something else -- but only
one app at a time holds it, so **the phone stops delivering SMS to its normal
app for the duration**. Hand the role back when finished:

```bash
adb shell cmd role remove-role-holder android.app.role.SMS app.smsorganizer.debug
```

### 7.2 Open rows

**Row ids are step-scoped, and a step allocates only its own.** `1.8-a` is the
first row step 1.8 added; the next step to add one takes `2.1-a`, not the next
integer. The ids were globally numbered until step 1.7d, and that is what
changed: a global integer has to be allocated across sessions that cannot see
each other's working trees, so two parallel steps both claimed 44 and every row
and cross-reference in six files had to shift -- which only worked because the
step that shifted them checked `origin/main` rather than trusting the number it
had been given. A step-scoped id cannot collide, never needs renumbering, and
survives a row being reworded or moved. The table stays in the order the rows
were added, so the ids are deliberately not in order; the id is the handle, not
the position. The `Step` column is gone because the id carries it, and two
places that could disagree about which step owns a row is one too many.

| Row | Test | What to do | Why it needs the phone |
|---|---|---|---|
| 1.3d-a | **TC-RX-01** | Send an SMS to the phone; a row appears in the inbox and a notification on the `personal` channel, within ~1 s | That Android delivers `SMS_DELIVER` to this receiver at all. Nothing below the platform can be faked into proving it |
| 1.3d-b | **TC-RX-02** | Send a >160-character message (≈500 is the catalog's case); **one** row, whole body, one notification | The JVM half (the join) is covered by `IncomingSmsFromIntentTest`; what is open is that the platform really hands over the parts in order, concatenated by the network the phone is on |
| 1.3d-c | **TC-RX-03** | `adb shell am kill app.smsorganizer.debug`, then send an SMS | A manifest receiver starting a dead process is platform behaviour, and the most common real-world failure (OEM battery killers) |
| 1.3d-d | **TC-RX-04** | `adb shell dumpsys deviceidle force-idle`, send an SMS, then `unforce` | Doze does not exist off-device |
| 1.3d-e | **TC-RX-10** | With `SmsOrg/Rx` logging, time insert → classify → notify; well inside the ~10 s `goAsync()` allows | `pendingResult.finish()` and the window it belongs to are observable only in a real broadcast. docs/07 §3.7 says why no JVM test pretends otherwise. The "even with ML enabled" half waits for phase 2b |
| 1.3c-a | **TC-RX-06**, device half | A promotional message arrives: the notification is **silent** (no sound, no heads-up) | The channel's `IMPORTANCE_LOW` is asserted off-device; that the phone then stays quiet is an observation |
| 1.3d-f | **Notification tap** | Tap the notification with the app closed, and again with it open on another thread: the right conversation opens both times, and Back goes to the inbox | `singleTop` + `onNewIntent` + `PendingIntent` delivery is three platform behaviours in a row (ADR-0007). `ConversationIntentTest` pins the intent's contents and nothing more |
| 1.3c-b | **Mark read action** | Tap *Mark read*: the notification goes away, the thread stops being bold, and no screen has to be open for it to work | The receiver runs with no activity alive, which is the case a Robolectric test cannot set up |
| 1.3c-c | **`POST_NOTIFICATIONS` flow** | Fresh install on Android 13+: grant the role, see the permission prompt, grant it, receive a message. Then revoke it in Settings and confirm `SmsOrg/Notify` logs the refusal | Android 13+ drops every notification until this is granted, with no exception and nothing in the log -- the exact failure that looks like a broken receive path (docs/08 §7) |
| 1.3d-g | **`seen = 1`** | After a message arrives, check no *second* "new message" notification appears from the system, and `adb shell content query --uri content://sms --projection _id:seen --where "seen=0"` returns nothing for it | docs/10 §4's reason for the flag is the behaviour of some Android builds, which is only visible on one |
| 1.2d-a | **TC-PERF-02 re-run** | `./gradlew :benchmark:connectedBenchmarkAndroidTest`, read the JSON (not the exit code) and update §3.23 | The conversation fixture changed after the 2026-12-04 measurement, so that figure is stale. An emulator's frame timings measure the host machine, so there is no substitute |
| perf-inbox | **The inbox's frame timing with a few thousand conversations** (docs/10 §6 rule 6) | Add a fixture of 2,000 to 5,000 conversations to `:benchmark` and run the inbox scroll and a burst of arriving messages, before and after `flowOn` in `ObserveInbox`. **Not claimed until someone runs it** | The JVM tests prove the lists are built off the caller's thread (`ObserveOffCallerThreadTest`), and the JVM cost of the mapping fell from about 10 ms to about 1 ms of the collecting thread's CPU per emission at 1,000 conversations (warm, a floor). Whether a phone drops fewer frames is not measured |
| 1.3d-h | **DLT sender, end to end** | A real message from an Indian DLT header (`AX-HDFCBK-T`) lands as transactional, and an OTP message on the `otp` channel | *Half unblocked by step 2.8g (ADR-0035):* the app's handling of an alphanumeric `-T` sender, end to end on an emulator, is `TC-SIM-05/09`. **What this row still needs a real bank message for:** what a real carrier puts in the PDU (TON/NPI variants, encodings nobody here has seen), that the OS routes `SMS_DELIVER` to this app, the `otp` channel on a real notification stack, and `goAsync()`'s real budget |
| 1.4c-a | **TC-TX-02** | Airplane mode on, send a message from the conversation screen: the bubble goes to failed and a `send_failed` notification appears with Retry. Airplane mode off, tap Retry on the bubble and again on the notification: the message goes out and the notification disappears. *Unblocked by 1.4d, which gave the screen its composer; `adb shell service call isms` is not a substitute, because it bypasses this app's `PendingIntent`s entirely* | The whole chain is platform behaviour: `SmsManager` really dividing and sending, the status `PendingIntent` really coming back to an unexported receiver, and the row really moving. The unit tests pin each link and none of the joins **PART ANSWERED 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), **on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data).** The `send_failed` notification **does** post when a send is refused, and an in-thread send refused by `SmsManager` shows the bubble as "Not sent" with Retry. **Not shown:** the Retry chain this row asks for end to end -- tapping Retry on the bubble AND on the notification with airplane mode off, and the notification then going away. **And a defect beside it:** the same refusal from the **New message** screen is invisible. Captured before and after: the inbox row's text, its content descriptions and its screenshot are the same but for the preview, which shows the failed message's own words with an unread dot -- it reads as a received unread message. Nothing marks it failed anywhere a user or a screen reader would meet it; only opening the thread reveals "Not sent" + Retry. `ComposeViewModel.kt`:110-118 clears the draft, catches, and logs -- and `ComposeUiState` has no error field at all, so there is nowhere for one to go. The KDoc's own reasoning is "the Retry they need is in the thread they can reach from the inbox", which rests on an inbox marker that is not there. |
| 1.4c-b | **Delivery report, failed** | Send to a number that will not accept the message, with a delivery report: the row's `status` ends FAILED, not COMPLETE | **ADR-0008's only real check.** Whether the platform's fill-in reaches the receiver -- and so whether the status-report PDU is readable at all -- cannot be observed off-device: a test builds the broadcast with the `pdu` extra already on it |
| 1.4d-a | **TC-TX-04, both SIMs** | On a dual-SIM phone: the picker lists both SIMs with the system's own names and colours, opening a thread starts on the SIM its last message used, choosing the other one sends on it, and the badge under each bubble names the SIM that really carried it | The whole feature is `SubscriptionManager` answering truthfully, which no emulator does: Robolectric's shadow serves whatever the test seeded, and a single-SIM emulator reports one subscription whatever is asked. It is also the only way to see that the carrier's name and tint are the ones the phone's own Settings show |
| 1.4d-b | **`READ_PHONE_STATE` refused** | Deny the permission in Settings and reopen a thread: no picker, no badges, and a message still sends on the default SIM | The refusal path is unit-tested, but what it costs the user is a judgement only visible on a phone |
| 1.4e-a | **TC-TX-05, from another app** | Tap an `sms:` link in a browser, and share text to this app from the Share sheet: the composer opens with the number and the text already in it, and Back reaches the inbox rather than the other app's screen | The unit tests pin the parser and which intents are let through; whether Android actually offers this app in the Share sheet, and what the other app really puts in the intent, is only visible between two real apps |
| 1.4e-b | **TC-TX-06, a real call** | Reject an incoming call with a quick reply: it is sent, appears in the thread, and no screen of ours ever appears | The call screen is the system's, and it is the one component whose failures the user cannot see. A Robolectric `Service` proves the lifecycle, not that the dialer starts it |
| 1.4f-a | **TC-RX-08, reply from the shade** | On a dual-SIM phone, with the phone locked: type a reply into the notification, send it, and watch the notification go while the message appears in the thread -- sent on the SIM the incoming message arrived on. Then do it again from a watch or Android Auto if one is to hand | The mutability of the `PendingIntent` is asserted off-device, but whether the platform's fill-in really carries the text is the same question ADR-0008 left open for delivery reports, and the answer is only visible on a phone. Replying while locked is also the case the `showsUserInterface` flag exists for |
| 1.5a-a | **TC-READ-05**, real provider | A thread holding both an SMS and an MMS from a real phone shows them in the right order | The unit half is closed in CI by 1.5a's `an MMS date in seconds sorts correctly against an SMS date in milliseconds`. What is left is that a real provider really does keep the two columns in different units -- docs/04 §2 says so from Fossify and QKSMS issue history, and a phone is the only thing that can confirm it. Rides along with TC-MMS-01 in 1.5c |
| 1.5b-a | **TC-MMS-01 and TC-MMS-02, display halves** | Open a thread that already holds an image MMS put there by whatever app was the default before this one: the photo is drawn, a caption under it, and in a group thread each bubble carries the sender's name | Nothing here needs 1.5c: these messages are already on the phone, and 1.5a made them readable. What a device adds is a real photo through a real decoder at a real density -- the baseline draws a flat colour -- and real group threads, whose address rows are the part of docs/04 §2 taken from other apps' issue histories rather than from a phone |
| 1.5c-i-a | **TC-MMS-04**, a real carrier's PDU | Once 1.5c-ii can log one: send an image MMS from another phone and confirm the parser reads the notification's content location, sender and size, and the downloaded message's parts, from the bytes an Indian carrier actually sends | Every PDU in CI is one this repo wrote (docs/07 §3.9), which proves the parser matches the spec and not that it matches Jio or Airtel. The field encodings come from OMA-TS-MMS_ENC-V1_3 and from reading two Apache-2.0 implementations, not from a capture. Logging the bytes is itself constrained -- a PDU holds the sender and the subject (CLAUDE.md) -- so this runs on a debug build, against a message sent for the purpose, and the finding is which *fields* were misread, never their contents |
| 1.5c-ii-a | **A group thread we created ourselves** | Receive a group MMS on this phone with this app as default, then open the same group in the phone's own messaging app: both show one conversation, and ours lists the user among the participants where the other does not | The thread is asked for with everyone the message names, including the user's own number, because the AOSP code that filters it out reads the SIM's own number and NFR-1 forbids that (docs/04 §2). The group is therefore not *split* -- every member's message names the same set -- but the participant list and the thread id differ from the stock app's. Whether that difference is visible enough to be worth an ADR is a judgement, and it needs two apps and a real group to make |
| 1.5c-ii-b | **A photo that really came off a carrier** | Once 1.5c-iii can download one: confirm the stored row's date is sane in the phone's own messaging app, the photo opens from the gallery, and `adb shell content query --uri content://mms/{id}/part --projection _id:seq:ct:cl` shows the layout at -1 and the slides from 0 | Every write in CI is read back by this app's own reader, which is a closed loop: the two halves can agree on a schema that no other app shares. The seconds/milliseconds column and the `_data` path are the two places where agreeing with ourselves is not enough |

| 1.5c-iii-a | **The platform really writes into our provider** | Receive an image MMS with mobile data on: the photo appears in the thread within seconds, and with a debug build `SmsOrg/Mms` logs the push, the download request and `RESULT_OK` in that order. Then `adb shell run-as app.smsorganizer.debug ls cache/pdu` after it has landed: **empty** | The one thing in the step no JVM test can reach. `downloadMultimediaMessage` hands the fetch to a service in another process, which then has to open a uri of an unexported provider of ours and write a PDU into it. Every link in that -- the `grantUriPermissions` grant, the mode the service opens with, the token surviving the round trip on the result intent's data uri -- is platform behaviour. Robolectric's `ShadowSmsManager` records that the call was *made* and fetches nothing |
| 1.5c-iii-b | **A carrier that says no** | With mobile data **off**, receive an MMS: nothing crashes, nothing appears, and `SmsOrg/Mms` logs a failure code with an `MMS_HTTP_STATUS`. Turn data on and send another: that one arrives. Also check `cache/pdu` is empty after the failure | This is the negative half of row 1.5c-iii-a and the input to 1.5d: what the real failure codes are, and whether the platform leaves a part-written PDU behind. TC-MMS-03 ("Tap to download") is 1.5d's row, and what it has to react to is whatever this one observes. A test can set any result code it likes; which codes an Indian carrier actually produces is a finding |
| 1.5d-i-a | **A message that waits** | With mobile data **off**, receive an MMS: the thread goes **bold** and a message with no body appears in it (the button is 1.5d-ii). `adb shell content query --uri content://mms --projection _id:m_type:ct_l:m_size:exp:retr_st` shows one row with `m_type = 130`, a content location, and `retr_st` at 0xC0 or above once the fetch has failed. Turn data on: the row **stays** waiting -- nothing retries by itself -- and a second MMS arrives normally beside it | Row 1.5c-iii-b is where a failed download disappeared; this is the same failure with something left behind. What the provider's own columns say is the only way to tell a row this app wrote from one it merely drew: the real `retr_st` a carrier's refusal produces is the figure 1.5d-ii's button reads, and it is a finding, not something a test can decide |
| 1.5d-i-b | **The same message pushed twice** | Leave an MMS undownloaded (data off) for as long as the carrier keeps pushing it, with a debug build attached: does `SmsOrg/Mms` log a second push for the same transaction id, and is it logged as `MMS already in hand` or as a fresh download request? | The free retry in this step -- a second push for a row whose last fetch failed -- is the one behaviour whose *trigger* belongs to the carrier. If Indian carriers never re-push, the path is dead code until 1.5d-ii's button replaces it, and that is worth knowing before writing anything that depends on it |
| 1.5d-ii-a | **The button, against a real carrier** | With mobile data **off**, receive an MMS and let the fetch fail. The bubble says "Download failed" with its size; turn data **on** and tap **Try again**: the words go back to "Not downloaded" at once, and the photo replaces the bubble within seconds. Then repeat with data left **off**: the words go back and then return to "Download failed" | The whole of TC-MMS-03 end to end, and the only place the *timing* is visible: the words changing the moment the column is cleared is this app's, but how long the platform takes to answer, and whether it answers at all with data off, is the carrier's. A Robolectric test asserts the call was made and fetches nothing |
| 1.5d-ii-b | **A message the carrier has dropped** | Leave an MMS undownloaded past its own `exp` (the figure `adb shell content query --uri content://mms --projection _id:exp` gives, in seconds). The bubble should read "No longer available" with **no** button. Then tap where the button was: nothing happens | The expiry is the carrier's promise and only a carrier can let one lapse. What is open is whether Indian carriers set `exp` at all -- a row with no expiry never reaches this state, and if that is the common case then the expired bubble is a path real users rarely see, which is worth knowing before 1.8 adds anything that depends on it |
| 1.6a-a | **TC-SRCH-02 against SQLite itself** | On a phone with a few thousand real messages, search for `50%`, for `_`, and for a word in mixed case; each finds what it should and not the whole inbox. Then search for a word that is only in a photo message's caption | Every `LIKE` in CI is evaluated by `FakeTelephonyProvider`, which is this repo's own reading of `LIKE`, `ESCAPE` and ASCII case folding -- a closed loop in exactly the way docs/07 §3.9 warns about. Whether SQLite agrees, and whether a real provider accepts an `ESCAPE` clause in a selection at all, is only visible on a phone. The MMS half also has a size to it that no fixture can show: the part table on a real phone holds every slide of every photo message ever received |
| 1.6c-a | **A deleted photo's file is really gone** | Receive an image MMS, note its part ids with `adb shell content query --uri content://mms/{id}/part --projection _id:ct:_data`, then delete the conversation from the inbox and let the undo expire. Re-run the query: no rows. Then check the paths the first query printed are gone from disk (`adb shell run-as`, or `adb shell ls` on an emulator with root) | This is a privacy claim, not a tidiness one (NFR-1): `_data` is a file inside the provider's own storage that this app may not open and so can never delete itself (docs/04 §2.1). All CI can show is that the part *rows* go, which `FakeTelephonyProvider` decides. If an OEM provider keeps the file, a deleted picture message is still on the phone and this step has a defect that only a device can find |
| 1.6c-b | **A thread row that outlives its last message** | Delete a conversation, let the undo expire, then `adb shell content query --uri content://mms-sms/conversations?simple=true --projection _id:message_count:snippet` and look for the thread id. Also just look at the inbox: a surviving row draws as **"Attachment"**, because an empty snippet is how an image MMS looks (docs/04 §2). While there, check `message_count` is a real number on every live thread | Nothing in this app may write the `threads` table, so whether an empty one survives is the provider's own triggers' business and only a phone can answer it. The second half is what a fix would depend on: filtering the inbox on `message_count = 0` would hide every conversation on a build that does not keep that column, which is why the filter is not there yet |
| 1.7a-a | **`date_sent`, against a real carrier** | On a phone with real messages: open the details of a few received SMS from different senders -- a bank, a person, a promotional header -- and see whether **Sent** reads as a time or as "Unknown". Then `adb shell content query --uri content://sms --projection _id:date:date_sent --where "date_sent=0"` and count how many rows have nothing in the column. Do the same for one MMS, where the column is in seconds | Whether Indian carriers populate `date_sent` at all is the whole question FR-M20's "exact sent time" rests on, and nothing off-device can answer it: every row in CI is one this repo wrote. If the answer is "almost never", then "Unknown" is the common reading of that line rather than the rare one, and 1.7b onwards should know that before anything else is built on the column -- it is also the de-duplication key the receive path matches on (docs/02 §4.1) |
| 1.7a-b | **The sensitive clipboard, as the phone actually renders it** | On Android 13+: copy a message holding an OTP from the bubble's menu, then open the clipboard preview (long-press any text field, or the Gboard clipboard). The text should be hidden or dotted until it is pasted. Copy an ordinary message and confirm it is **not** hidden. Then repeat on an Android 12 phone, where there is no flag: the copy must still work | `ClipDescription.EXTRA_IS_SENSITIVE` is documented as a *hint* to the clipboard UI, not a guarantee, and whether a given OEM's preview honours it is an observation rather than something a test can decide. Robolectric can say the flag is on the clip and nothing more |
| 2.5-b | **Mute and the unread count on a phone** (TC-MUTE-01..02, TC-SEL-03, device half; ADR-0023). *(This row was 1.7d-a, TC-SEL-03's other half, which waited for this feature and not for a phone: the muted and archived threads now exist, so the original steps are step 3 here.)* | Mute one thread from the selection overflow: its row gets the mute mark and a quiet count. From another phone send it a message: **no notification and no sound**, the count goes up, the row keeps its place. Send a message into an **unmuted** thread of the same sender: it notifies. Mute an **archived** thread and send into it: it comes back to the inbox, silently. **Mute one thread, archive another, leave a third unread, then *Mark everything read*: all three counts clear** (the old row 1.7d-a). Check a thread with both a text and a photo unread shows the sum, and a draft or a failed send does not add to it. Open the inbox on the biggest real inbox you have and watch for a stall | The JVM tests prove the rule, the failure direction and the count's shape against a fake provider and unencrypted Room. What a real provider's `type`, `msg_box` and `read` columns hold across years of traffic, the platform's own notification behaviour for a message we marked *seen* but not *read*, whether a heads-up from another app interferes, and what two more provider queries cost a large inbox only a phone shows **Partly answered 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43.** Mute from the selection overflow **works**: the row gained a mark exposed as `content-desc="Muted"`, stayed in the list in the same position, and the overflow then read **Unmute**, so the action reflects state. Unmuting removed the mark. Two things were **not** established: whether a muted row **keeps its unread count** -- the row's unread state before muting was not recorded, so this sitting cannot say -- and the **no notification, no sound** half, which needs a message sent from another phone (see the note above §7.2's receive rows). In passing, **FR-M19 reaches accessibility**: rows expose `"9 unread messages"` and `"1 unread message"`, correctly pluralised. **BACK HALF ANSWERED 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), **on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data).** A muted thread's unread count went 2 -> 3 on arrival and no notification posted, so "keeps its unread count" holds. This is the half a phone sitting on 2026-12-28 could not establish, having failed to record the row's prior unread state. **Not moved to §7.3:** the front half was observed on the owner's phone and this half on an emulator, so no single device has shown the row end to end. |
| 2.6-a | **The scheduled-send engine on a phone** (TC-SCHED-01..03, 06..10, device half; ADR-0024) | Install, make the app the default SMS app, grant **exact alarms** in Settings (Special app access), and schedule — **the UI is step 2.6b: schedule from the clock beside send in a conversation**. Then schedule a message two minutes ahead and lock the phone: it sends **at that minute** and appears once, with the right SIM. Reboot with one pending for later: it still sends. Revoke exact alarms and schedule again: it sends within a few minutes. Force-stop the app with one pending (Settings, Force stop): it does **not** send until the app next starts, then sends at once if under an hour late and not at all if over (the overdue rule) | The JVM tests prove the rule, the claim, the re-arm and the alarm calls against fakes, unencrypted Room and Robolectric's alarm shadow. What a real `AlarmManager` does in Doze and on each OEM's battery manager, whether `BOOT_COMPLETED` is delivered after a **force-stop** (it is not, by platform design: the next launch re-arms), what the exact-alarm grant screen looks like, and the SQLCipher migration only a phone shows |
| 2.6-b | **A scheduled message that does not go, on a phone** (TC-SCHED-05, 2.6c-i; ADR-0024) | Schedule a message two minutes ahead and switch the phone **off** for an hour: when it is on, the notice says it was missed, tapping it opens the Scheduled screen, **Discard** removes it, and the text was never sent on its own. Schedule one, turn off SMS permission for the app, wait: the notice says the phone refused it and **Retry** works once it is granted. Force-stop the app mid-send if you can, and check the words say it *may* have gone. Look at the notices on a **locked** phone with a secure lock screen: they must show no text and no number | The JVM tests prove the rule, the words, the actions each notice carries and that none can send a missed message. What a real shade and lock screen show, the channel's sound and importance as the user has set them, and `MainActivity` landing on the right screen from a notification are only seen on a phone |
| 1.6b-a | **What the contacts name filter actually matches** | On a phone with real contacts, search a contact's full name, then their first name alone, then three letters from the *middle* of it, then the same in the wrong case. Record which of the four find their messages | `Phone.CONTENT_FILTER_URI` is documented as filtering on display names and **never says whether that is a prefix, a substring or a token**, so this repo has no right to an opinion: `FakeContactsProvider` keys its rows on the exact filter term and the test asserts only the URI asked for (ADR-0010). What the provider does with that URI -- and whether two OEM builds do the same thing -- is the one part of 1.6b with no CI answer at all. If it turns out to be prefix-only, "middle of the name" never works and that is a UI expectation to set, not a bug to fix |
| 1.6b-b | **The ten-digit join against real traffic** | Pick a contact who has texted from more than one format (or save their number with `+91` while the thread's messages arrived with a leading `0`), search their name, and check every message in the thread is found. Then check a contact saved with a landline or a short code | The suffix rule is the whole of ADR-0010 and CI only ever sees synthetic addresses this repo wrote. What a real Indian inbox holds in `address` across several years and two SIMs -- `+91`, `0`, bare, spaced, and the occasional eleven-digit oddity -- is the thing the rule is a bet about |
| 1.6b-c | **Search with `READ_CONTACTS` revoked** | Revoke contacts in Settings, search a contact's name (expect: nothing by name, but their messages still found by any word in them), then grant it again and search once more without restarting the app | The degradation and the absence of caching are both asserted against a fake that throws `SecurityException` on command. That a real provider refuses the *filter* URI the same way it refuses `PhoneLookup` -- rather than returning an empty cursor, or throwing something else -- is a platform behaviour |
| 1.6d-a | **A real carrier's headers, against a real block** | On a phone with real traffic: block a bank from one of its threads, then wait for the same brand to arrive through another operator's route (`AX-` and `VM-` prefixes on the same six letters) and confirm neither notifies and both sit in the Blocked folder. Then block a 10-digit sender and confirm no DLT brand goes quiet with it | Every header in CI is one this repo typed. Whether Indian operators really send one brand under several prefixes -- and whether the headers they send match `SenderParser`'s pattern at all once roaming, `-G` government traffic and older suffix-less headers are in the mix -- is a finding about the network, not about this code. The blocked set is in memory until 2.1, so this row is one sitting: a reboot clears it |
| 1.7b-a | **Forwarding, end to end** | Long-press a received message and tap **Forward**: the composer opens with the words already in it and the recipient box **empty**. Type a different number and send: the message lands in that thread, and the thread it came from is untouched -- same place in the inbox, nothing newly bold, the original message's own time unchanged. Then forward again and press Back without sending: the thread is still on screen behind it | The graph's one line of wiring is the only thing this step builds that no test in this repository covers: nothing launches `SmsOrganizerNavHost`, which is true of every wiring line in that file, so the mutation that makes `onForward` do nothing survives (§3.16). That Forward really reaches the composer, and really reaches it with those two arguments, is therefore an observation. The "untouched" half is also only honest against a provider with triggers of its own -- CI's fake has none |
| 1.7b-b | **A text-only MMS, if Indian traffic has any** | On a phone with real messages, find an MMS with words and no attachment -- `adb shell content query --uri content://mms/part --projection mid:ct:seq` and look for a message whose only part is `text/plain` -- and confirm **Forward is offered** on it. Then open a photo message, once with a caption and once without, and confirm it is **not** | `canBeForwarded` admits a message whose whole content is its words, whatever table it came from, and the text-only MMS is the case that clause exists for. Whether such rows occur at all in an Indian inbox is a finding and not something CI can decide: every MMS in CI is one this repo wrote. If they never occur, the honest rule is "SMS only" and the clause is admitting a case that does not happen -- worth knowing before 1.7d or 2.1 builds anything else on it |
| 1.7c-a | **The round trip out to a real contacts app and back** | From a thread with an unsaved number, open the sender overflow and tap *Add to contacts*: the phone's contacts app opens on its new-contact screen with the number already in it. Save, press Back once, and the thread's title and the inbox row should read the new name **without the app being restarted**. Then long-press that row: the item should now read *Open contact*, and tapping it should show the contact that was just saved. Repeat the first half on an OEM contacts app (Xiaomi, Samsung) and note whether `RawContacts.CONTENT_TYPE` resolves there as it does on AOSP | Three links, none of them reachable from CI. That the intent is accepted and the extra honoured is the contacts app's contract with the platform; that saving a contact makes the provider notify **this** process is the platform's; and only then does the observer in `PhoneLookupContactRepository` do the job CI tests it doing. The repository test fakes the notification with `notifyChange`, and docs/07 §3.16 says so. The MIME type is the one place two current Android pages contradict each other (ADR-0012): "Modify contacts using intents" says `RawContacts.CONTENT_TYPE`, Common Intents says `Contacts.CONTENT_TYPE`, and which one an OEM's manifest filters on is an observation rather than something this repo can decide |
| 1.7d-b | **Mark everything read, against a real notification shade** | On a phone with real unread threads: let two or three notifications post, send a message that fails (airplane mode mid-send) so a **send-failed** notification is up too, then use *Mark everything read* from the inbox overflow. Every conversation notification goes; the send-failed one stays. Then repeat with the shade already empty, and with the app's notifications blocked in system settings | `cancelAllIncoming` reads `NotificationManager.activeNotifications` and cancels the ones with a null tag, keeping `SEND_FAILED_TAG`. Robolectric's shadow of `activeNotifications` returns what this repo posted into it, in this process -- it cannot show what a real shade does with grouped notifications, a summary, or a notification the system has already dismissed, and `activeNotifications` is documented to return only what the app itself posted. Whether "every incoming one" really means every badge the user can see is therefore a device finding, and the send-failed survivor is the half most likely to be wrong |
| 1.8-a | **The light frame at every cold start** | With **Dark** chosen, force-stop the app (`adb shell am force-stop app.smsorganizer.debug`) and open it from the launcher. Watch the first frames: is there a visible flash of the light theme before the inbox draws dark? Repeat on a cold boot and with the app swiped out of recents, and say whether it is noticeable or whether you had to look for it | DataStore's first value is asynchronous, so the composition starts at `FOLLOW_SYSTEM` and switches when the file has been read -- one frame on a warm cache and an unknown number on a cold one. How long that is depends on the phone's storage and on what Android is doing at launch, which no JVM test can stand in for. The fix if it is visible is a blocking first read at startup, which docs/03 §4 forbids in production code without a reason, and "it looked wrong on a phone" is the reason that would earn the exception. Measure before changing anything **A mismatched first frame was observed 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43, but this row's stated cause was NOT confirmed.** Set up the other way round -- app preference **Light**, phone night mode **on** -- a cold start showed a **dark** window first: run 1 `+784 ms` luminance 3, `+1643 ms` luminance 186, `+2570 ms` luminance 249; run 2 `+902 ms` luminance 3, `+1733 ms` luminance 249. Run 1's middle sample is a genuine intermediate, so it is a cross-fade, not a one-vsync swap. Each screencap costs ~0.9 s, so these **bound** rather than measure it: the wrong colour is on screen for **at least ~0.8 s** and is gone by ~1.7 s -- not a flash you have to look for. **Which mechanism causes it is still open.** This row blames DataStore's asynchronous first value; a second candidate is structurally present, because `app/src/main/res/values/themes.xml` and `values-night/themes.xml` give the platform window a background chosen by the **system's** night qualifier while Compose follows the **user's** `ThemePreference`. **Both predict a dark first frame in the configuration tested, so this observation cannot tell them apart.** The light-frame direction this row is named for (app Dark, phone in light mode) was **not** observed: it needs the owner's own night mode turned off. |
| 1.8-b | **The choice survives the process, not just the scope** | Choose **Dark**, then `adb shell am force-stop app.smsorganizer.debug` and reopen: still dark. Then reboot the phone and open it again: still dark. Then `adb shell pm clear app.smsorganizer.debug` and open it: back to Follow the system, and the three choices still work | TC-THEME-02 ends a DataStore's *scope* and builds another over the same file, which is as close to a restart as a JVM test gets. What it cannot reach is Android killing the process mid-write, a reboot with a cold page cache, or the app's data being cleared -- and a preferences file is exactly the kind of small write that an abrupt death is supposed to leave either whole or absent **Partly answered 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43.** The process half **passed, with a control**: with Dark chosen, pid `19531` -> `am force-stop` -> `pidof` returned empty -> relaunch as pid `25295`, a genuinely different process, and Dark was still selected. The pid change is the control; without it the observation would not separate "survived the process" from "the process never died". The **reboot** and the **`pm clear`** halves were **not run** -- `pm clear` destroys the encrypted database and the sitting had no mandate for that. |
| 1.8-c | **The system's own dark mode, and the window behind Compose** | With **Follow the system** chosen and the app *open*, flip the phone's dark theme in the shade: the app recolours without being reopened. Then set the phone's dark-theme schedule to sunset and leave the app open across it. Then choose **Dark** on a phone in light mode and look at the edges: the status and navigation bars, the window behind the first frame, and the app's card in recents | Two things, both only visible on a phone. TC-THEME-03 drives `LocalConfiguration` itself, because Robolectric's `setQualifiers` does not dispatch `onConfigurationChanged`; whether the platform really publishes a new `Configuration` to a running composition -- and whether an OEM skin does it the same way -- is an observation. The second half is a known gap, not a question: `res/values-night/themes.xml` is picked by Android from the night qualifier before any Kotlin runs, so the preference cannot reach it (ADR-0013). What is open is how much of it the user actually sees **Partly answered 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43: the in-app choice does override the phone.** Background sampled from the raw framebuffer, same screen and same phone, only the app's own setting changed, with the phone's night mode ON throughout: app **Dark** -> rgb(19,19,19); app **Light** -> rgb(249,249,249); app **Follow the system** -> rgb(19,19,19). The **window behind Compose** is a separate matter and is covered in row 1.8-a. The live flip in the shade, the sunset schedule and the recents card were **not run**. |
| 1.8-d | **Settings as a user reaches it** | Open Settings from the inbox's overflow, change the theme, and come back **both ways** -- the arrow in the bar and the system back gesture -- confirming each time that the inbox behind it is already in the new theme rather than recolouring on arrival. Then rotate the phone on the Settings screen and confirm the chosen radio survives | Both ways, because only one of them is this step's: the arrow is `SettingsEvent.Back` and is unit-tested, while the system gesture is Navigation Compose's own `BackHandler` inside `NavHost` -- step 1.8 adds none, and nothing in this repository launches a `NavHost` (the gap §3.16 names for forwarding). **Step 1.7d added the overflow item, so this row is runnable** where before it could not be run at all. It is still a device row, and now for a second reason: the two layers between the tap and the screen -- `InboxRoute`'s dispatch of `OpenSettings` and the `navigate(Settings)` call in the nav graph -- have no test of any kind, which §3.16 records with the two mutants that survive there. A phone is the only thing in this project that exercises them |

| 2.1-a | **TC-KEY-01** (device half) | Install the debug build as the default SMS app, receive an SMS, then `adb exec-out run-as app.smsorganizer.debug ls -l --time-style=full-iso files/db.key databases/` and note both files' mtimes and the database's size. `adb shell am force-stop app.smsorganizer.debug`, receive a second SMS, repeat the `ls`. `adb logcat -s SmsOrg/Rx SmsOrg/Db` shows no `failed` line across both | That the **real Android Keystore** accepts the key specification (AES-256-GCM, no user authentication, StrongBox only where present) and unwraps it in a new process. `db.key` must be unchanged (same mtime) and `app.db` must have grown, which is "the same passphrase after a restart" and "the label was written" in one observation. The JVM half uses an ordinary AES key |
| 2.1-b | **TC-KEY-02** | `adb exec-out run-as app.smsorganizer.debug cat databases/app.db > app.db`, then `sqlite3 app.db .tables` and `head -c 16 app.db \| xxd` | The file must be **unreadable with plain `sqlite3`** ("file is not a database") and must not start with `SQLite format 3`. No JVM test can say this: Robolectric cannot load SQLCipher (§3.10), so every Room test runs on unencrypted SQLite. This is the only place the database is observed to be encrypted at all |
| 2.1-c | **TC-KEY-03** (device half) | With a populated database: `adb shell run-as app.smsorganizer.debug sh -c 'head -c 20 /dev/urandom > files/db.key'`, then receive an SMS. A notification appears (no crash), `databases/app.db` has a new mtime and the size of a near-empty schema, and a **following** SMS adds to it. Repeat with `files/db.key` deleted | That a key file corrupted *on a real phone* is recovered from with the real SQLCipher, including that the old `-wal` and `-shm` go with the file. **Since step 2.2 the rescan is observable, and this row asks for it** (ADR-0016): after the corruption, relaunch the app as the default SMS app, and an `inbox-scan` work request must run (`adb shell dumpsys jobscheduler \| grep -A3 app.smsorganizer`, or `adb logcat -s SmsOrg/Rx` showing no `scan failed`) and `databases/app.db` must then grow past the near-empty schema size as the labels return, **on a launch that is not the first**. The row got stronger, not weaker: it used to be able to say only that no rescan could be seen, because the flag it named is deleted and the state it replaced (`scan_state`, absent after a recreation) is what starts one |
| 2.1-d | **A minified build opens the database** | Build `:app:assembleRelease` signed with the debug key, install it as the SMS app and repeat row 2.1-a | Checked statically in 2.1 and not repeated here: the unsigned release dex still holds `AppDatabase_Impl`, `SQLiteConnection` with `nativeOpen`, and `SupportOpenHelperFactory`; `libsqlcipher.so` is present for all four ABIs and `zipalign -P 16` accepts the APK (16 KB pages). **What stays open** is that the minified app then *opens* the database. The minified `benchmark` build cannot answer it, by design: it uses in-memory repositories and never opens the database |

| 2.2-a | **TC-SCAN-01** | On a Pixel 6a-class **device** (a cloud emulator without hardware acceleration is not evidence for a 60 s budget: its provider and CPU are not a phone's), make the debug build the default SMS app (`adb shell cmd role add-role-holder android.app.role.SMS app.smsorganizer.debug 0`), seed **10,000 synthetic SMS** into `content://sms` (synthetic only, CLAUDE.md), open the app, and read `adb logcat -s WM-WorkerWrapper` for `Starting work for app.smsorganizer.scan.InboxScanWorker` and the `Worker result SUCCESS` line | The time from those two lines is the **scan's work**, and it must be under 60 s. It is not the wait before the work starts: ordinary one-time work has no bounded time to start (ADR-0018), and that wait is also what row 2.2-a records, as the gap between opening the app and the first line. Nothing in 2.2 bounds it. Only a phone has the provider read, the SQLCipher write and the scheduler together **The device report script will not answer this row, on purpose:** it seeds 10,000 synthetic SMS into `content://sms`, which on the owner's daily-driver phone pollutes a real inbox and needs a delete-all to undo; the script only reads the provider apart from its one opt-in switch (§5.3). **Not answered, and recorded as unverifiable with the hardware available (2026-12-31).** The 2026-12-30 emulator sitting measured **41.3 s for 10,046 SMS** (`main` df635a38, Pixel_3a API 34 google_apis x86_64) -- **that figure is not evidence for this row and is not claimed as one**: this row's own first clause rules out an unaccelerated emulator, and FR-S6 names a *mid-range phone*. What is missing is a Pixel 6a-class handset that may be seeded with 10,000 synthetic SMS. The owner's phone is a daily driver whose real inbox a seed would pollute and only a delete-all would undo, and no other handset is available to this project. **FR-S6's 60 s budget therefore stands unmeasured**, which is recorded here rather than left as a row nobody runs. |
| 2.2-d | **A move survives the app being killed, under SQLCipher** (TC-MOVE-01, device half; and its undo) | With scanned mail in two senders: Move one sender's conversation to Promotional from the selection bar, then `adb shell am force-stop app.smsorganizer.debug`, reopen: the conversation is in Promotional and not in its old tab. Move it again to Transactions, tap **Undo** before the bar goes: it is back in Promotional. Then open it and choose **Why this category?** in the overflow: it says "You moved this sender here". Check `adb logcat -s SmsOrg/Db` has no `failed` line | `SenderMovesUnencryptedTest` proves the three writes and their undo under Android's own SQLite and that a move is one transaction. That the same writes persist through an **encrypted** file across a process death is what only a phone shows |
| 2.2-e | **Reconcile on a phone** (TC-DB-03, device half; ADR-0019) | With the scan complete and mail in two conversations: in another SMS app, or `adb shell content delete --uri content://sms --where "_id=<newest id of one conversation>"`, delete that conversation's newest message. Force-stop and reopen the app (reconcile is queued at process start). `adb logcat -s SmsOrg/Db` shows `reconcile DONE ... orphans=1 deleted=1`, and the conversation is in the tab its previous message was; open it and **Why this category?** names that message's reason. Then `adb shell appops set app.smsorganizer.debug READ_SMS ignore`, force-stop and reopen: the log says `reconcileDenied`, not a deletion, and no tab changes; restore with `appops set ... READ_SMS allow` | The JVM tests prove the logic and the refusals on Android's SQLite against a fake provider. That the real `ContentResolver` answers `existingIds` and `latestOf` as assumed (a null cursor, a `SecurityException` with the permission revoked), and that SQLCipher deletes and updates as unencrypted Room does, only a phone shows. The second half is the lying provider, which no JVM test can produce honestly |
| 2.3-a | **Copy OTP and the OTP chip on a phone** (TC-RX-07, TC-OTPUI-01, device half) | Receive an SMS whose body holds a code from a DLT sender (or `adb emu sms send VM-HDFCBK-T "482913 is your OTP"` on an emulator). The notification shows **Copy OTP**; tap it, then paste into any text field: exactly `482913`. On Android 13+ the system's clipboard preview shows the code hidden (sensitive); below 13 a "Code copied" toast appears. Open the conversation: the message has a **Copy 482913** chip; tap it and paste: the same | The JVM tests prove the action carries the code and aims at its conversation, that the receiver hands exactly the code to the host, that the chip copies exactly the code with the sensitive extra on API 33, and the wiring in between. Whether a real notification shade delivers the `PendingIntent`, what a real clipboard UI hides, and the toast below 13 only a phone shows |
| 2.3-b | **The call warning on a phone** (TC-CALL-01..05, device half; FR-S10, FR-S11) | Make a **cellular** call (or have someone ring you) and open the app mid-call: the banner is above the inbox, a conversation, search, the Blocked folder and a new message. Hang up and touch the screen: gone (Android 12+: gone without touching). Repeat with a **WhatsApp or Meet voice call** (app-based): same. In Settings turn on **Hide one-time codes during a call**, then receive a code SMS during a call: the notification has **no Copy OTP**, the conversation shows "Show code" and no digits (bubble, inbox row, search), one tap shows the code, a second copies it. Hang up: everything plain | Robolectric sets the audio mode itself. What a real call does to `AudioManager.getMode()` on this OEM (including a VoIP call that never sets `MODE_IN_COMMUNICATION`), when a real push arrives on API 31+, and that a heads-up notification's own text cannot be hidden, only a phone shows. **A VoIP app that does not set the mode is a call this app cannot see**: that is the known limit of the permission-free choice |
| 2.3-c | **Auto-clean on a phone** (TC-CLEAN-01..04, device half; ADR-0021) | With a few old, **read** one-time-code messages, a bank debit alert and a promotion in the inbox (move their dates back with `adb shell content update --uri content://sms --bind date:l:<ms> --where "_id=<id>"`, or use an inbox that has them): in Settings turn on **Delete old one-time codes**: the dialog says a count and **Delete**; Cancel leaves it off. Confirm, then `adb shell cmd jobscheduler run -f app.smsorganizer.debug <the auto-clean job id>` (or wait a day): `adb logcat -s SmsOrg/Db` shows `auto-clean deleted otps=N promotions=0`; the code messages are gone from the inbox and the provider (`adb shell content query --uri content://sms`), **the debit alert, the unread and the sent messages are still there**. Lower N: the dialog appears again. Turn both off: `adb shell dumpsys jobscheduler \| grep auto-clean` shows none queued | The JVM tests prove the predicates, the count, the cap and the settings against a fake provider. That a real provider's rows have the dates and `read` flags the predicates read, that a real delete reaches them, that WorkManager queues and cancels the daily work, and what the dialog looks like on a phone only a phone shows **The preview half passed 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43; the deletion half was deliberately not run.** Turning on **Delete old one-time codes** showed a confirmation *first*: "Delete 154 messages now?", that they "cannot be brought back", and FR-S8's bound stated to the user as "up to 1,000 of each kind go each day until none are left". **Cancel** left the switch off **and the `sms` row count at 14489, identical to the count taken before the sitting began** -- the count is the proof; the switch state alone would not have been. Confirming, and the `jobscheduler run` step, were **not run**: this is the owner's real inbox. **Separately observed:** over 14,489 messages the dialog takes **seconds** to appear -- it had not appeared ~8 s after the first tap -- and **no progress indicator appeared in any sampled frame**, so the screen looks inert while it counts. **DELETION HALF RUN 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), **on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data) -- on synthetic data, which is the only place it may be run at all.** It deleted only what the rules allow, old unread messages in Blocked included, and the count matched the dialog. **A defect found in the running of it:** "Delete N message(s) now?" deletes **nothing** when the daily job is already queued -- `strings.xml`:56-57 promises *now*, while `AutoCleanWorker.kt`:51-53 enqueues the unique periodic work with `ExistingPeriodicWorkPolicy.KEEP`, which silently discards the new request, so the deletion waits up to 24 h. Controlled: with every switch off and then on, the run went at once and deleted exactly the counted rows, which places the fault in the scheduling and not in the deletion. The received-only rule is not shown anywhere in the UI. **Not moved:** FR-S8's behaviour over the owner's real inbox is not something a synthetic run establishes, and the phone sitting may only read the preview and cancel. **Ids allocated 2026-12-31: step 2.33, `TC-CLEAN-05`, `ADR-0059`; the shape is `docs/10` rule 16.** **The claim above is narrowed, and the narrowing is the point:** "deletes **nothing**" unqualified is wrong, because nothing going at the moment of confirming is partly deliberate -- ADR-0045 requires a confirmed count before anything is deleted at all. The defect is the word **"now"**: `strings.xml`:56-57 promises *now*, and `AutoCleanWorker.kt`:51-53 enqueues the unique periodic work with `ExistingPeriodicWorkPolicy.KEEP`, which discards the new request when the daily work already exists. The user is told one thing and the scheduler does another, for up to 24 h. |
| 2.5-a | **Pin and archive on a phone** (TC-ARCH-01..03, TC-PIN-01..02, device half; ADR-0022) | Pin two conversations in different tabs: each is first in its tab, newest first. Archive one from the inbox by swiping right and one from inside the thread: both leave; Undo on the swipe brings it back. Open **Archived** from the inbox overflow: both are there. From another phone, send a message into an archived thread: **it notifies, and the thread is back in the inbox** (and still pinned if it was). Kill the app and reopen: pins and the archive are as left. Let auto-clean run (row 2.3-c) with a pinned conversation holding an old read code: it stays. Drag a row slowly half way and look at it: the background should be the archive colour only while dragging | The JVM tests prove the ordering, the writes, the arrival rule and its failure direction against fake stores and unencrypted Room. What SQLCipher does with the `UPDATE ... WHERE archived = 1`, that a real SMS arrival reaches `ClassifyAndNotify` for the right `thread_id`, what a half-dragged row looks like, and the navigation to the folder only a phone shows |
| 2.7-a | **The plain export on a phone** (TC-BAK-01's export half, TC-BAK-04's warning; ADR-0005) | Settings, Backup, Export. The warning appears **before** any file picker. Choose Downloads and look at the file with a text viewer: messages, in order, and a count at the top. Open it in **SMS Backup & Restore** (Restore) if you have it, and see that it reads it. Export once to a Drive folder and confirm the warning's words match what happened (the file is in your account). Start an export of a large inbox and press Back: **no file is left behind**. Revoke the SMS permission and export: it fails, and no file is left | The JVM tests prove the writer against a real XML parser, the streaming, the all-or-nothing file and the warning's order. Only a phone shows that SMS Backup & Restore reads the file this writes, what the real picker offers, that Back deletes the document the real picker created, and how long a real inbox takes |
| 2.7-b | **Import on a phone** (TC-BAK-01's round trip, 02, 03, 05; FR-B2, ADR-0025) | Take a backup file **SMS Backup & Restore** wrote (not a file this app wrote), on a phone where this app is **not** the default: Settings, Backup, Import messages explains that the app must be the default and opens no picker. Make it the default and import the file: the count it reports matches the file's, messages are in the right conversations, in the right boxes, with the right dates, and received ones are in the right category. **Import the same file again: nothing is added.** Import a file this app exported on the same phone: all duplicates. Choose a file that is not a backup, and a copy cut short: both fail with a message and nothing is added. Start a large import and leave the screen: what was written stays, and importing the same file finishes it. Confirm no notification is raised for any imported message | The JVM tests prove the reader, the key, the passes and the labelling against fakes. Only a phone shows that the provider accepts `applyBatch` from the default app and keeps every date, that another app's real file parses, and how long a real inbox takes |
| 2.7-c | **Passphrase export and import on a phone** (TC-BAK-04's second half; FR-B4, ADR-0026) | Backup, Export: choose **Use a passphrase**, enter a short one (refused), two that differ (refused), then a 12-character one twice, and save. Open the file in a text viewer: **no readable text**. Import it on the same phone with the passphrase: the messages are already there (all duplicates). Import with a wrong passphrase: it fails with "wrong or damaged" and adds nothing. Try to open the file in **SMS Backup & Restore**: it cannot. Time the passphrase step on the slowest phone you have: the screen should show progress and stay responsive. Rotate the screen with the passphrase dialog up: it asks again (nothing was saved). **Do it on a minified build (`benchmark` or `release`), not only on a debug one**: R8 shrinks Tink there, and no JVM test runs the shrunk code | The JVM tests prove the construction, the header, the truncation and the clearing. Only a phone shows the real key-derivation time, that `PBKDF2WithHmacSHA256` is there at API 26, that the keyboard does not offer the passphrase back as a suggestion, and that another app really cannot read the file |
| 2.7-d | **Pictures in the export, on a phone** (TC-BAK-01's export half for MMS; FR-B1, ADR-0028) | Export from a phone that has real picture and group messages. Open the file in a text viewer: `<mms>` elements, with `<part ... data="...">` for photos. **Open it in SMS Backup & Restore (Restore)** and see that it reads the pictures. Decode one `data` value (any base64 tool) and open the image: it is the photo. Export once with a video of 15 to 20 MB in a thread and watch memory and time; then one over 6 MB and read the result: it says the attachment was left out, and the message is in the file. Check a group message lists every participant. **Open the file in SMS Backup & Restore with an attachment that was left out (a part with no `data`)**: does it read the message, skip it, or refuse the file? ADR-0028 §4 says what the app does in each case. Leave a picture message undownloaded and read the result's waiting count | The JVM tests prove the shape, the bound, the counts and the bytes through a fake provider. **Then import that file on a second phone (or after clearing the pictures on the first, with the app as the default SMS app): the pictures come back, in the right conversations, group messages with every participant; import it again and nothing is added; an attachment that was left out shows the line saying so.** **Ten things one real `<mms>` from SMS Backup & Restore answers, each by looking at the file, and each a place the format mapping was written from its documented shape and not from a file:** (1) is `date` on an `<mms>` milliseconds or seconds (we write and read milliseconds)? (2) is `date_sent` milliseconds, seconds, or 0? (3) is the `address` attribute every participant joined with `~` (we write that, and read it only when there is no `<addrs>`)? (4) is there an `<addrs>` with `<addr address type charset>`, and does it include this phone's own number? (5) is a text part's words in a `text` attribute and a photo's bytes in a `data` attribute, and is the base64 one line or wrapped? (6) is an absent value written as the text `null`? (7) which of `m_id`, `ct_t`, `m_type`, `msg_box`, `read`, `seen`, `sub`, `sub_id` are there under those names, and what attributes does the real file have that we do not write (we write `text_only`, `readable_date`, `contact_name`)? (8) is the SMIL part there, with `seq="-1"`? (9) what does a part with **no `data` and `x_omitted="1"`** do when that app restores the file (edit one in a copy): read, skip the message, or refuse the file (ADR-0028 §4)? (10) does a received message always carry an `m_id` (the assumption ADR-0028 §6 rests on)? Only a phone shows that real part files are readable this way, that SMS Backup & Restore accepts the `<mms>` attributes, and what a 20 MB attachment costs in memory and time |
| 2.8-d | **A fresh install launches** (the contacts-observer start-up crash; docs/08 §7) | Uninstall the app. Install a debug build. **Do not grant anything.** `adb shell pm revoke app.smsorganizer.debug android.permission.READ_CONTACTS` (and `READ_PHONE_STATE`, `POST_NOTIFICATIONS`) if the image grants any, then `adb shell am start -n app.smsorganizer.debug/app.smsorganizer.MainActivity` and `adb logcat -b crash`: the app must reach the onboarding screen and the crash buffer must be empty. Then make it the default SMS app and grant contacts when asked: a saved contact's name must appear in the inbox **without restarting the app**, and saving a new contact must update a name already shown | A refusal to open a provider is the platform's, and a JVM test cannot cause one (Robolectric does not enforce it); the lazy registration after a grant is the part that needs a real permission dialog **The device report script will not answer this row, on purpose:** it needs a fresh install with nothing granted, and while that is true the app does not receive the owner's messages (§5.3). **Half observed 2026-12-27**, same phone and build as row 2.2-b in §7.3: a fresh install with nothing granted (all five sensitive permissions `granted=false`, the role on another app) **launched with an empty crash buffer** and `MainActivity` resumed. **Still open:** that it reaches the *onboarding screen* is **not** established -- the only screen read was taken after the role had been granted, so it shows the inbox and says nothing about the withheld state -- and the contacts half (a saved name appearing without a restart, a new contact updating a name already shown) was not exercised at all. |
| 2.8-e | **The inbox preview on the owner's phone** (TC-READ-07) | With Google Messages as the default app, open this app: a thread the list currently shows as "Attachment" whose messages open with readable text, and another such thread, must show the text of their newest message in the list, not "Attachment"; open one and compare with the preview. A picture-only thread must still say "Attachment". Receive a new message in one of them: the preview must change without restarting the app | A fake provider cannot say what Google Messages writes into the threads table or when it updates it |
| 2.8-g | **A picture card from a business has no "Attachment" word above its picture** (ADR-0031) | Open an RCS business thread whose messages are pictures. The picture shows with no word above it. Open a message with a real non-image attachment (a PDF, a video): it still says "Attachment". TalkBack on a picture bubble still announces a photo | A fake provider cannot say what Google Messages writes into the part table; the screen's rendering is not asserted by the data-layer tests |
| 2.8b-a | **(classification half PASSED 2026-12-15, see §7.3; the name half is step 2.8b-ii and is to be re-run)** An RBM agent's messages are labelled and named on the owner's phone, and whether new ones arrive** (ADR-0029) | After updating, let the re-scan finish (classifier version 2). Open the Transactional and Promotional tabs: the threads whose sender is a `..._agent@rbm.goog` address must be there, not in Personal, and the row title must read as a name (*Example Bank Ltd* style) rather than an address. Saving one as a contact must change the title to the contact's name. Then, **with this app as the default SMS app**, ask a business that uses RCS to message you (or trigger an alert) and record whether a new row appears in the provider (`adb shell content query` on `content://mms` and its `addr` table) from an `@rbm.goog` address, or arrives as an SMS with a DLT header | The test is on a synthetic address; that the real owner's threads move, and whether such messages keep arriving once Google Messages is not the default, are device facts |
| 2.8-f | **How long the app takes to open on the owner's phone, and whether it is every open** (TC-READ-07; reported as 5 to 10 seconds, unmeasured) | `adb shell am force-stop <package>` then `adb shell am start -W -n <package>/<activity>`: the output prints `TotalTime` and `WaitTime`. Repeat five times cold and note which are slow. Then the same with the app already in the background (a warm start). Record the numbers, not an impression. **Do not attribute the cause until the numbers exist**: the preview reads, the classifier re-scan and something unrelated are all candidates | A cold start's wall-clock time is a device fact; CI measures nothing that reads the provider (§5)  **Answered 2026-12-28**, five cold and three hot opens plus two warm (§3.23, step 2.8k): cold `TotalTime` 638-670 ms with the inbox not populated until 5.1-6.0 s, warm fully drawn +415 and +485 ms, hot 31-34 ms. The "5 to 10 seconds" and the sub-second figure were measuring opposite ends of the same cold open. |
| 2.8c-a | **Opening a thread clears its badge on a phone** (TC-READ-09, device half; FR-M10, ADR-0032) | With this app as the default SMS app and a thread showing an unread count, open it and go back: the row's count and its tab's count must both be gone, and the thread's notification must have left the shade. Kill the app and reopen: still read. Then make another app the default and repeat: the count must **stay**, and the read-only banner must be the explanation on screen -- the app must not pretend the write happened. Open a thread that was already fully read: nothing changes and nothing breaks | Robolectric does not enforce provider permissions (§5.1), so the read-only no-op cannot be reproduced in a JVM test at all and is asserted nowhere. That a real provider accepts the write from the default app, and that a real shade takes the notification down, are the platform's **Half of this row is scripted, behind an opt-in switch (§5.3), and a default run of the script now changes nothing on the phone:** the same switch also gates the three screenshots that open a thread (`badge-after` is the pair of `badge-before`, which every run takes). `tools/device/device-report.ps1 -IncludeReadMutation` (OFF by default) does the **badge-clear half**: it names one thread, tells the owner what will change (that thread is marked read and its notification comes down, and nothing in the script undoes it), requires them to type the thread id, and reports the provider's unread count for that thread id before, after opening it, and after a force-stop and relaunch ("kill the app and reopen: still read"), counts only. **The second half is NOT scripted and stays open:** "make another app the default and repeat: the count must stay and the read-only banner must be the explanation" is a role change, not a read mutation; while it holds this app stops receiving the owner's messages, and getting the role back is a system dialog. The banner itself is on screen, so it is the owner's word. |
| 2.8d-a | **What the platform does with message ids after a delete-all, and whether the scan now looks again** (ADR-0033; step 2.8f waits on the first half) | **(1) Ids.** In the default SMS app delete every message of a throwaway test thread, note the largest `_id` before (`adb shell content query --uri content://sms --projection _id --sort "_id DESC limit 1"`, and the same for `content://mms`), send or restore a message, read the largest `_id` again. Does it restart low or continue above? Report the two numbers per table, **no bodies**. **(2) Looking again.** With another app as the default, let it receive a message from a number never texted before, open this app, wait about a minute and a half, and look at the inbox: the new conversation should sit in its category tab and not in Personal | The first half is a platform fact JVM tests cannot establish and step 2.8f rests on it; the second is the background pass on a real provider, which nothing in CI reads **The device report script will not answer part (1), on purpose:** it needs a delete-all of a real thread, which destroys part of the owner's inbox; the script only reads the provider apart from its one opt-in switch (§5.3). **ANSWERED 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), **on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data), and the answer is a defect.** **(1) Ids.** `content://sms` **reuses** ids after a delete; `content://mms` does not. **(2) Looking again.** With another app holding the role, a message arriving on a **fresh** id was picked up by the catch-up and moved to its tab; the same message arriving on a **reused** id was never looked at and stayed in Personal. Two-way comparison, so this is not a one-sided reading. The cause is in the design, not a slip: `ScanInbox` states "when it runs is decided by the checkpoint and nothing else" (:34) and `catchUp` looks forward only (:110), which is sound only if ids never go backwards -- an assumption ADR-0016 rests on and `content://sms` does not honour. **How narrow the precondition is, corrected:** only ids at the TOP are reused (the next is max+1), so it needs the NEWEST message deleted and then a message arriving while another app is default. Deleting older messages frees nothing. An earlier note on this row's finding called it reachable in ordinary use because the owner deletes promotional messages; that was wrong and is withdrawn. **Not moved to §7.3:** whether a Pixel's provider recycles ids the same way is a platform fact this emulator cannot settle for that hardware. **Ids allocated 2026-12-31: step 2.31, `TC-SCAN-17`, `ADR-0058`.** **Not an amendment to ADR-0016, corrected:** ADR-0016 and the comment at `ScanInbox.kt`:34 govern *when* a scan runs. `catchUp`'s forward-only read is a separate claim, and the code already names it open at :107, including that what the platform does with ids is not established -- so ADR-0058 answers a question the code itself leaves open rather than overturning a decision. An earlier note here proposed amending ADR-0016; that was the wrong target and is withdrawn. **And step 2.8f cannot cover this, although the code hands it the case:** `RebuildAfterRestore` samples the **lowest** 200 labels per table and triggers on a **simple majority** being wrong, while this defect puts exactly one wrong label at the **top** of the table -- the wrong end of it, and three orders of magnitude below the trigger. It is documented as covered and is not; step 2.31 says so. |
| 2.8e-a | **How long the inbox takes to appear, on the owner's phone, in a number** (TC-PERF-03/04's missing half; docs/06 2.8e) | Install a debug build that has `reportFullyDrawn`. `adb logcat -c`, `adb shell am force-stop app.smsorganizer.debug`, `adb shell am start -W -n app.smsorganizer.debug/app.smsorganizer.MainActivity`, then `adb logcat -d \| grep "Fully drawn"`: the line names the time until the inbox stopped loading. Do it three times and keep all three. Record the date, the phone, and whether a first scan was still running (`adb shell dumpsys jobscheduler \| grep -i scan`). **Write the property of the inbox in the row (about how many threads, whether some have blank snippets), not what is in it** | `am start -W` stops at the first frame, which is the spinner. Only a phone with a real inbox can say what the wait is, and nothing in CI can **ANSWERED 2026-12-17 (§5.3).** On an inbox of 2,521 threads and 14,337 SMS rows, a cold open was displayed at +663 ms and +618 ms and fully drawn at +6 s 736 ms and +5 s 928 ms; warm, +108/+115 ms and +407/+407 ms. Two runs, not three, and a pre-2.8j build. A warm figure does not locate the cost (§5.3). |
| 2.8h-a | **How long the encrypted database takes to open on the owner's phone, and whether it is still running when the inbox first collects** (ADR-0036) | With #102's harness or a debug build that logs elapsed time (counts and durations only, never bodies or numbers): time `openEncryptedDatabase` alone from process start, and note whether it has completed before `InboxViewModel`'s first collection. Cold-start the app on the real inbox several times | A fake has no SQLCipher and no key derivation; the emulator's CPU is the host's. The ADR's recommendation (keep the wait, measure) stands or falls on this number **Blocked on the build, not on the script:** the script cannot time the database open itself. The number comes from the stage lines of a build that has step 2.8k's trace (`db.open`), so this row waits for the same build as 2.8k-a; the identity section will show whether that build is installed.  **Answered 2026-12-28**, same runs (§3.23, step 2.8k): `db.open` 77-130 ms, the first Room query including key derivation done by t=1849-2328 ms, and `first.inbox` at t=5141-6008 ms -- so the database is **not** still opening when the inbox first collects. |
| 2.8k-a | **Which stage of a cold open is the slow one, on the owner's phone** (TC-PERF-06; docs/06 2.8k) | Install the debug build. `adb logcat -c`; `adb shell am force-stop app.smsorganizer.debug`; `adb shell am start -W -n app.smsorganizer.debug/app.smsorganizer.MainActivity`; wait for the inbox to be drawn; `adb logcat -d -s SmsOrg/Perf`. Do it three times cold. Send the lines (they hold only stage names and numbers, nothing to redact) | Whether `db.open` or the first Room `first.*` line or `derive.previews` or `first.provider` carries most of the 6-9 s, and whether the Room sources answer before or after the provider. The JVM tests use a fake clock and cannot say **STILL OPEN after the 2026-12-17 run:** the build on the phone predates step 2.8k, so no `SmsOrg/Perf` line was emitted. It needs a build from `main`, which that phone cannot take in place (its installed build is signed by a third keystore). **Blocked on the build, not on the script** (updated with the identity section): the phone's installed build predates step 2.8k and is signed by a third keystore, so it cannot take a build from `main` in place. The script's `== build and script identity ==` now says which build is installed and when, and its `== launch ==` prints `no SmsOrg/Perf lines - installed build predates step 2.8k` rather than an empty list, so the next run says why it did not answer.  **Answered 2026-12-28** on the owner's phone, five cold opens; the figures and the reading are in §3.23, step 2.8k. The slow stage is **none of the candidates**: it is the interval after every source has answered and before `first.inbox`, 2.8-4.0 s of a 4.5-5.4 s emission. |
| 2.8l-a | **The `'UNKNOWN_SENDER!'` row reads "Unknown sender", and how many threads list with no readable message** (TC-READ-14, ADR-0038) | After updating, open the inbox: the row that was headed `'UNKNOWN_SENDER!'` must be headed "Unknown sender" and open to the same words. Run `tools/device/device-report.ps1` and record `threads_zero_messages` **together with the two lines under it** (`of them, draft-only` and `with no draft seen`; step 2.40: a thread holding only a draft has `message_count` 0 and is in that number, so the bare count is not "threads with no message") and the `== zero-message thread, rows by thread id (row 2.8l-a) ==` section, which now picks a thread with no draft and reports drafts beside rows: **the second half is now scripted** and reports, for one such thread, the row counts of `sms` and of `pdu` by thread id, counts only. Both 0: the thread really holds no message. Either non-zero: the app's reader is missing messages | A fake provider cannot say what this phone writes into `canonical-addresses`, and only a device can say whether those threads are empty or our reader is missing messages **Answered 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43 -- and the row SPLITS: the inbox half FAILS, the conversation half PASSES.** The thread exists: **exactly 1** of 2549 canonical addresses. **The inbox row is still headed with the raw sentinel**, which is this row's own requirement and is not met. **Opening it shows the title "Unknown sender"**, so "open to the same words" is satisfied. One screen names it and the other does not. **A correction, recorded because it nearly went in as a result:** this row was first written up the same day as "the sentinel does not occur on this phone, 0 of 2549". That was wrong. The query behind it, `address='UNKNOWN_SENDER!'`, cannot match: the stored value is **17 characters** -- one character, then `UNKNOWN_SENDER!`, then one character (`length(address)=17` returned 1, and `address LIKE '_UNKNOWN\_SENDER!_' ESCAPE '\'` returned 1). Those two characters are **not ASCII apostrophes** (`address LIKE '''%'` returned 0); the UI reports them as U+02BC. The filter-control that caught the `snippet` trap did **not** catch this one, because the predicate was honoured perfectly -- the *value* was wrong. See §7.4. **Not established:** why the two screens disagree. `ConversationQueries.kt` drops the placeholder with `it != UNKNOWN_SENDER_PLACEHOLDER`, and that constant is ASCII `'UNKNOWN_SENDER!'`, which cannot equal the stored value -- yet the conversation screen resolves the name correctly anyway, so a **second path must feed the inbox row**, and this sitting did not find it. A re-scan ran when the role was re-granted and the inbox heading did not change. **The count this row asks for -- threads listing with no readable sender -- is 1, not 0.** The zero-message-thread half was **not run**. **SECOND HALF ANSWERED 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), **on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data).** "How many threads list with no readable message": **2 of 267**. One was made by this sitting's own download test. The other is a `WAP_PUSH_SI!` placeholder wrapped in U+02BC, and it is **made by the platform for Google Messages at boot, not by this app** -- established by A/B, not inferred: with that thread deleted and Google Messages disabled, 0 such rows 90 s after boot; enabled, logcat shows `insertThread: created new thread_id` 78 ms before Google Messages' own `ExpireWapPushSiMessageAction`. **What is this app's:** the inbox LISTS such a thread, headed with the raw placeholder and previewed "Attachment", and it survives a restart and a catch-up. **Inference only, NOT observed:** the owner's `UNKNOWN_SENDER!` thread may be Google Messages' sentinel by the same route, which would explain why the first half keeps failing -- `ConversationQueries.kt`:72,84 filters an ASCII-apostrophe `'UNKNOWN_SENDER!'`, which cannot match a U+02BC-wrapped value. **The first half still FAILS** and is unchanged. **The inbox half FAILED AGAIN 2026-12-31**, the owner's Pixel 9 Pro, debug build `0.1.0` (1) from `main` at `f5176c48` installed over `e590ca3` with data kept: the row was still headed with the raw sentinel. **And the thread was gone later the same day**, by nothing this sitting did -- so the next run may find nothing to look at, and an absence then is not a fix. **Also seen in that thread:** the overflow menu carries the header "All messages from this sender" with no item under it. **The method of the second half is now in doubt, which matters more than either half:** `device-report.ps1` reports a **draft-only** thread as empty, because the shell cannot see drafts, so `threads_zero_messages` -- the number this row tells future runs to read -- can manufacture the finding it is looking for (§7.4). The emulator sitting's "2 of 267" is unaffected: it was taken from `sms` and `pdu` row counts per thread id, not from that field. **Not reproduced and not refuted on a phone:** no thread on this phone is truly empty, and the group-MMS download that would have tested it was cancelled by the owner, so the second half still rests on the emulator alone. |
| 2.35-a | **Mark unread on a phone** (TC-READ-16) | In the inbox, select a read conversation, open the menu, Mark unread: the row must be bold and its count must read 1; the count of the tab must rise by one. Open it and go back: read again. Inside a thread select one received message, Mark unread: leave the thread and the conversation must show unread. Check that no notification reappears for the message | A fake provider cannot say whether the real one recomputes the thread's own unread flag when one message's `read` goes back to 0, or whether another default SMS app's sync undoes it |

### 7.3 Already cleared, for the record

| Test | Step | Result |
|---|---|---|
| TC-ROLE-02/03 | 1.1 | **passed 2026-12-04, API 30 and API 36 `aosp_atd` emulators; stale since** (a routing change made them unable to pass, §3.5). Retargeted. **Passing again in the `instrumented` job**: `main` at `5f75769d`, run 51608016739, 2026-12-24 |
| Role offered in Settings on API 26 | 1.1 | **pass**, manual, API 26 emulator (docs/06 §1.1) |
| SMS permissions granted with the role and revoked without it | 1.1 | **pass**, manual; not assertable from an instrumented test, for the reason in §3.5 |
| TC-PERF-01 | 1.2d | **pass**, 2026-12-04, Pixel 9 Pro (§3.23); unaffected by the fixture change |
| 2.8b-a, classification half | 2.8b | **pass**, 2026-12-15, the owner's phone: after the re-scan the RBM agent threads are in Transactions, not Personal. The inbox row's **name** was the encoded string (the failure that became ADR-0030); re-run the name after 2.8b-ii. **The name rule's output was confirmed on a real agent:** the conversation screen's title for a promotional agent thread read as the title-cased words of its local part, with the id suffix and the word agent dropped, which is what the rule produces; **it is the output on one more real id and not a claim of generality: the suffix rule still rests on the ids observed** |
| 2.8-e | 2.8 (inbox preview) | **pass in both directions**, 2026-12-15, the owner's phone: a thread that said "Attachment" over readable messages now shows its newest message's text; **a thread whose every message is a picture with no text still says "Attachment"** (the owner opened it: four advertising pictures, no text), which is the row's own negative case confirmed on a real phone and not only argued. **Cold-start time is not part of this row**: it is unknown and disputed (TC-READ-07, row 2.8-f) |
| 2.8j-a | 2.8j (one row per thread) | **answered 2026-12-28, the owner's Pixel 9 Pro, Android 17 / API 37, security patch 2026-10-05; debug build `0.1.0` (versionCode 1) from `main` at `e590ca3`, signing `d01cf40c`, installed 21:43:43: the bounded sub-select is accepted by neither provider, and for two different reasons.** On `content://sms` it is **accepted** -- no exception, stderr empty -- but returns `No result found.`, i.e. **zero rows**, so it is useless as a one-row-per-thread selection. On `content://mms` it is **refused outright**: stderr carried `java.lang.IllegalArgumentException: SELECT token not allowed in query`. Asked about the three busiest thread ids, with stdout and stderr captured separately -- which is the whole point, because `tools/device/device-report.ps1` does not separate them and therefore mis-reports both forms (see §7.4). ADR-0037's premise does not hold on this provider. **Read again on 2026-12-30: these are a shell's answers, not the app's.** AOSP's provider refuses sub-queries to a caller that is neither system, phone nor the default SMS app, which a shell is and this app holding the role is not (ADR-0037, amended); an API 34 emulator gives a shell the same two answers while answering the app. **Still open: what this phone answers the app.** Open the app holding the role, then `adb logcat -d -s SmsOrg/Db`; a `sub-select refused` line is the answer, and none means no exception and no missing cursor. |

| 2.2-b | 2.2 | **pass, both halves**, 2026-12-27, the owner's phone (Pixel 9 Pro, Android 17 / API 37), debug build `0.1.0`/`1` signing `d01cf40c`, installed 2026-12-27 23:34:17, from `main` at `7dd3572`. **Role withheld:** on a fresh install with `READ_SMS`, `RECEIVE_SMS`, `READ_CONTACTS`, `READ_PHONE_STATE` and `POST_NOTIFICATIONS` all `granted=false` and the role held by another app, opening the app logged `SmsOrg/Rx: scanDenied failed` **and** `scanTotal failed`, each carrying a `SecurityException` that names `content://sms` and `android.permission.READ_SMS`, raised from `TelephonySmsDataSource.unreadByThread` through `observeConversations`; the refusal was not retried. **Role granted:** once the app was made the default, `WM-WorkerWrapper` logged `Worker result SUCCESS for ... app.smsorganizer.scan.InboxScanWorker` at 23:35:02.011. **The finish was observed and the start was not** -- the matching `Starting work for ...` line had already left the ring buffer when the log was read, so "starts" rests on a success that cannot occur without one (§7.4) |
| 2.2-c | 2.2 | **passed 2026-12-30, `main` df635a38, stock debug 0.1.0 (1), on an EMULATOR** (Pixel_3a API 34 google_apis x86_64, one SIM, synthetic data): the build from step 2.1 upgraded in place, no crash, no `failed` line in `adb logcat -s SmsOrg/Rx SmsOrg/Db`, and the sender blocked before the upgrade still listed in the Blocked folder after it. **This row was first deferred on its own wording, and the wording was wrong:** it said "only a phone shows", but the contrast it draws is with `MigrationUnencryptedTest` on Robolectric's SQLite -- so what it actually needs is **a real SQLCipher file, which an emulator or a phone both have and Robolectric does not**. Amended to say that, and cleared on this run (coordinator's ruling, 2026-12-31). **One limitation, named and not chased:** SQLCipher ships per ABI (`arm64-v8a`, `armeabi-v7a`, `x86`, `x86_64`); this run exercised `x86_64` and the owner's phone is `arm64-v8a`, so the migration is unobserved on that ABI. |

### 7.4 Reading a run, not trusting it

**A family's id ceiling is the highest id in the test code *and* in this document, never in this document alone.** `docs/07` stops at `TC-OTP-10`, so `TC-OTP-11` reads as free; it is a live test in `OtpExtractorTest.kt`, and so is `TC-OTP-12`. An id issued from the document alone can collide with a test that already answers to it, and two tests sharing one id is a worse record than no id at all. **Step 2.38 puts a check behind this: `tools/check-test-ids.py`, run by the gate (`tools` group), fails when a `TC-` id named in Kotlin test code (`src/test`, `src/androidTest`) has no table row in this document.** A mention in prose is not a row. **One direction only**: ids that live here alone (device rows, later-release tests) are legitimate. It does **not** check that a row's test still exists, or that the row says what the test does. Seen failing on `main` as it stood (204 ids in test code, 3 without a row: `TC-OTP-11`, `TC-OTP-12`, and `TC-READ-12`, which a test comment names and this document only reserved in prose), and passing once those rows were added. `tools/test_check_test_ids.py` pins its behaviour with 9 tests and 8 mutants, all killed. **Step 2.45 adds the second direction inside this document: two catalogue rows must not carry one id** (it happened twice in one afternoon, and the check above passed both). A catalogue row is a row of a table that declares tests (`| ID | Case | ... |` and the other catalogue shapes); 13 ids legitimately have a second row in a table that only refers to a test (`| ID | Where it runs now | Test |`, `| ID | Test | Module |`, `| ID | What it asserts | ... |`, and the `| Test | Step | Result |` status table), named in `REFERENCE_TABLES`; an unnamed table shape counts as a catalogue, so a new shape fails loudly instead of being skipped. **Two Kotlin tests sharing an id is deliberately not checked** (rule 11: not observed here); a test pins that as a decision. **A combined first cell (`TC-ROLE-02/03`, one on `main`, in the status table) names every id in it**, so a row is never lost by reading only the first; a combined cell in a catalogue table is read faithfully and not forbidden (a different fault, not observed). A first cell wrapped in bold (`| **TC-UC-08** ...`, five on `main`) is not read as a row; that is safe only because no id is declared only in a bold cell today (`TC-UC-08`, `TC-UC-09` and `TC-DB-02` also have a plain catalogue row). Seen failing against the real document with a second `TC-OTP-12` row added (`TC-OTP-12 has 2 catalogue rows in docs/07 (lines 102, 103)`), and passing once removed; 16 tests and 9 more mutants, all killed.

Every trap below has been observed in this repository, and the list is not
numbered on purpose: it was labelled "two" while it held three and "three"
while it held four, which is the same defect as a cross-reference to a numbered
row (§7.2).

- **`BUILD SUCCESSFUL` can hide a crashed instrumentation run.** Read
  `app/build/outputs/androidTest-results/connected/debug/*.xml`: the expected
  tests present, `failures` and `errors` zero, and the file's mtime from this
  run.
- **A benchmark that prints nothing may have measured nothing.** Read
  `benchmark/build/outputs/connected_android_test_additional_output/.../*-benchmarkData.json`.
- **A provider can answer a `WHERE` by ignoring it, and the answer looks like
  zero.** On Android 17 every predicate naming `snippet` on
  `content://mms-sms/conversations` returns **no rows at all**: on 2026-12-28
  `snippet IS NULL` returned 0 **and** `snippet IS NOT NULL` returned 0, which no
  column can both be, while `1=1` returned all 2541 and `1=0` returned 0. A count
  of blank-snippet threads taken that way is not a small number, it is **no
  measurement**. The app's own `derive.previews` stage is the source that can be
  trusted -- it reported `blank=175` on the same inbox the same day. **Control
  every filter before believing a count it produced**: ask for `1=1` and `1=0`, and
  ask for both halves of the partition. The same control **passed** on
  `canonical-addresses` (`address IS NULL` 0 + `IS NOT NULL` 2549 = 2549), so this
  is per-URI and not a blanket rule.
  **It is per-expression too, not only per-column.** On the same URI the same day,
  `length(address)` evaluated correctly -- `length(address)>0` returned all 2549 --
  while **`hex(address)` returned nothing at all**: `hex(address) IS NOT NULL`
  returned 0, impossible for a column that is never NULL. Every hex comparison built
  on it was a silent zero. Control the **expression** you are about to rely on, not
  merely the column.
- **A controlled filter can still give a wrong answer: the control proves the
  predicate ran, not that the value you compared against is the value on the phone.**
  Row 2.8l-a was first recorded on 2026-12-28 as "the sentinel does not occur, 0 of
  2549", on the strength of `address='UNKNOWN_SENDER!'` with `1=1` and both halves of
  an `IS NULL` partition checked and passing. The thread was on the phone the whole
  time: the stored value wraps the sentinel in a **non-ASCII** apostrophe-like
  character, so that equality could never match. It was caught only by looking at the
  screen, where the thread was plainly visible. **Add a positive control**: before
  believing "none exist", ask a widened question that must find it if it is there --
  `LIKE '%UNKNOWN_SENDER%'` returned 1 at once -- and prefer `LIKE` to equality for
  any value whose exact bytes you have not seen.
- **`tools/device/device-report.ps1` reports a refused sub-select as honoured
  (row 2.8j-a, observed 2026-12-27 and again 2026-12-28; NOT yet fixed).** Two
  separate faults in the same probe. The provider's `No result found.` is a
  non-`Row:` line on **stdout**, so it lands in `$errs` and prints as
  `REFUSED -- No result found.` though the query was *accepted*. Worse, the MMS
  form's `IllegalArgumentException` goes to **stderr**, which `Invoke-DeviceScript`
  does not capture: `$errs` stays empty and `$rows` stays 0, so the script prints
  `0 rows (3 or fewer means the sub-select is honoured)`. **A refusal is reported as
  a pass**, and it is §6.2's shape exactly -- 0 satisfies "3 or fewer", so success
  and "nothing happened" are indistinguishable in the output.
- **A shell's answer from the Telephony provider is not the app's.** `adb shell content query` is a restricted caller: AOSP's provider serves it narrower
  views and refuses it sub-queries that the default SMS app is allowed (row 2.8j-a, read again 2026-12-30; ADR-0037). The sub-select probe above asks as the
  shell, so neither its pass nor its refusal says what the app gets.
- **A green row count is not a green answer.** `MAX(_id)` in place of `MAX(date)` returns exactly one row per thread, so the P1 check of TC-PERF-03 passes on it, and it shows the older message's text on any inbox whose ids and dates disagree (after an import or a restore). It was run: two text tests fail, the one-row test passes (§3.23, Step 2.8j). A check that counts what was read cannot say it read the right thing.
- **A whole green suite says nothing about the navigation graph.** Nothing in
  this repository launches `SmsOrganizerNavHost`, and no route composable has a
  test of its own, so for **every one of the seven destinations** both the
  route's dispatch of an event and the `navigate()` call behind it are
  unobserved: replacing either with `{}` leaves every test passing. This is not
  a gap in one step's work -- it was found from `onForward` in 1.7b (row 1.7b-a) and
  again from `onOpenSettings` in 1.7d (§3.22), and the identical mutant on
  `onOpenBlocked`, `onSearch` or `onComposeNew` would survive the same way.
  Rows 1.7b-a and 1.8-d are device rows **because** of it, which is the thing to
  remember before reading either as merely cautious. Closing it means a test
  that drives the real graph, which is its own piece of work and has not been
  done.
- **A merge brings in facts, not just code.** A clean `git merge` is not
  evidence that the tree builds -- 1.6d, 1.7b and 1.7c each paid for that one --
  and it is also not a reason to trust prose written before it. Step 1.8
  justified deferring a change with a claim that step 1.7c had already
  disproved in this file; 1.8 then merged 1.7c, re-ran the whole gate on the
  merged tree, edited that same section twice more, and never re-read its own
  justification against the fact that had just arrived in its working tree. A
  merge re-opens every claim the merged work touches, not only every file.
- **A mutation that does not compile looks exactly like one nothing catches.**
  The harness applies a change, runs the module's tests and reads the result
  XML. A mutation the Kotlin compiler rejects -- `if (false)` where a smart cast
  was carrying a non-null type, say -- leaves the *previous* run's XML on disk,
  which reads as zero failures, which reads as a survivor. So the harness must
  require every XML it counts to be newer than the run that produced it and
  report "rejected by the compiler" as its own answer (it does: the harness
  reads the build log for `e: file://` before it reads any XML, since 2.2a).
  Found in step 1.5c-iii,
  where it had turned two compiler-held invariants into two apparent holes in
  the test suite.
- **A search that returns zero is evidence about the search as much as about
  the file.** Every prose file in `docs/` wraps at about 78 columns, so a quoted
  sentence longer than roughly ten words spans two lines with a newline and two
  spaces of continuation indent in the middle, and a single-line `grep` for it
  returns a confident 0. **`grep -z` alone does not fix this**: it makes the file
  one record, but the pattern still holds a literal space where the file holds a
  newline and an indent, so it returns the same 0 while looking as though it was
  checked -- which is worse than the plain failure. What works is `-z` *and*
  `\s+` between the words (`grep -zoP 'the claim\s+as it wraps'`), or collapsing
  whitespace first (`tr '\n' ' ' | grep -o '...'`), or `rg -U`. This matters
  because auditing a step's documented claims against the tests behind them is a
  step-exit habit: searched the wrong way, a claim that is present reads as
  missing, and a sentence asserting something *about* a claim -- the kind that
  goes stale when the claim is corrected -- reads as absent when it is there.
  Step 1.8 told its coordinator that a cited precedent did not exist, on a bare
  `grep` of a phrase that was in the file and merely wrapped.
- **A test whose expected value is read from the code under test can never fail
  on that value.** Step 2.1's first `KeyManager` test asserted that a passphrase
  is `KeyManager.PASSPHRASE_BYTES` long; the mutant that changed the constant
  from 32 to 31 survived, because the code and the assertion moved together.
  That is not the usual hole -- a test that cannot tell the two answers apart --
  it is a test that *could* and has been wired not to. Coverage shows it as
  covered and reading it shows nothing wrong; only mutating the constant
  exposes it. **An assertion about a constant's value hard-codes the literal**
  (`hasLength(32)`); only an assertion about a *relationship* may name the
  constant (a buffer is exactly `PASSPHRASE_BYTES` long *because* that is what
  the code asked for, when the question is whether the two agree).
- **A finding from a build you patched to get it is not a finding about the
  app.** The emulator sitting could not download an MMS at all -- the image has
  no `android.hardware.telephony.messaging`, so `MmsDownload`'s guard refused,
  correctly -- and removed the guard to see what lay behind it. That was sound
  diagnosis: it isolated the platform as the cause. But the phantom thread it
  then saw was a fact about a build nobody will ever run. What rescued it was
  provenance: the patched build was installed for a recorded five minutes, the
  stock APK was restored and its sha256 verified, and the finding was re-sought
  on stock through a path that leaves the app's own code untouched (a test asks
  `SmsManager` with the app's own PDU uri and `PendingIntent`, so only the guard
  is bypassed). **State the window and the restore, or the result is unusable**
  -- and say which path you drove, because "the result-handling path creates a
  phantom thread" and "the Download button creates one" are different claims and
  only the first was shown.
- **A pattern is discredited by its weakest member, and the weakest member is
  often required behaviour.** The same sitting gathered four places where the
  app refuses silently and offered them as one shape. One was Copy OTP doing
  nothing during a call -- which FR-S11 requires, because ADR-0020 reasons that
  "a confirmation the caller can talk the user through protects less than an
  action that is not there". Silence there is the protection, and a reader who
  met it listed beside three genuine faults would have doubted all four. Three
  cases that share *the user cannot tell and cannot recover* are worth more than
  four that share only *nothing was shown*. **Before grouping findings, check
  each against the requirement that governs it**, not against the others.
- **"The platform cannot do it" and "the app got it wrong" look identical from
  the UI.** A Download button that does nothing looks the same whether the app
  dropped the request or the device has no MMS stack; an exact alarm that fires
  late looks the same whether the app forgot to re-arm it or the image revoked
  `SCHEDULE_EXACT_ALARM` on boot (this one did, and took Google Maps' with it).
  Both were settled the same way: ask the platform directly (`pm list features`,
  `cmd appops get`), and find a control outside the app -- the platform's own
  download worked on the same image, and another app lost the same permission.
  **A defect recorded without that check is a guess**, and on an emulator it is
  usually the wrong one.

- **A count is worthless if the tool taking it cannot see the thing being
  counted.** `tools/device/device-report.ps1` reports a thread holding only a
  draft as empty, because the shell it queries through cannot see drafts. Row
  2.8l-a tells future runs to read `threads_zero_messages` from that script, so
  the row's own method can manufacture the very finding it is looking for. The
  emulator sitting's "2 of 267" escaped it only because that figure was taken
  another way -- `sms` and `pdu` row counts per thread id -- and not from that
  field at all. **Before trusting a zero, ask what the instrument can see**, not
  only what it returned: this is the `snippet` trap above with the blindness
  moved from the provider to the shell. **Step 2.40 changed the instrument, not the claim:** the report now lists the threads that
  hold a draft (`type=3` in `sms`, `msg_box=3` in `pdu`), says how many zero-message threads are draft-only, and picks an
  empty-looking thread with no draft; a draft read the provider refuses is `UNANSWERABLE`, not zero. **Not established, on a phone
  or anywhere:** whether this shell can read drafts at all (if it cannot, "draft-only: 0" is as blind as before, which is why the
  report words every zero as "none this shell can see").
- **An outlier in a sample is not yet a defect: read what the code says it
  does.** Of 20 sampled conversations whose newest message looked like a
  one-time code, 19 offered a working Copy chip; the twentieth, an 8-character
  letters-and-digits code, did not. This sitting filed the twentieth as a
  defect, and **it is not one**: `OtpExtractor.kt:39` matches digit runs not
  glued to a letter, and the KDoc two lines above names "the digits inside an
  alphanumeric token" as a deliberate exclusion. `TC-OTP-10` already carries the
  case, already expects `A1B2C3`, and is already scheduled for v1.1 behind a
  `@Disabled` test that gives that reason. **A sample's disagreements do carry
  the information** -- the twentieth is what made the limitation visible on a
  real message rather than only in a catalog -- but the step between "the sample
  disagreed" and "the app is wrong" is reading the code, and it was skipped
  here. Two reviews caught it; neither was a test.
- **A state change during a run is not necessarily the run's.** On the owner's
  phone the default-SMS-app role was granted by a person tapping the prompt, and
  the button that restored working mode was tapped by a person too -- both
  during the sitting, neither by the session driving it. Written up as the
  session's own, each would have credited the app with behaviour nobody observed
  it perform. **Record who acted, not only what changed**, and on a phone the
  owner is holding, assume they may have.

### 7.5 The phone sitting of 29-31 December 2026

The owner's Pixel 9 Pro (Android 17 / API 37), debug build `0.1.0` (1) from
`main` at `f5176c48`, installed over `e590ca3` with data kept, on an inbox of
about 2,550 conversations, 14,500 SMS and 600 MMS. **No message was sent,
deleted or marked unread by any of it**, and the deletion budget closed at **0
of the 10 permitted**. Stated by property throughout: no content, no number, no
name.

**The ids below were allocated centrally after the sitting, not taken by it**
(§7.2 says what a locally-invented id cost before). The work lives in
`docs/06` as steps; this section is the record of what a phone showed.

| What was seen | Where it went, and why |
|---|---|
| A thread with only sent messages shows "not been sorted yet ... shown in Personal until it is" | **Step 2.34, `TC-SCAN-19`.** A promise the app cannot keep: sorting happens when a message is classified on arrival, and a thread the owner has only ever sent to has no arrival to classify, so "until it is" never comes. Not a wrong label but a wrong *explanation*, which is worse, because it tells the user to wait |
| No **Mark unread**, on a message or a conversation, anywhere | **Step 2.35, `TC-READ-16`.** FR-M10 says "Mark read/unread"; the read direction works and changed exactly one row when tested. **"Mark unread" occurred zero times in all of this document before this entry**, so nothing ever claimed to cover it: absent rather than broken, and no test would have caught it (`docs/10` rule 13) |
| A **sent** message's details label the recipient's number "From" | **Step 2.36, `TC-DET-02`, ADR-0060.** FR-M20 is silent on sent messages, so nothing is breached -- there is nothing there to breach. A decision before it is a fix: what "From" and "To" mean on a message the phone sent |
| The unknown-sender thread's overflow menu has the header "All messages from this sender" with no item under it; and with **two** conversations selected the menu heading still says "This conversation" | **Step 2.37, `TC-SEL-05` and `TC-UI-17`** -- **filed as two findings and they are one**: `conversation_scope_sender` / `conversation_scope_conversation` (`feature/conversation/.../strings.xml`:169-170) are duplicated verbatim as `inbox_scope_*` (`feature/inbox/.../strings.xml`:94-95). One scope-picker pair, misused in two places. Two tests, because one fix may kill both and the second must then fail for its own reason rather than as a copy |
| Two threads have shown "Sending..." for months, with no Retry | **Folded into step 2.33 as `TC-TX-08`**, not given a step of its own: it is a fourth instance of `docs/10` rule 16 -- refused, silent, and the user can neither tell nor recover |
| An 8-character letters-and-digits "Verification Code" got no Copy chip, where 19 of 20 numeric codes did | **No id, and not a defect.** `OtpExtractor.kt`:39 matches digit runs not glued to a letter, and its KDoc names "the digits inside an alphanumeric token" as a deliberate exclusion. **`TC-OTP-10` already holds this case**, already expects `A1B2C3`, and is already scheduled for v1.1 behind a `@Disabled` test giving that reason. Recorded there as the first sighting on a real message. **This sitting filed it as a defect and a step and an ADR were allocated for it; both were declined after the code was read** (§7.4) |
| At largest font: the Promotions tab is off screen until the tab strip is swiped; "a.m./p.m." is clipped in the time picker; "Allow exact times" is clipped until the dialog is scrolled | **Step 2.39, `TC-UI-18`, `TC-UI-19`, `TC-UI-20`.** Three instances of one shape, and the first is the serious one: a whole category is unreachable unless the user discovers that the strip scrolls. Contrast passed everywhere measured (minimum 4.79:1), so this is layout, not colour. **No `TC-A11Y` family was opened** -- it has zero instances, and opening one is a convention change that needs its own step |
| `tools/device/device-report.ps1` reports a **draft-only** thread as empty | **Step 2.40, instrument changed (not run on a phone).** `message_count` leaves drafts out (docs/04 section 2), so a draft-only thread is counted as holding none; whether the shell can read drafts is unobserved. **Row 2.8l-a tells future runs to read `threads_zero_messages` from this script**, which makes that row's own method unsound. See §7.4 |

**Three of this sitting's findings are not defects at all.** They are the
documents disagreeing with the code, and only the owner settles them; a test
cannot.

- **SETTLED 2026-12-31: build it back; see step 2.43 and `TC-CONT-03`.** **FR-M17 names the inbox row explicitly** -- "from a conversation **and from
  the inbox row**" -- and §3.16 above records that the inbox half was given up
  in step 1.7d. Both are current, and they contradict. Either the requirement is
  amended or the feature comes back.
- **SETTLED 2026-12-31: build the picker; see step 2.44 and `TC-CONT-04`.** **FR-M7 says "a number or a contact"**, and New message offers no contact
  picker and no suggestions; `docs/06` says one was never built. The same shape
  as the above.
- **Read-only mode shows only its banner and no messages at all.** Android
  revokes the SMS permissions along with the role, which `docs/02` §4.5 already
  says, so there is nothing on screen to try to mark read -- and `docs/11` **M2
  cannot be run as written**. Assumed unreachable before this sitting; now
  observed, and M2 is amended there to say so.

**Two results need no id, because rows already hold them.** Cold start on this
build was displayed at 0.8 s with the inbox first appearing at 9.1-9.6 s,
against NFR-4's 1 s: rows 2.8e-a and 2.8k-a already carry cold-open figures from
this phone, and 2.8k-a located the cost as the interval after every source has
answered and before the inbox emits. **This is a debug build and no release
build was measured**, so it is not the number NFR-4 is judged on. The second is
row 2.8l-a's phantom zero-message thread, recorded in that row: neither
reproduced nor refuted here.

**What this sitting did not run** is as much of its result as what it did: stage
A (not authorised), the whole of C, most of D, export and import, and everything
needing a restart, a call, TalkBack or a fingerprint. Import was advised against
on the real inbox outright -- a fault there could duplicate thousands of
messages. **A stage absent from the findings above was not passed; it was not
reached.**
