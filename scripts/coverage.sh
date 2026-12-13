#!/usr/bin/env bash
# Run the JVM tests of engine, the genre and visual modules, shared and tools under the JaCoCo agent and report line coverage per package.
#
#   scripts/coverage.sh
#
# Writes build/coverage/{report.xml,report.csv,html/} and prints a per-package table, which also goes to the
# GitHub job summary when GITHUB_STEP_SUMMARY is set. Fails when total line coverage falls under COVERAGE_MIN
# (percent, default 85). Only JVM-run code is measured: src@android, src@ios and src@wasmJs never show up, and
# src@jvm stands in for the platform half. The Toolchain has no coverage support of its own, so the agent goes in
# through --jvm-args and the jars come from Maven Central at a pinned version, checked against their SHA-256.
set -euo pipefail

root="$(cd "$(dirname "$0")/.." && pwd)"
out="$root/build/coverage"
version=0.8.16
agent_sha=37ae2f374ad77e85c59c6e5b46565226c3ac3cb460ac19de0bcb844ac2f43e33
cli_sha=1f2a806225623fbd9f53d1ee0e42a6975323de0adebe01c12fc464ed147d756a
min="${COVERAGE_MIN:-85}"

check_sha256() { # <sha256> <file>
  if command -v sha256sum >/dev/null 2>&1; then
    echo "$1  $2" | sha256sum -c --status
  else
    echo "$1  $2" | shasum -a 256 -c --status
  fi
}

fetch() { # <artifact> <classifier> <sha256>
  local jar="$out/$1-$version-$2.jar"
  if [ ! -f "$jar" ] || ! check_sha256 "$3" "$jar"; then
    # No fixed --retry-delay, so curl waits out a 429's Retry-After and otherwise backs off exponentially.
    curl -sSfL --retry 8 --retry-max-time 600 -o "$jar" "https://repo1.maven.org/maven2/org/jacoco/$1/$version/$1-$version-$2.jar"
    check_sha256 "$3" "$jar" || { echo "coverage.sh: checksum mismatch for $jar" >&2; exit 1; }
  fi
  echo "$jar"
}

mkdir -p "$out"
agent="$(fetch org.jacoco.agent runtime "$agent_sha")"
cli="$(fetch org.jacoco.cli nodeps "$cli_sha")"
exec_file="$out/jacoco.exec"
rm -rf "$exec_file" "$out/html"

cd "$root"
./kotlin test -m engine -m genre-ambient -m genre-dub -m genre-trance -m genre-house -m genre-lofi -m genre-holiday -m genre-fireplace -m visual-api -m visual-ambient -m visual-constellation -m visual-template -m visual-holiday -m visual-fireplace -m visual-strands -m visual-contour -m shared -m tools -p jvm \
  --jvm-args="-javaagent:$agent=destfile=$exec_file,append=true,includes=org.meshtastic.aether.*,excludes=org.meshtastic.aether.resources.*"

# The Toolchain's compiled-class layout is internal, so fail loudly if it moves. The report reads a copy without the
# generated Compose resource accessors: the agent skips them, but the report would still count their lines as missed.
classes=()
for module in engine genre-ambient genre-dub genre-trance genre-house genre-lofi genre-holiday genre-fireplace visual-api visual-ambient visual-constellation visual-template visual-holiday visual-fireplace visual-strands visual-contour shared tools; do
  dir="build/artifacts/CompiledJvmArtifact/${module}jvm/kotlin-output"
  [ -d "$dir" ] || { echo "coverage.sh: no compiled classes at $dir" >&2; exit 1; }
  rm -rf "$out/classes/$module" && mkdir -p "$out/classes" && cp -R "$dir" "$out/classes/$module"
  rm -rf "$out/classes/$module/org/meshtastic/aether/resources"
  classes+=(--classfiles "$out/classes/$module")
done
sources=()
for dir in engine/src engine/src@jvm genre-ambient/src genre-dub/src genre-trance/src genre-house/src genre-lofi/src genre-holiday/src genre-fireplace/src visual-api/src visual-ambient/src visual-constellation/src visual-template/src visual-holiday/src visual-fireplace/src visual-strands/src visual-contour/src shared/src shared/src@jvm shared/src@ble shared/src@updatable tools/src; do
  [ -d "$dir" ] && sources+=(--sourcefiles "$dir")
done

java -jar "$cli" report "$exec_file" "${classes[@]}" "${sources[@]}" \
  --xml "$out/report.xml" --csv "$out/report.csv" --html "$out/html" --name "Aether JVM tests" >/dev/null

# Per-package totals from the CSV (column 2 package, 8 lines missed, 9 lines covered); plain POSIX awk and sort.
rows="$(awk -F, 'NR > 1 { pkg = $2; sub(/^org\.meshtastic\.aether\.?/, "", pkg); if (pkg == "") pkg = "(root)"
                         missed[pkg] += $8; covered[pkg] += $9 }
  END { for (k in missed) { t = missed[k] + covered[k]; printf "%s %d %d\n", k, t, covered[k] } }' "$out/report.csv" | sort)"
total="$(echo "$rows" | awk '{ t += $2; c += $3 } END { printf "%.1f", 100 * c / t }')"
table="$(
  echo "| Package | Lines | Line coverage |"
  echo "| --- | ---: | ---: |"
  echo "$rows" | awk '{ printf "| %s | %d | %.1f%% |\n", $1, $2, $2 ? 100 * $3 / $2 : 0 }'
  echo "$rows" | awk '{ t += $2 } END { printf "| **Total** | %d |", t }' && echo " **${total}%** |"
)"

echo "$table"
if [ -n "${GITHUB_STEP_SUMMARY:-}" ]; then
  { echo "### JVM line coverage"; echo; echo "$table"; echo; echo "Floor: ${min}%."; } >> "$GITHUB_STEP_SUMMARY"
fi

if awk -v t="$total" -v m="$min" 'BEGIN { exit !(t < m) }'; then
  echo "coverage.sh: line coverage ${total}% is under the ${min}% floor" >&2
  exit 1
fi
echo "Line coverage ${total}% (floor ${min}%). HTML report: build/coverage/html/index.html"
