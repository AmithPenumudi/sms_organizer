#!/usr/bin/env python3
"""Anonymise an SMS export into a CSV ready for labelling.

docs/06 step 0.3a; scheme in docs/05 section 8, CSV columns in docs/05 section 9.

    python3 tools/corpus/anonymise.py ~/sms-backup.xml -o ~/sms-corpus/to-label.csv

Input is the XML an SMS Backup & Restore style app writes. Output is
`address,body,expected_category,expected_otp`, with `expected_category` blank
for a human to fill in (see tools/corpus/README.md for the whole workflow).

Why the replacements are shaped the way they are -- the corpus has to stay
*useful* to the classifier while carrying no personal data, so a blanket
"replace every digit run with <NUM>" is wrong in three places:

* An **amount** becomes `<AMT>` but keeps its currency marker, because docs/05
  section 6 scores +2 for an amount sitting next to debited/credited/due. A
  bare `<NUM>` would delete that signal from the corpus and the measured
  accuracy would not be the accuracy on real messages.
* A **masked account** keeps its mask (`XX<NUM>`), because section 6 scores +1
  for exactly that shape.
* An **OTP** is replaced by a *different* run of digits of the same length,
  not by `<NUM>`, because `expected_otp` has to be labellable and OtpExtractor
  has to have something to find. See `find_otp` and the README.

Nothing here prints a body or a full phone number (CLAUDE.md): the summary is
counts only.
"""

from __future__ import annotations

import argparse
import csv
import hashlib
import os
import re
import sys
import tempfile
import xml.etree.ElementTree as ET
from collections.abc import Iterable, Iterator
from dataclasses import dataclass, field
from pathlib import Path

NUM = "<NUM>"
NAME = "<NAME>"
AMT = "<AMT>"

#: docs/05 section 9. `expected_category` is left blank for the human.
CSV_COLUMNS = ("address", "body", "expected_category", "expected_otp")

#: Salt for the digit substitution. It is a constant so that re-running the
#: anonymiser on the same export gives byte-identical output and labels made
#: against an earlier run stay valid. It is not a secret and is not meant to
#: make a 6-digit code unguessable (see README, "What this does not protect").
_SALT = b"sms_organizer/tools/corpus/v1"

#: A DOCTYPE in an SMS export means someone has been editing it. Refusing it
#: costs nothing and removes entity-expansion ("billion laughs") from the
#: picture, which matters because the input can be a 100 MB file.
_DOCTYPE_SNIFF_BYTES = 4096


class AnonymiseError(Exception):
    """A problem with the input that the user has to fix."""


# --- digit substitution --------------------------------------------------------


def _synthetic_digits(original: str) -> str:
    """A deterministic run of digits, same length as `original`, never equal.

    A run of 2 or more never starts with 0, for two unrelated but real
    reasons: every spreadsheet turns "012437" into 12437 on import, which
    would silently break an `expected_otp` label, and no Indian mobile number
    starts with 0 either. The cost is that an OTP whose first digit is 0 is
    not represented in the corpus; that is a cheap edge case to lose.
    """
    for attempt in range(8):
        seed = _SALT + bytes([attempt]) + original.encode("utf-8")
        digest = hashlib.sha256(seed).digest()
        # Two digest bytes per digit keeps short runs away from the modulo bias
        # that a single byte (256 % 10 != 0) would give them.
        digits = [
            (digest[(2 * i) % 32] * 256 + digest[(2 * i + 1) % 32]) % 10
            for i in range(len(original))
        ]
        if len(digits) > 1 and digits[0] == 0:
            digits[0] = 1 + (digest[31] % 9)
        candidate = "".join(str(digit) for digit in digits)
        if candidate != original:
            return candidate
    # Eight independent hashes all colliding is not reachable in practice; a
    # readable failure beats returning the real digits.
    raise AnonymiseError("could not produce a substitute for a digit run")


# --- OTP detection -------------------------------------------------------------

# docs/05 section 5 step 1.
_TRIGGERS = re.compile(
    r"\b(?:otps?|one[-\s]?time\s+password|verification\s+code|security\s+code"
    r"|login\s+code|passcode|pin|code)\b",
    re.IGNORECASE,
)

# docs/05 section 5 step 2: a standalone 4-8 digit run. The alphanumeric
# lookaround also rules out `XX4471` and `ORD12345` for free, and a run of 9+
# digits can never match, so a phone number is never an OTP candidate.
_OTP_CANDIDATE = re.compile(r"(?<![0-9A-Za-z])[0-9]{4,8}(?![0-9A-Za-z])")

_CURRENCY_BEFORE = re.compile(r"(?:rs\.?|inr|₹)\s*$", re.IGNORECASE)
_MASK_BEFORE = re.compile(r"[*#]+\s*$")
_DATE_SEPARATORS = "-/."


def _is_candidate(body: str, start: int, end: int) -> bool:
    before = body[:start]
    if _CURRENCY_BEFORE.search(before) or _MASK_BEFORE.search(before):
        return False  # an amount, or the tail of a masked account
    run = body[start:end]
    if len(run) == 4 and 1900 <= int(run) <= 2099:
        # A year inside a date, e.g. "05-12-2026" or "05-Dec-2026". Losing the
        # rare OTP that happens to look like a year is the safer trade.
        touches_date = (start > 0 and body[start - 1] in _DATE_SEPARATORS) or (
            end < len(body) and body[end] in _DATE_SEPARATORS
        )
        if touches_date:
            return False
    return True


def find_otp(body: str) -> tuple[int, int] | None:
    """Span of the OTP in `body`, or None (docs/05 section 5).

    This is a labelling *aid*, not the oracle: it is a regex, not
    `OtpExtractor`, so a message like "order 123456 shipped, track code XYZ"
    will offer a false candidate. The human reviews `expected_otp`.
    """
    trigger = _TRIGGERS.search(body)
    if trigger is None:
        return None
    candidates = [
        match.span()
        for match in _OTP_CANDIDATE.finditer(body)
        if _is_candidate(body, *match.span())
    ]
    if not candidates:
        return None

    def distance(span: tuple[int, int]) -> tuple[int, int]:
        start, end = span
        if start < trigger.end() and trigger.start() < end:
            gap = 0  # overlapping, e.g. a trigger word glued to the code
        else:
            gap = min(abs(start - trigger.end()), abs(trigger.start() - end))
        return gap, start  # ties go to the earlier candidate

    return min(candidates, key=distance)


# --- the one pass over the body ------------------------------------------------

_SUBSTITUTIONS = re.compile(
    # An amount with its marker in front: "Rs.1,499.00", "INR 2500", "₹2,00,000".
    r"(?P<cur>(?:rs\.?|inr|₹)\s*)(?P<cur_amt>[0-9][0-9,]*(?:\.[0-9]{1,2})?)"
    # An amount with its marker behind: "849/-", "500 rupees".
    r"|(?P<tail_amt>[0-9][0-9,]*(?:\.[0-9]{1,2})?)(?P<tail>\s*/-|\s*(?:rs|inr|rupees)\b)"
    # A masked account: "XX4471", "****4471", "ending 4471".
    r"|(?P<mask>[xX*#]{2,}\s*|ending\s+)(?P<mask_digits>[0-9]{2,8})"
    # Anything else made of digits.
    r"|(?P<digits>[0-9]+)",
    re.IGNORECASE,
)

# The greeting word must be a word of its own: "Delhi Metro" ends in "hi", and
# without the lookbehind the rule would redact the word after it.
_GREETING = re.compile(
    r"(?P<hello>(?<!\w)(?i:dear|hi|hello|hey)[\s,]+)(?P<who>[A-Z][\w']{1,24})",
)

#: "Dear Customer" is itself a weak signal, so generic addressees stay.
_GENERIC_ADDRESSEE = frozenset(
    {
        "customer",
        "user",
        "sir",
        "madam",
        "member",
        "client",
        "guest",
        "subscriber",
        "shopper",
        "friend",
        "parent",
        "team",
        "all",
        "there",
    }
)

#: Words we refuse to treat as a personal name even if a contact is saved
#: under one, because redacting them would delete classification signal (or
#: the placeholder tokens themselves).
_NOT_A_NAME = frozenset(
    {
        "amt",
        "atm",
        "bank",
        "bill",
        "card",
        "cash",
        "code",
        "due",
        "num",
        "name",
        "offer",
        "otp",
        "pin",
        "sale",
        "sms",
        "upi",
    }
)


@dataclass(frozen=True)
class AnonymisedBody:
    body: str
    #: The substituted OTP, ready to pre-fill `expected_otp`; None if none found.
    otp: str | None


def anonymise_body(body: str, names: Iterable[str] = ()) -> AnonymisedBody:
    """Replace numbers, amounts and names in one SMS body."""
    body = body.replace("\r\n", "\n").replace("\r", "\n")
    otp_span = find_otp(body)
    substituted: list[str] = []

    def replace(match: re.Match[str]) -> str:
        if match.group("cur_amt") is not None:
            return f"{match.group('cur')}{AMT}"
        if match.group("tail_amt") is not None:
            return f"{AMT}{match.group('tail')}"
        if match.group("mask_digits") is not None:
            return f"{match.group('mask')}{NUM}"
        if otp_span is not None and match.span() == otp_span:
            code = _synthetic_digits(match.group("digits"))
            substituted.append(code)
            return code
        return NUM

    out = _SUBSTITUTIONS.sub(replace, body)
    out = _replace_names(out, names)
    return AnonymisedBody(out, substituted[0] if substituted else None)


def _replace_names(body: str, names: Iterable[str]) -> str:
    pattern = _name_pattern(names)
    if pattern is not None:
        body = pattern.sub(NAME, body)
    # Then the unknown names, from the greeting that almost every SMS opens with.
    def greeting(match: re.Match[str]) -> str:
        who = match.group("who")
        keep = who.lower() in _GENERIC_ADDRESSEE or who.lower() in _NOT_A_NAME
        return match.group("hello") + (who if keep else NAME)

    return _GREETING.sub(greeting, body)


def _name_pattern(names: Iterable[str]) -> re.Pattern[str] | None:
    """One regex for a name and each of its parts, longest first."""
    words: set[str] = set()
    for name in names:
        for part in [name, *name.split()]:
            part = part.strip(",.;:'\"()")
            if len(part) >= 3 and part.lower() not in _NOT_A_NAME:
                words.add(part)
    if not words:
        return None
    # Longest first so "Priya Sharma" wins over "Priya" and leaves one <NAME>.
    alternatives = "|".join(re.escape(word) for word in sorted(words, key=len, reverse=True))
    # Not \b: a name may start or end with a non-word character.
    return re.compile(rf"(?<!\w)(?:{alternatives})(?!\w)", re.IGNORECASE)


# --- addresses -----------------------------------------------------------------

# docs/05 section 4.
_DLT_HEADER = re.compile(r"^[A-Za-z]{2}-[A-Za-z0-9]{6}(-[TSPGtspg])?$")
_SHORT_CODE = re.compile(r"^[0-9]{3,6}$")
_BARE_BRAND = re.compile(r"^(?=.*[A-Za-z])[A-Za-z0-9]{3,9}$")
_COUNTRY_PREFIX = re.compile(r"^(\+?91)([\s-]?)(?=[0-9])")


def anonymise_address(address: str) -> str:
    """Anonymise a sender.

    A DLT header, a short code and a bare brand are kept **verbatim**: they
    identify a business, not a person, and they are the strongest signal the
    classifier has (docs/05 section 3 and 4).

    A phone number is personal, but replacing it with `<NUM>` would stop
    SenderParser recognising it as a phone number at all, so the shape is kept
    and the digits are replaced -- deterministically, so one friend keeps one
    fake number across the whole corpus.
    """
    address = address.strip()
    if not address:
        return address
    if _DLT_HEADER.match(address) or _SHORT_CODE.match(address) or _BARE_BRAND.match(address):
        return address

    prefix_match = _COUNTRY_PREFIX.match(address)
    prefix = prefix_match.group(0) if prefix_match else ""
    rest = address[len(prefix) :]
    digits = re.sub(r"[^0-9]", "", rest)
    if not digits:
        return address
    fake = _synthetic_digits(digits)
    # Put the fake digits back into the original punctuation, so "+91 98765
    # 43210" stays a phone-shaped string rather than becoming one long run.
    out = []
    index = 0
    for char in rest:
        if char.isdigit():
            out.append(fake[index])
            index += 1
        else:
            out.append(char)
    return prefix + "".join(out)


# --- reading the export --------------------------------------------------------


@dataclass
class Summary:
    messages: int = 0
    with_otp: int = 0
    skipped_mms: int = 0
    skipped_sent: int = 0
    skipped_empty: int = 0
    contact_names: set[str] = field(default_factory=set)

    def as_lines(self) -> list[str]:
        return [
            f"messages written       : {self.messages}",
            f"  with a draft OTP     : {self.with_otp}",
            f"skipped, MMS           : {self.skipped_mms}",
            f"skipped, sent by me    : {self.skipped_sent}",
            f"skipped, empty         : {self.skipped_empty}",
            f"contact names redacted : {len(self.contact_names)}",
        ]


def _refuse_doctype(path: Path) -> None:
    with path.open("rb") as handle:
        head = handle.read(_DOCTYPE_SNIFF_BYTES)
    if b"<!doctype" in head.lower():
        raise AnonymiseError(
            f"{path} starts with a DOCTYPE; an SMS export does not need one, "
            "and expanding its entities is not safe. Remove it and retry."
        )


def iter_sms(path: Path) -> Iterator[tuple[str, dict[str, str]]]:
    """Yield `(tag, attributes)` for every element below <smses>.

    Streaming (`iterparse` plus clearing), because a few years of SMS is a
    100 MB file and holding that tree costs hundreds of MB.
    """
    _refuse_doctype(path)
    root = None
    try:
        for event, element in ET.iterparse(path, events=("start", "end")):
            if event == "start":
                if root is None:
                    root = element
                continue
            if element is root:
                continue
            yield element.tag.lower(), dict(element.attrib)
            element.clear()
            if root is not None:
                # Clearing the child is not enough: <smses> keeps a reference
                # to every one of them, which is the whole tree again.
                root.clear()
    except ET.ParseError as exc:
        raise AnonymiseError(f"{path} is not a readable SMS export: {exc}") from exc


def anonymise_export(
    xml_path: str | os.PathLike[str],
    csv_path: str | os.PathLike[str],
    names: Iterable[str] = (),
) -> Summary:
    """Anonymise `xml_path` into `csv_path`. Returns counts only."""
    xml_path = Path(xml_path)
    csv_path = Path(csv_path)
    extra_names = list(names)
    summary = Summary()

    # Write to a temp file in the destination directory and rename at the end,
    # so a malformed export never leaves a half-written corpus behind.
    # The input is looked at first: a path that does not exist must not leave an empty output directory behind.
    _refuse_doctype(xml_path)
    csv_path.parent.mkdir(parents=True, exist_ok=True)
    handle = tempfile.NamedTemporaryFile(
        "w",
        encoding="utf-8",
        newline="",
        dir=csv_path.parent,
        prefix=csv_path.name + ".",
        suffix=".part",
        delete=False,
    )
    temp_path = Path(handle.name)
    try:
        with handle:
            writer = csv.writer(handle)
            writer.writerow(CSV_COLUMNS)
            for tag, attrs in iter_sms(xml_path):
                if tag == "mms":
                    summary.skipped_mms += 1
                    continue
                if tag != "sms":
                    continue
                if attrs.get("type") not in (None, "1"):
                    summary.skipped_sent += 1
                    continue
                address = attrs.get("address", "").strip()
                body = attrs.get("body", "")
                if not address or not body.strip():
                    summary.skipped_empty += 1
                    continue
                contact = attrs.get("contact_name", "").strip()
                row_names = list(extra_names)
                if contact and contact not in ("(Unknown)", "null"):
                    summary.contact_names.add(contact)
                    row_names.append(contact)
                result = anonymise_body(body, row_names)
                writer.writerow(
                    [anonymise_address(address), result.body, "", result.otp or ""]
                )
                summary.messages += 1
                if result.otp:
                    summary.with_otp += 1
        os.replace(temp_path, csv_path)
    except BaseException:
        temp_path.unlink(missing_ok=True)
        raise
    return summary


def _read_names(path: Path) -> list[str]:
    lines = path.read_text(encoding="utf-8").splitlines()
    return [line.strip() for line in lines if line.strip() and not line.startswith("#")]


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Anonymise an SMS export into a CSV ready for labelling.",
        epilog="The output still has to be read before it is shared; see the README.",
    )
    parser.add_argument("export", type=Path, help="XML export from an SMS backup app")
    parser.add_argument("-o", "--out", type=Path, required=True, help="CSV to write")
    parser.add_argument(
        "--names",
        type=Path,
        help="file of names to redact, one per line (e.g. your contacts)",
    )
    args = parser.parse_args(argv)

    # `~` is the shell's, and PowerShell and cmd do not expand it for a program (bash does), so a path
    # written as in the README arrived here literally and `~/sms-corpus/` was created in the current directory.
    export, out = args.export.expanduser(), args.out.expanduser()
    try:
        names = _read_names(args.names.expanduser()) if args.names else []
        summary = anonymise_export(export, out, names)
    except AnonymiseError as exc:
        print(f"anonymise: {exc}", file=sys.stderr)
        return 2
    except OSError as exc:
        print(f"anonymise: {exc}", file=sys.stderr)
        return 2

    # Counts only: never a body, never a number (CLAUDE.md).
    print(f"wrote {out}", file=sys.stderr)
    for line in summary.as_lines():
        print(f"  {line}", file=sys.stderr)
    print(
        "  review expected_otp before labelling: it is a regex guess, not OtpExtractor",
        file=sys.stderr,
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
