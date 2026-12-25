"""cargo-deny advisories of client/engine/core/native, run by tools/test/verify for the task :core:cargoDeny (gradle has no such task).

python3 -I cargo_deny.py [--root DIR]

Prints the cargo-deny report and "> Task :core:cargoDeny" (with " FAILED" on a finding or when the tool or the advisory database cannot be had)
in the form of a gradle log, so tools/test/verify stamps and digests read the result as if gradle ran it.

The release binary is fetched by SHA-256 into unsynced/tools of the main checkout. The version is the one the cargo-deny-action of
.github/workflows/public-ci.yml carries: change both together.
"""
import hashlib
import io
import os
import subprocess
import sys
import tarfile
import tempfile
import urllib.request
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))
import ktlint_check  # noqa: E402

VERSION = "0.22.2"
NAME = f"cargo-deny-{VERSION}-x86_64-unknown-linux-musl"
URL = f"https://github.com/EmbarkStudios/cargo-deny/releases/download/{VERSION}/{NAME}.tar.gz"
SHA256 = "9f831cfb5d03a5093c0810091a7bd3b5e4724a1288cbe5718d8ce8cef2590adf"
TASK = ":core:cargoDeny"
CRATE = "client/engine/core/native"


def ensure():
    target = ktlint_check.main_checkout() / "unsynced" / "tools" / f"cargo-deny-{VERSION}" / "cargo-deny"
    if target.exists():
        return target
    with urllib.request.urlopen(URL, timeout=120) as response:
        archive = response.read()
    if hashlib.sha256(archive).hexdigest() != SHA256:
        raise ValueError(f"{URL} does not match its pinned SHA-256")
    target.parent.mkdir(parents=True, exist_ok=True)
    with tarfile.open(fileobj=io.BytesIO(archive)) as tar:
        binary = tar.extractfile(f"{NAME}/cargo-deny").read()
    fd, tmp = tempfile.mkstemp(dir=target.parent)
    with os.fdopen(fd, "wb") as out:
        out.write(binary)
    os.chmod(tmp, 0o755)
    os.replace(tmp, target)
    return target


def main(argv):
    root = Path(argv[1] if argv[:1] == ["--root"] else os.getcwd())
    try:
        # cwd is the crate so that rustup picks the toolchain of its rust-toolchain.toml for `cargo metadata`.
        status = subprocess.run([str(ensure()), "check", "advisories"], cwd=root / CRATE).returncode
    except (OSError, ValueError, tarfile.TarError) as error:
        print(f"cargo_deny: {error}", file=sys.stderr)
        status = 1
    print(f"> Task {TASK}" + (" FAILED" if status else ""))
    return 1 if status else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
