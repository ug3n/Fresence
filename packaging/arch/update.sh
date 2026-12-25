#!/usr/bin/env bash
# usage: update.sh <tag> <checksums.txt>
# The release job runs it, commits this folder and takes the only stdout line as the commit subject.
set -euo pipefail

TAG="$1"
SUMS="$(realpath "$2")"
cd "$(dirname "$0")"

sum_of() {
    awk -v name="$1" '$2 == name { print $1; found = 1 } END { exit !found }' "$SUMS"
}

set_var() {
    sed -i "s|^$1=.*|$1=$2|" PKGBUILD
}

set_var pkgver "${TAG#v}"
set_var pkgrel 1
set_var _sha_desktop_amd64 "$(sum_of fresence-desktop-linux-amd64.tar.gz)"
set_var _sha_notices "$(sum_of fresence-third-party-notices.txt)"
set_var _sha_license "$(sha256sum < LICENSE | cut -d' ' -f1)"
set_var _sha_desktop_entry "$(sha256sum < fresence.desktop | cut -d' ' -f1)"
echo "fresence-bin ${TAG#v}"
