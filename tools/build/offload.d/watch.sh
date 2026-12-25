#!/usr/bin/env bash
# Runs on the host next to an offloaded build (host_script in tools/build/gradle) and stops what would otherwise hang there:
# the build once its ssh session is gone, so it no longer holds a host slot, and a gradle client whose daemon exited
# without the result reaching it. WSL's mirrored loopback can lose that last message; the client then waits forever on
# a socket that still reads as established.
set -u
run="$1" session="$2"

descendants() {
  local child
  for child in $(pgrep -P "$1"); do
    echo "$child"
    descendants "$child"
  done
}

daemon_gone() {
  local peers port
  peers="$(ss -Htnp state established | grep -F "pid=$1," | awk '{print $4}' | grep -E '127\.0\.0\.1\]?:' | sed 's/.*://')"
  [[ -n "$peers" ]] || return 1
  for port in $peers; do
    [[ -z "$(ss -Htln "sport = :$port")" ]] || return 1
  done
}

declare -A strikes
while kill -0 "$run" 2>/dev/null; do
  sleep 15 >/dev/null 2>&1
  if ! kill -0 "$session" 2>/dev/null; then
    # shellcheck disable=SC2046
    kill -TERM $(descendants "$run") "$run" 2>/dev/null
    exit 0
  fi
  for client in $(descendants "$run"); do
    ps -o args= -p "$client" | grep -q gradle-wrapper.jar || continue
    if daemon_gone "$client"; then strikes[$client]=$((${strikes[$client]:-0} + 1)); else strikes[$client]=0; fi
    if ((strikes[$client] >= 2)); then
      echo "tools/build/gradle: the gradle client on $(hostname) lost its daemon, stopping it" >&2
      kill -TERM "$client"
    fi
  done
done
