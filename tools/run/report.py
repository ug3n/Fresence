"""Bug reports from dev builds of the Android app, stored by pick under unsynced/reports: tools/run/report.py receive ID makes the pick spec and track, show ID prints the report for an agent."""
import datetime
import json
import os
import pathlib
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
PART_FILES = {"report": "report.json", "events": "events.jsonl", "log": "log.txt", "screenshot": "screenshot.jpg",
              "screen": "screen.json", "video": "replay.mp4"}
NOTES_FILE = "notes.json"
SHEETS_DIR = "sheets"
SHEET = pathlib.Path(__file__).resolve().parents[1] / "test" / "sheet"
TRACK_FILE = "track.jsonl"
SPEC_FILE = "pick-spec.json"
STANDING = ("keyframe", "shown", "reading")
SLOW_FRAME_MS = 16
FRAMES_SHOWN = 40
LOG_LINES_SHOWN = 60
RETRACE_GLOB = "cmdline-tools/*/bin/retrace"
ANDROID_HOME = pathlib.Path(os.environ.get("ANDROID_HOME") or pathlib.Path.home() / ".local/share/android-sdk")


def repo_path(path):
    try:
        return path.relative_to(ROOT).as_posix()
    except ValueError:
        return str(path)


def reports_dir():
    return ROOT / "unsynced/reports"


def load(report_id):
    folder = reports_dir() / report_id
    file = folder / PART_FILES["report"]
    if pathlib.PurePath(report_id).name != report_id or not file.is_file():
        return None, folder
    return json.loads(file.read_text()), folder


def read_events(folder):
    file = folder / PART_FILES["events"]
    return [json.loads(line) for line in file.read_text().splitlines() if line.strip()] if file.is_file() else []


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True)


def build_dir(build_id):
    return ROOT / "unsynced/android/builds" / build_id


def build_commit(build_id):
    source = build_dir(build_id) / "source.txt"
    words = source.read_text().split() if source.is_file() else []
    return words[0] if words else build_id.rsplit("-", 1)[-1]


def build_lines(report):
    build_id = report.get("build_id") or "unknown"
    folder = build_dir(build_id)
    commit = build_commit(build_id)
    lines = [f"build {build_id}"]
    if not folder.is_dir():
        lines.append("  build folder missing")
    else:
        lines.append("  " + (folder / "source.txt").read_text().strip())
    if git("cat-file", "-e", commit + "^{commit}").returncode:
        lines.append(f"  commit {commit} is not in this repository")
    elif git("merge-base", "--is-ancestor", commit, "HEAD").returncode == 0:
        lines.append(f"  HEAD is {git('rev-list', '--count', commit + '..HEAD').stdout.strip()} commits ahead of {commit}")
    else:
        base = git("merge-base", commit, "HEAD").stdout.strip() or "none"
        lines.append(f"  {commit} is not an ancestor of HEAD, merge base {base}")
    patch = folder / "diff.patch"
    if patch.is_file() and patch.stat().st_size:
        stat = subprocess.run(["git", "apply", "--stat", str(patch)], cwd=ROOT, capture_output=True, text=True).stdout
        lines += ["  uncommitted diff:"] + ["    " + line.strip() for line in stat.splitlines()]
    untracked = folder / "untracked.txt"
    if untracked.is_file() and untracked.read_text().strip():
        lines.append("  untracked: " + ", ".join(untracked.read_text().split()))
    lines.append("  mapping.txt " + ("present" if (folder / "mapping.txt").is_file() else "absent"))
    return lines


def state_lines(report):
    device = report.get("device") or {}
    video = report.get("video")
    video_state = "none" if video is None else "refused" if video.get("refused") else \
        f"capture stopped at {stopped_at(report, video)}" if video.get("stopped_ns") else "ok"
    return [f"{report.get('app_version')}  {device.get('model')} sdk {device.get('sdk')} {device.get('refresh_hz')} Hz "
            f"{device.get('nav_mode')} {device.get('screen_px')}",
            f"route {report.get('route')}  data {report.get('data')}  dev server {report.get('dev_server')}  video {video_state}"]


def studio_lines(events):
    lines = [e["state"]["studio"] for e in events if e["type"] == "keyframe" and "studio" in e.get("state", {})]
    return [f"  {lines[-1]}"] if lines else []


def stopped_at(report, video):
    clock = report["clock"]
    wall = datetime.datetime.fromtimestamp((clock["wall_ms"] - (clock["mono_ns"] - video["stopped_ns"]) / 1e6) / 1000).astimezone()
    into = f" ({seconds(video['stopped_ns'], video['start_ns'])} into the video)" if video.get("start_ns") is not None else ""
    return wall.strftime("%H:%M:%S") + into


def seconds(t_ns, origin):
    return f"{(t_ns - origin) / 1e9:.2f}s"


def origin_ns(report, events):
    video = report.get("video") or {}
    return video.get("start_ns") or next((e["t_ns"] for e in events if e["type"] not in STANDING), 0)


def timeline_lines(events, origin):
    return [f"  {seconds(e['t_ns'], origin)} route {e['route']}" if e["type"] == "route"
            else f"  {seconds(e['t_ns'], origin)} focus app={str(e['app']).lower()}" for e in events if e["type"] in ("route", "focus")]


def reading_lines(events, origin, folder):
    lines = [f"  {seconds(e['t_ns'], origin)} {e['card']} {e['element']} told by {', '.join(e['told']) or 'nobody'}" for e in events if e["type"] == "reading"]
    play = f"  play them in the tiles: FRESENCE_READINGS={folder / PART_FILES['events']} tools/build/gradle --no-reuse :screens:jvmTest --tests '*DirtyWorldTest.aReportedStream*'"
    return lines and [*lines, play]


def touch_lines(events, origin):
    gestures, open_by_pointer = [], {}
    for event in (e for e in events if e["type"] == "touch"):
        pointer = event.get("pointer", 0)
        if event["phase"] == "down" or pointer not in open_by_pointer:
            open_by_pointer[pointer] = {"first": event, "last": event, "moves": 0}
            gestures.append(open_by_pointer[pointer])
        gesture = open_by_pointer[pointer]
        gesture["last"] = event
        gesture["moves"] += event["phase"] == "move"
        if event["phase"] in ("up", "cancel"):
            open_by_pointer.pop(pointer)
    return [f"  {seconds(g['first']['t_ns'], origin)}-{seconds(g['last']['t_ns'], origin)} p{g['first'].get('pointer', 0)} "
            f"({g['first']['x']:.0f},{g['first']['y']:.0f}) -> ({g['last']['x']:.0f},{g['last']['y']:.0f}) moves {g['moves']} {g['last']['phase']}"
            for g in gestures]


def slow_frame_lines(events, origin):
    slow = [e for e in events if e["type"] == "frame" and e["dur_ms"] > SLOW_FRAME_MS]
    shown = sorted(sorted(slow, key=lambda e: -e["dur_ms"])[:FRAMES_SHOWN], key=lambda e: e["t_ns"])
    marks = lambda e: " ".join(f"{k}={v}" for k, v in (e.get("marks") or {}).items())
    lines = [f"  {seconds(e['t_ns'], origin)} {e['dur_ms']:.1f} ms {marks(e)}".rstrip() for e in shown]
    return [f"  over {SLOW_FRAME_MS} ms: {len(slow)}" + (f", worst {FRAMES_SHOWN} shown" if len(slow) > len(shown) else "")] + lines


def retrace_tool():
    tools = sorted(ANDROID_HOME.glob(RETRACE_GLOB))
    return tools[-1] if tools else None


def log_lines(report, folder):
    log = folder / PART_FILES["log"]
    mapping = build_dir(report.get("build_id") or "") / "mapping.txt"
    if not log.is_file():
        return ["  no log"]
    text, note = log.read_text(errors="replace"), ""
    if not mapping.is_file():
        note = "  (not retraced: no mapping.txt for this build)"
    elif (tool := retrace_tool()) is None:
        note = f"  (not retraced: no retrace under {ANDROID_HOME}/{RETRACE_GLOB})"
    else:
        done = subprocess.run([str(tool), str(mapping), str(log)], capture_output=True, text=True)
        text, note = (done.stdout, "  (retraced)") if done.returncode == 0 else (text, f"  (retrace failed: {done.stderr.strip()[:200]})")
    return [note] + ["  " + line for line in text.splitlines()[-LOG_LINES_SHOWN:]]


def answer(folder):
    file = folder / NOTES_FILE
    data = json.loads(file.read_text()) if file.is_file() else {}
    return data if isinstance(data, dict) else {}


def answer_marks(folder):
    marks = answer(folder).get("marks", [])
    return [m for group in marks.values() for m in group] if isinstance(marks, dict) else marks


def mark_lines(folder):
    lines = []
    for mark in answer_marks(folder):
        when = f"{mark['t_ms'] / 1000:.2f}s " if "t_ms" in mark else ""
        box = f" {mark['w']}x{mark['h']}" if "w" in mark else ""
        lines.append(f"  {when}#{mark.get('n')} ({mark.get('x')},{mark.get('y')}){box}: {mark.get('text', '')}")
    text = answer(folder).get("note") or answer(folder).get("text")
    return lines + ([f"  note: {text}"] if text else [])


def sheet_lines(folder):
    video = folder / PART_FILES["video"]
    moments = sorted({round(m[key]) for m in answer_marks(folder) for key in ("t_ms", "end_ms") if key in m})
    if not moments or not video.is_file():
        return []
    sheets = folder / SHEETS_DIR
    done = subprocess.run([str(SHEET), "around", str(video), str(sheets), *map(str, moments)], capture_output=True, text=True)
    if done.returncode:
        return [f"  contact sheets failed: {done.stderr.strip()[-200:]}"]
    return [f"  {repo_path(sheets / f'mark-{ms}.png')}  frames around {ms / 1000:.2f}s" for ms in moments if (sheets / f"mark-{ms}.png").is_file()]


def describe(report_id):
    report, folder = load(report_id)
    if report is None:
        return f"report {report_id}: folder {folder} is missing"
    events = read_events(folder)
    origin = origin_ns(report, events)
    sections = [(f"report {report['id']}  {report.get('kind')}  {report.get('created_at')}", [f"  {report.get('text', '')}"]),
                (None, build_lines(report)), ("state:", ["  " + line for line in state_lines(report)]),
                ("tile studio:", studio_lines(events)), ("route and focus:", timeline_lines(events, origin)), ("readings:", reading_lines(events, origin, folder)), ("touches:", touch_lines(events, origin)),
                ("frames:", slow_frame_lines(events, origin)), ("log:", log_lines(report, folder)), ("marks:", mark_lines(folder)),
                ("contact sheets:", sheet_lines(folder))]
    return "\n".join(line for title, body in sections if body for line in ([title] if title else []) + body)


def track_items(report, events):
    video = report.get("video") or {}
    start = video.get("start_ns")
    if start is None:
        return []
    scale = video["size_px"][0] / report["device"]["screen_px"][0]
    millis = lambda t_ns: round((t_ns - start) / 1e6, 3)
    items = []
    for event in events:
        t_ms = millis(event["t_ns"])
        if event["type"] == "touch":
            items.append({"t_ms": t_ms, "type": "touch", "phase": event["phase"], "x": round(event["x"] * scale), "y": round(event["y"] * scale)})
        elif event["type"] == "route":
            items.append({"t_ms": t_ms, "type": "mark", "label": f"route {event['route']}"})
        elif event["type"] == "action":
            items.append({"t_ms": t_ms, "type": "mark", "label": event["action"]})
        elif event["type"] == "frame" and event["dur_ms"] > SLOW_FRAME_MS:
            items.append({"t_ms": t_ms, "end_ms": round(t_ms + event["dur_ms"], 3), "type": "band", "label": f"{event['dur_ms']:.0f} ms frame"})
    return [item for item in items if item.get("end_ms", item["t_ms"]) >= 0]


def annotation_spec(report_id):
    report, folder = load(report_id)
    if report is None:
        return None
    video, shot = folder / PART_FILES["video"], folder / PART_FILES["screenshot"]
    images = []
    if video.is_file():
        entry = {"label": "Replay", "after": repo_path(video)}
        track = track_items(report, read_events(folder))
        if track:
            (folder / TRACK_FILE).write_text("".join(json.dumps(item) + "\n" for item in track))
            entry["track"] = repo_path(folder / TRACK_FILE)
        images.append(entry)
    if shot.is_file():
        images.append(repo_path(shot))
    spec = folder / SPEC_FILE
    spec.write_text(json.dumps({"question": f"{report.get('text') or report['id']} (report {report['id']}, route {report.get('route')})", "images": images}))
    return spec


def main():
    if len(sys.argv) != 3 or sys.argv[1] not in ("receive", "show"):
        sys.exit("usage: report.py receive|show REPORT_ID")
    command, report_id = sys.argv[1:]
    if command == "show":
        print(describe(report_id))
    elif annotation_spec(report_id) is None:
        sys.exit(f"report_missing id={report_id}")


if __name__ == "__main__":
    main()


