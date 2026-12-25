#!/usr/bin/env bash
# Turns a fresh Ubuntu (WSL2 or plain) into an offload host for tools/build/gradle. Run as root:
# host-setup.sh <user> <port> <public key URL>. Idempotent. The last line printed is the sshd host key, which the caller pins.
set -euo pipefail
trap 'echo "host-setup.sh failed at line $LINENO: $BASH_COMMAND" >&2' ERR

user="$1" port="$2" key_url="$3"
sdk_tools_url=https://dl.google.com/android/repository/commandlinetools-linux-11076708_latest.zip
home="/home/$user"
sdk="$home/.local/share/android-sdk"

export DEBIAN_FRONTEND=noninteractive

# A container on the host's network (systemd-nspawn without VirtualEthernet) has no CAP_NET_ADMIN, and dockerd cannot run a single
# container there, so the images of server/testenv/test-env run through containerd on the loopback of the shared network and
# test-env reads their ports from $test_servers. Images, keys and server flags agree with test-env.
shared_network_test_servers() {
  local pg_image=docker.io/library/postgres:18-alpine garage_image=docker.io/dxflrs/garage:v2.5.0
  local pg_port=25432 s3_port=23900 rpc_port=23901 admin_port=23903
  local garage_config=/etc/fresence-offload/garage.toml image
  local pg_unit=/etc/systemd/system/fresence-test-pg.service garage_unit=/etc/systemd/system/fresence-test-garage.service
  local before
  systemctl disable --now docker.socket docker.service &>/dev/null || true
  systemctl enable --now containerd >&2
  apt-get install -y -q "${apt_options[@]}" -o Dpkg::Progress-Fancy=0 postgresql-client >&2
  for image in "$pg_image" "$garage_image"; do
    ctr -n fresence images ls -q | grep -xF "$image" >/dev/null || ctr -n fresence images pull "$image" >/dev/null
  done
  before="$(cat "$pg_unit" "$garage_unit" "$garage_config" 2>/dev/null)" || true
  cat >"$garage_config" <<GARAGE
metadata_dir = "/tmp/meta"
data_dir = "/tmp/data"
db_engine = "sqlite"
replication_factor = 1
rpc_bind_addr = "127.0.0.1:$rpc_port"
rpc_public_addr = "127.0.0.1:$rpc_port"
rpc_secret = "0000000000000000000000000000000000000000000000000000000000000000"

[s3_api]
s3_region = "us-east-1"
api_bind_addr = "127.0.0.1:$s3_port"

[admin]
api_bind_addr = "127.0.0.1:$admin_port"
GARAGE
  test_server_unit fresence-test-pg "--env POSTGRES_PASSWORD=test --mount type=tmpfs,src=tmpfs,dst=/var/lib/postgresql,options=rw $pg_image fresence-test-pg docker-entrypoint.sh postgres -p $pg_port -c listen_addresses=127.0.0.1 -c fsync=off -c synchronous_commit=off -c full_page_writes=off -c max_connections=1000" >"$pg_unit"
  test_server_unit fresence-test-garage "--env GARAGE_DEFAULT_ACCESS_KEY=GKfresencetest000000000000 --env GARAGE_DEFAULT_SECRET_KEY=fresence-test-secret-0000000000000000000000000000000000 --env GARAGE_DEFAULT_BUCKET=default --mount type=bind,src=$garage_config,dst=/etc/garage.toml,options=rbind:ro --mount type=tmpfs,src=tmpfs,dst=/tmp,options=rw $garage_image fresence-test-garage /garage server --single-node --default-bucket" >"$garage_unit"
  systemctl daemon-reload
  systemctl enable --now fresence-test-pg fresence-test-garage >&2
  # A rerun can come while a build on this host uses the servers: they restart only when their files changed.
  [[ "$before" == "$(cat "$pg_unit" "$garage_unit" "$garage_config")" ]] || systemctl restart fresence-test-pg fresence-test-garage
  printf 'PG_PORT=%s\nGARAGE_S3_PORT=%s\nGARAGE_ADMIN_PORT=%s\n' "$pg_port" "$s3_port" "$admin_port" >"$test_servers"
}

test_server_unit() {
  cat <<UNIT
[Unit]
Description=$1 of offload builds, on the shared network
Requires=containerd.service
After=containerd.service

[Service]
ExecStartPre=-/usr/bin/ctr -n fresence tasks rm -f $1
ExecStartPre=-/usr/bin/ctr -n fresence containers rm $1
# A start cut short leaves the snapshot without its container, and ctr run then refuses the name.
ExecStartPre=-/usr/bin/ctr -n fresence snapshots rm $1
ExecStart=/usr/bin/ctr -n fresence run --rm --net-host --cap-drop CAP_NET_BIND_SERVICE --mount type=bind,src=/sys,dst=/sys,options=rbind:ro $2
ExecStop=-/usr/bin/ctr -n fresence tasks kill -s SIGKILL $1
Restart=always
RestartSec=5

[Install]
WantedBy=multi-user.target
UNIT
}

# No service starts during the install: sshd would take port 22, which mirrored WSL shares with Windows, and a busy port fails the package.
printf '#!/bin/sh\nexit 101\n' >/usr/sbin/policy-rc.d
chmod +x /usr/sbin/policy-rc.d
trap 'rm -f /usr/sbin/policy-rc.d' EXIT
# security.ubuntu.com times out from some networks (join.log of a joined PC, 2026-11-14): a mirror with the same suites takes over.
if ! timeout 10 bash -c 'exec 3<>/dev/tcp/security.ubuntu.com/80' 2>/dev/null; then
  echo "host-setup: security.ubuntu.com does not answer, using mirror.yandex.ru" >&2
  sed -i -E 's#http://(archive|security)\.ubuntu\.com/ubuntu#http://mirror.yandex.ru/ubuntu#g' /etc/apt/sources.list.d/ubuntu.sources
fi
apt_options=(-o Acquire::Retries=3 -o Acquire::http::Timeout=20)
echo "host-setup: apt update" >&2
apt-get update -q "${apt_options[@]}" >&2
echo "host-setup: installing packages, about 500 MB: several minutes with nothing new on screen between the Get: lines is normal" >&2
apt-get install -y -q "${apt_options[@]}" -o Dpkg::Progress-Fancy=0 git rsync python3 curl unzip ca-certificates openssh-server openjdk-17-jdk-headless openjdk-21-jdk-headless \
  fontconfig fonts-dejavu-core libfreetype6 libgl1 libx11-6 libxext6 libxrender1 libxtst6 libxi6 libxrandr2 iptables sudo docker.io build-essential gcc-mingw-w64-x86-64 >&2

case "$key_url" in
  # An nspawn host's AppArmor profile of /usr/bin/curl reaches into the container and denies files under /etc.
  file://*) key="$(cat "${key_url#file://}")" ;;
  *) key="$(curl -fsSL "$key_url")" ;;
esac
grep -q '^precedence ::ffff:0:0/96' /etc/gai.conf || echo 'precedence ::ffff:0:0/96 100' >>/etc/gai.conf
# The nspawn image has no entry for its own name, and each lookup of it waits seconds for the PC's DNS to give up.
grep -qw "$(hostname)" /etc/hosts || echo "127.0.1.1 $(hostname)" >>/etc/hosts

id "$user" &>/dev/null || useradd -m -s /bin/bash "$user"
usermod -aG docker "$user"
# tools/build/gradle reruns this file through sudo when it changes, so a fix that needs root reaches the host without a new join.ps1.
printf '%s ALL=(ALL) NOPASSWD: ALL\n' "$user" >/etc/sudoers.d/fresence-offload
chmod 440 /etc/sudoers.d/fresence-offload
visudo -cqf /etc/sudoers.d/fresence-offload

# The path to one joined PC drops packets over 1400 bytes with no ICMP back, so downloads stall after the first segment:
# outgoing SYNs advertise an MSS of 1300, and servers send segments that fit.
cat >/usr/local/sbin/fresence-mss <<'MSS'
#!/bin/sh
for t in iptables ip6tables; do
  $t -t mangle -C OUTPUT ! -o lo -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1300 2>/dev/null ||
    $t -t mangle -A OUTPUT ! -o lo -p tcp --tcp-flags SYN,RST SYN -j TCPMSS --set-mss 1300 || exit 1
done
MSS
chmod 755 /usr/local/sbin/fresence-mss
if [[ -d /run/systemd/system ]]; then
  cat >/etc/systemd/system/fresence-mss.service <<'UNIT'
[Unit]
Description=Clamp TCP MSS for offload builds
Before=network-pre.target
Wants=network-pre.target

[Service]
Type=oneshot
RemainAfterExit=yes
ExecStart=/usr/local/sbin/fresence-mss

[Install]
WantedBy=multi-user.target
UNIT
  systemctl daemon-reload
  systemctl enable fresence-mss >&2
  systemctl restart fresence-mss || echo "host-setup: MSS clamp failed: $(journalctl -u fresence-mss -n 5 --no-pager -o cat | tr '\n' ' ')" >&2
else
  /usr/local/sbin/fresence-mss || echo "host-setup: MSS clamp failed" >&2
fi

home="$(getent passwd "$user" | cut -d: -f6)"
cat >/usr/local/sbin/fresence-clean <<CLEAN
#!/bin/sh
pgrep -f '[G]radleDaemon|[d]ev/verify' >/dev/null && exit 0
find /var/tmp -mindepth 1 -maxdepth 1 -name 'fg*' -mtime +1 -exec rm -rf {} +
find '$home/.gradle/caches/build-cache-1' -type f -mtime +3 -delete
find '$home' -maxdepth 8 -name '.*' -prune -o -type d -path '*/unsynced/offload' -prune -print | while IFS= read -r repo; do
  rm -rf "\$repo/unsynced/design"
  su - '$user' -c "cd '\$repo' && git worktree prune && git gc -q --prune=1.day" </dev/null || true
done
journalctl --vacuum-size=50M >/dev/null 2>&1
apt-get clean
fstrim -a >/dev/null 2>&1 || true
CLEAN
chmod 755 /usr/local/sbin/fresence-clean
if [[ -d /run/systemd/system ]]; then
  cat >/etc/systemd/system/fresence-clean.service <<'UNIT'
[Unit]
Description=Trim build leftovers of the offload host

[Service]
Type=oneshot
ExecStart=/usr/local/sbin/fresence-clean
UNIT
  cat >/etc/systemd/system/fresence-clean.timer <<'UNIT'
[Unit]
Description=Daily clean of the offload host

[Timer]
OnCalendar=*-*-* 04:00
Persistent=true
RandomizedDelaySec=1h

[Install]
WantedBy=timers.target
UNIT
  systemctl daemon-reload
  systemctl enable --now fresence-clean.timer >&2
fi

# Root-owned, so the ssh user cannot change its own keys or turn the files root writes here into symlinks.
install -d -m 755 /etc/ssh/authorized_keys.d /run/sshd /etc/ssh/sshd_config.d
printf '%s\n' "$key" >"/etc/ssh/authorized_keys.d/$user"
chmod 644 "/etc/ssh/authorized_keys.d/$user"
cat >/etc/ssh/sshd_config.d/fresence.conf <<CONF
Port $port
PasswordAuthentication no
PermitRootLogin no
AllowUsers $user
AuthorizedKeysFile /etc/ssh/authorized_keys.d/%u
AllowTcpForwarding no
AllowAgentForwarding no
X11Forwarding no
PermitTunnel no
MaxStartups 100:30:200
MaxSessions 100
SetEnv ANDROID_HOME=$sdk
CONF
ssh-keygen -A >&2

if [[ -d /run/systemd/system ]]; then
  timeout 60 systemctl is-system-running --wait &>/dev/null || true
  systemctl disable --now ssh.socket &>/dev/null || true
  systemctl enable ssh >&2
  systemctl restart ssh
  test_servers=/etc/fresence-offload/test-servers
  install -d -m 755 /etc/fresence-offload
  # CapEff bit 12 is CAP_NET_ADMIN.
  if (((0x$(awk '/^CapEff:/ {print $2}' /proc/self/status) >> 12) & 1)); then
    systemctl disable --now fresence-test-pg fresence-test-garage &>/dev/null || true
    rm -f "$test_servers"
    systemctl enable --now docker >&2 || echo "host-setup: docker did not start" >&2
  else
    # The join goes on without them. errexit is off inside anything called before "||", hence the subshell.
    set +e
    (set -e; shared_network_test_servers)
    servers_status=$?
    set -e
    ((servers_status == 0)) || echo "host-setup: no Postgres and Garage for server tests on this host" >&2
  fi
fi

if [[ ! -x "$sdk/cmdline-tools/latest/bin/sdkmanager" ]]; then
  echo "host-setup: Android command-line tools" >&2
  su - "$user" -c "
    set -e
    mkdir -p '$sdk/cmdline-tools' && cd \"\$(mktemp -d)\"
    curl -fsSL '$sdk_tools_url' -o tools.zip && unzip -q tools.zip
    rm -rf '$sdk/cmdline-tools/latest' && mv cmdline-tools '$sdk/cmdline-tools/latest'
    yes | '$sdk/cmdline-tools/latest/bin/sdkmanager' --licenses >/dev/null || true
  " >&2
fi

cat >/usr/local/bin/go <<GOBIN
#!/bin/sh
for dir in /usr/local/go/bin '$home/.local/share/fresence-offload/go/bin'; do
  [ -x "\$dir/go" ] && exec "\$dir/go" "\$@"
done
echo "go: not installed on this host, tools/build/gradle installs it into $home/.local/share/fresence-offload/go" >&2
exit 127
GOBIN
chmod 755 /usr/local/bin/go

install -d -m 755 /etc/fresence-offload
sha256sum "$0" | cut -d" " -f1 >/etc/fresence-offload/setup.sha
cut -d" " -f1,2 /etc/ssh/ssh_host_ed25519_key.pub
