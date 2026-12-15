#!/usr/bin/env python3
"""Check docs/adr/README.md against the ADR files themselves.

Three things, because each has drifted or nearly drifted (ADR-0025 merged with no row in the
index, and two sessions reached for the same number):

* every `docs/adr/NNNN-*.md` has a row in the index, and every row names a file that exists;
* no number is used by two files;
* no number is skipped (the numbers run 0001 to the highest without a gap).

**The first three fail, always. A gap only warns**, because parallel branches each holding a
different number is the plan and not drift (0027 on one branch, 0028 on another), and **ADRs merge
out of order, so `main` carries a gap whenever a higher number lands first**; a duplicate is the case
that must stay red. `--strict` makes a gap fail too: it is for a person to run on purpose, and **no CI
job passes it**.

Standard library only. Exit code 0 = consistent, 1 = problems found. Run from the repository
root, or pass the root as an argument (to check another checkout).
"""

from __future__ import annotations

import re
import sys
from pathlib import Path

FILE = re.compile(r"^(\d{4})-.+\.md$")
ROW = re.compile(r"^\|\s*\[(\d{4})\]\(([^)]+\.md)\)")


def problems(root: Path) -> tuple[list[str], list[str]]:
    """The failures, and the gaps (which only fail under `--strict`)."""
    adr = root / "docs" / "adr"
    found: list[str] = []
    gaps: list[str] = []
    by_number: dict[str, list[str]] = {}
    for path in sorted(adr.glob("*.md")):
        match = FILE.match(path.name)
        if match:
            by_number.setdefault(match.group(1), []).append(path.name)

    indexed = {}
    for line in (adr / "README.md").read_text(encoding="utf-8").splitlines():
        match = ROW.match(line)
        if match:
            indexed[match.group(1)] = match.group(2)

    for number, names in sorted(by_number.items()):
        if len(names) > 1:
            found.append(f"number {number} is used by {len(names)} files: {', '.join(names)}")
        if number not in indexed:
            found.append(f"{names[0]} has no row in docs/adr/README.md")
    for number, name in sorted(indexed.items()):
        if not (adr / name).exists():
            found.append(f"the index row {number} names {name}, which does not exist")
    if by_number:
        highest = max(int(n) for n in by_number)
        for wanted in range(1, highest + 1):
            if f"{wanted:04d}" not in by_number:
                gaps.append(f"number {wanted:04d} is skipped (the highest is {highest:04d})")
    return found, gaps


def main() -> int:
    arguments = [a for a in sys.argv[1:] if a != "--strict"]
    strict = "--strict" in sys.argv[1:]
    root = Path(arguments[0]) if arguments else Path(".")
    found, gaps = problems(root)
    for line in found:
        print(f"ADR index: {line}")
    for line in gaps:
        print(f"ADR index: {'ERROR' if strict else 'warning'}: {line}")
    if not found and not gaps:
        print("ADR index OK")
    return 1 if found or (strict and gaps) else 0


if __name__ == "__main__":
    sys.exit(main())
