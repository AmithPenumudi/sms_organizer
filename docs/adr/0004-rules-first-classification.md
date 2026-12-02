# 0004. Rules first, on-device ML second
Date: 2026-12-02 · Status: Accepted

## Context
Since May 2025 every Indian commercial sender ID carries a DLT suffix (-T, -S, -P, -G). That is a strong, free signal. ML needs labelled data we do not have yet.

## Decision
Classify with deterministic rules: user override → contact → DLT suffix → keyword scores → sender shape. Add a small on-device text model (MediaPipe/LiteRT) only for messages where rules are unsure (phase 2b).

## Consequences
- Explainable ("Why this category?") and testable from day one.
- Accuracy target ≥ 80 % rules-only, ≥ 95 % with ML, measured on Naruto's labelled corpus.
- Keyword lists need maintenance; phase 4 moves them into a signed rule pack.

## Alternatives considered
- ML only: needs data first, harder to debug.
- Cloud classification: breaks the privacy promise.
