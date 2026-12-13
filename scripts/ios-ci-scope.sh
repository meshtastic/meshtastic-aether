#!/usr/bin/env bash
# Decide whether CI's iOS simulator shards run, and print run=true or run=false, then modules=true or modules=false for
# the modules shard (CI appends both to $GITHUB_OUTPUT). The shared shard runs whenever run is true.
#
#   scripts/ios-ci-scope.sh <event> <ref> <base-sha>
#
# The job holds a macOS runner for about half an hour and the merge queue already tests the exact commit that lands, so:
#   merge_group   runs unless every changed file is one no iOS build reads (docs, Android, desktop, web, JVM-only code)
#   pull_request  runs only when iOS-specific code, the toolchain, dependencies or this gating change
#   push to main  runs when the cache key's inputs or the workflow change, so main keeps a fresh macOS cache, and when
#                 it changes files iOS builds but the shards have not passed on this commit, as for one that bypassed
#                 the merge queue
#   anything else (a tag push from release.yml, a manual run) always runs
# The modules shard (engine, genres, visuals) depends on nothing in shared/ or iosApp/, so a run whose iOS-read changes
# are all under those two skips it.
# A base that cannot be diffed (a new branch, a fetch failure) runs the job, and so does a check-run lookup that fails.
# Reads the changed files from git, so HEAD must be checked out and <base-sha> fetched. The push rule reads
# GITHUB_REPOSITORY, GITHUB_SHA and GH_TOKEN.
set -euo pipefail

event="${1:?event}"
ref="${2:?ref}"
base="${3:-}"

# Files no iOS compile, link or test reads.
not_ios='^(docs/|changelog\.d/|branding/|androidApp/|desktopApp/|webApp/|blescan/|tools/|[^/]+\.md$|mkdocs\.yml$|detekt\.yml$|detekt\.module-template\.yaml$|LICENSE$|NOTICE$|CODEOWNERS$|kotlin\.bat$|\.gitignore$|[^/]+/(src|test)@(android|jvm|wasmJs|updatable)/)'
not_ios_ci='^(\.github/|scripts/)'
gating='^(\.github/workflows/ci\.yml|scripts/ios-ci-scope\.sh)$'
# Inputs of the toolchain cache key in ci.yml.
cache_key='^(kotlin|libs\.versions\.toml|common\.module-template\.yaml|([^/]+/)*module\.yaml)$'
# Code only iOS compiles, plus the toolchain and dependency pins, which break Kotlin/Native on their own.
ios_specific='^(iosApp/|[^/]+/(src|test)@(ios|ble|skiko)/)'

# Files only the shared shard builds.
shared_only='^(shared/|iosApp/)'

modules=true
emit() {
  [ "$1" = true ] || modules=false
  echo "run=$1"
  echo "modules=$modules"
  echo "iOS simulator shards: run=$1 modules=$modules ($2)" >&2
  exit 0
}

case "$event" in
  merge_group | pull_request) ;;
  push) [ "$ref" = refs/heads/main ] || emit true "push to $ref" ;;
  *) emit true "$event" ;;
esac

if [ -z "$base" ] || [ "$base" = 0000000000000000000000000000000000000000 ] || ! git cat-file -e "$base^{commit}" 2>/dev/null; then
  emit true "no base to diff against"
fi
# --no-renames lists a moved file under both paths, so moving code into docs/ does not read as a docs change.
changed="$(git -c core.quotePath=false diff --name-only --no-renames "$base" HEAD)"
[ -n "$changed" ] || emit false "no changed files"

has() { grep -Eq "$1" <<<"$changed"; }

# Whether the change touches a file an iOS build reads, which is when the merge queue runs the shards.
ios_reads() {
  local read
  read="$(grep -Ev "$not_ios" <<<"$changed" | grep -Ev "$not_ios_ci" || true)"
  [ -n "$read" ] || has "$gating"
}

# Whether a toolchain or dependency pin changed that an iOS build reads: the cache key's inputs minus the module.yaml of
# modules no iOS build reads (androidApp, desktopApp, webApp and the rest of not_ios).
ios_pin_changed() {
  local pins
  pins="$(grep -E "$cache_key" <<<"$changed" | grep -Ev "$not_ios" || true)"
  [ -n "$pins" ]
}

# Whether the change can reach the modules shard: it touches an iOS-read file outside shared/ and iosApp/, the toolchain
# or its pins, or the gating.
modules_read() {
  local read
  read="$(grep -Ev "$not_ios" <<<"$changed" | grep -Ev "$not_ios_ci" | grep -Ev "$shared_only" || true)"
  [ -n "$read" ] || has "$gating" || has "$cache_key"
}
modules_read || modules=false

# A passed run of the needed shards on this exact commit. The gate job does not count: it passes when they are skipped.
tested() {
  local shard name passed
  for shard in shared modules; do
    [ "$shard" = shared ] || [ "$modules" = true ] || continue
    name=$(jq -rn --arg n "iOS simulator tests ($shard)" '$n | @uri') || return 1
    passed=$(gh api "repos/${GITHUB_REPOSITORY:?}/commits/${GITHUB_SHA:?}/check-runs?check_name=$name&status=completed&per_page=100" \
      --jq '[.check_runs[] | select(.conclusion == "success" and .app.slug == "github-actions")] | length' 2>/dev/null) || return 1
    [ "$passed" -gt 0 ] 2>/dev/null || return 1
  done
}

case "$event" in
  merge_group)
    if ios_reads; then
      emit true "the merge group changes files iOS builds"
    fi
    emit false "the merge group changes no file iOS builds"
    ;;
  pull_request)
    if has "$ios_specific" || ios_pin_changed || has "$gating"; then
      emit true "the pull request changes iOS code, the toolchain or dependencies"
    fi
    emit false "the merge queue runs it"
    ;;
  push)
    if has "$cache_key" || has "$gating"; then
      emit true "the cache key or the workflow changed"
    fi
    ios_reads || emit false "the push changes no file iOS builds"
    if tested; then
      emit false "the shards passed on this commit"
    fi
    emit true "the shards have not passed on this commit"
    ;;
esac
