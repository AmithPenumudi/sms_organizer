#!/usr/bin/env python3
"""Reads a `uiautomator dump` for tools/smoke/walk.sh. Run as `python3 -I tools/smoke/uia.py <command> FILE [NEEDLE]`.

  texts FILE            every node's text and content-description, one per line (`t:` / `d:`), for the job log
  has FILE NEEDLE       exit 0 if some node's text or content-description CONTAINS NEEDLE, else 1. A NEEDLE that starts with `=` must
                        EQUAL a text or a description (`=56767` is the short code, not the header `AX-56767-T` that contains it)
  centre FILE NEEDLE    `x y` of the first such node (an exact match wins over a containing one); exit 1 and print nothing if none
  usable FILE           exit 0 if the file parses and holds at least one node, else 1 (a failed dump is `null root node` or empty)
  checked FILE NEEDLE   exit 0 if a node whose text or content-description contains NEEDLE, or a node enclosing or inside it (a radio
                        row is a container around its label), is checked or selected; 1 if there is such a node and none is; 3 if
                        there is no such node

A dump that does not parse, or has no nodes, answers "no" to every question: a missing label must never read as present, and an
unreadable screen is not an empty one (walk.sh treats it as not measured).
"""
import re
import sys
import xml.etree.ElementTree as ET


def nodes(path):
    try:
        root = ET.parse(path).getroot()
    except (ET.ParseError, OSError):
        return None
    return [n.attrib for n in root.iter("node")]


def labels(attrib):
    return [v for v in (attrib.get("text", ""), attrib.get("content-desc", "")) if v]


def centre(attrib):
    m = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrib.get("bounds", ""))
    if not m:
        return None
    x1, y1, x2, y2 = map(int, m.groups())
    return (x1 + x2) // 2, (y1 + y2) // 2


def bounds(attrib):
    m = re.fullmatch(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", attrib.get("bounds", ""))
    return tuple(map(int, m.groups())) if m else None


def flag(attrib):
    return attrib.get("checked") == "true" or attrib.get("selected") == "true"


def encloses(outer, inner):
    a, b = bounds(outer), bounds(inner)
    return bool(a and b and a[0] <= b[0] and a[1] <= b[1] and a[2] >= b[2] and a[3] >= b[3])


def main(argv):
    if len(argv) < 3:
        print(__doc__)
        return 2
    command, path = argv[1], argv[2]
    found = nodes(path)
    if command == "usable":
        return 0 if found else 1
    if command == "texts":
        for a in found or []:
            if a.get("text"):
                print("t:" + a["text"])
            if a.get("content-desc"):
                print("d:" + a["content-desc"])
        return 0
    needle = argv[3] if len(argv) > 3 else ""
    if not needle:
        return 2
    if needle.startswith("="):
        want = needle[1:]
        hits = [a for a in found or [] if want and want in labels(a)]
    else:
        hits = [a for a in found or [] if any(needle in label for label in labels(a))]
    if command == "checked":
        if not hits:
            return 3
        # The label's own node, or the container around it: the check state sits on one of the two.
        for h in hits:
            if flag(h) or any(flag(o) and (encloses(o, h) or encloses(h, o)) for o in found or []):
                return 0
        return 1
    if command == "has":
        return 0 if hits else 1
    if command == "centre":
        exact = [a for a in hits if needle.lstrip("=") in labels(a)]
        for a in exact + hits:
            c = centre(a)
            if c:
                print(*c)
                return 0
        return 1
    return 2


sys.exit(main(sys.argv))
