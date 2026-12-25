# /// script
# requires-python = ">=3.11"
# ///
import json
import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))
import snapshot_store as store  # noqa: E402

TOOL = Path(__file__).resolve().parent / "snapshot_store.py"
HOOK = Path(__file__).resolve().parents[1] / "hooks" / "pre-commit"
TRACKED = Path(store.TRACKED)


class StoreTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        base = Path(self.tmp.name)
        self.store = base / "store"
        env = mock.patch.dict(os.environ, {
            "FRESENCE_SNAPSHOT_STORE": str(self.store), "GIT_CONFIG_GLOBAL": "/dev/null", "GIT_CONFIG_SYSTEM": "/dev/null",
            "GIT_AUTHOR_NAME": "t", "GIT_AUTHOR_EMAIL": "t@t", "GIT_COMMITTER_NAME": "t", "GIT_COMMITTER_EMAIL": "t@t",
        })
        env.start()
        self.addCleanup(env.stop)
        self.root = base / "repo"
        self.root.mkdir()
        self.git("init", "-q", "-b", "master")

    def git(self, *args, cwd=None):
        return subprocess.run(["git", "-C", str(cwd or self.root), *args], check=True, capture_output=True, text=True).stdout

    def commit(self, message="c"):
        self.git("add", "-A")
        self.git("commit", "-q", "-m", message)
        return self.git("rev-parse", "HEAD").strip()

    def tracked(self, **images):
        for name, data in images.items():
            path = self.root / TRACKED / f"{name}.png"
            path.parent.mkdir(parents=True, exist_ok=True)
            path.write_bytes(data)

    def golden(self, name, data):
        path = self.root / store.GOLDENS / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
        return path

    def blob(self, data):
        return store.blob_path(self.store, store.sha256_bytes(data))

    def manifest_text(self):
        return (self.root / store.MANIFEST).read_text()

    def set_manifest(self, **images):
        store.write_manifest(self.root, {f"{name}.png": store.sha256_bytes(data) for name, data in images.items()})
        for data in images.values():
            self.put(data)

    def put(self, data):
        blob = self.blob(data)
        blob.parent.mkdir(parents=True, exist_ok=True)
        blob.write_bytes(data)

    def goldens(self):
        base = self.root / store.GOLDENS
        return {p.relative_to(base).as_posix(): p.read_bytes() for p in base.rglob("*.png")}


class ManifestTest(StoreTest):
    def test_lines_are_sorted_by_name_with_two_spaces(self):
        text = store.format_manifest({"B/z.png": "bb", "A/y.png": "aa"})
        self.assertEqual(text, "aa  A/y.png\nbb  B/z.png\n")
        self.assertEqual(store.parse_manifest(text), {"A/y.png": "aa", "B/z.png": "bb"})

    def test_names_with_spaces_survive(self):
        self.assertEqual(store.parse_manifest("aa  A/two words.png\n"), {"A/two words.png": "aa"})


class SeedTest(StoreTest):
    def test_seed_stores_every_png_of_the_commit_and_writes_the_manifest(self):
        self.tracked(**{"Card/a": b"one", "Card/b": b"two", "Room/c": b"one"})
        (self.root / TRACKED / "notes.txt").write_text("not an image")
        self.commit()
        self.assertEqual(store.seed(self.root), 3)
        self.assertEqual(store.parse_manifest(self.manifest_text()), {
            "Card/a.png": store.sha256_bytes(b"one"), "Card/b.png": store.sha256_bytes(b"two"), "Room/c.png": store.sha256_bytes(b"one")})
        self.assertEqual(self.blob(b"two").read_bytes(), b"two")

    def test_seed_reads_the_named_commit_not_the_working_tree(self):
        self.tracked(**{"Card/a": b"old"})
        first = self.commit()
        self.tracked(**{"Card/a": b"new"})
        self.commit()
        store.seed(self.root, first)
        self.assertEqual(self.manifest_text(), f"{store.sha256_bytes(b'old')}  Card/a.png\n")

    def test_seed_without_images_fails(self):
        (self.root / "f").write_text("x")
        self.commit()
        with self.assertRaises(store.StoreError):
            store.seed(self.root)


class MaterializeTest(StoreTest):
    def test_goldens_become_the_manifest_and_stale_files_go(self):
        self.set_manifest(**{"Card/a": b"one", "Card/b": b"two"})
        self.golden("Card/b.png", b"edited")
        self.golden("Old/gone.png", b"stale")
        result = store.materialize(self.root)
        self.assertEqual(self.goldens(), {"Card/a.png": b"one", "Card/b.png": b"two"})
        self.assertEqual((result["copied"], result["removed"], result["missing"]), (2, 1, []))
        self.assertFalse((self.root / store.GOLDENS / "Old").exists())

    def test_a_second_run_copies_nothing(self):
        self.set_manifest(**{"Card/a": b"one"})
        store.materialize(self.root)
        self.assertEqual(store.materialize(self.root)["copied"], 0)

    def test_a_missing_blob_is_named_and_the_rest_is_still_made(self):
        self.set_manifest(**{"Card/a": b"one", "Card/b": b"two"})
        self.blob(b"two").unlink()
        result = store.materialize(self.root)
        self.assertEqual([(name, event) for name, _, event in result["missing"]], [("Card/b.png", "snapshots_blob_missing")])
        self.assertEqual(self.goldens(), {"Card/a.png": b"one"})

    def test_a_corrupt_blob_is_reported_and_not_left_in_goldens(self):
        self.set_manifest(**{"Card/a": b"one"})
        self.blob(b"one").write_bytes(b"damaged")
        result = store.materialize(self.root)
        self.assertEqual([(name, event) for name, _, event in result["missing"]], [("Card/a.png", "snapshots_blob_corrupt")])
        self.assertEqual(self.goldens(), {})

    def test_writing_a_golden_does_not_touch_the_blob(self):
        self.set_manifest(**{"Card/a": b"one"})
        store.materialize(self.root)
        with open(self.root / store.GOLDENS / "Card/a.png", "r+b") as golden:
            golden.write(b"XXX")
        self.assertEqual(self.blob(b"one").read_bytes(), b"one")

    def test_command_exits_non_zero_and_names_the_image(self):
        self.set_manifest(**{"Card/a": b"one"})
        self.blob(b"one").unlink()
        done = subprocess.run([sys.executable, "-I", str(TOOL), "materialize"], cwd=self.root, capture_output=True, text=True)
        self.assertEqual(done.returncode, 1)
        self.assertIn("snapshots_blob_missing name=Card/a.png", done.stderr)


class CaptureTest(StoreTest):
    def local_text(self):
        return (self.root / store.LOCAL_MANIFEST).read_text()

    def test_new_and_changed_goldens_are_stored_and_listed_in_the_local_manifest(self):
        self.set_manifest(**{"Card/a": b"one", "Card/b": b"two"})
        self.golden("Card/a.png", b"one")
        self.golden("Card/b.png", b"two-edited")
        self.golden("Card/c.png", b"three")
        self.assertEqual(store.capture(self.root), ["Card/b.png", "Card/c.png"])
        self.assertEqual(store.parse_manifest(self.local_text()), {
            "Card/a.png": store.sha256_bytes(b"one"), "Card/b.png": store.sha256_bytes(b"two-edited"), "Card/c.png": store.sha256_bytes(b"three")})
        self.assertEqual(self.blob(b"three").read_bytes(), b"three")

    def test_a_record_run_in_a_lane_leaves_the_tracked_manifest_and_git_status_clean(self):
        (self.root / ".gitignore").write_text("unsynced/\n")
        self.set_manifest(**{"Card/a": b"one"})
        self.commit("manifest")
        before = self.manifest_text()
        self.golden("Card/a.png", b"one-edited")
        self.golden("Card/new.png", b"added")
        done = subprocess.run([sys.executable, "-I", str(TOOL), "capture"], cwd=self.root, capture_output=True, text=True)
        self.assertEqual((done.returncode, done.stdout.strip()), (0, "snapshots_captured changed=2"), done.stderr)
        self.assertEqual(self.manifest_text(), before)
        self.assertEqual(self.git("status", "--porcelain"), "")
        self.assertEqual(store.parse_manifest(self.local_text())["Card/a.png"], store.sha256_bytes(b"one-edited"))

    def test_an_unchanged_tree_makes_a_local_manifest_equal_to_the_tracked_one(self):
        self.set_manifest(**{"Card/a": b"one"})
        store.materialize(self.root)
        self.assertEqual(store.capture(self.root), [])
        self.assertEqual(self.local_text(), self.manifest_text())

    def test_one_path_touches_one_line(self):
        self.set_manifest(**{"Card/a": b"one", "Card/b": b"two"})
        self.golden("Card/a.png", b"one-edited")
        self.golden("Card/b.png", b"two-edited")
        self.assertEqual(store.capture(self.root, "Card/a.png"), ["Card/a.png"])
        entries = store.parse_manifest(self.local_text())
        self.assertEqual(entries["Card/a.png"], store.sha256_bytes(b"one-edited"))
        self.assertEqual(entries["Card/b.png"], store.sha256_bytes(b"two"))

    def test_lines_of_missing_goldens_stay(self):
        self.set_manifest(**{"Card/a": b"one"})
        self.assertEqual(store.capture(self.root), [])
        self.assertIn("Card/a.png", self.local_text())

    def test_a_path_without_a_golden_fails(self):
        with self.assertRaises(store.StoreError):
            store.capture(self.root, "Card/none.png")

    def test_the_command_takes_an_absolute_path_inside_goldens(self):
        golden = self.golden("Card/a.png", b"one")
        done = subprocess.run([sys.executable, "-I", str(TOOL), "capture", str(golden)], cwd=self.root, capture_output=True, text=True)
        self.assertEqual((done.returncode, done.stdout.strip()), (0, "snapshots_captured changed=1"), done.stderr)


class AdoptTest(StoreTest):
    def test_matching_goldens_enter_the_store_and_the_others_are_listed(self):
        store.write_manifest(self.root, {"Card/a.png": store.sha256_bytes(b"one"), "Card/b.png": store.sha256_bytes(b"two")})
        self.golden("Card/a.png", b"one")
        self.golden("Card/b.png", b"other")
        self.golden("Card/new.png", b"fresh")
        self.assertEqual(store.adopt(self.root), ["Card/b.png", "Card/new.png"])
        self.assertTrue(self.blob(b"one").is_file())
        self.assertFalse(self.blob(b"other").exists())


class SecondRenderTest(StoreTest):
    def first_render(self):
        self.set_manifest(**{"Card/a": b"one", "Card/b": b"two", "Room/c": b"three"})
        store.materialize(self.root)
        self.golden("Card/a.png", b"one-moved")
        self.golden("Room/d.png", b"added")
        return store.moves(self.root)

    def test_a_record_run_lists_changed_and_added_images_and_the_classes_to_render_again(self):
        first = self.first_render()
        self.assertEqual(first, {
            "moves": [
                {"name": "Card/a.png", "before": store.sha256_bytes(b"one"), "after": store.sha256_bytes(b"one-moved")},
                {"name": "Room/d.png", "before": None, "after": store.sha256_bytes(b"added")},
            ],
            "gone": [],
            "tests": ["*.Card", "*.Room"],
        })
        self.assertTrue(self.blob(b"one-moved").is_file())
        self.assertEqual(store.parse_manifest(self.manifest_text())["Card/a.png"], store.sha256_bytes(b"one"))

    def test_a_run_of_some_classes_leaves_the_manifest_lines_of_the_others_alone(self):
        self.set_manifest(**{"Card/a": b"one", "Room/c": b"three"})
        store.materialize(self.root)
        (self.root / store.GOLDENS / "Room/c.png").unlink()
        self.golden("Card/a.png", b"one-moved")
        found = store.moves(self.root, {"Card"})
        self.assertEqual(([m["name"] for m in found["moves"]], found["gone"], found["tests"]), (["Card/a.png"], [], ["*.Card"]))
        self.assertEqual([line["name"] for line in store.moves(self.root)["gone"]], ["Room/c.png"])

    def test_equal_bytes_of_the_second_render_become_the_manifest_line(self):
        first = self.first_render()
        result = store.settle(self.root, first)
        self.assertEqual((result["settled"], result["unstable"]), (first["moves"], []))
        entries = store.parse_manifest(self.manifest_text())
        self.assertEqual(entries["Card/a.png"], store.sha256_bytes(b"one-moved"))
        self.assertEqual(entries["Room/d.png"], store.sha256_bytes(b"added"))
        self.assertEqual(entries["Card/b.png"], store.sha256_bytes(b"two"))

    def test_different_bytes_of_the_second_render_leave_the_line_and_store_both_renders(self):
        first = self.first_render()
        before = self.manifest_text()
        self.golden("Card/a.png", b"one-moved-again")
        result = store.settle(self.root, first)
        self.assertEqual(result["unstable"], [{
            "name": "Card/a.png", "before": store.sha256_bytes(b"one"), "after": store.sha256_bytes(b"one-moved"),
            "second": store.sha256_bytes(b"one-moved-again"),
        }])
        self.assertEqual([move["name"] for move in result["settled"]], ["Room/d.png"])
        self.assertEqual(store.parse_manifest(self.manifest_text())["Card/a.png"], store.parse_manifest(before)["Card/a.png"])
        self.assertEqual(self.blob(b"one-moved").read_bytes(), b"one-moved")
        self.assertEqual(self.blob(b"one-moved-again").read_bytes(), b"one-moved-again")

    def test_a_manifest_line_whose_image_no_longer_renders_leaves_the_manifest(self):
        self.set_manifest(**{"Card/a": b"one", "AwaitingKeySnapshotTest/b": b"removed class"})
        self.golden("Card/a.png", b"one")
        first = store.moves(self.root)
        self.assertEqual((first["moves"], first["gone"]), ([], [{"name": "AwaitingKeySnapshotTest/b.png", "before": store.sha256_bytes(b"removed class")}]))
        self.assertEqual(store.settle(self.root, first)["gone"], first["gone"])
        self.assertEqual(store.read_manifest(self.root), {"Card/a.png": store.sha256_bytes(b"one")})

    def test_an_image_the_second_render_did_not_leave_is_unstable_and_does_not_stop_the_others(self):
        first = self.first_render()
        (self.root / store.GOLDENS / "Room/d.png").unlink()
        result = store.settle(self.root, first)
        self.assertEqual([move["name"] for move in result["settled"]], ["Card/a.png"])
        self.assertEqual(result["unstable"], [{"name": "Room/d.png", "before": None, "after": store.sha256_bytes(b"added"), "second": None}])
        self.assertNotIn("Room/d.png", store.read_manifest(self.root))

    def snapshot_source(self, name, directory, *classes):
        path = self.root / store.SNAPSHOT_SOURCES / f"{name}.kt"
        path.parent.mkdir(parents=True, exist_ok=True)
        body = "".join(f"class {cls} : {name}Base() {{}}\n" for cls in classes)
        path.write_text(f'abstract class {name}Base {{ val rule = SnapshotRule("{directory}") }}\ninternal class Holders\n{body}')

    def test_the_images_of_a_split_class_name_the_classes_to_render_again_not_their_directory(self):
        self.snapshot_source("Conn", "ConnSnapshotTest", "ConnIconSnapshotTest", "ConnPanelSnapshotTest")
        self.set_manifest(**{"ConnSnapshotTest/a": b"one", "ConnSnapshotTest/b": b"two"})
        store.materialize(self.root)
        self.golden("ConnSnapshotTest/a.png", b"one-moved")
        self.assertEqual(store.moves(self.root)["tests"], ["*.ConnIconSnapshotTest", "*.ConnPanelSnapshotTest"])

    def test_a_run_of_one_split_class_compares_the_manifest_lines_of_its_directory(self):
        self.snapshot_source("Conn", "ConnSnapshotTest", "ConnIconSnapshotTest", "ConnPanelSnapshotTest")
        self.set_manifest(**{"ConnSnapshotTest/a": b"one"})
        store.materialize(self.root)
        self.golden("ConnSnapshotTest/a.png", b"one")
        found = store.moves(self.root, {"ConnPanelSnapshotTest"})
        self.assertEqual(([m["name"] for m in found["moves"]], found["gone"]), ([], []))
        self.assertEqual(store.group_siblings(self.root, {"ConnPanelSnapshotTest"}), {"ConnIconSnapshotTest"})
        self.assertEqual(store.group_siblings(self.root, {"CardSnapshotTest"}), set())

    def test_the_commands_speak_json(self):
        self.first_render()
        moved = subprocess.run([sys.executable, "-I", str(TOOL), "moves"], cwd=self.root, capture_output=True, text=True)
        self.assertEqual(moved.returncode, 0, moved.stderr)
        done = subprocess.run([sys.executable, "-I", str(TOOL), "settle"], cwd=self.root, input=moved.stdout, capture_output=True, text=True)
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual([move["name"] for move in json.loads(done.stdout)["settled"]], ["Card/a.png", "Room/d.png"])


class MergeTest(StoreTest):
    def setUp(self):
        super().setUp()
        attributes = (TOOL.parents[2] / ".gitattributes").read_text()
        (self.root / ".gitattributes").write_text(attributes)
        self.git("config", "merge.snapshot-manifest.driver", f"python3 -I {TOOL} merge %O %A %B")
        self.set_manifest(a=b"a", b=b"b", c=b"c")
        self.commit("base")

    def branch_with(self, branch, **images):
        self.git("switch", "-q", "-c", branch, "master")
        entries = store.read_manifest(self.root)
        entries.update({f"{name}.png": store.sha256_bytes(data) for name, data in images.items() if data})
        for name in [name for name, data in images.items() if data is None]:
            del entries[f"{name}.png"]
        store.write_manifest(self.root, entries)
        return self.commit(branch)

    def pick(self, onto, commit):
        self.git("switch", "-q", onto)
        return subprocess.run(["git", "-C", str(self.root), "cherry-pick", commit], capture_output=True, text=True)

    def test_two_branches_changing_neighbouring_images_cherry_pick_without_a_conflict(self):
        self.branch_with("one", a=b"a2")
        other = self.branch_with("two", b=b"b2", c=None)
        self.assertEqual(self.pick("one", other).returncode, 0)
        self.assertEqual(store.read_manifest(self.root), {"a.png": store.sha256_bytes(b"a2"), "b.png": store.sha256_bytes(b"b2")})

    def test_both_branches_changing_the_same_image_differently_is_a_conflict_naming_it(self):
        self.branch_with("one", a=b"a2")
        other = self.branch_with("two", a=b"a3", b=b"b2")
        picked = self.pick("one", other)
        self.assertNotEqual(picked.returncode, 0)
        self.assertIn("snapshots_merge_conflict name=a.png", picked.stderr)
        self.assertEqual(store.read_manifest(self.root)["b.png"], store.sha256_bytes(b"b2"))

    def test_both_branches_recording_the_same_image_agree(self):
        self.branch_with("one", a=b"a2")
        other = self.branch_with("two", a=b"a2", c=b"c2")
        self.assertEqual(self.pick("one", other).returncode, 0)
        self.assertEqual(store.read_manifest(self.root)["c.png"], store.sha256_bytes(b"c2"))


class GcTest(StoreTest):
    def setUp(self):
        super().setUp()
        self.tracked(**{"Card/a": b"master"})
        self.set_manifest(**{"Card/a": b"master"})
        self.commit("master manifest")
        self.old = [b"old-a", b"old-b"]

    def age(self, data):
        old = time.time() - 2 * store.GRACE_SECONDS
        os.utime(self.blob(data), (old, old))

    def test_unreferenced_blobs_go_and_referenced_ones_stay(self):
        for data in (b"master", *self.old):
            self.put(data)
            self.age(data)
        result = store.gc(self.root)
        self.assertTrue(self.blob(b"master").is_file())
        self.assertFalse(any(self.blob(data).exists() for data in self.old))
        self.assertEqual(result["removed"], 2)

    def test_blobs_of_a_worktree_head_and_of_its_uncommitted_manifest_stay(self):
        other = Path(self.tmp.name) / "other"
        self.git("worktree", "add", "-q", "-b", "side", str(other))
        store.write_manifest(other, {"Card/a.png": store.sha256_bytes(b"side-head")})
        self.git("add", "-A", cwd=other)
        self.git("commit", "-q", "-m", "side", cwd=other)
        store.write_manifest(other, {"Card/a.png": store.sha256_bytes(b"side-dirty")})
        for data in (b"side-head", b"side-dirty", b"loose"):
            self.put(data)
            self.age(data)
        store.gc(self.root)
        self.assertTrue(self.blob(b"side-head").is_file())
        self.assertTrue(self.blob(b"side-dirty").is_file())
        self.assertFalse(self.blob(b"loose").exists())

    def test_an_earlier_manifest_of_the_last_two_weeks_stays(self):
        store.write_manifest(self.root, {"Card/a.png": store.sha256_bytes(b"older")})
        self.commit("older")
        store.write_manifest(self.root, {"Card/a.png": store.sha256_bytes(b"newest")})
        self.commit("newest")
        for data in (b"older", b"newest"):
            self.put(data)
            self.age(data)
        store.gc(self.root)
        self.assertTrue(self.blob(b"older").is_file())

    def test_a_blob_just_written_is_not_collected(self):
        self.put(b"fresh")
        store.gc(self.root)
        self.assertTrue(self.blob(b"fresh").is_file())

    def test_no_manifest_anywhere_refuses_to_empty_the_store(self):
        bare = Path(self.tmp.name) / "bare"
        bare.mkdir()
        self.git("init", "-q", "-b", "master", cwd=bare)
        (bare / "f").write_text("x")
        self.git("add", "-A", cwd=bare)
        self.git("commit", "-q", "-m", "c", cwd=bare)
        self.put(b"keep-me")
        with self.assertRaises(store.StoreError):
            store.gc(bare)
        self.assertTrue(self.blob(b"keep-me").is_file())

    def stamp(self):
        return self.store / store.GC_STAMP

    def age_stamp(self, seconds):
        then = time.time() - seconds
        os.utime(self.stamp(), (then, then))

    def test_first_run_collects_and_leaves_the_stamp(self):
        self.put(b"loose")
        self.age(b"loose")
        self.assertEqual(store.gc_daily(self.root)["removed"], 1)
        self.assertTrue(self.stamp().is_file())

    def test_a_second_run_within_a_day_does_nothing(self):
        store.gc_daily(self.root)
        self.put(b"loose")
        self.age(b"loose")
        self.assertIsNone(store.gc_daily(self.root))
        self.assertTrue(self.blob(b"loose").is_file())

    def test_a_run_after_a_day_collects_again(self):
        store.gc_daily(self.root)
        self.age_stamp(store.GC_INTERVAL_SECONDS + 60)
        self.put(b"loose")
        self.age(b"loose")
        self.assertEqual(store.gc_daily(self.root)["removed"], 1)

    def test_a_missing_store_is_not_created(self):
        shutil.rmtree(self.store, ignore_errors=True)
        self.assertIsNone(store.gc_daily(self.root))
        self.assertFalse(self.store.exists())

    def test_the_command_prints_one_line_on_a_run_and_nothing_when_skipped(self):
        self.put(b"loose")
        first = subprocess.run([sys.executable, "-I", str(TOOL), "gc", "--daily"], cwd=self.root, capture_output=True, text=True)
        second = subprocess.run([sys.executable, "-I", str(TOOL), "gc", "--daily"], cwd=self.root, capture_output=True, text=True)
        self.assertEqual((first.returncode, first.stdout), (0, "snapshots_gc kept=1 removed=0\n"))
        self.assertEqual((second.returncode, second.stdout), (0, ""))


class StoreLocationTest(StoreTest):
    def test_default_store_is_unsynced_snapshots_of_the_main_checkout_seen_from_a_worktree(self):
        del os.environ["FRESENCE_SNAPSHOT_STORE"]
        (self.root / "f").write_text("x")
        self.commit()
        other = Path(self.tmp.name) / "other"
        self.git("worktree", "add", "-q", "-b", "side", str(other))
        self.assertEqual(store.store_dir(other), (self.root / "unsynced" / "snapshots").resolve())


class PreCommitHookTest(StoreTest):
    def stage_manifest(self, **images):
        store.write_manifest(self.root, {f"{name}.png": store.sha256_bytes(data) for name, data in images.items()})
        self.git("add", str(store.MANIFEST))

    def hook(self, loop="1"):
        env = {k: v for k, v in os.environ.items() if k not in ("CLAUDECODE", "FRESENCE_SNAPSHOT_LOOP")}
        return subprocess.run([HOOK], cwd=self.root, env={**env, **({"FRESENCE_SNAPSHOT_LOOP": loop} if loop else {})}, capture_output=True, text=True)

    def test_a_lane_commit_naming_the_manifest_is_refused(self):
        self.stage_manifest(**{"Card/a": b"one"})
        self.put(b"one")
        done = self.hook(loop=None)
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("written by the master loop only", done.stderr)
        self.assertIn("snapshots.local.manifest", done.stderr)

    def test_the_loops_commit_of_the_manifest_passes(self):
        self.stage_manifest(**{"Card/a": b"one"})
        self.put(b"one")
        done = self.hook(loop="1")
        self.assertEqual(done.returncode, 0, done.stderr)

    def test_deleting_the_manifest_is_refused(self):
        self.stage_manifest(**{"Card/a": b"one"})
        self.commit()
        self.git("rm", "-q", str(store.MANIFEST))
        self.assertEqual(self.hook(loop=None).returncode, 1)

    def test_a_lane_commit_without_the_manifest_passes(self):
        (self.root / "f").write_text("x")
        self.git("add", "f")
        self.assertEqual(self.hook(loop=None).returncode, 0)

    def test_a_manifest_naming_a_missing_blob_blocks_the_commit_and_lists_the_image(self):
        self.stage_manifest(**{"Card/a": b"one", "Card/b": b"two"})
        self.put(b"one")
        done = self.hook()
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("Card/b.png", done.stderr)
        self.assertNotIn("Card/a.png", done.stderr)

    def test_a_manifest_with_every_blob_passes(self):
        self.stage_manifest(**{"Card/a": b"one"})
        self.put(b"one")
        self.assertEqual(self.hook().returncode, 0)

    def test_a_commit_without_the_manifest_is_not_checked(self):
        (self.root / "f").write_text("x")
        self.git("add", "f")
        self.assertEqual(self.hook().returncode, 0)


class SigningHookTest(StoreTest):
    def setUp(self):
        super().setUp()
        base = Path(self.tmp.name)
        self.key = base / "key"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(self.key)], check=True)
        self.socket = base / "agent.sock"
        agent = subprocess.Popen(["ssh-agent", "-D", "-a", str(self.socket)], stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL)
        self.addCleanup(agent.wait)
        self.addCleanup(agent.terminate)
        for _ in range(100):
            if self.socket.exists():
                break
            time.sleep(0.01)
        self.assertTrue(self.socket.exists())
        self.env = {**os.environ, "SSH_AUTH_SOCK": str(self.socket), "CLAUDECODE": "", "COMMIT_PATHS": "f"}
        self.git("config", "gpg.format", "ssh")
        self.git("config", "commit.gpgsign", "true")
        self.git("config", "user.signingkey", str(self.key) + ".pub")
        (self.root / "tools/test").mkdir(parents=True)
        quirks = self.root / "tools/test/quirks"
        quirks.write_text("#!/bin/sh\nexit 0\n")
        quirks.chmod(0o755)
        (self.root / ".git/hooks/pre-commit").symlink_to(HOOK)
        (self.root / "f").write_text("change\n")
        self.git("add", "f")

    def commit_attempt(self, **env):
        return subprocess.run(["git", "commit", "-qm", "test signing"], cwd=self.root,
                              env={**self.env, **env}, stdin=subprocess.DEVNULL, capture_output=True, text=True, timeout=5)

    def test_missing_signing_key_blocks_a_real_commit_without_a_tty(self):
        done = self.commit_attempt()
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("! ssh-add ~/.ssh/id_rsa", done.stderr)
        self.assertIn("Continue other work instead of retrying", done.stderr)
        self.assertEqual(self.git("rev-list", "--all"), "")

    def test_missing_signing_key_also_blocks_a_temporary_index_commit(self):
        index = str(Path(self.tmp.name) / "temporary-index")
        env = {**self.env, "GIT_INDEX_FILE": index}
        subprocess.run(["git", "read-tree", "--empty"], cwd=self.root, env=env, check=True)
        subprocess.run(["git", "add", "f"], cwd=self.root, env=env, check=True)
        done = self.commit_attempt(GIT_INDEX_FILE=index, CLAUDECODE="1")
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("SSH signing key is not loaded", done.stderr)

    def test_loaded_signing_key_allows_a_real_signed_commit(self):
        subprocess.run(["ssh-add", str(self.key)], env=self.env, check=True, capture_output=True)
        done = self.commit_attempt()
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("gpgsig -----BEGIN SSH SIGNATURE-----", self.git("cat-file", "-p", "HEAD"))

    def test_a_tree_from_before_tools_still_gets_its_quirk_hints(self):
        self.git("config", "commit.gpgsign", "false")
        (self.root / "dev").mkdir()
        (self.root / "tools/test/quirks").rename(self.root / "dev/quirks")
        (self.root / "dev/quirks").write_text("#!/bin/sh\necho old-layout-quirk\n")
        done = self.commit_attempt()
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertIn("old-layout-quirk", done.stderr)

    def test_signing_off_allows_a_commit_without_a_loaded_key(self):
        self.git("config", "commit.gpgsign", "false")
        done = self.commit_attempt()
        self.assertEqual(done.returncode, 0, done.stderr)

    def test_an_unrelated_loaded_key_does_not_allow_the_commit(self):
        other = Path(self.tmp.name) / "other"
        subprocess.run(["ssh-keygen", "-q", "-t", "ed25519", "-N", "", "-f", str(other)], check=True)
        subprocess.run(["ssh-add", str(other)], env=self.env, check=True, capture_output=True)
        done = self.commit_attempt()
        self.assertEqual(done.returncode, 1, done.stderr)
        self.assertIn("SSH signing key is not loaded", done.stderr)


class HashProbeTest(unittest.TestCase):
    def test_compare_names_equal_different_missing_and_extra_images(self):
        local = {"A/one.png": "1", "A/two.png": "2", "B/three.png": "3"}
        remote = {"A/one.png": "1", "A/two.png": "x", "B/four.png": "4"}
        self.assertEqual(store.compare_hashes(local, remote), {
            "equal": ["A/one.png"], "different": ["A/two.png"], "missing": ["B/three.png"], "extra": ["B/four.png"]})

    def test_compare_of_identical_sets_has_only_equal(self):
        hashes = {"A/one.png": "1", "A/two.png": "2"}
        self.assertEqual(store.compare_hashes(hashes, dict(hashes)),
                         {"equal": ["A/one.png", "A/two.png"], "different": [], "missing": [], "extra": []})

    def test_hash_images_reads_only_the_named_class_folders(self):
        with tempfile.TemporaryDirectory() as tmp:
            base = Path(tmp)
            for name, data in (("A/one.png", b"1"), ("A/sub/two.png", b"2"), ("B/three.png", b"3")):
                (base / name).parent.mkdir(parents=True, exist_ok=True)
                (base / name).write_bytes(data)
            self.assertEqual(store.hash_images(base, ["A"]), {"A/one.png": store.sha256_bytes(b"1"), "A/sub/two.png": store.sha256_bytes(b"2")})


class HashProbeRunTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)
        patch = mock.patch.object(store, "PROBE_CLASSES", ("A", "B"))
        patch.start()
        self.addCleanup(patch.stop)

    def render(self, host_bytes, ran_on="primarypc", status=0):
        def run(command, **kwargs):
            on_host = "FRESENCE_OFFLOAD_RECORD_HOST" in kwargs["env"]
            base = self.root / store.GOLDENS
            for name, local_bytes in (("A/one.png", b"1"), ("B/two.png", b"2")):
                (base / name).parent.mkdir(parents=True, exist_ok=True)
                (base / name).write_bytes(host_bytes.get(name, local_bytes) if on_host else local_bytes)
            line = f"tools/build/gradle: running on {ran_on}\n" if on_host else ""
            return subprocess.CompletedProcess(command, status, stdout=line)
        return mock.patch.object(store.subprocess, "run", run)

    def test_probe_of_a_host_that_renders_the_same_bytes_is_all_equal(self):
        with self.render({}):
            result = store.probe(self.root, "primarypc")
        self.assertEqual((result["equal"], result["different"], result["missing"]), (["A/one.png", "B/two.png"], [], []))

    def test_probe_names_the_image_the_host_rendered_differently(self):
        with self.render({"B/two.png": b"other"}):
            result = store.probe(self.root, "primarypc")
        self.assertEqual((result["equal"], result["different"]), (["A/one.png"], ["B/two.png"]))

    def test_probe_leaves_the_local_render_in_the_goldens_folder(self):
        with self.render({"A/one.png": b"other"}):
            store.probe(self.root, "primarypc")
        self.assertEqual((self.root / store.GOLDENS / "A/one.png").read_bytes(), b"1")

    def test_probe_refuses_a_run_that_went_to_another_host(self):
        with self.render({}, ran_on="joinedpc"), self.assertRaisesRegex(store.StoreError, "snapshots_probe_wrong_host"):
            store.probe(self.root, "primarypc")

    def test_probe_refuses_a_failed_render(self):
        with self.render({}, status=1), self.assertRaisesRegex(store.StoreError, "snapshots_probe_render_failed host=local"):
            store.probe(self.root, "primarypc")


if __name__ == "__main__":
    unittest.main()
