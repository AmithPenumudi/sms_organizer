#!/usr/bin/env python3
"""Turns the cells written by tools/perf/first-paint.sh into counts, growth and a verdict (docs/07 §3.23, TC-PERF-03/04).

REPORT ONLY unless --gate is passed. Exit codes: 0 = a verdict was reached (green or red) and nothing is gated; 1 = red under
--gate; 2 = VOID, which is not a pass: a cell did not measure, or there was nothing to read.

Two kinds of number, kept apart on purpose:
  * COUNTS (queries issued, rows returned by each kind of query) do not depend on the host. They are what is checked.
  * DURATIONS come from a software-rendered emulator. They pass through ratio() and nowhere else, so this report cannot
    print one as a figure: a growth ratio between two cells of one run is the only thing it can say about time, and no
    figure here is a phone figure (docs/07 §5). The raw milliseconds stay in the cells' own logs under EMULATOR_MS.

Everything read here is a count, a template or a duration: the test logs no body and no address (CLAUDE.md).
"""

from __future__ import annotations

import math
import re
import sys
from dataclasses import dataclass, field
from pathlib import Path

PREVIEW_CHUNK = 500  # TelephonySmsDataSource.PREVIEW_CHUNK
NUMERIC_EVERY = 4  # the seeding makes one thread in four a phone number (a contact lookup each)
CONTACTS_AUTHORITY = "com.android.contacts"

# `adb logcat -s FIRSTPAINT:I` prints threadtime ("... I FIRSTPAINT: k=v"); the brief form ("I/FIRSTPAINT( 12): k=v") is read too.
_LINE = re.compile(r"FIRSTPAINT(?:\(\s*\d+\))?:\s*(.*)$")
_QUERY = re.compile(r"uri=(\S+) argc=(\d+) rows=(\d+) EMULATOR_MS=(\d+) sel=(.*)$")


@dataclass
class Query:
    uri: str
    rows: int
    ms: int
    selection: str

    @property
    def authority(self) -> str:
        return self.uri.split("/")[0]

    @property
    def kind(self) -> str:
        if self.authority == CONTACTS_AUTHORITY:
            return "contact_lookup"
        if "canonical-addresses" in self.uri:
            return "canonical_addresses"
        if "part" in self.uri:
            return "preview_parts"
        if "thread_id IN (" in self.selection:
            return "preview_newest_" + ("sms" if self.authority == "sms" else "mms")
        if "_id IN (" in self.selection:
            return "preview_bodies"
        if "read = ?" in self.selection or "read=?" in self.selection:
            return "unread_" + ("sms" if self.authority == "sms" else "mms")
        if "conversations" in self.uri:
            return "conversation_list"
        return "other"


@dataclass
class Cell:
    threads: int = 0
    per_thread: int = 0
    blank_percent: int = 0
    seeded_threads: int = 0
    seeded_rows: int = 0
    seeded_blank: int = 0
    status: str = "missing"
    cold: bool = False
    ms: dict[str, int] = field(default_factory=dict)
    queries: list[Query] = field(default_factory=list)
    declared_queries: int | None = None

    @property
    def blank(self) -> int:
        return self.threads * self.blank_percent // 100

    def count(self, *kinds: str) -> int:
        return sum(1 for q in self.queries if q.kind in kinds)

    def rows(self, *kinds: str) -> int:
        return sum(q.rows for q in self.queries if q.kind in kinds)

    @property
    def non_contact_queries(self) -> int:
        return sum(1 for q in self.queries if q.kind != "contact_lookup")

    @property
    def preview_rows(self) -> int:
        return self.rows("preview_newest_sms", "preview_newest_mms")

    @property
    def measured(self) -> bool:
        """True only for a cell whose test passed and whose log is whole: never a green zero."""
        return (
            self.status == "PASS"
            and self.threads > 0
            and self.declared_queries is not None
            and self.declared_queries == len(self.queries)
            and len(self.queries) > 0
        )


def parse_cell(log: str, status: str) -> Cell:
    cell = Cell(status=status.strip().split()[0] if status.strip() else "missing")
    for raw in log.splitlines():
        m = _LINE.search(raw)
        if not m:
            continue
        body = m.group(1)
        if body.startswith("cell="):
            for k, v in re.findall(r"(\w+)=(\d+)", body):
                if k == "threads":
                    cell.threads = int(v)
                elif k == "perThread":
                    cell.per_thread = int(v)
                elif k == "blankPercent":
                    cell.blank_percent = int(v)
            cell.cold = "cold=true" in body
        elif body.startswith("seeded="):
            for k, v in re.findall(r"(\w+)=(\d+)", body):
                if k == "threads":
                    cell.seeded_threads = int(v)
                elif k == "rows":
                    cell.seeded_rows = int(v)
                elif k == "blankThreads":
                    cell.seeded_blank = int(v)
        elif body.startswith("queries_total="):
            cell.declared_queries = int(body.split("=", 1)[1])
        elif body.startswith("query="):
            q = _QUERY.search(body)
            if q:
                cell.queries.append(Query(q.group(1), int(q.group(3)), int(q.group(4)), q.group(5)))
        elif body.startswith("EMULATOR_MS "):
            key, _, value = body[len("EMULATOR_MS ") :].partition("=")
            if value.isdigit():
                cell.ms[key] = int(value)
    return cell


def load(directory: Path) -> list[Cell]:
    cells = []
    for log in sorted(directory.glob("cell-*.log")):
        status_file = log.with_suffix(".status")
        status = status_file.read_text() if status_file.exists() else "missing"
        cells.append(parse_cell(log.read_text(errors="replace"), status))
    return cells


def ratio(after: int | float, before: int | float) -> str:
    """The ONLY way a duration (or any growth) is printed: how many times larger, never how long."""
    if not before:
        return "n/a"
    return f"x{after / before:.2f}"


def find(cells: list[Cell], threads: int, per_thread: int, blank_percent: int) -> Cell | None:
    for c in cells:
        if (c.threads, c.per_thread, c.blank_percent) == (threads, per_thread, blank_percent) and c.measured and not c.cold:
            return c
    return None


@dataclass
class Check:
    name: str
    red: list[str] = field(default_factory=list)
    detail: str = ""

    @property
    def verdict(self) -> str:
        return "RED" if self.red else "GREEN"


def checks(cells: list[Cell]) -> list[Check]:
    rows = Check(
        "P1 preview rows",
        detail="rows returned by the two newest-per-thread queries must not exceed one per blank thread, per table",
    )
    queries = Check(
        "P2 query count",
        detail=f"queries other than contact lookups must stay within 4 + 4 per {PREVIEW_CHUNK} blank threads",
    )
    contacts = Check(
        "P3 contact lookups",
        detail="at most one lookup per phone-number thread (the others are digit-free headers and cost none)",
    )
    control = Check("P4 control", detail="a cell with no blank snippet must issue no preview query at all")
    for c in cells:
        if not c.measured:
            continue
        tag = f"{c.threads}x{c.per_thread}@{c.blank_percent}%"
        for kind in ("preview_newest_sms", "preview_newest_mms"):
            got = c.rows(kind)
            if got > c.blank:
                rows.red.append(f"{tag}: {kind} returned {got} rows for {c.blank} blank threads")
        bound = 4 + 4 * math.ceil(c.blank / PREVIEW_CHUNK) if c.blank else 4
        if c.non_contact_queries > bound:
            queries.red.append(f"{tag}: {c.non_contact_queries} queries, bound {bound}")
        numeric = math.ceil(c.threads / NUMERIC_EVERY)
        if c.count("contact_lookup") > numeric:
            contacts.red.append(f"{tag}: {c.count('contact_lookup')} lookups for {numeric} phone-number threads")
        if c.blank == 0 and c.count("preview_newest_sms", "preview_newest_mms", "preview_bodies", "preview_parts"):
            control.red.append(f"{tag}: preview queries issued with no blank snippet")
    return [rows, queries, contacts, control]


def growth_lines(cells: list[Cell]) -> list[str]:
    """Two axes, taken from whatever the run measured: threads at the largest messages-per-thread, and messages per thread at
    the largest thread count, both with every thread blank; then blank against not blank. Cells are compared only with each
    other, in one run."""
    out = []
    measured = [c for c in cells if c.measured]
    full = [c for c in measured if c.blank_percent == 100 and not c.cold]
    ns = sorted({c.threads for c in full})
    ms = sorted({c.per_thread for c in full})

    def axis(label: str, small: Cell | None, large: Cell | None) -> None:
        if small is None or large is None:
            out.append(f"- {label}: not computed, a cell is missing or did not measure")
            return
        parts = [
            f"preview rows {ratio(large.preview_rows, small.preview_rows)}",
            f"queries {ratio(len(large.queries), len(small.queries))}",
            f"end-to-end first emission {ratio(large.ms.get('end_to_end_first_emission', 0), small.ms.get('end_to_end_first_emission', 0))}",
            f"repository first emission {ratio(large.ms.get('repository_first_emission', 0), small.ms.get('repository_first_emission', 0))}",
            f"contact lookups {ratio(large.ms.get('contact_lookups', 0), small.ms.get('contact_lookups', 0))}",
        ]
        out.append(f"- {label}: " + ", ".join(parts))

    if len(ns) >= 2 and ms:
        n0, n1, m = ns[0], ns[-1], ms[-1]
        axis(f"threads {n0} -> {n1} at {m} messages each, all blank", find(cells, n0, m, 100), find(cells, n1, m, 100))
        if ms[0] != m:
            axis(f"threads {n0} -> {n1} at {ms[0]} message each, all blank", find(cells, n0, ms[0], 100), find(cells, n1, ms[0], 100))
    else:
        out.append("- threads axis: not computed, fewer than two thread counts measured")
    if len(ms) >= 2 and ns:
        n, m0, m1 = ns[-1], ms[0], ms[-1]
        axis(f"messages per thread {m0} -> {m1} at {n} threads, all blank", find(cells, n, m0, 100), find(cells, n, m1, 100))
        if ns[0] != n:
            axis(f"messages per thread {m0} -> {m1} at {ns[0]} threads, all blank", find(cells, ns[0], m0, 100), find(cells, ns[0], m1, 100))
    else:
        out.append("- messages axis: not computed, fewer than two messages-per-thread values measured")
    control = [c for c in measured if c.blank_percent == 0 and not c.cold]
    if control and ns and ms:
        c0 = control[-1]
        axis(f"blank 0% -> 100% at {c0.threads} threads x {c0.per_thread} messages", c0, find(cells, c0.threads, c0.per_thread, 100))
    for c in measured:
        tag = f"{c.threads} x {c.per_thread}, {c.blank_percent}% blank" + (", fresh process" if c.cold else "")
        out.append(
            f"- {tag}: the app's whole first emission against the repository's own read in the same process: "
            f"{ratio(c.ms.get('end_to_end_first_emission', 0), c.ms.get('repository_first_emission', 0))}"
        )
    for cold in (c for c in measured if c.cold):
        warm = find(cells, cold.threads, cold.per_thread, cold.blank_percent)
        if warm is None:
            out.append(f"- cold process, {cold.threads} x {cold.per_thread}: no warm cell of the same shape to compare with")
            continue
        out.append(
            f"- the same {cold.threads} x {cold.per_thread} inbox read in a fresh process against the seeded run: end-to-end first "
            f"emission {ratio(cold.ms.get('end_to_end_first_emission', 0), warm.ms.get('end_to_end_first_emission', 0))}, "
            f"repository first emission {ratio(cold.ms.get('repository_first_emission', 0), warm.ms.get('repository_first_emission', 0))}"
        )
    return out


def render(cells: list[Cell], gate: bool = False) -> tuple[str, int]:
    lines = [
        "# Inbox first-emission cost (TC-PERF-03, TC-PERF-04)",
        "",
        "**Report only.** Counts below do not depend on the host. Durations appear only as growth ratios between cells of one",
        "run, taken on a software-rendered emulator (no KVM): **no figure here is a phone figure**, and none is printed.",
        "",
    ]
    bad = [c for c in cells if not c.measured]
    lines += [
        "## Cells",
        "",
        "| threads x per thread, blank | status | queries | rows returned | preview rows | contact lookups |",
        "|---|---|---|---|---|---|",
    ]
    for c in cells:
        tag = f"{c.threads} x {c.per_thread}, {c.blank_percent}%" + (" (fresh process)" if c.cold else "")
        if not c.measured:
            lines.append(f"| {tag} | **VOID** ({c.status}) | | | | |")
            continue
        lines.append(
            f"| {tag} | measured | {len(c.queries)} | {sum(q.rows for q in c.queries)} | {c.preview_rows} "
            f"| {c.count('contact_lookup')} |"
        )
    if not cells:
        lines.append("| (no cells found) | **VOID** | | | | |")
    lines.append("")

    if not cells or bad:
        lines += [
            "## Verdict",
            "",
            "**VOID.** At least one cell did not measure (the test failed, the seeding fell short, or the log is incomplete).",
            "A void run is never read as a pass.",
        ]
        return "\n".join(lines) + "\n", 2

    results = checks(cells)
    lines += ["## Checks (TC-PERF-03, counts)", ""]
    for r in results:
        lines.append(f"- **{r.name}: {r.verdict}** -- {r.detail}")
        for item in r.red:
            lines.append(f"    - {item}")
    lines += ["", "## Growth (TC-PERF-04, ratios only)", ""] + growth_lines(cells) + [""]
    red = [r for r in results if r.red]
    lines += [
        "## Verdict",
        "",
        f"**{'RED' if red else 'GREEN'}**: {len(red)} of {len(results)} checks red. "
        + ("Nothing is gated; this job reports." if not gate else "Gating."),
    ]
    code = 1 if (gate and red) else 0
    return "\n".join(lines) + "\n", code


def main(argv: list[str]) -> int:
    gate = "--gate" in argv
    paths = [a for a in argv[1:] if not a.startswith("--")]
    if len(paths) != 1:
        print("usage: first_paint_report.py [--gate] <directory of cell-*.log>", file=sys.stderr)
        return 2
    text, code = render(load(Path(paths[0])), gate)
    sys.stdout.write(text)
    return code


if __name__ == "__main__":
    sys.exit(main(sys.argv))
