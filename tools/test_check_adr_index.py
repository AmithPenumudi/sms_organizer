#!/usr/bin/env python3
"""Tests for tools/check-adr-index.py: a synthetic docs/adr tree for each way an index can be wrong.

Standard library only; run with `python3 -I tools/test_check_adr_index.py`.
"""

from __future__ import annotations

import importlib.util
import sys
import tempfile
import unittest
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("check_adr_index", Path(__file__).with_name("check-adr-index.py"))
checker = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(checker)


def tree(files: list[str], rows: list[str]) -> Path:
    root = Path(tempfile.mkdtemp())
    adr = root / "docs" / "adr"
    adr.mkdir(parents=True)
    for name in files:
        (adr / name).write_text("# an ADR\n", encoding="utf-8")
    index = "# Architecture decision records\n\n| ADR | Decision | Status |\n|---|---|---|\n"
    index += "".join(f"| [{r[:4]}]({r}) | something | Accepted |\n" for r in rows)
    (adr / "README.md").write_text(index, encoding="utf-8")
    return root


class CheckAdrIndex(unittest.TestCase):
    def test_a_consistent_index_has_no_problems(self) -> None:
        names = ["0001-a.md", "0002-b.md", "0003-c.md"]
        self.assertEqual(checker.problems(tree(names, names)), ([], []))

    def test_an_adr_with_no_row_is_found(self) -> None:
        problems, _ = checker.problems(tree(["0001-a.md", "0002-b.md"], ["0001-a.md"]))
        self.assertEqual(len(problems), 1)
        self.assertIn("0002-b.md has no row", problems[0])

    def test_a_row_for_a_file_that_does_not_exist_is_found(self) -> None:
        problems, _ = checker.problems(tree(["0001-a.md"], ["0001-a.md", "0002-b.md"]))
        self.assertEqual(len(problems), 1)
        self.assertIn("does not exist", problems[0])

    def test_a_number_used_twice_is_found(self) -> None:
        names = ["0001-a.md", "0002-b.md", "0002-c.md"]
        problems, _ = checker.problems(tree(names, names))
        self.assertTrue(any("0002 is used by 2 files" in p for p in problems))

    def test_a_skipped_number_is_a_gap_and_not_a_failure(self) -> None:
        names = ["0001-a.md", "0003-c.md"]
        found, gaps = checker.problems(tree(names, names))
        self.assertEqual(found, [])
        self.assertEqual(len(gaps), 1)
        self.assertIn("0002 is skipped", gaps[0])

    def test_the_first_number_missing_is_a_gap(self) -> None:
        names = ["0002-b.md"]
        _, gaps = checker.problems(tree(names, names))
        self.assertTrue(any("0001 is skipped" in g for g in gaps))

    def test_a_gap_fails_the_run_only_under_strict(self) -> None:
        names = ["0001-a.md", "0003-c.md"]
        root = str(tree(names, names))
        old = sys.argv
        try:
            sys.argv = ["check-adr-index.py", root]
            self.assertEqual(checker.main(), 0)
            sys.argv = ["check-adr-index.py", root, "--strict"]
            self.assertEqual(checker.main(), 1)
        finally:
            sys.argv = old

    def test_a_duplicate_and_a_missing_row_fail_even_without_strict(self) -> None:
        root = str(tree(["0001-a.md", "0001-b.md"], ["0001-a.md"]))
        old = sys.argv
        try:
            sys.argv = ["check-adr-index.py", root]
            self.assertEqual(checker.main(), 1)
        finally:
            sys.argv = old

    def test_files_that_are_not_numbered_are_not_adrs(self) -> None:
        root = tree(["0001-a.md"], ["0001-a.md"])
        (root / "docs" / "adr" / "notes.md").write_text("not an ADR", encoding="utf-8")
        self.assertEqual(checker.problems(root), ([], []))


if __name__ == "__main__":
    unittest.main()
