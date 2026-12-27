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
  D -- none --> F{"Business sender?<br/>alphanumeric header, 3-6 digit short code<br/>or RBM agent address"}
  F -- yes --> G{OTP found?}
  G -- yes --> Z4
  G -- no --> H["Content score:<br/>promo vs transactional<br/>(+ ML in v1.1)"]
  H --> Z5["Higher score wins,<br/>tie → TRANSACTIONAL"]
  F -- no --> J{OTP found?}
  J -- yes --> Z4
  J -- no --> I{Phone number?}
  I -- yes --> K{"Text decisive?<br/>one side leads by 2 or more"}
  K -- "promo ahead" --> Z8[PROMOTIONAL<br/>reason NUMBER_CONTENT]
  K -- "txn ahead" --> Z9[TRANSACTIONAL<br/>reason NUMBER_CONTENT]
  K -- no --> Z6[PERSONAL<br/>reason PHONE_NUMBER]
  I -- no --> Z7[PERSONAL<br/>reason DEFAULT]
```

The OTP check sits above the sender-shape branches, not inside the business and phone-number ones: an OTP is never a personal message, and a sender of ten or more characters parses as UNKNOWN, so a bank's login code would otherwise land in Personal (TC-CL-18).

**A phone number is read, but not believed on one keyword** (step 2.8m, ADR-0039). A numeric sender such as an eight-digit one (not a short code, which is 3 to 6 digits) has its body scored like a business sender's, and the text decides only when one side leads by **2 or more**, which is also where §8 says the rules stop being "unsure". A closer result, a tie or no signal stays Personal as a phone number; the safe default for a number is the one that cannot hide a person, the opposite of the business rule's tie. A saved contact and a user's own move of the sender are above all of this, which is what bounds it.

Why the tie goes to Transactional: wrongly hiding a bank alert in Promotional is worse than showing an offer in Transactional.

### 3.1 The `Reason` each branch records

| Branch | Category | `Reason` | Confidence |
|---|---|---|---|
| Sender override | the override | `USER_OVERRIDE` | 1.0 |
| Saved contact | PERSONAL | `CONTACT` | 0.9 |
| `-P` / `-T` / `-G` header | per suffix | `DLT_SUFFIX` | 0.9 |
| `-S` header | per the strong-promo gate | `DLT_SUFFIX` | 0.7 |
| OTP found, any sender shape | TRANSACTIONAL | `CONTENT` | 0.9 |
| Content score with a winner | the winner | `CONTENT` | 0.7 |
| Content score tied | TRANSACTIONAL | `CONTENT` | 0.5 |
| Phone number, no OTP, text **decisive** (one side leads by ≥ 2, ADR-0039) | the leader | `NUMBER_CONTENT` | 0.7 |
| Phone number, no OTP, text not decisive (closer, tied, or no signal) | PERSONAL | `PHONE_NUMBER` | 0.9 |
| Nothing recognised | PERSONAL | `DEFAULT` | 0.5 |

An OTP-driven result records `CONTENT`, not a reason of its own: the OTP *is* content, and `Reason` exists to tell the user which signal decided the category ("because the sender is in your contacts"), which is already true of `CONTENT`. The extracted code travels in `Classification.otp` regardless of which branch decided, so a `-T` bank message that carries a code still shows the copy chip.

Confidence is coarse on purpose — five values, not a computed score. Nothing in v1 reads it except the debug screen (docs/08), and inventing a precise-looking number from keyword counts would be false precision. Phase 2.4 can replace the content rows with a real score when there is a model to calibrate against.

## 4. Sender parsing (India DLT)

Since 6 May 2025 DLT platforms append a category suffix to every commercial header.

| Pattern | Regex (after uppercase + trim) | Example |
|---|---|---|
| Full DLT header | `^([A-Z]{2})-([A-Z0-9]{2,6})-([TSPG])$` | `AX-HDFCBK-T` |
| Header without suffix (older/roaming) | `^([A-Z]{2})-([A-Z0-9]{2,6})$` | `VM-AIRTEL` |
| Bare brand | `^[A-Z0-9]{3,9}$` with at least one letter | `HDFCBK` |
| Short code | `^[0-9]{3,6}$` | `56767` |
| Phone number | `^\+?[0-9][0-9 \-]{6,}$` | `+91 98765 43210` |

### 4.1 RBM agent addresses (ADR-0029)

| Pattern | Test | Example (invented) |
|---|---|---|
| Google RBM agent | exactly one `@`, a non-empty local part, and a host that **equals `rbm.goog`** (whole, case-insensitive) | `example_bank_ltd_ab12cd34_agent@rbm.goog` |

| The same agent, **encoded** (the thread's canonical address) | base32 (RFC 4648, case-insensitive, **unpadded**, canonical) of UTF-8 text which then passes **the same test above** | `mv4gc3lqnrsv6ytbnzvv63dumrpwcyrrgjrwimzul5qwozlooraheytnfztw633h` (the encoding of the invented address above) |

**The two forms are one sender (ADR-0030).** A message's own `addr` row holds the plain address; the thread's canonical address holds the encoded one, and the inbox row is named
from it. The encoded form is decoded and put through the host test and **nothing else decides it is an agent**: no length rule, no digit rule. The decode is total and canonical
(re-encoded it must give back the input; strict UTF-8), and every failure is "not an agent", the raw address shown. **`senderKey` and the block key are those of the decoded plain
address, whichever form arrived**, so a block or move from the inbox row is the key the label and notification paths look up (before this, they were two keys and a block from the
inbox matched no message).

**What the kind is, and what it is not.** `SenderKind.RBM_AGENT` is its own kind. It is **not** a DLT header and has no operator prefix, brand or DLT
category (all null), so nothing that reads a header's suffix can mistake it for one. It is a *business* sender, so the decision order
treats it like a header or short code with no suffix: OTP, then content scoring. It is tried **last**, after every shape above, so no address that
parsed before this kind existed parses differently (`x@notrbm.goog`, `x@rbm.goog.evil.example`, `x@evil.rbm.goog`, `a@b@rbm.goog` stay UNKNOWN).

**The key of the plain form does not change.** `senderKey` is the whole normalised address, as it was while an agent id was UNKNOWN, and the block key is `(OTHER, address)`,
so an override or block already stored against one still applies. (The encoded form's key moved to this one: ADR-0030.)

**The display name** (`ParsedSender.displayName`, null for every other kind and never blank) is read from the local part: a trailing
`_<id>_agent` is dropped, underscores become spaces, each word is capitalised (`example_bank_ltd_ab12cd34_agent` shows as *Example Bank Ltd*).
A saved contact's name still wins. **What this rests on: one observed id.** The host test is the domain and needs no observation; the suffix rule does.
It is deliberately narrow: the token must be six or more letters and digits **with at least one digit**, so a real trailing word (`_foodstuffs_agent`)
is not eaten; an agent whose id has no digit, or that follows another shape, is shown in full (*Example Bank Ltd Agent*), which is ugly and not wrong. If the strip
would leave nothing, nothing is dropped.

`senderKey` = the brand for headers (so `AX-HDFCBK-T` and `JD-HDFCBK-S` share overrides), otherwise the last 10 digits of a phone number.

Spoofing note: a lookalike header (`AX-HDFCBX-T`) still gets `-T`. In phase 5 the spam module will compare brands against a known-brand list; v1 does not try to detect spoofing.

## 5. OTP extraction

1. Body must contain a trigger word: `otp`, `one time password`, `verification code`, `security code`, `login code`, `passcode`, `pin`, `code` (case-insensitive, word boundary).
2. Candidates: standalone 4–8 digit numbers (not part of a longer alphanumeric token, not after `Rs`/`INR`/`₹`, not a 4-digit year in a date, not an account mask like `XX1234`).
3. Pick the candidate closest to the first trigger word.
4. Return `null` if no candidate.

Edge cases that must be in the test corpus: alphanumeric OTPs (`A1B2C3`, v1.1), two numbers in one message ("OTP 482913 for txn of Rs 1500"), OTP before the trigger ("482913 is your OTP"). Hindi and Hinglish bodies were listed here too; that requirement is withdrawn (§6.1, ADR-0040). Hindi is out of scope, and "aapka OTP 4821 hai" (TC-OTP-07) passes only because `OTP` is English, which is not coverage of Hinglish.

## 6. Content scoring (rules)

Two keyword lists (kept in `core:classifier/src/main/resources/keywords.json` so phase 4 can update them from the rule pack):

- **Promotional signals:** offer, sale, discount, `% off`, cashback, coupon, voucher, deal, hurry, limited period, last day, shop now, buy now, click, pre-approved, apply now, win, free, gift, exclusive, use code, a URL shortener, …
- **Transactional signals:** debited, credited, a/c, avl bal, txn, UPI, IMPS, NEFT, spent, refund, due date, bill, statement, EMI, PNR, booked, order, shipped, delivered, policy, premium, appointment, KYC, … plus `+2` when an amount (`Rs 1,500`) appears next to debited/credited/paid/due, and `+1` for a masked account (`XX1234`).

`keywords.json` splits the promotional side in two:

- **`promotionalStrong`** — words that on their own mark a message as marketing (`sale`, `% off`, `shop now`, `use code`, `pre-approved`, `recharge now`, …). Only these can move a `-S` service header into Promotional, because a service header is entitled to carry a bill, a reminder or an OTP and hiding one of those is the expensive mistake.
- **`promotional`** — weaker signals (`win`, `free`, `gift`, `click`, a URL shortener, …) that count towards the content score but never override a service header on their own.

  `recharge now` lives in the weak list deliberately. An operator's own "your plan expires, recharge now" is a service message, and treating the phrase as strong filed it as marketing — the user would miss their phone being cut off (TC-CL-21). A phrase that appears in both genuine notices and upsells is not a strong signal.

Both lists count equally in the content score; the split only gates the `-S` branch.

Scores count **distinct signals**, and the larger wins. A matched entry that is contained in a longer matched entry is the same signal seen twice, so only the longest form counts: "Exclusive offer" matches `offer`, `exclusive offer` and `exclusive` but scores 1, not 3. Counting the raw matches let one marketing phrase outscore a real transactional word and filed a bill as Promotional (TC-CL-19). For the same reason the two promotional lists are scored as one list, since a strong entry and a weak one often nest.

Weights are tuned against the labelled corpus, not by guessing (see §9).

### 6.1 Language: English only in v1

**The classifier reads English only** (the owner's decision, ADR-0040). The keyword lists, the OTP trigger words (§5) and the money verbs are English. Words in any other language or script carry no signal; English words inside such a message still count, which is all that happens with Hinglish. The sender rules of §3 apply whatever the language. ADR-0040 lists what this costs and what would reopen it.

## 7. Conversation category

Android threads by address, and Indian business senders almost never share a thread with people, so:

- A conversation's category = its **sender override** if set; otherwise the category of its **latest message**.
- Stored in `conversation_meta.category` and updated on every new message, so the inbox query does not need to scan messages. "Latest" is by the message's **date**, not by the order a message was written: a scan visits ids in order across two tables, so `conversation_meta.category_at` records the date the category came from and only a message not older than it moves it (ADR-0017).
- Group threads (several recipients) are always Personal. The override and the group rule are applied **when the inbox is read**, not written into the cache: an override is a fact about a sender, so moving one sender moves every thread it is alone in without a write to each, and undoing the move puts them back (step 2.2b, `ConversationCategory.categoryIn`). A conversation no label has reached yet is shown under Personal, never in a place that is not a tab (NFR-3).

## 8. ML fallback (phase 2b)

**Not part of v1** (ADR-0042): v1 ships on rules only.

Only used when rules are unsure: business sender, no DLT suffix, no OTP, and `|promo − txn| ≤ 1`.

| Item | Choice |
|---|---|
| Runtime | MediaPipe Tasks Text (`com.google.mediapipe:tasks-text`) running a LiteRT (`.tflite`) model; fallback option: plain LiteRT interpreter |
| Model | Start with MediaPipe Model Maker *average word embedding* classifier (small, ~1 MB, fast); try MobileBERT only if accuracy needs it |
| Training data | Naruto's own SMS export, anonymised by `tools/corpus` (numbers → `<NUM>`, names → `<NAME>`, amounts kept as `<AMT>`), labelled ~5,000. The summary in this row is deliberately loose — see **`tools/corpus/README.md`** for the real scheme, which keeps an OTP, a currency marker, a masked account and a sender's shape, because a blanket digit replacement would delete the very signals §6 scores on. |
| Output | 3 classes + confidence; used only if confidence ≥ 0.7, else rules result stands |
| Budget | < 50 ms per message, 200 ms hard timeout |
| Interface | `MlClassifierPort.classify(body): Pair<Category, Float>?` so tests use a fake |

`MlClassifierPort` is **not** written in phase 0. Phase 0.2 ships `Classifier.classify(input: SmsInput): Classification` with no ML seam at all: an interface with one implementation and no second caller is speculation, and the rules path has to stand on its own first. The port arrives in step 2.4 together with the model that needs it.

Training happens on a laptop (Python, Model Maker); only the `.tflite` file ships in the app. No message ever goes to a server for training.

Prior art for on-device SMS categorisation at this scale: *On-Device Information Extraction from SMS using Hybrid Hierarchical Classification* (Samsung R&D Bangalore, [arXiv:2002.02755](https://arxiv.org/abs/2002.02755)) — it reports that a sender-plus-keyword stage carries most of the accuracy and ML is worth adding only for the residue, which is the split in §3 and §8 here.

## 9. Measuring accuracy

- `core/classifier/src/test/resources/corpus/sample-anonymised.csv`: a *synthetic* corpus committed to the repo (no real data), columns `address,body,expected_category,expected_otp`. Every expectation is derived from the rules in this document, not from what the code currently returns, which is the only way a row can catch anything. Rows cover all four DLT suffixes, suffixless brands, short codes, phone numbers, OTPs in several phrasings, and a multi-line body.
  It lives in `core:classifier`'s own test resources, not in `core:testing`, because `core:testing` depends on `core:classifier` and the reverse dependency would be a cycle (docs/03 §1). The loader is `GoldenCorpus` in the same source set.
- Real labelled corpus stays **outside git** (e.g. `~/sms-corpus/labelled.csv`) and is passed to an accuracy test via a Gradle property: `./gradlew :core:classifier:accuracyTest -Pcorpus=~/sms-corpus/labelled.csv`.
- Report: overall accuracy, confusion matrix, per-reason breakdown, and the misclassified rows **by number** — the report prints counts, row numbers and sender *kinds* only, never a body, an address or an extracted code, because it is meant to be pasted into a pull request and an anonymised body is still derived from a real message (CLAUDE.md). You find a row by its number in your local corpus.
- The gate lives in one place, `Accuracy.RULES_ONLY_GATE`, so the number in this document and the number the build enforces cannot drift apart.
- `accuracyTest` is deliberately **not** part of `check`, and `test` excludes its class: without `-Pcorpus` it skips, and a permanent skip in the ordinary suite teaches people to ignore skips.
- What v1 must reach is `01-requirements.md` §6 criterion 2, and the build holds it as `Accuracy.RULES_ONLY_GATE`. The target with the model belongs to step 2.4 (`06-implementation-plan.md`, v1.1). The committed synthetic corpus must stay at 100 % (it is a regression suite).

## 10. Versioning

`const val CLASSIFIER_VERSION = 3` (3: a numeric sender's text is read when it is decisive, ADR-0039, which re-decides every Personal label made at 2; 2: RBM agent senders, ADR-0029; raising it makes every install re-scan once, because labels made at 1 put agents in Personal). Bump it whenever keywords, regexes, the decision order or the model change. Stored on every label so we can re-label only stale rows.
