#!/usr/bin/env bash
# usage: verify.sh <tag> <apk>
#          Builds the tag in the container with the build values read from the APK and compares every
#          entry of both APKs but the signature files. Exits 1 on any difference and keeps the work dir.
#        verify.sh natives <repo root> <apk-or-jar>... [--natives DIR]
#          Compares only the packaged natives with the container ones (DIR: out dir of a previous run).
set -euo pipefail

apk_entries() {
  mkdir "$2"
  unzip -q "$1" -d "$2"
  rm -f "$2"/META-INF/MANIFEST.MF "$2"/META-INF/*.SF "$2"/META-INF/*.RSA
}

verify_apk() {
  local tag=$1 apk repo work image line status=0
  apk=$(realpath "$2")
  repo=$(git -C "$(dirname "$(realpath "$0")")" rev-parse --show-toplevel)
  work=$(mktemp -d "${TMPDIR:-/var/tmp}/fresence-verify.XXXXXX")

  # A clone with a detached HEAD: the build writes the commit hash into META-INF/version-control-info.textproto.
  git clone -q --no-checkout "$repo" "$work/src"
  git -C "$work/src" checkout -q --detach "refs/tags/$tag"

  local values=()
  while IFS= read -r line; do
    [[ $line =~ ^FRESENCE_[A-Z_]+=. ]] && values+=(-e "${line//\\\\/\\}")
  done < <(unzip -p "$apk" fresence-build.properties)

  image=fresence-verify:$(git -C "$work/src" rev-parse --short=12 HEAD)
  docker build -q --target apk -t "$image" "$work/src/client/release/reproducible" >/dev/null
  mkdir "$work/natives"
  # The mounts of the release workflow's natives job: its paths enter the natives.
  docker run --rm "${values[@]}" -e SOURCE_DATE_EPOCH="$(git -C "$work/src" log -1 --format=%ct)" \
    -v "$work/src":/src -v "$work/natives":/out "$image" bash -c '
      trap "chown -R $1 /src /out" EXIT
      set -e
      /src/client/release/reproducible/natives.sh /src /out
      /src/client/release/reproducible/apk.sh /out "$2"
    ' build "$(id -u):$(id -g)" "${tag#v}" >"$work/build.log" 2>&1 || { echo "build failed, see $work/build.log" >&2; exit 2; }

  apk_entries "$apk" "$work/given"
  apk_entries "$work"/src/unsynced/app/build/androidApp/outputs/apk/github/release/*.apk "$work/built"
  diff -rq "$work/given" "$work/built" >"$work/diff.txt" || status=1
  if [ $status = 0 ]; then
    echo "equal $(find "$work/given" -type f | wc -l) entries"
    rm -rf "$work"
  else
    sed "s|$work/||g" "$work/diff.txt"
    echo "DIFFER, both APKs unpacked in $work"
  fi
  return $status
}

verify_natives() {
  local repo out='' image art entry found packed built status=0
  local artifacts=()
  repo=$(realpath "$1")
  shift
  while [ $# -gt 0 ]; do
    case $1 in
      --natives) out=$(realpath "$2"); shift 2 ;;
      *) artifacts+=("$1"); shift ;;
    esac
  done
  [ ${#artifacts[@]} -gt 0 ] || { echo "no artifact given" >&2; exit 2; }

  if [ -z "$out" ]; then
    out=$(mktemp -d)
    image=fresence-reproducible:$(git -C "$repo" rev-parse --short=12 HEAD)
    docker build -q --target natives -t "$image" "$repo/client/release/reproducible" >/dev/null
    docker run --rm -e SOURCE_DATE_EPOCH="$(git -C "$repo" log -1 --format=%ct)" \
      -v "$repo":/src:ro -v "$out":/out "$image" /src /out >/dev/null
  fi

  local -A want=(
    [lib/arm64-v8a/libfresence_mls.so]=arm64-v8a-libfresence_mls.so
    [lib/x86_64/libfresence_mls.so]=x86_64-libfresence_mls.so
    [linux-x86-64/libfresence_mls.so]=linux-x86-64-libfresence_mls.so
    [win32-x86-64/fresence_mls.dll]=win32-x86-64-fresence_mls.dll
  )

  for art in "${artifacts[@]}"; do
    found=0
    for entry in "${!want[@]}"; do
      unzip -Z1 "$art" "$entry" >/dev/null 2>&1 || continue
      found=1
      packed=$(unzip -p "$art" "$entry" | sha256sum | cut -d' ' -f1)
      built=$(sha256sum "$out/libs/${want[$entry]}" | cut -d' ' -f1)
      if [ "$packed" = "$built" ]; then
        echo "equal  $(basename "$art"):$entry $packed"
      else
        echo "DIFFER $(basename "$art"):$entry packed=$packed container=$built"
        status=1
      fi
    done
    [ $found = 1 ] || { echo "DIFFER $(basename "$art"): no native entry"; status=1; }
  done
  return $status
}

case ${1:-} in
  natives) [ $# -ge 3 ] || { sed -n '2,6p' "$0" >&2; exit 2; }; shift; verify_natives "$@" ;;
  *) [ $# -eq 2 ] || { sed -n '2,6p' "$0" >&2; exit 2; }; verify_apk "$@" ;;
esac
