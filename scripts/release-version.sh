#!/usr/bin/env bash
# Picks the version a push to main releases: `appVersion` in
# app/build.gradle.kts when it is above the latest v<major>.<minor>.<patch> tag,
# otherwise that tag with the patch raised by one. Prints nothing to release
# when HEAD already has a release tag, so a re-run never publishes twice.
# Writes tag= and version= to $GITHUB_OUTPUT when set, else to stdout.
set -euo pipefail

output="${GITHUB_OUTPUT:-/dev/stdout}"
semver='[0-9]+\.[0-9]+\.[0-9]+'

declared="$(sed -nE "s/^val appVersion = \"($semver)\"\$/\1/p" app/build.gradle.kts)"
if [[ -z "$declared" ]]; then
  echo "::error::No appVersion in app/build.gradle.kts" >&2
  exit 1
fi

released_here="$(git tag --points-at HEAD | grep -E "^v$semver\$" || true)"
if [[ -n "$released_here" ]]; then
  echo "HEAD is already released as $released_here." >&2
  printf 'tag=\nversion=\n' >>"$output"
  exit 0
fi

latest="$(git tag --list 'v*' | grep -E "^v$semver\$" | sed 's/^v//' | sort -V | tail -1 || true)"
if [[ -z "$latest" ]] || [[ "$(printf '%s\n%s\n' "$latest" "$declared" | sort -V | tail -1)" != "$latest" ]]; then
  version="$declared"
  echo "Releasing appVersion $version (latest release: ${latest:-none})." >&2
else
  IFS=. read -r major minor patch <<<"$latest"
  version="$major.$minor.$((patch + 1))"
  echo "appVersion $declared is not above $latest; releasing $version." >&2
fi

printf 'tag=v%s\nversion=%s\n' "$version" "$version" >>"$output"
