"""Splits the test classes of a Gradle test task into shards by their running time.

python3 -I tools/test/test_shard.py weights <out.tsv> <JUnit XML dir>...   writes "<class>\t<seconds>" lines, longest first, and the methods of the classes over 20 s to <out>.methods.tsv; an <out> in a module directory of verify_scope.py drops the rows of classes that no module declares under their package
python3 -I tools/test/test_shard.py assign <weights.tsv> <i>/<n>[:<share>,...]   reads class names from stdin, prints the --tests patterns of shard i (1-based)
python3 -I tools/test/test_shard.py sums <weights.tsv> <n>[:<share>,...]   prints the seconds of each shard over the classes of the file
python3 -I tools/test/test_shard.py place <weights.tsv> <n | s1,...,sn>   reads --tests filters from stdin, prints "<slot><TAB><pattern>" lines
spread <n | s1,...,sn> --costs <costs.tsv> --task <task> [--min-seconds <s>] [--min-gain <s>] [--now <epoch>]   reads --tests filters from stdin,
prints "<slot><TAB><pattern>" lines of the slots that split the call, nothing when the call is not worth splitting

A class is a top-level class, so "Foo$Nested" counts toward "Foo". weights sums <testcase time> per class in each directory
(<testsuite time> spans the retry round of test-retry) and takes the median over the directories. assign packs the classes
the file knows longest first into the shard that would finish first, its load over its share (n integers, equal by default,
so "1/2:6,5" gives shard 1 about 6/11 of the time), ties to the lower shard, and deals the rest by a hash of the name, so
every host working from the same class list and shares gets the same split and each class lands in exactly one shard.
A class with rows in <weights>.methods.tsv ("Class#method<TAB>seconds") is split by those units: every known method lands in
exactly one shard. assign prints "Class" for a whole class and "Class.method" and "Class$*.method" (its nested classes) for a method; the shard that hashes to a split class
also prints "Class" and "!Class.method" and "!Class$*.method" for the methods of the other shards, so a method the file does not know yet runs there.
A line that starts with "!" is an exclude pattern.
order <weights.tsv> <task> [--check-dir <dir>] [--now <epoch>]   reads class names from stdin, prints the ones that failed in <task> in the last 24 h, cheapest first
(the "fail" class rows of costs.tsv and the failure-class cache of the stamp logs, both in <dir>, by default unsynced/check of the main checkout).
Gradle runs the classes of a Test task in the order it scans them and ignores the order of --tests filters, so TestPlugin.kt runs these
classes first by scanning them from their own directories.
The methods of a split class are scaled to add up to its weight in <weights>, so the methods file only gives proportions.
weights keeps no methods of a class with a parameterized test ("name[0]", "name(int)"): a filter on the bare method name may not
reach its cases, so such a class stays whole.
place packs the --tests filters of one call over slots longest first, each onto the slot that finishes it first (a slot's speed is
its share of work per second, equal by default). A class with method rows is split only when that cuts the predicted makespan; a
filter that matches no known class weighs the median class. Unlike assign it sees the whole list once, so the caller hands each
slot its lines.
"""

import hashlib
import json
import re
import statistics
import subprocess
import sys
import time
import xml.etree.ElementTree as ET
from collections import Counter
from fnmatch import fnmatchcase
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

CLASS_OVERHEAD = 1.0
SPLIT_SECONDS = 20.0
SPLIT_GAIN = 1.0
TARGET_SUFFIX = re.compile(r"\[[a-z]+\]$")
PARAMETERIZED = re.compile(r"[\])]$")
FAILED_WINDOW_HOURS = 24
FAILED_FIRST_SECONDS = 120.0
SPREAD_HISTORY_DAYS = 28
SPREAD_SETUP_SECONDS = 10.0
FAILURE_CACHES ={":screens:jvmTest": "failure-classes.cache", ":core:test": "failure-classes-core.cache"}
WHOLE_UI_TASK = ":screens:jvmTest"
SUITE_NAME = re.compile(r"\[.*\]$")
PACKAGE = re.compile(r"^\s*package\s+([\w.]+)", re.M)
DECLARED_CLASS = re.compile(r"^(?:(?:internal|private|abstract|open|final|public|sealed|data)\s+)*(?:class|object)\s+(\w+)", re.M)


def costs_task(task):
    """A part of :screens:jvmTest (:screens:jvmTestCard, :screens:jvmTestParts) reads and writes the rows of the whole task: the class keys are the same."""
    return WHOLE_UI_TASK if task.startswith(WHOLE_UI_TASK) else task


def top_level(name):
    return name.split("$")[0]


def simple_name(name):
    return top_level(SUITE_NAME.sub("", name)).rsplit(".", 1)[-1]


def xml_cases(xml_dir):
    for path in sorted(Path(xml_dir).glob("*.xml")):
        for case in ET.parse(path).getroot().iter("testcase"):
            name = top_level(case.get("classname") or "")
            if name:
                yield name, TARGET_SUFFIX.sub("", case.get("name") or ""), float(case.get("time") or 0)


def class_seconds(xml_dir):
    seconds = {}
    for name, _, time in xml_cases(xml_dir):
        seconds[name] = seconds.get(name, 0.0) + time
    return seconds


def method_seconds(xml_dir):
    seconds = {}
    parameterized = set()
    for name, method, time in xml_cases(xml_dir):
        if PARAMETERIZED.search(method):
            parameterized.add(name)
        elif method:
            seconds[f"{name}#{method}"] = seconds.get(f"{name}#{method}", 0.0) + time
    return {unit: s for unit, s in seconds.items() if unit.partition("#")[0] not in parameterized}


def median_of(runs):
    names = {name for run in runs for name in run}
    return {name: statistics.median(run[name] for run in runs if name in run) for name in names}


def merge_dirs(dirs):
    return median_of([class_seconds(d) for d in dirs])


def merge_method_dirs(dirs):
    return median_of([method_seconds(d) for d in dirs])


def checkout_of(weights_file):
    """The checkout in which a module directory holds the file directly, None for a file elsewhere."""
    from verify_scope import MODULE_DIRS  # verify_scope imports this module
    folder = Path(weights_file).resolve().parent
    return next((root for root in folder.parents if folder.relative_to(root).as_posix() in MODULE_DIRS.values()), None)


def declared_classes(root):
    """Fully qualified top-level classes declared in the modules of the checkout; a name generated from parts has no declaration."""
    from verify_scope import MODULE_DIRS
    declared = set()
    for path in (p for directory in MODULE_DIRS.values() for p in Path(root, directory).glob("src/*/**/*.kt")):
        text = path.read_text(errors="replace")
        package = PACKAGE.search(text)
        prefix = package.group(1) + "." if package else ""
        declared |= {prefix + n for n in DECLARED_CLASS.findall(text)}
    return declared


def drop_stale(rows, root):
    """Rows of classes that moved or were deleted: a simple name declared by a module keeps only the rows of its own package."""
    declared = declared_classes(root)
    simple_declared = {n.rsplit(".", 1)[-1] for n in declared}

    def exists(name):
        return name in declared or name.rsplit(".", 1)[-1] not in simple_declared

    return {key: seconds for key, seconds in rows.items() if exists(key.partition("#")[0])}


def methods_path(path):
    return Path(str(path).removesuffix(".tsv") + ".methods.tsv")


def write_rows(out, rows):
    rows = sorted(rows.items(), key=lambda kv: (-kv[1], kv[0]))
    Path(out).write_text("".join(f"{name}\t{seconds:.1f}\n" for name, seconds in rows))


def write_weights(out, weights, methods=None):
    write_rows(out, weights)
    split = {u: s for u, s in (methods or {}).items() if weights.get(u.partition("#")[0], 0.0) > SPLIT_SECONDS}
    counts = Counter(u.partition("#")[0] for u in split)
    split = {u: s for u, s in split.items() if counts[u.partition("#")[0]] > 1}
    if split:
        write_rows(methods_path(out), split)
    else:
        methods_path(out).unlink(missing_ok=True)


def read_rows(path):
    rows = {}
    for line in Path(path).read_text().splitlines():
        name, _, seconds = line.partition("\t")
        if name and seconds:
            rows[name] = float(seconds)
    return rows


def read_weights(path):
    """class -> seconds, empty when there is no file: every class is then dealt by the hash of its name."""
    return read_rows(path) if Path(path).exists() else {}


def read_methods(path):
    """class -> {method: seconds} of the methods file beside the weights file, empty when there is none."""
    file = methods_path(path)
    methods = {}
    for unit, seconds in (read_rows(file) if file.exists() else {}).items():
        name, _, method = unit.partition("#")
        methods.setdefault(name, {})[method] = seconds
    return methods


def bucket(name, n):
    return int.from_bytes(hashlib.sha1(name.encode()).digest()[:8], "big") % n


def method_costs(name, weights, methods):
    """The methods of a split class with their seconds scaled so that they add up to the class weight: the methods file gives the
    proportions, so a weights file that moved on does not leave the two on different scales."""
    total = sum(methods[name].values())
    scale = weights[name] / total if total > 0 else 1.0
    return {m: s * scale for m, s in methods[name].items()}


def partition(classes, weights, n, shares=None, methods=None):
    """n sets of units, disjoint, covering the classes: "Class", or "Class#method" for each known method of a split class."""
    shares = shares or [1] * n
    methods = methods or {}
    classes = {top_level(c) for c in classes}
    shards = [set() for _ in range(n)]
    load = [0.0] * n
    costs = {}
    for name in classes & weights.keys():
        if name in methods:
            costs.update({f"{name}#{m}": s for m, s in method_costs(name, weights, methods).items()})
        else:
            costs[name] = weights[name] + CLASS_OVERHEAD
    for unit in sorted(costs, key=lambda u: (-costs[u], u)):
        first_done = min(range(n), key=lambda i: ((load[i] + costs[unit]) / shares[i], i))
        shards[first_done].add(unit)
        load[first_done] += costs[unit]
    for name in sorted(classes - weights.keys()):
        shards[bucket(name, n)].add(name)
    return shards


def method_patterns(unit):
    name, _, method = unit.partition("#")
    return {f"{name}.{method}", f"{name}$*.{method}"}


def patterns(shards, i, methods):
    """The lines assign prints for shard i (0-based): includes, then excludes."""
    n = len(shards)
    mine = shards[i]
    whole = {u for u in mine if "#" not in u}
    includes = set().union(*(method_patterns(u) for u in mine if "#" in u))
    excludes = set()
    for name in methods:
        units = {f"{name}#{m}" for m in methods[name]}
        if not units & set().union(*shards) or bucket(name, n) != i:
            continue
        whole.add(name)
        includes -= set().union(*(method_patterns(u) for u in units))
        excludes |= {"!" + p for u in units - mine for p in method_patterns(u)}
    return sorted(whole | includes) + sorted(excludes)


def filter_costs(filters, weights, methods=None):
    """unit -> predicted seconds for the --tests filters of one call. A filter that is exactly a known class is that class, or its
    methods when it is split; anything else (a pattern, Class.method, an unknown class) stays one unit named by the filter, priced
    from the classes it matches or the method it names, and at the median class weight when the file knows nothing of it."""
    methods = methods or {}
    median = statistics.median(weights.values()) if weights else 0.0
    costs = {}
    for text in dict.fromkeys(f.strip() for f in filters if f.strip()):
        name = top_level(text)
        if name in weights:
            if name in methods:
                costs.update({f"{name}#{m}": s for m, s in method_costs(name, weights, methods).items()})
            else:
                costs[name] = weights[name] + CLASS_OVERHEAD
            continue
        owner, _, method = text.rpartition(".")
        matched = [k for k in weights if fnmatchcase(k, text)]
        if matched:
            costs[text] = sum(weights[k] + CLASS_OVERHEAD for k in matched)
        elif owner in weights and method in methods.get(owner, {}):
            costs[text] = method_costs(owner, weights, methods)[method] + CLASS_OVERHEAD
        elif owner in weights:
            costs[text] = weights[owner] + CLASS_OVERHEAD
        else:
            costs[text] = median + CLASS_OVERHEAD
    return costs


def pack(costs, speeds):
    """(shards, finish): the units longest first, each on the slot that would finish it first, a slot's speed being the seconds
    of weight it does per second (a host twice as fast takes twice the load). A slot pays CLASS_OVERHEAD for each split class it
    touches."""
    shards = [set() for _ in speeds]
    load = [0.0] * len(speeds)
    for unit in sorted(costs, key=lambda u: (-costs[u], u)):
        slot = min(range(len(speeds)), key=lambda i: ((load[i] + costs[unit]) / speeds[i], i))
        shards[slot].add(unit)
        load[slot] += costs[unit]
    setups = [len({u.partition("#")[0] for u in shard if "#" in u}) * CLASS_OVERHEAD for shard in shards]
    return shards, [(load[i] + setups[i]) / speeds[i] for i in range(len(speeds))]


def place(filters, weights, speeds, methods=None):
    """(shards, finish) of the filters over the slots, finish being each slot's predicted seconds. A class with method rows is
    split only when that lowers the predicted makespan by more than SPLIT_GAIN, the biggest class first: a call whose classes
    already pack evenly keeps them whole. Every unit lands in exactly one shard and the same input gives the same placement."""
    methods = methods or {}
    split = {}
    shards, finish = pack(filter_costs(filters, weights, split), speeds)
    wanted = {top_level(f.strip()) for f in filters}
    for name in sorted(wanted & methods.keys() & weights.keys(), key=lambda n: (-weights[n], n)):
        trial = pack(filter_costs(filters, weights, {**split, name: methods[name]}), speeds)
        if max(trial[1]) < max(finish) - SPLIT_GAIN:
            split[name] = methods[name]
            shards, finish = trial
    return shards, finish


def cost_weights(costs, task, now, days=SPREAD_HISTORY_DAYS):
    """Class -> the median seconds of its passed runs of the task in costs.tsv over the last days; a run sums the class and its
    nested classes. Empty when the file is missing."""
    cutoff = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(now - days * 86400))
    task = costs_task(task)
    runs = {}
    try:
        text = Path(costs).read_text(errors="replace")
    except OSError:
        return {}
    for line in text.splitlines():
        row = line.split("\t")
        if len(row) == 7 and row[2] == "class" and costs_task(row[3]) == task and row[6] == "pass" and row[0][:19] >= cutoff:
            try:
                key = (top_level(SUITE_NAME.sub("", row[4])), row[1])
                runs[key] = runs.get(key, 0.0) + float(row[5])
            except ValueError:
                pass
    by_class = {}
    for (name, _), seconds in runs.items():
        by_class.setdefault(name, []).append(seconds)
    return {name: statistics.median(seconds) for name, seconds in by_class.items()}


def is_glob(text):
    return "*" in text or "?" in text


def spread(filters, weights, speeds, min_seconds=0.0, min_gain=0.0):
    """(lines, total, makespan) of one call split over at most len(speeds) slots, or None when the call holds under min_seconds of
    recorded class time or the split saves under min_gain seconds. lines[i] are the --tests patterns of slot i, "!" starting an
    exclude. A pattern that matches known classes becomes those classes, each in one slot; the slot with the lowest load keeps the
    pattern itself less the classes that went elsewhere, so a method of a class the weights do not know still runs exactly once.
    Every other filter goes whole to one slot. A slot is added only when it saves SPREAD_SETUP_SECONDS."""
    texts = list(dict.fromkeys(f.strip() for f in filters if f.strip()))
    wild, costs = {}, {}
    for text in texts:
        matched = sorted(k for k in weights if fnmatchcase(k, text)) if is_glob(text) else []
        if matched:
            wild[text] = matched
            costs.update({k: weights[k] + CLASS_OVERHEAD for k in matched})
        else:
            costs[text] = sum(filter_costs([text], weights).values())
    total = sum(costs.values())
    if len(speeds) < 2 or total <= min_seconds:
        return None
    best = None
    for k in range(2, len(speeds) + 1):
        shards, finish = pack(costs, speeds[:k])
        if best is None or max(finish) < best[1] - SPREAD_SETUP_SECONDS:
            best = (shards, max(finish), finish)
    shards, makespan, finish = best
    if total - makespan < min_gain:
        return None
    keeper = min((i for i in range(len(shards)) if shards[i]), key=lambda i: (finish[i], i))
    moved = {c for matched in wild.values() for c in matched}
    home = {u: i for i, shard in enumerate(shards) for u in shard}
    lines = [[] for _ in shards]
    for unit in sorted(home):
        i = home[unit]
        away = unit in moved and i != keeper
        if unit in texts or away:
            lines[i].append(unit)
        if away:
            lines[i].append(unit + "$*")
    lines[keeper] += sorted(wild)
    for name in sorted(moved):
        if home[name] != keeper:
            lines[keeper] += ["!" + name, "!" + name + "$*"]
    return [list(dict.fromkeys(slot)) for slot in lines], total, makespan


def stamp_cutoff(now, hours):
    return time.strftime("%Y%m%dT%H%M%SZ", time.gmtime(now - hours * 3600))


def recent_failures(task, costs, stamps, now, hours=FAILED_WINDOW_HOURS):
    """Simple class name -> seconds of its latest failed run of the task in the last hours: the "fail" class rows of costs.tsv, and
    the classes of the failure-class cache of the stamp logs (0.0 for a class only the cache knows, whose red run left no class row)."""
    failures = {}
    task = costs_task(task)
    if costs and Path(costs).exists():
        cutoff = time.strftime("%Y-%m-%dT%H:%M:%S", time.gmtime(now - hours * 3600))
        for line in Path(costs).read_text(errors="replace").splitlines():
            row = line.split("\t")
            if len(row) == 7 and row[2] == "class" and row[6] == "fail" and costs_task(row[3]) == task and row[0][:19] >= cutoff:
                try:
                    failures[simple_name(row[4])] = float(row[5])
                except ValueError:
                    pass
    cache = FAILURE_CACHES.get(task)
    if stamps and cache and Path(stamps, cache).exists():
        try:
            entries = json.loads(Path(stamps, cache).read_text())
        except ValueError:
            entries = {}
        cutoff = stamp_cutoff(now, hours)
        for entry, hit in entries.items():
            if entry[:16] >= cutoff:
                for name in hit.get("failed", []):
                    failures.setdefault(name, 0.0)
    return failures


def failed_first(classes, weights, failures):
    """The classes that failed recently, cheapest first: the weight of the class, else the seconds of its failed run, else not at all.
    The list stops before the class that would take it over FAILED_FIRST_SECONDS, so a heavy class that was fixed since does not
    hold up the rest of the set."""
    found = {top_level(c) for c in classes if simple_name(c) in failures}
    prices = {name: weights.get(name) or failures[simple_name(name)] for name in found}
    ordered, total = [], 0.0
    for name in sorted((n for n in found if prices[n]), key=lambda n: (prices[n], n)):
        if total + prices[name] > FAILED_FIRST_SECONDS:
            break
        ordered.append(name)
        total += prices[name]
    return ordered


def main_checkout():
    out = subprocess.run(["git", "rev-parse", "--path-format=absolute", "--git-common-dir"], capture_output=True, text=True)
    return Path(out.stdout.strip()).parent if out.returncode == 0 and out.stdout.strip() else None


def option(args, name, default=None):
    return args[args.index(name) + 1] if name in args and args.index(name) + 1 < len(args) else default


def parse_speeds(text):
    """n equal slots from "n", or one speed per slot from "s1,...,sn"."""
    if text.isdigit() and int(text) > 0:
        return [1.0] * int(text)
    try:
        speeds = [float(s) for s in text.split(",")]
    except ValueError:
        speeds = []
    if not speeds or any(s <= 0 for s in speeds):
        raise ValueError(f"slots {text!r} are not a count or positive speeds")
    return speeds


def parse_shares(text, n):
    shares = [int(s) for s in text.split(",") if s.isdigit() and int(s) > 0]
    if len(shares) != n or len(text.split(",")) != n:
        raise ValueError(f"shares {text!r} are not {n} positive integers")
    return shares


def parse_shard(text):
    """(i, n, shares) of "i/n" or "i/n:s1,...,sn"; shares is None for an even split."""
    spec, colon, shares = text.partition(":")
    i, _, n = spec.partition("/")
    if not (i.isdigit() and n.isdigit() and 1 <= int(i) <= int(n)):
        raise ValueError(f"shard {text!r} is not i/n with 1 <= i <= n")
    return int(i), int(n), parse_shares(shares, int(n)) if colon else None


def main(argv):
    command, args = (argv[1], argv[2:]) if len(argv) > 1 else ("", [])
    if command == "weights" and len(args) >= 2:
        weights, methods = merge_dirs(args[1:]), merge_method_dirs(args[1:])
        checkout = checkout_of(args[0])
        if checkout:
            weights, methods = drop_stale(weights, checkout), drop_stale(methods, checkout)
        write_weights(args[0], weights, methods)
    elif command == "assign" and len(args) == 2:
        i, n, shares = parse_shard(args[1])
        classes = [line.strip() for line in sys.stdin if line.strip()]
        methods = read_methods(args[0])
        shards = partition(classes, read_weights(args[0]), n, shares, methods)
        print("\n".join(patterns(shards, i - 1, {c: methods[c] for c in {top_level(c) for c in classes} & methods.keys()})))
    elif command == "place" and len(args) == 2:
        filters = [line.strip() for line in sys.stdin if line.strip()]
        weights, methods = read_weights(args[0]), read_methods(args[0])
        shards, finish = place(filters, weights, parse_speeds(args[1]), methods)
        for i, shard in enumerate(shards):
            owned = {c: methods[c] for c in {top_level(f) for f in filters} & methods.keys()}
            print("\n".join(f"{i + 1}\t{line}" for line in patterns(shards, i, owned)))
            print(f"slot {i + 1}/{len(shards)}: {len(shard)} units, {finish[i]:.0f} s", file=sys.stderr)
    elif command == "spread" and args and option(args, "--costs") and option(args, "--task"):
        filters = [line.strip() for line in sys.stdin if line.strip()]
        weights = cost_weights(option(args, "--costs"), option(args, "--task"), int(option(args, "--now", time.time())))
        planned = spread(filters, weights, parse_speeds(args[0]), float(option(args, "--min-seconds", 0)), float(option(args, "--min-gain", 0)))
        if planned is None:
            print(f"spread_skipped known_classes={len(weights)} filters={len(filters)}", file=sys.stderr)
        else:
            lines, total, makespan = planned
            for i, slot in enumerate(lines):
                print("\n".join(f"{i + 1}\t{line}" for line in slot))
            print(f"spread slots={sum(bool(s) for s in lines)} class_seconds={total:.0f} longest_slot_seconds={makespan:.0f}", file=sys.stderr)
    elif command == "order" and len(args) >= 2:
        main = main_checkout()
        check_dir = Path(option(args, "--check-dir") or (main / "unsynced/check" if main else "/nonexistent"))
        failures = recent_failures(args[1], check_dir / "costs.tsv", check_dir / "stamps", int(option(args, "--now", time.time())))
        classes = [line.strip() for line in sys.stdin if line.strip()]
        for name in failed_first(classes, read_weights(args[0]) if Path(args[0]).exists() else {}, failures):
            print(name)
    elif command == "sums" and len(args) == 2:
        weights, methods = read_weights(args[0]), read_methods(args[0])
        _, n, shares = parse_shard("1/" + args[1])
        for i, shard in enumerate(partition(weights, weights, n, shares, methods), 1):
            seconds = sum(method_costs(u.partition("#")[0], weights, methods)[u.partition("#")[2]] if "#" in u else weights[u] for u in shard)
            print(f"shard {i}/{n}: {len(shard)} units, {seconds:.0f} s")
    else:
        print(__doc__.strip().split("\n\n")[0], file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
