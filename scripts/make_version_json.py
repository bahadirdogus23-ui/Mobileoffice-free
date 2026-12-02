#!/usr/bin/env python3
"""Writes version.json for the "gelistirme" pre-release (ADR-0007).

The app's update check reads this file, picks the APK of its own build type and ABI, and
installs a download only when its size and SHA-256 match what is written here.

    make_version_json.py --version-code 245 --version-name 0.1.0-dev.245 --commit abc1234 \
        --notes tr=fastlane/metadata/android/tr/changelogs/default.txt \
        --notes en=fastlane/metadata/android/en-US/changelogs/default.txt \
        --out version.json \
        MobileOffice-Free.apk:debug:arm64-v8a MobileOffice-Free-yayin-denemesi.apk:release:arm64-v8a ...

An APK named on the command line but missing is left out with a warning: the release goes on
with the files there are.
"""

import argparse
import datetime
import hashlib
import json
import pathlib
import re
import sys

BUILD_TYPES = {"debug", "release"}
FILE_NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9._-]{0,120}\.apk")
MAX_NOTES = 4000


def sha256(path):
    digest = hashlib.sha256()
    with open(path, "rb") as f:
        for block in iter(lambda: f.read(1 << 20), b""):
            digest.update(block)
    return digest.hexdigest()


def apk_entry(spec, root):
    """FILE:BUILDTYPE:ABI -> the entry, or None (with a warning) when the file is not there."""
    parts = spec.split(":")
    if len(parts) != 3:
        raise ValueError(f"expected FILE:BUILDTYPE:ABI, got {spec!r}")
    name, build_type, abi = parts
    if not FILE_NAME.fullmatch(name):
        raise ValueError(f"not a plain APK file name: {name!r}")
    if build_type not in BUILD_TYPES:
        raise ValueError(f"unknown build type {build_type!r}")
    path = root / name
    if not path.is_file() or path.stat().st_size == 0:
        print(f"warning: {name} not found, left out of version.json", file=sys.stderr)
        return None
    return {
        "file": name,
        "buildType": build_type,
        "abi": abi,
        "size": path.stat().st_size,
        "sha256": sha256(path),
    }


def read_notes(specs):
    notes = {}
    for spec in specs:
        lang, _, file = spec.partition("=")
        path = pathlib.Path(file)
        if not lang or not path.is_file():
            print(f"warning: no change notes from {spec!r}", file=sys.stderr)
            continue
        text = path.read_text(encoding="utf-8").strip()
        if text:
            notes[lang] = text[:MAX_NOTES]
    return notes


def build(version_code, version_name, commit, notes, apks, built_at=None):
    if version_code < 1:
        raise ValueError("versionCode must be positive")
    return {
        "schema": 1,
        "versionCode": version_code,
        "versionName": version_name,
        "builtAt": built_at or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "commit": commit,
        "notes": notes,
        "apks": apks,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--commit", default="")
    parser.add_argument("--notes", action="append", default=[], metavar="LANG=FILE")
    parser.add_argument("--dir", default=".", help="where the APKs are")
    parser.add_argument("--out", required=True)
    parser.add_argument("apks", nargs="+", metavar="FILE:BUILDTYPE:ABI")
    args = parser.parse_args(argv)
    root = pathlib.Path(args.dir)
    entries = [e for e in (apk_entry(spec, root) for spec in args.apks) if e is not None]
    if not entries:
        print("error: none of the APKs exist", file=sys.stderr)
        return 1
    data = build(args.version_code, args.version_name, args.commit, read_notes(args.notes), entries)
    pathlib.Path(args.out).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    for e in entries:
        print(f"{e['file']}: {e['buildType']} {e['abi']} {e['size']} bytes sha256 {e['sha256']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
