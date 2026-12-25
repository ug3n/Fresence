#!/usr/bin/env python3
"""Compares a dev and a release APK of one commit: variant-parity.py <dev.apk> <release.apk> [--allow <file>] [--dev-mapping <file>] [--release-mapping <file>].

Compared: merged manifest (aapt2 dump xmltree, one entry per element and attribute), permissions, dex packages (apkanalyzer
dex packages, names deobfuscated through each build's R8 mapping because the dev-only classes shift the obfuscated names of
the rest), native libs and assets (name and CRC). A package counts when either APK defines a class in it: the class sets
themselves differ by R8 inlining and constant folding of the build fields, a package present on one side only does not.
The dev package folds into the release package inside manifest values, except the manifest's own package attribute.
Every difference outside dev/tools/variant-parity.allow is printed as "only in dev|release: <kind> <entry>"; exit 1 when any, 2 on usage.
Allow lines: "<kind> | <fnmatch pattern of the entry> | <reason>", kinds manifest, permission, package, lib, asset.
A mapping not given is looked for at ../../mapping/<variant>/mapping.txt of a gradle output APK, else beside the APK as <name>.mapping.txt.
"""

import argparse
import fnmatch
import os
import re
import shutil
import subprocess
import sys
import zipfile
from pathlib import Path

ALLOW_FILE = Path(__file__).resolve().parent / "variant-parity.allow"
KINDS = ("manifest", "permission", "package", "lib", "asset")
ANDROID_NS = re.compile(r"^(?:http://schemas.android.com/apk/res/android|android):")
ELEMENT = re.compile(r"^(\s*)E: (\S+)")
ATTRIBUTE = re.compile(r"^\s*A: ([^\s(=]+)(?:\(0x[0-9a-f]+\))?=(.*)$")
RAW = re.compile(r' \(Raw: "(.*)"\)$')
RESOURCE = re.compile(r"^@0x[0-9a-f]+$")


def attribute_value(text):
    raw = RAW.search(text)
    if raw:
        return raw.group(1)
    text = text.strip()
    if text.startswith('"') and text.endswith('"'):
        return text[1:-1]
    text = re.sub(r"^\(type 0x[0-9a-f]+\)", "", text)
    return "@res" if RESOURCE.match(text) else text


def parse_elements(text, own_package, release_package):
    """Elements of an aapt2 xmltree dump as (path, tag, label, [(attribute, value)]); the dev package folds into the release one."""
    found = []
    stack = []
    for line in text.splitlines():
        element = ELEMENT.match(line)
        if element:
            indent = len(element.group(1))
            while stack and stack[-1]["indent"] >= indent:
                stack.pop()
            current = {"indent": indent, "tag": element.group(2), "label": element.group(2), "attrs": []}
            stack.append(current)
            found.append((stack[:], current))
            continue
        attribute = ATTRIBUTE.match(line)
        if attribute and stack:
            name = ANDROID_NS.sub("", attribute.group(1))
            value = attribute_value(attribute.group(2))
            if name != "package":
                value = value.replace(own_package, release_package)
            if name == "name":
                stack[-1]["label"] = f"{stack[-1]['tag']}:{value}"
            else:
                stack[-1]["attrs"].append((name, value))
    return [("/".join(e["label"] for e in path), current) for path, current in found]


def manifest_entries(text, own_package, release_package):
    entries = {"manifest": set(), "permission": set()}
    for path, element in parse_elements(text, own_package, release_package):
        permission = element["tag"].startswith("uses-permission") or element["tag"] == "permission"
        kind = "permission" if permission else "manifest"
        base = element["label"] if permission else path
        entries[kind].add(base)
        entries[kind].update(f"{base} @{name}={value}" for name, value in element["attrs"])
    return entries


def package_of(text):
    match = re.search(r'^\s*A: package="([^"]*)"', text, re.M)
    if not match:
        raise SystemExit("variant-parity: no package attribute in the manifest dump")
    return match.group(1)


def parse_packages(text):
    packages = set()
    for line in text.splitlines():
        fields = line.split()
        if len(fields) >= 6 and fields[0] == "C":
            packages.add(fields[-1].rpartition(".")[0])
    return packages


def zip_entries(path, prefix):
    with zipfile.ZipFile(path) as archive:
        return {f"{i.filename} crc={i.CRC:08x}" for i in archive.infolist() if i.filename.startswith(prefix) and not i.is_dir()}


def parse_allow(text):
    rules = []
    for number, line in enumerate(text.splitlines(), 1):
        line = line.strip()
        if not line or line.startswith("#"):
            continue
        parts = [p.strip() for p in line.split("|")]
        if len(parts) != 3 or parts[0] not in KINDS or not parts[1] or not parts[2]:
            raise SystemExit(f"variant-parity: allow line {number}: want '<kind> | <pattern> | <reason>' with kind in {', '.join(KINDS)}")
        rules.append((parts[0], parts[1], parts[2]))
    return rules


def compare(dev, release, rules):
    """Returns (differences, unused rules); dev and release map each kind to a set of entries."""
    used = set()
    differences = []
    for kind in KINDS:
        for side, only in (("dev", dev[kind] - release[kind]), ("release", release[kind] - dev[kind])):
            for entry in sorted(only):
                hits = [r for r in rules if r[0] == kind and fnmatch.fnmatchcase(entry, r[1])]
                used.update(hits)
                if not hits:
                    differences.append(f"only in {side}: {kind} {entry}")
    return differences, [r for r in rules if r not in used]


def version_key(path):
    return [int(part) for part in re.findall(r"\d+", str(path))]


def find_tool(name, subdirs):
    found = shutil.which(name)
    if found:
        return found
    home = os.environ.get("ANDROID_HOME") or os.environ.get("ANDROID_SDK_ROOT")
    if home:
        for pattern in subdirs:
            candidates = sorted(Path(home).glob(f"{pattern}/{name}"), key=version_key)
            if candidates:
                return str(candidates[-1])
    raise SystemExit(f"variant-parity: {name} not found, put it on PATH or set ANDROID_HOME")


def mapping_for(apk, given):
    if given:
        return Path(given)
    gradle = apk.parent.parent.parent / "mapping" / apk.parent.name / "mapping.txt"
    beside = apk.with_name(apk.stem + ".mapping.txt")
    for candidate in (gradle, beside):
        if candidate.is_file():
            return candidate
    raise SystemExit(f"variant-parity: no R8 mapping for {apk}, looked at {gradle} and {beside}; pass --dev-mapping or --release-mapping")


def run(command):
    return subprocess.run(command, check=True, capture_output=True, text=True).stdout


def entries_of(apk, mapping, release_package, aapt2, apkanalyzer):
    manifest = run([aapt2, "dump", "xmltree", "--file", "AndroidManifest.xml", str(apk)])
    packages = parse_packages(run([apkanalyzer, "dex", "packages", "--defined-only", "--proguard-mappings", str(mapping), str(apk)]))
    own_package = package_of(manifest)
    return {
        **manifest_entries(manifest, own_package, release_package or own_package),
        "package": packages,
        "lib": zip_entries(apk, "lib/"),
        "asset": zip_entries(apk, "assets/"),
    }, own_package


def main(argv):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("dev")
    parser.add_argument("release")
    parser.add_argument("--allow", default=str(ALLOW_FILE))
    parser.add_argument("--dev-mapping")
    parser.add_argument("--release-mapping")
    args = parser.parse_args(argv)
    dev_apk, release_apk = Path(args.dev), Path(args.release)
    for apk in (dev_apk, release_apk):
        if not apk.is_file():
            raise SystemExit(f"variant-parity: {apk} is not a file")
    rules = parse_allow(Path(args.allow).read_text())
    aapt2 = find_tool("aapt2", ["build-tools/*"])
    apkanalyzer = find_tool("apkanalyzer", ["cmdline-tools/latest/bin"])
    release, release_package = entries_of(release_apk, mapping_for(release_apk, args.release_mapping), None, aapt2, apkanalyzer)
    dev, _ = entries_of(dev_apk, mapping_for(dev_apk, args.dev_mapping), release_package, aapt2, apkanalyzer)
    differences, unused = compare(dev, release, rules)
    for rule in unused:
        print(f"variant-parity: allow rule matches nothing: {rule[0]} | {rule[1]} | {rule[2]}", file=sys.stderr)
    for line in differences:
        print(line)
    print(f"variant-parity: {len(differences)} difference(s) outside the allowlist")
    return 1 if differences else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
