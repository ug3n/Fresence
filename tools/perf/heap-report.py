# /// script
# requires-python = ">=3.11"
# dependencies = ["perfetto"]
# ///
"""Java heap report for an ART hprof (tools/run/android heap): tools/perf/heap-report.py [--mapping m.txt] [--path <class>] [before.hprof] <after.hprof>
Prints the reachable heap, Recomposers with their pending snapshot invalidations, and the classes that hold the most
bytes, or with two dumps, the classes that grew between them. --path aggregates the shortest GC root paths of
sampled instances of a class, cut at the first instance of that class on the path."""
import argparse
import re
from collections import Counter, defaultdict, deque

from perfetto.trace_processor import TraceProcessor

TOP_CLASSES = 30
PATH_SAMPLES = 400
TOP_PATHS = 4
RECOMPOSER = "androidx.compose.runtime.Recomposer"
# Recomposer drains this set every frame, so a set that only grows means a Recomposer that no longer gets frames
PENDING_SETS = ("snapshotInvalidations",)


def read_mapping(path):
    classes, fields, current = {}, defaultdict(dict), None
    if not path:
        return classes, fields
    for line in open(path, encoding="utf-8"):
        if line.startswith("#"):
            continue
        if not line.startswith(" "):
            m = re.match(r"(\S+) -> (\S+):", line)
            if m:
                current = m.group(1)
                classes[m.group(2)] = current
        elif current and "(" not in line:
            m = re.match(r"\s+\S+ (\S+) -> (\S+)$", line)
            if m:
                fields[current][m.group(2)] = m.group(1)
    return classes, fields


class Heap:
    def __init__(self, path, mapping):
        classes, fields = mapping
        self.tp = TraceProcessor(trace=path)
        self.cls, self.root = {}, {}
        for r in self.tp.query("select o.id, c.name, o.self_size, o.root_type from heap_graph_object o "
                               "join heap_graph_class c on o.type_id = c.id where o.reachable"):
            self.cls[r.id] = (self.name(r.name, classes), r.self_size or 0)
            if r.root_type:
                self.root[r.id] = r.root_type
        self.out = defaultdict(list)
        for r in self.tp.query("select owner_id, owned_id, field_name from heap_graph_reference where owned_id is not null"):
            if r.owner_id in self.cls and r.owned_id in self.cls:
                owner_class, _, field = (r.field_name or "").rpartition(".")
                owner_class = classes.get(owner_class, owner_class)
                self.out[r.owner_id].append((r.owned_id, fields[owner_class].get(field, field)))

    @staticmethod
    def name(raw, classes):
        base, array = re.match(r"(.*?)((?:\[\])*)$", raw).groups()
        return classes.get(base, base) + array

    def histogram(self):
        h = defaultdict(lambda: [0, 0])
        for name, size in self.cls.values():
            h[name][0] += 1
            h[name][1] += size
        return h

    def field(self, obj, name):
        return [o for o, f in self.out[obj] if f == name]

    def pending(self, recomposer, name):
        sets = self.field(recomposer, name)
        arrays = [a for s in sets for a in self.field(s, "elements")]
        return sum(len(self.out[a]) for a in arrays)

    def paths(self, target):
        parent = {r: None for r in self.root}
        queue = deque(self.root)
        while queue:
            x = queue.popleft()
            for y, f in self.out[x]:
                if y not in parent:
                    parent[y] = (x, f)
                    queue.append(y)
        found = [o for o, (n, _) in self.cls.items() if n == target and o in parent]
        counts = Counter()
        for obj in found[::max(1, len(found) // PATH_SAMPLES)]:
            chain, x = [], obj
            while parent[x]:
                p, f = parent[x]
                chain.append(f"{self.cls[p][0]} .{f}")
                x = p
            chain.append(f"ROOT {self.cls[x][0]} {self.root[x]}")
            chain.reverse()
            cut = next((i for i, c in enumerate(chain) if c.startswith(target + " .")), len(chain))
            counts["\n    ".join(chain[:cut + 1])] += 1
        return len(found), counts


def mb(size):
    return f"{size / 1e6:8.1f} MB"


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--mapping")
    ap.add_argument("--path")
    ap.add_argument("dumps", nargs="+")
    args = ap.parse_args()
    if len(args.dumps) > 2:
        ap.error("one or two dumps")
    mapping = read_mapping(args.mapping)
    heaps = [Heap(p, mapping) for p in args.dumps]
    after = heaps[-1]
    print(f"reachable {mb(sum(s for _, s in after.cls.values()))} in {len(after.cls)} objects")
    for obj, (name, _) in after.cls.items():
        if name == RECOMPOSER:
            print(f"Recomposer {obj}: " + " ".join(f"{s}={after.pending(obj, s)}" for s in PENDING_SETS))
    h = after.histogram()
    if len(heaps) == 2:
        before = heaps[0].histogram()
        rows = sorted(((k, c - before.get(k, (0, 0))[0], s - before.get(k, (0, 0))[1]) for k, (c, s) in h.items()), key=lambda r: -r[2])
        print(f"\ngrew from {args.dumps[0]}:")
    else:
        rows = sorted(((k, c, s) for k, (c, s) in h.items()), key=lambda r: -r[2])
        print("\nlargest classes:")
    for name, count, size in rows[:TOP_CLASSES]:
        print(f"  {mb(size)} {count:>8} {name}")
    if args.path:
        total, counts = after.paths(args.path)
        print(f"\nroot paths of {args.path} ({total} reachable, {sum(counts.values())} sampled):")
        for chain, n in counts.most_common(TOP_PATHS):
            print(f"  x{n}\n    {chain}")


main()
