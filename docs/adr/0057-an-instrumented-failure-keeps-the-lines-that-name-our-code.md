# 0057. An instrumented failure keeps the lines that name our code
Date: 2026-12-29 · Status: Accepted

## Context
`tools/smoke/instrumented.sh` printed the first **four lines** of each failing test's stack trace, and the raw output is only in an artifact.
In real traces the first line naming our code is lower: line 6 for a JUnit `assertEquals`, line 8 for a Compose `assertExists`, whose reason
alone takes three lines. So a red run often did not say which line of ours failed.

## Decision
For the failure and for each `Caused by:` or `Suppressed:` section, keep:

| Kept | Limit | Why that number |
|---|---|---|
| the message | 8 lines | the longest seen here is Compose's, at 3; the rest is room for a node list |
| the frame that threw | 1 | says what kind of check failed |
| frames in `app.smsorganizer` | 3 | the assertion's line, a helper and the test method, which is the depth in the traces used |
| frames, when the whole trace has none of ours | 4 | what the old cut could show |

Lines left out are counted. The whole excerpt is capped at 40 lines, cut in the middle, since the failure is at the top and the root cause at
the bottom. **The numbers are judgement from a few traces, not a measurement of many.**

## Consequences
- The traces behind the tests were printed by JUnit 4 and Compose UI test **on the JVM**, not on a device: CI's artifacts could not be
  downloaded from where this was written. The frames of the platform and of the instrumentation runner will differ; the rule does not
  depend on them.
- A failure thrown inside a library with no frame of ours anywhere still shows only four frames; the artifact has the rest.
- `seeded.sh` and `launch-smoke.sh` read the crash buffer their own way and are unchanged.
