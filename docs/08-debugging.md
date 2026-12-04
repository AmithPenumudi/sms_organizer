# 08. How to run, debug and test

Status: draft v1 (2026-12-02).

## 1. Setup

| Need | How |
|---|---|
| Android Studio | Latest stable (it bundles JDK 21; the build targets Java 17) |
| SDK | compileSdk / targetSdk 36, build-tools as required by AGP |
| Emulators | Pixel 6 API 36 (Google APIs) and Pixel 2 API 26 (oldest supported) |
| Phone | Developer options → USB debugging on |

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
| Alphanumeric sender (`AX-HDFCBK-T`) | Debug build → Settings → Developer → *Simulate incoming SMS* (the emulator console only supports numeric senders) |
| Between two emulators | Emulator port is the phone number: send from emulator 5554 to `5556` |
| Real phone | Send from another phone; for DLT senders, wait for real bank/brand SMS or use the simulate screen |

## 4. Inspecting data

Telephony provider (needs the app or shell to have read access; the shell has it on emulators):

```bash
adb shell content query --uri content://sms/inbox --projection _id:thread_id:address:date:read:sub_id --sort "date DESC" | head
adb shell content query --uri content://sms --where "type=5"            # failed sends
adb shell content query --uri content://mms-sms/conversations?simple=true | head
```

App database (encrypted, so Android Studio's Database Inspector **cannot** open it):

- Debug build only: Settings → Developer → *Export decrypted DB* writes a plain copy to `/sdcard/Download/smsorganizer-debug.db` using `sqlcipher_export`. Pull with `adb pull` and open in any SQLite viewer.
- Never available in release builds; the menu is in a `debug` source set.

Settings DataStore: `adb shell run-as app.smsorganizer.debug ls files/datastore`.

## 5. Logs

- Logging goes through one `Log` wrapper (`core:model/Logger`) with tags `SmsOrg/<Component>`, e.g. `SmsOrg/Rx`, `SmsOrg/Tx`, `SmsOrg/Classifier`, `SmsOrg/Scan`.
- **Release builds:** WARN and above only; message bodies and addresses are never logged, only ids and categories (`smsId=812 cat=TRANSACTIONAL reason=DLT_SUFFIX`).
- **Debug builds:** DEBUG level; bodies are logged truncated to 20 characters.

```bash
adb logcat -s 'SmsOrg/Rx' 'SmsOrg/Tx' 'SmsOrg/Classifier'
adb logcat | grep -E "SmsOrg|AndroidRuntime"           # with crashes
```

## 6. Debug tools built into the debug build

| Tool | Purpose |
|---|---|
| *Why this category?* sheet (also in release) | Shows reason, DLT parse result, OTP, scores |
| Simulate incoming SMS | Runs `ProcessIncomingSms` with any sender/body |
| Re-run scan | Forces `ScanInbox` for all messages |
| Export decrypted DB | See §4 |
| StrictMode | Flags disk/network on main thread (crashes in debug) |
| LeakCanary | Memory leaks |

## 7. Common problems and where to look

| Symptom | Likely cause | Check |
|---|---|---|
| App missing from Default SMS list | Missing component/permission in manifest | §2 dumpsys command; TC-ROLE-01 |
| Messages not received after reboot / overnight | OEM battery killer, or receiver crashed | `adb logcat` for `SmsOrg/Rx`; MIUI autostart setting; `dumpsys deviceidle` |
| Duplicate messages | Redelivery after receiver timeout | Receiver took > 10 s? Check de-dup logic (TC-UC-03) |
| Sent message stuck in Outbox | Status `PendingIntent` lost (request-code collision) or no service | `content query ... type=4`; `SmsOrg/Tx` logs |
| Wrong SIM used | `subId` not passed to `SmsManager` | Unit test TC-TX-04; log `subId` |
| MMS never downloads | Mobile data off, APN, or download PendingIntent not handled | `SmsOrg/Mms`; carrier APN settings |
| Everything in one tab | DLT header not parsed (unusual format) | *Why this category?*; add the header to TC-SP tests |
| Crash on open after phone restore | Keystore key missing | TC-KEY-03 path should recreate DB |

## 8. Debugging a misclassified message (the most common task)

1. Open the message → *Why this category?* Note the reason and scores.
2. Copy sender + body (debug build has a "Copy as test case" button that produces an anonymised CSV row).
3. Add the row to `core/testing/corpus/sample-anonymised.csv` with the correct category.
4. Run `./gradlew :core:classifier:test` → the golden test (TC-CL-15) fails.
5. Fix keywords/rules, bump `CLASSIFIER_VERSION`, re-run until green, then run the real-corpus `accuracyTest`.
6. Open a PR with the before/after accuracy numbers.

## 9. Performance profiling

- Cold start and scroll: `./gradlew :benchmark:connectedBenchmarkAndroidTest` (Macrobenchmark module, phase 1.2).
- Baseline profile generated by the same module and shipped in release builds.
- First scan: `SmsOrg/Scan` logs batch timings; Android Studio Profiler for CPU.
- Battery: `adb bugreport` → Battery Historian; look for wakelocks from our package (should be none outside WorkManager).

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
