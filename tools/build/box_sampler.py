"""History of what eats CPU and RAM on this box: python3 -I tools/build/box_sampler.py [--interval 10]; python3 -I tools/build/box_sampler.py --report [hours].

One /proc pass per tick appends a JSON line to unsynced/board/box-samples.jsonl of the main checkout (7 days kept). Fields: t (epoch),
dt, load1, psi (cpu, mem, io: some avg10), mem_avail_mb, swap_mb, zram_mb (RAM the zram device occupies), busy (cores busy by
/proc/stat), cg (agents.slice: cpu cores since the last tick, mem_mb), q (tools/build/gradle slots held by mark, tickets waiting by kind,
host slots held, read from /proc/locks), c (per category: n, cpu cores, rss_mb, swap_mb), k (the same by category|checkout),
top (other processes by comm: three by CPU, three by rss + swap). A process that exits between two ticks loses its last interval of CPU.
"""
import argparse
import json
import os
import re
import signal
import sys
import time
from collections import defaultdict
from pathlib import Path

TICK = os.sysconf("SC_CLK_TCK")
PAGE = os.sysconf("SC_PAGE_SIZE")
KEEP_DAYS = 7
ROTATE_EVERY_S = 3600
GAP_S = 30
LOAD_HIGH = 24
MEM_LOW_MB = 6 * 1024
CHECKOUT = re.compile(r"/(?:\.claude/worktrees|unsynced/wt)/([^/]+)")
KIND = re.compile(r"\.(?:loop-)?(?:record-)?(bg-|lane-)?(heavy|short)$")
GO_COMMANDS = {"go", "gopls", "compile", "link", "asm", "vet", "cgo", "golangci-lint", "staticcheck"}
BROWSERS = ("helium", "chromium", "chrome", "firefox", "brave")


def project_root():
    if os.environ.get("FRESENCE_ROOT"):
        return Path(os.environ["FRESENCE_ROOT"])
    for parent in Path(__file__).resolve().parents:
        if parent.name in (".claude", "unsynced"):
            return parent.parent
        if any((parent / path).exists() for path in ("tools/build/gradle", "dev/gradle")) and (parent / ".git").is_dir():
            return parent
    return Path(__file__).resolve().parents[2]


ROOT = project_root()
OUT = ROOT / "unsynced/board/box-samples.jsonl"


def classify(comm, args):
    """Category of one process from its command name and argv (a list of str)."""
    line = " ".join(args)
    if "GradleDaemon" in line:
        return "gradle_daemon"
    if "Gradle Test Executor" in line:
        return "gradle_test_worker"
    if any(mark in line for mark in ("GradleWorkerMain", "KotlinCompileDaemon", "GradleWrapperMain", "gradle-launcher", "org.gradle.")):
        return "gradle_other"
    if comm == "claude":
        return "claude"
    if comm.startswith(("qemu-system", "emulator", "qemu-")):
        return "emulator"
    if comm.startswith("Xvfb") or "desktopApp" in line and comm == "java":
        return "xvfb_desktop"
    if comm in GO_COMMANDS or comm.endswith(".test"):
        return "go"
    if comm in ("java", "ktlint", "detekt") and re.search(r"ktlint|detekt", line):
        return "lint"
    if comm.startswith("ffmpeg") or comm == "ffprobe":
        return "ffmpeg"
    if comm.startswith(BROWSERS):
        return "browser"
    return "other"


def checkout_of(path, root=ROOT):
    """Worktree name of a path: the last .claude/worktrees/<x> or unsynced/wt/<x>, main for the main checkout, - elsewhere."""
    found = CHECKOUT.findall(path or "")
    if found:
        return found[-1]
    root = str(root)
    if path and (path == root or path.startswith(root + "/")):
        return "main"
    return "-"


def read(path):
    try:
        with open(path, "rb") as handle:
            return handle.read()
    except OSError:
        return None


def parse_stat(data):
    """(comm, utime + stime ticks, starttime, rss bytes) of /proc/<pid>/stat, or None."""
    end = data.rfind(b")")
    if end < 0:
        return None
    rest = data[end + 2:].split()
    if len(rest) < 22:
        return None
    comm = data[data.find(b"(") + 1:end].decode("utf-8", "replace")
    return comm, int(rest[11]) + int(rest[12]), int(rest[19]), int(rest[21]) * PAGE


def parse_swap_kb(status):
    mark = status.find(b"VmSwap:")
    if mark < 0:
        return 0
    return int(status[mark + 7:status.find(b"\n", mark)].split()[0])


def parse_pressure(text):
    for line in text.splitlines():
        if line.startswith("some"):
            return float(line.split("avg10=")[1].split()[0])
    return 0.0


def cgroup_dir():
    uid = os.getuid()
    return Path(f"/sys/fs/cgroup/user.slice/user-{uid}.slice/user@{uid}.service/agents.slice")


def locks_dir():
    return Path(os.environ.get("XDG_RUNTIME_DIR") or f"/run/user/{os.getuid()}") / "fresence-gradle"


def held_inodes():
    """Inodes with a FLOCK from /proc/locks."""
    held = set()
    for line in (read("/proc/locks") or b"").decode().splitlines():
        parts = line.split()
        if len(parts) > 5 and parts[1] == "FLOCK":
            held.add(int(parts[5].split(":")[-1]))
    return held


def queue_state(directory=None):
    """Slots held by mark, tickets waiting by kind and host slots held of tools/build/gradle, without taking any lock."""
    directory = directory or locks_dir()
    held = held_inodes()
    state = {"slots": {}, "tickets": {}, "hosts": 0}
    try:
        names = os.listdir(directory)
    except OSError:
        return state
    for name in names:
        if not name.startswith(("slot-", "ticket.")) and not re.match(r"offload-[a-z0-9]+-\d+$", name):
            continue
        path = directory / name
        try:
            inode = path.stat().st_ino
        except OSError:
            continue
        if inode not in held:
            continue
        if name.startswith("slot-"):
            mark = (read(path) or b"other").split()[:1] or [b"other"]
            key = mark[0].decode()
            state["slots"][key] = state["slots"].get(key, 0) + 1
        elif name.startswith("ticket."):
            found = KIND.search(name)
            key = ((found.group(1) or "").rstrip("-") or "plain") + "-" + found.group(2) if found else "other"
            state["tickets"][key] = state["tickets"].get(key, 0) + 1
        else:
            state["hosts"] += 1
    return state


def meminfo():
    values = {}
    for line in (read("/proc/meminfo") or b"").decode().splitlines():
        key, _, rest = line.partition(":")
        values[key] = int(rest.split()[0]) // 1024
    return values


def zram_mb():
    data = read("/sys/block/zram0/mm_stat")
    return int(data.split()[2]) // (1 << 20) if data else 0


def cpu_total():
    fields = (read("/proc/stat") or b"cpu 0").split(b"\n")[0].split()[1:]
    values = [int(value) for value in fields]
    return sum(values), values[3] + (values[4] if len(values) > 4 else 0)


class Sampler:
    def __init__(self):
        self.known = {}
        self.prev_ticks = {}
        self.prev_t = None
        self.prev_cpu = None
        self.prev_total = None
        self.prev_cg = None

    def identify(self, pid, start, comm):
        key = (pid, start)
        if key in self.known:
            return self.known[key]
        raw = read(f"/proc/{pid}/cmdline")
        if raw is None:
            return None
        args = raw.decode("utf-8", "replace").split("\0")
        category = classify(comm, args)
        checkout = "-"
        if category != "other":
            try:
                checkout = checkout_of(os.readlink(f"/proc/{pid}/cwd"))
            except OSError:
                pass
        self.known[key] = (category, checkout)
        return self.known[key]

    def processes(self, dt):
        cats = defaultdict(lambda: [0, 0, 0, 0])
        keyed = defaultdict(lambda: [0, 0, 0, 0])
        comms = defaultdict(lambda: [0, 0, 0])
        ticks = {}
        for entry in os.scandir("/proc"):
            if not entry.name.isdigit():
                continue
            pid = int(entry.name)
            stat = read(f"/proc/{pid}/stat")
            parsed = parse_stat(stat) if stat else None
            if not parsed or pid == os.getpid():
                continue
            comm, used, start, rss = parsed
            status = read(f"/proc/{pid}/status") or b""
            swap = parse_swap_kb(status) * 1024
            if rss == 0 and swap == 0:
                continue
            who = self.identify(pid, start, comm)
            if who is None:
                continue
            ticks[(pid, start)] = used
            before = self.prev_ticks.get((pid, start))
            cpu = (used - before) / TICK / dt if before is not None and dt > 0 else 0.0
            category, checkout = who
            for table, key in ((cats, category), (keyed, f"{category}|{checkout}") if checkout != "-" else (None, None)):
                if table is not None:
                    row = table[key]
                    row[0] += 1
                    row[1] += cpu
                    row[2] += rss
                    row[3] += swap
            if category == "other":
                row = comms[comm]
                row[0] += cpu
                row[1] += rss + swap
                row[2] += 1
        self.prev_ticks = ticks
        self.known = {key: value for key, value in self.known.items() if key in ticks}
        return cats, keyed, comms

    def sample(self):
        now = time.time()
        dt = now - self.prev_t if self.prev_t else 0.0
        cats, keyed, comms = self.processes(dt)
        mem = meminfo()
        total, idle = cpu_total()
        busy = 0.0
        if self.prev_total and total > self.prev_total[0]:
            busy = (1 - (idle - self.prev_total[1]) / (total - self.prev_total[0])) * os.cpu_count()
        self.prev_total = (total, idle)
        cg = {}
        directory = cgroup_dir()
        try:
            usage = int(next(line for line in (directory / "cpu.stat").read_text().splitlines() if line.startswith("usage_usec")).split()[1])
            cg = {"mem_mb": int((directory / "memory.current").read_text()) >> 20}
            if self.prev_cg is not None and dt > 0:
                cg["cpu"] = round((usage - self.prev_cg) / 1e6 / dt, 2)
            self.prev_cg = usage
        except (OSError, StopIteration, ValueError):
            pass

        def row(values):
            return {"n": values[0], "cpu": round(values[1], 2), "rss_mb": values[2] >> 20, "swap_mb": values[3] >> 20}

        top_cpu = sorted(comms.items(), key=lambda item: -item[1][0])[:3]
        top_mem = [item for item in sorted(comms.items(), key=lambda item: -item[1][1])[:3] if item not in top_cpu]
        pressure = {name: parse_pressure((read(f"/proc/pressure/{name}") or b"").decode()) for name in ("cpu", "memory", "io")}
        line = {
            "t": round(now, 1), "dt": round(dt, 1),
            "load1": float((read("/proc/loadavg") or b"0").split()[0]),
            "psi": pressure,
            "mem_avail_mb": mem.get("MemAvailable", 0),
            "swap_mb": mem.get("SwapTotal", 0) - mem.get("SwapFree", 0),
            "zram_mb": zram_mb(),
            "busy": round(busy, 2),
            "cg": cg,
            "q": queue_state(),
            "c": {key: row(values) for key, values in sorted(cats.items())},
            "k": {key: row(values) for key, values in sorted(keyed.items()) if values[1] >= 0.01 or values[2] >= 1 << 28},
            "top": [[comm, round(values[0], 2), values[1] >> 20] for comm, values in top_cpu + top_mem],
        }
        self.prev_t = now
        return line


def rotate(path, days=KEEP_DAYS, now=None):
    cutoff = (now or time.time()) - days * 86400
    try:
        lines = path.read_text().splitlines()
    except OSError:
        return
    kept = [line for line in lines if (stamp(line) or cutoff) >= cutoff]
    if len(kept) < len(lines):
        temp = path.with_suffix(".tmp")
        temp.write_text("".join(line + "\n" for line in kept))
        os.replace(temp, path)


def stamp(line):
    found = re.match(r'\{"t": ?([0-9.]+)', line)
    return float(found.group(1)) if found else None


def run(interval):
    stop = []
    signal.signal(signal.SIGTERM, lambda *_: stop.append(1))
    OUT.parent.mkdir(parents=True, exist_ok=True)
    sampler = Sampler()
    last_rotation = 0.0
    sampler.sample()
    while not stop:
        started = time.monotonic()
        time.sleep(interval)
        if time.monotonic() - last_rotation > ROTATE_EVERY_S:
            rotate(OUT)
            last_rotation = time.monotonic()
        line = sampler.sample()
        with open(OUT, "a") as handle:
            handle.write(json.dumps(line, separators=(",", ":")) + "\n")


def load_samples(path, hours, now=None):
    since = (now or time.time()) - hours * 3600
    samples = []
    try:
        with open(path) as handle:
            for text in handle:
                if (stamp(text) or 0) >= since:
                    try:
                        samples.append(json.loads(text))
                    except ValueError:
                        pass
    except OSError:
        pass
    return samples


def span(sample):
    return min(sample.get("dt") or 0, GAP_S)


def aggregate(samples):
    """Core-hours and GB-hours by category and by checkout, share of time under load and memory pressure."""
    total = 0.0
    cats = defaultdict(lambda: defaultdict(float))
    checkouts = defaultdict(lambda: defaultdict(float))
    hot = {"load": defaultdict(float), "mem": defaultdict(float)}
    weight = {"load": 0.0, "mem": 0.0, "both": 0.0}
    queue = defaultdict(float)
    for sample in samples:
        dt = span(sample)
        if dt <= 0:
            continue
        total += dt
        busy = sample["load1"] > LOAD_HIGH
        low = sample["mem_avail_mb"] < MEM_LOW_MB
        weight["load"] += dt * busy
        weight["mem"] += dt * low
        weight["both"] += dt * (busy and low)
        for key, value in sample.get("q", {}).get("slots", {}).items():
            queue["slots held"] += value * dt
        queue["tickets waiting"] += sum(sample.get("q", {}).get("tickets", {}).values()) * dt
        queue["agents.slice cores"] += sample.get("cg", {}).get("cpu", 0) * dt
        queue["agents.slice GB"] += sample.get("cg", {}).get("mem_mb", 0) / 1024 * dt
        queue["box cores busy"] += sample.get("busy", 0) * dt
        queue["load1"] += sample["load1"] * dt
        queue["MemAvailable GB"] += sample["mem_avail_mb"] / 1024 * dt
        for key, value in sample.get("c", {}).items():
            add(cats[key], value, dt)
            if busy:
                hot["load"][key] += value["cpu"] * dt
            if low:
                hot["mem"][key] += (value["rss_mb"] + value["swap_mb"]) / 1024 * dt
        for key, value in sample.get("k", {}).items():
            add(checkouts[key.split("|", 1)[1]], value, dt)
        for comm, cpu, mem in sample.get("top", []):
            key = "other:" + comm
            cats[key]["cpu_h"] += cpu * dt / 3600
            cats[key]["gb_h"] += mem / 1024 * dt / 3600
    return total, cats, checkouts, hot, weight, queue


def add(row, value, dt):
    row["cpu_h"] += value["cpu"] * dt / 3600
    row["gb_h"] += value["rss_mb"] / 1024 * dt / 3600
    row["swap_h"] += value["swap_mb"] / 1024 * dt / 3600


def table(title, rows):
    lines = [title, f"  {'':34} {'cpu core-h':>10} {'rss GB-h':>9} {'swap GB-h':>10}"]
    for name, row in sorted(rows.items(), key=lambda item: -item[1]["cpu_h"] - item[1]["gb_h"] / 4):
        lines.append(f"  {name:34} {row['cpu_h']:10.2f} {row['gb_h']:9.2f} {row.get('swap_h', 0):10.2f}")
    return lines


def report(samples):
    total, cats, checkouts, hot, weight, queue = aggregate(samples)
    if total <= 0:
        return "no samples in the window"
    hours = total / 3600
    out = [f"{len(samples)} samples, {hours:.1f} h covered"]
    out += table("by category (other:<comm> are the top processes of each tick only)", {key: value for key, value in cats.items() if not key.startswith("other:")})
    out += table("by checkout (gradle, claude and the other categorised processes)", checkouts)
    others = {key: value for key, value in cats.items() if key.startswith("other:")}
    out += table("top uncategorised commands", dict(sorted(others.items(), key=lambda item: -item[1]["cpu_h"])[:6]))
    out.append(f"time with load1 > {LOAD_HIGH}: {100 * weight['load'] / total:.0f}%; MemAvailable < {MEM_LOW_MB >> 10} GB: {100 * weight['mem'] / total:.0f}%; both: {100 * weight['both'] / total:.0f}%")
    for name, label, unit in (("load", f"top categories while load1 > {LOAD_HIGH} (avg cores)", "cores"), ("mem", f"top categories while MemAvailable < {MEM_LOW_MB >> 10} GB (avg rss + swap)", "GB")):
        if weight[name]:
            ranked = sorted(hot[name].items(), key=lambda item: -item[1])[:5]
            out.append(f"{label}: " + ", ".join(f"{key} {value / weight[name]:.1f} {unit}" for key, value in ranked))
    out.append("averages: " + ", ".join(f"{key} {value / total:.1f}" for key, value in queue.items()))
    return "\n".join(out)


def main(argv):
    parser = argparse.ArgumentParser()
    parser.add_argument("--interval", type=float, default=10)
    parser.add_argument("--report", nargs="?", const=24.0, type=float, metavar="HOURS")
    args = parser.parse_args(argv)
    if args.report is not None:
        print(report(load_samples(OUT, args.report)))
        return 0
    run(args.interval)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
