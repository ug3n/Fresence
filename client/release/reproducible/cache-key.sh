#!/usr/bin/env bash
# Key of the prebuilt dev natives cache: the whole client/engine/core/native tree, the target and the build flags.
# A release build (FRESENCE_RELEASE=1) has no key and bypasses the cache.
# usage: cache-key.sh <repo root> <target> <flags>
set -euo pipefail

if [ "${FRESENCE_RELEASE:-}" = 1 ]; then
  echo none
  exit 0
fi

native=$(realpath "$1")/client/engine/core/native
tree=$(cd "$native" && find . -type f -not -path './fuzz/artifacts/*' -not -path './fuzz/corpus/*' -not -path './target/*' -print0 | LC_ALL=C sort -z | xargs -0 sha256sum | sha256sum | cut -d' ' -f1)
printf '%s\n%s\n%s\n' "$tree" "$2" "$3" | sha256sum | cut -d' ' -f1
