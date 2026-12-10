#!/usr/bin/env bash
set -euo pipefail
root=$(git rev-parse --show-toplevel)
source_root="${MAP_QA_SOURCE:-$root}"
out="${RUNNER_TEMP:?}/pocketil-map-qa-build"
mkdir "$out"
# Copy only needed build inputs. The real checkout stays byte-for-byte unchanged.
mkdir "$out/app"
cp -r "$source_root/app/src" "$source_root/app/build.gradle.kts" "$source_root/app/proguard-rules.pro" "$out/app/"
cp "$source_root/build.gradle.kts" "$source_root/settings.gradle.kts" "$source_root/gradle.properties" "$out/"
ci="$root/ci/map-screenshots"
python3 "$ci/prepare_debug.py" "$out"
cp "$ci/CiMapQa.kt" "$ci/CiNavQa.kt" "$ci/CiSearchQa.kt" "$out/app/src/main/java/io/github/jcool_j/pocketil/map/"
# Even if invoked outside GitHub, do not pass release-signing inputs to Gradle.
unset POCKETIL_KEYSTORE POCKETIL_KEYSTORE_PASSWORD POCKETIL_KEY_ALIAS POCKETIL_KEY_PASSWORD
cd "$out"
gradle :app:assembleDebug --no-daemon --console=plain
apk=app/build/outputs/apk/debug/app-debug.apk
python3 - "$apk" <<'PY'
import sys
from zipfile import ZipFile
with ZipFile(sys.argv[1]) as apk:
    native = {name for name in apk.namelist() if name.startswith("lib/") and name.endswith(".so")}
    abis = {name.split("/")[1] for name in native}
    assert abis == {"x86_64"}, (abis, sorted(native))
    assert any("maplibre" in name.lower() for name in native), sorted(native)
    print("Debug APK native libs:", *sorted(native), sep="\n  ")
PY
