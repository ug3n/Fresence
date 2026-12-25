#!/usr/bin/env bash
# Prints what the tray on the friend's PC shows: the first line is state=idle|working, every other
# line is a menu label. tools/build/gradle copies this file to the host on each run, so the menu changes without a new join.ps1.
set -u

state_dir="${XDG_STATE_HOME:-$HOME/.local/state}/fresence-offload"
builds="$state_dir/builds.tsv"
mkdir -p "$state_dir"
now=$(date +%s)
midnight=$(date -d 00:00 +%s)

duration() {
  local s=$1
  if ((s >= 3600)); then printf '%d h %02d min' $((s / 3600)) $((s % 3600 / 60))
  elif ((s >= 60)); then printf '%d min %02d s' $((s / 60)) $((s % 60))
  else printf '%d s' "$s"; fi
}

running_since=""
for marker in "$state_dir"/running-*; do
  [[ -e "$marker" ]] || continue
  read -r pid started <"$marker"
  if kill -0 "$pid" 2>/dev/null; then running_since=$started; else rm -f "$marker"; fi
done

if [[ -n "$running_since" ]]; then
  echo state=working
  echo "Building for $(duration $((now - running_since)))"
else
  echo state=idle
  echo "Waiting for a build"
fi

totals() {
  local since=$1
  awk -F'\t' -v since="$since" '$1 >= since { n++; s += $2 - $1 } END { printf "%d %d", n, s }' "$builds" 2>/dev/null || printf '0 0'
}

[[ -f "$builds" ]] || : >"$builds"
read -r today_n today_s < <(totals "$midnight")
read -r week_n week_s < <(totals $((now - 7 * 86400)))
echo "Today: $today_n builds, $(duration "${today_s:-0}")"
echo "7 days: $week_n builds, $(duration "${week_s:-0}")"

if [[ -s "$builds" ]]; then
  IFS=$'\t' read -r last_start last_end last_status < <(tail -n 1 "$builds")
  result=ok
  [[ "$last_status" == 0 ]] || result="failed ($last_status)"
  echo "Last build: $(date -d "@$last_end" +%H:%M), $result, $(duration $((last_end - last_start)))"
else
  echo "Last build: none yet"
fi

cpu_busy_idle() { awk '/^cpu / { idle = $5 + $6; total = 0; for (i = 2; i <= NF; i++) total += $i; print total, idle }' /proc/stat; }
read -r total1 idle1 < <(cpu_busy_idle)
sleep 0.4
read -r total2 idle2 < <(cpu_busy_idle)
cpu=$(((total2 - total1 - (idle2 - idle1)) * 100 / (total2 - total1 > 0 ? total2 - total1 : 1)))
read -r mem_used mem_total < <(free -m | awk '/^Mem:/ { print $3, $2 }')
printf 'Load: processor %d%%, memory %.1f of %.1f GB\n' "$cpu" "$(bc -l <<<"$mem_used / 1024")" "$(bc -l <<<"$mem_total / 1024")"
