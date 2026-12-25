#!/usr/bin/env python3
"""Licence records of the Rust crates the native library links (locked-graph.txt).

  licenses.py write            write client/release/licenses/libraries/rust_*.json
  licenses.py check [--online] records equal the lock; --online resolves every MPL-2.0 source URL
  licenses.py archive DIR      download the .crate source archive of every MPL-2.0 component into DIR
"""
import json
import re
import subprocess
import sys
import urllib.request
from pathlib import Path

NATIVE = Path(__file__).resolve().parent
RECORDS = NATIVE.parents[2] / "release" / "licenses" / "libraries"
PREFIX = "rust_"
PREFERENCE = ("MIT", "Apache-2.0")
COPYLEFT = "MPL-2.0"
JNA = {
    "uniqueId": "net.java.dev.jna:jna",
    "name": "JNA",
    "description": "Java Native Access, loads the Rust library of the Kotlin core. Dual-licensed LGPL-2.1-or-later OR Apache-2.0; Apache-2.0 is chosen.",
    "website": "https://github.com/java-native-access/jna",
    "developers": [{"name": "Timothy Wall and the JNA contributors"}],
    "scm": {"url": "https://github.com/java-native-access/jna"},
    "licenses": ["Apache-2.0"],
}
GENERATOR = "uniffi_bindgen"


def locked_graph():
    rows = []
    for line in (NATIVE / "locked-graph.txt").read_text().splitlines():
        name, version = line.split(" | ")[0].split(" ")
        if name != "fresence-mls":
            rows.append((name, version))
    return rows


def metadata():
    out = subprocess.run(
        ["cargo", "metadata", "--locked", "--format-version", "1"],
        cwd=NATIVE, check=True, capture_output=True, text=True,
    ).stdout
    return {(p["name"], p["version"]): p for p in json.loads(out)["packages"]}


def chosen(expression):
    licenses = []
    for part in re.split(r"\s+AND\s+", expression.replace("/", " OR ").replace("(", "").replace(")", "")):
        options = [o.strip() for o in re.split(r"\s+OR\s+", part)]
        pick = next((p for p in PREFERENCE if p in options), options[0])
        licenses.append(pick)
    return licenses


def source_url(name, version):
    return f"https://static.crates.io/crates/{name}/{name}-{version}.crate"


def record(package):
    name, version = package["name"], package["version"]
    expression = package["license"]
    licenses = chosen(expression)
    description = (package.get("description") or name).strip().replace("\n", " ").rstrip(".") + "."
    if expression != " AND ".join(licenses):
        description += f" Licence expression: {expression}; chosen: {' AND '.join(licenses)}."
    data = {
        "uniqueId": f"crates.io:{name}",
        "artifactVersion": version,
        "name": name,
        "description": description,
        "website": package.get("homepage") or package.get("repository") or f"https://crates.io/crates/{name}",
        "developers": [{"name": re.sub(r"\s*<[^>]*>", "", a)} for a in package.get("authors", [])] or [{"name": f"{name} authors"}],
        "licenses": licenses,
    }
    if COPYLEFT in licenses:
        data["scm"] = {"url": source_url(name, version)}
        data["description"] += f" Source at this version: {source_url(name, version)}"
    elif package.get("repository"):
        data["scm"] = {"url": package["repository"]}
    return data


def generated_kotlin(packages):
    version = next(v for (n, v) in packages if n == GENERATOR)
    url = source_url(GENERATOR, version)
    return {
        "uniqueId": "crates.io:uniffi-generated-kotlin",
        "artifactVersion": version,
        "name": "uniffi generated Kotlin",
        "description": f"Kotlin bindings of the Rust library, generated at build time by {GENERATOR} {version}, whose templates the generated code carries. Source at this version: {url}",
        "website": "https://github.com/mozilla/uniffi-rs",
        "developers": [{"name": "Mozilla"}],
        "scm": {"url": url},
        "licenses": [COPYLEFT],
    }


def expected():
    packages = metadata()
    files = {}
    for name, version in locked_graph():
        files[f"{PREFIX}{name}-{version}.json"] = record(packages[(name, version)])
    files["jna.json"] = JNA
    files["uniffi_generated_kotlin.json"] = generated_kotlin(packages)
    return files


def render(data):
    return json.dumps(data, indent=2, ensure_ascii=False) + "\n"


def write():
    for stale in RECORDS.glob(f"{PREFIX}*.json"):
        stale.unlink()
    for name, data in expected().items():
        (RECORDS / name).write_text(render(data))


def mpl_components():
    found = {}
    for f in expected().values():
        if COPYLEFT in f["licenses"] and "artifactVersion" in f:
            name = GENERATOR if f["uniqueId"] == "crates.io:uniffi-generated-kotlin" else f["name"]
            found[name] = f["artifactVersion"]
    return sorted(found.items())


def check(online):
    problems = []
    want = expected()
    for name, data in want.items():
        path = RECORDS / name
        if not path.exists() or path.read_text() != render(data):
            problems.append(f"{name} is missing or differs from the lock")
    have = {p.name for p in RECORDS.glob(f"{PREFIX}*.json")}
    problems += [f"{n} is a record of no crate in locked-graph.txt" for n in sorted(have - set(want))]
    if online:
        for name, version in mpl_components():
            url = source_url(name, version)
            try:
                with urllib.request.urlopen(urllib.request.Request(url, method="HEAD"), timeout=30) as response:
                    if response.status != 200:
                        problems.append(f"{url} answers {response.status}")
            except OSError as error:
                problems.append(f"{url} does not resolve: {error}")
    return problems


def archive(target):
    target.mkdir(parents=True, exist_ok=True)
    for name, version in mpl_components():
        with urllib.request.urlopen(source_url(name, version), timeout=60) as response:
            (target / f"{name}-{version}.crate").write_bytes(response.read())


def main(argv):
    command = argv[1] if len(argv) > 1 else ""
    if command == "write":
        write()
    elif command == "check":
        problems = check("--online" in argv)
        print("\n".join(problems))
        return 1 if problems else 0
    elif command == "archive" and len(argv) == 3:
        archive(Path(argv[2]))
    else:
        print(__doc__)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv))
