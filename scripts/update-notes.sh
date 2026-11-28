#!/usr/bin/env bash
# Print the update-notes.tsv a release carries beside update.properties, which the app's "What's new" list reads.
#
#   scripts/update-notes.sh snapshot [<limit>]        every changelog.d bullet at the build code where its fragment landed
#   scripts/update-notes.sh release <version> <code>  every bullet of CHANGELOG.md's <version> section at <code>
#
# One line per bullet: <code> TAB <section> TAB <text>, newest code first, with the section lowercase (added, fixed, ...)
# and a bullet's continuation lines joined into one line. A build code is a commit count on main, so a fragment's code
# is the count of the first-parent commit that added it: the squash commit of its pull request, or the merge commit of
# a merged branch. Editing a fragment later keeps its code; renaming one counts as adding it again. Snapshot output
# keeps the newest <limit> bullets (default 60). Needs the full history: a shallow clone miscounts every code.
set -euo pipefail

die() {
  echo "update-notes.sh: $*" >&2
  exit 1
}

usage() {
  sed -n '2,11p' "$0" | sed 's/^# \{0,1\}//' >&2
  exit 2
}

root="$(cd "$(dirname "$0")/.." && pwd)"
fragdir="${CHANGELOG_DIR:-$root/changelog.d}"
sections="breaking added changed deprecated removed fixed security"

# Bullets of a Markdown body on stdin, each "- " line with its indented continuation lines, as "<section>\t<text>".
# The section is $1, or the lowercase "### " heading above the bullet when $1 is empty.
bullets() {
  awk -v fixed="$1" -v known="$sections" '
    BEGIN { n = split(known, k, " "); for (i = 1; i <= n; i++) ok[k[i]] = 1; section = fixed }
    function flush() {
      if (text != "" && section in ok) { gsub(/\t/, " ", text); print section "\t" text }
      text = ""
    }
    /^### / { flush(); if (fixed == "") { h = tolower(substr($0, 5)); sub(/[[:space:]]+$/, "", h); section = h }; next }
    /^- / { flush(); text = substr($0, 3); next }
    /^[[:space:]]+[^[:space:]]/ { if (text != "") { line = $0; sub(/^[[:space:]]+/, "", line); text = text " " line }; next }
    { flush() }
    END { flush() }
  '
}

# Each line of stdin with "$1\t" in front.
prefix() { awk -v code="$1" '{ print code "\t" $0 }'; }

[ $# -ge 1 ] || usage
case "$1" in
  snapshot)
    [ $# -le 2 ] || usage
    limit="${2:-60}"
    [[ $limit =~ ^[1-9][0-9]*$ ]] || die "not a limit: '$limit'"
    [ "$(git -C "$root" rev-parse --is-shallow-repository)" = false ] || die "a shallow clone miscounts build codes"
    out="$(mktemp)"
    trap 'rm -f "$out"' EXIT
    while IFS= read -r path; do
      base="${path##*/}"
      case "$base" in README.md | .gitkeep) continue ;; esac
      section="${base%.md}"
      section="${section##*.}"
      rel="${path#"$root"/}"
      sha=$(git -C "$root" log --first-parent --no-renames --diff-filter=A --format=%H -n1 -- "$rel")
      # A fragment not committed yet belongs to no published build.
      [ -n "$sha" ] || continue
      code=$(git -C "$root" rev-list --count "$sha")
      bullets "$section" <"$path" | prefix "$code" >>"$out"
    done < <(LC_ALL=C find "$fragdir" -maxdepth 1 -type f -name '*.md' | LC_ALL=C sort)
    # Newest code first; within a code, the order the fragments sort in. awk reads to the end, where head would close
    # the pipe early and fail sort with SIGPIPE under pipefail once there are more bullets than the limit.
    sort -t $'\t' -k1,1nr -s "$out" | awk -v limit="$limit" 'NR <= limit'
    ;;
  release)
    [ $# -eq 3 ] || usage
    code="$3"
    [[ $code =~ ^[1-9][0-9]*$ ]] || die "not a build code: '$code'"
    "$root/scripts/changelog.sh" notes "$2" | bullets "" | prefix "$code"
    ;;
  *) usage ;;
esac
