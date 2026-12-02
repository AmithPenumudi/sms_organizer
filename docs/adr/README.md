# Architecture decision records

One file per decision. Never edit an accepted ADR's decision; write a new one that supersedes it.

| ADR | Decision | Status |
|---|---|---|
| [0001](0001-native-kotlin-default-sms-app.md) | Native Kotlin app that is the default SMS app | Accepted |
| [0002](0002-telephony-provider-is-source-of-truth.md) | Messages stay in the Android SMS provider; app DB holds only metadata | Accepted |
| [0003](0003-manual-dependency-injection.md) | Manual DI with an AppContainer | Accepted |
| [0004](0004-rules-first-classification.md) | Rules (DLT header + keywords) first, on-device ML second | Accepted |

Template:

```markdown
# NNNN. Title
Date: YYYY-MM-DD · Status: Proposed | Accepted | Superseded by NNNN
## Context
## Decision
## Consequences
## Alternatives considered
```
