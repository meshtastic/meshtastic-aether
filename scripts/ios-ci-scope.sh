#!/usr/bin/env bash
# Decide whether CI's iOS simulator job runs, and print run=true or run=false (CI appends it to $GITHUB_OUTPUT).
#
#   scripts/ios-ci-scope.sh <event> <ref> <base-sha>
#
# The job holds a macOS runner for about half an hour and the merge queue already tests the exact commit that lands, so:
#   merge_group   runs unless every changed file is one no iOS build reads (docs, Android, desktop, web, JVM-only code)
#   pull_request  runs only when iOS-specific code, the toolchain, dependencies or this gating change
#   push to main  runs only when the cache key's inputs or the workflow change, so main keeps a fresh macOS cache
#   anything else (a tag push from release.yml, a manual run) always runs
# A base that cannot be diffed (a new branch, a fetch failure) runs the job. Reads the changed files from git, so HEAD
# must be checked out and <base-sha> fetched.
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

emit() {
  echo "run=$1"
  echo "iOS simulator job: run=$1 ($2)" >&2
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
changed="$(git diff --name-only "$base" HEAD)"
[ -n "$changed" ] || emit false "no changed files"

has() { grep -Eq "$1" <<<"$changed"; }

case "$event" in
  merge_group)
    if grep -Ev "$not_ios" <<<"$changed" | grep -Ev "$not_ios_ci" | grep -q . || has "$gating"; then
      emit true "the merge group changes files iOS builds"
    fi
    emit false "the merge group changes no file iOS builds"
    ;;
  pull_request)
    if has "$ios_specific" || has "$cache_key" || has "$gating"; then
      emit true "the pull request changes iOS code, the toolchain or dependencies"
    fi
    emit false "the merge queue runs it"
    ;;
  push)
    if has "$cache_key" || has "$gating"; then
      emit true "the cache key or the workflow changed"
    fi
    emit false "the merge queue tested this commit"
    ;;
esac
