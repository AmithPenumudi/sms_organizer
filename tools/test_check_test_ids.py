#!/usr/bin/env python3
"""Tests for tools/check-test-ids.py: a synthetic tree for each way an id can be in code and have no row (step 2.38).

Standard library only; run with `python3 -I tools/test_check_test_ids.py`. Every id here is invented.
"""

import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

CHECK = Path(__file__).resolve().parent / "check-test-ids.py"

DOC = """# Testing

| ID | Case | v1 |
|---|---|---|
| TC-AAA-01 | has a row | ✓ |
| TC-AAA-02 | has a row | ✓ |
| TC-DEV-01 | a device row that no test names | device |
"""


class CheckTestIds(unittest.TestCase):
    def tree(self, doc: str = DOC, **files: str) -> Path:
        root = Path(tempfile.mkdtemp())
        (root / "docs").mkdir()
        (root / "docs" / "07-testing.md").write_text(doc)
        for relative, text in files.items():
            name = relative.replace("__", "/")
            path = root / (name[:-3] + ".kt" if name.endswith("_kt") else name)
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_text(text)
        return root

    def run_check(self, root: Path) -> subprocess.CompletedProcess:
        return subprocess.run([sys.executable, "-I", str(CHECK), "--root", str(root)], capture_output=True, text=True)

    def test_an_id_with_a_row_passes(self):
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - works`() {}")
        run = self.run_check(root)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)
        self.assertIn("0 without a row", run.stdout)

    def test_an_id_in_code_with_no_row_fails_and_names_the_id_and_the_file(self):
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}\nfun `TC-AAA-09 - no row`() {}")
        run = self.run_check(root)
        self.assertEqual(run.returncode, 1, run.stdout)
        self.assertIn("TC-AAA-09 has no row", run.stdout)
        self.assertIn("A.kt", run.stdout)
        self.assertNotIn("TC-AAA-01 has no row", run.stdout)

    def test_a_mention_in_prose_is_not_a_row(self):
        # The case that started this step: a note about an id in the document is not what the id checks.
        root = self.tree(DOC + "\nTC-AAA-09 is mentioned here in a sentence, which is not a row.\n",
                         m__src__test__A_kt="fun `TC-AAA-09 - no row`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_an_id_that_lives_in_the_document_alone_is_fine(self):
        # One direction only: device rows and later-release tests are legitimate. TC-DEV-01 has a row and no test.
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 0)

    def test_an_instrumented_test_counts_as_test_code(self):
        root = self.tree(m__src__androidTest__B_kt="fun `TC-AAA-09 - on a device`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_an_id_in_main_source_is_not_test_code(self):
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}", m__src__main__C_kt="// TC-AAA-09 in a comment")
        self.assertEqual(self.run_check(root).returncode, 0)

    def test_a_build_directory_is_not_read(self):
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}", m__build__src__test__G_kt="// TC-AAA-09 generated")
        self.assertEqual(self.run_check(root).returncode, 0)

    def test_a_search_that_read_no_ids_or_no_rows_is_not_a_pass(self):
        self.assertEqual(self.run_check(self.tree()).returncode, 2)  # no test code at all
        root = self.tree("# nothing here\n", m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 2)  # no rows at all

    def test_the_repository_as_it_stands_passes(self):
        run = subprocess.run([sys.executable, "-I", str(CHECK)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)


if __name__ == "__main__":
    unittest.main()
