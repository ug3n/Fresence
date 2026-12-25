"""Stops harness emulators nobody has used for a while.

  python3 -I tools/run/emulator_idle.py [--dry-run] [--watch] [--minutes N] [--root MAIN_CHECKOUT]

Used means: a tools/run/android command holds the emulator's lock or ran it (mtime of the lock's guard file), bytes moved on its adb
transport (raw adb, gradle connected tests; an idle emulator moves none) or the guest saw input (a click in the window). The guest
is asked only once the host signals say idle, and the bytes of the question are not counted. Only emulators started with the flags
of tools/run/android on a fresence* AVD are looked at, and they are stopped by "tools/run/android --no-wait down", so the lock still decides.
tools/run/android up starts one --watch for the machine, which ends when no such emulator is left.
"""
import argparse
import fcntl
import json
import os
import re
import subprocess
import sys
import time
from pathlib import Path
from typing import NamedTuple

IDLE_MINUTES = 30
PASS_SECONDS = 60
# qemu is not in /proc yet when the watch starts right after "emulator &", so one empty pass does not end it.
EMPTY_PASSES = 5
SETTLE_SECONDS = 1
PROBE_TIMEOUT_SECONDS = 20
STOP_TIMEOUT_SECONDS = 180
EX_TEMPFAIL = 75
AVD_PREFIX = "fresence"
HARNESS_FLAGS = ("-no-snapshot-load", "-no-snapshot-save", "-no-boot-anim")
INPUT_AGE = re.compile(r"lastUserActivityTime\w*=\d+ \((\d+) ms ago\)")
SOCKET_FIELD = re.compile(r"\b(bytes_sent|bytes_received|lastrcv):(\d+)")


class Emulator(NamedTuple):
    pid: int
    avd: str
    port: int
    started: float

    @property
    def serial(self):
        return f"emulator-{self.port}"


class Traffic(NamedTuple):
    bytes: int
    quiet_seconds: float


def process_start_ticks(proc, pid):
    try:
        return (Path(proc) / str(pid) / "stat").read_text().rsplit(") ", 1)[1].split()[19]
    except (OSError, IndexError):
        return None


def harness_emulators(proc="/proc"):
    proc = Path(proc)
    boot = next(int(line.split()[1]) for line in (proc / "stat").read_text().splitlines() if line.startswith("btime "))
    found = []
    for entry in proc.iterdir():
        if not entry.name.isdigit():
            continue
        try:
            argv = (entry / "cmdline").read_bytes().decode(errors="replace").split("\0")
        except OSError:
            continue
        if not Path(argv[0]).name.startswith("qemu-system") or not all(flag in argv for flag in HARNESS_FLAGS):
            continue
        options = dict(zip(argv, argv[1:]))
        ticks = process_start_ticks(proc, entry.name)
        if options.get("-avd", "").startswith(AVD_PREFIX) and options.get("-port", "").isdigit() and ticks:
            found.append(Emulator(int(entry.name), options["-avd"], int(options["-port"]), boot + int(ticks) / os.sysconf("SC_CLK_TCK")))
    return sorted(found, key=lambda emulator: emulator.port)


def parse_traffic(ss_output):
    total, quiet = 0, []
    for name, value in SOCKET_FIELD.findall(ss_output):
        if name == "lastrcv":
            quiet.append(int(value) / 1000)
        else:
            total += int(value)
    return Traffic(total, min(quiet)) if quiet else None


def parse_input_quiet(dumpsys_power):
    ages = [int(age) for age in INPUT_AGE.findall(dumpsys_power)]
    return min(ages) / 1000 if ages else None


def adb_path():
    sdk = os.environ.get("ANDROID_HOME") or str(Path.home() / ".local/share/android-sdk")
    adb = Path(sdk) / "platform-tools" / "adb"
    return str(adb) if adb.is_file() else "adb"


def output_of(command):
    try:
        return subprocess.run(command, capture_output=True, text=True, timeout=PROBE_TIMEOUT_SECONDS, stdin=subprocess.DEVNULL).stdout
    except (OSError, subprocess.SubprocessError):
        return ""


class Machine:
    def __init__(self, root):
        self.root = Path(root)
        self.checkout = Path(__file__).resolve().parents[2]

    def emulators(self):
        return harness_emulators()

    def traffic(self, emulator):
        # The adb server dials the emulator on its console port plus one.
        return parse_traffic(output_of(["ss", "-tinH", f"dport = :{emulator.port + 1}"]))

    def input_quiet(self, emulator):
        return parse_input_quiet(output_of([adb_path(), "-s", emulator.serial, "shell", "dumpsys", "power"]))

    def settle(self):
        time.sleep(SETTLE_SECONDS)

    def stop(self, emulator):
        """The exit status of tools/run/android down: of this checkout, or of the main one once this worktree is removed."""
        scripts = [tree / script for tree in (self.checkout, self.root) for script in ("tools/run/android", "dev/android")]
        script = next((path for path in scripts if path.is_file()), scripts[-2])
        env = {name: value for name, value in os.environ.items() if name not in ("DEV_ANDROID_LOCKED", "APP_ID")}
        env.update(DEV_AVD=emulator.avd, DEV_EMULATOR_PORT=str(emulator.port), ANDROID_SERIAL=emulator.serial)
        try:
            return subprocess.run([str(script), "--no-wait", "down"], env=env, cwd=self.root, timeout=STOP_TIMEOUT_SECONDS, stdin=subprocess.DEVNULL).returncode
        except (OSError, subprocess.SubprocessError) as error:
            print(f"emulator-idle: {emulator.serial}: down failed: {error}", file=sys.stderr)
            return 1


def lock_held(root, emulator, proc="/proc"):
    try:
        lines = (root / "unsynced/android/locks" / f"{emulator.serial}.owner").read_text().splitlines()
    except OSError:
        return False
    owner = dict(line.split("=", 1) for line in lines if "=" in line)
    return bool(owner.get("pid")) and process_start_ticks(proc, owner["pid"]) == owner.get("start")


def last_command(root, emulator):
    try:
        return (root / "unsynced/android/locks" / f"{emulator.serial}.guard").stat().st_mtime
    except OSError:
        return 0


def idle_seconds(emulator, machine, root, limit, now, dry_run):
    """Seconds since the emulator was last used; what was seen is kept in unsynced/android/idle for the next pass."""
    state_file = root / "unsynced/android/idle" / f"{emulator.serial}.json"
    try:
        seen = json.loads(state_file.read_text())
    except (OSError, ValueError):
        seen = {}
    traffic = machine.traffic(emulator)
    traffic_at = seen.get("traffic_at", 0)
    if traffic and traffic.bytes != seen.get("bytes"):
        traffic_at = now - traffic.quiet_seconds
    held = now if lock_held(root, emulator) else 0
    used = max(emulator.started, last_command(root, emulator), traffic_at, seen.get("used_at", 0), held)
    if now - used >= limit:
        quiet = machine.input_quiet(emulator)
        if quiet is not None:
            used = max(used, now - quiet)
        machine.settle()
        traffic = machine.traffic(emulator)
    # A dry run creates nothing, but refreshes what a watch keeps: its own question must not look like use to the watch.
    if not dry_run or state_file.exists():
        state_file.parent.mkdir(parents=True, exist_ok=True)
        state_file.write_text(json.dumps({"bytes": traffic.bytes if traffic else None, "traffic_at": traffic_at, "used_at": used}))
    return max(0, now - used)


def check(machine, root, limit, dry_run, now):
    """One pass over the harness emulators; returns how many there are."""
    emulators = machine.emulators()
    for emulator in emulators:
        idle = idle_seconds(emulator, machine, root, limit, now, dry_run)
        name = f"{emulator.serial} ({emulator.avd}, pid {emulator.pid})"
        if idle < limit:
            if dry_run:
                print(f"emulator-idle: keep {name}: used {idle / 60:.0f} min ago")
            continue
        if dry_run:
            print(f"emulator-idle: would stop {name}: unused for {idle / 60:.0f} min")
            continue
        print(f"emulator-idle: {time.strftime('%F %T')} stopping {name}: unused for {idle / 60:.0f} min", flush=True)
        status = machine.stop(emulator)
        if status == EX_TEMPFAIL:
            print(f"emulator-idle: {name} was taken meanwhile, kept", flush=True)
        elif status != 0:
            print(f"emulator-idle: {name}: tools/run/android down ended {status}", flush=True)
    if dry_run and not emulators:
        print("emulator-idle: no harness emulator is running")
    return len(emulators)


def watch(machine, root, limit, sleep=time.sleep):
    lock_file = root / "unsynced/android/idle/watch.lock"
    lock_file.parent.mkdir(parents=True, exist_ok=True)
    with open(lock_file, "w") as lock:
        try:
            fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError:
            return 0
        empty = 0
        while empty < EMPTY_PASSES:
            try:
                empty = empty + 1 if check(machine, root, limit, False, time.time()) == 0 else 0
            except OSError as error:
                print(f"emulator-idle: pass failed: {error}", file=sys.stderr, flush=True)
            sleep(PASS_SECONDS)
    return 0


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--root", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--minutes", type=float, default=IDLE_MINUTES)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true")
    mode.add_argument("--watch", action="store_true")
    args = parser.parse_args(argv)
    machine = Machine(args.root)
    if args.watch:
        return watch(machine, args.root, args.minutes * 60)
    check(machine, args.root, args.minutes * 60, args.dry_run, time.time())
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
