# shellcheck shell=bash
# Shared test-bed lock, sourced by tools/run/android and tools/run/win. The caller sets LOCK_TOOL (name in messages), LOCK_NAME
# (the locked device), LOCK_BASE (path prefix in the main checkout, shared by all worktrees), LOCK_HELD_ENV (variable
# exported to nested calls that already hold the lock) and LOCK_NO_WAIT (non-empty: fail with exit 75 instead of waiting).
# A second caller waits and names the owner; a dead owner is taken over.

LOCK_POLL_SECONDS=2
LOCK_REMINDER_SECONDS=60
EX_TEMPFAIL=75

lock_guard() { echo "$LOCK_BASE.guard"; }
lock_owner() { echo "$LOCK_BASE.owner"; }

process_start() { sed 's/.*) //' "/proc/$1/stat" 2>/dev/null | cut -d' ' -f20; }

owner_field() { sed -n "s/^$1=//p" "$(lock_owner)" 2>/dev/null | head -1; }

owner_alive() {
  local pid
  pid=$(owner_field pid)
  [ -n "$pid" ] && [ "$(process_start "$pid")" = "$(owner_field start)" ]
}

owner_description() {
  echo "pid $(owner_field pid), worktree $(owner_field worktree), command \"$(owner_field command)\", since $(owner_field since)"
}

try_lock() {
  (
    flock 8
    if [ -s "$(lock_owner)" ]; then
      owner_alive && exit 1
      echo "$LOCK_TOOL: taking over the stale lock of $LOCK_NAME ($(owner_description))" >&2
    fi
    printf 'pid=%s\nstart=%s\nworktree=%s\ncommand=%s\nsince=%s\n' "$$" "$(process_start "$$")" "$ROOT" "$*" "$(date '+%F %T')" > "$(lock_owner)"
  ) 8> "$(lock_guard)"
}

release_lock() {
  # The guard's mtime is when the bed was last used, emulator_idle.py reads it.
  [ "$(owner_field pid)" = "$$" ] && rm -f "$(lock_owner)" && touch "$(lock_guard)"
  return 0
}

take_lock() {
  local waited=0 reminded=0
  mkdir -p "$(dirname "$LOCK_BASE")"
  while ! try_lock "$@"; do
    if [ -n "${LOCK_NO_WAIT:-}" ]; then
      echo "error: $LOCK_NAME is in use by $(owner_description)" >&2
      exit "$EX_TEMPFAIL"
    fi
    if [ "$waited" = 0 ] || [ $((waited - reminded)) -ge "$LOCK_REMINDER_SECONDS" ]; then
      echo "$LOCK_TOOL: $LOCK_NAME is in use by $(owner_description); waiting (--no-wait to fail instead)" >&2
      reminded=$waited
    fi
    sleep "$LOCK_POLL_SECONDS"
    waited=$((waited + LOCK_POLL_SECONDS))
  done
  trap release_lock EXIT
  trap 'exit 130' INT
  trap 'exit 143' TERM
  export "$LOCK_HELD_ENV=1"
}

who() {
  if [ -s "$(lock_owner)" ] && owner_alive; then
    echo "$LOCK_NAME: held by $(owner_description)"
  else
    echo "$LOCK_NAME: free"
  fi
}
