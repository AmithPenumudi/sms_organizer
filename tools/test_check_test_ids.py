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

    # ---- two catalogue rows, one id (step 2.45) ----

    DUP = DOC + "| TC-AAA-01 | the same id again, worded differently | ✓ |\n"

    def test_two_catalogue_rows_with_one_id_fail_and_name_the_id_and_the_lines(self):
        root = self.tree(self.DUP, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        run = self.run_check(root)
        self.assertEqual(run.returncode, 1, run.stdout)
        self.assertIn("TC-AAA-01 has 2 catalogue rows", run.stdout)
        self.assertIn("lines 5, 8", run.stdout)
        self.assertNotIn("TC-AAA-02 has", run.stdout)

    def test_a_duplicate_is_found_even_when_no_test_names_the_id(self):
        # The id is in docs only (a device row): still one id, one declared test.
        root = self.tree(DOC + "| TC-DEV-01 | again | device |\n", m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_the_same_id_in_a_table_that_only_refers_to_it_is_not_a_duplicate(self):
        # 13 ids on main have a second row like these; counting them would fire at once and be switched off.
        for header in ("| ID | Where it runs now | Test |", "| ID | Test | Module |", "| ID | What it asserts | How a wrong version fails it |",
                       "| Test | Step | Result |"):
            doc = DOC + f"\n{header}\n|---|---|---|\n| TC-AAA-01 | somewhere | something |\n"
            root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
            run = self.run_check(root)
            self.assertEqual(run.returncode, 0, header + run.stdout)

    def test_a_table_of_a_shape_nobody_named_counts_as_a_catalogue_so_its_duplicate_is_not_silent(self):
        doc = DOC + "\n| ID | A new column | Another |\n|---|---|---|\n| TC-AAA-01 | x | y |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_an_id_repeated_in_prose_headings_and_lists_is_not_a_row(self):
        doc = DOC + "\n### TC-AAA-01 in a heading\nTC-AAA-01 in a sentence, and `TC-AAA-01` again.\n- TC-AAA-01 in a list\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 0)

    def test_two_rows_in_two_different_catalogues_are_still_a_duplicate(self):
        doc = DOC + "\n| ID | Req | Input | Expectation | Auto |\n|---|---|---|---|---|\n| TC-AAA-01 | r | i | e | ✓ |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_two_kotlin_tests_sharing_one_id_are_deliberately_not_checked(self):
        # A decision (rule 11: not observed in this repository), pinned so that nobody adds the guard as a "fix".
        root = self.tree(m__src__test__A_kt="fun `TC-AAA-01 - one`() {}", m__src__test__B_kt="fun `TC-AAA-01 - two`() {}")
        self.assertEqual(self.run_check(root).returncode, 0)


    def test_a_combined_cell_names_every_id_in_it(self):
        # `TC-ROLE-02/03` in the status table: reading only the first id would lose the second without a word.
        doc = DOC + "\n| Test | Step | Result |\n|---|---|---|\n| TC-AAA-07/08 | 1.1 | passed |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-08 - only a combined cell names me`() {}")
        run = self.run_check(root)
        self.assertEqual(run.returncode, 0, run.stdout)

    def test_a_combined_catalogue_cell_counts_for_each_id_in_a_duplicate(self):
        doc = DOC + "| TC-AAA-01/02 | one row, two ids | ✓ |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-01 - ok`() {}")
        run = self.run_check(root)
        self.assertEqual(run.returncode, 1, run.stdout)
        self.assertIn("TC-AAA-01 has 2 catalogue rows", run.stdout)
        self.assertIn("TC-AAA-02 has 2 catalogue rows", run.stdout)

    def test_a_combined_catalogue_cell_on_its_own_is_read_faithfully_not_forbidden(self):
        # Not observed in this repository (rule 11): one row declaring two tests is a different fault from two rows sharing an id.
        doc = DOC + "| TC-BBB-01/02 | one row, two ids | ✓ |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-BBB-01 - a`() {}\nfun `TC-BBB-02 - b`() {}")
        self.assertEqual(self.run_check(root).returncode, 0)

    def test_a_row_whose_first_cell_is_bold_is_not_read_as_a_row(self):
        doc = DOC + "| **TC-AAA-09** a sentence-shaped first cell | `test` |\n"
        root = self.tree(doc, m__src__test__A_kt="fun `TC-AAA-09 - no catalogue row`() {}")
        self.assertEqual(self.run_check(root).returncode, 1)

    def test_the_repository_as_it_stands_passes(self):
        run = subprocess.run([sys.executable, "-I", str(CHECK)], capture_output=True, text=True)
        self.assertEqual(run.returncode, 0, run.stdout + run.stderr)


if __name__ == "__main__":
    unittest.main()
