"""The phone bench of the night run: tools/merge/train.py starts it as `night_bench.py <main checkout> <commit> <repo of the issues>`.

It benches the commit against the one of the last bench, in the worktree unsynced/wt/night-bench, on the phone whose serial is in
unsynced/perf/night-phone of the main checkout. No such file, the phone not attached or no change that reaches the app is a skip. A slower
step is measured again, base first, and one slower both times becomes an issue with the verdict of perf-report.py; that commit is then the
base of the next night.
"""
import json
import os
import subprocess
import sys
import time
from pathlib import Path

RUNS = "3"
PHONE = Path("unsynced/perf/night-phone")
TREE = Path("unsynced/wt/night-bench")
TRACES = Path("unsynced/perf")
BASE = TRACES / "night-base.json"
APP_PATHS = ("client", "protocol", "gradle")
WORSE = "perf_verdict worse"
KEEP_SECONDS = 7 * 24 * 3600


def call(command, env=None):
    done = subprocess.run(command, env={**os.environ, **(env or {})}, stdin=subprocess.DEVNULL, capture_output=True, text=True)
    return done.returncode, done.stdout + done.stderr


def attached(run):
    rows = (line.split() for line in run(["adb", "devices"])[1].splitlines()[1:])
    return {row[0] for row in rows if len(row) == 2 and row[1] == "device"}


def verdict_of(output):
    return "\n".join(line for line in output.splitlines() if line.startswith("perf_verdict"))


def issue(verdict, base, new, labels):
    steps = sorted({word.removeprefix("step=") for line in verdict.splitlines() if "metric=" in line for word in line.split() if word.startswith("step=")})
    body = [f"The night bench found {', '.join(steps)} slower at {new['head']} than at {base['head']}, in two rounds of {RUNS} runs each.", "",
            f"Commits: `git log {base['head']}..{new['head']} -- client`", "", "```", verdict, "```", "",
            f"Traces, kept for a week: `{TREE / TRACES}/{labels[0]}-*` and `{labels[1]}-*`.",
            f"Longest frames, from `{TREE}`: `tools/perf/perf-report.py --verdict {labels[1]} {labels[0]}`."]
    return f"Phone bench: {', '.join(steps)} slower at {new['head']}", "\n".join(body)


class NightBench:
    def __init__(self, main, head, repo, run=call, day=None):
        self.main, self.head, self.repo, self.run, self.day = Path(main), head, repo, run, day or time.strftime("%Y-%m-%d")
        self.tree = self.main / TREE

    def android(self, *args):
        return self.run([str(self.tree / "tools/run/android"), "--no-wait", *args], {"ANDROID_SERIAL": self.serial})

    def bench(self, label, apk, against=None):
        """The verdict of a bench whose traces were all written; its exit status alone does not tell a slower step from a phone that went away."""
        status, output = self.android("bench", "-n", RUNS, *(["--against", against] if against else []), label, apk)
        if status and not verdict_of(output):
            raise RuntimeError(f"bench {label} failed: {output.strip().splitlines()[-1:]}")
        return verdict_of(output)

    def night(self):
        phone = self.main / PHONE
        self.serial = phone.read_text().strip() if phone.is_file() else ""
        if self.serial not in attached(self.run):
            return "skipped=no_phone"
        status, output = self.place()
        if status:
            return f"failed=tree output={output.strip()[-300:]!r}"
        saved = self.tree / BASE
        base = json.loads(saved.read_text()) if saved.is_file() else None
        if base and not self.reaches_the_app(base["head"]):
            return f"skipped=no_change base={base['head']}"
        label = f"night-{self.day}"
        status, output = self.android("build", "--head", label)
        apk = output.strip().splitlines()[-1] if output.strip() else ""
        if status or not Path(apk).is_file():
            return f"failed=build output={output.strip()[-300:]!r}"
        new = {"head": self.head[:10], "apk": apk, "label": label}
        if not base or not Path(base["apk"]).is_file():
            self.bench(label, apk)
            return self.keep(new, "result=first_base")
        if WORSE not in self.bench(label, apk, against=base["label"]):
            return self.keep(new, "result=same")
        labels = f"{label}-base", f"{label}-again"
        self.bench(labels[0], base["apk"])
        verdict = self.bench(labels[1], apk, against=labels[0])
        if WORSE not in verdict:
            return self.keep(new, "result=not_confirmed")
        title, body = issue(verdict, base, new, labels)
        status, output = self.run(["gh", "issue", "create", "--repo", self.repo, "--title", title, "--body", body])
        if status:
            return f"failed=issue output={output.strip()[-300:]!r}"
        return self.keep(new, f"result=worse issue={output.strip().splitlines()[-1]}")

    def place(self):
        if (self.tree / ".git").exists():
            return self.run(["git", "-C", str(self.tree), "checkout", "-q", "-f", "--detach", self.head])
        return self.run(["git", "-C", str(self.main), "worktree", "add", "-q", "--detach", str(self.tree), self.head])

    def reaches_the_app(self, since):
        return self.run(["git", "-C", str(self.tree), "diff", "--quiet", since, "HEAD", "--", *APP_PATHS])[0] != 0

    def keep(self, new, result):
        saved = self.tree / BASE
        saved.parent.mkdir(parents=True, exist_ok=True)
        saved.write_text(json.dumps(new))
        self.prune(new)
        return f"{result} head={new['head']}"

    def prune(self, base):
        for directory in {self.tree / TRACES, Path(base["apk"]).parent}:
            for old in directory.glob("night-2*"):
                if old.is_file() and not old.name.startswith(base["label"]) and time.time() - old.stat().st_mtime > KEEP_SECONDS:
                    old.unlink()


def main(argv):
    root, head, repo = argv
    try:
        print(f"night_bench {NightBench(root, head, repo).night()}")
    except RuntimeError as error:
        print(f"night_bench failed=bench {error}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
