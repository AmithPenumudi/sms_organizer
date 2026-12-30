# 10. Best practices we follow

Status: draft v1 (2026-12-02). Each rule says why. If a rule gets in the way, change it here first (with a reason), then in code.

## 1. Android platform and Play policy

1. **Be a complete default SMS app.** All four role components (`02` §3.1). Why: Android will not offer the app otherwise, and Play only allows full SMS access to the default handler.
2. **Ask for the role first, permissions after.** Never call `requestPermissions` for SMS before the role is held; stop using SMS APIs when the role is lost. Why: Play policy, and Android grants SMS permissions with the role anyway.
3. **Write every received message to the provider** before doing anything else. Why: as default app, if we don't, the message is lost for good.
4. **Mark `seen=1`** on messages once notified. Why: otherwise some Android versions show their own "new message" notification.
5. **Explicit, immutable `PendingIntent`s** with unique request codes. Why: security (Android 12+ requires mutability flags) and so send-status results never overwrite each other.
6. **`goAsync()` in receivers, finish under 10 s.** Heavy work goes to WorkManager.
7. **Notification channels per category**, and respect the user's channel settings; request `POST_NOTIFICATIONS` on Android 13+.
8. **Handle dual SIM everywhere** (`subId` on every send and every stored message).
9. **Target the latest SDK Play requires** and read each Android release's behaviour changes for SMS/notifications/background work.

## 2. Privacy and security

1. **No message data leaves the device.** No `INTERNET` permission in v1; no analytics, crash or ad SDKs.
2. **Encrypt what we own** (SQLCipher + Keystore). `allowBackup=false`, plus `android:dataExtractionRules` and `android:fullBackupContent` that exclude every domain, so device-to-device transfer cannot carry app data off the phone either (added in phase 0.1).
3. **Least privilege:** only permissions in `01`; justify each in the manifest with a comment.
4. **No secrets in the repo.** Release keystore and its passwords live outside git (and in GitHub Actions secrets for CI releases).
5. **Never log bodies or full numbers in release**; mask numbers as `+91******3210`.
6. **Clipboard:** mark copied OTPs as sensitive (`ClipDescription.EXTRA_IS_SENSITIVE`, Android 13+) so they don't show in clipboard previews.
7. **Exported components** only the four the role needs, each behind its system permission.
8. **Real SMS never in git.** Corpus files stay on Naruto's machine; `.gitignore` blocks `*.xml` exports and `corpus/real/`. **The list is per format and grows with each export format**: an encrypted export (`*.smsorg`, ADR-0026) is still real SMS data and none of the XML patterns match its name, so the extension is added in the same change that introduces the format. A new export format that is not in `.gitignore` is not finished.
9. **Future rule pack** (phase 4): signed (Ed25519), version-checked, download-only.

## 3. Architecture and code

1. **Unidirectional data flow** and immutable UI state.
2. **Pure Kotlin core.** Business logic (classifier, OTP, parsing, use cases) has no Android imports.
3. **Interfaces at boundaries,** implementations injected. Makes fakes trivial.
4. **One owner per data source:** only `TelephonySmsDataSource` knows provider columns; only DAOs know SQL.
5. **Inject dispatchers and clock;** no `Dispatchers.IO` or `System.currentTimeMillis()` hard-coded in logic.
6. **Structured concurrency:** no `GlobalScope`; scopes tied to ViewModel, Worker or an app-level `SupervisorJob`.
7. **Errors are values in the domain** (`Result`/sealed types) and are shown to the user (failed send) or logged, never swallowed silently.
8. **Small PRs,** one step of `06` at a time.
9. **Keep it simple:** add a library or abstraction only when a current requirement needs it.

## 4. Testing

1. Tests in the same PR as the code; test IDs recorded in `07`.
2. Fakes over mocks; deterministic tests (fixed clock, test dispatchers, no sleeps).
3. Every bug gets a failing test first.
4. Golden corpus stays at 100 %; real-corpus accuracy reported on classifier PRs.
5. Instrumented tests run on the oldest (API 26) and newest supported API.
6. **A test is not recorded as covering a behaviour until the mutant it targets
   has been applied and seen to fail it**, and the mutant's id goes beside the
   claim in `07`. Writing the test, watching the suite go green and recording it
   as covered is not enough: a test can exercise the code and still not
   distinguish the two possible answers, and nothing in a passing run says
   which. This is ordered deliberately -- the mutant is what makes a *new* test
   worth keeping, not an audit run once the suite is already green. Four tests
   across steps 1.7d and 1.8, by three different authors, passed while testing
   nothing; coverage reported all four as covered and only a mutant exposed any
   of them. `07` §7.4 keeps the illustrations.
   **The commonest way a test passes without distinguishing is a rule with two
   sides tested from one:** an override keyed on `(kind, value)`, a block, a
   guard that must let one thing through and stop another. The standing remedy is
   to test the **reverse direction** -- TC-BLK-03 has two (a number's override
   must not move a brand with those digits, *and* a brand's must not move a short
   code), and step 2.2b's C7 survived until the second was written. Seven
   instances across steps 1.x to 2.2.
   **A cache is not exercised by a test that builds a new object for each read:** the inbox-preview cache's "a failed read is not remembered" test first
   called the flow through two repositories, so it never touched the cache and the mutant that remembered a failure (P12) survived. One instance, two reads.
   **A fixture whose values coincide cannot distinguish a mutant that swaps or
   drops them: give distinct fields distinct values, and include the empty case.**
   Step 2.7d's counts of downloaded and waiting messages were both 2, so swapping them
   was invisible (D6); no carrier id was blank, so keeping a blank one was invisible
   (D8); a character set the fixture already set to the value the code writes made
   forgetting to write it invisible (D9). Advice about test data, not a gate.
   **Think of the mutants before writing the tests, not after.** Tests written
   from the implementation's shape pass the implementation: 2.2b's C7 and D1,
   2.2c's M3 and M7, and the four of steps 1.7d and 1.8, were all
   tests that exercised the code they were written beside and could not tell it
   from its neighbours. Listing the ways the code could be wrong first -- each
   side of a rule, each timing, each type of failure -- is cheaper than finding
   them one survivor at a time, and the list is what the tests are written to
   kill.
   **And ask what single change breaks the claim the user sees, end to end.** A
   chain with two tested halves and an untested join passes every per-half
   mutant: step 2.2d's "after a move, Why says it was your choice" had a test for
   the re-label and a test for the explanation and nothing for the two together,
   until `ExplainAfterMoveUnencryptedTest` was written by asking what one change
   would make that sentence false. Listing mutants first would not have found it,
   because each half had its own.
   **A limit is recorded only after its mutant was attempted**, the mirror of the
   rule that a kill is recorded only after the mutant was applied. Step 2.2e's
   limits list first said that no single mutant could reverse the order "read our
   labels, then ask the provider"; the sentence was reached by reading the code, and
   E47 (re-read the labels after the provider has answered) was one textual change
   that compiled and was killed by a test that already existed. An honest-limits
   list can be wrong by under-claiming, and nothing else catches that. If the
   mutant does not compile, it is rejected and the record says so, which is still an
   answer reached by trying.
   **Every fail-open guard is tested with the failure injected, not only with the
   happy path.** A flow or lookup that "never fails" is a promise the code makes by
   catching, and nothing in a passing suite says the catch is there: the block list
   (2.1), the category flows (2.2b) and the OTP chips (2.3a, `observeOtps`) each
   shipped one that no test failed on purpose, and each was found by a mutant that
   removed the catch and survived. The test is: make the read fail, and assert both
   that the screen still draws and that the failure was reported. Step 2.3b's
   `an audio service that throws is not a call` is the same rule for a value read
   from the platform.
   **A mutant counts as killed only when the same test was green on unmutated
   code in the same run.** A test that is already failing fails under every
   mutant, so a harness that reads only the mutated run records kills it did not
   earn: step 2.2b had one (`TS1b`, "killed" by a test that was failing on the
   correct code, because Robolectric measured an eight-character label as nine
   pixels). Restore and re-run before recording, not only after.
   **Push the branch before the campaign, not after it.** The tests are finished
   before the first mutant is applied -- they compile and pass, or there would be
   nothing to mutate -- so everything the campaign adds is a record *about* work
   that already exists. Step 2.8's container was reclaimed part-way through one
   and took five passing, uncommitted tests with it; no mutant result had been
   recorded, so nothing was claimed falsely, but the tests were written twice.
   Push as soon as the first test compiles and passes, and let the campaign's
   results land as later commits on a branch that is already there. The rule
   costs a push.
7. **Every step ends with its documented claims audited against the tests
   behind them, in both directions.** One direction is the obvious one: a claim
   in `docs/` with no test under it. The other is production API that only its
   own tests keep alive, which no coverage figure can show as dead -- step 1.7d
   claimed an event was "deleted with it" when the event, its route branch and
   its ViewModel method were all still there, reachable from ten tests and
   nothing else. Four false claims across two steps have been found this way.
   Match claims to test names, not to code: a screenshot test is named in
   camelCase and a backtick-only pattern misses it, and a claim that wraps
   across two lines is invisible to a single-line search (`07` §7.4).

8. **A regex or `sed` sweep over Kotlin source is not committed until `compileDebugKotlin` *and* `compileDebugUnitTestKotlin`
   have both run on the result.** Test sources specifically: a main-source compile passes while a test file that calls the
   changed code does not. A commit whose test source did not compile has reached a branch three times, and each time the
   build that was run was not the one that would have caught it: `4bbbf04` (1.7a's actions test calling a screen that had
   gained a parameter; a merge compiled everything except the test source, and CI found it), `d85b241` (2.2b, a test commit
   whose own title had to say "(compiles)") and `c38d63e` (2.6b: a regex rewrote the call sites of a helper whose signature
   changed, matched `at(india, ...)` and missed `at(ZoneId.of("UTC"), ...)`, and the commit was pushed before the test
   build ran; the gate ran only on the fix). "Compile before commit" as a habit failed because the sweep is the moment it
   gets skipped, so this is a rule with an edge. If a sweep is large enough that compiling it is slow, that is an argument for
   not doing it as a sweep.

9. **A text splice over `docs/` is not committed until its anchor has been shown to occur exactly once, and the result has been
   diffed against `main` with the insertion and deletion counts read.** Rule 8's compile gate catches a bad sweep over Kotlin;
   `docs/` has no compiler, and a script that replaces everything between two phrases is only as good as the phrases. Check the
   anchor with `grep -c` (a phrase that wraps across two lines needs `\s+`, `docs/07` §7.4), then run `git diff main --numstat --
   docs/` and read the **deletions**: reading the edited section is not a check, because the damage is in the lines that are gone,
   and they are not where you are looking. A step that adds documentation should show insertions and, at most, the one-line
   rewrites it meant to make. One instance: on `claude/2.8-app-lock` a splice from the phrase "66 mutants", which already appeared
   in the step 2.6 evidence paragraph, to a later bullet deleted about 125 lines of step 2.6 and 2.7 documentation and the author's
   own §3.20, and was pushed for two commits; it was found only because a review asked for an edit to a row that was no longer
   there. The deletion count (`-125`) was the one number that would have stopped it.

10. **A flaky test is not reproduced by running it alone.** Load and the rest of the module are part of the failing condition, so
    `--tests` on the suspect class can confirm that a bug is **absent** and never that it is. Reproduce in the module and under
    contention (`--rerun` so Gradle does not restore the last result, a loop of at least twenty, the CPUs kept busy), and record the
    failure rate **with the conditions attached**: a rate without them is not believable and cannot be re-measured. Then instrument
    the failing run rather than reasoning about it. Instance: `ScheduledScreenshotTest.emptyScheduled` gave **0 failures in 20 runs
    alone**, **1 in 12** with the full `feature:inbox` module and four CPU burners, and failed on the **first** run with six. The
    fix before it had been written from a theory (the capture races the first frame, so wait longer), shipped and merged, and turned
    a silent flat baseline into a hard failure; what the instrumented failing run showed (a complete semantics tree, a healthy
    window, no frame drawn) refuted two plausible readings of it and named the one remedy that works.

11. **A guard added for a fault nobody has observed is rejected unless the PR names the observation; and a premise stated in `docs/` names where it was observed, or it is not stated.** A
    defence against an unobserved fault can introduce an observable one, and then it is a net loss: it is code that has to be right for no demonstrated reason. A claim about what **another
    app writes into the provider**, what a platform does, or what a phone holds is a claim about the world and needs the same standard as a measured number: say where it was seen, or write
    "assumed, not observed" beside it. Instance: #79 added `read = 0 AND body != ''` to *Mark everything read* on the premise that Google Messages leaves empty-body placeholder rows in the SMS table. That
    premise was written into `docs/01`, `docs/07` and the PR body, survived review, and was caught only by a read-only device query **the author had not run first**
    (`content://sms` with `body=''` returned no rows). The guard also stopped a genuinely empty-bodied SMS row from ever being marked read. The query was available the whole time and was
    asked for after the claim was written down, not before.

12. **A device-test row or an evidence paragraph says what was observed by its property, never by a name that identifies the repository owner.** This
    repository is public, and a device row is test data: `CLAUDE.md` says test data is synthetic or anonymised, and a row naming the bank, the broker, the
    shop, the contact or the place whose threads sit on the owner's own phone is a fact about a **person**, not about the software -- it states which
    institutions someone holds accounts with. An illustrative fixture is not this: `AX-HDFCBK-T` throughout `docs/01` and `docs/05` stands for any brand and
    ties to nobody. Write the property instead -- "a thread the list shows as *Attachment* whose messages open with readable text" tests exactly the same
    thing and names no one. **Fixing the document does not unpublish the name:** the commit that carried it stays reachable on a public remote through its
    pull request after the branch is gone, so this has to be caught before the push, not after. Instance: the inbox-preview step's device row (2.8-e,
    `docs/07` section 7.2) named the bank and the broker whose threads were on the owner's phone; it was rewritten by property at review, and the names
    remain in that branch's earlier commits, which the owner chose to leave.
13. **An absence assertion is only as sound as its search's coverage guarantee. "I did not find it" must mean "I read every screen", never "I stopped looking".** A search that can end before reading the place the thing is in hands an
    absence assertion exactly the answer it wants. A search that cannot finish is *not measured*, never "gone". Violated twice in `tools/smoke/walk.sh`, by two different mechanisms: step 2.8o's `expect_gone` judged the first screen only (its
    scroll was first absent, then off the screen), and step 2.14's two-way lookup swiped back past the row and returned "not found" without reading that screen (`docs/07` section 5).

14. **The gate is whatever `docs/07` section 5 says today: rebuild the command list from it each time, never from a script
    kept from last time.** A gate script that passed a month ago proves nothing about this month's gate -- it runs the
    checks that existed when it was written, passes, and reports a green the session has not earned. It is the vacuous
    pass in its purest form, and worse than a red: the session believes it ran the gate. Found in step 2.20, where a
    session returning to a three-week-old container rebuilt the list and discovered three checks it had never run --
    `tools/ml/test_train_text_classifier.py` and the two ADR-index checks. The same reasoning as rule 13: a check that
    was never run is *not measured*, never "passing".
    **Since step 2.30 the list of what CI actually runs lives in one place,** `tools/gate.sh`, so run it rather than a private copy,
    and `tools/test_gate.py` fails if a workflow or a test script under `tools/` drifts from it. **But `gate.sh` is not the
    authority on what the gate *should* be: `docs/07` section 5 is, and nothing checks `gate.sh` against it.** That direction is
    **unenforced**: a check added to section 5 and never to `gate.sh` leaves `gate.sh --list` looking complete with that check
    missing. Where section 5 asks for a check that `gate.sh --list` does not show, section 5 is right and `gate.sh` is
    incomplete: read section 5 too, and add it.
15. **A behavioural claim in an ADR or a PR body needs a test that would fail if the claim were false, or must say it is unverified.** A claim read off code is
    a hypothesis. Instance: ADR-0046 asserted that *Send now* bypasses the undo window; `SendScheduledNow` fires through the same `FireScheduledMessage`,
    so it is held, and the claim was wrong, and the instruction built on it was wrong too. It was caught at review, by reading, not by a test (rule 14, a
    compile-list built once goes stale, takes the number between 13 and this).

16. **A refusal the user cannot see is a defect, even where refusing is right.** Three places in this app decline to act and say nothing: auto-clean's confirmed delete, discarded
    because the daily work already exists (`AutoCleanWorker.kt`:51-53, against `strings.xml`:56-57); an MMS download on a device with no MMS stack, correctly guarded and logged
    only (`MmsDownload.kt`:49); and a send that threw, caught and logged while the composer has already cleared the box (`ComposeViewModel.kt`:86-120). **Each guard is right and
    each silence is wrong**, which is why this is one rule and not three separate bugs: the test to write is not "does it refuse" but "can the user tell, and can the user
    recover". `ComposeUiState` has no error field at all, so the third cannot report even if it wanted to. Found across the 2026-12-30 emulator sitting; step 2.33 fixes the
    three instances and ADR-0059 decides how a refusal surfaces, so that the three fixes do not each invent their own answer. **The counter-case that keeps the rule honest:**
    FR-S11's Copy OTP action is *absent* during a call and says nothing, deliberately -- a notification action cannot show a dialog, and a confirmation the caller can talk the
    user through protects less than an action that is not there (ADR-0020). Silence chosen and written down is not this defect.

## 5. UI and accessibility

1. Material 3, dynamic colour on Android 12+, dark theme.
2. Content descriptions on every icon button; 48 dp touch targets; test with TalkBack and font scale 2.0.
3. Lists use stable keys (`smsId`/`threadId`) so Compose does not recompose everything on each new message.
4. Show state honestly: sending, sent, delivered, failed (with retry).
5. Undo instead of confirmation dialogs for delete and move.

## 6. Performance and battery

1. No polling; react to broadcasts and `ContentObserver`s, debounced.
2. Page large lists; never load all messages into memory on the main thread.
3. Batch DB writes in transactions during scans.
4. Baseline profile for startup.
5. Measure before optimising (Macrobenchmark, Profiler).
6. **Heavy work belongs behind a dispatcher it names, and "the repository handles it" holds only for what the repository does.** A
   repository's `withContext(io)` covers its own query. It does not cover the XML serialised or parsed around it, a PDU decoded
   after it, or the `combine` that filters and maps every conversation after it, and all of those inherit the caller: **Main**, for
   a `viewModelScope`, a `stateIn` and a broadcast receiver's `onReceive`. Three instances were found, none by a test, because
   every individual call was innocent: the backup export and import (#67), a downloaded MMS read and decoded in `onReceive`, and
   the four `Observe*` lists. A use case that does work takes a `CoroutineDispatcher` parameter (default `Dispatchers.Default`) and
   uses it; a receiver does its reading inside the `goAsync` scope; a test hands the use case a `CountingDispatcher`
   (`core:testing`) and asserts it was used, and the mutant is the `withContext` or `flowOn` removed. **What that proves is that the
   work does not run on the caller's thread, not that a frame is saved.** The numbers behind it are from a JVM on a build
   machine, warm, and are a floor: the inbox's mapping cost the collecting thread about 10 ms of CPU per emission at 1,000
   conversations, 16 ms at 3,000 and 25 ms at 10,000, and about 1 ms after the change. The phone figure is **not measured**
   (docs/07 §7.2 row perf-inbox). The case that matters is the low thousands of conversations, not the tens of thousands.

## 7. Git and project hygiene

1. `main` is always releasable; work on short branches, merge by PR.
2. Commit messages: `type(scope): summary` (e.g. `feat(classifier): handle -G headers`).
3. Decisions recorded as ADRs in `docs/adr/`.
4. `CHANGELOG.md` updated on each version; version name `MAJOR.MINOR.PATCH`, version code increments every build installed on the phone.
5. Dependencies updated monthly via Renovate/Dependabot, one PR per group.

## 8. Before Play (phase 3) checklist

- [ ] Privacy policy URL (states: no data collected, all processing on device).
- [ ] Data safety form matches the privacy policy.
- [ ] Permissions Declaration Form: default SMS handler.
- [ ] Store listing states the core SMS function clearly.
- [ ] Closed test with the required number of testers before production access (new personal developer accounts).
- [ ] Re-read the SMS/Call Log permission policy (update effective 27 Jan 2027).
