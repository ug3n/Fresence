#!/usr/bin/env bash
# The one Gradle invocation of the release APK, for the release workflow and for verify.sh.
# Needs JDK_DIR (of toolchain.sh) and ANDROID_HOME; signing and build values come from the environment.
# usage: apk.sh <natives dir> <version> [gradle task or option]...
set -euo pipefail

natives=$(realpath "$1")
version=$2
shift 2
client=$(dirname "$(dirname "$(dirname "$(realpath "$0")")")")

export JAVA_HOME=${JDK_DIR:?JDK_DIR is not set}/25
cd "$client"
./gradlew :androidApp:assembleGithubRelease -x lintVitalGithubRelease -x lintVitalPlayRelease \
  --no-build-cache \
  -Pfresence.mlsNatives="$natives" -PreleaseVersionName="$version" \
  -Porg.gradle.java.installations.auto-detect=false \
  -Porg.gradle.java.installations.auto-download=false \
  -Porg.gradle.java.installations.paths="$JDK_DIR/25,$JDK_DIR/17" \
  "$@"
