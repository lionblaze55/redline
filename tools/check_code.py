#!/usr/bin/env python3
"""
Check that the app's source stays documented.

Two rules, for every Kotlin file under app/src/main/java:
  1. Every class, object, interface and function that other files can use has a comment above it.
     Private ones are up to you. So are overrides, which are described where they are declared.
  2. Every file with more than one class or function starts by saying what it is for. The comment on
     its first class counts.

Usage: python3 tools/check_code.py
Exits with an error and a list of places if anything is missing. The build runs it on every push.
"""
import re
import sys
from pathlib import Path

SOURCE = Path(__file__).resolve().parent.parent / "app/src/main/java/dev/redline/obd"

# A declaration at the top level or directly inside a class (0 or 4 spaces in).
DECLARATION = re.compile(r"^( {0,4})((?:@\S+ )*)((?:[a-z]+ )*?)(class|object|interface|fun) ")
HIDDEN = {"private", "override", "companion"}


def commented(lines: list[str], i: int) -> bool:
    """True if there is a comment on line [i] or right above it, skipping annotations."""
    if "//" in lines[i]:
        return True
    i -= 1
    while i >= 0 and lines[i].strip().startswith("@"):
        i -= 1
    above = lines[i].strip() if i >= 0 else ""
    return above.endswith("*/") or above.startswith("//")


def problems(path: Path) -> list[str]:
    lines = path.read_text().split("\n")
    name = path.relative_to(SOURCE)
    found = []
    # Skip what's inside a private class or inside a function: nothing else can use it.
    inside = ""
    count = 0
    for i, line in enumerate(lines):
        if re.match(r"^\S", line) and (outer := re.search(r"\b(class|object|interface|fun)\b", line)):
            inside = "hidden" if "private " in line or outer.group(1) == "fun" else ""
        m = DECLARATION.match(line)
        if not m:
            continue
        count += 1
        indent, _, words, _ = m.groups()
        if HIDDEN & set(words.split()) or (indent and inside == "hidden"):
            continue
        if not commented(lines, i):
            found.append(f"{name}:{i + 1}: no comment on: {line.strip()[:80]}")
    if count > 1 and not any(l.startswith("/*") or l.startswith("// ") for l in lines):
        found.append(f"{name}:1: say at the top what this file is for")
    return found


def main() -> int:
    files = sorted(SOURCE.rglob("*.kt"))
    found = [p for f in files for p in problems(f)]
    print("\n".join(found))
    print(f"Checked {len(files)} source files: {len(found)} problem(s).")
    return 1 if found else 0


if __name__ == "__main__":
    sys.exit(main())
