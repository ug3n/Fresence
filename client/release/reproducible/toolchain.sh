#!/usr/bin/env bash
# Installs the pinned JDKs, SDK platform and build-tools of the APK build. The verification image and the
# release workflow both run it, so a version changes here only.
# usage: toolchain.sh <jdk dir> <android sdk dir>
set -euo pipefail

jdk=$1
sdk=$2
tmp=$(mktemp -d)
trap 'rm -rf "$tmp"' EXIT

fetch() {
  curl -fsSL -o "$tmp/$2" "$1"
  echo "$3  $tmp/$2" | sha256sum -c --quiet -
}

temurin=https://github.com/adoptium
fetch "$temurin/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/OpenJDK25U-jdk_x64_linux_hotspot_25.0.5.1_2.tar.gz" \
  jdk25.tar.gz 760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0
fetch "$temurin/temurin17-binaries/releases/download/jdk-17.0.21.1%2B2/OpenJDK17U-jdk_x64_linux_hotspot_17.0.21.1_2.tar.gz" \
  jdk17.tar.gz 0b0ac5eab6db6abaec68c9913bcddb31321e5da411c45073d520d9c125e6f7b4
for v in 25 17; do
  mkdir -p "$jdk/$v"
  tar -xzf "$tmp/jdk$v.tar.gz" -C "$jdk/$v" --strip-components=1
done

google=https://dl.google.com/android/repository
fetch $google/platform-37.0_r02.zip platform.zip 840b23e827f96e64aea4c89a1194aac3dc5f6bad37edb231c5c795d890330e8d
fetch $google/build-tools_r36_linux.zip build-tools.zip 5d9ac77fb6ff43d9da518a337b4fcf8f9097113df531d99ccefe80ef7ce8250b
mkdir -p "$sdk/platforms" "$sdk/build-tools"
rm -rf "$sdk/platforms/android-37.0" "$sdk/build-tools/36.0.0"
unzip -q "$tmp/platform.zip" -d "$sdk/platforms"
# AGP counts a "37.0" platform as installed only with the package.xml that sdkmanager writes.
cat >"$sdk/platforms/android-37.0/package.xml" <<'XML'
<?xml version="1.0" encoding="UTF-8"?>
<repo:repository xmlns:repo="http://schemas.android.com/repository/android/common/02" xmlns:sdk="http://schemas.android.com/sdk/android/repo/repository2/04" xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance">
  <localPackage path="platforms;android-37.0">
    <type-details xsi:type="sdk:platformDetailsType">
      <api-level>37.0</api-level>
      <codename/>
      <extension-level>22</extension-level>
      <base-extension>true</base-extension>
      <layoutlib api="15"/>
    </type-details>
    <revision><major>2</major></revision>
    <display-name>Android SDK Platform 37.0</display-name>
  </localPackage>
</repo:repository>
XML
unzip -q "$tmp/build-tools.zip" -d "$tmp/build-tools"
mv "$tmp/build-tools"/* "$sdk/build-tools/36.0.0"
