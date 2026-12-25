"""Peak memory of one tools/build/gradle run: python3 -I tools/build/gradle_peak.py <checkout> <out file>.

Started in the background before the build and stopped with SIGTERM after it; the peak in MiB and the CPU seconds of the same cgroup
over the run ("-" for either when unknown) go to the out file as "<peak> <cpu>". The CPU is usage_usec of cpu.stat now minus its value
at the start (zero for a scope created since).
A gradle daemon outlives its client and a later client in another scope reuses it, so the peak of the run's own systemd scope
says nothing. The peak counted is that of the cgroup holding the daemon that took a Build command from <checkout>/client since the
start: the scopes of agents.slice are opened at the start and their peak watermark is reset through that descriptor
(memory.peak, per open file), a scope created later counts from its creation. memory.peak includes page cache the kernel has
not reclaimed yet, so it is an upper bound of what the build holds in anonymous memory.
"""
import ctypes
import os
import re
import signal
import sys
import time
from datetime import datetime
from pathlib import Path

MIB = 1 << 20
PR_SET_PDEATHSIG = 1
BUILD_COMMAND = re.compile(r"^(\S+) .*Received command: Build\{id=\S+, currentDir=(.*)\}\.$")
TIME_FORMAT = "%Y-%m-%dT%H:%M:%S.%f%z"


def clocks(clock=time.clock_gettime):
    active = clock(time.CLOCK_MONOTONIC)
    boot = clock(time.CLOCK_BOOTTIME)
    return int(active), round(boot - active)


def agents_slice(uid=None):
    uid = os.getuid() if uid is None else uid
    return Path(f"/sys/fs/cgroup/user.slice/user-{uid}.slice/user@{uid}.service/agents.slice")


def watch_scopes(slice_dir):
    watched = {}
    for scope in sorted(slice_dir.glob("*.scope")):
        try:
            fd = os.open(scope / "memory.peak", os.O_RDWR)
        except OSError:
            continue
        try:
            os.write(fd, b"0")
        except OSError:
            os.close(fd)
            continue
        watched[scope] = fd
    return watched


def daemon_pids(gradle_home, checkout, since):
    pids = set()
    root = f"{checkout}/{'client' if (Path(checkout) / 'client' / 'gradlew').is_file() else 'app'}"
    for log in Path(gradle_home).glob("daemon/*/daemon-*.out.log"):
        try:
            if log.stat().st_mtime < since:
                continue
            lines = log.read_text(errors="replace").splitlines()
        except OSError:
            continue
        for line in lines:
            found = BUILD_COMMAND.match(line)
            if found and found[2] == root and datetime.strptime(found[1], TIME_FORMAT).timestamp() >= since:
                pids.add(int(log.name.removeprefix("daemon-").removesuffix(".out.log")))
    return pids


def cgroup_of(pid, cgroup_root=Path("/sys/fs/cgroup")):
    try:
        line = Path(f"/proc/{pid}/cgroup").read_text().strip().splitlines()[0]
    except (OSError, IndexError):
        return None
    return cgroup_root / line.removeprefix("0::").lstrip("/")


def peak_bytes(scope, watched, slice_dir):
    try:
        if scope in watched:
            return int(os.pread(watched[scope], 32, 0))
        if scope.parent == slice_dir:
            return int((scope / "memory.peak").read_text())
    except (OSError, ValueError):
        pass
    return None


def usage_usec(scope):
    try:
        for line in (scope / "cpu.stat").read_text().splitlines():
            if line.startswith("usage_usec "):
                return int(line.split()[1])
    except (OSError, ValueError):
        pass
    return None


def cpu_baseline(slice_dir):
    return {scope: usage for scope in sorted(slice_dir.glob("*.scope")) if (usage := usage_usec(scope)) is not None}


def cpu_seconds(checkout, since, baseline, slice_dir, gradle_home, cgroup_root=Path("/sys/fs/cgroup")):
    scopes = {cgroup_of(pid, cgroup_root) for pid in daemon_pids(gradle_home, checkout, since)}
    used = [(usage_usec(scope), baseline.get(scope, 0)) for scope in scopes if scope and scope.parent == slice_dir]
    used = [now - before for now, before in used if now is not None]
    return str(round(sum(used) / 1e6)) if used else "-"


def peak_mib(checkout, since, watched, slice_dir, gradle_home, cgroup_root=Path("/sys/fs/cgroup")):
    scopes = {cgroup_of(pid, cgroup_root) for pid in daemon_pids(gradle_home, checkout, since)}
    peaks = [peak_bytes(scope, watched, slice_dir) for scope in scopes if scope]
    peaks = [peak for peak in peaks if peak is not None]
    return str(max(peaks) // MIB) if peaks else "-"


def main(checkout, out):
    ctypes.CDLL(None).prctl(PR_SET_PDEATHSIG, signal.SIGTERM)
    signal.pthread_sigmask(signal.SIG_BLOCK, {signal.SIGTERM})
    slice_dir = agents_slice()
    since = time.time() - 1
    watched = watch_scopes(slice_dir)
    baseline = cpu_baseline(slice_dir)
    signal.sigwait({signal.SIGTERM})
    gradle_home = os.environ.get("GRADLE_USER_HOME") or Path.home() / ".gradle"
    peak = peak_mib(checkout, since, watched, slice_dir, gradle_home)
    Path(out).write_text(f"{peak} {cpu_seconds(checkout, since, baseline, slice_dir, gradle_home)}\n")


if __name__ == "__main__":
    if sys.argv[1:] == ["--clock"]:
        print(*clocks())
    else:
        main(*sys.argv[1:3])
