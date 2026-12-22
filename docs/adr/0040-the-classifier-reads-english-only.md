# 0040. The classifier reads English only in v1
Date: 2026-12-22 · Status: Accepted (the owner's decision)

## Context
None of the three keyword lists holds a Devanagari word, the OTP trigger words and the money verbs are English literals in Kotlin, and `docs/05` took no position on language. Adding Hindi was proposed (step 2.8q) and the owner decided against it.

## Decision
**The classifier reads English only in v1.** No Hindi or other non-English keywords, OTP triggers or money verbs. This is a scope decision, not a measurement of how often other languages appear in the owner's inbox. Rules that do not read language (saved contact, the user's own move of a sender, the DLT suffix, the sender shape, `Rs`/`₹` amounts and masked accounts) apply as before, and so do English words inside a message in another language.

## Consequences
What is being accepted:

- **A Devanagari one-time code is not detected** (`आपका ओटीपी 482913 है`): no Copy OTP action, and from a numeric sender the message is Personal with nothing offered.
- **A Devanagari promotion** from a numeric sender is `PERSONAL` / `PHONE_NUMBER`, so it notifies at `IMPORTANCE_HIGH`. A Devanagari debit notice from a numeric sender is the same.
- From a business sender it is filed **Transactional**: a short code or suffixless header by the 0-0 tie, `-S` by the `-S` rule (no strong English word). `-T` is Transactional and `-P` is Promotional whatever the text, so `-P` is unaffected.
- **`₹500 डेबिट` earns no amount bonus**, because the money verb is English.
- **Hinglish** (Hindi in Latin letters) scores only on the English words inside it. `docs/05` §5 listed it as covered, and `aapka OTP 4821 hai` passes only because `OTP` is English.

**Evidence.** The OTP and sender-shape behaviour was observed by running `Classifier` (which calls `OtpExtractor`) against invented bodies in a throwaway probe on `main` at `8f7b9ba`. The missing amount bonus is read from `MONEY_VERB` in `Classifier.kt`, not probed. No real corpus was used and no accuracy figure attaches to any of it.

## What would reopen it
**This decision rests on no measurement of the owner's own messages.** It scopes v1 to English; it does not say Hindi support is not needed. The gaps above are real whatever the share of Hindi turns out to be, and v1 accepts them.

The measurement is cheap. When the corpus for step 2.4 is produced (`tools/corpus/anonymise.py`), count the share of its rows whose body holds a Devanagari character (U+0900 to U+097F, not counting the danda U+0964 and U+0965, which other scripts use too). The tool leaves Devanagari text as it is and writes received SMS only, so the share is of received SMS, not of sent messages or MMS. **That number, not a judgement about Indian SMS in general, should decide whether non-English support is worth the work.** The third-party corpus behind the 2.8q proposal ([Sids2k-ChiragKalra/SMS-organizer](https://github.com/Sids2k-ChiragKalra/SMS-organizer), as reported by the coordinating session) is evidence about the market, not about this user's inbox.

If it is reopened, before redoing the investigation:

- **The model of step 2.4 will not fix numeric senders as specified.** It is consulted only for a business sender with no DLT suffix, no OTP and `|promo − txn| ≤ 1` (`docs/05` §8). A numeric sender never reaches it, and neither does a `-S` header. That gate is what to revisit if the model is meant to carry other languages.
- Keywords are read for numeric senders (ADR-0039) and `-S` headers, so they are the other way in. OTP triggers and the money verbs are separate literals that neither the lists nor the model changes.

## Alternatives considered
- **Hindi terms in the three keyword lists (2.8q as first proposed).** Declined by the owner.
- **Devanagari OTP triggers and money verbs (proposed as step 2.8r).** Cancelled with it.
