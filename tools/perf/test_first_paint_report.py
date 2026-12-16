#!/usr/bin/env python3
"""Tests for first_paint_report.py, against logs it is handed rather than against an emulator.

The logs are fabricated, and say so: they model what the provider would return for a given inbox shape under two read paths,
one that returns every row of every blank thread (what the code does today, read not measured) and one that returns one row
per blank thread. What is tested is the report's reading, so that the report can be trusted to go red on the first and green on
the second, and to refuse to call an unmeasured run a pass. Run: python3 -I tools/perf/test_first_paint_report.py
"""

import re
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import first_paint_report as r  # noqa: E402

SMS_NEWEST = "thread_id IN (" + ",".join("?" * 3) + ")"


def fake_cell(threads, per_thread, blank_percent, rows_per_blank=None, status="PASS", drop_queries=False, contacts=None, cold=False, ms_scale=1):
    """A cell's log. rows_per_blank: rows each blank thread contributes to the 'newest' query (per_thread = today's shape)."""
    blank = threads * blank_percent // 100
    per = per_thread if rows_per_blank is None else rows_per_blank
    queries = [
        ("mms-sms/conversations", "null", threads),
        ("mms-sms/canonical-addresses", "null", threads),
        ("sms/", "read = ? AND type = ?", threads // 10),
        ("mms/", "read = ? AND msg_box = ?", 0),
    ]
    if blank:
        chunks = -(-blank // 500)
        for _ in range(chunks):
            queries.append(("sms/", SMS_NEWEST, min(blank, 500) * per))
            queries.append(("mms/", SMS_NEWEST, 0))
            queries.append(("sms/", "_id IN (?)", min(blank, 500)))
            queries.append(("mms/part", "mid IN (?)", 0))
    n_contacts = -(-threads // 4) if contacts is None else contacts
    queries += [("com.android.contacts/phone_lookup/x", "null", 0)] * n_contacts
    lines = [f"I/FIRSTPAINT( 1): cell=threads={threads} perThread={per_thread} blankPercent={blank_percent}" + (" cold=true" if cold else "")]
    lines.append(f"I/FIRSTPAINT( 1): seeded=threads={threads} rows={threads * per_thread} blankThreads={blank}")
    for key, base in (("end_to_end_first_emission", 900), ("repository_first_emission", 700), ("contact_lookups", 300)):
        lines.append(f"I/FIRSTPAINT( 1): EMULATOR_MS {key}={(base + threads + per_thread * 10) * ms_scale}")
    declared = len(queries) if not drop_queries else len(queries) + 1
    lines.append(f"I/FIRSTPAINT( 1): queries_total={declared}")
    for i, (uri, sel, rows) in enumerate(queries):
        lines.append(f"I/FIRSTPAINT( 1): query=i={i} uri={uri} argc=1 rows={rows} EMULATOR_MS=5 sel={sel}")
    return "\n".join(lines), status


def write(directory, cells):
    for n, (log, status) in enumerate(cells):
        (directory / f"cell-{n}.log").write_text(log)
        (directory / f"cell-{n}.status").write_text(status)


def cross(rows_per_blank=None, **kw):
    shapes = [(500, 1, 100), (500, 40, 100), (1000, 1, 100), (1000, 40, 100), (1000, 40, 0)]
    return [fake_cell(n, m, b, rows_per_blank, **kw) for n, m, b in shapes]


def run(cells, gate=False):
    with tempfile.TemporaryDirectory() as d:
        write(Path(d), cells)
        return r.render(r.load(Path(d)), gate)


class ReportTest(unittest.TestCase):
    def test_all_rows_of_a_blank_thread_is_red(self):
        text, code = run(cross())
        self.assertIn("P1 preview rows: RED", text)
        self.assertIn("**RED**", text)
        self.assertEqual(code, 0, "report only: red does not fail the run")

    def test_one_row_per_blank_thread_is_green(self):
        text, code = run(cross(rows_per_blank=1))
        self.assertIn("**GREEN**", text)
        self.assertNotIn("RED", text)
        self.assertEqual(code, 0)

    def test_gate_makes_red_fail_the_run(self):
        self.assertEqual(run(cross(), gate=True)[1], 1)
        self.assertEqual(run(cross(rows_per_blank=1), gate=True)[1], 0)

    def test_a_failed_cell_voids_the_run_and_is_never_green(self):
        cells = cross(rows_per_blank=1)
        cells[1] = fake_cell(500, 40, 100, 1, status="FAIL")
        text, code = run(cells)
        self.assertEqual(code, 2)
        self.assertIn("VOID", text)
        self.assertNotIn("GREEN", text)

    def test_a_log_missing_queries_voids_the_run(self):
        text, code = run([fake_cell(500, 1, 100, 1, drop_queries=True)])
        self.assertEqual(code, 2)
        self.assertIn("VOID", text)

    def test_no_cells_is_void(self):
        self.assertEqual(run([])[1], 2)

    def test_a_query_that_grows_with_threads_is_red(self):
        cells = cross(rows_per_blank=1)
        log, status = fake_cell(1000, 1, 100, 1)
        extra = "\n".join(
            f"I/FIRSTPAINT( 1): query=i={90 + i} uri=sms/ argc=1 rows=1 EMULATOR_MS=5 sel=body = ?" for i in range(20)
        )
        log = log.replace("queries_total=", "queries_total_old=") + "\n" + extra
        count = len([ln for ln in log.splitlines() if "query=i=" in ln])
        log += f"\nI/FIRSTPAINT( 1): queries_total={count}"
        cells[2] = (log, status)
        text, _ = run(cells)
        self.assertIn("P2 query count: RED", text)

    def test_contact_lookups_beyond_one_per_number_are_red(self):
        cells = cross(rows_per_blank=1)
        cells[0] = fake_cell(500, 1, 100, 1, contacts=500)
        text, _ = run(cells)
        self.assertIn("P3 contact lookups: RED", text)

    def test_preview_queries_with_no_blank_thread_are_red(self):
        log, status = fake_cell(1000, 40, 0)
        log = log.replace("blankPercent=0", "blankPercent=0")  # shape unchanged: blank is derived from the percent
        extra = "I/FIRSTPAINT( 1): query=i=99 uri=sms/ argc=1 rows=3 EMULATOR_MS=5 sel=thread_id IN (?)"
        log = log.replace("queries_total=", "queries_total_x=") + "\n" + extra
        n = len([ln for ln in log.splitlines() if "query=i=" in ln])
        log += f"\nI/FIRSTPAINT( 1): queries_total={n}"
        cells = cross(rows_per_blank=1)
        cells[4] = (log, status)
        text, _ = run(cells)
        self.assertIn("P4 control: RED", text)

    def test_the_report_never_prints_a_duration(self):
        for cells in (cross(), cross(rows_per_blank=1)):
            text, _ = run(cells)
            durations = re.findall(r"\b\d+(?:\.\d+)?\s*(?:ms|msec|milliseconds?|s|sec|secs|seconds?)\b", text)
            self.assertEqual(durations, [], "a bare duration reached the report")
            self.assertNotIn("EMULATOR_MS", text)
            self.assertIn("no figure here is a phone figure", text)

    def test_growth_is_printed_as_a_ratio_on_both_axes(self):
        text, _ = run(cross())
        self.assertRegex(text, r"threads 500 -> 1000 at 40 messages each.*preview rows x2\.00")
        self.assertRegex(text, r"messages per thread 1 -> 40 at 1000 threads.*preview rows x40\.00")

    def test_logcat_threadtime_lines_are_read_as_well_as_brief_ones(self):
        log, status = fake_cell(500, 1, 100, 1)
        threadtime = re.sub(r"I/FIRSTPAINT\( 1\):", "12-16 06:09:46.121 10424 10772 I FIRSTPAINT:", log)
        text, code = run([(threadtime, status)])
        self.assertEqual(code, 0)
        self.assertIn("measured", text)

    def test_axes_follow_the_cells_that_were_run_not_fixed_sizes(self):
        shapes = [(60, 1, 100), (60, 20, 100), (120, 1, 100), (120, 20, 100), (120, 20, 0)]
        text, _ = run([fake_cell(n, m, b) for n, m, b in shapes])
        self.assertRegex(text, r"threads 60 -> 120 at 20 messages each.*preview rows x2\.00")
        self.assertRegex(text, r"messages per thread 1 -> 20 at 120 threads.*preview rows x20\.00")

    def test_a_contacts_uri_is_a_contact_lookup_and_mms_sms_is_not_mms(self):
        self.assertEqual(r.Query("com.android.contacts/phone_lookup/x", 0, 1, "null").kind, "contact_lookup")
        self.assertEqual(r.Query("mms-sms/conversations", 5, 1, "null").kind, "conversation_list")
        self.assertEqual(r.Query("mms", 1, 1, "thread_id IN (?)").kind, "preview_newest_mms")
        self.assertEqual(r.Query("sms", 1, 1, "thread_id IN (?)").kind, "preview_newest_sms")

    def test_a_fresh_process_cell_is_kept_apart_from_the_axes_and_compared_with_its_twin(self):
        # The cold cell is listed FIRST and is three times slower than its seeded twin: if it stood in for the twin the ratio
        # would read x1.00, and if it joined the axes they would no longer be the seeded cells' own.
        cells = [fake_cell(1000, 40, 100, 1, cold=True, ms_scale=3)] + cross(rows_per_blank=1)
        text, code = run(cells)
        self.assertEqual(code, 0)
        self.assertIn("(fresh process)", text)
        self.assertRegex(text, r"read in a fresh process against the seeded run: end-to-end first emission x3\.00")
        self.assertRegex(text, r"threads 500 -> 1000 at 40 messages each.*end-to-end first emission x1\.\d\d")

    def test_the_whole_emission_is_compared_with_the_repository_read_in_the_same_cell(self):
        text, _ = run([fake_cell(500, 1, 100, 1)])
        # fake_cell: end-to-end 901+500+10 = 1411 against repository 701+500+10 = 1211 -> a ratio, never the two figures.
        self.assertRegex(text, r"500 x 1, 100% blank: the app's whole first emission against the repository's own read in the same process: x1\.17")

    def test_ratio_is_the_only_way_a_duration_is_formatted(self):
        self.assertEqual(r.ratio(2000, 1000), "x2.00")
        self.assertEqual(r.ratio(5, 0), "n/a")


if __name__ == "__main__":
    unittest.main()
