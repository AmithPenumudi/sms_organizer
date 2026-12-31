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

Exit 0: every id has a row. 1: some do not (they are listed with the files that name them). 2: the search read nothing, which
is never a pass (a check that found no ids or no rows looked at the wrong place).
"""

import argparse
import re
import sys
from pathlib import Path

ID = re.compile(r"TC-[A-Z]+-\d+")
ROW = re.compile(r"^\|\s*(TC-[A-Z]+-\d+)\b", re.M)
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
    return set(ROW.findall((root / "docs" / "07-testing.md").read_text()))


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
    print(f"check-test-ids: {len(in_code)} ids in test code, {len(rows)} rows in docs/07, {len(missing)} without a row")
    for test_id in missing:
        print(f"  {test_id} has no row in docs/07 (named in: {', '.join(sorted(in_code[test_id]))})")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
