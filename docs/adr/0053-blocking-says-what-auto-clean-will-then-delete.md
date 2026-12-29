# 0053. Blocking says what auto-clean will then delete
Date: 2026-12-29 · Status: Accepted · Follows ADR-0045

## Context
With ADR-0045, blocking a sender hands their history to auto-clean: pinned conversations and saved contacts
included, with no undo. Nothing about "Block sender" says so.

## Decision
The owner kept the behaviour and added the disclosure (2026-12-29). Their model wording: "Block this sender?
Auto-clean will also delete your 340 messages with them within a day. This cannot be undone."

- **Only when it is true:** a switch is on, the Blocked count has been seen (ADR-0045), and a run would not be
  refused (SMS role, contacts). Otherwise Block acts at once, as before. A warning about a deletion that will not
  happen teaches the user to tap through. **The warning is shown exactly when a run would delete, because it is
  computed from the same conditions rather than from a proxy for them.**
- **The count is real:** the received and sent messages of the threads the block would move to Blocked.
- **"Within a day" only of what is already old enough** (the coordinator's decision, overruling the owner's wording,
  which would have been false): newer
  messages are counted separately, with the age at which they go, and more than one run's cap says "over the next
  days".
- A count that fails still warns, without a number. It does not block unannounced.

## Consequences
- The count reads only the affected threads, not the whole inbox. **Its time on a real phone is unmeasured.**
- The count is taken at the tap; messages arriving later are not in it.
- Block has one entry point, the conversation's menu.
