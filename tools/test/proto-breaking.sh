#!/usr/bin/env bash
# The wire gate: buf breaking of protocol/protobuf/proto/ at HEAD against <base-ref>, red unless a commit subject carries "!"
# (tools/test/verify: base is the merge base with master; CI: the previous master commit). Subjects come from
# $PROTO_SUBJECTS (one per line, CI) or from git log <base-ref>..HEAD over the proto directory. fresence/local is ignored in protocol/protobuf/buf.yaml and checked by proto-local.sh.
set -euo pipefail
base="${1:?usage: proto-breaking.sh <base-ref>}"
cd "$(git rev-parse --show-toplevel)"

protos=(protocol/protobuf/proto protocol/proto proto)
found=
for dir in "${protos[@]}"; do
  git cat-file -e "$base:$dir" 2>/dev/null && found=1
done
[[ -n "$found" ]] || exit 0
[[ ! -f tools/test/proto-local.sh ]] || tools/test/proto-local.sh "$base" HEAD
if command -v buf >/dev/null; then buf=(buf); else buf=(go tool buf); fi

against=".git#ref=$base"
for dir in protocol/protobuf protocol; do
  if git cat-file -e "$base:$dir/buf.yaml" 2>/dev/null; then
    against=".git#ref=$base,subdir=$dir"
    break
  fi
done
out="$("${buf[@]}" breaking protocol/protobuf --against "$against" 2>&1)" && exit 0

subjects="${PROTO_SUBJECTS-$(git log --format=%s "$base..HEAD" -- "${protos[@]}")}"
if grep -qE '^[a-z]+(\([^)]*\))?!:' <<<"$subjects"; then
  echo "proto-breaking: breaking change allowed by a ! subject" >&2
  exit 0
fi
printf '%s\n' "$out" >&2
echo "proto-breaking: the wire changed incompatibly; mark the commit subject with ! (feat(proto)!: ...)" >&2
exit 1
