#!/usr/bin/env bash
set -euo pipefail
signer=${1:?pass apksigner path}
output=${2:?pass release APK directory}
# SHA-256 from apksigner verify on the signed app-latest Android APK.
# A signing-key rotation must update this deliberately with an install/upgrade plan.
expected=cb0028150362313daeb9f9d556f66d21671f4a2a260c0668ae6c32675304ba6d
for abi in arm64-v8a armeabi-v7a universal; do
    apk="$output/app-$abi-release.apk"
    [[ -s "$apk" ]] || { printf 'Missing APK: %s\n' "$apk" >&2; exit 1; }
done
shopt -s nullglob
for apk in "$output"/*-release.apk; do
    certs=$("$signer" verify --print-certs "$apk")
    # Build Tools use either numbered signers or per-scheme signer lines.
    # Reject malformed signer digests; repeated scheme lines may share one cert.
    digest=$(awk '
        /^(Signer #[0-9]+ |V[0-9]+(\.[0-9]+)? Signer: )certificate SHA-256 digest:/ {
            if ($0 !~ /^(Signer #[0-9]+ |V[0-9]+(\.[0-9]+)? Signer: )certificate SHA-256 digest: [[:xdigit:]]+[[:space:]]*$/ || length($NF) != 64) bad = 1
            else print tolower($NF)
        }
        END { if (bad) exit 1 }
    ' <<< "$certs" | sort -u) || { printf 'Malformed release signer output: %s\n' "$apk" >&2; exit 1; }
    [[ "$digest" == "$expected" ]] || { printf 'Wrong or missing release signer: %s\n' "$apk" >&2; exit 1; }
    printf 'Verified PocketIL signer: %s\n' "$apk"
done
