# Bash helpers for server-qa repro scripts: export QA_RUN=<run dir>; source tools/run/server.d/qa/lib.sh.
# $QA_RUN/proxy.txt is the output of `tools/run/server qa proxy`; room state of a script lives in $QA_ST.
QA_REPO="$(cd "$(dirname "$(readlink -f "${BASH_SOURCE[0]}")")/../../../.." && pwd)"
QA_PORT="${DEV_SERVER_PORT:-18090}"
: "${QA_RUN:?set QA_RUN to the run dir}"
QA_ST="${QA_ST:-$(mktemp -d)}"
mkdir -p "$QA_ST"

qa() { "$QA_REPO/unsynced/dev/qa" -upstream "http://127.0.0.1:$QA_PORT" -origin "http://10.0.2.2:$QA_PORT" "$@"; }

# proxy <name>: base address of a test account; a new name registers on its first request
proxy() { echo "$(head -1 "$QA_RUN/proxy.txt" | sed 's#/as/<name>$##')/as/$1"; }

# rpc <name|address> <pkg.v1.Service/Method> [json]: Connect JSON call, prints the body, then the HTTP status
rpc() {
  local base="$1"; [[ "$base" == http* ]] || base=$(proxy "$1")
  curl -s -w '\n%{http_code}\n' -X POST -H 'Content-Type: application/json' -d "${3:-{\}}" "$base/fresence.$2"
}

account() { qa keys "$1" | jq -r .account; }

# decode <proto type> <base64>: decode fresence.rooms.v1.LogEntry "$bytes"
decode() {
  local f; f=$(mktemp); echo "$2" | base64 -d > "$f"
  (cd "$QA_REPO" && go tool buf convert proto --type "$1" --from "$f#format=binpb" --to -#format=json)
  rm -f "$f"
}

# link <name> <seq> <prev hash> '<body json>': AppendLink signed by name, e.g. '{"close":{}}'
link() {
  local l; l=$(jq -n --arg s "$2" --arg p "$3" --argjson b "$4" '{seq:$s,prev:$p} + $b' | qa sign "$1" link)
  rpc "${AS:-$1}" identity.v1.AccountService/AppendLink "$(jq -n --arg acc "$(account "$1")" --argjson l "$l" \
    '{accountId:$acc,signedLink:{link:$l.link,signer:$l.signer,sig:$l.sig}}')"
  echo "$l" | jq -r .hash > "$QA_ST/$1.chain"
}

genesis() { qa keys "$1" | jq -r .genesis.hash; }

# add_device <owner> <device> <seq> <prev hash>; devices are named <owner>:<what>
add_device() { link "$1" "$3" "$4" "$(jq -n --argjson d "$(qa keys "$2" | jq .device)" '{addDevice:{device:$d}}')"; }

# close_account <name> <seq> [prev hash, default genesis]
close_account() { link "$1" "$2" "${3:-$(genesis "$1")}" '{"close":{}}'; }

# device <name>: the device id rooms route to
device() { qa keys "$1" | jq -r .device.signKey; }

# new_room <name>: CreateGroup, prints the room id, fails loudly
new_room() {
  local r out
  r=$(head -c 32 /dev/urandom | base64)
  out=$(rpc "$1" rooms.v1.RoomService/CreateGroup "$(jq -n --arg g "$r" '{groupId:$g}')")
  [[ $(echo "$out" | tail -1) == 200 ]] || { echo "new_room failed for $1: $out" >&2; return 1; }
  echo 0 > "$QA_ST/$(hex "$r").epoch"; echo "$r"
}

# commit <by> <room> add|remove <member>: SendCommit with a bare MLS header, which is all the server reads; an added
# account acknowledges its welcome. Prints body and status. The sleep spaces the commits of a room.
commit() {
  local by=$1 r=$2 op=$3 who=$4 g epoch msg ref out
  g=$(hex "$r"); epoch=$(cat "$QA_ST/$g.epoch")
  msg=$(printf '0001000220%s%016x03000401020304' "$g" "$epoch" | xxd -r -p | base64 -w0)
  ref=$(jq -n --arg a "$(account "$who")" --arg d "$(device "$who")" '{accountId:$a,deviceId:$d}')
  sleep 2
  out=$(rpc "$by" rooms.v1.RoomService/SendCommit "$(jq -n --arg g "$r" --arg e "$epoch" --arg c "$msg" --arg op "$op" --argjson ref "$ref" \
    '{groupId:$g,epoch:$e,commit:$c} + if $op == "add"
      then {meta:{added:[$ref]},welcomes:[{to:$ref,keyPackageRef:"a3A=",welcome:"d2VsY29tZQ=="}]}
      else {meta:{removed:[$ref]}} end')")
  echo "$out"
  [[ $(echo "$out" | tail -1) == 200 ]] || return 1
  echo $((epoch + 1)) > "$QA_ST/$g.epoch"
  [[ $op != add ]] || ack_welcomes "$who"
}

ack_welcomes() {
  local ids
  ids=$(rpc "$1" rooms.v1.RoomService/GetWelcomes | head -1 | jq -c '[.welcomes[]?.id]')
  rpc "$1" rooms.v1.RoomService/AckWelcomes "$(jq -n --argjson i "$ids" '{joinedIds:$i}')" > /dev/null
}

# member_room <owner> <member...>: a room of owner with the members joined, prints the room id
member_room() {
  local owner=$1 r m; shift
  r=$(new_room "$owner") || return 1
  for m in "$@"; do commit "$owner" "$r" add "$m" > /dev/null || return 1; done
  echo "$r"
}

# create_upload <name> <room[,room]> <size> [key=value ...]: tus creation of a photo, prints the status, headers and body
create_upload() {
  local name=$1 rooms=$2 size=$3 meta pair; shift 3
  rooms=$(echo "$rooms" | tr '+/' '-_' | tr -d '=')
  meta="kind $(printf photo | base64),rooms $(printf %s "$rooms" | base64 -w0),ttl $(printf 3600 | base64)"
  for pair in "$@"; do meta+=",${pair%%=*} $(printf %s "${pair#*=}" | base64 -w0)"; done
  curl -si -X POST -H 'Tus-Resumable: 1.0.0' -H "Upload-Length: $size" -H "Upload-Metadata: $meta" "$(proxy "$name")/media/uploads/"
}

header() { tr -d '\r' | sed -n "s/^$1: //Ip"; }

# upload_path: the upload resource of a creation reply, what PATCH takes (the media id alone is not enough)
upload_path() { header Location | sed "s#.*/media/uploads/##"; }
# send_bytes <name> <upload path> <offset> <count>: PATCH of zero bytes, prints the status and headers
send_bytes() {
  head -c "$4" /dev/zero | curl -si -X PATCH -H 'Tus-Resumable: 1.0.0' -H "Upload-Offset: $3" \
    -H 'Content-Type: application/offset+octet-stream' --data-binary @- "$(proxy "$1")/media/uploads/$2"
}

# upload <name> <room> [key=value ...]: a finished 16 byte photo, prints its media id
upload() {
  local name=$1 room=$2 out id at; shift 2
  out=$(create_upload "$name" "$room" 16 "$@"); id=$(echo "$out" | header Media-Id); at=$(echo "$out" | upload_path)
  [[ -n "$id" ]] && send_bytes "$name" "$at" 0 16 | grep -q ' 204 ' || { echo "upload failed for $name: $out" >&2; return 1; }
  echo "$id"
}

# get_media <name> <media id>: GetMedia, prints the body and status
get_media() { rpc "$1" media.v1.MediaService/GetMedia "{\"mediaId\":\"$(echo "$2" | xxd -r -p | base64 -w0)\"}"; }

# account_hex <name>: the account id as upload metadata takes it
account_hex() { hex "$(account "$1")"; }

# subscribe <name> <outfile> [seconds]: Subscribe stream in the background with the current token
subscribe() {
  (cd "$QA_REPO" && timeout "${3:-20}" go tool grpcurl -plaintext -import-path protocol/protobuf/proto \
    -proto fresence/delivery/v1/delivery.proto \
    -H "authorization: Bearer $(curl -s "$(proxy "$1")/_qa/token")" -d '{}' "127.0.0.1:$QA_PORT" \
    fresence.delivery.v1.DeliveryService/Subscribe > "$2" 2>&1) &
}

# stand_log [since]: error-level lines, server faults and slow unary calls of the stand log
stand_log() {
  docker logs "${DEV_SERVER_PROJECT:-fresence-qa}-server-1" --since "${1:-10m}" 2>&1 |
    jq -c 'select(.level != "INFO" or (.code // "" | test("internal|unknown|unavailable|deadline"))
      or ((.duration_ms // 0) > 200 and (.procedure // "" | test("Subscribe$") | not)))'
}

hex() { echo "$1" | base64 -d | xxd -p -c 64; }

# db '<sql>': read-only query on the stand's Postgres, the oracle for side effects the API does not show
# (platform.outbox subjects, media.objects); ids as '\x'"$(hex "$id")"
db() {
  docker exec -e PGOPTIONS='-c default_transaction_read_only=on' "${DEV_SERVER_PROJECT:-fresence-qa}-postgres-1" \
    psql -U postgres -Atc "$1"
}
