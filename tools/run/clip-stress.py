# /// script
# requires-python = ">=3.11"
# dependencies = ["uiautomator2==3.7.0"]
# ///
"""Checked clip-stress on $ANDROID_SERIAL: Record more, Flip right after the camera is bound again, Stop, until N cycles
are valid.

Usage: clip-stress.py <valid cycles> <step seconds> <flip delay seconds> <log file> <app id> <activity> <inject dex>

On a phone `input tap` and a uiautomator2 click cost 0.2-0.35 s and a dump 0.7-1 s, so taps stream into one Inject
app_process (dev/tools/beds/Inject.java), the device log is read live and the screen only between cycles: a cycle starts from
a paused recording ("Record more") and has to end in one. Flip goes the flip delay after the resume bind shows in the log:
a flip before it only changes the camera the resume binds. It also waits FLIP_LIVE_SECONDS from Record more, since Flip is
not on screen during the morph and a tap there lands on Send. Cycles alternate the Stop: a quick_stop cycle stops the
step after the Flip tap, which cancels a flip still waiting for the first written frame (no flip bind, the next resume
binds the other camera), a bound_stop cycle stops the step after the flip bind, before the new camera writes. A cycle is
valid when the log shows its flip: a bind on the other camera after its resume, up to the next resume. A clip close to full, a lost screen or a dead app restarts the Regular demo
and a new recording; those cycles do not count. The whole device log of the run is kept.
"""
import importlib.util
import re
import subprocess
import sys
import threading
import time
import xml.etree.ElementTree as ET
from pathlib import Path

spec = importlib.util.spec_from_file_location("android_ui", Path(__file__).with_name("android-ui.py"))
android_ui = importlib.util.module_from_spec(spec)
spec.loader.exec_module(android_ui)

FAB = "Photos and clips"
STOP = "Stop"
FLIP = "Flip"
MORE = "Record more"
HOLD_MS = 2500
TAP_MS = 40
DEMO_SECONDS = 15
LOCK_SECONDS = 4
PAUSE_SECONDS = 6
BIND_SECONDS = 4
FLIP_LIVE_SECONDS = 0.55
QUICK_STOP = "quick_stop"
BOUND_STOP = "bound_stop"
KINDS = (QUICK_STOP, BOUND_STOP)
POLL_SECONDS = 0.05
CLIP_ROOM_SECONDS = 50
ATTEMPTS_PER_VALID = 2
BIND = re.compile(r"clip_camera_bound camera=(\w+)")
COUNTED = {
    "recording_failed": re.compile(r"clip_recording_failed"),
    "writing_timeouts": re.compile(r"clip_recording_writing_timeout"),
    "finalize_timeouts": re.compile(r"clip_recording_finalize_timeout"),
    "bind_failed": re.compile(r"clip_camera_bind_failed"),
}


class DeviceLog:
    def __init__(self, path, app_id):
        self.patterns = {"crashes": re.compile(rf"AndroidRuntime: Process: {re.escape(app_id)},|Fatal signal .*\({re.escape(app_id)}\)")} | COUNTED
        self.binds = []
        self.counts = dict.fromkeys(self.patterns, 0)
        self.lock = threading.Lock()
        self.file = open(path, "w")
        self.process = subprocess.Popen(["adb", "logcat", "-v", "threadtime"], stdout=subprocess.PIPE, text=True, errors="replace")
        threading.Thread(target=self.read, daemon=True).start()

    def read(self):
        for line in self.process.stdout:
            self.file.write(line)
            with self.lock:
                if match := BIND.search(line):
                    self.binds.append(match.group(1))
                for name, pattern in self.patterns.items():
                    if pattern.search(line):
                        self.counts[name] += 1

    def bind_count(self):
        with self.lock:
            return len(self.binds)

    def binds_since(self, mark, count, seconds):
        deadline = time.monotonic() + seconds
        while True:
            with self.lock:
                binds = self.binds[mark:]
            if len(binds) >= count or time.monotonic() >= deadline:
                return binds
            time.sleep(POLL_SECONDS)

    def close(self):
        self.process.terminate()
        self.process.wait()
        self.file.close()


class Touch:
    """Plan lines go in as they are written; a plan time already past is injected at once."""

    def __init__(self, dex):
        self.process = subprocess.Popen(["adb", "shell", f"CLASSPATH={dex}", "app_process", "/", "Inject", "-"],
                                        stdin=subprocess.PIPE, text=True)
        self.start = time.monotonic()

    def press(self, xy, ms):
        at = int((time.monotonic() - self.start) * 1000)
        self.process.stdin.write(f"{at} down {xy[0]} {xy[1]}\n{at + ms} up {xy[0]} {xy[1]}\n")
        self.process.stdin.flush()
        time.sleep(ms / 1000)

    def close(self):
        self.process.stdin.close()
        self.process.wait()


def center(root, label):
    for node in root.iter("node"):
        if label in (node.get("text"), node.get("content-desc")):
            x1, y1, x2, y2 = android_ui.box(node)
            return (x1 + x2) // 2, (y1 + y2) // 2
    return None


def wait_for(device, labels, seconds):
    deadline = time.monotonic() + seconds
    while True:
        root = ET.fromstring(android_ui.dump(device))
        if all(center(root, label) for label in labels):
            return root
        if time.monotonic() >= deadline:
            return None


def adb(*args):
    return subprocess.run(["adb", "shell", *args], capture_output=True, text=True).stdout.strip()


def new_recording(device, touch, app_id, activity):
    adb("am", "force-stop", app_id)
    adb("am", "start", "-n", f"{app_id}/{activity}", "--es", "demo", "regular")
    root = wait_for(device, [FAB], DEMO_SECONDS)
    if root is None:
        return None, None
    touch.press(center(root, FAB), HOLD_MS)
    locked = wait_for(device, [STOP, FLIP], LOCK_SECONDS)
    if locked is None:
        return None, None
    touch.press(center(locked, STOP), TAP_MS)
    return wait_for(device, [MORE], PAUSE_SECONDS), locked


def main():
    wanted, step, flip_delay, path, app_id, activity, dex = sys.argv[1:8]
    wanted, step, flip_delay = int(wanted), float(step), float(flip_delay)
    import uiautomator2

    device = uiautomator2.connect(android_ui.os.environ["ANDROID_SERIAL"])
    log = DeviceLog(path, app_id)
    touch = Touch(dex)
    valid = dict.fromkeys(KINDS, 0)
    attempts = restarts = 0
    skipped = {}
    root = locked = pending = None
    started = time.monotonic()

    def skip(reason):
        skipped[reason] = skipped.get(reason, 0) + 1

    try:
        while sum(valid.values()) < wanted and attempts + restarts < wanted * ATTEMPTS_PER_VALID:
            if root is None or int(android_ui.clip_total(root) or 0) >= CLIP_ROOM_SECONDS:
                restarts += 1
                pending = None
                root, locked = new_recording(device, touch, app_id, activity)
                if root is None:
                    skip("no_recording")
                    continue
            kind = KINDS[attempts % len(KINDS)]
            attempts += 1
            mark = log.bind_count()
            touch.press(center(root, MORE), TAP_MS)
            resumed = time.monotonic()
            resume = log.binds_since(mark, 1, BIND_SECONDS)
            if pending:
                camera, since = pending
                if any(bind != camera for bind in log.binds_since(since, 0, 0)[1:]):
                    valid[QUICK_STOP] += 1
                else:
                    skip("flip_not_applied")
                pending = None
            if not resume:
                skip("no_resume")
                root = None
                continue
            time.sleep(max(flip_delay, FLIP_LIVE_SECONDS - (time.monotonic() - resumed)))
            touch.press(center(locked, FLIP), TAP_MS)
            flipped = log.binds_since(mark, 2, BIND_SECONDS) if kind == BOUND_STOP else []
            time.sleep(step)
            touch.press(center(locked, STOP), TAP_MS)
            root = wait_for(device, [MORE], PAUSE_SECONDS)
            if root is None:
                skip("no_pause")
            elif kind == QUICK_STOP:
                pending = resume[0], mark
            elif len(flipped) >= 2 and flipped[1] != flipped[0]:
                valid[BOUND_STOP] += 1
            else:
                skip("flip_not_applied")
            if attempts % 20 == 0:
                print(f"clip_stress_progress attempts={attempts} {fields(valid, 'valid_')}{fields(log.counts)}", flush=True)
    finally:
        touch.close()
        time.sleep(1)
        log.close()
    minutes = (time.monotonic() - started) / 60
    print(f"clip_stress_done valid={sum(valid.values())} {fields(valid, 'valid_')}attempts={attempts} restarts={restarts} "
          f"step_s={step} flip_delay_s={flip_delay} minutes={minutes:.1f} {fields(log.counts)}{fields(skipped, 'skipped_')}log={path}")
    sys.exit(0 if sum(valid.values()) >= wanted and log.counts["crashes"] == 0 else 1)


def fields(counts, prefix=""):
    return "".join(f"{prefix}{name}={value} " for name, value in counts.items())


if __name__ == "__main__":
    main()
