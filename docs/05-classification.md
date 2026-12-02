# 05. Classification design (Personal / Transactional / Promotional)

Status: draft v1 (2026-12-02).

## 1. Categories

| Category | Contains | Examples |
|---|---|---|
| **Personal** | Messages from people | Friends, family, a delivery agent texting from their own number |
| **Transactional** | Anything you may need to act on or keep | OTPs, bank debits/credits, bills, orders, travel, government (`-G`) alerts |
| **Promotional** | Marketing | Offers, sales, loan offers, "recharge now" |

OTP is not a separate tab; it is a flag (`otp != null`) on a Transactional message that drives the Copy OTP action and the OTP notification channel. Spam (phase 5) will be a fourth tab.

## 2. Inputs

```kotlin
data class SmsInput(
    val address: String,       // raw sender, e.g. "AX-HDFCBK-T", "+91 98765 43210", "56767"
    val body: String,
    val isContact: Boolean,    // sender is a saved contact
    val senderOverride: Category?, // from sender_profile
)
```

## 3. Decision order (first match wins)

```mermaid
flowchart TD
  A[SmsInput] --> B{Sender override?}
  B -- yes --> Z1[That category<br/>reason USER_OVERRIDE]
  B -- no --> C{Saved contact?}
  C -- yes --> Z2[PERSONAL<br/>reason CONTACT]
  C -- no --> D{DLT suffix?}
  D -- "-P" --> Z3[PROMOTIONAL]
  D -- "-T / -G" --> Z4[TRANSACTIONAL]
  D -- "-S" --> E{"Strong promo words<br/>and no txn words, no OTP?"}
  E -- yes --> Z3
  E -- no --> Z4
  D -- none --> F{"Business sender?<br/>alphanumeric header or 3-6 digit short code"}
  F -- yes --> G{OTP found?}
  G -- yes --> Z4
  G -- no --> H["Content score:<br/>promo vs transactional<br/>(+ ML in phase 2b)"]
  H --> Z5["Higher score wins,<br/>tie → TRANSACTIONAL"]
  F -- no --> I{Phone number?}
  I -- yes --> J{OTP found?}
  J -- yes --> Z4
  J -- no --> Z6[PERSONAL<br/>reason PHONE_NUMBER]
  I -- no --> Z7[PERSONAL<br/>reason DEFAULT]
```

Why the tie goes to Transactional: wrongly hiding a bank alert in Promotional is worse than showing an offer in Transactional.

## 4. Sender parsing (India DLT)

Since 6 May 2025 DLT platforms append a category suffix to every commercial header.

| Pattern | Regex (after uppercase + trim) | Example |
|---|---|---|
| Full DLT header | `^([A-Z]{2})-([A-Z0-9]{6})-([TSPG])$` | `AX-HDFCBK-T` |
| Header without suffix (older/roaming) | `^([A-Z]{2})-([A-Z0-9]{6})$` | `VM-AIRTEL` |
| Bare brand | `^[A-Z0-9]{3,9}$` with at least one letter | `HDFCBK` |
| Short code | `^[0-9]{3,6}$` | `56767` |
| Phone number | `^\+?[0-9][0-9 \-]{6,}$` | `+91 98765 43210` |

`senderKey` = the 6-character brand for headers (so `AX-HDFCBK-T` and `JD-HDFCBK-S` share overrides), otherwise the last 10 digits of a phone number.

Spoofing note: a lookalike header (`AX-HDFCBX-T`) still gets `-T`. In phase 5 the spam module will compare brands against a known-brand list; v1 does not try to detect spoofing.

## 5. OTP extraction

1. Body must contain a trigger word: `otp`, `one time password`, `verification code`, `security code`, `login code`, `passcode`, `pin`, `code` (case-insensitive, word boundary).
2. Candidates: standalone 4–8 digit numbers (not part of a longer alphanumeric token, not after `Rs`/`INR`/`₹`, not a 4-digit year in a date, not an account mask like `XX1234`).
3. Pick the candidate closest to the first trigger word.
4. Return `null` if no candidate.

Edge cases that must be in the test corpus: alphanumeric OTPs (`A1B2C3`, v1.1), two numbers in one message ("OTP 482913 for txn of Rs 1500"), OTP before the trigger ("482913 is your OTP"), Hindi/Hinglish bodies ("aapka OTP 4821 hai").

## 6. Content scoring (rules)

Two keyword lists (kept in `core:classifier/src/main/resources/keywords.json` so phase 4 can update them from the rule pack):

- **Promotional signals:** offer, sale, discount, `% off`, cashback, coupon, voucher, deal, hurry, limited period, last day, shop now, buy now, click, pre-approved, apply now, win, free, gift, exclusive, use code, a URL shortener, …
- **Transactional signals:** debited, credited, a/c, avl bal, txn, UPI, IMPS, NEFT, spent, refund, due date, bill, statement, EMI, PNR, booked, order, shipped, delivered, policy, premium, appointment, KYC, … plus `+2` when an amount (`Rs 1,500`) appears next to debited/credited/paid/due, and `+1` for a masked account (`XX1234`).

Scores are counts; the larger wins. Weights are tuned against the labelled corpus, not by guessing (see §9).

## 7. Conversation category

Android threads by address, and Indian business senders almost never share a thread with people, so:

- A conversation's category = its **sender override** if set; otherwise the category of its **latest message**.
- Stored in `conversation_meta.category` and updated on every new message, so the inbox query does not need to scan messages.
- Group threads (several recipients) are always Personal.

## 8. ML fallback (phase 2b)

Only used when rules are unsure: business sender, no DLT suffix, no OTP, and `|promo − txn| ≤ 1`.

| Item | Choice |
|---|---|
| Runtime | MediaPipe Tasks Text (`com.google.mediapipe:tasks-text`) running a LiteRT (`.tflite`) model; fallback option: plain LiteRT interpreter |
| Model | Start with MediaPipe Model Maker *average word embedding* classifier (small, ~1 MB, fast); try MobileBERT only if accuracy needs it |
| Training data | Naruto's own SMS export, anonymised by `tools/corpus` (numbers → `<NUM>`, names → `<NAME>`, amounts kept as `<AMT>`), labelled ~5,000 |
| Output | 3 classes + confidence; used only if confidence ≥ 0.7, else rules result stands |
| Budget | < 50 ms per message, 200 ms hard timeout |
| Interface | `MlClassifierPort.classify(body): Pair<Category, Float>?` so tests use a fake |

Training happens on a laptop (Python, Model Maker); only the `.tflite` file ships in the app. No message ever goes to a server for training.

## 9. Measuring accuracy

- `core/testing/corpus/sample-anonymised.csv`: a small *synthetic* corpus committed to the repo (no real data), columns `address,body,expected_category,expected_otp`.
- Real labelled corpus stays **outside git** (e.g. `~/sms-corpus/labelled.csv`) and is passed to an accuracy test via a Gradle property: `./gradlew :core:classifier:accuracyTest -Pcorpus=~/sms-corpus/labelled.csv`.
- Report: overall accuracy, confusion matrix, per-reason breakdown, list of misclassified rows.
- Gate: rules-only accuracy ≥ 80 % (phase 0), rules + ML ≥ 95 % (phase 2). The committed synthetic corpus must stay at 100 % (it is a regression suite).

## 10. Versioning

`const val CLASSIFIER_VERSION = 1`. Bump it whenever keywords, regexes, the decision order or the model change. Stored on every label so we can re-label only stale rows.
