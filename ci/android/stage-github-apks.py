#!/usr/bin/env python3
"""Keep the public GitHub APK names stable after adding product flavors."""
import json
from pathlib import Path
import shutil
import sys

src, dest = map(Path, sys.argv[1:])
metadata = json.loads((src / 'output-metadata.json').read_text())
expected = {'arm64-v8a', 'armeabi-v7a', 'universal'}
if metadata.get('variantName') != 'githubRelease':
    raise SystemExit('Expected githubRelease variant')
artifacts = {}
for element in metadata['elements']:
    filters = element['filters']
    if not filters and element['type'] == 'UNIVERSAL':
        abi = 'universal'
    elif len(filters) == 1 and filters[0]['filterType'] == 'ABI':
        abi = filters[0]['value']
    else:
        raise SystemExit(f'Unexpected GitHub APK output: {element}')
    file = element['outputFile']
    if abi not in expected or abi in artifacts or Path(file).name != file or not file.endswith('.apk'):
        raise SystemExit(f'Unexpected or duplicate GitHub APK: {abi}')
    artifacts[abi] = src / file
if set(artifacts) != expected or not all(f.is_file() for f in artifacts.values()):
    raise SystemExit('Expected exactly the three GitHub APK variants')
dest.mkdir(parents=True, exist_ok=True)
for abi, file in artifacts.items():
    shutil.copyfile(file, dest / f'app-{abi}-release.apk')
