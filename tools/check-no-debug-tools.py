#!/usr/bin/env python3
"""Fail if a built APK carries the debug-only SMS injector (step 2.8g, ADR-0035).

The injector (`app/src/debug`) can put a fake message into the inbox of whatever phone runs it, and the owner runs debug builds on a
daily phone with their real messages, so no other build may contain it. `DebugOnlyBoundaryTest` reads source text; this reads the
BUILT artefact, which sees what a source scan cannot (a generated file, a source set wired in by mistake) and is blind to what it can
(a file that is simply not compiled). Each covers the other.

What it looks for, in every `classes*.dex` and in `AndroidManifest.xml` of each APK, as UTF-8 **and** UTF-16LE (a binary manifest keeps
its strings in either):

* the log tag `SmsOrg/SimulateIncoming`, a string constant, which **survives R8 renaming** (a class name does not, which is why the
  tag is the primary marker);
* the class names `SimulateIncomingSms` and `SmsDeliverPdu`, which catch an unminified build;
* the log tag `SmsOrg/Perf` of the cold-open stage timings (step 2.8k): debug-only, removed by R8 with the `BuildConfig.DEBUG` branch
  that constructs it, so its presence in a shipped APK means the gate was bypassed.

Exit codes: 0 clean; 1 a marker was found (names the APK, the entry and the marker); **2 the check could not look** (no APK, an APK
with no dex, a path that is not there). **A check that looked at nothing must not read as a pass**, the lesson of `instrumented.sh`.

Usage: check-no-debug-tools.py PATH [PATH ...]    (a PATH is an APK, or a directory searched for APKs)
       check-no-debug-tools.py --expect-present PATH ...   (the inverse, for proving the check can see: exit 0 only if a marker IS found)
Standard library only.
"""

from __future__ import annotations

import sys
import zipfile
from pathlib import Path

MARKERS = ("SmsOrg/SimulateIncoming", "SimulateIncomingSms", "SmsDeliverPdu", "SmsOrg/Perf")


def encodings(marker: str) -> list[bytes]:
    return [marker.encode("utf-8"), marker.encode("utf-16-le")]


def apks(paths: list[str]) -> list[Path]:
    found: list[Path] = []
    for raw in paths:
        path = Path(raw)
        if path.is_dir():
            found.extend(sorted(path.rglob("*.apk")))
        elif path.is_file():
            found.append(path)
    return found


def scan(apk: Path) -> tuple[list[str], int]:
    """The markers found in [apk] as 'entry: marker', and how many entries were looked at."""
    hits: list[str] = []
    looked = 0
    with zipfile.ZipFile(apk) as archive:
        for name in archive.namelist():
            if not (name == "AndroidManifest.xml" or (name.startswith("classes") and name.endswith(".dex"))):
                continue
            looked += 1
            data = archive.read(name)
            for marker in MARKERS:
                if any(needle in data for needle in encodings(marker)):
                    hits.append(f"{name}: {marker}")
    return hits, looked


def main(argv: list[str]) -> int:
    expect_present = "--expect-present" in argv
    paths = [a for a in argv if a != "--expect-present"]
    if not paths:
        print("usage: check-no-debug-tools.py [--expect-present] PATH [PATH ...]", file=sys.stderr)
        return 2
    files = apks(paths)
    if not files:
        print(f"check-no-debug-tools: no APK found under {', '.join(paths)}: nothing was checked", file=sys.stderr)
        return 2
    found_any = False
    for apk in files:
        try:
            hits, looked = scan(apk)
        except zipfile.BadZipFile:
            print(f"check-no-debug-tools: {apk} is not a zip: nothing was checked", file=sys.stderr)
            return 2
        if looked < 2:
            print(f"check-no-debug-tools: {apk} has no dex or no manifest to look in ({looked} entries): nothing was checked", file=sys.stderr)
            return 2
        for hit in hits:
            print(f"check-no-debug-tools: {apk}: {hit}")
        found_any = found_any or bool(hits)
        print(f"check-no-debug-tools: {apk}: looked in {looked} entries, {len(hits)} marker(s)")
    if expect_present:
        return 0 if found_any else 1
    return 1 if found_any else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
