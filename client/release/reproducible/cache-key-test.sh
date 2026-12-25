#!/usr/bin/env bash
# Checks of cache-key.sh on a scratch copy of the native tree.
# usage: cache-key-test.sh <repo root>
set -euo pipefail

here=$(dirname "$(realpath "$0")")
repo=$(realpath "$1")
scratch=$(mktemp -d)
trap 'rm -rf "$scratch"' EXIT
mkdir -p "$scratch/client/engine/core"
cp -r "$repo/client/engine/core/native" "$scratch/client/engine/core/native"
rm -rf "$scratch/client/engine/core/native/target"

key() { "$here/cache-key.sh" "$scratch" "${1:-x86_64-unknown-linux-gnu}" "${2:---release}"; }
fail() { echo "FAIL: $1" >&2; exit 1; }

base=$(key)
[ "$base" = "$(key)" ] || fail "the key is not stable"

src=$(find "$scratch/client/engine/core/native/src" -name '*.rs' | LC_ALL=C sort | head -1)
echo "// edit" >>"$src"
edited=$(key)
[ "$edited" != "$base" ] || fail "an edit of $src with Cargo.lock unchanged left the key"

[ "$(key aarch64-linux-android)" != "$edited" ] || fail "the target is not in the key"
[ "$(key x86_64-unknown-linux-gnu --debug)" != "$edited" ] || fail "the flags are not in the key"
[ "$(FRESENCE_RELEASE=1 key)" = none ] || fail "a release build has a key"
echo "ok"
