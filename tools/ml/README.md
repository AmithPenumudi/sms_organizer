# tools/ml — training the ML fallback classifier on your own messages

Step **2.4** of `docs/06-implementation-plan.md`; the design is `docs/05-classification.md` §8.
This directory is the **laptop half**: it turns your labelled corpus into a `.tflite` file. The app half
(the `ml` module, `MlClassifierPort`, the size gate) is **not written** and waits for a model to put behind
it (docs/05 §8: no port without a model).

> **Your messages never leave your machine, and nothing here uploads anything.** The export, the anonymised
> CSV and the labelled CSV stay in `~/sms-corpus/` (outside this repository, `.gitignore` is only a second line
> of defence). What comes back to us is **one `model.tflite` file and the numbers the script prints** — counts
> and an accuracy figure, never a message, a number or a code.

> **What was and was not run.** The Python scripts and the training were run on Linux, on invented data. **The PowerShell
> lines, the `adb` step and the Excel import instructions were not run**: there is no Windows machine, phone or Excel
> where this was written. If a line does not work as written, that is a finding to report, not a mistake of yours.

## What you need

- Windows with **Python 3.11** (3.9–3.11 only: Model Maker does not install on 3.12 or 3.13). `py -3.11 --version`
  tells you; if it fails, install 3.11 from python.org first.
- About **3 GB of disk** for the training environment (it installs TensorFlow) and a few minutes the first time.
- Your phone connected by USB with file transfer on.
- This repository checked out, and Java for Gradle (the same as for building the app).

## The walkthrough

PowerShell, from the repository root. `~` is expanded by these scripts themselves, so `~/sms-corpus/...` works.

1. **Export your SMS.** On the phone, in *SMS Backup & Restore*, back up **SMS only** to the phone's storage. Copy
   the XML to the laptop:
   copy it to the laptop in File Explorer (the app shows where it saved the file; `adb pull <that path> ~/sms-corpus/`
   also works), and name the file `~/sms-corpus/backup.xml`.
2. **List the names to hide**, one per line, in `~/sms-corpus/names.txt`: your own name and the people you text.
   (Names in the export's own contact field are hidden automatically; this file is for names *inside* messages.)
3. **Anonymise.** `py -3 tools/corpus/anonymise.py ~/sms-corpus/backup.xml -o ~/sms-corpus/to-label.csv --names ~/sms-corpus/names.txt`
   It prints counts only. MMS and messages you sent are dropped.
4. **Read the CSV before anything else.** Open it in Notepad or VS Code (not Excel yet) and skim it. Anonymising
   is best-effort; a name or an address that survived is cheap to fix now and not later.
5. **Label it.** Fill the `expected_category` column with `PERSONAL`, `TRANSACTIONAL` or `PROMOTIONAL` for
   every row you want used (about 5,000 is the target in docs/05 §8; fewer works, with a worse model).
   Use a spreadsheet **imported with *Data → From Text/CSV*, File Origin *65001: UTF-8*, and the
   `expected_otp` column as *Text***: double-clicking the file can show Hindi and `₹` as garbage in Excel
   (usual Excel behaviour for a file with no byte-order mark; not observed by us). Save as *CSV UTF-8* to
   `~/sms-corpus/labelled.csv`. Keep this file; it is your only copy of the labelling work.
6. **Check the labels.** `py -3 tools/corpus/validate_labels.py ~/sms-corpus/labelled.csv` — exit code 0 means
   no problems; otherwise it names the row numbers.
7. **See what the rules alone score.** `.\gradlew.bat :core:classifier:accuracyTest -Pcorpus=~/sms-corpus/labelled.csv`
   Write down the **accuracy and the misclassified row *numbers*** (it prints no text). This is the baseline the
   model has to beat, and the rows it lists are the ones to look at in your own file.
8. **Make the training environment once.**
   `py -3.11 -m venv ~/sms-corpus/ml-venv` then
   `~/sms-corpus/ml-venv/Scripts/pip install -r tools/ml/requirements.txt`.
9. **Train.** `~/sms-corpus/ml-venv/Scripts/python tools/ml/train_text_classifier.py ~/sms-corpus/labelled.csv --out ~/sms-corpus/model`
   First run `--check-only` if you want it to count your rows and refuse early. It prints how many rows it
   used, the split, and a **held-out test accuracy**, and writes `~/sms-corpus/model/model.tflite`.
10. **Send back** the `model.tflite`, the step 7 accuracy, and the step 9 lines. **Not** the CSVs.

If a step fails, send the last few lines of its output: they contain no message text.

## What the number does not tell you

- The held-out accuracy is the **model alone, over all three classes, on a random 10 % of your rows**. The
  gate in docs/06 §2.4 (rules **+** ML ≥ 95 %) is about the combined classifier, which exists only once the
  app half does; this number can look good and the combined figure still miss.
- The app would consult the model only for the rows the rules are unsure about (docs/05 §8: business sender, no
  DLT suffix, no OTP, `|promo − txn| ≤ 1`), but this script trains on **all** your labelled rows. Whether to
  train on that residue only is a decision for when the Kotlin side can say which rows they are.
- **An eight-digit sender such as `51234567` never reaches content scoring** (`SenderParser` calls it a phone
  number, and `Classifier` answers `PERSONAL` for a phone number before it looks at the text), so the model
  would not move those rows as the design stands. See the step 2.4 report; it is a decision for the owner.
- The tokenizer inside the model splits on `[^\w']+`. Whether Devanagari words (which contain combining marks)
  survive that intact is **not checked**; it is one thing to look at in the first real model.
