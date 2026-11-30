"""Stages the documentation for the site into build/docs-src, where mkdocs.yml reads it: every Markdown page Git tracks
and every image, sample and clip under docs/ at its repository path, so a page's relative links and images resolve on the site as they
do on GitHub. It adds the brand stylesheet, the glyph and the bundled fonts. Agent instruction files, changelog
fragments, .github and .claude stay out. Run it from anywhere before `mkdocs build`."""

import pathlib
import shutil
import subprocess

ROOT = pathlib.Path(__file__).resolve().parents[2]
OUT = ROOT / "build" / "docs-src"
SKIP_NAMES = {"AGENTS.md", "CLAUDE.md"}
SKIP_DIRS = (".github/", ".claude/", "changelog.d/")
IMAGES = (".png", ".jpg", ".jpeg", ".svg", ".gif", ".webp")
# The genre samples and visual clips the gallery pages play.
MEDIA = (".mp3", ".mp4")
FONTS = ROOT / "shared" / "composeResources" / "font"
# Published path: repository path.
EXTRAS = {
    "stylesheets/brand.css": "docs/site/brand.css",
    "assets/glyph.svg": "branding/icon-small.svg",
}


def tracked() -> list[str]:
    out = subprocess.run(["git", "ls-files"], cwd=ROOT, check=True, capture_output=True, text=True).stdout
    return out.splitlines()


def wanted(path: str) -> bool:
    if path.startswith(SKIP_DIRS) or pathlib.PurePosixPath(path).name in SKIP_NAMES:
        return False
    return path.endswith(".md") or (path.startswith("docs/") and path.lower().endswith(IMAGES + MEDIA))


def copy(source: pathlib.Path, published: str) -> None:
    target = OUT / published
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(source, target)


def main() -> None:
    shutil.rmtree(OUT, ignore_errors=True)
    for path in filter(wanted, tracked()):
        copy(ROOT / path, path)
    for published, source in EXTRAS.items():
        copy(ROOT / source, published)
    for font in sorted(FONTS.glob("instrument_*.ttf")):
        copy(font, f"assets/fonts/{font.name}")


if __name__ == "__main__":
    main()
