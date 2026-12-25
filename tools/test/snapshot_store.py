"""Roborazzi baselines outside git: a tracked manifest names the image each path expects, the PNGs live in a content-addressed store.

python3 -I tools/test/snapshot_store.py materialize|capture [path]|adopt|moves|settle|gc [--daily]|seed [commit]|probe HOST|merge BASE OURS THEIRS

The master loop is the only writer of the tracked manifest. capture (the finalizer of recordRoborazziJvm) stores the images and writes
the tracked manifest with their lines to unsynced/app/snapshots.local.manifest, so a lane's record run leaves the tree clean.

The loop compares by a record run, which fails on an assertion and never on an image: an emptied goldens folder, then
`:desktopApp:recordRoborazziJvm -x :desktopApp:captureSnapshots`, then moves stores the images that differ from the manifest and prints
{"moves": [{"name", "before", "after"}], "gone": [{"name", "before"}], "tests": ["*.<Class>"]}, gone being manifest lines with no image;
a second record run with those --tests at the same commit, then settle with that JSON on stdin prints
{"settled": [...], "unstable": [{..., "second"}], "gone": [...]}: equal bytes rewrite the manifest line, different ones leave it and both
renders stay in the store (an image the second render did not leave is unstable with second null), gone lines leave the manifest.
The image directory is a class name unless the SnapshotRule of a source names one: tests then lists every class of the file.

gc keeps the blobs of the manifests of master, of every worktree and of the last two weeks.

probe HOST records PROBE_CLASSES here and on HOST and compares the sha256 of every image: the lines `snapshots_probe_different` and
`snapshots_probe_missing` name the images, the exit status is 1 unless all are equal. It leaves the local render in the goldens folder.
"""
import argparse
import fcntl
import hashlib
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import sys
import tempfile
import time

MANIFEST = Path("client/apps/desktop/snapshots.manifest")
LOCAL_MANIFEST = Path("unsynced/app/snapshots.local.manifest")
GOLDENS = Path("unsynced/app/snapshots")
TRACKED = "client/apps/desktop/snapshots"
STORE_ENV = "FRESENCE_SNAPSHOT_STORE"
KEEP_DAYS = 14
GRACE_SECONDS = 3600
GC_STAMP = "last-gc"
GC_INTERVAL_SECONDS = 24 * 3600
PROBE_CLASSES = ("FirstRunSnapshotTest", "SeasonSnapshotTest", "SheetsSnapshotTest")
RAN_ON = re.compile(r"^(?:tools/build|dev)/gradle: running on (\S+)$", re.M)
FICLONE = 0x40049409
SNAPSHOT_SOURCES = "client/apps/desktop/src/snapshot/kotlin"
RULE_DIRECTORY = re.compile(r'SnapshotRule\("(\w+)"\)')
PUBLIC_CLASS = re.compile(r"^class (\w+)", re.M)


class StoreError(Exception):
    pass


def git(root, *args, check=True):
    done = subprocess.run(["git", "-C", str(root), *args], capture_output=True, text=True)
    if check and done.returncode:
        raise StoreError(f"snapshots_git_failed args={' '.join(args)} error={done.stderr.strip()}")
    return done.stdout if done.returncode == 0 else None


def toplevel(cwd="."):
    return Path(git(cwd, "rev-parse", "--show-toplevel").strip())


def main_checkout(root):
    return Path(git(root, "rev-parse", "--path-format=absolute", "--git-common-dir").strip()).parent


def store_dir(root):
    if os.environ.get(STORE_ENV):
        return Path(os.environ[STORE_ENV])
    return main_checkout(root) / "unsynced" / "snapshots"


def blob_path(store, sha):
    return store / "blobs" / sha[:2] / f"{sha}.png"


def sha256_bytes(data):
    return hashlib.sha256(data).hexdigest()


def sha256_file(path):
    digest = hashlib.sha256()
    with open(path, "rb") as file:
        for chunk in iter(lambda: file.read(1 << 20), b""):
            digest.update(chunk)
    return digest.hexdigest()


def parse_manifest(text):
    entries = {}
    for line in text.splitlines():
        if line.strip():
            sha, name = line.split("  ", 1)
            entries[name] = sha
    return entries


def format_manifest(entries):
    return "".join(f"{sha}  {name}\n" for name, sha in sorted(entries.items()))


def merge_manifests(base, ours, theirs):
    merged, conflicts = dict(ours), []
    for name in sorted(set(base) | set(ours) | set(theirs)):
        mine, other, was = ours.get(name), theirs.get(name), base.get(name)
        if mine == other or other == was:
            continue
        if mine != was:
            conflicts.append(name)
        elif other is None:
            del merged[name]
        else:
            merged[name] = other
    return merged, conflicts


def merge_files(base, ours, theirs):
    def read(path):
        return parse_manifest(Path(path).read_text()) if Path(path).is_file() else {}

    merged, conflicts = merge_manifests(read(base), read(ours), read(theirs))
    Path(ours).write_text(format_manifest(merged))
    return conflicts


def read_manifest(root):
    path = Path(root) / MANIFEST
    return parse_manifest(path.read_text()) if path.is_file() else {}


def write_manifest(root, entries, name=MANIFEST):
    path = Path(root) / name
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(format_manifest(entries))


def goldens_dir(root):
    return Path(root) / GOLDENS


def golden_names(root):
    base = goldens_dir(root)
    return sorted(p.relative_to(base).as_posix() for p in base.rglob("*.png")) if base.is_dir() else []


def clone(src, dst):
    dst.parent.mkdir(parents=True, exist_ok=True)
    tmp = dst.with_name(f"{dst.name}.tmp")
    with open(src, "rb") as source, open(tmp, "wb") as target:
        try:
            fcntl.ioctl(target.fileno(), FICLONE, source.fileno())
        except OSError:
            source.seek(0)
            while chunk := source.read(1 << 20):
                target.write(chunk)
    os.replace(tmp, dst)


def put_blob(store, path, sha):
    blob = blob_path(store, sha)
    if blob.is_file():
        return
    clone(path, blob)
    blob.chmod(0o444)


def prune_empty_dirs(base):
    for folder in sorted((p for p in base.rglob("*") if p.is_dir()), reverse=True):
        try:
            folder.rmdir()
        except OSError:
            pass


def materialize(root):
    wanted, store, base = read_manifest(root), store_dir(root), goldens_dir(root)
    base.mkdir(parents=True, exist_ok=True)
    removed = 0
    for name in golden_names(root):
        if name not in wanted:
            (base / name).unlink()
            removed += 1
    prune_empty_dirs(base)
    copied, missing = 0, []
    for name, sha in sorted(wanted.items()):
        target = base / name
        if target.is_file() and sha256_file(target) == sha:
            continue
        blob = blob_path(store, sha)
        if not blob.is_file():
            missing.append((name, sha, "snapshots_blob_missing"))
            continue
        clone(blob, target)
        if sha256_file(target) != sha:
            target.unlink()
            missing.append((name, sha, "snapshots_blob_corrupt"))
            continue
        copied += 1
    return {"files": len(wanted), "copied": copied, "removed": removed, "missing": missing}


def capture(root, only=None):
    store, base, entries = store_dir(root), goldens_dir(root), read_manifest(root)
    names = [only] if only else golden_names(root)
    changed = []
    for name in names:
        path = base / name
        if not path.is_file():
            raise StoreError(f"snapshots_golden_missing name={name}")
        sha = sha256_file(path)
        put_blob(store, path, sha)
        if entries.get(name) != sha:
            entries[name] = sha
            changed.append(name)
    write_manifest(root, entries, LOCAL_MANIFEST)
    return changed


def adopt(root):
    store, base, entries = store_dir(root), goldens_dir(root), read_manifest(root)
    differing = []
    for name in golden_names(root):
        sha = sha256_file(base / name)
        if entries.get(name) == sha:
            put_blob(store, base / name, sha)
        else:
            differing.append(name)
    return differing


def class_groups(root):
    """{image directory: the classes that render into it} of the snapshot sources whose SnapshotRule names its directory."""
    groups = {}
    for path in sorted((Path(root) / SNAPSHOT_SOURCES).rglob("*.kt")):
        text = path.read_text()
        for directory in RULE_DIRECTORY.findall(text):
            groups.setdefault(directory, set()).update(PUBLIC_CLASS.findall(text))
    return groups


def image_directory(groups, name):
    return next((directory for directory, classes in groups.items() if name in classes), name)


def group_siblings(root, names):
    """The classes beside names that render into the same image directories: a run of one class leaves the lines of its siblings with no image."""
    groups = class_groups(root)
    directories = {image_directory(groups, name) for name in names}
    return {name for directory in directories for name in groups.get(directory, ())} - set(names)


def directories(root, classes):
    groups = class_groups(root)
    return {image_directory(groups, name) for name in classes}


def moves(root, classes=None):
    store, base, entries = store_dir(root), goldens_dir(root), read_manifest(root)
    groups = class_groups(root)
    if classes is not None:
        wanted = directories(root, classes)
        entries = {name: sha for name, sha in entries.items() if name.split("/", 1)[0] in wanted}
    found, rendered = [], golden_names(root)
    for name in rendered:
        sha = sha256_file(base / name)
        if entries.get(name) != sha:
            put_blob(store, base / name, sha)
            found.append({"name": name, "before": entries.get(name), "after": sha})
    gone = [{"name": name, "before": entries[name]} for name in sorted(entries.keys() - set(rendered))]
    moved = {move["name"].split("/", 1)[0] for move in found if "/" in move["name"]}
    classes = sorted({name for directory in moved for name in groups.get(directory, {directory})})
    return {"moves": found, "gone": gone, "tests": [f"*.{name}" for name in classes]}


def settle(root, first):
    store, base, entries = store_dir(root), goldens_dir(root), read_manifest(root)
    settled, unstable = [], []
    for move in first["moves"]:
        path = base / move["name"]
        if not path.is_file():
            unstable.append({**move, "second": None})
            continue
        second = sha256_file(path)
        put_blob(store, path, second)
        if second == move["after"]:
            entries[move["name"]] = second
            settled.append(move)
        else:
            unstable.append({**move, "second": second})
    gone = first.get("gone", [])
    for line in gone:
        entries.pop(line["name"], None)
    if settled or gone:
        write_manifest(root, entries)
    return {"settled": settled, "unstable": unstable, "gone": gone}


def manifest_at(root, ref):
    text = git(root, "show", f"{ref}:{MANIFEST.as_posix()}", check=False)
    return set(parse_manifest(text).values()) if text else set()


def kept_hashes(root):
    kept = manifest_at(root, "master")
    worktrees = git(root, "worktree", "list", "--porcelain")
    for line in worktrees.splitlines():
        if line.startswith("HEAD "):
            kept |= manifest_at(root, line.split()[1])
        elif line.startswith("worktree "):
            working = Path(line.split(" ", 1)[1]) / MANIFEST
            if working.is_file():
                kept |= set(parse_manifest(working.read_text()).values())
    commits = git(root, "log", f"--since={KEEP_DAYS}.days", "--format=%H", "--", MANIFEST.as_posix())
    for commit in commits.split():
        kept |= manifest_at(root, commit)
    return kept


def gc(root):
    kept = kept_hashes(root)
    if not kept:
        raise StoreError("snapshots_gc_no_manifest")
    blobs, removed, young = store_dir(root) / "blobs", 0, time.time() - GRACE_SECONDS
    if blobs.is_dir():
        for blob in blobs.rglob("*.png"):
            if blob.stem not in kept and blob.stat().st_mtime < young:
                blob.unlink()
                removed += 1
        prune_empty_dirs(blobs)
    return {"kept": len(kept), "removed": removed}


def gc_daily(root):
    store = store_dir(root)
    stamp = store / GC_STAMP
    if not store.is_dir() or (stamp.is_file() and time.time() - stamp.stat().st_mtime < GC_INTERVAL_SECONDS):
        return None
    stamp.touch()
    return gc(root)


def tracked_images(root, commit):
    out = subprocess.run(["git", "-C", str(root), "ls-tree", "-r", "-z", commit, "--", TRACKED], capture_output=True)
    if out.returncode:
        raise StoreError(f"snapshots_git_failed args=ls-tree {commit} error={out.stderr.decode().strip()}")
    images = {}
    for record in out.stdout.split(b"\0"):
        if record:
            meta, path = record.decode().split("\t", 1)
            if path.endswith(".png"):
                images[path[len(TRACKED) + 1:]] = meta.split()[2]
    return images


def seed(root, commit="HEAD"):
    images = tracked_images(root, commit)
    if not images:
        raise StoreError(f"snapshots_seed_no_images commit={commit}")
    store, entries = store_dir(root), {}
    reader = subprocess.Popen(["git", "-C", str(root), "cat-file", "--batch"], stdin=subprocess.PIPE, stdout=subprocess.PIPE)
    for name, object_id in images.items():
        reader.stdin.write(f"{object_id}\n".encode())
        reader.stdin.flush()
        size = int(reader.stdout.readline().split()[2])
        data = reader.stdout.read(size)
        reader.stdout.read(1)
        sha = sha256_bytes(data)
        blob = blob_path(store, sha)
        if not blob.is_file():
            blob.parent.mkdir(parents=True, exist_ok=True)
            tmp = blob.with_name(f"{blob.name}.tmp")
            tmp.write_bytes(data)
            tmp.chmod(0o444)
            os.replace(tmp, blob)
        entries[name] = sha
    reader.stdin.close()
    reader.wait()
    reader.stdout.close()
    write_manifest(root, entries)
    return len(entries)


def hash_images(base, classes):
    return {path.relative_to(base).as_posix(): sha256_file(path) for name in classes for path in sorted((base / name).rglob("*.png"))}


def compare_hashes(local, remote):
    return {
        "equal": sorted(name for name in local if remote.get(name) == local[name]),
        "different": sorted(name for name in local if name in remote and remote[name] != local[name]),
        "missing": sorted(name for name in local if name not in remote),
        "extra": sorted(name for name in remote if name not in local),
    }


def render_probe_set(root, env, host):
    base = goldens_dir(root)
    for name in PROBE_CLASSES:
        shutil.rmtree(base / name, ignore_errors=True)
    tests = [arg for name in PROBE_CLASSES for arg in ("--tests", f"*.{name}")]
    done = subprocess.run([str(Path(root) / "tools" / "build" / "gradle"), ":desktopApp:recordRoborazziJvm", *tests], cwd=root,
                          env={**os.environ, **env}, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True)
    label = host or "local"
    if done.returncode:
        raise StoreError(f"snapshots_probe_render_failed host={label} status={done.returncode}")
    ran_on = RAN_ON.search(done.stdout)
    if (ran_on.group(1) if ran_on else None) != host:
        raise StoreError(f"snapshots_probe_wrong_host wanted={label} ran_on={ran_on.group(1) if ran_on else 'local'}")
    return hash_images(base, PROBE_CLASSES)


def probe(root, host):
    base = goldens_dir(root)
    kept = Path(tempfile.mkdtemp(prefix="snapshot-probe-"))
    try:
        local = render_probe_set(root, {"FRESENCE_OFFLOAD_OFF": "1"}, None)
        if not local:
            raise StoreError("snapshots_probe_no_images host=local")
        for name in PROBE_CLASSES:
            shutil.copytree(base / name, kept / name)
        remote = render_probe_set(root, {"FRESENCE_OFFLOAD_HOST": host, "FRESENCE_OFFLOAD_ONLY": "1", "FRESENCE_OFFLOAD_RECORD_HOST": host}, host)
        for name in PROBE_CLASSES:
            shutil.rmtree(base / name, ignore_errors=True)
            shutil.copytree(kept / name, base / name)
    finally:
        shutil.rmtree(kept, ignore_errors=True)
    return compare_hashes(local, remote)


def relative_name(root, path):
    candidate = Path(path)
    return (candidate.relative_to(goldens_dir(root)) if candidate.is_absolute() else candidate).as_posix()


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    commands = parser.add_subparsers(dest="command", required=True)
    commands.add_parser("materialize")
    commands.add_parser("capture").add_argument("path", nargs="?")
    commands.add_parser("adopt")
    commands.add_parser("moves", help="goldens that differ from the manifest after a record run, as JSON")
    commands.add_parser("settle", help="reads the JSON of moves on stdin after the second render")
    commands.add_parser("gc").add_argument("--daily", action="store_true", help="skip when the last run was under a day ago")
    commands.add_parser("seed").add_argument("commit", nargs="?", default="HEAD")
    commands.add_parser("probe", help="record the fixed set here and on HOST, compare the image hashes").add_argument("host")
    merge = commands.add_parser("merge", help="git merge driver of the manifest, the result goes to OURS")
    for name in ("base", "ours", "theirs"):
        merge.add_argument(name)
    args = parser.parse_args(argv)
    if args.command == "merge":
        conflicts = merge_files(args.base, args.ours, args.theirs)
        for name in conflicts:
            print(f"snapshots_merge_conflict name={name}", file=sys.stderr)
        return 1 if conflicts else 0
    try:
        root = toplevel()
        if args.command == "materialize":
            result = materialize(root)
            for name, sha, event in result["missing"]:
                print(f"{event} name={name} sha256={sha}", file=sys.stderr)
            print(f"snapshots_materialized files={result['files']} copied={result['copied']} removed={result['removed']} missing={len(result['missing'])}")
            return 1 if result["missing"] else 0
        if args.command == "capture":
            changed = capture(root, relative_name(root, args.path) if args.path else None)
            print(f"snapshots_captured changed={len(changed)}")
        elif args.command == "adopt":
            differing = adopt(root)
            for name in differing:
                print(f"snapshots_adopt_differs name={name}", file=sys.stderr)
            print(f"snapshots_adopted differing={len(differing)}")
            return 1 if differing else 0
        elif args.command == "moves":
            print(json.dumps(moves(root)))
        elif args.command == "settle":
            print(json.dumps(settle(root, json.load(sys.stdin))))
        elif args.command == "probe":
            result = probe(root, args.host)
            for event in ("different", "missing", "extra"):
                for name in result[event]:
                    print(f"snapshots_probe_{event} host={args.host} name={name}", file=sys.stderr)
            print(f"snapshots_probed host={args.host} equal={len(result['equal'])} different={len(result['different'])} "
                  f"missing={len(result['missing'])} extra={len(result['extra'])}")
            return 1 if result["different"] or result["missing"] or result["extra"] else 0
        elif args.command == "gc":
            result = gc_daily(root) if args.daily else gc(root)
            if result:
                print(f"snapshots_gc kept={result['kept']} removed={result['removed']}")
        else:
            print(f"snapshots_seeded files={seed(root, args.commit)}")
    except StoreError as error:
        print(error, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
