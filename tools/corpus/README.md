# tools/corpus — turning an SMS export into a labelled corpus

Step **0.3a** of `docs/06-implementation-plan.md`. The scheme is `docs/05-classification.md`
§8; the CSV columns are §9.

> **Real SMS never enters this repository.** Not the export, not the anonymised CSV, not
> the labelled corpus. They live on Naruto's machine (`~/sms-corpus/`), are passed to the
> accuracy test by path, and `.gitignore` blocks the obvious filenames as a second line of
> defence — not as permission to put them in the tree. The only corpus in git is the small
> *synthetic* one at `core/classifier/src/test/resources/corpus/sample-anonymised.csv` (docs/05 §9).

Python 3.11+ (3.13 in CI), standard library only. Nothing to install.

## The workflow

1. **Export.** In SMS Backup & Restore (or similar), back up *SMS only* to local storage
   and copy the XML to your laptop, e.g. `~/sms-corpus/backup.xml`.

2. **List the names to redact.** One per line; your own name and the contacts you text:

   ```
   # ~/sms-corpus/names.txt
   Naruto
   Priya Sharma
   ```

   Names found in the export's own `contact_name` attribute are redacted automatically,
   so this file is for names that appear *inside* message bodies.

3. **Anonymise.**

   ```sh
   python3 tools/corpus/anonymise.py ~/sms-corpus/backup.xml \
       -o ~/sms-corpus/to-label.csv --names ~/sms-corpus/names.txt
   ```

   It prints counts only — never a body, never a number (CLAUDE.md).

4. **Read the CSV.** Skim it before anything else touches it. Anonymisation is
   best-effort (see below) and this is the one step where a leak is still cheap to fix.

5. **Label.** Open it in a spreadsheet and fill `expected_category` with `PERSONAL`,
   `TRANSACTIONAL` or `PROMOTIONAL` (docs/05 §1). Two things to watch:

   - Import `expected_otp` **as text**, or the spreadsheet will turn a code into a number.
     (Substituted codes never start with `0` so the usual damage cannot happen, but
     "text" is still the right import type.)
   - `expected_otp` arrives **pre-filled with a draft** and is *not* ground truth: it
     comes from a regex in `anonymise.py`, not from `OtpExtractor`. A message like
     "order 123456 shipped, track code XYZ" gets a false draft. Correct or clear it.

6. **Check the labels** before using them as an oracle:

   ```sh
   python3 tools/corpus/validate_labels.py ~/sms-corpus/labelled.csv
   ```

   It reports missing columns, categories outside the three, an `expected_otp` that is not
   in its body, an OTP on a non-Transactional row (docs/05 §1 makes the OTP a flag *on* a
   Transactional message), and a body that still holds a 9+ digit run — that last one is a
   phone number the anonymiser missed. Output is row numbers and counts, so it is safe to
   paste anywhere. Exit code 1 means there are problems.

7. **Measure.** From the repository root:

   ```sh
   ./gradlew :core:classifier:accuracyTest -Pcorpus=~/sms-corpus/labelled.csv
   ```

   (`gradlew.bat` on Windows. A leading `~/` is expanded by the test itself.) It prints overall accuracy, a
   confusion matrix and the misclassified rows **by row number** — never a body, an address or a code — and fails
   below the gate in docs/05 §9. It reads the file as it is: a byte-order mark and Windows line endings are fine.

## On Windows

The commands above are written for a shell like bash. On Windows (PowerShell or cmd):

- Use `py -3` or `python` where this says `python3`; `python3` is usually not on the path.
- PowerShell and cmd do **not** expand `~` for a program. The scripts here expand a leading `~` themselves, so
  `~/sms-corpus/backup.xml` works; a full path such as `C:\Users\you\sms-corpus\backup.xml` works too.
- **Opening the anonymised CSV in Excel by double-click reads it as the local code page**, not UTF-8, so Devanagari
  and `₹` can show as garbage — **this is Excel's usual behaviour for a CSV with no byte-order mark, and was not
  observed here (no Excel in the build container)**. If it happens, do not save over the file: use *Data → From
  Text/CSV*, set *File Origin* to *65001: Unicode (UTF-8)*, and import `expected_otp` as **Text**. LibreOffice and
  Google Sheets ask for the encoding on import.
- If you save the labelled sheet as *CSV UTF-8*, Excel prepends a byte-order mark. `validate_labels.py`, the
  accuracy test and the training script (`tools/ml`) all accept it. (`validate_labels.py` did not until this was
  fixed: it reported the misleading "missing column(s): address".)

## What gets replaced, and why not everything

A blanket "every digit run becomes `<NUM>`" is wrong, because the corpus has to stay
*useful* to the classifier while carrying no personal data. Three shapes are signal that
docs/05 §6 scores on, so they are preserved in a shape that is no longer personal:

| In the export | In the corpus | Why |
|---|---|---|
| `Rs.1,499.00`, `INR 2500`, `₹2,00,000`, `849/-` | `Rs.<AMT>`, `INR <AMT>`, `₹<AMT>`, `<AMT>/-` | docs/05 §6 scores +2 for an amount next to debited/credited/due. The currency marker stays so that signal survives; docs/05 §8 fixes the token as `<AMT>`. |
| `XX4471`, `****4471`, `ending 4471` | `XX<NUM>`, `****<NUM>`, `ending <NUM>` | §6 scores +1 for a masked account. The mask is the signal, the digits are not. |
| `482913` next to "OTP" | another 6-digit run | See below. |
| `9876543210`, `02-12-2026`, `50%` | `<NUM>`, `<NUM>-<NUM>-<NUM>`, `<NUM>%` | Nothing is lost: `% off` and the words around a date are the signal, not the digits. |
| `Dear Rohit,`, a known name | `Dear <NAME>,` | `Dear Customer` and other generic addressees stay — that *is* weak signal. |
| `AX-HDFCBK-T`, `VM-AIRTEL`, `56767` | unchanged | A DLT header identifies a business, not a person, and it is the strongest signal the classifier has (docs/05 §3, §4). Replacing it would make the corpus worthless. |
| `+91 98765 43210` as the sender | `+91 50522 63430` | A sender has to stay phone-*shaped* or `SenderParser` stops recognising it as a phone number at all (docs/05 §4). The substitution is per-number, so one friend keeps one fake number across the whole corpus and threads do not scatter. |
| a message you sent (`type="2"`) | dropped | Your own outgoing messages are the most private part of the export and the classifier never sees an outgoing message. |
| an MMS, an empty body, an empty address | dropped, counted | v1 classifies SMS (docs/06 1.5 is where MMS arrives). |

### The OTP decision

If every digit run became `<NUM>`, `expected_otp` could not be labelled and `OtpExtractor`
would have nothing to find — the corpus would be useless for exactly the test cases
docs/05 §5 says must be in it. The three options were:

1. **Keep the real code.** Rejected: it puts real message content in the corpus for no
   benefit, and "it expires in ten minutes" is not a reason to keep it.
2. **`<NUM>` and label the OTP in a separate column only.** Rejected: the body fed to the
   classifier would no longer contain an OTP at all, so every OTP test case would measure
   the wrong thing.
3. **Replace the code with a different run of digits of the same length** — chosen. The
   body still reads like an OTP message, the extractor has a 4–8 digit run to find next to
   the trigger word, and the run that was substituted is written into `expected_otp` as a
   draft label. No real code reaches the corpus.

The substitution is `sha256`-derived and deterministic, so re-running the anonymiser on
the same export produces byte-identical output and labels made against an earlier run
stay valid.

Which run is the OTP is decided by the rules in docs/05 §5 (trigger word; standalone 4–8
digits; not after `Rs`/`INR`/`₹`; not a masked-account tail; not a year in a date; nearest
to the first trigger word). Covered edge cases, all with tests: the OTP before the trigger
word, an amount in the same message, Hinglish and Devanagari bodies, a message with no
trigger word at all.

## What this does not protect against

Say it plainly, because the output is only as safe as the assumptions:

- **The digit substitution is deterministic and the salt is in the source.** Anyone holding
  the corpus can brute-force a 6-digit code back. That is why the real corpus stays off
  git and off any server; the substitution exists so no real code is sitting in the file
  verbatim, not to make the corpus publishable.
- **Name redaction is a word list plus a greeting pattern.** A name nobody listed, in the
  middle of a sentence, survives. Step 4 of the workflow is the mitigation.
- **Free text is free text.** An address, an email, a URL path or an account nickname can
  identify a person and no regex here will catch it.
- A DOCTYPE in the input is refused rather than parsed, so a hand-edited export cannot
  turn into an entity-expansion bomb; but the export is still assumed to be your own file.

## Tests

```sh
python3 -I tools/corpus/test_anonymise.py          # about a second
python3 -I -m unittest discover -s tools/corpus    # same, via discovery
```

They run in the `lint` job of `.github/workflows/ci.yml`. Every SMS in them is invented:
there is no real message, number or name anywhere in this repository.
