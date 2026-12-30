# 0027. The app lock is held in memory, fails closed, and is consulted only by the code that draws a screen
Date: 2026-12-15 · Status: Superseded by [0052](0052-the-app-lock-is-removed.md)

## Context
FR-P1 (docs/01 §4.4): an optional app lock, off by default, biometric or device credential, with a configurable grace
period after leaving the app. Step 2.8 builds it. Four things in it are decisions rather than plumbing, and one of them
runs **opposite** to an earlier ADR for a reason worth stating.

## Decision
**1. The lock state is process memory and nothing else.** `AppLock` (`core:domain`, pure Kotlin, a monotonic clock handed
in) starts `UNKNOWN`, becomes `LOCKED` as soon as the settings say the lock is on, and becomes `OPEN` only on a successful
prompt. A process that dies therefore comes back **locked**: a lock that forgets it was unlocked is fine, one that forgets
it was *locked* is not. **The cost, named:** a user who returns inside the grace period to a process Android killed in the
background is asked again. It is not persisted, because the only clock that survives a process is the wall clock (anyone
holding the phone can change it) and `elapsedRealtime` resets at reboot. It is **not** in the encrypted database: that is
deleted and recreated when the Keystore key is lost (docs/04 §4), which would reset the lock to "off"; and receivers open that
database while the phone is locked and must not depend on this.

**2. The settings are in DataStore, and an unreadable file reads as ENABLED.** `appLockEnabled` and `appLockGraceSeconds`
(docs/04 already named them). Every other preference reads an unreadable file as its default, which for this one (off)
would open the app to whoever holds the phone. **Failing closed costs one prompt** and the user can always answer it. This runs
*opposite* to ADR-0015, where an unreadable block list fails **open**, and both are right: **the direction follows the cost of
being wrong, not a house style** (there, failing closed would hide real messages). **The limit, found by testing and not
assumed:** `ReplaceFileCorruptionHandler { emptyPreferences() }` is installed on the settings store (step 1.8), so a
file that is *present but corrupt* is replaced by an empty one and reads as **off**. That fails **open**, and only a file
that cannot be *read* fails closed (`AppLockSettingsStoreTest`). Making the handler return "lock on" instead was rejected: it would
turn the lock on for a phone that never had it, and for a phone with no screen lock that is a lockout (decision 5).
**What a user would observe: if that file is ever corrupted, the lock is silently off the next time the app opens, and the user is told nothing.** Changing the handler is a repo-wide storage decision that touches every setting in the app, not an app-lock one, so it is **not** changed in step 2.8 (the coordinating session ruled so); it is a known limit, not a decision that the behaviour is right.

**3. The gate is in front of every screen the activity draws, and the screens behind it are not composed.** `AppLockGate`
wraps `MainActivity`'s content. While not `OPEN`, `content` is not in the composition at all -- no screen is composed and no
ViewModel starts -- which is stronger than a cover over screens still running underneath. Behind the lock: the inbox, every
conversation, search, Blocked, Archived, Scheduled, Settings, Backup (export and import), compose and the contact picker. The
onboarding screen is behind it too, only because it is in the same content; it shows no message. A notification tap or a shared
text is activity state outside the content, so it survives the gate and opens after the unlock. **What does not survive is where
the user was inside the app**: navigation state is part of the content, so after an unlock the app may start at the inbox. Whether
the lock behaves like a cold start (activity torn down, ViewModels gone) or re-gates a live process with its ViewModels intact is
**not known until a phone says** (docs/07 §7.2, row 2.8-c). **An unsent draft is not a cost of the lock**: the composer's draft is a
plain `MutableStateFlow` in `ComposeViewModel` with no `SavedStateHandle`, nothing writes the provider's draft box, and no document
requires a draft to persist, so a draft is already gone whenever Android kills the process, which the lock did not introduce.

**4. `FLAG_SECURE` is set whenever the lock is enabled, not only while it is locked.** The recents preview is taken as the app
leaves, before the grace period has run out, so "locked at that instant" is the wrong test for an image read later. The window
is secure from `onCreate` until the settings say the lock is off. The cost is that **no screenshot can be taken while the lock is
on**, and the Settings description says so before the user meets it.

**5. A phone with no screen lock: the lock cannot be turned on, and an enabled lock stays closed. A deliberate lockout.**
If no device credential is set, the *phone* has no lock either, so the state failed into by opening would be one in which anyone
holding the handset can already read everything, and this user went out of their way to ask for a lock. Failing closed honours
that intent and is recoverable in a way the user can act on. Conditions, all tested: the lock screen **names the remedy** ("Set a
screen lock in Android's settings to open this app"); it **never suggests clearing the app's data**, which would take the
labels, sender overrides, pins and scheduled messages with it (docs/04 §4); turning the lock **off** is always allowed in
Settings; turning it **on** is refused while the phone cannot ask. FR-P1 gains one sentence in docs/01 for it: a user-visible
consequence no requirement states is a bug in the requirement. *The coordinating session made this call and the owner may
overrule it.*

**6. Nothing that runs without a screen may consult the lock.** Receiving, storing, classifying and notifying a message; a
scheduled send firing and its failure notice; auto-clean; the re-arm receivers; a notification's Reply, Mark read, Copy OTP and
Retry; import and export -- none has a screen in front of it, and NFR-3 (zero lost or duplicated messages) does not pause because a
screen is locked. This is the rule a later feature will break by accident, so it is a test: `LockIsolationTest` lists every file
that may mention the lock and fails on any other (TC-LOCK-05c). It reads source text, **not a call graph**, so the gating mutants
of docs/07 §3.20 are also run against the behavioural tests of those paths, which this step did not change.

**7. The grace period** is chosen from *every time, 30 seconds, 1 minute (default), 5 minutes, 15 minutes*, stored as seconds
(`appLockGraceSeconds`). A stored value nobody offered reads as the default, not as 0 and not as "never". Coming back is
timed from the **first** departure, and exactly on the line is still inside it: locked iff the absence is **longer** than the
grace period, and "every time" locks on any absence at all. A rotation restarts the activity and is not leaving (`onStop` ignores
a configuration change), which with "every time" would otherwise lock the phone each time it was turned.

**8. The prompt** is `BiometricPrompt` with `BIOMETRIC_WEAK or DEVICE_CREDENTIAL`: a fingerprint or face if one is enrolled,
**the phone's own screen lock otherwise**, which is what makes a phone with no biometric work (TC-LOCK-03). `BIOMETRIC_STRONG`
cannot be combined with a credential on Android 9 and 10. The prompt's callbacks are mapped by a function that is tested: a
wrong finger is neither a success nor an ending, an error leaves the app locked.

**9. Permissions and the dependency.** `androidx.biometric` 1.4.0 merges `USE_BIOMETRIC` and `USE_FINGERPRINT` (**with no
`maxSdkVersion`**) into the manifest. Both are normal permissions, justified by the feature, declared in the app manifest with a
sentence each and pinned in `ManifestPermissionsTest`; the cap of 28 on `USE_FINGERPRINT` is the app's own, because API 26-27 is
inside minSdk and the library does not cap it. `MainActivity` now extends `FragmentActivity`, which the prompt needs. No `INTERNET`.

## Consequences
- The lock is a property of the screen, never of the process: `AppLock` is built by `AppContainer` and read by `MainActivity`
  and the Settings screen's capability check, and by nothing else.
- Notification text is drawn by the system and is **not** covered: while locked the shade and the lock screen still show a
  message's sender and body. That is FR-P2 and the open lock-screen-visibility question already recorded in docs/06 §2.6c, not
  a second one opened here.
- A cold start after the process is killed asks for the credential even inside the grace period.
- A corrupt settings file fails open (decision 2): the lock is silently off at the next start and the user is told nothing.

## Alternatives considered
- **Persist "locked since"** in DataStore or the database: rejected (decision 1).
- **A cover over live screens** instead of not composing them: rejected (decision 3).
- **`FLAG_SECURE` set in `onPause`**: narrower, but racy against the snapshot.
- **Open when no credential exists:** rejected (decision 5).
