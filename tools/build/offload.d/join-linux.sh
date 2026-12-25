#!/bin/bash
# Turns a Linux PC into an offload host: Ubuntu 24.04 in a systemd-nspawn container on the PC's network.
# First run: sudo bash join-linux.sh. It installs itself as fresence-offload: status, pause [time], resume, update, uninstall.
set -euo pipefail

base='@BASE@'
machine=fresence-offload
user=fresence
port=2222
minimum_ram_gb=11
memory_share=60
processor_share=75
state=/var/lib/fresence-offload
created_flag=$state/created-machine
paused_until=$state/paused-until
log=/var/log/fresence-offload-join.log
machines=/var/lib/machines
nspawn_config=/etc/systemd/nspawn/$machine.nspawn
unit=systemd-nspawn@$machine.service
unit_dropin=/etc/systemd/system/$unit.d/fresence.conf
resume_unit=fresence-offload-resume
control=/usr/local/sbin/fresence-offload
tray_dir=/usr/local/lib/fresence-offload
tray_autostart=/etc/xdg/autostart/fresence-offload-tray.desktop
sudoers=/etc/sudoers.d/fresence-offload
updates=$state/update
signature_namespace=fresence-offload-update
images=https://cloud-images.ubuntu.com/releases/noble/release
owner="$(sed -E 's#^[a-z]+://([^:/]+).*#\1#' <<<"$base")"
rich_rule="rule family=ipv4 source address=$owner port port=$port protocol=tcp accept"

[[ $EUID -eq 0 ]] || exec sudo bash "$0" "$@"

if [[ -t 1 ]]; then
  tty=1 bold=$'\e[1m' dim=$'\e[2m' reset=$'\e[0m' accent=$'\e[38;5;77m' red=$'\e[38;5;203m' amber=$'\e[38;5;221m'
else
  tty='' bold='' dim='' reset='' accent='' red='' amber=''
fi
spinner=(⠋ ⠙ ⠹ ⠸ ⠼ ⠴ ⠦ ⠧ ⠇ ⠏)

columns() { local c; c=$(tput cols 2>/dev/null) || c=80; echo $((c > 100 ? 100 : c)); }
duration() {
  local s=$1
  if ((s >= 3600)); then printf '%dh %02dm' $((s / 3600)) $((s % 3600 / 60))
  elif ((s >= 60)); then printf '%dm %02ds' $((s / 60)) $((s % 60))
  else printf '%ds' "$s"; fi
}
header() {
  printf '\n  %s◉%s  %sFRESENCE%s  %sbuild host%s\n' "$accent" "$reset" "$bold" "$reset" "$dim" "$reset"
  [[ -z ${1:-} ]] || printf '     %s%s%s\n' "$dim" "$1" "$reset"
  echo
}
# A coloured bar on the left of every line, so the block stands out in a scrolled terminal.
panel() {
  local color=$1 title=$2
  shift 2
  printf '\n  %s▌ %s%s%s\n' "$color" "$bold" "$title" "$reset"
  local line
  for line in "$@"; do printf '  %s▌%s %s\n' "$color" "$reset" "$line"; done
}

in_machine() { systemd-run --machine="$machine" --quiet --wait --pipe "$@"; }
ssh_answers() { [[ "$(timeout 3 bash -c "exec 3<>/dev/tcp/127.0.0.1/$port && head -c 4 <&3" 2>/dev/null)" == SSH- ]]; }
is_paused() { ! systemctl is-enabled -q "$unit" 2>/dev/null; }

firewall_open() {
  if command -v ufw >/dev/null && grep -q '^Status: active' <<<"$(ufw status)"; then
    ufw allow from "$owner" to any port "$port" proto tcp >/dev/null && echo "ufw lets only $owner in on port $port"
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state &>/dev/null; then
    firewall-cmd -q --permanent --add-rich-rule="$rich_rule" && firewall-cmd -q --reload && echo "firewalld lets only $owner in on port $port"
  else
    echo "No ufw or firewalld is active: port $port answers the whole network, its ssh server lets in only the owner's key"
  fi
}

firewall_close() {
  if command -v ufw >/dev/null && grep -q '^Status: active' <<<"$(ufw status)"; then
    ufw delete allow from "$owner" to any port "$port" proto tcp >/dev/null 2>&1 || true
  elif command -v firewall-cmd >/dev/null && firewall-cmd --state &>/dev/null; then
    { firewall-cmd -q --permanent --remove-rich-rule="$rich_rule" && firewall-cmd -q --reload; } 2>/dev/null || true
  fi
}

cancel_resume() {
  systemctl stop "$resume_unit.timer" 2>/dev/null || true
  systemctl reset-failed "$resume_unit.timer" "$resume_unit.service" 2>/dev/null || true
  rm -f "$paused_until"
}

switch_off() {
  systemctl disable --now "$unit" 2>/dev/null || true
  firewall_close
}

switch_on() {
  firewall_open
  systemctl enable --now machines.target "$unit" >/dev/null 2>&1
}

wait_until() {
  local label=$1 limit=$2 frame=0 started=$SECONDS
  shift 2
  until "$@"; do
    ((SECONDS - started < limit)) || return 1
    [[ -z $tty ]] || printf '\r  %s%s%s  %s %s%s%s\e[K' "$accent" "${spinner[frame++ % 10]}" "$reset" "$label" "$dim" "$(duration $((SECONDS - started)))" "$reset"
    sleep 0.5
  done
  [[ -z $tty ]] || printf '\r\e[K'
}

gi_installed() { python3 -c 'import gi; gi.require_version("Gio", "2.0")' 2>/dev/null; }

install_gi() {
  if command -v apt-get >/dev/null; then DEBIAN_FRONTEND=noninteractive apt-get install -y -q python3-gi
  elif command -v dnf >/dev/null; then dnf install -y python3-gobject
  elif command -v zypper >/dev/null; then zypper -n install python3-gobject
  elif command -v pacman >/dev/null; then pacman -S --noconfirm --needed python-gobject
  else return 1
  fi
}

# Prints one note line. The icon runs as the account that ran sudo and switches through the commands the sudoers rule lists.
install_tray() {
  local person=${SUDO_USER:-} file name
  if [[ -z $person || $person == root ]]; then echo "No tray icon: run this with sudo from your own account to get one"; return 0; fi
  gi_installed || { install_gi >>"$log" 2>&1 && gi_installed; } || { echo "No tray icon: python3-gi is missing and could not be installed"; return 0; }
  mkdir -p "$tray_dir"
  for file in tray-linux.py:@SHA_TRAY_LINUX@ tray-off.svg:@SHA_SVG_OFF@ tray-idle.svg:@SHA_SVG_IDLE@ tray-working.svg:@SHA_SVG_WORKING@; do
    name=${file%%:*}
    curl -fsS -m 30 -o "$state/$name" "$base/$name" || { echo "No tray icon: could not download $name"; return 0; }
    [[ "$(sha256sum "$state/$name" | cut -d' ' -f1)" == "${file#*:}" ]] || { echo "No tray icon: $name does not match its hash, tell the owner"; return 0; }
    install -m 644 "$state/$name" "$tray_dir/$name"
  done
  printf '%s ALL=(root) NOPASSWD: %s status --tray, %s pause, %s pause 2h, %s resume, %s update\n' \
    "$person" "$control" "$control" "$control" "$control" "$control" >"$sudoers.new"
  chmod 440 "$sudoers.new"
  visudo -cqf "$sudoers.new" && mv "$sudoers.new" "$sudoers" || { rm -f "$sudoers.new"; echo "No tray icon: the sudoers rule did not pass visudo"; return 0; }
  mkdir -p "$(dirname "$tray_autostart")"
  printf '[Desktop Entry]\nType=Application\nName=Fresence build host\nExec=python3 %s/tray-linux.py\nNoDisplay=true\n' "$tray_dir" >"$tray_autostart"
  systemd-run --user --machine="$person@" --quiet --collect python3 "$tray_dir/tray-linux.py" >>"$log" 2>&1 || true
  echo "The icon next to the clock shows the state and switches it, Update there brings the owner's fixes"
}

remove_tray() {
  pkill -f "$tray_dir/tray-linux.py" 2>/dev/null || true
  rm -rf "$tray_dir" "$tray_autostart" "$sudoers"
}

stats_lines() { in_machine --uid="$user" bash -c "f=/home/$user/.local/share/fresence-offload/stats.sh; [[ -x \$f ]] && \$f" 2>/dev/null; }

# Sets kind (off, broken, idle, working), state_line and stats, the lines of stats.sh after its state line.
read_state() {
  stats=()
  if is_paused; then
    kind=off state_line="Paused"
    if [[ -f $paused_until ]] && (($(cat "$paused_until") > $(date +%s))); then
      state_line="Paused until $(date -d "@$(cat "$paused_until")" '+%H:%M, %a')"
    fi
  elif ! systemctl is-active -q "$unit"; then
    kind=broken state_line="On, but the container is not running: resume starts it"
  elif ! ssh_answers; then
    kind=broken state_line="On, but ssh does not answer on port $port yet: wait a minute or resume"
  else
    mapfile -t stats < <(stats_lines)
    kind=idle state_line=${stats[1]:-Waiting for a build}
    [[ ${stats[0]:-} == state=working ]] && kind=working || state_line="On, ${state_line,}"
    stats=("${stats[@]:2}")
  fi
}

show_status() {
  header
  local kind state_line stats line
  read_state
  local -A colors=([off]=$amber [broken]=$red [idle]=$accent [working]=$accent)
  printf '  %s●%s %s%s%s\n\n' "${colors[$kind]}" "$reset" "$bold" "$state_line" "$reset"
  for line in "${stats[@]}"; do
    [[ $line == *": "* ]] && printf '    %s%-12s%s %s\n' "$dim" "${line%%: *}" "$reset" "${line#*: }"
  done
  printf '    %s%-12s%s %s%% of memory, %s of %s processors\n' "$dim" "Limit" "$reset" "$memory_share" $(($(nproc) * processor_share / 100)) "$(nproc)"
  printf '\n    %ssudo fresence-offload pause [30m|2h]   resume   status --watch   update   uninstall%s\n\n' "$dim" "$reset"
}

action="${1:-}"
if [[ -z $action && $(basename "$0") == fresence-offload ]]; then action=status; fi
[[ -n $action ]] || action="join"
case "$action" in
  status)
    if [[ ${2:-} == --tray ]]; then
      read_state
      [[ $kind == broken ]] && echo state=idle || echo "state=$kind"
      printf '%s\n' "$state_line" "${stats[@]}"
      exit 0
    fi
    if [[ ${2:-} == --watch ]]; then
      while true; do out="$(show_status)"; printf '\e[H\e[2J%s\n    %sCtrl+C to leave%s\n' "$out" "$dim" "$reset"; sleep 3; done
    fi
    show_status
    exit 0 ;;
  pause)
    cancel_resume
    switch_off
    if [[ -n ${2:-} ]]; then
      microseconds=$(systemd-analyze timespan "$2" 2>/dev/null | awk '/μs:/ {print $2}') || true
      [[ $microseconds =~ ^[0-9]+$ ]] || { echo "Not a time: $2. Examples: 30m, 2h, 1h30m."; exit 1; }
      systemd-run --quiet --unit="$resume_unit" --on-active="$2" --timer-property=AccuracySec=30s "$control" resume >/dev/null
      echo $(($(date +%s) + microseconds / 1000000)) >"$paused_until"
    fi
    show_status
    echo "  A build running now moves to another machine."
    exit 0 ;;
  resume)
    cancel_resume
    switch_on
    wait_until "Starting" 120 ssh_answers || { systemctl restart "$unit"; wait_until "Restarting" 120 ssh_answers || true; }
    show_status
    exit 0 ;;
  update)
    command -v ssh-keygen >/dev/null || { echo "Update needs ssh-keygen (package openssh-client) to check the owner's signature."; exit 1; }
    rm -rf "$updates"
    mkdir -p "$updates"
    curl -fsS -m 30 -o "$updates/join-linux.sh" "$base/join-linux.sh" && curl -fsS -m 30 -o "$updates/join-linux.sh.sig" "$base/join-linux.sh.sig" ||
      { echo "The owner's PC does not answer at $base, try again when he is online."; exit 1; }
    echo "fresence $(cat "$state/key.pub")" >"$updates/signers"
    ssh-keygen -Y verify -f "$updates/signers" -I fresence -n "$signature_namespace" -s "$updates/join-linux.sh.sig" <"$updates/join-linux.sh" >/dev/null 2>&1 ||
      { echo "The update is not signed by the owner's key, nothing changed. Tell the owner."; exit 1; }
    exec bash "$updates/join-linux.sh" refresh ;;
  refresh)
    install -m 755 "$0" "$control"
    echo "Updated."
    install_tray
    exit 0 ;;
  uninstall)
    read -r -p "This removes the build container and everything in it. Type yes to go on: " answer </dev/tty
    [[ $answer == yes ]] || exit 1
    cancel_resume
    switch_off
    remove_tray
    if [[ -f $created_flag ]]; then machinectl remove "$machine" 2>/dev/null || rm -rf "${machines:?}/$machine"; fi
    rm -rf "$nspawn_config" "$(dirname "$unit_dropin")" "$state" "$control"
    systemctl daemon-reload
    echo "Removed. $log stays for reference."
    exit 0 ;;
  join) ;;
  *) echo "Usage: fresence-offload [status [--watch]|pause [30m|2h]|resume|update|uninstall]"; exit 1 ;;
esac

[[ -f $0 ]] || { echo "Download join-linux.sh, check its hash and run it as a file: sudo bash join-linux.sh"; exit 1; }
mkdir -p "$state" "$machines"
chmod 700 "$state"
: >"$log"
output=$state/step-output

labels=("Checking this PC" "Downloading Ubuntu 24.04" "Starting the build container" "Setting up the build user" "Registering with the owner")
marks=() times=()
current=-1 started=0 frame=0 drawn=0 detail='' percent='' step_pid=''
notes=()

draw() {
  [[ -n $tty ]] || return 0
  local width i glyph line time filled bar
  width=$(columns)
  ((drawn == 0)) || printf '\e[%dA' "$drawn"
  drawn=0
  for i in "${!labels[@]}"; do
    case ${marks[i]:-todo} in
      done) glyph="$accent✓$reset" time=${times[i]} ;;
      fail) glyph="$red✗$reset" time=${times[i]} ;;
      run) glyph="$accent${spinner[frame % 10]}$reset" time=$(duration $((SECONDS - started))) ;;
      *) glyph="$dim○$reset" time='' ;;
    esac
    case ${marks[i]:-todo} in
      todo) line="$dim${labels[i]}$reset" ;;
      run) line="$bold${labels[i]}$reset" ;;
      *) line=${labels[i]} ;;
    esac
    printf '\e[K  %s  %s%*s%s%s%s\n' "$glyph" "$line" $((width - 14 - ${#labels[i]})) '' "$dim" "$time" "$reset"
    drawn=$((drawn + 1))
    if [[ ${marks[i]:-} == run ]]; then
      if [[ -n $percent ]]; then
        filled=$((percent * 28 / 100))
        printf -v bar '%*s' "$filled" ''
        bar="$accent${bar// /━}$reset$dim"
        printf -v line '%*s' $((28 - filled)) ''
        bar="$bar${line// /─}$reset"
        printf '\e[K     %s %3d%%  %s%s%s\n' "$bar" "$percent" "$dim" "${detail:0:$((width - 45))}" "$reset"
      else
        printf '\e[K     %s%s%s\n' "$dim" "${detail:0:$((width - 8))}" "$reset"
      fi
      drawn=$((drawn + 1))
    fi
  done
  printf '\e[J'
}

begin() {
  current=$1 started=$SECONDS detail='' percent=''
  marks[current]=run
  printf '\n== %s\n' "${labels[current]}" >>"$log"
  [[ -n $tty ]] || echo "[$((current + 1))/${#labels[@]}] ${labels[current]}"
  draw
}

finish() {
  marks[current]="done"
  times[current]=$(duration $((SECONDS - started)))
  draw
}

send_log() { curl -fsS -m 10 --data-binary @"$log" -H 'Content-Type: text/plain' "$base/log" >/dev/null 2>&1 || true; }

fail() {
  trap - ERR INT
  set +e
  [[ -z $step_pid ]] || { pkill -TERM -P "$step_pid"; kill "$step_pid"; } 2>/dev/null
  ((current < 0)) || { marks[current]=fail; times[current]=$(duration $((SECONDS - started))); }
  draw
  printf '\nFAILED: %s\n' "$*" >>"$log"
  local tail_lines=()
  [[ ! -s $output ]] || mapfile -t tail_lines < <(tail -n 12 "$output" | sed 's/\x1b\[[0-9;]*[a-zA-Z]//g' | cut -c1-$(($(columns) - 6)))
  panel "$red" "FAILED" "$*" "" "${tail_lines[@]/#/$dim}" "" "The log went to the owner. It is also in $log."
  echo
  send_log
  printf '\e[?25h'
  exit 1
}
trap 'fail "line $LINENO: $BASH_COMMAND"' ERR
trap 'fail "Stopped with Ctrl+C. Running it again continues from here."' INT
trap 'printf "\e[?25h"' EXIT
[[ -z $tty ]] || printf '\e[?25l'

# Runs a command in the background with its output in the step file and the log, and redraws the step until it ends.
run() {
  local progress=$1 pid status
  shift
  : >"$output"
  "$@" </dev/null >"$output" 2>&1 &
  pid=$! step_pid=$!
  while kill -0 "$pid" 2>/dev/null; do
    detail=$(tail -c 4000 "$output" | tr '\r' '\n' | sed 's/\x1b\[[0-9;]*[a-zA-Z]//g' | tr -d '\000-\010\013-\037' | grep -v '^[[:space:]]*$' | tail -n 1) || true
    [[ $progress == - ]] || "$progress"
    frame=$((frame + 1))
    draw
    sleep 0.15
  done
  wait "$pid" && status=0 || status=$?
  cat "$output" >>"$log"
  return "$status"
}

rootfs_total=1
rootfs_progress() {
  local size
  size=$(stat -c %s "$state/rootfs.partial" 2>/dev/null) || size=0
  percent=$((size * 100 / rootfs_total))
  detail="$((size / 1048576)) of $((rootfs_total / 1048576)) MB"
}

# apt prints a Get, an Unpacking and a Setting up line per package; the Android tools come after it.
setup_progress() {
  local packages steps
  packages=$(grep -oE '[0-9]+ newly installed' "$output" | tail -1 | cut -d' ' -f1) || true
  [[ -n $packages && $packages -gt 0 ]] || { percent=0; return; }
  steps=$(grep -cE '^(Get:|Unpacking |Setting up )' "$output") || true
  percent=$((steps * 90 / (packages * 3)))
  ((percent < 90)) || percent=90
  ! grep -q 'Android command-line tools' "$output" || percent=95
}

header "Lends this PC to the owner's Gradle builds. 10-20 minutes, keep this window open."
draw

begin 0
case "$(uname -m)" in
  x86_64) arch=amd64 ;;
  aarch64) arch=arm64 ;;
  *) fail "Builds need an x86_64 or arm64 processor, this one is $(uname -m)." ;;
esac
[[ -d /run/systemd/system ]] || fail "This PC does not run systemd, which the build container needs."
ram_gb=$(awk '/^MemTotal/ {print int($2 / 1048576)}' /proc/meminfo)
((ram_gb >= minimum_ram_gb)) || fail "This PC has $ram_gb GB of memory, builds need at least 12 GB."
[[ ! -d $machines/$machine || -f $created_flag ]] || fail "A container named $machine is already on this PC and this script did not make it, so it is left alone. Ask the owner what to do."
if ! systemctl is-active -q "$unit" && [[ -n "$(ss -Hltn "sport = :$port")" ]]; then
  fail "Port $port is taken by another program on this PC: $(ss -Hltnp "sport = :$port" | head -1)"
fi
if ! command -v systemd-nspawn >/dev/null || ! command -v machinectl >/dev/null; then
  detail="Installing systemd-container"
  if command -v apt-get >/dev/null; then run - env DEBIAN_FRONTEND=noninteractive NEEDRESTART_MODE=a bash -c 'apt-get update -q && apt-get install -y -q systemd-container'
  elif command -v dnf >/dev/null; then run - dnf install -y systemd-container
  elif command -v zypper >/dev/null; then run - zypper -n install systemd-container
  else fail "Install systemd-nspawn with your package manager (package systemd-container) and run this again."
  fi || fail "Could not install systemd-container."
fi
echo "memory_gb=$ram_gb processors=$(nproc) arch=$arch distro=\"$(sed -n 's/^PRETTY_NAME=//p' /etc/os-release | tr -d '"')\" $(systemctl --version | head -1)" >>"$log"
finish

begin 1
root="$machines/$machine"
if [[ ! -d $root ]]; then
  touch "$created_flag"
  rootfs="ubuntu-24.04-server-cloudimg-$arch-root.tar.xz"
  expected=$(curl -fsS --retry 3 "$images/SHA256SUMS" | awk -v f="*$rootfs" '$2 == f {print $1}') || fail "Could not reach cloud-images.ubuntu.com."
  rootfs_total=$(curl -fsSIL "$images/$rootfs" | tr -d '\r' | awk 'tolower($1) == "content-length:" {n = $2} END {print n + 0}')
  ((rootfs_total > 0)) || rootfs_total=1
  run rootfs_progress curl -fsSL --retry 3 -o "$state/rootfs.partial" "$images/$rootfs" || fail "The Ubuntu download failed."
  [[ "$(sha256sum "$state/rootfs.partial" | cut -d' ' -f1)" == "$expected" ]] || fail "The Ubuntu download does not match its published hash."
  percent='' detail="Unpacking"
  rm -rf "$root.partial"
  mkdir "$root.partial"
  run - tar -xJf "$state/rootfs.partial" -C "$root.partial" --numeric-owner || fail "Unpacking Ubuntu failed."
  mv "$root.partial" "$root"
  rm "$state/rootfs.partial"
fi
[[ ! -d $root/etc/cloud ]] || touch "$root/etc/cloud/cloud-init.disabled"
# The container shares the PC's network: these would answer on the PC's port 22 and DNS stub, or fight over its interfaces.
if [[ ! -f $root/etc/ssh/sshd_config.d/fresence.conf ]]; then
  rm -f "$root/etc/systemd/system/sockets.target.wants/ssh.socket" "$root/etc/systemd/system/ssh.service.requires/ssh.socket" "$root/etc/systemd/system/multi-user.target.wants/ssh.service"
fi
[[ "$(readlink "$root/etc/systemd/system/ssh.socket")" != /dev/null ]] || rm "$root/etc/systemd/system/ssh.socket"
for masked in systemd-networkd.service systemd-networkd.socket systemd-resolved.service snapd.service snapd.socket multipathd.service; do
  ln -sf /dev/null "$root/etc/systemd/system/$masked"
done
finish

begin 2
mkdir -p "$(dirname "$nspawn_config")" "$(dirname "$unit_dropin")"
cat >"$nspawn_config" <<CONF
[Exec]
Boot=yes
PrivateUsers=pick
ResolvConf=replace-host

[Files]
PrivateUsersOwnership=auto

[Network]
VirtualEthernet=no
CONF
cat >"$unit_dropin" <<CONF
[Service]
MemoryMax=$memory_share%
CPUQuota=$(($(nproc) * processor_share))%
Restart=on-failure
RestartSec=10
CONF
systemctl daemon-reload
cancel_resume
notes+=("$(firewall_open)")
systemctl enable machines.target "$unit" >/dev/null 2>&1
systemctl restart "$unit"
detail="Booting Ubuntu, the first start maps its files to a private user range"
wait_for_container() { for _ in $(seq 90); do in_machine true 2>/dev/null && return 0; sleep 2; done; in_machine true; }
run - wait_for_container || fail "The container did not start: $(systemctl status "$unit" --no-pager -n 5 | tail -3 | tr '\n' ' ')"
finish

begin 3
staged=()
for file in host-setup.sh:@SHA_HOST_SETUP@ key.pub:@SHA_KEY@ stats.sh:@SHA_STATS@; do
  name=${file%%:*}
  curl -fsS -m 30 -o "$state/$name" "$base/$name" || fail "Could not download $name from the owner's PC."
  [[ "$(sha256sum "$state/$name" | cut -d' ' -f1)" == "${file#*:}" ]] || fail "$name does not match the hash inside join-linux.sh. Stop here and tell the owner."
  staged+=("$(base64 -w0 "$state/$name")")
done
cat >"$state/setup.sh" <<SETUP
set -euo pipefail
trap 'echo "setup failed at line \$LINENO: \$BASH_COMMAND" >&2' ERR
cd "\$(mktemp -d)"
echo ${staged[0]} | base64 -d >host-setup.sh
echo ${staged[1]} | base64 -d >key.pub
echo ${staged[2]} | base64 -d >stats.sh
bash host-setup.sh $user $port "file://\$PWD/key.pub" >/tmp/host-key
su - $user -c 'mkdir -p ~/.local/share/fresence-offload'
install -o $user -g $user -m 755 stats.sh /home/$user/.local/share/fresence-offload/stats.sh
tail -1 /tmp/host-key
SETUP
setup_inside() { in_machine bash -c "$(<"$state/setup.sh")" >"$state/host-key"; }
percent=0
run setup_progress setup_inside || fail "Host setup failed."
host_key=$(tail -1 "$state/host-key")
[[ $host_key =~ ^ssh-ed25519\  ]] || fail "Host setup ended without the ssh host key."
install -m 755 "$0" "$control"
notes+=("$(install_tray)")
finish

begin 4
wait_for_ssh() { for _ in $(seq 30); do ssh_answers && return 0; echo "Waiting for ssh on port $port"; sleep 2; done; return 1; }
run - wait_for_ssh || fail "ssh inside the container does not answer on port $port."
send_log
in_machine --uid="$user" tee "/home/$user/join.log" <"$log" >/dev/null || true
name=$(hostname)
body=$(printf '{"name":"%s","user":"%s","port":%d,"hostKey":"%s"}' "$name" "$user" "$port" "$host_key")
status=$(curl -sS -m 15 -o /dev/null -w '%{http_code}' -H 'Content-Type: application/json' --data "$body" "$base/register") || status=000
[[ $status != 403 ]] || fail "The board refused this link. Everything here is installed: if the owner sees this PC on his board you are done, otherwise run join-linux.sh again when he says."
[[ $status == 200 ]] || fail "Registering with the owner's PC failed (HTTP $status)."
finish

panel "$accent" "DONE" "This PC builds for the owner now, as $name." "${notes[@]}" "" \
  "${bold}sudo fresence-offload${reset}            is it on, what it builds, today's numbers" \
  "${bold}sudo fresence-offload pause 2h${reset}   stop for two hours, no time means until resume" \
  "${bold}sudo fresence-offload resume${reset}" \
  "${bold}sudo fresence-offload update${reset}     takes the owner's fixes to this script and the icon" \
  "${bold}sudo fresence-offload uninstall${reset}  removes everything" \
  "" "A sleeping PC builds nothing: keep it plugged in and awake when you lend it."
echo
