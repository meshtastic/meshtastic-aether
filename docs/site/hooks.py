"""MkDocs hooks that keep the Markdown written for GitHub and make it read well on the site.

- A relative link to a repository file the site does not carry, such as a script, a workflow or AGENTS.md, becomes a
  link to that file on GitHub.
- A line that is only a GitHub video attachment URL, which GitHub renders as a player, becomes a <video> element.
- The README is the home page and takes the home template, which adds the wordmark and the way in.
"""

import posixpath
import re

REPO = "https://github.com/meshtastic/meshtastic-aether/blob/main/"
TREE = "https://github.com/meshtastic/meshtastic-aether/tree/main/"
LINK = re.compile(r"(\]\()([^)\s#]+)(#[^)\s]*)?(\))")
VIDEO = re.compile(r"(?m)^(https://github\.com/user-attachments/assets/[0-9a-f-]+)\s*$")
HOME = "README.md"


def on_page_markdown(markdown, page, config, files):
    if page.file.src_uri == HOME:
        page.meta["template"] = "home.html"
        page.meta.setdefault("hide", ["navigation", "toc"])
    base = posixpath.dirname(page.file.src_uri)

    def rewrite(match):
        target = match.group(2)
        if "://" in target or target.startswith(("mailto:", "/")):
            return match.group(0)
        path = posixpath.normpath(posixpath.join(base, target))
        if path.startswith("..") or files.get_file_from_path(path) is not None:
            return match.group(0)
        # A directory link names its README on the site when there is one, else the directory on GitHub.
        if files.get_file_from_path(posixpath.join(path, "README.md")) is not None:
            return f"{match.group(1)}{target.rstrip('/')}/README.md{match.group(3) or ''}{match.group(4)}"
        root = TREE if target.endswith("/") else REPO
        return f"{match.group(1)}{root}{path}{match.group(3) or ''}{match.group(4)}"

    markdown = LINK.sub(rewrite, markdown)
    return VIDEO.sub(
        r'<video class="aether-video" src="\1" controls preload="metadata" playsinline>'
        r'<a href="\1">Watch the demo</a></video>',
        markdown,
    )

