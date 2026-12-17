#!/usr/bin/env python3
"""Tests for the data-preparation half of train_text_classifier.py (no TensorFlow needed).

    python3 -I tools/ml/test_train_text_classifier.py

Every message here is invented. Training itself is exercised by hand (docs/07 section 3, TC-ML-*).
"""

from __future__ import annotations

import contextlib
import io
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import train_text_classifier as t  # noqa: E402

HEADER = "address,body,expected_category,expected_otp\r\n"


def write(directory: str, text: str, *, bom: bool = False) -> Path:
    path = Path(directory) / "labelled.csv"
    path.write_bytes((b"\xef\xbb\xbf" if bom else b"") + text.encode("utf-8"))
    return path


def rows(per_class: int) -> list[tuple[str, str]]:
    return [(f"{c.lower()} message number {i}", c) for c in t.CATEGORIES for i in range(per_class)]


class PrepareTest(unittest.TestCase):
    def setUp(self) -> None:
        self.dir = tempfile.TemporaryDirectory()
        self.addCleanup(self.dir.cleanup)

    def test_a_byte_order_mark_does_not_hide_the_first_column(self) -> None:
        # A spreadsheet's "CSV UTF-8" save writes one; the column is still found.
        path = write(self.dir.name, HEADER + "AX-X,hello there,PERSONAL,\r\n", bom=True)
        self.assertEqual(t.prepare(path).rows, [("hello there", "PERSONAL")])

    def test_a_byte_order_mark_does_not_hide_a_first_column_that_is_read(self) -> None:
        # Only a column this script reads can be damaged by the mark, so put one first (a spreadsheet user can
        # drag columns); `address` first, as documented, would not show it.
        path = write(self.dir.name, "body,expected_category\r\nhello there,PERSONAL\r\n", bom=True)
        self.assertEqual(t.prepare(path).rows, [("hello there", "PERSONAL")])

    def test_crlf_and_a_newline_inside_a_quoted_body(self) -> None:
        path = write(self.dir.name, HEADER + 'AX-X,"line one\r\nline two",PROMOTIONAL,\r\n')
        self.assertEqual(t.prepare(path).rows, [("line one line two", "PROMOTIONAL")])

    def test_devanagari_survives(self) -> None:
        path = write(self.dir.name, HEADER + "VM-X,आपका बिल बकाया है,TRANSACTIONAL,\r\n")
        self.assertEqual(t.prepare(path).rows, [("आपका बिल बकाया है", "TRANSACTIONAL")])

    def test_a_label_is_case_insensitive_and_trimmed(self) -> None:
        path = write(self.dir.name, HEADER + "AX-X,hello,  personal ,\r\n")
        self.assertEqual(t.prepare(path).rows, [("hello", "PERSONAL")])

    def test_unlabelled_unknown_and_empty_rows_are_counted_and_not_used(self) -> None:
        text = (
            HEADER
            + "A,one,,\r\n"  # unlabelled
            + "A,two,SPAM,\r\n"  # not one of the three
            + "A,   ,PERSONAL,\r\n"  # nothing to read
            + "A,four,PERSONAL,\r\n"
        )
        prepared = t.prepare(write(self.dir.name, text))
        self.assertEqual(
            (prepared.rows, prepared.skipped_unlabelled, prepared.skipped_unknown_label, prepared.skipped_empty_body),
            ([("four", "PERSONAL")], 1, 1, 1),
        )

    def test_a_missing_column_is_named(self) -> None:
        path = write(self.dir.name, "address,body\r\nA,b\r\n")
        with self.assertRaisesRegex(t.TrainError, "expected_category"):
            t.prepare(path)

    def test_a_missing_file_is_a_train_error_not_a_traceback(self) -> None:
        with self.assertRaises(t.TrainError):
            t.prepare(Path(self.dir.name) / "nope.csv")


class SplitTest(unittest.TestCase):
    def test_every_class_is_in_every_part(self) -> None:
        for part in t.split(rows(10)):
            self.assertEqual({c for _, c in part}, set(t.CATEGORIES))

    def test_nothing_is_lost_or_duplicated(self) -> None:
        everything = rows(10)
        train, validation, test = t.split(everything)
        self.assertEqual(sorted(train + validation + test), sorted(everything))

    def test_the_same_corpus_splits_the_same_way(self) -> None:
        self.assertEqual(t.split(rows(10)), t.split(rows(10)))

    def test_a_small_class_still_has_a_row_in_every_part(self) -> None:
        # Three rows: 10 % rounds to 0 for validation and for test, and a part with no row of a class says nothing
        # about it.
        train, validation, test = t.split(rows(3))
        for part in (train, validation, test):
            self.assertEqual(sorted(c for _, c in part), sorted(t.CATEGORIES))

    def test_a_skewed_corpus_still_has_every_class_in_every_part(self) -> None:
        # Promotions are most of an inbox. Pooled and shuffled, a 10 % part is a handful of rows and can miss a class.
        skewed = [(f"promo {i}", "PROMOTIONAL") for i in range(80)]
        skewed += [(f"personal {i}", "PERSONAL") for i in range(5)] + [(f"txn {i}", "TRANSACTIONAL") for i in range(5)]
        for part in t.split(skewed):
            self.assertEqual({c for _, c in part}, set(t.CATEGORIES))

    def test_the_split_is_80_10_10_of_each_class(self) -> None:
        train, validation, test = t.split(rows(10))
        self.assertEqual((len(train), len(validation), len(test)), (24, 3, 3))

    def test_a_different_seed_gives_a_different_split(self) -> None:
        self.assertNotEqual(t.split(rows(10), seed=1), t.split(rows(10), seed=2))


class TrainableTest(unittest.TestCase):
    def prepared(self, data: list[tuple[str, str]]) -> t.Prepared:
        return t.Prepared(data, 0, 0, 0)

    def test_a_class_with_no_rows_is_refused_and_named(self) -> None:
        data = [r for r in rows(5) if r[1] != "PROMOTIONAL"]
        with self.assertRaisesRegex(t.TrainError, "PROMOTIONAL"):
            t.check_trainable(self.prepared(data))

    def test_the_minimum_per_class_is_accepted_and_one_fewer_is_not(self) -> None:
        t.check_trainable(self.prepared(rows(t.MIN_PER_CLASS)))
        with self.assertRaisesRegex(t.TrainError, "too few"):
            t.check_trainable(self.prepared(rows(t.MIN_PER_CLASS - 1)))


class OutputTest(unittest.TestCase):
    def test_the_report_carries_counts_and_never_a_body(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            secret = "zxqvunmarkerword"
            text = HEADER + "".join(f"A,{secret} {i},{c},\r\n" for c in t.CATEGORIES for i in range(4))
            path = write(directory, text)
            out = io.StringIO()
            with contextlib.redirect_stdout(out):
                code = t.main([str(path), "--out", directory, "--check-only"])
        self.assertEqual(code, 0)
        self.assertNotIn(secret, out.getvalue())
        self.assertIn("trainable: yes", out.getvalue())

    def test_a_refusal_is_exit_1_with_a_message(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            path = write(directory, HEADER + "A,only one,PERSONAL,\r\n")
            err = io.StringIO()
            with contextlib.redirect_stderr(err), contextlib.redirect_stdout(io.StringIO()):
                code = t.main([str(path), "--out", directory, "--check-only"])
        self.assertEqual(code, 1)
        self.assertIn("no labelled row", err.getvalue())


if __name__ == "__main__":
    unittest.main()
