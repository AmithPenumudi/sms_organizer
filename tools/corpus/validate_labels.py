#!/usr/bin/env python3
"""Check a labelled corpus CSV before it is fed to the accuracy test.

docs/06 step 0.3a ("CSV in a spreadsheet is fine" for labelling, so the only
helper worth writing is the one that catches a labelling mistake before it is
mistaken for a classifier bug).

    python3 tools/corpus/validate_labels.py ~/sms-corpus/labelled.csv

Exit code 0 = usable, 1 = problems listed, 2 = file unreadable.

It checks four things:

1. the columns from docs/05 section 9 are present;
2. every `expected_category` is one of the three in docs/05 section 1
   (blank is fine -- that row is simply not labelled yet);
3. an `expected_otp` really appears in its body and its row is Transactional,
   because docs/05 section 1 makes the OTP a flag *on* a Transactional
   message, so "PERSONAL + an OTP" cannot be a correct label;
4. no body still holds a 9+ digit run, which in an anonymised corpus is almost
   certainly a phone number the anonymiser missed.

Output is row numbers and counts only -- never a body, never a number
(CLAUDE.md), so the output of a run against the real corpus is safe to paste.
"""

from __future__ import annotations

import argparse
import csv
import re
import sys
from collections import Counter
from collections.abc import Iterable
from dataclasses import dataclass, field
from pathlib import Path

#: docs/05 section 1. The Kotlin `Category` enum lands with step 0.2; these are
#: the names the CSV uses and `accuracyTest` (step 0.3b) will parse.
CATEGORIES = ("PERSONAL", "TRANSACTIONAL", "PROMOTIONAL")

REQUIRED_COLUMNS = ("address", "body", "expected_category", "expected_otp")

#: An OTP is 4-8 digits (docs/05 section 5); a 9+ digit run that survived
#: anonymisation is a leak, not a label.
_LONG_RUN = re.compile(r"[0-9]{9,}")


@dataclass
class Report:
    problems: list[str] = field(default_factory=list)
    rows: int = 0
    labelled: int = 0
    unlabelled: int = 0
    with_otp: int = 0
    by_category: dict[str, int] = field(default_factory=dict)

    @property
    def ok(self) -> bool:
        return not self.problems

    def as_lines(self) -> list[str]:
        lines = [
            f"rows        : {self.rows}",
            f"labelled    : {self.labelled}",
            f"unlabelled  : {self.unlabelled}",
            f"with an OTP : {self.with_otp}",
        ]
        lines += [f"  {name:<14}: {count}" for name, count in sorted(self.by_category.items())]
        return lines


def validate(lines: Iterable[str]) -> Report:
    """Validate an already-open labelled CSV (any iterable of lines)."""
    report = Report()
    reader = csv.DictReader(lines)
    fieldnames = reader.fieldnames or []
    missing = [column for column in REQUIRED_COLUMNS if column not in fieldnames]
    if missing:
        report.problems.append(f"missing column(s): {', '.join(missing)} (docs/05 section 9)")
        return report

    counts: Counter[str] = Counter()
    # Row 1 is the header, so the first data row is row 2: the numbers match
    # what a spreadsheet shows, which is where the fix will be made.
    for number, row in enumerate(reader, start=2):
        report.rows += 1
        category = (row.get("expected_category") or "").strip().upper()
        otp = (row.get("expected_otp") or "").strip()
        body = row.get("body") or ""

        if not category:
            report.unlabelled += 1
        elif category not in CATEGORIES:
            report.problems.append(
                f"row {number}: expected_category {category!r} is not one of "
                f"{', '.join(CATEGORIES)}"
            )
        else:
            report.labelled += 1
            counts[category] += 1

        if otp:
            report.with_otp += 1
            if not otp.isdigit() or not 4 <= len(otp) <= 8:
                report.problems.append(
                    f"row {number}: expected_otp is not 4 to 8 digits (docs/05 section 5)"
                )
            elif otp not in body:
                report.problems.append(f"row {number}: expected_otp is not in the body")
            if category and category != "TRANSACTIONAL":
                report.problems.append(
                    f"row {number}: a row with an OTP must be TRANSACTIONAL (docs/05 section 1)"
                )

        if _LONG_RUN.search(body):
            report.problems.append(
                f"row {number}: body still holds a 9+ digit run; anonymisation missed it"
            )

    report.by_category = dict(counts)
    return report


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(description="Check a labelled corpus CSV.")
    parser.add_argument("csv_path", type=Path, help="labelled CSV")
    args = parser.parse_args(argv)

    try:
        # `utf-8-sig`: a spreadsheet's "CSV UTF-8" save starts the file with a byte-order mark, which would
        # otherwise glue itself to the first column name and report "missing column: address".
        with args.csv_path.expanduser().open(newline="", encoding="utf-8-sig") as handle:
            report = validate(handle)
    except OSError as exc:
        print(f"validate-labels: {exc}", file=sys.stderr)
        return 2

    for line in report.as_lines():
        print(line)
    for problem in report.problems:
        print(f"PROBLEM {problem}", file=sys.stderr)
    if report.problems:
        print(f"{len(report.problems)} problem(s)", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
