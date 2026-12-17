#!/usr/bin/env python3
"""Tests for the corpus tools (docs/06 step 0.3a, docs/05 sections 8 and 9).

Standard-library `unittest` only, on purpose: CI must run these with a bare
python3 and no `pip install` (the CI image set up in step 0.1 has no Python
packages, and adding one would make the corpus tools harder to run than the
Gradle build).

Every SMS body in here is INVENTED. No real message, number or name ever
enters the repo (docs/10 section 2.8, CLAUDE.md).

Run:  python3 -I tools/corpus/test_anonymise.py
"""

from __future__ import annotations

import csv
import io
import os
import re
import sys
import tempfile
import tracemalloc
import unittest
from unittest import mock
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import anonymise  # noqa: E402  (the path shim above has to run first)
import validate_labels  # noqa: E402

DIGIT_RUN = re.compile(r"[0-9]+")


def body_of(text: str, **kwargs: object) -> str:
    """Anonymise `text` and return only the body."""
    return anonymise.anonymise_body(text, **kwargs).body


def otp_of(text: str, **kwargs: object) -> str | None:
    return anonymise.anonymise_body(text, **kwargs).otp


# --- building a synthetic export ----------------------------------------------


def export_xml(messages: list[dict[str, str]], extra: str = "") -> str:
    """Build an SMS Backup & Restore style export from synthetic messages."""
    rows = []
    for message in messages:
        attrs = {
            "protocol": "0",
            "address": message["address"],
            "date": "1764000000000",
            "type": message.get("type", "1"),
            "subject": "null",
            "body": message["body"],
            "toa": "null",
            "sc_toa": "null",
            "service_center": "null",
            "read": "1",
            "status": "-1",
            "locked": "0",
            "date_sent": "0",
            "sub_id": "1",
            "readable_date": "24 Nov 2026 10:30:00",
            "contact_name": message.get("contact_name", "(Unknown)"),
        }
        pairs = " ".join(f'{key}="{_xml_attr(value)}"' for key, value in attrs.items())
        rows.append(f"  <{message.get('tag', 'sms')} {pairs} />")
    joined = "\n".join(rows)
    return (
        '<?xml version="1.0" encoding="UTF-8" standalone="yes" ?>\n'
        f'{extra}<smses count="{len(messages)}">\n{joined}\n</smses>\n'
    )


def _xml_attr(value: str) -> str:
    return (
        value.replace("&", "&amp;")
        .replace('"', "&quot;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\n", "&#10;")
    )


class ExportCase(unittest.TestCase):
    """Base class: a temp dir plus a helper that runs the whole pipeline."""

    def setUp(self) -> None:
        self._tmp = tempfile.TemporaryDirectory()
        self.tmp = Path(self._tmp.name)
        self.addCleanup(self._tmp.cleanup)

    def assert_nothing_written(self, out: Path) -> None:
        """No CSV and no half-written part file left behind."""
        self.assertFalse(out.exists())
        leftovers = [path.name for path in self.tmp.iterdir() if path.name.startswith(out.name)]
        self.assertEqual([], leftovers)

    def run_export(
        self, xml: str, **kwargs: object
    ) -> tuple[list[dict[str, str]], anonymise.Summary]:
        source = self.tmp / "export.xml"
        out = self.tmp / "labelling.csv"
        source.write_text(xml, encoding="utf-8")
        summary = anonymise.anonymise_export(source, out, **kwargs)
        with out.open(newline="", encoding="utf-8") as handle:
            rows = list(csv.DictReader(handle))
        return rows, summary


# --- phone numbers, amounts, masks --------------------------------------------


class BodyDigitsTest(unittest.TestCase):
    def test_phone_number_in_body_becomes_num(self) -> None:
        out = body_of("Your rider will call 98765 43210 shortly")
        self.assertNotIn("98765", out)
        self.assertNotIn("43210", out)
        self.assertIn("<NUM>", out)
        self.assertIn("rider will call", out)

    def test_amount_becomes_amt_and_keeps_its_currency_marker(self) -> None:
        # docs/05 section 8: amounts stay as a token because the classifier
        # scores on "amount present" (section 6: +2 next to debited/credited).
        out = body_of("Rs.1,499.00 debited from a/c")
        self.assertIn("Rs.<AMT>", out)
        self.assertNotIn("1,499", out)

    def test_amount_written_with_inr_or_the_rupee_sign(self) -> None:
        self.assertIn("INR <AMT>", body_of("INR 2500 credited"))
        self.assertIn("₹<AMT>", body_of("₹2,00,000 pre-approved loan"))

    def test_amount_written_with_a_trailing_slash(self) -> None:
        self.assertIn("<AMT>/-", body_of("Bill of 849/- is due"))

    def test_masked_account_keeps_its_mask_prefix(self) -> None:
        # docs/05 section 6 scores +1 for a masked account like XX1234, so the
        # mask must survive anonymisation even though its digits must not.
        out = body_of("debited from a/c XX4471 on 02-Dec")
        self.assertIn("XX<NUM>", out)
        self.assertNotIn("4471", out)

    def test_percentage_off_survives_as_a_promotional_signal(self) -> None:
        out = body_of("Flat 50% off at Myntra, shop now")
        self.assertIn("% off", out)
        self.assertNotIn("50%", out)

    def test_no_digit_run_of_the_original_survives_except_the_otp(self) -> None:
        bodies = [
            "Rs 1,499.00 debited from a/c XX4471 on 02-12-2026 UPI Ref 613209812345. "
            "Avl bal Rs 12,004.55. Not you? Call 1800 123 4567",
            "Airtel bill of Rs 799 for 9876543210 is due on 05-Dec-2026",
            "Order 404-7719923 shipped, track at bit.ly/3xQ7p1",
            "Flat 50% off, use code DEC30, visit myntra.in/a9Kd2",
        ]
        for body in bodies:
            with self.subTest(body=body[:24]):
                result = anonymise.anonymise_body(body)
                self.assertIsNone(result.otp)
                leaked = [run for run in DIGIT_RUN.findall(body) if run in result.body]
                self.assertEqual([], leaked, f"digits leaked: {leaked}")


# --- the OTP question ----------------------------------------------------------


class OtpTest(unittest.TestCase):
    """An OTP must survive *recoverably* or `expected_otp` cannot be labelled.

    The choice (explained in tools/corpus/README.md): the OTP digit run is
    replaced by a deterministic synthetic run of the same length, which is also
    returned so it can pre-fill `expected_otp`. The real code never reaches the
    corpus, and the body still looks like an OTP message to the classifier.
    """

    def test_otp_is_replaced_by_a_different_run_of_the_same_length(self) -> None:
        result = anonymise.anonymise_body("482913 is your HDFC OTP. Valid 10 min.")
        self.assertIsNotNone(result.otp)
        self.assertEqual(6, len(result.otp))
        self.assertTrue(result.otp.isdigit())
        self.assertNotEqual("482913", result.otp)
        self.assertNotIn("482913", result.body)

    def test_the_returned_otp_is_the_one_left_in_the_body(self) -> None:
        result = anonymise.anonymise_body("Use OTP 4821 to login")
        self.assertIn(result.otp, result.body)
        self.assertEqual(4, len(result.otp))

    def test_a_substituted_code_never_starts_with_a_zero(self) -> None:
        # The CSV is labelled in a spreadsheet (docs/06 step 0.3), and every
        # spreadsheet turns "012437" into 12437 on import, which would silently
        # break the expected_otp label. A real OTP can start with 0; a
        # substituted one never does, and we lose nothing but that edge case.
        for body in ("482913 is your OTP", "Your OTP is 4821", "OTP: 90125 for login"):
            with self.subTest(body=body):
                self.assertFalse(otp_of(body).startswith("0"))
        # Same for a fake phone number: no Indian mobile starts with 0.
        fake = anonymise.anonymise_address("+919876543210")
        self.assertEqual("+91", fake[:3])
        self.assertNotEqual("0", fake[3])

    def test_otp_substitution_is_deterministic_so_labels_stay_valid(self) -> None:
        first = anonymise.anonymise_body("Your OTP is 482913")
        second = anonymise.anonymise_body("Your OTP is 482913")
        self.assertEqual(first.body, second.body)
        self.assertEqual(first.otp, second.otp)

    def test_otp_before_the_trigger_word_is_found(self) -> None:
        # docs/05 section 5 edge case: "482913 is your OTP".
        self.assertIsNotNone(otp_of("741290 is your OTP for netbanking"))

    def test_amount_in_the_same_message_is_not_taken_as_the_otp(self) -> None:
        # docs/05 section 5 edge case: "OTP 482913 for txn of Rs 1500".
        result = anonymise.anonymise_body("OTP 482913 for txn of Rs 1500 at Amazon")
        self.assertEqual(6, len(result.otp))
        self.assertIn("Rs <AMT>", result.body)
        self.assertNotIn("1500", result.body)

    def test_hinglish_body_keeps_its_text_and_its_otp(self) -> None:
        # docs/05 section 5 edge case: "aapka OTP 4821 hai".
        result = anonymise.anonymise_body("Aapka OTP 4821 hai. Kisi ko share na karein.")
        self.assertEqual(4, len(result.otp))
        self.assertIn("Kisi ko share na karein.", result.body)

    def test_devanagari_body_is_not_mangled(self) -> None:
        result = anonymise.anonymise_body("आपका OTP 482913 है")
        self.assertIn("आपका", result.body)
        self.assertEqual(6, len(result.otp))

    def test_a_body_with_no_trigger_word_has_no_otp(self) -> None:
        result = anonymise.anonymise_body("Rs 1,499 debited from a/c XX4471 at BigBasket")
        self.assertIsNone(result.otp)

    def test_a_masked_account_is_not_an_otp_candidate(self) -> None:
        result = anonymise.anonymise_body("Enter PIN at ATM for a/c XX4471")
        self.assertIsNone(result.otp)

    def test_a_year_in_a_date_is_not_an_otp_candidate(self) -> None:
        result = anonymise.anonymise_body("Your verification code expires on 05-12-2026")
        self.assertIsNone(result.otp)


# --- names ---------------------------------------------------------------------


class NameTest(unittest.TestCase):
    def test_a_known_name_is_replaced_everywhere_and_case_insensitively(self) -> None:
        out = body_of("Priya said priya will reach by 8", names=["Priya Sharma"])
        self.assertEqual(2, out.count("<NAME>"))
        self.assertNotIn("riya", out)

    def test_each_part_of_a_full_name_is_replaced(self) -> None:
        out = body_of("Tell Sharma I am coming", names=["Priya Sharma"])
        self.assertIn("<NAME>", out)
        self.assertNotIn("Sharma", out)

    def test_a_name_that_is_also_a_classification_signal_is_kept(self) -> None:
        # Redacting a contact saved as "Bank" would destroy corpus signal.
        out = body_of("Bank holiday tomorrow", names=["Bank"])
        self.assertIn("Bank", out)

    def test_a_greeting_name_is_replaced(self) -> None:
        self.assertIn("Dear <NAME>,", body_of("Dear Rohit, your bill is ready"))

    def test_a_generic_addressee_is_kept(self) -> None:
        self.assertIn("Dear Customer", body_of("Dear Customer, your bill is ready"))

    def test_a_greeting_word_inside_another_word_is_not_a_greeting(self) -> None:
        # "Delhi Metro" ends in "hi": without a boundary the greeting rule
        # would redact the word after it, and "Metro" is corpus signal.
        self.assertIn("Delhi Metro", body_of("Delhi Metro recharge successful"))

    def test_the_greeting_rule_never_eats_a_classification_signal(self) -> None:
        self.assertIn("Bank", body_of("Hi Bank of Baroda customer"))


# --- addresses -----------------------------------------------------------------


class AddressTest(unittest.TestCase):
    def test_a_dlt_header_is_kept_verbatim(self) -> None:
        # docs/05 section 4: the header and its -T/-P/-S/-G suffix are THE
        # sender signal; replacing them would make the corpus worthless.
        self.assertEqual("AX-HDFCBK-T", anonymise.anonymise_address("AX-HDFCBK-T"))
        self.assertEqual("VM-AIRTEL", anonymise.anonymise_address("VM-AIRTEL"))

    def test_a_short_code_is_kept(self) -> None:
        self.assertEqual("56767", anonymise.anonymise_address("56767"))

    def test_a_phone_number_keeps_its_shape_but_not_its_digits(self) -> None:
        # A bare <NUM> would stop SenderParser recognising a phone number at
        # all (docs/05 section 4), so the shape is kept and the digits are not.
        out = anonymise.anonymise_address("+91 98765 43210")
        self.assertRegex(out, r"^\+?[0-9][0-9 \-]{6,}$")
        self.assertTrue(out.startswith("+91 "))
        self.assertNotIn("98765", out)
        self.assertNotIn("43210", out)

    def test_the_same_number_always_maps_to_the_same_fake_number(self) -> None:
        # Otherwise one friend's thread would scatter across many senders.
        self.assertEqual(
            anonymise.anonymise_address("+919876543210"),
            anonymise.anonymise_address("+919876543210"),
        )
        self.assertNotEqual(
            anonymise.anonymise_address("+919876543210"),
            anonymise.anonymise_address("+919812345678"),
        )


# --- CSV and the export pipeline ----------------------------------------------


class ExportTest(ExportCase):
    def test_csv_has_the_columns_from_docs_05_section_9(self) -> None:
        source = self.tmp / "export.xml"
        out = self.tmp / "labelling.csv"
        source.write_text(
            export_xml([{"address": "AX-HDFCBK-T", "body": "Rs 100 debited"}]),
            encoding="utf-8",
        )
        anonymise.anonymise_export(source, out)
        header = out.read_text(encoding="utf-8").splitlines()[0]
        self.assertEqual("address,body,expected_category,expected_otp", header)

    def test_expected_category_is_blank_and_expected_otp_is_prefilled(self) -> None:
        rows, _ = self.run_export(
            export_xml(
                [
                    {"address": "VK-ICICIT-T", "body": "OTP 482913 for your txn"},
                    {"address": "VM-MYNTRA-P", "body": "Flat 50% off, shop now"},
                ]
            )
        )
        self.assertEqual(["", ""], [row["expected_category"] for row in rows])
        self.assertEqual(6, len(rows[0]["expected_otp"]))
        self.assertEqual("", rows[1]["expected_otp"])

    def test_a_body_with_commas_and_quotes_round_trips(self) -> None:
        body = 'Reliance Digital: buy one, get one on "select" TVs, hurry!'
        rows, _ = self.run_export(export_xml([{"address": "VM-RELDIG-P", "body": body}]))
        self.assertEqual(body, rows[0]["body"])

    def test_a_multi_line_body_round_trips(self) -> None:
        body = "HDFC Bank\nRs 2,500 debited\nAvl bal Rs 10,000"
        rows, summary = self.run_export(export_xml([{"address": "AX-HDFCBK-T", "body": body}]))
        self.assertEqual(1, summary.messages)
        self.assertEqual(3, len(rows[0]["body"].splitlines()))
        self.assertNotIn("2,500", rows[0]["body"])

    def test_a_contact_name_on_the_message_is_redacted_from_the_body(self) -> None:
        rows, _ = self.run_export(
            export_xml(
                [
                    {
                        "address": "+919876543210",
                        "body": "Rohit here, reaching in 10 min",
                        "contact_name": "Rohit Verma",
                    }
                ]
            )
        )
        self.assertNotIn("Rohit", rows[0]["body"])
        self.assertIn("<NAME>", rows[0]["body"])

    def test_mms_elements_are_skipped_and_counted(self) -> None:
        rows, summary = self.run_export(
            export_xml(
                [
                    {"address": "AX-HDFCBK-T", "body": "Rs 10 debited"},
                    {"address": "+919876543210", "body": "photo", "tag": "mms"},
                ]
            )
        )
        self.assertEqual(1, len(rows))
        self.assertEqual(1, summary.skipped_mms)

    def test_sent_messages_are_skipped(self) -> None:
        # Naruto's own outgoing messages are the most private part of the
        # export and the classifier never sees an outgoing message, so they
        # are not worth the risk of carrying them in a corpus.
        rows, summary = self.run_export(
            export_xml(
                [
                    {"address": "AX-HDFCBK-T", "body": "Rs 10 debited", "type": "1"},
                    {"address": "+919876543210", "body": "on my way", "type": "2"},
                ]
            )
        )
        self.assertEqual(1, len(rows))
        self.assertEqual(1, summary.skipped_sent)

    def test_a_message_with_no_body_or_no_address_is_skipped(self) -> None:
        rows, summary = self.run_export(
            export_xml(
                [
                    {"address": "AX-HDFCBK-T", "body": ""},
                    {"address": "", "body": "Rs 10 debited"},
                    {"address": "AX-HDFCBK-T", "body": "Rs 20 debited"},
                ]
            )
        )
        self.assertEqual(1, len(rows))
        self.assertEqual(2, summary.skipped_empty)

    def test_an_export_with_no_messages_writes_only_the_header(self) -> None:
        source = self.tmp / "none.xml"
        out = self.tmp / "out.csv"
        source.write_text('<?xml version="1.0"?>\n<smses count="0" />\n', encoding="utf-8")
        summary = anonymise.anonymise_export(source, out)
        self.assertEqual(0, summary.messages)
        self.assertEqual(1, len(out.read_text(encoding="utf-8").splitlines()))

    def test_an_empty_file_is_an_error_and_leaves_no_csv(self) -> None:
        source = self.tmp / "empty.xml"
        out = self.tmp / "out.csv"
        source.write_text("", encoding="utf-8")
        with self.assertRaises(anonymise.AnonymiseError):
            anonymise.anonymise_export(source, out)
        self.assert_nothing_written(out)

    def test_a_truncated_export_is_an_error_and_leaves_no_csv(self) -> None:
        xml = export_xml(
            [
                {"address": "AX-HDFCBK-T", "body": "Rs 10 debited"},
                {"address": "AX-HDFCBK-T", "body": "Rs 20 debited"},
            ]
        )
        source = self.tmp / "cut.xml"
        out = self.tmp / "out.csv"
        source.write_text(xml[: len(xml) // 2], encoding="utf-8")
        with self.assertRaises(anonymise.AnonymiseError):
            anonymise.anonymise_export(source, out)
        self.assert_nothing_written(out)

    def test_a_doctype_is_refused(self) -> None:
        # Entity expansion ("billion laughs") is not a risk worth carrying for
        # a file format that never needs a DOCTYPE.
        source = self.tmp / "dtd.xml"
        out = self.tmp / "out.csv"
        source.write_text(
            export_xml(
                [{"address": "AX-HDFCBK-T", "body": "Rs 10 debited"}],
                extra='<!DOCTYPE smses [<!ENTITY a "aaaa">]>\n',
            ),
            encoding="utf-8",
        )
        with self.assertRaises(anonymise.AnonymiseError):
            anonymise.anonymise_export(source, out)
        self.assert_nothing_written(out)

    def test_a_huge_export_is_streamed_not_loaded(self) -> None:
        # 20k messages is a realistic export. Holding that whole tree costs
        # tens of MB; the streaming parse must stay far below it.
        source = self.tmp / "big.xml"
        out = self.tmp / "big.csv"
        with source.open("w", encoding="utf-8") as handle:
            handle.write('<?xml version="1.0"?>\n<smses count="20000">\n')
            for index in range(20000):
                handle.write(
                    '  <sms address="AX-HDFCBK-T" date="1764000000000" type="1" '
                    f'body="Rs {index} debited from a/c XX4471 ref {index}0912" '
                    'read="1" contact_name="(Unknown)" />\n'
                )
            handle.write("</smses>\n")
        tracemalloc.start()
        try:
            summary = anonymise.anonymise_export(source, out)
            peak_mb = tracemalloc.get_traced_memory()[1] / 1024 / 1024
        finally:
            tracemalloc.stop()
        self.assertEqual(20000, summary.messages)
        # Measured: 0.3 MB streaming, 15 MB when the tree is kept.
        self.assertLess(peak_mb, 4, f"peak {peak_mb:.1f} MB suggests the tree is held")


# --- labelling helper ----------------------------------------------------------


GOOD_CSV = (
    "address,body,expected_category,expected_otp\n"
    "AX-HDFCBK-T,Rs <AMT> debited from a/c XX<NUM>,TRANSACTIONAL,\n"
    "VK-ICICIT-T,Your OTP is 137402,TRANSACTIONAL,137402\n"
    'VM-MYNTRA-P,"Flat <NUM>% off, shop now",PROMOTIONAL,\n'
    "+919100000000,Reaching in <NUM> min,PERSONAL,\n"
)


class ValidateLabelsTest(unittest.TestCase):
    def check(self, text: str) -> validate_labels.Report:
        return validate_labels.validate(io.StringIO(text))

    def test_a_good_labelled_csv_passes(self) -> None:
        report = self.check(GOOD_CSV)
        self.assertEqual([], report.problems)
        self.assertEqual(4, report.labelled)
        self.assertEqual(
            {"TRANSACTIONAL": 2, "PROMOTIONAL": 1, "PERSONAL": 1}, report.by_category
        )

    def test_lower_case_categories_are_accepted(self) -> None:
        report = self.check(GOOD_CSV.replace("PROMOTIONAL", "promotional"))
        self.assertEqual([], report.problems)

    def test_missing_columns_are_reported(self) -> None:
        report = self.check("address,body\nAX-HDFCBK-T,Rs <AMT> debited\n")
        self.assertTrue(any("expected_category" in p for p in report.problems), report.problems)

    def test_an_unknown_category_is_reported_with_its_row_number(self) -> None:
        report = self.check(GOOD_CSV.replace("PROMOTIONAL", "SPAM"))
        self.assertTrue(any("row 4" in p for p in report.problems), report.problems)

    def test_an_unlabelled_row_is_counted_not_a_problem(self) -> None:
        report = self.check(GOOD_CSV.replace(",PERSONAL,", ",,"))
        self.assertEqual(1, report.unlabelled)
        self.assertEqual([], report.problems)

    def test_an_otp_that_is_not_in_the_body_is_reported(self) -> None:
        report = self.check(GOOD_CSV.replace("137402\n", "999999\n"))
        self.assertTrue(any("not in the body" in p for p in report.problems), report.problems)

    def test_an_otp_on_a_non_transactional_row_is_reported(self) -> None:
        # docs/05 section 1: otp is a flag on a Transactional message.
        report = self.check(
            GOOD_CSV.replace("Your OTP is 137402,TRANSACTIONAL", "Your OTP is 137402,PERSONAL")
        )
        self.assertTrue(any("TRANSACTIONAL" in p for p in report.problems), report.problems)

    def test_a_body_that_still_holds_a_long_digit_run_is_reported(self) -> None:
        # A 10-digit run in an anonymised corpus is almost certainly a phone
        # number that escaped the anonymiser.
        report = self.check(GOOD_CSV.replace("Reaching in <NUM> min", "Call me on 9811122233"))
        self.assertTrue(any("digit" in p for p in report.problems), report.problems)

    def test_the_cli_exits_non_zero_when_there_are_problems(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "labelled.csv"
            path.write_text(GOOD_CSV.replace("PROMOTIONAL", "SPAM"), encoding="utf-8")
            self.assertEqual(1, validate_labels.main([str(path)]))
            path.write_text(GOOD_CSV, encoding="utf-8")
            self.assertEqual(0, validate_labels.main([str(path)]))

    def test_a_file_saved_by_a_spreadsheet_as_csv_utf8_is_read(self) -> None:
        # The byte-order mark a spreadsheet's "CSV UTF-8" save writes made the first column read as
        # "\ufeffaddress" and the check report "missing column(s): address".
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "labelled.csv"
            path.write_bytes(b"\xef\xbb\xbf" + GOOD_CSV.replace("\n", "\r\n").encode("utf-8"))
            self.assertEqual(0, validate_labels.main([str(path)]))

    def test_a_tilde_path_is_expanded_for_the_program(self) -> None:
        # PowerShell and cmd hand `~/x` to a program unexpanded.
        with tempfile.TemporaryDirectory() as home:
            (Path(home) / "labelled.csv").write_text(GOOD_CSV, encoding="utf-8")
            with mock.patch.dict(os.environ, {"HOME": home, "USERPROFILE": home}):
                self.assertEqual(0, validate_labels.main(["~/labelled.csv"]))


class CommandLineTest(ExportCase):
    def test_a_tilde_path_is_expanded_for_the_program(self) -> None:
        (self.tmp / "export.xml").write_text(
            export_xml([{"address": "AX-HDFCBK-T", "body": "Dear Asha, hello"}]), encoding="utf-8"
        )
        (self.tmp / "names.txt").write_text("Asha\n", encoding="utf-8")
        with mock.patch.dict(os.environ, {"HOME": str(self.tmp), "USERPROFILE": str(self.tmp)}):
            code = anonymise.main(["~/export.xml", "-o", "~/out/labelling.csv", "--names", "~/names.txt"])
        self.assertEqual(0, code)
        written = (self.tmp / "out" / "labelling.csv").read_text(encoding="utf-8")
        # The names file was found through the same expansion: the name it lists is gone from the body.
        self.assertIn("Dear <NAME>", written)

    def test_a_missing_export_leaves_no_output_directory_behind(self) -> None:
        out = self.tmp / "not-yet" / "labelling.csv"
        code = anonymise.main([str(self.tmp / "no-such-export.xml"), "-o", str(out)])
        self.assertEqual(2, code)
        self.assertFalse(out.parent.exists())

    def test_the_stylesheet_line_and_attributes_of_a_real_export_are_read(self) -> None:
        # The shape SMS Backup & Restore writes: an xml-stylesheet processing instruction, `(Unknown)` contact
        # names, `&#10;` for a newline, a character reference for an emoji, and an <mms> with nested parts.
        xml = (
            "<?xml version='1.0' encoding='UTF-8' standalone='yes' ?>\n"
            '<?xml-stylesheet type="text/xsl" href="sms.xsl"?>\n'
            '<smses count="2" backup_set="x" backup_date="1" type="full">\n'
            '  <sms protocol="0" address="VM-EXAMPL" date="1" type="1" subject="null" body="Pay now&#10;&#128512;"'
            ' toa="null" sc_toa="null" service_center="null" read="1" status="-1" locked="0" date_sent="0"'
            ' sub_id="1" readable_date="x" contact_name="(Unknown)" />\n'
            '  <mms date="2" address="+919876500123" msg_box="1" contact_name="Asha Rao">\n'
            '    <parts><part seq="0" ct="text/plain" text="mms body" /></parts>\n'
            '    <addrs><addr address="+919876500123" type="137" charset="106" /></addrs>\n'
            "  </mms>\n"
            "</smses>\n"
        )
        rows, summary = self.run_export(xml)
        self.assertEqual([("VM-EXAMPL", "Pay now\n\U0001f600")], [(r["address"], r["body"]) for r in rows])
        self.assertEqual(1, summary.skipped_mms)


if __name__ == "__main__":
    unittest.main(verbosity=2)
