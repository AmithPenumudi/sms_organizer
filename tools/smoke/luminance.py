#!/usr/bin/env python3
"""Mean brightness (0-255) of a raw `adb exec-out screencap` (no -p), for tools/smoke/walk.sh: `python3 -I luminance.py FILE`.

A `uiautomator` dump has no colours, so a theme can only be told from a screenshot, and a screenshot cannot be fetched from a cloud
session (docs/07 §5.1). A NUMBER printed into the job log can: a light screen is far above 128 and a dark one far below. It is a
measure of the whole screen, status bar included, and says nothing about whether any single element is drawn in the right colour.

The raw format is a 16-byte header (width, height, pixel format, colour space; little-endian uint32) and then width*height RGBA
pixels. Anything else (a PNG, a truncated file, a size that does not match the header) is an error, exit 2, never a number.
"""
import struct
import sys


def main(path):
    with open(path, "rb") as f:
        data = f.read()
    if len(data) < 16:
        return None
    w, h, fmt, _space = struct.unpack("<IIII", data[:16])
    if fmt not in (1, 2) or w == 0 or h == 0 or len(data) < 16 + w * h * 4:
        return None
    px = data[16 : 16 + w * h * 4]
    # Every 37th pixel of every channel: cheap, and a theme is a property of most of the screen.
    r, g, b = px[0::148], px[1::148], px[2::148]
    n = min(len(r), len(g), len(b))
    if n == 0:
        return None
    return sum(0.299 * r[i] + 0.587 * g[i] + 0.114 * b[i] for i in range(n)) / n


if __name__ == "__main__":
    if len(sys.argv) != 2:
        print(__doc__)
        sys.exit(2)
    v = main(sys.argv[1])
    if v is None:
        sys.exit(2)
    print(round(v))
