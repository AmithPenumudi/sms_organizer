# 0052. The app lock is removed
Date: 2026-12-28 · Status: Accepted (the owner's decision) · Supersedes [0027](0027-the-app-lock-is-in-memory-fails-closed-and-is-consulted-only-by-the-screen.md)

## Context
FR-P1 was an optional app lock, off by default, built in step 2.8 to ADR-0027. It worked as that ADR designed it. Two things weigh against keeping it.

**1. It silently dropped an encrypted import.** Seen while checking a suspicion about the file pickers (step 2.15), with a probe on the real `MainActivity` under Robolectric, lock on, grace "every time". The picker's result *is* delivered: it arrives after `onStart` has locked and before the gate recomposes. The gate then removes the whole content, navigation state included, so the screen that would show the result is gone:
- an **encrypted import was abandoned**: the passphrase prompt belonged to the removed screen, nothing was restored and nothing said so;
- a plain export wrote its file, and a plain import ran, with no result shown.

Not run: other grace periods, a failing export, a real phone. **This was fixable**: keeping the app's saved state across the lock brought all three back in a throwaway patch, at the price of returning to the last screen after every unlock instead of the inbox. The owner was not forced to remove the lock by this defect.

**2. It cost more than it was worth.** As the decision ledger records it (`docs/12`, on its own branch when this was written): three of eighteen owner decisions and two of seven build steps, and every later feature had to answer "what does this do when the app is locked?".

**Not a reason:** notification Reply and the call screen's quick reply send while the app is locked. That is what ADR-0027 decision 6 and FR-P1 ("the lock covers the screens") say they do.

## Decision
Remove it entirely: the unlock gate, the state machine and grace periods, the biometric prompt and `androidx.biometric` (with `USE_BIOMETRIC` and `USE_FINGERPRINT`), the Settings section, **screenshot and recent-apps blocking**, FR-P1, TC-LOCK-01..05c and `LockIsolationTest`.

**FR-P2 (hidden conversations) goes with it.** It was written as "needs FR-P1", nothing implemented it, and its only trace was an unused `conversation_meta.hidden` column, which `MIGRATION_3_4` removes (the table is rebuilt: SQLite on API 26 cannot drop a column). The idea can return as a new requirement, "authenticate to open the hidden list", which needs a prompt and not this lock's state machine.

Kept, and unrelated: the default-SMS-app (read-only) gate, and the encrypted database.

## What is given up, plainly
- **The app's messages now show in the app switcher's card, and can be screenshotted**, by the user or by anything the system allows to capture the screen. The owner was shown this and chose it, partly so that they can screenshot a message to forward it.
- Anyone holding the unlocked phone can open the app and read everything. The phone's own screen lock is now the only barrier.
- A phone that had the lock on stops asking, without any notice.
- No hidden conversations.

## Consequences
- The two preference keys (`app_lock_enabled`, `app_lock_grace_seconds`) stay in an existing settings file; nothing reads them.
- A database at version 4 cannot be opened by an older build (Room refuses a downgrade), so going back means reinstalling.
- `FragmentActivity` is no longer needed; `MainActivity` is a `ComponentActivity`.

## Alternatives considered
- **Fix the import defect and keep the lock.** Possible (above). Rejected by the owner on cost.
- **Keep screenshot blocking as its own switch.** Put to the owner and declined.
