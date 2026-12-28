# 0044. Auto-clean does not run when it cannot ask the contacts
Date: 2026-12-28 · Status: Accepted · Amends ADR-0021

## Context
ADR-0021 deletes only messages that are **not from a saved contact**. `ContactRepository.lookup` answers null
both for "not saved" and for "refused". So with `READ_CONTACTS` revoked, or never granted, that rule did not
fail: it inverted, and every friend read as a stranger, in a feature that deletes with no undo.

## Decision
The owner decided (2026-12-28) that auto-clean stops in that state. Two checks, and neither replaces the other:

- **Precondition:** `AutoClean.run` does nothing without contacts access and says why
  (`Refusal.NO_CONTACTS_ACCESS`, logged by the worker). `preview` throws, so no switch can be turned on with a
  count that includes friends.
- **Invariant:** the rule asks `ContactRepository.isSaved`, which **throws** when the contacts cannot say. It
  holds when access goes after the check.

**The general point:** `null` and "not a saved contact" were one value with opposite meanings. A function that
returns the safe-looking answer when it cannot answer at all is safe for drawing a name and not for deciding
what to delete.

## Consequences
- **Someone who never granted contacts gets no auto-clean at all.**
- **It says so** (the owner's choice): without access the two switches cannot be turned on, the day choices are
  hidden, and a line says contacts access is needed to protect messages from people you know. A switch already on
  can still be turned off, since that only deletes less. Settings re-reads the permission on resume.
- A switch left on keeps its value and starts working again if access is granted.
- A contacts provider that answers **empty** instead of refusing still cannot be told from "not saved".
  Whether any phone does this has not been observed.
- `lookup` keeps its behaviour for every other caller.
