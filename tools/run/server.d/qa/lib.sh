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
now() { date -u +%Y-%m-%dT%H:%M:%S.%NZ; }

# decode <proto type> <base64>: decode fresence.rooms.v1.Event "$bytes"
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

# new_room <name> [author chain seq]: CreateRoom, prints the room id, fails loudly
new_room() {
  local e r
  e=$(jq -n --arg a "$(account "$1")" --arg s "${2:-0}" --arg at "$(now)" '{seq:"0",author:$a,authorChainSeq:$s,at:$at,create:{}}' | qa sign "$1" event)
  r=$(rpc "$1" rooms.v1.RoomService/CreateRoom "$(jq -n --argjson e "$e" '{create:{event:$e.event,signer:$e.signer,sig:$e.sig}}')" | head -1 | jq -r .roomId)
  [[ -n "$r" && "$r" != null ]] || { echo "new_room failed for $1" >&2; return 1; }
  local k=${r//\//_}; echo 1 > "$QA_ST/$k.seq"; echo "$r" > "$QA_ST/$k.prev"; echo "$r"
}

# ev <name> <room> <author chain seq> '<body json>' [qa sign flags]: AppendEvent at the room head,
# prints body and status, advances the head on 200. AS=<name> sends it with another account's token.
ev() {
  local n=$1 r=$2 cs=$3 body=$4; shift 4
  local k=${r//\//_} seq prev e out
  seq=$(cat "$QA_ST/$k.seq"); prev=$(cat "$QA_ST/$k.prev")
  e=$(jq -n --arg r "$r" --arg s "$seq" --arg p "$prev" --arg a "$(account "$n")" --arg cs "$cs" --arg at "$(now)" --argjson b "$body" \
    '{roomId:$r,seq:$s,prev:$p,author:$a,authorChainSeq:$cs,at:$at} + $b' | qa sign "$n" event "$@")
  out=$(rpc "${AS:-$n}" rooms.v1.RoomService/AppendEvent "$(jq -n --arg r "$r" --argjson e "$e" \
    '{roomId:$r,event:{event:$e.event,signer:$e.signer,sig:$e.sig,verifierSig:($e.verifierSig//"")}}')")
  echo "$out"
  if [[ $(echo "$out" | tail -1) == 200 ]]; then echo $((seq + 1)) > "$QA_ST/$k.seq"; echo "$e" | jq -r .hash > "$QA_ST/$k.prev"; fi
}

secret() { head -c 32 /dev/urandom | base64; }

# invite <name> <room> <chain seq> <secret> [max uses]: appends an Invite, prints its seq
invite() {
  local seq; seq=$(cat "$QA_ST/${2//\//_}.seq")
  ev "$1" "$2" "$3" "$(jq -n --arg v "$(qa verifier invite "$4" | jq -r .verifier)" --argjson m "${5:-5}" \
    '{invite:{verifier:$v,expiresAt:((now+3600)|todate),maxUses:$m}}')" >&2
  echo "$seq"
}

# join <name> <room> <chain seq> <invite seq> <secret>
join() { ev "$1" "$2" "$3" "{\"join\":{\"inviteSeq\":\"$4\"}}" -invite "$5"; }

# member_room <owner> <member...>: a room of owner with the members joined, prints the room id
member_room() {
  local owner=$1 r s i m; shift
  r=$(new_room "$owner") || return 1; s=$(secret); i=$(invite "$owner" "$r" 0 "$s" 50)
  for m in "$@"; do join "$m" "$r" 0 "$i" "$s" > /dev/null; done
  echo "$r"
}

# subscribe <name> <outfile> [seconds]: Subscribe stream in the background with the current token
subscribe() {
  (cd "$QA_REPO" && timeout "${3:-20}" go tool grpcurl -plaintext -import-path proto -proto fresence/delivery/v1/delivery.proto \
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
# (rooms.deleted_rooms, rooms.gone_accounts, platform.outbox subjects); ids as '\x'"$(hex "$id")"
db() {
  docker exec -e PGOPTIONS='-c default_transaction_read_only=on' "${DEV_SERVER_PROJECT:-fresence-qa}-postgres-1" \
    psql -U postgres -Atc "$1"
}
