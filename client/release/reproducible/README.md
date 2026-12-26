# Reproducible builds

## Verify the Android APK

From a clone of the repository that has the release tag, with git, unzip and Docker:

    client/release/reproducible/verify.sh v1.2.3 fresence-android.apk

It reads the Firebase and Sentry values from `fresence-build.properties` inside the APK (they are public in any build), builds the tag in the `apk` stage of `Dockerfile` and compares every entry of the two APKs. Signature files and the signing block are not compared: the signing key is not public, `gh attestation verify` covers who built the file. `equal <n> entries` and exit 0 mean the APK is the source of the tag; a difference lists the entries, keeps both unpacked and exits 1.

The first run downloads the image, the SDK and the Gradle dependencies and takes tens of minutes. The Gradle daemon needs 3 GB of memory.

## What is pinned

`Dockerfile`: Debian bookworm by digest with apt on a snapshot, rustup and the Rust toolchain, Android NDK. `toolchain.sh`: JDK 25 and 17, SDK platform, build-tools, by checksum. The release workflow builds the natives in the `natives` stage and the APK with the same `toolchain.sh` and `apk.sh`. It takes the natives from the GitHub Actions cache when `client/engine/core/native/`, `Dockerfile` and `natives.sh` have not changed (`.github/actions/natives`); `verify.sh` always builds them.

## Natives only

    client/release/reproducible/verify.sh natives <repo> <apk-or-jar>...

compares the packaged `libfresence_mls` of an APK or a desktop jar with the container build.

The dev cache key is `:core:mlsNativeCacheKey`: hash of the whole `client/engine/core/native/` tree, the target and the flags; a build with `-PreleaseVersionName` has no key and does not use the cache.
