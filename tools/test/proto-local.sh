#!/usr/bin/env bash
# fresence/local is what a device keeps on disk: a number or name once written to some disk is never given to another
# field. Red when <new> removes a field or enum value of <old> without reserving its number, retypes one, or drops a
# reservation. There is no "!" escape:a reused number hangs or wipes an install. tools/hooks/pre-commit runs it on the staged tree, since a
# field added and reverted between two pushes is invisible to the range that proto-breaking.sh sees.
set -euo pipefail
old="${1:?usage: proto-local.sh <old-treeish> <new-treeish>}"
new="${2:?usage: proto-local.sh <old-treeish> <new-treeish>}"
source="$(cd "$(dirname "$(readlink -f "$0")")/../.." && pwd)"
repo="$(git rev-parse --show-toplevel)"
dir=protocol/protobuf/proto

git -C "$repo" cat-file -e "$old:$dir/fresence/local" 2>/dev/null || exit 0

tmp="$(mktemp -d)"
trap 'rm -rf "$tmp"' EXIT
for side in old new; do
  mkdir "$tmp/$side"
  git -C "$repo" archive "${!side}" "$dir" | tar -x -C "$tmp/$side"
done

config='{"version":"v2","modules":[{"path":"proto"}],"breaking":{"use":["FIELD_NO_DELETE_UNLESS_NUMBER_RESERVED","FIELD_WIRE_COMPATIBLE_TYPE","FIELD_WIRE_COMPATIBLE_CARDINALITY","ENUM_VALUE_NO_DELETE_UNLESS_NUMBER_RESERVED","RESERVED_MESSAGE_NO_DELETE","RESERVED_ENUM_NO_DELETE"]}}'
buf="$(command -v buf || go -C "$source" tool -n buf)"

cd "$tmp/new/protocol/protobuf"
status=0
out="$("$buf" breaking . --against "$tmp/old/protocol/protobuf" --config "$config" --against-config "$config" 2>&1)" || status=$?
((status == 0)) && exit 0
# 100 is buf's "found breaking changes"; the wire packages have their own gate with its own escape.
if ((status == 100)); then
  out="$(grep '^proto/fresence/local/' <<<"$out")" || exit 0
fi
printf '%s\n' "$out" >&2
echo "proto-local: keep the number and the name of a removed field reserved, and give a new field a number never used" >&2
exit 1
