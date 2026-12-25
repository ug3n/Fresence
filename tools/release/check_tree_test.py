# /// script
# requires-python = ">=3.11"
# ///
import importlib.machinery
import importlib.util
import json
import os
import subprocess
import tempfile
import unittest
import zipfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
loader = importlib.machinery.SourceFileLoader("check_tree", str(HERE / "check-tree"))
spec = importlib.util.spec_from_loader("check_tree", loader)
ct = importlib.util.module_from_spec(spec)
loader.exec_module(ct)

FAKE_KEY = "aB3dE5" + "gH7jK9" + "mN1pQ3" + "sT5vX7" + "zA9cE1" + "gI3kL5"
FAKE_TOKEN = "ghp_" + "aB3dE5gH7jK9mN1pQ3sT5vX7zA9cE1gI3kL5"
GIT_ENV = {
    **os.environ,
    "GIT_AUTHOR_NAME": "Owner", "GIT_AUTHOR_EMAIL": "owner@example.com",
    "GIT_COMMITTER_NAME": "Owner", "GIT_COMMITTER_EMAIL": "owner@example.com",
}

FILES = [
    "CLAUDE.md", ".claude/settings.json", "server/CLAUDE.md", "client/README.md", "cli/main.go", "packaging/install.sh",
    "protocol/go/keys.go", "go.mod", "README.md", "LICENSE", ".gitignore", ".github/workflows/public-ci.yml", "tools/release/check-tree",
]
LINKS = {
    "AGENTS.md": "CLAUDE.md",
    "packaging/arch/LICENSE": "../../LICENSE",
    "guide": "client",
}
BROKEN_LINKS = {
    "server/AGENTS.md": "GONE.md",
    "outside": "../elsewhere",
    "absolute": "/etc/hostname",
}


def run(*cmd, cwd):
    return subprocess.run(cmd, cwd=cwd, env=GIT_ENV, check=True, capture_output=True, text=True).stdout


def put(root: Path, rel: str, text: str = "x\n"):
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.write_text(text)


def link(root: Path, rel: str, target: str):
    p = root / rel
    p.parent.mkdir(parents=True, exist_ok=True)
    p.symlink_to(target)


def commit(root: Path):
    run("git", "add", "-A", "--force", cwd=root)
    run("git", "commit", "-q", "-m", "change", cwd=root)


class TreeTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = Path(self.tmp.name) / "repo"
        self.repo.mkdir()
        self.out = Path(self.tmp.name) / "out"
        run("git", "init", "-q", "-b", "master", cwd=self.repo)
        for rel in FILES:
            put(self.repo, rel)
        for rel, target in LINKS.items():
            link(self.repo, rel, target)
        commit(self.repo)

    def export(self):
        ct.write_tree("HEAD", self.out, self.repo)

    def test_every_tracked_file_is_checked_and_nothing_else(self):
        put(self.repo, ".git/info/exclude", "local/\n")
        put(self.repo, "local/notes.md")
        put(self.repo, "client/draft.kt")
        self.export()
        self.assertEqual(ct.tree_files(self.out), set(FILES) | set(LINKS))

    def test_clean_tree_passes(self):
        self.assertEqual(ct.check_ref("HEAD", repo=self.repo), [])

    def test_symlink_out_of_the_tree_or_to_nothing_is_reported(self):
        for rel, target in BROKEN_LINKS.items():
            link(self.repo, rel, target)
        commit(self.repo)
        causes = ct.check_ref("HEAD", ("paths",), self.repo)
        self.assertEqual(sorted(c.split()[1] for c in causes), sorted(BROKEN_LINKS), causes)

    def test_personal_data_in_any_directory_is_reported(self):
        published = ("README.md", "LICENSE", ".gitignore", "CLAUDE.md", ".claude/settings.json", "dev/tool.py", "newthing/a.md", ".github/workflows/public-ci.yml")
        self.export()
        for path in published:
            put(self.out, path, "someone@gmail" + ".com\n")
        causes = ct.check_secrets(self.out)
        self.assertEqual(sorted(c.split()[1].split(":")[0] for c in causes), sorted(published), causes)

    def test_planted_key_is_reported_with_file_and_line(self):
        put(self.repo, "cli/config.go", f'package cli\n\nconst token = "{FAKE_TOKEN}"\n')
        commit(self.repo)
        causes = ct.check_ref("HEAD", ("secrets",), self.repo)
        self.assertTrue(any(c.startswith("secrets: cli/config.go:3 ") for c in causes), causes)

    def test_test_vectors_by_path_are_allowed(self):
        self.export()
        put(self.out, "protocol/tests/testdata/vectors/k.json", f'{{"api_key": "{FAKE_KEY}"}}\n')
        self.assertEqual(ct.check_secrets(self.out), [])
        put(self.out, "protocol/go/keys_extra.go", f'package protocol\n\nconst token = "{FAKE_TOKEN}"\n')
        self.assertEqual(len(ct.check_secrets(self.out)), 1)

    def test_provider_token_in_test_vectors_is_reported(self):
        self.export()
        put(self.out, "protocol/tests/testdata/vectors/k.json", f'{{"api_key": "{FAKE_TOKEN}"}}\n')
        self.assertEqual(len(ct.check_secrets(self.out)), 1)

    def test_personal_data_is_reported(self):
        self.export()
        put(self.out, "protocol/tests/testdata/vectors/p.json", '"HOME=/home/' + 'carol/x"\n"SteamAppUser=ber' + 'upor"\n"someone@gmail' + '.com"\n"https://fresence.sentry.io/issues/' + '123456789/"\n')
        put(self.out, "server/releases.go", 'package server\n\nconst former = "/Berupor/Fresence/releases"\n')
        causes = ct.check_secrets(self.out)
        self.assertEqual(sorted(c.split()[-1] for c in causes), ["author-login", "home-path", "personal-email", "sentry-issue-link"], causes)

    def test_home_paths_of_invented_logins_pass_and_others_are_reported(self):
        self.export()
        invented = ("a", "b", "u", "x", "me", "alice", "bob", "dev")
        put(self.out, "cli/invented.txt", "".join(f"/home/{n}/file\n" for n in invented))
        self.assertEqual(ct.check_secrets(self.out), [])
        put(self.out, "cli/real.txt", "/home/" + "carol/file\n/home/" + "alicia/file\n")
        self.assertEqual(len(ct.check_secrets(self.out)), 2)

    def test_uncovered_resource_fails_license_check(self):
        self.export()
        put(self.out, "client/ui/screens/src/commonMain/composeResources/files/clip.mp4")
        put(self.out, "client/ui/screens/src/commonMain/composeResources/values/strings.xml")
        causes = ct.check_licenses(self.out)
        self.assertEqual(causes, ["licenses: client/ui/screens/src/commonMain/composeResources/files/clip.mp4 is covered by no files glob in client/release/licenses/libraries"])

    def test_glob_in_a_record_covers_resources(self):
        self.export()
        put(self.out, "client/ui/screens/src/commonMain/composeResources/files/clip.mp4")
        put(self.out, "client/ui/screens/src/commonMain/composeResources/font/f.ttf")
        record = {"uniqueId": "x", "licenses": ["CC0"], "files": ["client/ui/screens/src/commonMain/composeResources/files/*.mp4", "**/font/*.ttf"]}
        put(self.out, "client/release/licenses/libraries/x.json", json.dumps(record))
        self.assertEqual(ct.check_licenses(self.out), [])

    def test_record_without_license_or_with_bad_files_fails(self):
        self.export()
        put(self.out, "client/release/licenses/libraries/a.json", json.dumps({"uniqueId": "a", "licenses": []}))
        put(self.out, "client/release/licenses/libraries/b.json", json.dumps({"uniqueId": "b", "licenses": ["MIT"], "files": "x"}))
        put(self.out, "client/release/licenses/libraries/c.json", "{")
        self.assertEqual(len(ct.check_licenses(self.out)), 3)

    def test_every_cause_of_every_kind_is_listed(self):
        link(self.repo, "outside", "../elsewhere")
        put(self.repo, "cli/config.go", f'package cli\n\nconst token = "{FAKE_TOKEN}"\n')
        put(self.repo, "client/ui/screens/src/commonMain/composeResources/files/clip.mp4")
        commit(self.repo)
        causes = ct.check_ref("HEAD", repo=self.repo)
        self.assertEqual(sorted({c.split(":")[0] for c in causes}), ["licenses", "paths", "secrets"])


class ArtifactGateTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def record(self, name, **kw):
        data = {"uniqueId": name, "licenses": ["MIT"], **kw}
        put(self.root, f"client/release/licenses/libraries/{name}.json", json.dumps(data))

    def zip(self, name, *entries):
        path = self.root / name
        with zipfile.ZipFile(path, "w") as z:
            for e in entries:
                z.writestr(e, "x")
        return path

    def full_records(self):
        self.record("rust_openmls-0.9.2")
        self.record("uniffi_generated_kotlin", licenses=["MPL-2.0"], scm={"url": "https://static.crates.io/x.crate"})
        self.record("jna")

    def test_artifact_with_all_records_passes(self):
        self.full_records()
        apk = self.zip("a.apk", "lib/arm64-v8a/libfresence_mls.so", "lib/arm64-v8a/libjnidispatch.so")
        self.assertEqual(ct.check_artifacts(self.root, [apk]), [])

    def test_unknown_native_library_is_a_cause(self):
        self.full_records()
        jar = self.zip("a.jar", "linux-x86-64/libfresence_mls.so", "linux-x86-64/libsurprise.so")
        self.assertEqual(ct.check_artifacts(self.root, [jar]), ["artifacts: a.jar:linux-x86-64/libsurprise.so is covered by no licence record"])

    def test_missing_record_and_missing_mpl_source_are_causes(self):
        self.record("jna")
        self.record("uniffi_generated_kotlin", licenses=["MPL-2.0"])
        jar = self.zip("a.jar", "win32-x86-64/fresence_mls.dll")
        causes = ct.check_artifacts(self.root, [jar])
        self.assertIn("artifacts: uniffi_generated_kotlin.json is MPL-2.0 and names no source URL", causes)
        self.assertIn("artifacts: a.jar:win32-x86-64/fresence_mls.dll needs the record rust_openmls-, none in client/release/licenses/libraries", causes)

    def test_artifact_without_native_library_is_a_cause(self):
        self.full_records()
        jar = self.zip("a.jar", "x.class")
        self.assertEqual(len(ct.check_artifacts(self.root, [jar])), 1)


if __name__ == "__main__":
    unittest.main()
