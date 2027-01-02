#!/usr/bin/env bash
# Red when protocol/go/gen of <ref> is not what buf generates from protocol/protobuf of the same commit (tools/test/verify and CI).
set -euo pipefail
ref="${1:?usage: proto-generated.sh <ref>}"
cd "$(git rev-parse --show-toplevel)"

fresh="$(mktemp -d)"
trap 'rm -rf "$fresh"' EXIT
git archive "$ref" go.mod go.sum protocol/protobuf protocol/go/gen | tar -x -C "$fresh"
cp -r "$fresh/protocol/go/gen" "$fresh/committed"
if command -v buf >/dev/null; then buf=(buf); else buf=(go tool buf); fi
(cd "$fresh/protocol/protobuf" && "${buf[@]}" generate)

diff -ru "$fresh/committed" "$fresh/protocol/go/gen" >&2 && exit 0
echo "proto-generated: protocol/go/gen is not what its .proto files generate: (cd protocol/protobuf && go tool buf generate)" >&2
exit 1
