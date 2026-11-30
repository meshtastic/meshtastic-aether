#!/usr/bin/env bash
# Renders the review aid a visual's PR carries, in both views: the flat scene and the spatial view a headset's eye
# sees from the anchor, turning once round in 20 s. Each view gets a 20 second clip and two stills of the simulated
# busy mesh, one at night and one in the afternoon at a bright level, all from the same seed so two visuals compare
# side by side. Needs ffmpeg. Writes to build/visual-review/<id>/ unless a directory is given.
#
#   scripts/visual-clips.sh constellation
#   scripts/visual-clips.sh ambient /tmp/ambient-review
set -euo pipefail

[ $# -ge 1 ] && [ $# -le 2 ] || { echo "usage: scripts/visual-clips.sh <id> [out-dir]" >&2; exit 2; }
id="$1"
root="$(cd "$(dirname "$0")/.." && pwd)"
out="${2:-$root/build/visual-review/$id}"
command -v ffmpeg >/dev/null || { echo "visual-clips.sh: needs ffmpeg" >&2; exit 1; }
mkdir -p "$out"
cd "$root"

video() { ./kotlin run -m tools -- video "$@" --nodes 400 --seed 3 --warmup 20 --visual "$id"; }

for view in flat spatial; do
  name="$id-$view"
  video 20 "$out/$name-night.mp4" --view "$view" --at 2026-11-29T21:00:00Z
  video 2 "$out/$name-day.mp4" --view "$view" --brightness 83 --at 2026-11-29T15:00:00Z
  ffmpeg -loglevel error -y -ss 10 -i "$out/$name-night.mp4" -frames:v 1 "$out/$name-night.png"
  ffmpeg -loglevel error -y -ss 1 -i "$out/$name-day.mp4" -frames:v 1 "$out/$name-day.png"
  rm -f "$out/$name-day.mp4"
done
echo "Review aid for $id in $out: $id-flat-night.mp4, $id-flat-night.png, $id-flat-day.png and the same for $id-spatial"
