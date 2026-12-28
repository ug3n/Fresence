# /// script
# requires-python = ">=3.11"
# dependencies = ["perfetto"]
# ///
"""Frame timing report for app.fresence.dev (or $APP_ID): tools/perf/perf-report.py <perfetto trace | simpleperf data>...
Each trace report also writes <trace>.json with the headline numbers; --table <label | json>... prints one row per
trace from those files, a label expands to unsynced/perf/<label>-*.json, so builds measured by tools/run/android bench
line up for comparison; runs of one trace (<name>-r<n>, from tools/run/android bench -n) fold into a median row.
--slices <name,name> <trace>... sums the outermost main-thread slices of those names over the traces and splits them
by perf samples (trace -s).
--split [--action GLOB] <trace>... splits the first frames of each `motion:<action>` mark: composition, subcomposition
in measure, measure and layout, draw record, the RenderThread DrawFrame, shader compiles and the largest self slices.
--slow-frames MS <trace>... lists the app frames (FrameTimeline) of MS or more with the action mark each falls in, its jank
type, the main thread doFrame and RenderThread DrawFrame of its token with their largest self slices, and the CPU time the
main thread, RenderThread and GC ran in it. The process is $APP_ID exactly, never a prefix: a phone with `app.fresence`
next to `app.fresence.dev` reports the build tools/run/android installed.
--per-second [--action GLOB] <trace>... counts the app frames (FrameTimeline) per second from the end of the last
`motion:<action>` mark, from the first frame without one, and names the second after which none come: an idle check.
--from MS --to MS cut a trace report (and --actions) to a window, in ms after the first frame: the frames, busy spans,
long doFrames, RenderThread stages, CPU cycles and action marks starting inside it; the trace .json is not written.
A drag and a hold of one trace are read with two runs, the `at s` columns of the unwindowed report give the offsets.
--sql QUERY <trace>... prints the rows of one trace processor query per trace, with {upid}, {main} (the main thread
utid) and {app} filled in for the $APP_ID process: the inline TraceProcessor script without its setup."""
import argparse
import bisect
import glob
import json
import os
import re
import statistics
import subprocess
import sys
from collections import Counter, defaultdict, namedtuple
from pathlib import Path

from perfetto.common.exceptions import PerfettoException
from perfetto.trace_processor import TraceProcessor

APP = os.environ.get("APP_ID", "app.fresence.dev")
JANK_MS = 16.6
UI_BUDGET_MS = 8.3
MOTION_GAP_MS = 100
DISPLAY_PERIODS_MS = (8.33, 11.11, 16.67)
UI_FRAME_LOOKBACK_MS = 20
UI_FRAME_MAX_MS = 50
SLOW_SWAP_MS = 25
MOTION_SECTION = "motion:"
CONTENT_LAYER_SLICE = "d.name like 'drawLayer [graphicsLayer]%'"
SAMPLE_MS = 0.25
SIMPLEPERF_TOP = 25
ANDROID_HOME = Path(os.environ.get("ANDROID_HOME", Path.home() / ".local/share/android-sdk"))
BUILT_MAPPING = Path(__file__).resolve().parents[2] / "unsynced/app/build/androidApp/outputs/mapping/githubDev/mapping.txt"
MAPPING = Path(os.environ.get("PERF_MAPPING", BUILT_MAPPING))
Window = namedtuple("Window", "ts dur")
CUT = [None, None]
PERF_DIR = Path(__file__).resolve().parents[2] / "unsynced/perf"
TABLE_COLUMNS = ["trace", "Hz", "p50", "p90", "p99", "janky", "missed", "UI", "RT", "GPU", "uploads", "RT wall", "gap", "dequeue", "flush", "hitches", "main worst", "busy max"]
SIMPLEPERF_MARKERS = [(name, re.compile(rx)) for name, rx in [
    ("recompose", r"Recomposer.*(performRecompose|runRecomposeAndApplyChanges|recompose)|CompositionImpl\.recompose"),
    ("applyChanges", r"CompositionImpl\.applyChanges|applyChangesInLocked"),
    ("measureAndLayout", r"MeasureAndLayoutDelegate\.measureAndLayout|AndroidComposeView\.measureAndLayout"),
    ("subcompose in measure", r"SubcomposeLayout.*subcompose|LayoutNodeSubcompositionsState\.subcompose"),
    ("text layout", r"android\.text\.(StaticLayout|BoringLayout|TextLine|Layout\.)|TextLayout\.|ParagraphIntrinsics|AndroidParagraph\.<init>|MultiParagraph\.<init>"),
    ("FitText", r"FitText"),
    ("draw record", r"AndroidComposeView\.dispatchDraw|updateDisplayListIfDirty|GraphicsLayer.*record|ThreadedRenderer\.draw"),
    ("animation frame clock", r"BroadcastFrameClock\.sendFrame|AnimationKt|Animatable"),
    ("sensor", r"onSensorChanged"),
    ("semantics", r"semantics\.|Semantics|AccessibilityDelegate|ContentCapture"),
    ("snapshot apply", r"SnapshotStateObserver|Snapshot.*sendApplyNotifications|advanceGlobalSnapshot"),
]]
SIMPLEPERF_PHASES = [(name, re.compile(rx)) for name, rx in [
    ("input", r"dispatchInputEvent|InputEventReceiver"),
    ("animation frame callbacks", r"AndroidUiFrameClock|BroadcastFrameClock\.sendFrame"),
    ("recompose", r"Recomposer"),
    ("semantics", r"semantics\.|Semantics|AccessibilityDelegate|ContentCapture"),
    ("measureAndLayout", r"measureAndLayout"),
    ("draw", r"dispatchDraw|updateDisplayListIfDirty|ThreadedRenderer\.draw|draw\(|\.draw"),
    ("sensor", r"onSensorChanged"),
]]
HITCH_DEADLINES = 2.5
HITCH_ROWS = 12
BUSY_MERGE_MS = 1
BUSY_LONG_MS = 50
BUSY_ROWS = 24
LONG_FRAME_MS = 33
SPLIT_FRAMES = 6
NS_PER_SECOND = 1_000_000_000
SPLIT_SELF_ROWS = 2
SLOW_FRAME_ROWS = 24
SLOW_FRAME_SELF_ROWS = 3
VERDICT_METRICS = ("p90", "p99", "hitches", "UI", "RT")
VERDICT_RUNS = 3
VERDICT_GROWTH = 1.1
VERDICT_FLOOR = 0.5
VERDICT_SLOW_MS = 25
VERDICT_FRAMES = 3
MARK_LEAD_MS = 60
SPLIT_NAME_CHARS = 40
SPLIT_COMPOSE_SLICES = ("Recomposer:recompose", "Compose:recompose")
SPLIT_SHADER_SLICES = "s.name glob 'shader_compile*' or s.name glob '*BlobCache*'"
AMBIGUOUS_NAMES = 2


def ms(ns):
    return ns / 1e6


def window_bounds(origin, start_ms, end_ms):
    """Absolute bounds in ns of a window given in ms after `origin`; None is open on that side."""
    return (None if start_ms is None else origin + start_ms * 1e6, None if end_ms is None else origin + end_ms * 1e6)


def inside(ts, bounds=None):
    low, high = bounds or CUT
    return (low is None or ts >= low) and (high is None or ts < high)


def cut_sql(column):
    return "".join(f" and {column} {op} {int(CUT[i])}" for i, op in ((0, ">="), (1, "<")) if CUT[i] is not None)


def windowed():
    return CUT != [None, None]


def cut_frames(frames, start_ms, end_ms):
    """The window of --from/--to applied to the frames; returns the first frame of the trace, the origin of the `at s`
    columns, and the frames inside the window."""
    origin = frames[0].ts
    CUT[:] = window_bounds(origin, start_ms, end_ms)
    return origin, [f for f in frames if inside(f.ts)]


def pct(values, p):
    values = sorted(values)
    return values[min(len(values) - 1, int(round(p / 100 * (len(values) - 1))))] if values else 0


def table(title, header, rows):
    print(f"\n{title}")
    widths = [max(len(str(x)) for x in col) for col in zip(header, *rows)]
    for row in [header, ["-" * w for w in widths], *rows]:
        print("  " + "  ".join(str(c).ljust(w) if i == 0 else str(c).rjust(w) for i, (c, w) in enumerate(zip(row, widths))))


def query(tp, sql):
    return list(tp.query(sql))


def windows_cte(frames):
    values = ",".join(f"({i}, {f.ts}, {f.ts + f.dur})" for i, f in enumerate(frames))
    return f"with w(id, start, finish) as (values {values})"


def running_ms(tp, frames, utid):
    rows = query(tp, f"""{windows_cte(frames)}
        select w.id, sum(min(s.ts + s.dur, w.finish) - max(s.ts, w.start)) run
        from sched s join w on s.ts < w.finish and s.ts + s.dur > w.start where s.utid = {utid} group by w.id""")
    by_id = {r.id: ms(r.run) for r in rows}
    return [by_id.get(i, 0.0) for i in range(len(frames))]


def cadence_tables(tp, frames, upid, main, render):
    pairs = [(prev, cur) for prev, cur in zip(frames, frames[1:]) if ms(cur.end - prev.end) < MOTION_GAP_MS]
    gaps = [ms(cur.end - prev.end) for prev, cur in pairs]
    if not gaps:
        return {}
    period = min(DISPLAY_PERIODS_MS, key=lambda p: abs(p - pct(gaps, 25)))
    missed = [max(0, round(gap / period) - 1) for gap in gaps]
    late = [(pair, k) for pair, k in zip(pairs, missed) if k]
    draws = {int(r.name.split()[-1]): r for r in query(tp, f"""select s.name, s.ts, s.dur from slice s
        join thread_track tt on s.track_id = tt.id where tt.utid = {render} and s.name glob 'DrawFrames *' and s.depth = 0""")}
    gpu = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id join thread t using (utid)
        where t.upid = {upid} and s.name glob 'waiting for GPU completion*' order by s.ts""")
    gpu_starts = [g.ts for g in gpu]
    staged = [(cur, draws[int(cur.name)], k) for (_, cur), k in zip(pairs, missed) if cur.name.isdigit() and int(cur.name) in draws]
    ui = running_ms(tp, [Window(cur.ts, max(0, d.ts - cur.ts)) for cur, d, _ in staged], main)
    rt = running_ms(tp, [Window(d.ts, d.dur) for _, d, _ in staged], render)
    gpu_wait = [ms(gpu[i].dur) if i < len(gpu) else 0.0 for i in (bisect.bisect_left(gpu_starts, d.ts) for _, d, _ in staged)]
    stages = [(k, u, r, g) for (_, _, k), u, r, g in zip(staged, ui, rt, gpu_wait)]
    late_stages = [x for x in stages if x[0]]
    table(f"cadence in motion (present gaps under {MOTION_GAP_MS} ms), display {1000 / period:.0f} Hz, vsync {period:.1f} ms",
          ["motion frames", "late presents", "missed vsyncs", "missed share", "gap p50 ms", "gap p90 ms",
           f"late UI>{period:.1f}", f"late RT>{period:.1f}", "late neither"],
          [[len(pairs), len(late), sum(missed), f"{sum(missed) / (len(pairs) + sum(missed)):.0%}", f"{pct(gaps, 50):.1f}", f"{pct(gaps, 90):.1f}",
            sum(x[1] > period for x in late_stages), sum(x[2] > period for x in late_stages),
            sum(x[1] <= period and x[2] <= period for x in late_stages)]])
    table("stages per motion frame, ms (UI: frame start to DrawFrames, RT: running inside DrawFrames, GPU: fence time of that frame on the GPU completion thread, runs in parallel with the next DrawFrames)",
          ["", "mean", "p50", "p90", "max"],
          [summary(f"{name} {label}", [x[i] for x in rows])
           for name, rows in (("all", stages), ("late", late_stages)) for label, i in (("UI", 1), ("RT", 2), ("GPU wait", 3))])
    return {"Hz": round(1000 / period), "missed": f"{sum(missed) / (len(pairs) + sum(missed)):.0%}",
            "UI": f"{pct([x[1] for x in stages], 50):.1f}", "RT": f"{pct([x[2] for x in stages], 50):.1f}", "GPU": f"{pct([x[3] for x in stages], 50):.1f}"}


def render_frame_table(tp, render):
    def p50_of(name):
        return pct([ms(r.dur) for r in query(tp, f"""select s.dur from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {render} and s.name glob '{name}'{cut_sql("s.ts")}""")], 50)
    frames = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
        where tt.utid = {render} and s.name glob 'DrawFrames*' and s.depth = 0{cut_sql("s.ts")} order by s.ts""")
    gaps = [ms(b.ts - a.ts) for a, b in zip(frames, frames[1:]) if ms(b.ts - a.ts) < MOTION_GAP_MS]
    stages = {"RT wall": f"{pct([ms(f.dur) for f in frames], 50):.1f}", "gap": f"{pct(gaps, 50):.1f}", "dequeue": f"{p50_of('dequeueBuffer - *'):.1f}",
              "draw": f"{p50_of('Drawing *'):.1f}", "flush": f"{p50_of('flush commands'):.1f}", "swap": f"{p50_of('eglSwapBuffers*'):.1f}"}
    table("RenderThread per DrawFrames, p50 ms (wall: whole DrawFrames; gap: start to next start; dequeue: wait for a free buffer, back-pressure from GPU "
          "and display; draw: record and replay into the window, flush: GL driver work inside it, the draw-call count; swap: eglSwapBuffers)",
          list(stages), [list(stages.values())])
    return {k: stages[k] for k in ("RT wall", "gap", "dequeue", "flush")}


def layer_redraw_table(tp, render, upid):
    rows = query(tp, f"""select f.ts, f.dur,
        (select count(*) from descendant_slice(f.id) d where {CONTENT_LAYER_SLICE}) layers,
        (select coalesce(sum(d.dur), 0) from descendant_slice(f.id) d where {CONTENT_LAYER_SLICE}) layer_dur,
        (select coalesce(max(d.dur), 0) from descendant_slice(f.parent_id) d where d.name glob 'eglSwapBuffers*' and d.ts >= f.ts) swap
        from slice f join thread_track tt on f.track_id = tt.id where tt.utid = {render} and f.name glob 'Drawing*'{cut_sql("f.ts")} order by f.ts""")
    hit = [r for r in rows if r.layers]
    gpu = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id join thread t using (utid)
        where t.upid = {upid} and s.name glob 'waiting for GPU completion*' order by s.ts""")
    gpu_starts = [g.ts for g in gpu]
    waits = [max(r.swap, gpu[i].dur if i < len(gpu) else 0) for r in hit for i in [bisect.bisect_left(gpu_starts, r.ts)]]
    slow = sum(ms(w) > SLOW_SWAP_MS for w in waits)
    table("RenderThread frames redrawing layers (drawLayer [graphicsLayer] slices inside Drawing, overscroll glow excluded)",
          ["Drawing frames", "with layers", "layers", "layer ms", "layer ms p90", "per frame max", f"then swap/GPU wait >{SLOW_SWAP_MS} ms"],
          [[len(rows), len(hit), sum(r.layers for r in hit), f"{ms(sum(r.layer_dur for r in hit)):.1f}",
            f"{pct([ms(r.layer_dur) for r in hit], 90):.1f}", max((r.layers for r in hit), default=0), slow]])
    print("  a layer redraw is a drawLayer slice: the layer content was drawn again instead of reused; the last column takes the longer of eglSwapBuffers in that frame and the next GPU completion wait")


def cpu_cycles_table(tp, main, render):
    cycles = {}
    for name, utid in (("UI thread", main), ("RenderThread", render)):
        cycles[name] = query(tp, f"""with counted(cpu, start, finish, khz) as (
              select t.cpu, case when row_number() over (partition by t.cpu order by c.ts) = 1 then (select start_ts from trace_bounds) else c.ts end,
                     coalesce(lead(c.ts) over (partition by t.cpu order by c.ts), (select end_ts from trace_bounds)), c.value
              from counter c join cpu_counter_track t on c.track_id = t.id where t.name = 'cpufreq'),
            uncounted(cpu) as (select distinct cpu from sched where utid = {utid} and cpu not in (select cpu from counted)),
            f(cpu, start, finish, khz) as (
              select * from counted
              union all select u.cpu, b.start_ts, b.end_ts, (select sum(khz * (finish - start)) / sum(finish - start) from counted)
              from uncounted u, trace_bounds b where exists (select 1 from counted))
            select coalesce(sum(min(s.ts + s.dur, f.finish) - max(s.ts, f.start)), 0) run,
                   coalesce(sum((min(s.ts + s.dur, f.finish) - max(s.ts, f.start)) * f.khz), 0) cycles,
                   (select count(*) from uncounted) fallback_cpus
            from sched s join f on s.cpu = f.cpu and s.ts < f.finish and s.ts + s.dur > f.start where s.utid = {utid}{cut_sql("s.ts")}""")[0]
    table("CPU cycles per trace: running time x cpufreq at the time (slower clock is not new work)",
          ["", "running ms", "mean MHz", "giga-cycles"],
          [[name, f"{ms(r.run):.0f}", f"{r.cycles / r.run / 1e3:.0f}", f"{r.cycles / 1e15:.2f}"] if r.cycles else [name, "-", "-", "-"]
           for name, r in cycles.items()])
    if any(r.fallback_cpus for r in cycles.values()):
        print("  cpus without cpufreq counters are counted at the trace mean frequency")


def ui_per_frame_table(tp, main):
    posts = query(tp, f"""select s.ts, s.ts + s.dur finish from slice s join thread_track tt on s.track_id = tt.id
        where tt.utid = {main} and s.name = 'postAndWait'{cut_sql("s.ts")} order by s.ts""")
    if not posts:
        return
    windows, prev = [], None
    for post in posts:
        start = max(prev if prev is not None else post.ts - UI_FRAME_LOOKBACK_MS * 1e6, post.ts - UI_FRAME_MAX_MS * 1e6)
        windows.append(Window(start, post.finish - start))
        prev = post.finish
    cpu = running_ms(tp, windows, main)
    over = sum(c > UI_BUDGET_MS for c in cpu)
    table("UI thread CPU per frame (previous postAndWait to this one)",
          ["draws", "p50 ms", "p90 ms", "p99 ms", "mean ms", f">{UI_BUDGET_MS} ms", "share", "total ms"],
          [[len(cpu), f"{pct(cpu, 50):.1f}", f"{pct(cpu, 90):.1f}", f"{pct(cpu, 99):.1f}", f"{sum(cpu) / len(cpu):.1f}", over, f"{over / len(cpu):.0%}", f"{sum(cpu):.0f}"]])


def busy_spans(tp, main):
    spans = []
    for r in query(tp, f"select ts, dur from sched where utid = {main}{cut_sql('ts')} order by ts"):
        if spans and r.ts - spans[-1][1] <= BUSY_MERGE_MS * 1e6:
            spans[-1][1] = max(spans[-1][1], r.ts + r.dur)
        else:
            spans.append([r.ts, r.ts + r.dur])
    return spans


def busy_table(tp, main, start, headline):
    spans = busy_spans(tp, main)
    lengths = [ms(finish - ts) for ts, finish in spans]
    headline["busy max"] = round(max(lengths, default=0))
    longest = sorted(zip(lengths, spans), key=lambda x: -x[0])[:BUSY_ROWS]
    samples = thread_samples(tp, main)
    sample_ts = [ts for ts, _ in samples]

    def markers(ts, finish):
        stacks = [st for _, st in samples[bisect.bisect_left(sample_ts, ts):bisect.bisect_left(sample_ts, finish)]]
        shares = Counter(name for st in stacks for name, rx in SIMPLEPERF_MARKERS if any(rx.search(f) for f in st))
        return ", ".join(f"{n} {c / len(stacks):.0%}" for n, c in shares.most_common(4)) if stacks else "-"
    table(f"main thread busy spans from sched (runs closer than {BUSY_MERGE_MS} ms merged; works without Java atrace), "
          f"{sum(n > BUSY_LONG_MS for n in lengths)} over {BUSY_LONG_MS} ms; stacks containing a marker from perf samples (trace -s)",
          ["at s", "ms", "markers"], [[f"{ms(ts - start) / 1000:.1f}", f"{n:.0f}", markers(ts, finish)] for n, (ts, finish) in sorted(longest, key=lambda x: x[1][0])])


def long_frames_table(tp, main, start):
    rows = query(tp, f"""select s.ts, s.dur,
        (select coalesce(sum(c.dur), 0) from descendant_slice(s.id) c where c.name = 'Recomposer:recompose') recompose,
        (select coalesce(sum(c.dur), 0) from descendant_slice(s.id) c where c.name = 'traversal') traversal
        from slice s join thread_track tt on s.track_id = tt.id
        where tt.utid = {main} and s.depth = 0 and s.name glob 'Choreographer#doFrame [0-9]*' and s.dur > {LONG_FRAME_MS * 1e6}{cut_sql("s.ts")} order by s.ts""")
    table(f"main thread frames over {LONG_FRAME_MS} ms (doFrame), {len(rows)} in total, the longest {BUSY_ROWS}: recompose and traversal (measure, layout, draw record) inside",
          ["at s", "ms", "recompose", "traversal"],
          [[f"{ms(r.ts - start) / 1000:.1f}", f"{ms(r.dur):.0f}", f"{ms(r.recompose):.0f}", f"{ms(r.traversal):.0f}"]
           for r in sorted(sorted(rows, key=lambda r: -r.dur)[:BUSY_ROWS], key=lambda r: r.ts)])


def summary(label, values):
    return [label, f"{sum(values) / max(len(values), 1):.1f}", f"{pct(values, 50):.1f}", f"{pct(values, 90):.1f}", f"{max(values, default=0):.1f}"]


def deobfuscator():
    classes, methods, group = {}, None, None
    if MAPPING.exists():
        with MAPPING.open() as lines:
            for line in lines:
                if line.startswith("#"):
                    continue
                if not line.startswith(" "):
                    head = re.match(r"(\S+) -> (\S+):", line)
                    methods = classes.setdefault(head.group(2), (head.group(1), {}))[1] if head else None
                    group = None
                elif methods is not None and "(" in line:
                    member = re.match(r"\s+(\d+:\d+:)?\S+ ([^\s(]+)\(.*-> (\S+)$", line)
                    if not member:
                        continue
                    lines_range, original, residual = member.groups()
                    outers = methods.setdefault(residual, [])
                    # Lines sharing a residual range are one inline chain listed innermost first; the last is the method the frame is in.
                    if lines_range and group == (residual, lines_range):
                        outers[-1] = original
                    else:
                        outers.append(original)
                    group = (residual, lines_range)

    def name(frame):
        cls, _, method = frame.rpartition(".")
        if cls not in classes:
            return frame
        original, members = classes[cls]
        outers = list(dict.fromkeys(m if "." in m else f"{original}.{m}" for m in members.get(method, [method])))
        # Without a pc the frame cannot tell overloads sharing a residual name apart (R8 merges classes and lambdas).
        return outers[0] if len(outers) == 1 else f"{' | '.join(outers[:AMBIGUOUS_NAMES])}{' | ...' if len(outers) > AMBIGUOUS_NAMES else ''} (one of {len(outers)})"
    return name


def is_app_frame(frame):
    # R8 merges lambdas of unrelated files into one ExternalSyntheticLambda class named after the first of them.
    return frame.startswith("app.fresence") and "(one of " not in frame and "$$ExternalSyntheticLambda" not in frame


def thread_samples(tp, utid):
    rows = query(tp, f"select ts, callsite_id from perf_sample where utid = {utid} and callsite_id is not null order by ts")
    if not rows:
        return []
    sites = {r.id: (r.parent_id, r.frame_id) for r in query(tp, "select id, parent_id, frame_id from stack_profile_callsite")}
    names = {r.id: r.name or "" for r in query(tp, "select id, name from stack_profile_frame")}
    deobfuscate, stacks = deobfuscator(), {}

    def stack(leaf):
        if leaf not in stacks:
            frames, site = [], leaf
            while site is not None:
                site, frame = sites[site]
                frames.append(deobfuscate(names[frame]))
            stacks[leaf] = frames
        return stacks[leaf]
    return [(r.ts, stack(r.callsite_id)) for r in rows]


def hitch_tables(tp, frames, upid, main, render, headline):
    deadline = pct([f.deadline or 0 for f in frames], 50) or 16.67e6
    pairs = [(prev, cur) for prev, cur in zip(frames, frames[1:]) if HITCH_DEADLINES * deadline < cur.end - prev.end < MOTION_GAP_MS * 1e6]
    headline["hitches"] = len(pairs)
    headline["main worst"] = 0
    if not pairs:
        return
    windows = [Window(prev.end - deadline, cur.end - prev.end + deadline) for prev, cur in pairs]
    threads = {r.utid: r.name or str(r.tid) for r in query(tp, f"select utid, tid, name from thread where upid = {upid}")}
    gc = [u for u, n in threads.items() if n == "HeapTaskDaemon"]
    others = [u for u, n in threads.items() if u not in (main, render) and n not in ("HeapTaskDaemon", "GPU completion")]
    running = {u: running_ms(tp, windows, u) for u in [main, render, *gc, *others]}
    dequeue = query(tp, f"""{windows_cte(windows)} select w.id, sum(min(s.ts + s.dur, w.finish) - max(s.ts, w.start)) d
        from slice s join thread_track tt on s.track_id = tt.id join w on s.ts < w.finish and s.ts + s.dur > w.start
        where tt.utid = {render} and s.name = 'dequeueBuffer' group by w.id""")
    dequeue = {r.id: ms(r.d) for r in dequeue}
    samples = thread_samples(tp, main)
    sample_ts = [ts for ts, _ in samples]
    rows, main_bound, buffer_bound, main_worst = [], 0, 0, 0.0
    for i, (w, (prev, cur)) in enumerate(zip(windows, pairs)):
        gap = ms(cur.end - prev.end)
        main_run, rt_run, wait = running[main][i], running[render][i], dequeue.get(i, 0.0)
        main_bound += main_run > gap / 2
        main_worst = max(main_worst, gap if main_run > gap / 2 else 0.0)
        buffer_bound += wait > gap / 2
        busiest = max(others, key=lambda u: running[u][i], default=None)
        window_stacks = [st for _, st in samples[bisect.bisect_left(sample_ts, w.ts):bisect.bisect_left(sample_ts, w.ts + w.dur)]]
        phases = Counter(next((name for f in reversed(st) for name, rx in SIMPLEPERF_PHASES if rx.search(f)), "other") for st in window_stacks)
        app = Counter(f for f in (next((f for f in st if is_app_frame(f)), None) for st in window_stacks) if f)
        rows.append([f"{ms(prev.end - frames[0].ts) / 1000:.1f}", f"{gap:.0f}", f"{main_run:.0f}", f"{rt_run:.0f}", f"{wait:.0f}",
                     f"{sum(running[u][i] for u in gc):.0f}", f"{threads[busiest][:15]} {running[busiest][i]:.0f}" if busiest else "-",
                     ", ".join(f"{n} {c / len(window_stacks):.0%}" for n, c in phases.most_common(3)) if window_stacks else "-",
                     f"{app.most_common(1)[0][0][-50:]} {app.most_common(1)[0][1] / len(window_stacks):.0%}" if app else "-"])
    headline["main worst"] = round(main_worst)
    rows.sort(key=lambda r: -float(r[1]))
    table(f"hitches: present gaps over {HITCH_DEADLINES} app frame deadlines ({ms(deadline):.1f} ms) in motion, {len(pairs)} in total, "
          f"{main_bound} with the main thread running most of the gap, {buffer_bound} with RenderThread waiting for a buffer most of it; "
          f"window from one deadline before the last present, ms; main thread phases and app frame from perf samples (trace -s)",
          ["at s", "gap", "main", "RT", "dequeue", "GC", "busiest other", "main phases", "main app frame"], rows[:HITCH_ROWS])


def app_process(tp, path):
    procs = query(tp, f"""select p.upid, p.pid from process p left join actual_frame_timeline_slice a using (upid)
        where p.name = '{APP}' group by p.upid order by count(a.id) desc""")
    if not procs:
        print(f"{path}: no {APP} process")
        return None, None
    upid, pid = procs[0].upid, procs[0].pid
    return upid, query(tp, f"select utid from thread where upid = {upid} and tid = {pid}")[0].utid


def overlap(ts, finish, spans):
    return sum(max(0, min(finish, b) - max(ts, a)) for a, b in spans)


def slices_report(names, paths):
    quoted = ", ".join(f"'{n}'" for n in names)
    rows, leaves, app_frames, in_long, worst, sampled = [], Counter(), Counter(), 0, 0, 0
    for path in paths:
        tp = open_trace(path)
        upid, main = app_process(tp, path)
        if upid is None:
            continue
        outermost = query(tp, f"""select s.name, s.ts, s.dur,
            (select count(*) from descendant_slice(s.id) c where c.name in ({quoted})) nested
            from slice s join thread_track tt on s.track_id = tt.id where tt.utid = {main} and s.name in ({quoted})
            and not exists (select 1 from ancestor_slice(s.id) a where a.name in ({quoted}))""")
        rows += outermost
        long_spans = [s for s in busy_spans(tp, main) if ms(s[1] - s[0]) > BUSY_LONG_MS]
        in_long += sum(overlap(r.ts, r.ts + r.dur, long_spans) for r in outermost)
        worst = max([worst] + [sum(overlap(r.ts, r.ts + r.dur, [s]) for r in outermost) for s in long_spans])
        samples = thread_samples(tp, main)
        sample_ts = [ts for ts, _ in samples]
        for r in outermost:
            for _, st in samples[bisect.bisect_left(sample_ts, r.ts):bisect.bisect_right(sample_ts, r.ts + r.dur)]:
                sampled += 1
                leaves[st[0]] += 1
                app_frames[next((f for f in st if is_app_frame(f)), "-")] += 1
        tp.close()
    total = sum(r.dur for r in rows)
    table(f"outermost {', '.join(names)} on the main thread in {len(paths)} traces (nested slices of the same names are inside, not added): "
          f"{ms(in_long):.0f} ms of {ms(total):.0f} inside busy spans over {BUSY_LONG_MS} ms, at most {ms(worst):.1f} in one span",
          ["slice", "count", "ms", "max ms", "nested"],
          [[n, len(g), f"{ms(sum(r.dur for r in g)):.0f}", f"{ms(max(r.dur for r in g)):.1f}", sum(r.nested for r in g)]
           for n in names if (g := [r for r in rows if r.name == n])])
    for title, counts in [("leaf frame", leaves), ("nearest app.fresence frame", app_frames)]:
        table(f"perf samples inside them (trace -s), {sampled} in total, by {title}; ms is the sample share of the slice time",
              ["frame", "samples", "ms"], [[f, n, f"{ms(total) * n / sampled:.1f}"] for f, n in counts.most_common(SIMPLEPERF_TOP)])


PACKET_TAG = 0x0A
RESYNC_PACKETS = 4


def packet_end(data, at):
    """End of the `packet` field (field 1, length-delimited) of the Trace message at `at`, or None."""
    if at >= len(data) or data[at] != PACKET_TAG:
        return None
    size, shift, i = 0, 0, at + 1
    while i < len(data) and shift < 64:
        byte = data[i]
        size |= (byte & 0x7F) << shift
        shift += 7
        i += 1
        if byte < 0x80:
            return i + size if i + size <= len(data) else None
    return None


def chained(data, at, count):
    for _ in range(count):
        if at == len(data):
            return True
        at = packet_end(data, at)
        if at is None:
            return False
    return True


def skip_corrupt(data):
    """The packets of a trace with the spans that do not parse as packets cut out; a span ends where RESYNC_PACKETS
    packets in a row (or the rest of the file) parse again. Returns the kept bytes and the cut (offset, size) spans."""
    kept, cut, at = bytearray(), [], 0
    while at < len(data):
        end = packet_end(data, at)
        if end is not None and chained(data, end, 1):
            kept += data[at:end]
            at = end
            continue
        resume = next((j for j in range(at + 1, len(data)) if data[j] == PACKET_TAG and chained(data, j, RESYNC_PACKETS)), len(data))
        cut.append((at, resume - at))
        at = resume
    return bytes(kept), cut


def open_trace(path):
    try:
        return TraceProcessor(trace=path)
    except Exception as error:
        if "tp-corrupt" not in str(error):
            raise
    kept, cut = skip_corrupt(Path(path).read_bytes())
    repaired = re.sub(r"(\.perfetto-trace)?$", ".repaired.perfetto-trace", str(path), count=1)
    Path(repaired).write_bytes(kept)
    spans = " ".join(f"{offset:#x}+{size}" for offset, size in cut)
    print(f"trace_corrupt dropped_bytes={sum(size for _, size in cut)} spans={spans} repaired={repaired}", file=sys.stderr)
    return TraceProcessor(trace=repaired)


def sql_report(path, sql):
    tp = open_trace(path)
    upid, main = app_process(tp, path)
    if upid is None:
        return
    try:
        result = tp.query(sql.replace("{upid}", str(upid)).replace("{main}", str(main)).replace("{app}", APP))
    except PerfettoException as error:
        sys.exit(f"{path}: {str(error).strip()}")
    columns = result.column_names
    table(path, columns, [[getattr(row, c) for c in columns] for row in result])


def report(path):
    tp = open_trace(path)
    upid, main = app_process(tp, path)
    if upid is None:
        return
    render_threads = query(tp, f"select utid from thread where upid = {upid} and name = 'RenderThread'")
    if not render_threads:
        main_ms = query(tp, f"select coalesce(sum(dur), 0) dur from thread_state where utid = {main} and state = 'Running'")[0].dur / 1e6
        print(f"{path}: no RenderThread, no frames; main thread ran {main_ms:.1f} ms")
        return
    render = render_threads[0].utid
    frames = query(tp, f"""
        select a.name name, min(a.ts) ts, max(a.dur) dur, max(a.ts + a.dur) end, max(e.dur) deadline, group_concat(distinct a.jank_type) jank
        from actual_frame_timeline_slice a left join expected_frame_timeline_slice e on e.name = a.name and e.upid = a.upid
        where a.upid = {upid} group by a.name order by ts""")
    if not frames:
        print(f"{path}: the app drew no frames")
        return
    every = frames
    origin, frames = cut_frames(frames, args.start_ms, args.end_ms)
    if not frames:
        print(f"{path}: no frames inside the window")
        return
    durs = [ms(f.dur) for f in frames]
    janky = [f for f in frames if ms(f.dur) > JANK_MS]
    jank_types = defaultdict(int)
    for f in frames:
        for kind in ("App Deadline Missed", "Buffer Stuffing", "Dropped Frame"):
            jank_types[kind] += kind in (f.jank or "")
    print(f"\n=== {path}" + (f" window {ms((CUT[0] or origin) - origin):g}-{'end' if CUT[1] is None else format(ms(CUT[1] - origin), 'g')} ms after the first frame, {len(frames)} frames" if windowed() else ""))
    table("frames (SurfaceFlinger frame timeline, start to present)",
          ["frames", "p50 ms", "p90 ms", "p99 ms", "max ms", f">{JANK_MS} ms", "share", "deadline ms", "app missed", "stuffing", "dropped"],
          [[len(durs), f"{pct(durs, 50):.1f}", f"{pct(durs, 90):.1f}", f"{pct(durs, 99):.1f}", f"{max(durs, default=0):.1f}",
            len(janky), f"{len(janky) / max(len(durs), 1):.0%}", f"{ms(pct([f.deadline or 0 for f in frames], 50)):.1f}",
            jank_types["App Deadline Missed"], jank_types["Buffer Stuffing"], jank_types["Dropped Frame"]]])
    print("  stuffing is queue latency (a buffer waited for the display), not a dropped frame; missed vsyncs count the dropped ones")
    cadence = cadence_tables(tp, frames, upid, main, render)
    rt_all = running_ms(tp, frames, render)
    uploads = query(tp, f"""select count(*) n, coalesce(sum(s.dur), 0) dur, coalesce(max(s.name), '') sample from slice s
        join thread_track tt on s.track_id = tt.id where tt.utid = {render} and s.name glob 'Texture upload*'{cut_sql("s.ts")}""")[0]
    recomposes = query(tp, f"""select count(*) n, coalesce(sum(s.dur), 0) dur from slice s
        join thread_track tt on s.track_id = tt.id where tt.utid = {main} and s.name = 'Compose:recompose'{cut_sql("s.ts")}""")[0]
    table("all frames: RenderThread running per frame, texture uploads and recompositions per trace",
          ["RT run mean ms", "RT run p90 ms", "uploads", "upload ms", "recompose", "recompose ms", "upload sample"],
          [[f"{sum(rt_all) / max(len(rt_all), 1):.1f}", f"{pct(rt_all, 90):.1f}", uploads.n, f"{ms(uploads.dur):.1f}",
            recomposes.n, f"{ms(recomposes.dur):.1f}", re.sub(r" skia.*", "", uploads.sample)]])
    headline = {"trace": Path(path).name.removesuffix(".perfetto-trace"), "p50": f"{pct(durs, 50):.1f}", "p90": f"{pct(durs, 90):.1f}",
                "p99": f"{pct(durs, 99):.1f}", "janky": f"{len(janky) / max(len(durs), 1):.0%}", "uploads": uploads.n} | cadence | render_frame_table(tp, render)
    ui_per_frame_table(tp, main)
    cpu_cycles_table(tp, main, render)
    layer_redraw_table(tp, render, upid)
    hitch_tables(tp, frames, upid, main, render, headline)
    busy_table(tp, main, origin, headline)
    long_frames_table(tp, main, origin)
    action_table(tp, upid, main, every, origin)
    if not windowed():
        Path(path).with_suffix(".json").write_text(json.dumps(headline))
    tp.close()


def inner_ms(tp, main, name, start, finish):
    return ms(query(tp, f"""select coalesce(sum(s.dur), 0) dur from slice s join thread_track tt on s.track_id = tt.id
        where tt.utid = {main} and s.name = '{name}' and s.ts >= {start} and s.ts + s.dur <= {finish}""")[0].dur)


def action_table(tp, upid, main, frames, origin):
    """Frames of each `motion:<action>` trace section of SlowFrames.kt, the FrameTimeline drops inside it and its first
    frame: a tap opens the section before the doFrame that composes the action, a composition inside that doFrame."""
    marks = query(tp, f"""select s.name, s.ts, s.dur from slice s join process_track pt on s.track_id = pt.id
        where pt.upid = {upid} and s.name glob '{MOTION_SECTION}*'{cut_sql("s.ts")} order by s.ts""")
    if not marks:
        print("\nsf_dropped: no motion trace sections, the build has no action marks")
        return
    rows, dropped = [], 0
    for mark in marks:
        inside = [f for f in frames if mark.ts <= f.ts < mark.ts + mark.dur]
        lost = sum("Dropped Frame" in (f.jank or "") for f in inside)
        dropped += lost
        first = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {main} and s.name glob 'Choreographer#doFrame*'
            and s.ts + s.dur >= {mark.ts} order by s.ts limit 1""")
        cells = ["-", "-", "-"]
        if first:
            doframe = first[0]
            finish = doframe.ts + doframe.dur
            cells = [f"{ms(doframe.dur):.1f}", f"{inner_ms(tp, main, 'Recomposer:recompose', doframe.ts, finish) / max(ms(doframe.dur), 1e-9):.0%}",
                     f"{inner_ms(tp, main, 'AndroidOwner:measureAndLayout', doframe.ts, finish) / max(ms(doframe.dur), 1e-9):.0%}"]
        rows.append([mark.name.removeprefix(MOTION_SECTION), f"{(mark.ts - origin) / 1e9:.2f}", f"{ms(mark.dur):.0f}",
                     len(inside), lost, sum("App Deadline Missed" in (f.jank or "") for f in inside), *cells])
    table("per action (motion trace sections): FrameTimeline frames and drops, first frame doFrame and its recompose and measure share",
          ["action", "at s", "ms", "frames", "sf dropped", "app missed", "first ms", "recompose", "measure"], rows)
    print(f"sf_dropped {dropped} in {len(marks)} action marks (FrameTimeline)")


def actions_report(path):
    tp = open_trace(path)
    upid, main = app_process(tp, path)
    if upid is not None:
        frames = query(tp, f"""select a.name name, min(a.ts) ts, max(a.dur) dur, group_concat(distinct a.jank_type) jank
            from actual_frame_timeline_slice a where a.upid = {upid} group by a.name order by ts""")
        if frames:
            action_table(tp, upid, main, frames, cut_frames(frames, args.start_ms, args.end_ms)[0])
        else:
            print("sf_dropped: no FrameTimeline frames in the trace")
    tp.close()


def thread_slices(tp, utid, start, finish):
    return query(tp, f"""select s.id, s.name, s.dur, s.parent_id from slice s join thread_track tt on s.track_id = tt.id
        where tt.utid = {utid} and s.ts >= {start} and s.ts + s.dur <= {finish}""")


def phase_split(rows):
    by_id = {r.id: r for r in rows}

    def ancestors(row):
        parent = by_id.get(row.parent_id)
        while parent is not None:
            yield parent.name
            parent = by_id.get(parent.parent_id)

    composition = sum(r.dur for r in rows if r.name == "Recomposer:recompose")
    subcomposition = sum(r.dur for r in rows if r.name == "Compose:recompose"
                         and "AndroidOwner:measureAndLayout" in (names := set(ancestors(r)))
                         and not names & set(SPLIT_COMPOSE_SLICES))
    layout = sum(r.dur for r in rows if r.name == "AndroidOwner:measureAndLayout")
    draw = sum(r.dur for r in rows if r.name == "AndroidOwner:draw")
    return composition, subcomposition, layout - subcomposition, draw


def largest_self(rows, count):
    children = defaultdict(int)
    for r in rows:
        if r.parent_id is not None:
            children[r.parent_id] += r.dur
    own = defaultdict(int)
    for r in rows:
        own[r.name.split(" (")[0]] += r.dur - children[r.id]
    return "; ".join(f"{name[:SPLIT_NAME_CHARS]} {ms(dur):.1f}" for name, dur in sorted(own.items(), key=lambda x: -x[1])[:count])


def split_report(path, action_glob):
    tp = open_trace(path)
    upid, main = app_process(tp, path)
    if upid is None:
        return
    render = next((r.utid for r in query(tp, f"select utid from thread where upid = {upid} and name = 'RenderThread'")), None)
    frames = query(tp, f"""select a.name name, min(a.ts) ts from actual_frame_timeline_slice a where a.upid = {upid}
        group by a.name order by ts""")
    origin = cut_frames(frames, args.start_ms, args.end_ms)[0] if frames else 0
    marks = query(tp, f"""select s.name, s.ts, s.dur from slice s join process_track pt on s.track_id = pt.id
        where pt.upid = {upid} and s.name glob '{MOTION_SECTION}{action_glob}'{cut_sql("s.ts")} order by s.ts""")
    print(f"\n=== {path} first frames of the action marks")
    if not marks:
        print(f"split: no motion:{action_glob} marks")
    for mark in marks:
        doframes = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
            where tt.utid = {main} and s.depth = 0 and s.name glob 'Choreographer#doFrame*' and s.ts + s.dur >= {mark.ts}
            order by s.ts limit {SPLIT_FRAMES}""")
        rows = []
        for doframe in doframes:
            finish = doframe.ts + doframe.dur
            main_rows = thread_slices(tp, main, doframe.ts, finish)
            draw_frame = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
                where tt.utid = {render} and s.name glob 'DrawFrame*' and s.ts >= {doframe.ts} order by s.ts limit 1""") if render else []
            rt_cells, shaders = ["-", "-"], None
            if draw_frame:
                rt = draw_frame[0]
                rt_cells = [f"{ms(rt.ts - doframe.ts):+.1f}", f"{ms(rt.dur):.1f}"]
                shaders = query(tp, f"""select count(*) n, coalesce(sum(s.dur), 0) dur from slice s join thread_track tt on s.track_id = tt.id
                    join thread t using (utid) where t.upid = {upid} and ({SPLIT_SHADER_SLICES})
                    and s.ts >= {rt.ts} and s.ts < {rt.ts + rt.dur}""")[0]
            rows.append([f"{ms(doframe.ts - mark.ts):+.1f}", f"{ms(doframe.dur):.1f}", *(f"{ms(v):.1f}" for v in phase_split(main_rows)),
                         *rt_cells, "-" if shaders is None else f"{shaders.n} {ms(shaders.dur):.1f}", largest_self(main_rows, SPLIT_SELF_ROWS)])
        table(f"{mark.name.removeprefix(MOTION_SECTION)} at {(mark.ts - origin) / 1e9:.2f} s, {ms(mark.dur):.0f} ms: "
              f"first {len(doframes)} doFrames, ms",
              ["at", "doFrame", "compose", "subcompose", "layout", "draw", "RT at", "RT", "shaders n ms", "largest self (main)"], rows)
    tp.close()


def mark_of(marks, ts):
    lead = MARK_LEAD_MS * 1e6
    held = [m for m in marks if m.ts <= ts + lead and ts <= m.ts + max(m.dur, 0) + lead]
    return f"{held[-1].name.removeprefix(MOTION_SECTION)} {ms(ts - held[-1].ts):+.0f}" if held else "-"


def slow_frame_rows(tp, upid, main, render, min_ms):
    frames = query(tp, f"""select a.name token, min(a.ts) ts, max(a.dur) dur, group_concat(distinct a.jank_type) jank
        from actual_frame_timeline_slice a where a.upid = {upid} group by a.name order by ts""")
    if not frames:
        return None, []
    origin = cut_frames(frames, args.start_ms, args.end_ms)[0]
    slow = [f for f in frames if inside(f.ts) and f.dur >= min_ms * 1e6]
    marks = query(tp, f"""select s.name, s.ts, s.dur from slice s join process_track pt on s.track_id = pt.id
        where pt.upid = {upid} and s.name glob '{MOTION_SECTION}*' order by s.ts""")
    gc = [r.utid for r in query(tp, f"select utid from thread where upid = {upid} and name = 'HeapTaskDaemon'")]
    windows = [Window(f.ts, f.dur) for f in slow]
    main_run = running_ms(tp, windows, main) if windows else []
    render_run = running_ms(tp, windows, render) if windows and render else [0.0] * len(windows)
    gc_run = [sum(run) for run in zip(*(running_ms(tp, windows, u) for u in gc))] if windows and gc else [0.0] * len(windows)
    rows = []
    for f, main_ms, render_ms, gc_ms in zip(slow, main_run, render_run, gc_run):
        cells = []
        for utid, name in ((main, "Choreographer#doFrame"), (render, "DrawFrames")):
            span = query(tp, f"""select s.ts, s.dur from slice s join thread_track tt on s.track_id = tt.id
                where tt.utid = {utid} and s.name = '{name} {f.token}' order by s.ts limit 1""") if utid else []
            cells += ([f"{ms(span[0].dur):.1f}", largest_self(thread_slices(tp, utid, span[0].ts, span[0].ts + span[0].dur), SLOW_FRAME_SELF_ROWS)]
                      if span else ["-", "-"])
        rows.append([f"{ms(f.ts - origin) / 1000:.2f}", mark_of(marks, f.ts), f"{ms(f.dur):.1f}", f.jank or "-", *cells,
                     f"{main_ms:.1f}", f"{render_ms:.1f}", f"{gc_ms:.1f}"])
    return origin, rows


def slow_frames_report(path, min_ms):
    tp = open_trace(path)
    upid, main = app_process(tp, path)
    if upid is None:
        return
    render = next((r.utid for r in query(tp, f"select utid from thread where upid = {upid} and name = 'RenderThread'")), None)
    origin, rows = slow_frame_rows(tp, upid, main, render, min_ms)
    print(f"\n=== {path} app frames of {min_ms:g} ms or more")
    if origin is None:
        print("slow frames: the app drew no FrameTimeline frames")
    elif not rows:
        print(f"slow frames: none of {min_ms:g} ms or more")
    else:
        table(f"{len(rows)} FrameTimeline frames of {APP}, the longest {SLOW_FRAME_ROWS} in time order; mark is the action and ms after its open; "
              f"doFrame and DrawFrame are the frame's token on the main thread and RenderThread; run is CPU time inside the frame, ms",
              ["at s", "mark", "frame", "jank", "doFrame", "main largest self", "DrawFrame", "RT largest self", "main run", "RT run", "GC run"],
              sorted(sorted(rows, key=lambda r: -float(r[2]))[:SLOW_FRAME_ROWS], key=lambda r: float(r[0])))
    tp.close()


def per_second(stamps, start, end):
    counts = [0] * max(1, -(-(end - start) // NS_PER_SECOND))
    for ts in stamps:
        if start <= ts < end:
            counts[(ts - start) // NS_PER_SECOND] += 1
    return counts


def per_second_report(path, action_glob):
    tp = open_trace(path)
    upid, _ = app_process(tp, path)
    if upid is None:
        return
    frames = query(tp, f"""select a.name name, min(a.ts) ts from actual_frame_timeline_slice a where a.upid = {upid}
        group by a.name order by ts""")
    if not frames:
        print(f"{path}: the app drew no frames")
        tp.close()
        return
    origin = frames[0].ts
    end = query(tp, "select end_ts from trace_bounds")[0].end_ts
    marks = query(tp, f"""select s.name, s.ts, s.dur from slice s join process_track pt on s.track_id = pt.id
        where pt.upid = {upid} and s.name glob '{MOTION_SECTION}{action_glob}' order by s.ts + max(s.dur, 0)""")
    if marks:
        last = marks[-1]
        start = last.ts + max(last.dur, 0)
        since = f"after {last.name.removeprefix(MOTION_SECTION)} ended at {(start - origin) / 1e9:.2f} s"
    else:
        start, since = origin, f"from the first frame, no motion:{action_glob} mark"
    counts = per_second([f.ts for f in frames], start, end)
    print(f"\n=== {path} app frames per second {since} (FrameTimeline)")
    print(" ".join(f"{second}:{count}" for second, count in enumerate(counts)))
    print(f"idle_from {idle_from(counts)}")
    tp.close()


def idle_from(counts):
    """The second from which no frame comes until the trace ends, `none` when the last second has frames."""
    quiet = len(counts)
    while quiet > 0 and counts[quiet - 1] == 0:
        quiet -= 1
    return "none" if quiet == len(counts) else f"{quiet} s"


def simpleperf_stacks(path):
    reports = sorted(ANDROID_HOME.glob("ndk/*/simpleperf/report_sample.py"))
    if not reports:
        sys.exit(f"no simpleperf/report_sample.py under {ANDROID_HOME}/ndk")
    command = ["python3", str(reports[-1]), "-i", path] + (["--proguard-mapping-file", str(MAPPING)] if MAPPING.exists() else [])
    out = subprocess.run(command, capture_output=True, text=True, check=True).stdout
    stacks = []
    for block in out.split("\n\n"):
        lines = block.strip().split("\n")
        head = re.match(r"(.+?)\s+(\d+)/(\d+)\s+\[", lines[0])
        if head:
            frames = [re.sub(r"^\s*[0-9a-f]+\s+", "", line).rsplit(" (", 1)[0] for line in lines[1:]]
            stacks.append((head.group(1), head.group(2) == head.group(3), frames))
    return stacks


def is_idle(frames):
    return any("nativePollOnce" in f for f in frames[:4])


def simpleperf_report(path):
    stacks = [(name, main, frames) for name, main, frames in simpleperf_stacks(path) if not (main and is_idle(frames))]
    print(f"\n=== {path}")
    by_thread = defaultdict(list)
    for name, main, frames in stacks:
        by_thread["main" if main else name].append(frames)
    table("CPU by thread (samples x 0.25 ms, main thread without idle polling)", ["thread", "ms", "top self frame"],
          [[name, f"{len(rows) * SAMPLE_MS:.0f}", Counter(f[0] for f in rows).most_common(1)[0][0][:90]]
           for name, rows in sorted(by_thread.items(), key=lambda x: -len(x[1]))[:10]])
    main_stacks = by_thread["main"]
    busy = len(main_stacks) or 1
    table("main thread: stacks containing", ["marker", "ms", "share"],
          [[name, f"{n * SAMPLE_MS:.1f}", f"{n / busy:.0%}"]
           for name, rx in SIMPLEPERF_MARKERS
           for n in [sum(any(rx.search(f) for f in frames) for frames in main_stacks)]])
    phases = Counter(next((name for f in reversed(frames) for name, rx in SIMPLEPERF_PHASES if rx.search(f)), "other") for frames in main_stacks)
    table("main thread: outermost phase by time", ["phase", "ms", "share"],
          [[name, f"{n * SAMPLE_MS:.1f}", f"{n / busy:.0%}"] for name, n in phases.most_common()])
    inclusive = Counter(f for frames in main_stacks for f in set(frames) if f.startswith("app.fresence"))
    table(f"main thread: top {SIMPLEPERF_TOP} app frames, inclusive", ["frame", "ms"],
          [[f[:100], f"{n * SAMPLE_MS:.1f}"] for f, n in inclusive.most_common(SIMPLEPERF_TOP)])
    own = Counter(frames[0] for frames in main_stacks)
    table(f"main thread: top {SIMPLEPERF_TOP} self frames", ["frame", "ms"], [[f[:100], f"{n * SAMPLE_MS:.1f}"] for f, n in own.most_common(SIMPLEPERF_TOP)])


def median_row(trace, group):
    def median(column):
        values = [str(row.get(column, "")) for row in group]
        numbers = sorted(float(v.rstrip("%")) for v in values if re.fullmatch(r"-?[\d.]+%?", v))
        if not numbers:
            return "-"
        mid = numbers[len(numbers) // 2] if len(numbers) % 2 else (numbers[len(numbers) // 2 - 1] + numbers[len(numbers) // 2]) / 2
        return f"{mid:.0f}%" if values[0].endswith("%") else f"{mid:.0f}" if isinstance(group[0].get(column), int) else f"{mid:.1f}"
    hz = "/".join(sorted({str(row.get("Hz", "-")) for row in group}))
    return {c: median(c) for c in TABLE_COLUMNS} | {"trace": f"{trace} x{len(group)}", "Hz": hz}


def headline_table(names):
    files = [f for name in names for f in (sorted(glob.glob(str(PERF_DIR / f"{name}-*.json"))) if not name.endswith(".json") else [name])]
    runs = defaultdict(list)
    for f in files:
        row = json.loads(Path(f).read_text())
        runs[re.sub(r"-r\d+$", "", row["trace"])].append(row)
    rows = [group[0] if len(group) == 1 else median_row(trace, group) for trace, group in runs.items()]
    table("frame p50/p90/p99 ms, janky share, missed vsyncs in motion, UI/RT/GPU wait p50 ms per motion frame, texture uploads",
          TABLE_COLUMNS, [[row.get(c, "-") for c in TABLE_COLUMNS] for row in rows] or [["no reports; a label needs unsynced/perf/<label>-*.json"] + [""] * 10])


def step_runs(label):
    runs = defaultdict(list)
    for f in sorted(glob.glob(str(PERF_DIR / f"{label}-*.json"))):
        row = json.loads(Path(f).read_text())
        runs[re.sub(r"-r\d+$", "", row["trace"].removeprefix(f"{label}-"))].append(row)
    return runs


def grown(now, base):
    middle = statistics.median(now), statistics.median(base)
    return min(now) > max(base) and middle[0] >= middle[1] * VERDICT_GROWTH and middle[0] - middle[1] >= VERDICT_FLOOR


def verdict(now, base):
    """The steps both labels have, as rows (step, metric, base median, median, traces by p99), and the steps with too few runs to judge."""
    worse, thin = [], []
    for step in sorted(now.keys() & base.keys()):
        if min(len(now[step]), len(base[step])) < VERDICT_RUNS:
            thin.append(step)
            continue
        slowest = max(now[step], key=lambda row: float(row["p99"]))["trace"]
        for metric in VERDICT_METRICS:
            values = [[float(row[metric]) for row in side[step] if re.fullmatch(r"[\d.]+", str(row.get(metric, "")))] for side in (now, base)]
            if all(len(side) >= VERDICT_RUNS for side in values) and grown(*values):
                worse.append((step, metric, statistics.median(values[1]), statistics.median(values[0]), slowest))
    return worse, thin


def verdict_report(label, base_label):
    now, base = step_runs(label), step_runs(base_label)
    worse, thin = verdict(now, base)
    judged = len(now.keys() & base.keys()) - len(thin)
    for step in thin:
        print(f"perf_verdict step={step} not_judged runs={len(now[step])} base_runs={len(base[step])} needed={VERDICT_RUNS}")
    if not judged:
        print(f"perf_verdict nothing_judged label={label} base={base_label}")
        return 2
    for step, metric, was, became, _ in worse:
        print(f"perf_verdict step={step} metric={metric} was={was:g} now={became:g}")
    for trace in dict.fromkeys(row[-1] for row in worse):
        longest_frames(PERF_DIR / f"{trace}.perfetto-trace")
    print(f"perf_verdict {'worse' if worse else 'same'} label={label} base={base_label} steps={judged}")
    return 1 if worse else 0


def longest_frames(path):
    tp = open_trace(str(path))
    upid, main = app_process(tp, str(path))
    if upid is not None:
        render = next((r.utid for r in query(tp, f"select utid from thread where upid = {upid} and name = 'RenderThread'")), None)
        _, rows = slow_frame_rows(tp, upid, main, render, VERDICT_SLOW_MS)
        table(f"the longest frames of {path}", ["at s", "mark", "frame", "main largest self", "RT largest self"],
              [[row[0], row[1], row[2], row[5], row[7]] for row in sorted(rows, key=lambda r: -float(r[2]))[:VERDICT_FRAMES]])
    tp.close()


def parse_args():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0], formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("traces", nargs="*", metavar="trace", help="perfetto trace or simpleperf data to report; with --slices, the traces to sum over")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--table", nargs="+", metavar="label|json", help="one row per trace from the <trace>.json files, a label expands to unsynced/perf/<label>-*.json")
    mode.add_argument("--verdict", nargs=2, metavar=("label", "base"), help="which steps of a bench label are slower than in the base label, with their longest frames; exit 1 when one is")
    mode.add_argument("--slices", metavar="name,name", help="sum the outermost main-thread slices of those names over the traces and split them by perf samples")
    mode.add_argument("--actions", action="store_true", help="only the per-action table and the sf_dropped line (tools/run/android motion)")
    mode.add_argument("--split", action="store_true", help="split the first frames of each action mark into phases, RenderThread and shader compiles")
    mode.add_argument("--slow-frames", type=float, metavar="MS", help="the app frames of MS or more with their mark, doFrame and DrawFrame split")
    mode.add_argument("--per-second", action="store_true", help="app frames per second after the last motion:<GLOB> mark ends, and the second they stop: an idle check")
    mode.add_argument("--sql", metavar="QUERY", help="one trace processor query over each trace; {upid}, {main} (the main thread utid) and {app} are filled in")
    parser.add_argument("--action", default="*", metavar="GLOB", help="with --split, only the marks motion:<GLOB>; with --per-second, the start mark")
    parser.add_argument("--from", dest="start_ms", type=float, metavar="MS", help="cut a trace report to frames from MS after the first frame")
    parser.add_argument("--to", dest="end_ms", type=float, metavar="MS", help="cut a trace report to frames before MS after the first frame")
    return parser.parse_args()


def main():
    global args
    args = parse_args()
    if args.table:
        headline_table(args.table)
    elif args.verdict:
        sys.exit(verdict_report(*args.verdict))
    elif args.slices:
        slices_report(args.slices.split(","), args.traces)
    elif args.actions:
        for trace in args.traces:
            actions_report(trace)
    elif args.split:
        for trace in args.traces:
            split_report(trace, args.action)
    elif args.slow_frames is not None:
        for trace in args.traces:
            slow_frames_report(trace, args.slow_frames)
    elif args.per_second:
        for trace in args.traces:
            per_second_report(trace, args.action)
    elif args.sql:
        for trace in args.traces:
            sql_report(trace, args.sql)
    else:
        for trace in args.traces:
            simpleperf_report(trace) if trace.endswith(".simpleperf.data") else report(trace)


if __name__ == "__main__":
    main()
