# 0042. The ML fallback moves to v1.1; v1 ships on rules only
Date: 2026-12-27 · Status: Accepted (the owner's decision)

## Context
`docs/01` §6 asked for 95 % accuracy, which ADR-0004 expects only with the on-device model, and `TC-ML-01` to `TC-ML-03` and `TC-RX-05` were marked v1. The model is step 2.4, which waits for the owner's labelled corpus, and nothing of it is in the app.

## Decision
**v1 ships on rules only.** The model (step 2.4, `docs/05` §8) is v1.1, and so are `TC-ML-01` to `TC-ML-03` and `TC-RX-05`. The accuracy v1 must reach is the rules-only figure in `docs/01` §6 criterion 2. This amends the timing in ADR-0004; its decision to use rules first and a model second stands.

## Consequences
- **This does not take the corpus off v1's critical path.** Criterion 2 and `TC-CL-16` measure accuracy on the owner's labelled set of at least 1,000 real messages. Without it nothing can be measured, at any bar. **v1 is blocked on the corpus, not on the model.**
- What goes is the training, the model and the higher bar. The measurement stays.
- No code changes. `Accuracy.RULES_ONLY_GATE` already holds the rules-only figure. `tools/ml/` and `tools/corpus/` stay as they are.
- **No v1 test case now bounds the time the SMS receiver takes.** `TC-RX-05` was that case, worded "with ML enabled". Device row 1.3d-e stays open but criterion 4 does not require it. A rules-only timing case would need its own id.

## Alternatives considered
- **Keep the model in v1.** Declined by the owner: v1 would wait for labelling about five times the messages criterion 2 needs, then training.
