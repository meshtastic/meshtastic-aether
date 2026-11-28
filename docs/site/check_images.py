"""Checks the images the Markdown pages draw. Every tracked page's local `<img src>` and `![](path)` must name a file
Git tracks under docs/, the only images stage.py carries; MkDocs checks only links, so a missing image otherwise ships as
a broken picture. Run it from anywhere; it exits 1 on a missing file."""

import pathlib
import posixpath
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parents[2]
IMG_SRC = re.compile(r"""<img\b[^>]*?\bsrc\s*=\s*["']([^"']+)["']""", re.IGNORECASE | re.DOTALL)
MARKDOWN_IMAGE = re.compile(r"!\[[^\]]*\]\(\s*<?([^)\s>]+)")
CODE = re.compile(r"^```.*?^```|`[^`\n]*`", re.DOTALL | re.MULTILINE)
REMOTE = ("http://", "https://", "data:", "mailto:", "//", "#")


def tracked() -> list[str]:
    out = subprocess.run(["git", "ls-files"], cwd=ROOT, check=True, capture_output=True, text=True).stdout
    return out.splitlines()


def references(page: str) -> list[str]:
    """The repository paths of the local images [page] draws."""
    text = CODE.sub("", (ROOT / page).read_text(encoding="utf-8"))
    found = []
    for src in IMG_SRC.findall(text) + MARKDOWN_IMAGE.findall(text):
        if src.startswith(REMOTE):
            continue
        src = re.split(r"[?#]", src)[0]
        found.append(posixpath.normpath(src.lstrip("/") if src.startswith("/") else posixpath.join(posixpath.dirname(page), src)))
    return found


def main() -> int:
    present = set(tracked())
    drawn = 0
    missing = []
    for page in sorted(f for f in present if f.endswith(".md")):
        for path in references(page):
            drawn += 1
            if path not in present or not path.startswith("docs/"):
                missing.append((page, path))
    for page, path in missing:
        print(f"::error file={page}::{path} is not a tracked file under docs/")
    print(f"{drawn} images drawn, {len(missing)} missing")
    return 1 if missing else 0


if __name__ == "__main__":
    sys.exit(main())
