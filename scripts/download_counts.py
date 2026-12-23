#!/usr/bin/env python3
"""Adds up how often the APKs of the "gelistirme" pre-release were downloaded (ADR-0009).

GitHub counts the downloads of each release file, but every green push replaces the files and
their counts start again at zero. This keeps the running total: it reads the counts of the files
there now, adds what is new since the last run, and writes the result as a *draft* release, which
GitHub shows only to people who can push to the repository. CI runs it right before the files are
replaced and every few hours in between.

Nothing comes from the app or the phones: these are GitHub's own totals per file, without who or
from where. No figure is ever printed, because the logs of a public repository are public.

    GH_TOKEN=… GH_REPO=owner/repo download_counts.py    (the token needs contents: write)
"""

import datetime
import json
import os
import re
import sys
import urllib.error
import urllib.request

RELEASE_TAG = "gelistirme"
COUNTER_TAG = "indirme-sayaci"
COUNTER_TITLE = "İndirme sayacı (yalnızca siz görürsünüz)"
STATE = re.compile(r"<!-- sayac-veri (\{.*\}) -->", re.DOTALL)
KEEP_DAYS = 400
SHOWN_DAYS = 14
# People download the first kind from the release page; the app itself downloads the other two.
KINDS = ("indirme", "guncelleme", "denetim")


def kind_of(name):
    """What a download of the release file [name] means, or None for files that are not counted."""
    if name == "version.json":
        return "denetim"
    if name.startswith("guncelleme-") and name.endswith(".apk"):
        return "guncelleme"
    if name.endswith(".apk"):
        return "indirme"
    return None


def new_state(today):
    return {"since": today, "total": dict.fromkeys(KINDS, 0), "days": {}, "files": {}, "seen": {}}


def read_state(body):
    """The state kept in the draft's text, or None when it is not there or damaged."""
    match = STATE.search(body or "")
    if not match:
        return None
    try:
        state = json.loads(match.group(1))
        if not all(isinstance(state[k], dict) for k in ("total", "days", "files", "seen")) or not isinstance(state["since"], str):
            return None
        return state
    except (ValueError, KeyError, TypeError):
        return None


def add_counts(state, assets, today):
    """Adds what [assets] (GitHub's list of the release's files) counted since the last run. A
    replaced file has a new id, so it starts from zero and the old one's downloads stay counted."""
    seen = {}
    for asset in assets:
        kind = kind_of(asset["name"])
        if kind is None:
            continue
        key, count = str(asset["id"]), int(asset["download_count"])
        before = int(state["seen"].get(key, 0))
        seen[key] = max(before, count)
        more = count - before
        if more <= 0:
            continue
        state["total"][kind] = state["total"].get(kind, 0) + more
        state["files"][asset["name"]] = state["files"].get(asset["name"], 0) + more
        day = state["days"].setdefault(today, {})
        day[kind] = day.get(kind, 0) + more
    state["seen"] = seen
    for old in sorted(state["days"])[:-KEEP_DAYS]:
        del state["days"][old]
    return state


def render(state, now):
    """The draft's text: the totals and the last days in Turkish, and the state for the next run."""
    total = {k: state["total"].get(k, 0) for k in KINDS}
    lines = [
        f"# {total['indirme']} indirme",
        "",
        "Bu sayfa bir **taslaktır**: yalnızca depoya yazma yetkisi olanlar görebilir. Lütfen yayımlamayın ve silmeyin.",
        "",
        "| | Toplam |",
        "|---|---:|",
        f"| **APK indirme** (sürüm bağlantısından) | **{total['indirme']}** |",
        f"| Uygulama içi güncelleme indirme | {total['guncelleme']} |",
        f"| Güncelleme denetimi | {total['denetim']} |",
        "",
        f"Sayım başlangıcı: {state['since']} · Son güncelleme: {now} (UTC)",
        "",
        "Sayılar indirme sayısıdır, kişi sayısı değildir: aynı kişi iki kez indirirse iki sayılır.",
        "",
        f"## Son {SHOWN_DAYS} gün",
        "",
        "| Gün | İndirme | Güncelleme | Denetim |",
        "|---|---:|---:|---:|",
    ]
    for day in sorted(state["days"], reverse=True)[:SHOWN_DAYS]:
        d = state["days"][day]
        lines.append(f"| {day} | " + " | ".join(str(d.get(k, 0)) for k in KINDS) + " |")
    lines += ["", "## Dosyalara göre", "", "| Dosya | Toplam |", "|---|---:|"]
    for name, count in sorted(state["files"].items(), key=lambda f: (-f[1], f[0])):
        lines.append(f"| {name} | {count} |")
    data = json.dumps(state, ensure_ascii=False, separators=(",", ":"), sort_keys=True)
    lines += ["", f"<!-- sayac-veri {data} -->", ""]
    return "\n".join(lines)


def call(method, path, body=None):
    request = urllib.request.Request(
        f"{os.environ.get('GITHUB_API_URL', 'https://api.github.com')}/repos/{os.environ['GH_REPO']}/{path}",
        method=method,
        data=None if body is None else json.dumps(body).encode("utf-8"),
        headers={
            "Authorization": f"Bearer {os.environ['GH_TOKEN']}",
            "Accept": "application/vnd.github+json",
            "Content-Type": "application/json",
        },
    )
    with urllib.request.urlopen(request, timeout=60) as response:
        return json.load(response)


def pages(path):
    found = []
    for page in range(1, 100):
        part = call("GET", f"{path}?per_page=100&page={page}")
        found += part
        if len(part) < 100:
            break
    return found


def run():
    # The files first, the state after: if another run writes in between, its additions are seen.
    release = call("GET", f"releases/tags/{RELEASE_TAG}")
    assets = pages(f"releases/{release['id']}/assets")
    drafts = [r for r in pages("releases") if r["tag_name"] == COUNTER_TAG]
    if any(not r["draft"] for r in drafts):
        raise SystemExit("error: the counter was published; make it a draft again, nothing was written")
    now = datetime.datetime.now(datetime.timezone.utc)
    today = now.strftime("%Y-%m-%d")
    if drafts:
        state = read_state(drafts[0]["body"])
        if state is None:
            # Never start again over figures that cannot be read: the owner can repair the text.
            raise SystemExit("error: the counter's data cannot be read; nothing was written")
    else:
        state = new_state(today)
    body = render(add_counts(state, assets, today), now.strftime("%Y-%m-%d %H:%M"))
    fields = {"tag_name": COUNTER_TAG, "name": COUNTER_TITLE, "body": body, "draft": True, "prerelease": True}
    written = call("PATCH", f"releases/{drafts[0]['id']}", fields) if drafts else call("POST", "releases", fields)
    if not written["draft"]:
        raise SystemExit("error: GitHub did not keep the counter a draft")
    print("counter updated (a draft release, shown only to people who can push)")


if __name__ == "__main__":
    try:
        run()
    except urllib.error.HTTPError as e:
        sys.exit(f"error: GitHub answered {e.code}")
    except urllib.error.URLError as e:
        sys.exit(f"error: could not reach GitHub ({e.reason})")
