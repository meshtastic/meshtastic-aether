#!/usr/bin/env bash
# Starts a new visual module from visual-template: copies it to visual-<id>, renames the template's classes, ids and
# tests, and registers the copy in project.yaml, shared/module.yaml, Visuals.kt and the module lists CI, coverage and
# AGENTS.md test. The copy starts as a draft (experimental), so only `--visual <id>` reaches it. See docs/visuals.md.
#
#   scripts/new-visual.sh tide Tide
set -euo pipefail

usage() {
  echo "usage: scripts/new-visual.sh <id> <Name>   (id: lowercase letters and digits, Name: a capitalized word)" >&2
  exit 2
}

[ $# -eq 2 ] || usage
id="$1"
name="$2"
[[ "$id" =~ ^[a-z][a-z0-9]*$ ]] || usage
[[ "$name" =~ ^[A-Z][A-Za-z0-9]*$ ]] || usage
[ "$id" != template ] || usage

root="$(cd "$(dirname "$0")/.." && pwd)"
cd "$root"
module="visual-$id"
[ ! -e "$module" ] || { echo "new-visual.sh: $module already exists" >&2; exit 1; }
grep -q "${name}Visual" shared/src/Visuals.kt && { echo "new-visual.sh: ${name}Visual is already registered" >&2; exit 1; }

cp -R visual-template "$module"
mv "$module/src/visual/TemplateVisual.kt" "$module/src/visual/${name}Visual.kt"
mv "$module/test/visual/TemplateVisualTest.kt" "$module/test/visual/${name}VisualTest.kt"
# perl rather than sed, so the edits read the same on macOS and Linux.
for f in "$module/module.yaml" "$module/src/visual/${name}Visual.kt" "$module/test/visual/${name}VisualTest.kt"; do
  ID="$id" NAME="$name" perl -pi -e '
    s/Template(Visual|Instance|Emitter)/$ENV{NAME}$1/g;
    s/override val id = "template"/override val id = "$ENV{ID}"/;
    s/override val name = "Template"/override val name = "$ENV{NAME}"/;
  ' "$f"
done
NAME="$name" perl -0pi -e 's/\A(#[^\n]*\n)+/# $ENV{NAME}: a new visual, started from visual-template. Say here how it looks, never what moves it.\n/' \
  "$module/module.yaml"

# The template sits in every list a visual module must join, so the copy goes in beside it.
M="$module" perl -pi -e 's/^  - visual-template$/  - visual-template\n  - $ENV{M}/' project.yaml
M="$module" perl -pi -e 's|^  - //visual-ambient: exported$|  - //visual-ambient: exported\n  - //$ENV{M}: exported|' shared/module.yaml
NAME="$name" perl -pi -e '
  s/^import org\.meshtastic\.aether\.visual\.AmbientVisual$/import org.meshtastic.aether.visual.AmbientVisual\nimport org.meshtastic.aether.visual.$ENV{NAME}Visual/;
  s/(val all: List<SceneVisual> = listOf\(.*)\)$/$1, $ENV{NAME}Visual)/;
' shared/src/Visuals.kt
# Keeps the import block sorted, as detekt's ImportOrdering asks.
perl -0pi -e 's/((?:^import [^\n]+\n)+)/join("", sort split(m{(?<=\n)}, $1))/me' shared/src/Visuals.kt
for f in .github/workflows/ci.yml scripts/coverage.sh AGENTS.md; do
  M="$module" perl -pi -e '
    s|visual-template/test/ |visual-template/test/ $ENV{M}/test/ |g;
    s|-m visual-template |-m visual-template -m $ENV{M} |g;
    s| visual-template shared | visual-template $ENV{M} shared |g;
    s| visual-template/src | visual-template/src $ENV{M}/src |g;
  ' "$f"
done

echo "Made $module with ${name}Visual (a draft). Next:"
echo "  ./kotlin test -m $module -p jvm"
echo "  ./kotlin run -m desktopApp -- --demo --visual $id"
echo "  scripts/visual-clips.sh $id"
