#!/usr/bin/env bash
# What to look at on a joined host when a run misbehaves; the board streams it over ssh (tools/build/offload_hosts.py, "Logs" on the tile)
# and passes OFFLOAD_DIR of tools/build/offload.sh.
pool="$1/unsynced"
section() { printf '\n=== %s\n' "$1"; }

section "system"
uname -a
uptime
free -m
df -h "$HOME" | tail -1
nproc

section "tools"
java -version 2>&1 | head -1
git --version
go version 2>&1 | head -1
env -i PATH=/usr/local/bin:/usr/bin:/bin go version 2>&1 | head -1
echo "ANDROID_HOME=${ANDROID_HOME:-unset}"
ls "$HOME/.local/share/android-sdk" 2>&1 | tr '\n' ' '
echo

section "sshd"
systemctl is-active ssh 2>&1
journalctl -u ssh -n 40 --no-pager 2>&1 | tail -40

section "network and root"
sudo -n true 2>/dev/null && echo "sudo: yes" || echo "sudo: no (host-setup.sh older than 2026-11-18)"
echo "setup.sha: $(cat /etc/fresence-offload/setup.sha 2>&1)"
sudo -n iptables -t mangle -S OUTPUT 2>&1 | grep -i tcpmss || echo "no MSS clamp"
for size in 1272 1372 1472; do
  ping -c1 -W2 -M "do" -s "$size" 8.8.8.8 &>/dev/null && echo "ping $size: ok" || echo "ping $size: lost"
done
curl -sS -o /dev/null --max-time 20 -w 'dl.google.com: %{http_code} %{size_download} bytes in %{time_total} s\n' \
  https://dl.google.com/android/repository/repository2-3.xml 2>&1
tail -n 20 "$HOME/.local/share/fresence-offload/setup.log" 2>/dev/null

section "join.log (Windows side, tail)"
tail -n 60 "$HOME/join.log" 2>&1

section "repair.log (Windows side, tail)"
tail -n 60 "$HOME/repair.log" 2>&1

section "processes"
ps -eo pid,etimes,rss,args --sort=-rss | head -8 | cut -c1-200

section "recent runs"
ls -t "$pool/check" "$pool/out" 2>&1 | head -12
newest="$(ls -t "$pool"/check/*.log 2>/dev/null | head -1)"
[[ -n "$newest" ]] && { echo "--- $newest"; tail -n 60 "$newest"; }

section "gradle daemon logs (tail)"
newest="$(ls -t "$HOME"/.gradle/daemon/*/daemon-*.out.log 2>/dev/null | head -1)"
[[ -n "$newest" ]] && { echo "--- $newest"; tail -n 40 "$newest"; }
exit 0
