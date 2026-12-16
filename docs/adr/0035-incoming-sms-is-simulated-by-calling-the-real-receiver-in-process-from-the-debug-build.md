# 0035. Incoming SMS is simulated by calling the real receiver in-process, from the debug build, with no component and no screen
Date: 2026-12-16 · Status: Accepted · Replaces the "hidden Simulate incoming SMS screen" of docs/07 §3.7 and docs/08 §6

## Context
Every DLT and alphanumeric sender (`AX-HDFCBK-T`, OTP headers) is the premise of this app, and **none of it could be injected on an emulator**: `adb emu sms send` takes a numeric sender, and was seen to deliver
unreliably. The receive path for those senders had only been exercised by JVM tests with hand-built PDUs and by the owner's phone. docs/07 and docs/08 planned a hidden "Simulate incoming SMS" **screen** in the debug
build that would call `ProcessIncomingSms` (skipping PDU parsing), and no step owned it.
The owner runs debug builds on a daily phone with their real messages, so whatever puts a fake message into an inbox must be impossible to reach from anywhere but a test. The emulator spike (docs/07 §5, PR #89, run
49660449854) asked whether the shell can reach a non-exported component and answered **no**: the exported control was reached and the non-exported probe was not.

## Decision
**1. The entry point is `SmsDeliverReceiver.onReceive`, called in-process with a real PDU.** That is the class the manifest registers for `SMS_DELIVER`; calling it runs PDU parsing
(`Telephony.Sms.Intents.getMessagesFromIntent`), SIM attribution and everything from `processIncomingSms` on. A test reads the merged manifest and asserts the class the injector calls **is** the class registered for
`SMS_DELIVER`, so it cannot become a parallel path. This covers more than the screen's plan, which skipped PDU parsing, the part most likely to be wrong for an Indian alphanumeric sender.

**2. No component, so no screen.** The spike's answer means a screen could only be opened by instrumentation, which can call the injector directly; the screen would buy a manifest entry, an exported-ness question, and a
component to keep out of other builds, and **whether the shell can launch a non-exported *activity* of a debuggable app is a different question from the broadcast one the spike answered and was not assumed either way**.
An exported component was never an option (any app on the phone could then write into the owner's inbox). A human-reachable entry inside the app would need an inert hook in `main`, which is production code on the
owner's daily phone to gain convenience on the one device where injecting fake messages is least wanted: refused.

**3. Debug-only, enforced twice.** The code is in `app/src/debug` and nothing else may name it (`DebugOnlyBoundaryTest`, source text: not a call graph). The built APKs are checked by `tools/check-no-debug-tools.py`,
run by the build after `assembleBenchmark` (so the gate's existing step 2 runs it) and `assembleRelease`: it looks for the log tag `SmsOrg/SimulateIncoming`, **a string constant, which survives R8 renaming where a class
name does not** (seen: a leaked, minified benchmark APK held the tag and not the class name), and it exits 2 when it looked at nothing. The two cover each other's blind spots.

**4. What it simulates, and refuses to.** Sender (a number, or an alphanumeric header of up to 11 default-alphabet characters), body (7-bit, UCS-2 when any character needs it, concatenated when long), the PDU's
service-centre timestamp, and the SIM. **Not `receivedAt`** (the receiver stamps it from the phone's clock, and setting it would test a path no real message takes), and **not MMS** (a real one is a WAP-push notification
and a network download).

## Consequences
- **`goAsync()` returns null outside a real broadcast, so the receiver runs its null branch**, the path no real message takes. The `goAsync` lifecycle (the budget, `finish()` always called) is **not covered** and stays
  device-row material (TC-RX-02/03/05). The radio, the OS choosing this app as the delivery target and `BROADCAST_SMS` are not in the path either.
- **The PDU builder makes only the shapes its author thought of**, and the platform parser it is checked against is the same code the receiver uses: a green round trip says nothing about what a real carrier sends.
- A human cannot open it on a phone: there is nothing to open. That is the point.
- **Known limit of the APK check:** it is a string search of the dex and the manifest. A leak that is compiled out (R8 removes an unreferenced class entirely) leaves nothing to find, and is harmless for the same reason.
