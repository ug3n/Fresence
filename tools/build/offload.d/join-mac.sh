#!/bin/bash
# Opens ssh on a Mac for this machine's offload key; the Linux VM that builds is set up from there.
# Run as the Mac's own admin user: curl -fsSL <invite link>join-mac.sh | bash
set -euo pipefail

base='@BASE@'
key_sha='@SHA_KEY@'
log="$HOME/Library/Logs/fresence-offload-join.log"

mkdir -p "$(dirname "$log")"
exec > >(tee "$log") 2>&1
send_log() { curl -fsS -m 10 --data-binary @"$log" -H 'Content-Type: text/plain' "$base/log" >/dev/null || true; }
trap send_log EXIT

[[ "$(uname)" == Darwin ]] || { echo "This script is for macOS."; exit 1; }
[[ $EUID -ne 0 ]] || { echo "Run it as your own user, not with sudo: it asks for the password itself."; exit 1; }

echo "== Fetching the key"
key="$(curl -fsS -m 10 "$base/key.pub")"
[[ "$(printf '%s\n' "$key" | shasum -a 256 | cut -d' ' -f1)" == "$key_sha" ]] || { echo "The key does not match its hash, stopping."; exit 1; }

echo "== Adding it to ~/.ssh/authorized_keys"
mkdir -p ~/.ssh && chmod 700 ~/.ssh
touch ~/.ssh/authorized_keys && chmod 600 ~/.ssh/authorized_keys
grep -qF "$(printf '%s' "$key" | cut -d' ' -f2)" ~/.ssh/authorized_keys || printf '%s\n' "$key" >>~/.ssh/authorized_keys

echo "== Turning on Remote Login (asks for your password)"
sudo -v
sudo systemsetup -setremotelogin on 2>/dev/null ||
  { sudo launchctl enable system/com.openssh.sshd && sudo launchctl bootstrap system /System/Library/LaunchDaemons/ssh.plist; } 2>/dev/null || true
if ! nc -z -G 3 127.0.0.1 22 2>/dev/null; then
  echo "macOS did not let the script turn it on. In the window that opens switch on Remote Login, then come back here."
  open "x-apple.systempreferences:com.apple.Sharing-Settings.extension" 2>/dev/null || open /System/Library/PreferencePanes/SharingPref.prefPane
  until nc -z -G 3 127.0.0.1 22 2>/dev/null; do sleep 2; done
fi

echo "== No sleep on the charger"
sudo pmset -c sleep 0 disksleep 0 womp 1

echo "== Facts for the setup"
echo "user: $USER"
echo "name: $(scutil --get ComputerName)"
echo "address: $(ipconfig getifaddr en0 || ipconfig getifaddr en1 || true)"
echo "macos: $(sw_vers -productVersion) $(uname -m)"
echo "cpu: $(sysctl -n machdep.cpu.brand_string) $(sysctl -n hw.ncpu) threads"
echo "memory_gb: $(($(sysctl -n hw.memsize) / 1073741824))"
echo "disk_free: $(df -h / | awk 'NR == 2 {print $4}')"
echo "firewall: $(/usr/libexec/ApplicationFirewall/socketfilterfw --getglobalstate 2>/dev/null || echo unknown)"
echo "host_key: $(cat /etc/ssh/ssh_host_ed25519_key.pub)"
echo "== Done: ssh is on. Keep the Mac on the charger with the lid open."
