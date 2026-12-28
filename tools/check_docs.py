#!/usr/bin/env python3
"""Check the wiki pages in docs/wiki: every link to another page points at a page that exists,
and every #anchor points at a heading on that page; every source file and function a page names
exists; Architecture describes every source file; and the generated sensor reference is up to date. Run from anywhere; CI runs it on every push.

    python3 tools/check_docs.py
"""
import re
import subprocess
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WIKI = ROOT / "docs" / "wiki"
SRC = ROOT / "app" / "src" / "main" / "java" / "dev" / "redline" / "obd"
KOTLIN = re.compile(r"`([A-Za-z0-9/]*[A-Za-z0-9]+\.kt)`")
FUNCTION = re.compile(r"`(?:[A-Za-z]+\.)*([a-z][A-Za-z0-9]*|[A-Z][A-Za-z]+)\(\)`")
LINK = re.compile(r"\]\(([^)#\s]+\.md)?(#[^)\s]+)?\)")


def slug(heading: str) -> str:
    """GitHub's heading anchor: lower case, punctuation dropped, spaces to hyphens."""
    h = heading.strip().lower()
    h = re.sub(r"[^\w\- ]", "", h)
    return h.replace(" ", "-")


def anchors(page: Path) -> set:
    found, in_code = set(), False
    for line in page.read_text().splitlines():
        if line.startswith("```"):
            in_code = not in_code
        elif not in_code and line.startswith("#"):
            found.add(slug(line.lstrip("#")))
    return found


def main() -> int:
    pages = {p.name: p for p in WIKI.glob("*.md")}
    problems = []
    for name, page in sorted(pages.items()):
        for m in LINK.finditer(page.read_text()):
            target, anchor = m.group(1), m.group(2)
            if target is None and anchor is None:
                continue
            if target and "/" in target:
                continue  # absolute or repo links are not checked here
            target_page = pages.get(target) if target else page
            if target_page is None:
                problems.append(f"{name}: link to missing page {target}")
            elif anchor and anchor[1:] not in anchors(target_page):
                problems.append(f"{name}: link to missing heading {target or name}{anchor}")
    gen = subprocess.run([sys.executable, str(ROOT / "tools/gen_sensor_reference.py"), "--check"],
                         capture_output=True, text=True)
    if gen.returncode != 0:
        problems.append(gen.stderr.strip() or gen.stdout.strip())
    # A wiki page or the contributing guide that names a source file must name one that exists.
    names = {f.name for f in (ROOT / "app" / "src").rglob("*.kt")}
    rel = {str(f.relative_to(SRC)) for f in SRC.rglob("*.kt")}
    for page in list(pages.values()) + [ROOT / "CONTRIBUTING.md"]:
        for ref in sorted(set(KOTLIN.findall(page.read_text()))):
            if (ref not in rel) if "/" in ref else (ref not in names):
                problems.append(f"{page.name}: mentions {ref}, which doesn't exist")
    # The same for functions, written as `name()` or `Class.name()`.
    code = "\n".join(f.read_text() for f in (ROOT / "app" / "src").rglob("*.kt"))
    functions = set(re.findall(r"\bfun (?:<[^>]*> )?(?:[A-Za-z<>]+\.)?(\w+)\(", code))
    for page in list(pages.values()) + [ROOT / "CONTRIBUTING.md"]:
        for name in sorted(set(FUNCTION.findall(page.read_text())) - functions):
            problems.append(f"{page.name}: mentions {name}(), which doesn't exist")
    # Every source file has a line in Architecture.
    described = {ref.split("/")[-1] for ref in KOTLIN.findall(pages["Architecture.md"].read_text())}
    for missing in sorted(f.name for f in SRC.rglob("*.kt") if f.name not in described):
        problems.append(f"Architecture.md: doesn't say what {missing} is for")
    for p in problems:
        print(p)
    print(f"Checked {len(pages)} wiki pages: {len(problems)} problem(s).")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
