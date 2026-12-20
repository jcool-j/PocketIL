#!/usr/bin/env bash
set -euo pipefail
out=${1:?output directory}
mkdir -p "$out"
gradle :app:assembleGithubDebug --no-daemon
cp app/build/outputs/apk/github/debug/app-github-universal-debug.apk "$out/old.apk"
cp app/build.gradle.kts "$out/original.gradle.kts"
trap 'cp "$out/original.gradle.kts" app/build.gradle.kts; rm -f "$out/original.gradle.kts"' EXIT
python3 - app/build.gradle.kts "$out/next.json" <<'PY'
import json, re, sys
from pathlib import Path
gradle, meta = map(Path, sys.argv[1:])
s = gradle.read_text()
code = int(re.search(r'versionCode\s*=\s*(\d+)', s).group(1)) + 1
name = re.search(r'versionName\s*=\s*"([\d.]+)"', s).group(1)
major, minor, patch = map(int, name.split('.'))
name = f'{major}.{minor}.{patch + 1}'
s = re.sub(r'versionCode\s*=\s*\d+', f'versionCode = {code}', s, count=1)
s = re.sub(r'versionName\s*=\s*"[\d.]+"', f'versionName = "{name}"', s, count=1)
gradle.write_text(s)
meta.write_text(json.dumps({'name': name, 'code': code}))
PY
gradle :app:assembleGithubDebug --no-daemon
cp app/build/outputs/apk/github/debug/app-github-universal-debug.apk "$out/next.apk"
python3 - "$out" <<'PY'
import hashlib, json, sys
from pathlib import Path
d = Path(sys.argv[1])
apk = (d / 'next.apk').read_bytes()
meta = d / 'next.json'
meta.write_text(json.dumps({**json.loads(meta.read_text()), 'size': len(apk),
                           'digest': hashlib.sha256(apk).hexdigest()}))
PY

# Reuse the installer emulator for the map flow on PRs only.
if [[ ${GITHUB_EVENT_NAME:-} == pull_request ]]; then
    gradle :app:assembleGithubDebugAndroidTest --no-daemon
    tests=app/build/outputs/apk/androidTest/github/debug
    apk="$tests/app-github-debug-androidTest.apk"
    if [[ ! -f "$apk" ]]; then apk="$tests/app-github-universal-debug-androidTest.apk"; fi
    cp "$apk" "$out/map-test.apk"
fi
