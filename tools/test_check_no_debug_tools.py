#!/usr/bin/env python3
"""Tests for check-no-debug-tools.py: the cases where it must fail, the cases where it must pass, and the one where it must not
pretend to have looked. Run with: python3 -I tools/test_check_no_debug_tools.py"""

import importlib.util
import tempfile
import unittest
import zipfile
from pathlib import Path

SPEC = importlib.util.spec_from_file_location("check", Path(__file__).with_name("check-no-debug-tools.py"))
check = importlib.util.module_from_spec(SPEC)
SPEC.loader.exec_module(check)

CLEAN_DEX = b"dex\n035\x00 some strings Lapp/smsorganizer/MainActivity; SmsOrganizerApp"


def apk(directory: Path, name: str = "app.apk", dex: bytes = CLEAN_DEX, manifest: bytes = b"<manifest/>", extra=None) -> Path:
    path = directory / name
    with zipfile.ZipFile(path, "w") as archive:
        archive.writestr("AndroidManifest.xml", manifest)
        archive.writestr("classes.dex", dex)
        for entry, data in (extra or {}).items():
            archive.writestr(entry, data)
    return path


class CheckNoDebugTools(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)

    def tearDown(self):
        self.tmp.cleanup()

    def run_check(self, *argv) -> int:
        return check.main([str(a) for a in argv])

    def test_a_clean_apk_passes(self):
        self.assertEqual(self.run_check(apk(self.dir)), 0)

    def test_the_log_tag_in_the_dex_fails(self):
        self.assertEqual(self.run_check(apk(self.dir, dex=CLEAN_DEX + b"SmsOrg/SimulateIncoming")), 1)

    def test_the_stage_timing_tag_in_the_dex_fails(self):
        self.assertEqual(self.run_check(apk(self.dir, dex=CLEAN_DEX + b"SmsOrg/Perf")), 1)

    def test_the_stage_timing_tag_in_utf16_fails(self):
        self.assertEqual(self.run_check(apk(self.dir, dex=CLEAN_DEX + "SmsOrg/Perf".encode("utf-16-le"))), 1)

    def test_the_class_name_in_the_dex_fails(self):
        self.assertEqual(self.run_check(apk(self.dir, dex=CLEAN_DEX + b"Lapp/smsorganizer/debug/SimulateIncomingSms;")), 1)

    def test_the_pdu_builder_name_fails(self):
        self.assertEqual(self.run_check(apk(self.dir, dex=CLEAN_DEX + b"SmsDeliverPdu")), 1)

    def test_a_marker_in_a_second_dex_fails(self):
        path = apk(self.dir, extra={"classes2.dex": b"SmsOrg/SimulateIncoming"})
        self.assertEqual(self.run_check(path), 1)

    def test_a_marker_in_the_manifest_fails_in_either_encoding(self):
        for encoded in (b"SimulateIncomingSms", "SimulateIncomingSms".encode("utf-16-le")):
            self.assertEqual(self.run_check(apk(self.dir, manifest=b"<m>" + encoded + b"</m>")), 1)

    def test_a_marker_outside_the_dex_and_manifest_is_not_looked_for(self):
        # A resource or an asset that merely mentions the name is not the injector.
        self.assertEqual(self.run_check(apk(self.dir, extra={"assets/notes.txt": b"SimulateIncomingSms"})), 0)

    def test_a_directory_is_searched_for_apks(self):
        apk(self.dir, name="a.apk")
        apk(self.dir, name="b.apk", dex=CLEAN_DEX + b"SmsOrg/SimulateIncoming")
        self.assertEqual(self.run_check(self.dir), 1)

    def test_apks_in_a_subdirectory_are_found(self):
        nested = self.dir / "outputs" / "benchmark"
        nested.mkdir(parents=True)
        apk(nested, dex=CLEAN_DEX + b"SmsOrg/SimulateIncoming")
        self.assertEqual(self.run_check(self.dir), 1)

    # The checker must not report a pass for a check that looked at nothing.
    def test_no_apk_is_exit_two_not_a_pass(self):
        self.assertEqual(self.run_check(self.dir), 2)
        self.assertEqual(self.run_check(self.dir / "missing"), 2)

    def test_an_apk_with_nothing_to_look_in_is_exit_two(self):
        path = self.dir / "empty.apk"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("res/raw/x", b"SmsOrg/SimulateIncoming")
        self.assertEqual(self.run_check(path), 2)

    def test_an_apk_with_a_manifest_but_no_dex_is_exit_two(self):
        path = self.dir / "nodex.apk"
        with zipfile.ZipFile(path, "w") as archive:
            archive.writestr("AndroidManifest.xml", b"<manifest/>")
        self.assertEqual(self.run_check(path), 2)

    def test_a_file_that_is_not_a_zip_is_exit_two(self):
        path = self.dir / "bad.apk"
        path.write_bytes(b"not a zip")
        self.assertEqual(self.run_check(path), 2)

    def test_no_arguments_is_exit_two(self):
        self.assertEqual(self.run_check(), 2)

    # --expect-present proves the check can SEE: it is the red half of a red/green record.
    def test_expect_present_passes_only_when_a_marker_is_there(self):
        leaky = apk(self.dir, name="leaky.apk", dex=CLEAN_DEX + b"SmsOrg/SimulateIncoming")
        clean = apk(self.dir, name="clean.apk")
        self.assertEqual(self.run_check("--expect-present", leaky), 0)
        self.assertEqual(self.run_check("--expect-present", clean), 1)


if __name__ == "__main__":
    unittest.main()
