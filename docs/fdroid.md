# PocketIL on F-Droid: release checklist

Status: preparation only. The review candidate is `0.7.5` (version code 19), above the public `0.7.4` (code 18). No fixed tag, F-Droid listing, or submission has been made. Do not use the GitHub `app-latest` APK as a reproduction reference.

## Build from source, without secrets

Use Temurin JDK 17.0.21.1+2, Gradle 8.10.2, Android SDK Platform 35, Build Tools 35.0.0 and NDK 27.3.13750724 (for native stripping), matching the draft PR workflow. Record package revisions in the first fdroiddata recipe and verify the recipe in F-Droid's build environment. The Android and Kotlin Gradle plugins are versioned in the root build file.

```sh
gradle --no-daemon :app:assembleFdroidRelease
bash ci/android/verify-fdroid-apk.sh
```

`app/build/outputs/apk/fdroid/release/` must contain exactly one unsigned APK. The `fdroid` variant does not compile the APK downloader/installer and declares no unknown-source install permission or APK FileProvider. F-Droid handles app updates; downloading and importing map packs remain available. The APK uses `io.github.jcool_j.pocketil`, the same application ID as the GitHub version.

The GitHub variant still publishes three signed release assets with the existing filenames. The F-Droid APK is not an input to that publication process. The branch neither publishes a reference APK nor touches the existing signing key.

## Verify the draft before signing

The PR-only reproducibility workflow builds the same exact head on two clean, independent runners and once through a local fdroiddata-style recipe using `fdroid build --test`. It compares whole-APK SHA-256 hashes and uploads only hash reports and ZIP-member diagnostics, never an APK. This verifies the candidate on the runners; it does not replace verification by F-Droid infrastructure.

## Fixed tags and retaining the developer signature

1. Once a release is separately approved, choose an unused `vX.Y.Z` matching `versionName`, and a `versionCode` greater than any installed PocketIL version that it is meant to replace. Tag the reviewed release commit once and do not move the tag. An existing tag is not silently reused. Keep `app-latest` only for the rolling GitHub updater.
2. At that tag, build `fdroidRelease` in two clean checkouts with the same pinned JDK, Gradle and Android SDK. Compare the unsigned outputs; investigate any difference before requesting inclusion. A local match is useful, but does not establish that F-Droid's independent build matches.
3. In the existing trusted release environment only, sign the verified **F-Droid flavor** with the existing PocketIL release signing key. Use Build Tools 34.0.0 for `apksigner` as recommended by F-Droid for signature copying, then verify the signed APK, package and version against the unsigned build and the signer against the current public APK. Run F-Droid's copy-and-verify comparison with an independently rebuilt unsigned APK before making the reference public. Preserve the verified signed reference as a separately named asset at the fixed tag, after release approval. Do not send the signing key or its passwords to F-Droid. The standard GitHub ABI release APKs have a different flavor and cannot be the reference.
4. In a separately approved fdroiddata merge request, point `Binaries` at the signed F-Droid-flavor reference asset on the fixed release and `AllowedAPKSigningKeys` at the verified release certificate SHA-256 fingerprint. Use `subdir: app`, `gradle: [fdroid]`, and the fixed tag for the build's `commit`. Start with an explicit build stanza; enable automated version updates only after tag, version-code, and reference-asset generation conventions are validated. Run F-Droid scanner, build and signature comparison in that environment before submitting. Do not add scanner exceptions without reviewing the exact dependency and its source.
5. Confirm an end-to-end in-place upgrade on a spare device from the current GitHub APK to the signed reference flavor, then verify map data and saved places still work, download/import still work, no internal APK updater appears, and the externally verified build retains the same signing certificate. If F-Droid cannot reproduce the reference, do not switch to F-Droid signing without the maintainer's choice. A build signed by a different key cannot upgrade the existing installation in place.

Before submission, review open-source native dependencies and their provenance, verify data-pack attribution and licenses, and confirm that no unapproved GTFS feed is included or offered. The listing must not imply map data is bundled in the APK. Add the official badge/link to the README only after the real F-Droid listing URL is live.

Official references: [Reproducible Builds](https://f-droid.org/docs/Reproducible_Builds/), [Build Metadata Reference](https://f-droid.org/docs/Build_Metadata_Reference/), [Inclusion Policy](https://f-droid.org/docs/Inclusion_Policy/), [Fastlane metadata](https://f-droid.org/docs/All_About_Descriptions_Graphics_and_Screenshots/).
