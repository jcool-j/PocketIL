#!/usr/bin/env python3
"""Smoke-check actual compositor pixels and ordered navigation evidence."""
import re
import sys
from pathlib import Path


def log_checks(path):
    text = Path(path).read_text()
    markers = (
        'MAP_FRAME_READY scene=nav', 'NAV_SIM_ROUTE ', 'NAV_SIM_SHOT start',
        'NAV_SIM_SHOT mid', 'NAV_SIM_OFFROUTE_DETECTED', 'NAV_SIM_SHOT rerouting',
        'NAV_SIM_REROUTED ', 'NAV_SIM_SHOT recovered', 'NAV_SIM_ARRIVED ',
        'NAV_SIM_SHOT arrived', 'NAV_SIM_DONE',
    )
    cursor = 0
    for marker in markers:
        if text.count(marker) != 1:
            raise SystemExit(f'Expected one occurrence of {marker}')
        offset = text.find(marker, cursor)
        if offset < 0:
            raise SystemExit(f'Out of order: {marker}')
        cursor = offset + len(marker)
    before, after = text.split('NAV_SIM_REROUTED ', 1)
    for phase in (before, after):
        remaining = [int(m) for m in re.findall(r'NAV_SIM_STATE [^\n]* remaining=(\d+)', phase)]
        if len(remaining) < 5 or remaining[0] - remaining[-1] < 50:
            raise SystemExit(f'No sustained progress: {remaining}')
    if int(re.search(r'NAV_SIM_ARRIVED remaining=(\d+)', text)[1]) > 25:
        raise SystemExit('Arrival outside expected distance')
    print('Confirmed navigation milestones, route progress and arrival')


def image_checks(path):
    from PIL import Image
    with Image.open(path) as img:
        if img.format != 'PNG' or img.size != (1080, 2400):
            raise SystemExit(f'Unexpected screenshot size or format: {img.size} {img.format}')
        rgb = img.convert('RGB')

        def matches(box, color):
            return sum(all(abs(a - b) <= 8 for a, b in zip(pixel, color))
                       for pixel in rgb.crop(box).getdata())

        banner = matches((0, 0, 1080, 600), (11, 87, 208))
        route = matches((160, 650, 920, 1800), (26, 115, 232))
        if banner < 5000 or route < 250:
            raise SystemExit(f'Missing navigation banner or map route: {banner=} {route=}')
        print(f'Confirmed navigation banner and route: {banner=} {route=}')


if __name__ == '__main__':
    if sys.argv[1] == '--log':
        log_checks(sys.argv[2])
    else:
        image_checks(sys.argv[1])
