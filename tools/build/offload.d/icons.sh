#!/usr/bin/env bash
# Draws tray-{off,idle,working}.svg for the Linux tray and .ico for the Windows tray from tray-icon.svg (shapes dumped by tools/generate/m3shapes); the files are committed, rerun after editing the svg.
# White on the dark tile like the Fresence icon; the state is brightness, the prompt cursor and a corner badge: off is dim with pause bars,
# idle is the plain mark, working is brighter with a block cursor and a dot.
set -euo pipefail
cd "$(dirname "$0")"

underscore='<line x1="134" y1="144" x2="150" y2="144"/>'
block='<rect x="133" y="130" width="15" height="22" rx="3" fill="#000" stroke="none"/>'
declare -A outer=([off]=.12 [idle]=.25 [working]=.4)
declare -A inner=([off]=.28 [idle]=.55 [working]=.85)
declare -A center=([off]=.4 [idle]=1 [working]=1)
declare -A cursor=([off]="$underscore" [idle]="$underscore" [working]="$block")

disc='<circle cx="196" cy="196" r="48" fill="#1F2026"/>'
pause="$disc"'<circle cx="196" cy="196" r="40" fill="#8A8A90"/><rect x="183" y="181" width="10" height="30" rx="3" fill="#1F2026"/><rect x="199" y="181" width="10" height="30" rx="3" fill="#1F2026"/>'
dot="$disc"'<circle cx="196" cy="196" r="40" fill="#fff"/><circle cx="196" cy="196" r="15" fill="#1F2026"/>'
declare -A badge=([off]="$pause" [idle]="" [working]="$dot")

work="$(mktemp -d)"
trap 'rm -rf "$work"' EXIT
for state in off idle working; do
  sed -e "s|@RING_OUTER@|${outer[$state]}|" -e "s|@RING_INNER@|${inner[$state]}|" -e "s|@CENTER@|${center[$state]}|" \
    -e "s|@CURSOR@|${cursor[$state]}|" -e "s|@BADGE@|${badge[$state]}|" tray-icon.svg >"tray-$state.svg"
  sizes=()
  for size in 16 20 24 32 48; do
    rsvg-convert -w "$size" -h "$size" "tray-$state.svg" -o "$work/$state-$size.png"
    sizes+=("$work/$state-$size.png")
  done
  magick "${sizes[@]}" "tray-$state.ico"
done
