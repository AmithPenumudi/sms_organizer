#!/usr/bin/env python3
"""A `TC-` id that test code names must have a ROW in docs/07 (step 2.38).

    check-test-ids.py [--root DIR]

One direction only. Ids that live in docs/07 alone are legitimate (device rows, tests scheduled for a later release), so
the reverse is NOT checked and must not be: it would be wrong and noisy. What this catches is the id that lives in code alone,
which is how two tests nearly shared one id: a family's ceiling was read from the document, where it stopped one short of the
test code.

"Test code" is every Kotlin file under a `src/test/` or `src/androidTest/` directory. "A row" is a Markdown table row whose first
cell is the id: a mention in prose is not a row, because prose is where a reservation or a warning about an id is written, and
the id still has nothing to say about what the test checks.

A second check on the same document (step 2.45): **two catalogue rows must not carry one id.** Two rows, one id happened twice in
one afternoon, and the check above passed both (it asks only whether a row exists). A *catalogue* row is a row of a table that
DECLARES tests (`| ID | Case | ... |` and the other catalogue shapes). The same id legitimately appears again in tables that only
REFER to a declared test (`| ID | Where it runs now | Test |`, `| ID | Test | Module |`, `| ID | What it asserts | ... |`, and the
`| Test | Step | Result |` status table): 13 ids on `main` do, so counting every row would fire at once and be switched off. Those
four shapes are named in REFERENCE_TABLES; **any other table shape counts as a catalogue**, so a new shape that holds a duplicate is
reported (and then named here, if it really only refers) instead of being silently skipped. Ids in prose, headings and mutant lists are
not rows at all.

**Not checked, on purpose (rule 11):** two Kotlin tests sharing one id. It is the same class of fault, but it has not been observed
in this repository, and a guard for a fault nobody has seen is rejected. This is a decision, not an oversight: do not add it here
without naming the instance.

Exit 0: every id has a row and none has two catalogue rows. 1: some do not (they are listed with the files that name them), or some
id has two catalogue rows (listed with the lines). 2: the search read nothing, which is never a pass (a check that found no ids or
no rows looked at the wrong place).
"""

import argparse
import re
import sys
from pathlib import Path

ID = re.compile(r"TC-[A-Z]+-\d+")
# The first cell of a row: an id, and optionally further numbers of the same family after slashes (`TC-ROLE-02/03`, as the status
# table writes two tests that share a result). A combined cell NAMES EVERY id in it: reading only the first would lose a row
# without a word, which is the quiet loss this checker exists to stop. One such cell exists on `main` (a status row); a combined cell
# in a catalogue table would declare several tests in one row, which is a different fault from two rows sharing an id and has not
# been observed here, so it is read faithfully and not forbidden (rule 11). A first cell wrapped in bold (`| **TC-UC-08** ...`, five
# today, in tables whose first cell is a sentence) is not an id cell and is not read as a row. That is safe only because no id is declared ONLY in a bold cell today (the three
# ids that have one, TC-UC-08, TC-UC-09 and TC-DB-02, also have a plain catalogue row); if that stops being true, this note is how to notice.
ROW = re.compile(r"^\|\s*(TC-[A-Z]+-\d+(?:/\d+)*)(?!\w)", re.M)


def ids_of_cell(cell: str) -> list[str]:
    """`TC-ROLE-02/03` -> [`TC-ROLE-02`, `TC-ROLE-03`]; a bare id -> itself."""
    first, *rest = cell.split("/")
    family = first.rsplit("-", 1)[0]
    return [first] + [f"{family}-{number}" for number in rest]
# The first two header cells (lower case) of the tables that only REFER to a test declared elsewhere. See the docstring.
REFERENCE_TABLES = {("id", "where it runs now"), ("id", "test"), ("id", "what it asserts"), ("test", "step")}
TEST_DIRS = ("/src/test/", "/src/androidTest/")
SKIP_PARTS = {"build", ".git", ".gradle"}


def ids_in_test_code(root: Path) -> dict[str, set[str]]:
    found: dict[str, set[str]] = {}
    for path in root.rglob("*.kt"):
        if SKIP_PARTS & set(path.relative_to(root).parts):
            continue
        posix = "/" + path.relative_to(root).as_posix()
        if not any(marker in posix for marker in TEST_DIRS):
            continue
        for test_id in ID.findall(path.read_text(errors="ignore")):
            found.setdefault(test_id, set()).add(path.name)
    return found


def rows_in_docs(root: Path) -> set[str]:
    return {test_id for cell in ROW.findall((root / "docs" / "07-testing.md").read_text()) for test_id in ids_of_cell(cell)}


def catalogue_rows(root: Path) -> dict[str, list[int]]:
    """Each id to the 1-based lines of its catalogue rows: rows of tables that are not REFERENCE_TABLES."""
    lines = (root / "docs" / "07-testing.md").read_text().split("\n")
    found: dict[str, list[int]] = {}
    for index, line in enumerate(lines):
        match = ROW.match(line)
        if not match:
            continue
        top = index
        while top > 0 and lines[top - 1].startswith("|"):
            top -= 1
        cells = [cell.strip().lower() for cell in lines[top].strip().strip("|").split("|")]
        if tuple(cells[:2]) in REFERENCE_TABLES:
            continue
        for test_id in ids_of_cell(match.group(1)):
            found.setdefault(test_id, []).append(index + 1)
    return found


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--root", default=str(Path(__file__).resolve().parent.parent))
    root = Path(parser.parse_args().root)
    in_code = ids_in_test_code(root)
    rows = rows_in_docs(root)
    if not in_code or not rows:
        print(f"check-test-ids: NOT A PASS: read {len(in_code)} ids from test code and {len(rows)} rows from docs/07", file=sys.stderr)
        return 2
    missing = sorted(set(in_code) - rows)
    duplicated = {test_id: at for test_id, at in sorted(catalogue_rows(root).items()) if len(at) > 1}
    print(f"check-test-ids: {len(in_code)} ids in test code, {len(rows)} rows in docs/07, {len(missing)} without a row, "
          f"{len(duplicated)} with two catalogue rows")
    for test_id in missing:
        print(f"  {test_id} has no row in docs/07 (named in: {', '.join(sorted(in_code[test_id]))})")
    for test_id, at in duplicated.items():
        print(f"  {test_id} has {len(at)} catalogue rows in docs/07 (lines {', '.join(map(str, at))}): one id, one test")
    return 1 if missing or duplicated else 0


if __name__ == "__main__":
    sys.exit(main())
