# shellcheck shell=bash
# Other machines over tailscale ssh or plain ssh, sourced by tools/build/gradle and tools/run/win. The caller sets
# ROOT and OFFLOAD_HOST. A host keeps its own repo in unsynced/offload of the main checkout, at the same path relative to its home.
# Hosts joined through the board are the Host blocks of OFFLOAD_SSH_CONFIG (tools/build/offload_hosts.py writes it), reached by plain ssh.
OFFLOAD_MAIN="$(cd "$(git -C "$ROOT" rev-parse --path-format=absolute --git-common-dir)/.." && pwd)"
OFFLOAD_DIR="${OFFLOAD_MAIN#"$HOME"/}/unsynced/offload"
OFFLOAD_SSH_CONFIG="$OFFLOAD_MAIN/unsynced/board/offload-ssh-config"
OFFLOAD_UNREACHED=255
# This box could not send the run: no host is at fault.
OFFLOAD_UNSENT=254
OFFLOAD_DROP_SECONDS=2
OFFLOAD_CONNECT_FAIL_SECONDS=8

# offload_log <event> [key=value ...]: one journal line (journalctl -t fresence-offload) with who ran it and how loaded the box was.
offload_log() {
  local session="${CLAUDE_CODE_SESSION_ID:-${CODEX_COMPANION_SESSION_ID:-}}"
  logger -t fresence-offload "$* pid=$$ session=${session:0:8} root=${ROOT#"$OFFLOAD_MAIN"} load=$(cut -d' ' -f1 /proc/loadavg)" || true
}

# Multi-line output as one quoted field.
offload_flat() {
  printf '"%s"' "$(tr '\n"' '|'"'" <<<"$1" | cut -c1-400)"
}

joined_hosts() {
  [[ -f "$OFFLOAD_SSH_CONFIG" ]] && awk '/^Host /{print $2}' "$OFFLOAD_SSH_CONFIG"
  return 0
}

OFFLOAD_OPPORTUNISTIC_MARK='# opportunistic'

# A joined PC whose user switches it off: its Host block carries the line "# opportunistic" (Hosts.add writes it).
host_opportunistic() {
  [[ -f "$OFFLOAD_SSH_CONFIG" ]] &&
    awk -v host="$OFFLOAD_HOST" -v mark="$OFFLOAD_OPPORTUNISTIC_MARK" \
      '/^Host /{inside = ($2 == host)} inside && $0 ~ "^[ \t]*" mark "[ \t]*$" {found = 1} END {exit !found}' "$OFFLOAD_SSH_CONFIG"
}

host_ssh() {
  if joined_hosts | grep -qxF "$OFFLOAD_HOST"; then echo "ssh -F $OFFLOAD_SSH_CONFIG"; else echo "tailscale ssh"; fi
}

# The Host block of a joined host sends ssh through mss-proxy.py; a command first tries the LAN address with no proxy, and
# the one retry after a connect failure takes the proxy route. Bulk transfers (rsync, git) stay on the proxy route.
host_ssh_direct() {
  if joined_hosts | grep -qxF "$OFFLOAD_HOST"; then echo "ssh -F $OFFLOAD_SSH_CONFIG -o ProxyCommand=none"; else host_ssh; fi
}

# The host's login shell may be fish, so the script travels as base64 to a bash there, on ssh's stdin: as an argument a script past
# 128 KB (MAX_ARG_STRLEN) made timeout fail with "Argument list too long". The host decodes it into a file for bash: as the argument
# of bash -c the same script failed the exec of bash there.
# A tailscale ssh session has no XDG_RUNTIME_DIR and the host's ~/.ssh/config expands it, so every ssh from the script (the VM guest) failed.
# sshd on the host drops connections past MaxStartups when many runs connect at once; the dropped ssh exits 255 within a second,
# before the script started, so it is tried once more after a short random wait.
on_host() {
  local script='export XDG_RUNTIME_DIR=${XDG_RUNTIME_DIR:-/run/user/$(id -u)}'$'\n'"$1" encoded payload remote status=0 started=$SECONDS first second limit=$OFFLOAD_DROP_SECONDS
  first="$(host_ssh_direct)" second="$(host_ssh)"
  [[ "$first" == "$second" ]] || limit=$OFFLOAD_CONNECT_FAIL_SECONDS
  encoded="$(base64 -w0 <<<"$script")"
  payload='f=$(mktemp) && trap "rm -f \"$f\"" EXIT HUP TERM && base64 -d >"$f" && { bash "$f" </dev/null; exit $?; }'
  remote="bash -c '$payload'"
  timeout "${2:-${OFFLOAD_MAX_SECONDS:-10800}}" $first "$OFFLOAD_HOST" "$remote" <<<"$encoded" || status=$?
  if ((status == OFFLOAD_UNREACHED && SECONDS - started < limit)); then
    ((SECONDS - started >= OFFLOAD_DROP_SECONDS)) || sleep $((RANDOM % 3 + 1))
    status=0
    timeout "${2:-${OFFLOAD_MAX_SECONDS:-10800}}" $second "$OFFLOAD_HOST" "$remote" <<<"$encoded" || status=$?
    offload_log offload_ssh_retry host="$OFFLOAD_HOST" route="$([[ "$first" == "$second" ]] && echo same || echo proxy)" retry_status=$status
  fi
  return "$status"
}

# The tree with everything uncommitted goes to the host as a commit object no local ref points to; prints the commit.
snapshot_tree() {
  local index tree="" status=0
  index="$(mktemp)" || return 1
  cp "$(git -C "$ROOT" rev-parse --path-format=absolute --git-path index)" "$index" &&
    GIT_INDEX_FILE="$index" git -C "$ROOT" add -A &&
    tree="$(GIT_INDEX_FILE="$index" git -C "$ROOT" write-tree)" || status=1
  rm -f "$index"
  ((status == 0)) && git -C "$ROOT" commit-tree "$tree" -p HEAD -m offload
}

push_tree() {
  local ref="$1" commit
  commit="$(snapshot_tree)" || return $OFFLOAD_UNSENT
  push_commit "$commit" "$ref" 2>/dev/null || {
    on_host "test -d $OFFLOAD_DIR/.git || { mkdir -p $OFFLOAD_DIR && git -C $OFFLOAD_DIR init -q; }" >&2 &&
      # unsynced/ is ignored by info/exclude, not .gitignore, and pool worktrees there hold whole builds.
      rsync -e "$(host_ssh)" "$OFFLOAD_MAIN/.git/info/exclude" "$OFFLOAD_HOST:$OFFLOAD_DIR/.git/info/exclude" &&
      push_commit "$commit" "$ref"
  } || return $OFFLOAD_UNREACHED
  echo "$commit"
}

# The last tag goes along: the build reads its version with git describe.
push_commit() {
  local tag refs=("$1:$2")
  tag="$(git -C "$ROOT" describe --tags --abbrev=0 HEAD 2>/dev/null)" && refs+=("refs/tags/$tag:refs/tags/$tag")
  GIT_SSH_COMMAND="$(host_ssh)" GIT_SSH_VARIANT=simple git -C "$ROOT" push -q "$OFFLOAD_HOST:$OFFLOAD_DIR" "${refs[@]}"
}

# Single-quoted: the host expands $HOME.
# shellcheck disable=SC2016,SC2034
OFFLOAD_GO_PATH='/usr/local/go/bin:$HOME/.local/share/fresence-offload/go/bin'
# shellcheck disable=SC2016,SC2034
OFFLOAD_RUST_PATH='$HOME/.cargo/bin'
OFFLOAD_RUST_TARGETS="x86_64-pc-windows-gnu aarch64-linux-android x86_64-linux-android"

# :core:test builds the MLS library with cargo (client/engine/core/build.gradle.kts). rustup goes into the ssh user's home with the
# toolchain pinned in client/engine/core/native/rust-toolchain.toml; rustup-init is checked against the sha256 file next to it on
# static.rust-lang.org. The cc linker comes from host-setup.sh.
rust_toolchain_file() {
  local file="$ROOT/client/engine/core/native/rust-toolchain.toml"
  [[ -f "$file" ]] || file="$ROOT/app/core/native/rust-toolchain.toml"
  echo "$file"
}

ensure_rust() {
  local channel base
  channel="$(awk -F'"' '/^channel/ {print $2; exit}' "$(rust_toolchain_file)")"
  [[ "$channel" =~ ^[0-9]+\.[0-9]+\.[0-9]+$ ]] || { echo "ensure_rust: no pinned channel" >&2; return 1; }
  base=https://static.rust-lang.org/rustup/dist/x86_64-unknown-linux-gnu
  on_host "
set -e
[[ \"\$(uname -m)\" == x86_64 ]]
export PATH=\"\$HOME/.cargo/bin:\$PATH\"
if command -v rustup >/dev/null; then
  rustup toolchain install $channel --profile minimal --no-self-update
  rustup target add --toolchain $channel $OFFLOAD_RUST_TARGETS
  exit 0
fi
share=\"\$HOME/.local/share/fresence-offload\"
mkdir -p \"\$share\"
tmp=\"\$(mktemp -d \"\$share/rust-install.XXXXXX\")\"
trap 'rm -rf \"\$tmp\"' EXIT
curl -fsSL --proto '=https' --tlsv1.2 $base/rustup-init -o \"\$tmp/rustup-init\"
curl -fsSL --proto '=https' --tlsv1.2 $base/rustup-init.sha256 -o \"\$tmp/rustup-init.sha256\"
want=\"\$(cut -d' ' -f1 \"\$tmp/rustup-init.sha256\")\"
[[ \"\$want\" =~ ^[0-9a-f]{64}\$ ]]
echo \"\$want  \$tmp/rustup-init\" | sha256sum -c --status
chmod +x \"\$tmp/rustup-init\"
\"\$tmp/rustup-init\" -y --no-modify-path --profile minimal --default-toolchain $channel -t ${OFFLOAD_RUST_TARGETS// /,}
" 900
}

# shellcheck disable=SC2016
rust_ready_command() {
  local channel
  channel="$(awk -F'"' '/^channel/ {print $2; exit}' "$(rust_toolchain_file)")"
  printf 'PATH=$PATH:%s; cargo --version && command -v cc && command -v x86_64-w64-mingw32-gcc && command -v x86_64-w64-mingw32-dlltool && rustup target list --installed --toolchain %s | grep -cxE "%s" | grep -qx %s' "$OFFLOAD_RUST_PATH" "$channel" "${OFFLOAD_RUST_TARGETS// /|}" "$(wc -w <<<"$OFFLOAD_RUST_TARGETS")"
}

# The host's ssh user has no root, so the official tarball of the go.mod version goes into its home.
# The checksum is read here from go.dev and checked on the host; a mismatch leaves no install.
ensure_go() {
  local version file sha
  version="$(awk '$1 == "go" {print $2; exit}' "$ROOT/go.mod")"
  file="go$version.linux-amd64.tar.gz"
  sha="$(curl -fsS 'https://go.dev/dl/?mode=json&include=all' | jq -r --arg f "$file" '[.[].files[] | select(.filename == $f) | .sha256][0] // empty')"
  [[ -n "$version" && "$sha" =~ ^[0-9a-f]{64}$ ]] || { echo "ensure_go: no checksum for $file" >&2; return 1; }
  on_host "
set -e
[[ \"\$(uname -m)\" == x86_64 ]]
share=\"\$HOME/.local/share/fresence-offload\"
mkdir -p \"\$share\"
tmp=\"\$(mktemp -d \"\$share/go-install.XXXXXX\")\"
trap 'rm -rf \"\$tmp\"' EXIT
curl -fsSL https://go.dev/dl/$file -o \"\$tmp/$file\"
echo '$sha  '\"\$tmp/$file\" | sha256sum -c --status
tar -C \"\$tmp\" -xzf \"\$tmp/$file\"
rm -rf \"\$share/go\"
mv \"\$tmp/go\" \"\$share/go\"
" 600
}
