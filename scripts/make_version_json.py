#!/usr/bin/env python3
"""Writes version.json for the "gelistirme" pre-release (ADR-0007).

The app's update check reads this file, picks the APK of its own build type and ABI, and
installs a download only when its size and SHA-256 match what is written here.

    make_version_json.py --version-code 245 --version-name 0.1.0-dev.245 --commit abc1234 \
        --changes docs/degisiklikler.json --release-notes release-notes.txt \
        --notes tr=fastlane/metadata/android/tr/changelogs/default.txt \
        --notes en=fastlane/metadata/android/en-US/changelogs/default.txt \
        --out version.json \
        MobileOffice-Free.apk:debug:arm64-v8a MobileOffice-Free-yayin-denemesi.apk:release:arm64-v8a ...

An APK named on the command line but missing is left out with a warning: the release goes on
with the files there are.

The change log (docs/degisiklikler.json, newest first, one entry per user-visible change) goes
into version.json as "changes", so the app can show what changed since the build it runs. The
"notes" older app versions show are made from its newest entries; the fastlane files given with
--notes are used only when there is no change log. --release-notes writes the newest Turkish
entries as text for the GitHub release page.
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
# The change log in version.json: at most this many entries and this many bytes of JSON, so the
# file stays well under the 64 KiB the app reads (UpdateCore.MAX_MANIFEST_BYTES).
MAX_CHANGES = 80
MAX_CHANGES_BYTES = 32 * 1024
MAX_CHANGE_TEXT = 300
NOTES_FROM_CHANGES = 10
RELEASE_NOTES_CHANGES = 10
KINDS = {"yeni", "düzeltme", "iyileştirme"}
LANGS = ("tr", "en")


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


def parse_at(value):
    """An entry's time: an ISO date (taken as the end of that day, UTC) or an ISO date and time
    with a zone. Returns (aware datetime, normalized "YYYY-MM-DDTHH:MM:SSZ"), or None."""
    if not isinstance(value, str):
        return None
    text = value.strip()
    try:
        if re.fullmatch(r"\d{4}-\d\d-\d\d", text):
            day = datetime.date.fromisoformat(text)
            at = datetime.datetime(day.year, day.month, day.day, 23, 59, 59, tzinfo=datetime.timezone.utc)
        else:
            at = datetime.datetime.fromisoformat(text.replace("Z", "+00:00").replace("z", "+00:00"))
            if at.tzinfo is None:
                return None
            at = at.astimezone(datetime.timezone.utc)
    except ValueError:
        return None
    return at, at.strftime("%Y-%m-%dT%H:%M:%SZ")


def clean_text(value):
    """One line of text: control characters and whitespace runs become one space, capped at
    MAX_CHANGE_TEXT."""
    if not isinstance(value, str):
        return ""
    text = re.sub(r"[\x00-\x1f\x7f\s]+", " ", value).strip()
    if len(text) > MAX_CHANGE_TEXT:
        text = text[: MAX_CHANGE_TEXT - 1].rstrip() + "…"
    return text


def read_changes(file):
    """The change log, newest first (entries of the same time keep the file's order). Entries
    without a valid time or without any text are left out with a warning. None when the file is
    missing or not a JSON list."""
    if not file:
        return None
    path = pathlib.Path(file)
    if not path.is_file():
        print(f"warning: no change log at {file!r}", file=sys.stderr)
        return None
    try:
        data = json.loads(path.read_text(encoding="utf-8"))
    except ValueError as e:
        print(f"warning: change log {file!r} is not JSON: {e}", file=sys.stderr)
        return None
    if not isinstance(data, list):
        print(f"warning: change log {file!r} is not a list", file=sys.stderr)
        return None
    entries = []
    for i, raw in enumerate(data):
        if not isinstance(raw, dict):
            print(f"warning: change log entry {i} is not an object", file=sys.stderr)
            continue
        parsed = parse_at(raw.get("at"))
        if parsed is None:
            print(f"warning: change log entry {i} has no valid \"at\": {raw.get('at')!r}", file=sys.stderr)
            continue
        entry = {"at": parsed[1]}
        for lang in LANGS:
            text = clean_text(raw.get(lang))
            if text:
                entry[lang] = text
        if not any(lang in entry for lang in LANGS):
            print(f"warning: change log entry {i} has no text", file=sys.stderr)
            continue
        kind = raw.get("kind")
        if isinstance(kind, str) and kind.strip() in KINDS:
            entry["kind"] = kind.strip()
        elif kind is not None:
            print(f"warning: change log entry {i} has an unknown kind {kind!r}", file=sys.stderr)
        entries.append((parsed[0], entry))
    entries.sort(key=lambda pair: pair[0], reverse=True)
    return [entry for _, entry in entries]


def cap_changes(changes):
    """The newest entries that fit MAX_CHANGES and MAX_CHANGES_BYTES."""
    out = []
    size = 2
    for entry in changes[:MAX_CHANGES]:
        size += len(json.dumps(entry, ensure_ascii=False).encode("utf-8")) + 2
        if size > MAX_CHANGES_BYTES:
            break
        out.append(entry)
    return out


def notes_from_changes(changes, count=NOTES_FROM_CHANGES):
    """The "notes" of older app versions: the newest entries as "• " lines, per language."""
    notes = {}
    for lang in LANGS:
        lines = [f"• {e[lang]}" for e in changes if lang in e][:count]
        if lines:
            notes[lang] = "\n".join(lines)[:MAX_NOTES]
    return notes


def release_notes(changes, count=RELEASE_NOTES_CHANGES):
    """The newest Turkish entries (English where there is no Turkish) for the release page."""
    lines = []
    for e in changes[:count]:
        text = e.get("tr") or e.get("en")
        lines.append(f"- {e['at'][:10]}: {text}")
    return "\n".join(lines)


def build(version_code, version_name, commit, notes, apks, built_at=None, changes=None):
    if version_code < 1:
        raise ValueError("versionCode must be positive")
    return {
        "schema": 1,
        "versionCode": version_code,
        "versionName": version_name,
        "builtAt": built_at or datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "commit": commit,
        "notes": notes,
        "changes": changes or [],
        "apks": apks,
    }


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--version-code", type=int, required=True)
    parser.add_argument("--version-name", required=True)
    parser.add_argument("--commit", default="")
    parser.add_argument("--notes", action="append", default=[], metavar="LANG=FILE",
                        help="fallback notes, used only when there is no change log")
    parser.add_argument("--changes", metavar="FILE", help="the change log (docs/degisiklikler.json)")
    parser.add_argument("--release-notes", metavar="FILE", help="write the newest Turkish entries here")
    parser.add_argument("--dir", default=".", help="where the APKs are")
    parser.add_argument("--out", required=True)
    parser.add_argument("apks", nargs="+", metavar="FILE:BUILDTYPE:ABI")
    args = parser.parse_args(argv)
    root = pathlib.Path(args.dir)
    entries = [e for e in (apk_entry(spec, root) for spec in args.apks) if e is not None]
    if not entries:
        print("error: none of the APKs exist", file=sys.stderr)
        return 1
    changes = cap_changes(read_changes(args.changes) or [])
    notes = notes_from_changes(changes) if changes else read_notes(args.notes)
    data = build(args.version_code, args.version_name, args.commit, notes, entries, changes=changes)
    if args.release_notes:
        pathlib.Path(args.release_notes).write_text(release_notes(changes) + "\n" if changes else "", encoding="utf-8")
    pathlib.Path(args.out).write_text(json.dumps(data, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")
    print(f"changes: {len(changes)} entries")
    for e in entries:
        print(f"{e['file']}: {e['buildType']} {e['abi']} {e['size']} bytes sha256 {e['sha256']}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
