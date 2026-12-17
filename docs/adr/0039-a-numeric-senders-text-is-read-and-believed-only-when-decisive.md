# 0039. A numeric sender's text is read, and believed only when it is decisive
Date: 2026-12-17 · Status: Accepted (the owner decided that numeric senders are read; the margin is this ADR's)

## Context
**Observed on the owner's phone, 2026-12-16, photographed:** the Personal tab holds an operator's spam warnings, a government-service alert and two threads of an alert service, from senders that are eight digits long. Eight digits is not a short code (`SHORT_CODE` is 3 to 6) and is a phone number to `SenderParser` (`PHONE_NUMBER`, at least seven characters of digits, spaces and dashes). `Classifier.bySender` then answers `PERSONAL` with `Reason.PHONE_NUMBER` **before any text is read**: a business sender goes to content scoring, a phone number never does. Verified by running it: a plainly promotional body from an eight-digit sender was `PERSONAL PHONE_NUMBER`, from a six-digit code `PROMOTIONAL CONTENT`.

The owner's decision: the text of a numeric sender should be scored. This ADR decides **how decisive the text must be** and **what the new branch records**. It does not decide whether to read numeric senders at all.

**What bounds the damage, and is not changed here:**
- `isContact` is still above everything. A saved contact is Personal whatever the body says (`Reason.CONTACT`). The senders in the observation are not in the owner's contacts, so the people the user actually knows are outside this rule. This is what makes the change acceptable.
- A user's own move of a sender (`USER_OVERRIDE`) is above the text too, so a person wrongly filed away can be put back once and stays.
- An OTP in the body is `TRANSACTIONAL` before the sender shape is considered, as before (TC-CL-18).

**What a wrong answer costs, in each direction** (read from the code, not assumed):
- *A promotion or alert left in Personal* (the state this replaces): noise in the tab that is meant to be people, at Personal's `IMPORTANCE_HIGH` notification. Annoying, reversible, and it is the status quo.
- *A person's message filed as Transactional*: it leaves Personal; its notification drops to `IMPORTANCE_DEFAULT`. It is still in a tab the user reads.
- *A person's message filed as Promotional*: it leaves Personal; its notification is `IMPORTANCE_LOW`; and if the user has turned on auto-clean of promotions (FR-S8, off by default, read non-contact messages older than N days, never a sender the user filed themselves) it becomes deletable. **This is the expensive mistake**, and the same asymmetry as the business rule's tie going to Transactional rather than Promotional (docs/05 §3).

## Decision
For a sender that parses as a **phone number** (and is not a saved contact, not overridden, with no OTP), the body is scored with the **same scorer a business sender uses** (docs/05 §6, signals counted as distinct longest forms, plus the amount and masked-account bonuses), and:

| Lead of the winning side | Result | `Reason` | Confidence |
|---|---|---|---|
| promotional ahead by **2 or more** | `PROMOTIONAL` | `NUMBER_CONTENT` | 0.7 |
| transactional ahead by **2 or more** | `TRANSACTIONAL` | `NUMBER_CONTENT` | 0.7 |
| anything closer, a tie, or no signal | `PERSONAL` | `PHONE_NUMBER` (as before) | 0.9 |

- **Why a margin of 2, and why not "the higher score wins".** Unconditional scoring is the version not to ship: a business sender's tie goes to Transactional, which for a *number* would send a friend's one-keyword message ("paid the bill") out of Personal. A lead of one is one keyword, and one keyword is the most a person's ordinary sentence carries. **2 is also the complement of the band docs/05 §8 hands to the model** (`|promo − txn| ≤ 1` is "the rules are unsure"), so "sure" means the same number in both places and there is one constant, `DECISIVE_MARGIN`. It is not tuned: it is the existing definition of unsure, applied here. It has not been measured against the owner's real corpus (see Consequences).
- **A tie and a lead of one are Personal, not Transactional.** For a number the safe default is the one that cannot hide a person, which is the opposite of the business rule, whose safe default protects a bank alert.
- **A new `Reason`, `NUMBER_CONTENT`, and a new basis for "Why this category?".** `PHONE_NUMBER` must not be recorded for a row the text decided: that screen is the instrument that exposed this, and "the sender is a phone number … so this is a person" would then be false. `CONTENT` was the alternative (it already means "decided by what the message says" and needs no new storage or string). It is rejected because the accuracy report's per-reason breakdown (docs/05 §9) would then blend this rule into the business content score, and **whether this rule is right is exactly what the owner will want to read off that report** against their corpus.
- **`CLASSIFIER_VERSION` goes 2 → 3** (docs/05 §10: the decision order changed). Every install re-scans once and re-decides every label made at 2, which is the point: without the bump the owner's existing Personal rows would stay exactly as they are. The reason is stored as the enum's name (`Reason.valueOf`), so a `NUMBER_CONTENT` row is only readable by a build that knows it; there is one user, one build, and the rescan rewrites the labels.
- **The rule applies to every sender `SenderParser` calls a phone number**, mobile numbers included, not only eight-digit ones. The saved-contact check is what keeps a friend out of it, and a rule keyed on length would need a definition of "a mobile number" that nothing here has verified against Indian numbering (spam is sent from 10-digit mobile numbers too, which is **not observed here**, only believed).

## Consequences
- **A known cost, pinned by a test (TC-CL-23):** a person who is not a saved contact and who writes like a bill ("the bill statement is attached", two signals) is filed as Transactional. The user can move the sender back, and that choice outranks the text from then on.
- **The owner's real corpus is not covered by the synthetic corpus gate.** The committed corpus stays at 100 % (docs/05 §9) and every existing expectation holds, but it was written before this rule and has no numeric-sender row that this rule moves. Whether rules-only accuracy on the real labelled corpus rises, falls or stays above `Accuracy.RULES_ONLY_GATE` is **unknown until the owner runs `accuracyTest -Pcorpus=…`**; the "By reason" breakdown will show `NUMBER_CONTENT` as its own line.
- **Eight-digit sender ids with no signal stay in Personal.** Reading the text does not fix a sender whose text carries fewer than two signals, and the keyword lists were tuned on business senders, not on these. That is a keyword question (docs/05 §6), not a decision-order one.
- One existing test pinned the old behaviour ("the same debit text from a phone number stays personal"); it now shows the sender-kind difference with a text that is not decisive.
- The keywords are matched as substrings of the lower-cased body (`pan` inside `company`, `win` inside `window`), as for a business sender. A person's text meets the same false matches, and a numeric sender's body is more likely to be a person's. **Not measured**; the margin of 2 is what stands between one such match and a misfiling.

## Alternatives considered
- **Score every numeric sender unconditionally, higher score wins, tie to Transactional.** Rejected above: a friend's one-keyword message leaves Personal.
- **A larger margin (3).** Not observed to be needed and costs the owner's spam senders whose messages carry exactly two signals; there is no data here to place it. Raising it later is one constant and a `CLASSIFIER_VERSION` bump.
- **Only eight-digit (non-mobile-shaped) numbers.** Narrower blast radius, but needs a "mobile number" definition that is unverified here, and the owner decided numeric senders in general.
- **Reuse `Reason.CONTENT`.** Rejected: loses the per-reason line that measures this rule.
- **Reuse `Reason.PHONE_NUMBER`.** Rejected: untrue for a row the text decided.
- **Wait for the ML model (step 2.4).** Not an alternative: the model is only consulted for business senders (docs/05 §8), so as specified it would not move these rows at all.
