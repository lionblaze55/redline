#!/usr/bin/env python3
"""Assemble the website into _site/ for GitHub Pages (or a local preview).

- copies site/ (the page, favicon, .nojekyll),
- copies the screenshots from docs/screenshots/ into _site/img/, so they live in one place,
- fills in __VERSION__ from versionName in app/build.gradle.kts,
- fills in __APK_SIZE__ from the size of redline.apk in the latest GitHub release
  (left out if the release can't be reached, e.g. offline).

    python3 tools/build_site.py           # then open _site/index.html
"""
import json
import os
import re
import shutil
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
OUT = ROOT / "_site"
REPO = os.environ.get("GITHUB_REPOSITORY", "lionblaze55/redline")


def version() -> str:
    m = re.search(r'versionName\s*=\s*"([^"]+)"', (ROOT / "app/build.gradle.kts").read_text())
    if not m:
        raise SystemExit("versionName not found in app/build.gradle.kts")
    return m.group(1)


def apk_size() -> str | None:
    req = urllib.request.Request(f"https://api.github.com/repos/{REPO}/releases/latest",
                                 headers={"Accept": "application/vnd.github+json"})
    token = os.environ.get("GITHUB_TOKEN")
    if token:
        req.add_header("Authorization", f"Bearer {token}")
    try:
        with urllib.request.urlopen(req, timeout=10) as r:
            assets = json.load(r).get("assets", [])
    except Exception as e:  # offline, rate-limited, no release yet
        print(f"APK size unavailable ({e}); leaving it out")
        return None
    for a in assets:
        if a.get("name") == "redline.apk":
            return f"about {a['size'] / 1_000_000:.1f} MB"
    return None


def main():
    if OUT.exists():
        shutil.rmtree(OUT)
    shutil.copytree(ROOT / "site", OUT)
    (OUT / "img").mkdir(exist_ok=True)
    for f in sorted((ROOT / "docs/screenshots").glob("*.webp")):
        shutil.copy2(f, OUT / "img" / f.name)
    (OUT / ".nojekyll").touch()

    page = OUT / "index.html"
    html = page.read_text()
    v, size = version(), apk_size()
    html = html.replace("__VERSION__", v)
    html = html.replace("__APK_SIZE__", size) if size else html.replace(" · __APK_SIZE__", "")
    page.write_text(html)

    missing = [src for src in re.findall(r'src="(img/[^"]+)"', html) if not (OUT / src).exists()]
    if missing:
        raise SystemExit(f"Images referenced but not in docs/screenshots: {missing}")
    print(f"Built {OUT.relative_to(ROOT)}: version {v}, APK size {size or 'unknown'}")


if __name__ == "__main__":
    main()
