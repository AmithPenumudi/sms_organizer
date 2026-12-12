# 0015. A block list that cannot be read fails open: the message is announced
Date: 2026-12-12 · Status: Accepted

## Context
Blocked senders are stored in the encrypted database (`sender_profile.blocked`,
step 2.1). `ClassifyAndNotify` asks `isBlocked` once per arriving message, after
the message is stored. The database is the thing that can be unavailable: a
lost or unreadable key, a Keystore that is not ready, a failed library load
(ADR-0014).

Two promises collide when that happens:

- **FR-M12:** a blocked sender is never announced.
- **The purpose of the receive path:** the user learns of their messages.

A label or an override that cannot be read or written degrades a *judgement*: the
message is classified by the rules, or not labelled yet. A block is different. It
is a *user preference*, so there is no neutral answer to "could not tell".

## Decision
**A block list that cannot be read means "not blocked".** `isBlocked` failing is
reported (`isBlocked`, through `reportFailure`) and the message is announced and
marked seen as usual. `RoomBlockedSenderRepository.isBlocked` does not catch: it
lets the failure through, and the decision is made in one place,
`ClassifyAndNotify`. Observing the set (`observeBlocked`) fails open the same
way, as an empty set, so the inbox shows everything.

The asymmetry that justifies it:

- **Fail open** costs at most one notification from a sender the user blocked,
  only while the database is unreadable. The message is stored, the Blocked
  folder is unaffected, and nothing is lost.
- **Fail closed** would suppress *every* notification while the database is down:
  one-time codes and real messages, with nothing telling the user -- and
  `markSeen` still runs, so Android will not announce them either. That is worse
  than the failure it guards against.

A *transient* failure treated as "blocked" would also be stricter than what a
*permanent* one already produces: a lost key recreates the database empty
(ADR-0014), and every block goes with it.

## Consequences
- A block-list read failure is observable **only** through the `isBlocked`
  report in logcat (`SmsOrg/Rx`). The user is not told; there is no screen for
  it.
- Blocks are lost, with overrides, when the key is lost (docs/04 §4).
- Tested end to end: the real repository over a closed database, under the real
  receive use case, with a mutant for "the repository swallows it itself"
  (docs/07 §3.10, Q1). A test with a fake that throws would not show that the
  real failure reaches the guard.

## Alternatives considered
- **Fail closed** (suppress the notification): rejected above.
- **Fail open in the repository** (`isBlocked` returns `false` on error): the
  decision would be made where the use case cannot see it, and nothing would be
  reported to the one place that knows a message was being handled.
- **Cache the block list in memory:** a second copy of the truth to keep in step,
  for a failure that is rare, and not available on a cold start, which is exactly
  when the database is most likely to fail.
