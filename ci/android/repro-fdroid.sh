#!/usr/bin/env bash
set -euo pipefail
mode=${1:?direct-a, direct-b or fdroid-recipe}
report=${2:?report directory}
project=$(git rev-parse --show-toplevel)
commit=$(git rev-parse HEAD)
# Match the stable source timestamp used by fdroidserver.
export SOURCE_DATE_EPOCH=$(git log -1 --format=%ct)
app=io.github.jcool_j.pocketil
cd "$project"
[[ -z $(git status --porcelain) ]] || { echo 'Expected a clean source checkout' >&2; exit 1; }
if [[ -n ${POCKETIL_KEYSTORE+x}${POCKETIL_KEYSTORE_PASSWORD+x}${POCKETIL_KEY_ALIAS+x}${POCKETIL_KEY_PASSWORD+x} ]]; then
  echo 'Signing variables must not exist in a reproducibility job' >&2; exit 1
fi
version=$(sed -n 's/^[[:space:]]*versionName = "\([0-9.]*\)"$/\1/p' app/build.gradle.kts)
code=$(sed -n 's/^[[:space:]]*versionCode = \([0-9]*\)$/\1/p' app/build.gradle.kts)
[[ $version =~ ^[0-9]+\.[0-9]+\.[0-9]+$ && $code =~ ^[0-9]+$ ]]

case "$mode" in
  direct-a|direct-b)
    gradle --no-daemon --no-build-cache :app:assembleFdroidRelease
    apk_dir="$project/app/build/outputs/apk/fdroid/release"
    ;;
  fdroid-recipe)
    trial=$(mktemp -d)
    trap 'rm -rf "$trial"' EXIT
    mkdir "$trial/metadata"
    gradle_path=$(command -v gradle)
    cat > "$trial/config.yml" <<CFG
sdk_path: "$ANDROID_HOME"
gradle: "$trial/gradle-for-fdroid"
CFG
    cat > "$trial/gradle-for-fdroid" <<WRAP
#!/usr/bin/env bash
exec "$gradle_path" --no-daemon --no-build-cache "\$@"
WRAP
    chmod +x "$trial/gradle-for-fdroid"
    cat > "$trial/metadata/$app.yml" <<RECIPE
Categories:
  - Navigation
License: GPL-3.0-only
SourceCode: https://github.com/jcool-j/PocketIL
IssueTracker: https://github.com/jcool-j/PocketIL/issues
RepoType: git
Repo: "$project"

Builds:
  - versionName: '$version'
    versionCode: $code
    commit: $commit
    subdir: app
    gradle:
      - fdroid
    ndk: 27.3.13750724

AutoUpdateMode: None
UpdateCheckMode: None
CurrentVersion: '$version'
CurrentVersionCode: $code
RECIPE
    (
      cd "$trial"
      # F-Droid's standalone build reads SOURCE_DATE_EPOCH before its own
      # checkout. Scan first so fdroidserver prepares an independent clone.
      fdroid scanner -e "$app:$code"
      [[ $(git -C "build/$app" rev-parse HEAD) == "$commit" ]]
      fdroid build --test --stop --no-refresh --no-tarball "$app:$code"
    )
    apk_dir="$trial/tmp"
    ;;
  *) echo "Unknown method: $mode" >&2; exit 2 ;;
esac

bash ci/android/verify-fdroid-apk.sh "$apk_dir"
mapfile -t apks < <(find "$apk_dir" -maxdepth 1 -name '*.apk' -type f -print)
[[ ${#apks[@]} -eq 1 ]]
mkdir -p "$report"
python3 - "${apks[0]}" "$report" "$commit" "$mode" <<'PY'
import hashlib
import json
import sys
import zipfile
from pathlib import Path

apk, report = map(Path, sys.argv[1:3])
sha256 = hashlib.sha256(apk.read_bytes()).hexdigest()
(report / 'sha256.txt').write_text(sha256 + '\n')
(report / 'build.json').write_text(json.dumps({
    'head': sys.argv[3], 'method': sys.argv[4], 'size_bytes': apk.stat().st_size,
    'sha256': sha256,
}, indent=2) + '\n')
with zipfile.ZipFile(apk) as z:
    entries = [dict(name=entry.filename, size=entry.file_size,
                    sha256=hashlib.sha256(z.read(entry)).hexdigest(),
                    compressed_size=entry.compress_size, offset=entry.header_offset,
                    mtime=entry.date_time, method=entry.compress_type)
               for entry in z.infolist()]
    (report / 'apk-members.json').write_text(json.dumps(entries, indent=2) + '\n')
print(sys.argv[4], sha256)
PY
