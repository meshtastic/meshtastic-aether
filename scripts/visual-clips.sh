#!/usr/bin/env bash
# Renders the review aid a visual's PR carries: a 20 second clip and two stills of the simulated busy mesh, one at
# night and one in the afternoon at a bright level, all from the same seed so two visuals compare side by side.
# Needs ffmpeg. Writes to build/visual-review/<id>/ unless a directory is given.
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

video 20 "$out/$id-night.mp4" --at 2026-11-29T21:00:00Z
video 2 "$out/$id-day.mp4" --brightness 83 --at 2026-11-29T15:00:00Z
ffmpeg -loglevel error -y -ss 10 -i "$out/$id-night.mp4" -frames:v 1 "$out/$id-night.png"
ffmpeg -loglevel error -y -ss 1 -i "$out/$id-day.mp4" -frames:v 1 "$out/$id-day.png"
rm -f "$out/$id-day.mp4"
echo "Review aid for $id in $out: $id-night.mp4, $id-night.png, $id-day.png"
