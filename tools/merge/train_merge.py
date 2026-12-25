"""Deterministic merges of the files that lanes edit together, run by train.py when a cherry-pick stops on them.

A file that has a merge here is merged per line or per key, so two lanes changing different lines (neighbouring ones too) or different keys
both land; a line or key that both sides changed stays a conflict.
"""
import difflib
import fnmatch
import json

LINE_FILES = ("client/*/nightly-tests.txt",)
ROW_FILES = ("client/ui/screens/test-weights.tsv", "client/ui/screens/test-weights.methods.tsv")
JSON_FILES = ("tools/test/slow-test-baseline.json", "dev/tools/slow-test-baseline.json")
MISSING = object()


class Conflict(Exception):
    pass


def merges(path):
    return any(fnmatch.fnmatchcase(path, pattern) for pattern in (*LINE_FILES, *ROW_FILES, *JSON_FILES))


def merge_text(path, base, ours, theirs):
    """The merged text, or None when the file has no merge here or both sides changed the same line or key."""
    try:
        if any(fnmatch.fnmatchcase(path, pattern) for pattern in JSON_FILES):
            return merge_json_text(base, ours, theirs)
        merged = merge_lines(base, ours, theirs)
        if any(fnmatch.fnmatchcase(path, pattern) for pattern in ROW_FILES):
            keys = [line.split("\t", 1)[0] for line in merged]
            if len(keys) != len(set(keys)):
                raise Conflict
        return "".join(merged)
    except Conflict:
        return None


def hunks(base, other):
    matcher = difflib.SequenceMatcher(None, base, other, autojunk=False)
    return [(i1, i2, other[j1:j2]) for tag, i1, i2, j1, j2 in matcher.get_opcodes() if tag != "equal"]


def overlap(a, b):
    if a[0] == a[1] and b[0] == b[1]:
        return a[0] == b[0]
    if a[0] == a[1]:
        return b[0] < a[0] < b[1]
    if b[0] == b[1]:
        return a[0] < b[0] < a[1]
    return a[0] < b[1] and b[0] < a[1]


def merge_lines(base_text, ours_text, theirs_text):
    texts = (base_text, ours_text, theirs_text)
    if any(text and not text.endswith("\n") for text in texts):
        raise Conflict
    base, ours, theirs = (text.splitlines(keepends=True) for text in texts)
    mine, other = hunks(base, ours), hunks(base, theirs)
    merged, position, i, j = [], 0, 0, 0
    while i < len(mine) or j < len(other):
        a = mine[i] if i < len(mine) else None
        b = other[j] if j < len(other) else None
        if a and b and overlap(a, b):
            if a == b:
                step = (a[0], a[1], a[2], 1, 1)
            elif a[0] == a[1] == b[0] == b[1]:
                step = (a[0], a[1], a[2] + b[2], 1, 1)
            else:
                raise Conflict
        elif b is None or (a is not None and a[:2] <= b[:2]):
            step = (*a, 1, 0)
        else:
            step = (*b, 0, 1)
        start, end, new, di, dj = step
        merged += base[position:start] + new
        position, i, j = end, i + di, j + dj
    return merged + base[position:]


def merge_json_value(base, ours, theirs):
    if ours == base:
        return theirs
    if theirs == base:
        return ours
    if isinstance(base, dict) and isinstance(ours, dict) and isinstance(theirs, dict):
        merged = {key: merge_json_value(base.get(key, MISSING), ours.get(key, MISSING), theirs.get(key, MISSING))
                  for key in sorted(base.keys() | ours.keys() | theirs.keys())}
        return {key: value for key, value in merged.items() if value is not MISSING}
    raise Conflict


def merge_json_text(base_text, ours_text, theirs_text):
    base = json.loads(base_text)
    if dump_json(base) != base_text:
        raise Conflict
    return dump_json(merge_json_value(base, json.loads(ours_text), json.loads(theirs_text)))


def dump_json(value):
    return json.dumps(value, indent=1, sort_keys=True) + "\n"
