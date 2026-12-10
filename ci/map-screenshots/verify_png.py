#!/usr/bin/env python3
"""Smoke test the compositor output, not a brittle full-image golden."""
from PIL import Image
import sys

with Image.open(sys.argv[1]) as png:
    if png.format != "PNG" or png.size != (1080, 2400):
        raise SystemExit(f"Not the expected device PNG: {png.format} {png.size}")
    rgb = png.convert("RGB")
    # Count the style's blue water on the expected half of the map. This
    # rejects a stale capture of the other scene as well as a black surface.
    target = (0xAA, 0xD3, 0xF0)
    scene = sys.argv[2]
    if scene not in {"overview", "street"}:
        raise SystemExit(f"Unexpected scene: {scene}")

    def water(box):
        return sum(abs(r - target[0]) <= 8 and abs(g - target[1]) <= 8 and
                   abs(b - target[2]) <= 8 for (r, g, b) in rgb.crop(box).getdata())

    left = water((160, 750, 500, 1470))
    right = water((580, 750, 920, 1470))
    expected, other = (left, right) if scene == "overview" else (right, left)
    if expected < 2000 or expected < 3 * other:
        raise SystemExit(f"Wrong water for {scene}: left={left}, right={right}")
    print(f"Confirmed {scene} fixture water: left={left}, right={right}")
