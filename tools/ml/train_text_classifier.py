#!/usr/bin/env python3
"""Train the on-device ML fallback classifier (docs/05 section 8, step 2.4).

    python train_text_classifier.py LABELLED.csv --out OUT_DIR

Input is the labelled corpus described in tools/corpus/README.md: columns
`address,body,expected_category,expected_otp`, `expected_category` one of
PERSONAL / TRANSACTIONAL / PROMOTIONAL. Output is `OUT_DIR/model.tflite`
(MediaPipe Model Maker, average word embedding, docs/05 section 8) and
`OUT_DIR/labels.txt` (the class order the model uses, one per line).

**This runs on the owner's machine, on the owner's labelled corpus.** The corpus
is derived from real messages and never enters this repository (CLAUDE.md,
tools/corpus/README.md). Nothing here uploads anything, and nothing here prints
a body, an address or a code: the output is counts, accuracy, and the path of
the model file (docs/05 section 9: a report is meant to be pasted into a pull
request).

Python 3.9-3.11 only: `mediapipe-model-maker` 0.2.1.4 pins TensorFlow 2.x and
its dependencies, which do not install on 3.12 or 3.13 (see requirements.txt).

The data preparation (`prepare`) is standard library only and has unit tests
(test_train_text_classifier.py); TensorFlow and Model Maker are imported only
when training starts, so those tests run anywhere.
"""

from __future__ import annotations

import argparse
import csv
import random
import sys
import tempfile
from collections import Counter
from dataclasses import dataclass
from pathlib import Path

CATEGORIES = ("PERSONAL", "PROMOTIONAL", "TRANSACTIONAL")
REQUIRED_COLUMNS = ("body", "expected_category")

#: A fixed seed, so the same corpus gives the same split and the number you
#: report can be reproduced.
SEED = 20260101

#: Fewer rows per class than this cannot be split into train, validation and
#: test with every class in each. Stops a run that would crash deep inside
#: TensorFlow with a message about shapes.
MIN_PER_CLASS = 3


class TrainError(Exception):
    """A problem with the input the user has to fix."""


@dataclass(frozen=True)
class Prepared:
    """The labelled rows, ready to split. `rows` are `(body, category)`."""

    rows: list[tuple[str, str]]
    skipped_unlabelled: int
    skipped_unknown_label: int
    skipped_empty_body: int

    def counts(self) -> Counter[str]:
        return Counter(category for _, category in self.rows)


def prepare(path: Path) -> Prepared:
    """Read a labelled corpus.

    `utf-8-sig`, because a spreadsheet's "CSV UTF-8" save starts the file with a
    byte-order mark that would otherwise become part of the first column name.
    A newline inside a body becomes a space: it is layout, not signal, and the
    embedding model reads tokens.
    """
    try:
        handle = path.open(newline="", encoding="utf-8-sig")
    except OSError as exc:
        raise TrainError(f"cannot read {path}: {exc}") from exc
    with handle:
        reader = csv.DictReader(handle)
        missing = [c for c in REQUIRED_COLUMNS if c not in (reader.fieldnames or [])]
        if missing:
            raise TrainError(f"{path} has no column(s): {', '.join(missing)} (docs/05 section 9)")
        rows: list[tuple[str, str]] = []
        unlabelled = unknown = empty = 0
        for record in reader:
            category = (record.get("expected_category") or "").strip().upper()
            body = " ".join((record.get("body") or "").split())
            if not category:
                unlabelled += 1
            elif category not in CATEGORIES:
                unknown += 1
            elif not body:
                empty += 1
            else:
                rows.append((body, category))
    return Prepared(rows, unlabelled, unknown, empty)


def split(rows: list[tuple[str, str]], seed: int = SEED) -> tuple[list, list, list]:
    """80 / 10 / 10 train / validation / test, **stratified**: every class is in every part.

    Stratified because a plain random split of a skewed corpus (promotions are
    most of an inbox) can leave a part with no row of a class, and the accuracy
    of that part then says nothing about it.
    """
    by_class: dict[str, list[tuple[str, str]]] = {}
    for row in rows:
        by_class.setdefault(row[1], []).append(row)
    rng = random.Random(seed)
    train: list[tuple[str, str]] = []
    validation: list[tuple[str, str]] = []
    test: list[tuple[str, str]] = []
    for category in sorted(by_class):
        group = sorted(by_class[category])
        rng.shuffle(group)
        n = len(group)
        n_test = max(1, round(n * 0.1))
        n_val = max(1, round(n * 0.1))
        test.extend(group[:n_test])
        validation.extend(group[n_test : n_test + n_val])
        train.extend(group[n_test + n_val :])
    for part in (train, validation, test):
        rng.shuffle(part)
    return train, validation, test


def check_trainable(prepared: Prepared) -> None:
    counts = prepared.counts()
    absent = [c for c in CATEGORIES if counts.get(c, 0) == 0]
    if absent:
        raise TrainError(f"no labelled row of class(es): {', '.join(absent)}")
    thin = [f"{c} ({counts[c]})" for c in CATEGORIES if counts[c] < MIN_PER_CLASS]
    if thin:
        raise TrainError(
            f"too few rows to split train/validation/test: {', '.join(thin)}; need at least {MIN_PER_CLASS} per class"
        )


def _write(rows: list[tuple[str, str]], path: Path) -> None:
    with path.open("w", newline="", encoding="utf-8") as handle:
        writer = csv.writer(handle)
        writer.writerow(("body", "label"))
        writer.writerows(rows)


def train(prepared: Prepared, out_dir: Path, epochs: int, batch_size: int) -> float:
    """Train, evaluate on the held-out test part, export. Returns test accuracy."""
    check_trainable(prepared)
    # Imported here: TensorFlow takes seconds to load and is not installed where
    # only `prepare` is being tested.
    from mediapipe_model_maker import text_classifier  # noqa: PLC0415

    train_rows, validation_rows, test_rows = split(prepared.rows)
    out_dir.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory() as scratch:
        parts = {}
        for name, rows in (("train", train_rows), ("validation", validation_rows), ("test", test_rows)):
            part_path = Path(scratch) / f"{name}.csv"
            _write(rows, part_path)
            parts[name] = text_classifier.Dataset.from_csv(
                filename=str(part_path),
                csv_params=text_classifier.CSVParams(text_column="body", label_column="label", delimiter=","),
            )
        options = text_classifier.TextClassifierOptions(
            supported_model=text_classifier.SupportedModels.AVERAGE_WORD_EMBEDDING_CLASSIFIER,
            hparams=text_classifier.AverageWordEmbeddingHParams(
                epochs=epochs, batch_size=batch_size, learning_rate=0.003, export_dir=str(out_dir)
            ),
        )
        model = text_classifier.TextClassifier.create(parts["train"], parts["validation"], options)
        # Model Maker returns the Keras metrics in the order its progress line prints them (observed on
        # mediapipe-model-maker 0.2.1.4: loss, accuracy, precision, recall); the first two are used.
        result = list(model.evaluate(parts["test"]))
        if len(result) < 2:
            raise TrainError(f"unexpected evaluate() result of length {len(result)}")
        loss, accuracy = result[0], result[1]
        model.export_model()
    (out_dir / "labels.txt").write_text("\n".join(sorted(CATEGORIES)) + "\n", encoding="utf-8")
    print(f"rows: train {len(train_rows)}, validation {len(validation_rows)}, test {len(test_rows)}")
    print(f"held-out test accuracy: {accuracy:.3f} (loss {loss:.3f})")
    return float(accuracy)


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__.split("\n\n")[0])
    parser.add_argument("corpus", type=Path, help="labelled CSV (tools/corpus/README.md)")
    parser.add_argument("--out", type=Path, required=True, help="directory for model.tflite")
    parser.add_argument("--epochs", type=int, default=20)
    parser.add_argument("--batch-size", type=int, default=32)
    parser.add_argument("--check-only", action="store_true", help="validate and count, train nothing")
    args = parser.parse_args(argv)
    try:
        prepared = prepare(args.corpus.expanduser())
        print(f"rows used: {len(prepared.rows)}")
        for category, count in sorted(prepared.counts().items()):
            print(f"  {category:<14}: {count}")
        print(
            f"skipped: {prepared.skipped_unlabelled} unlabelled, "
            f"{prepared.skipped_unknown_label} unknown label, {prepared.skipped_empty_body} empty body"
        )
        if args.check_only:
            check_trainable(prepared)
            print("trainable: yes")
            return 0
        train(prepared, args.out.expanduser(), args.epochs, args.batch_size)
    except TrainError as exc:
        print(f"train: {exc}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
