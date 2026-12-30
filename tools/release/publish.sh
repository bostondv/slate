#!/bin/bash
# Puts the files in dist/<version>/ on GitHub as release v<version>, with its notes from CHANGELOG.md.
# A -beta.N version is a prerelease, so everyone else stays on the latest stable release.
# The Release workflow runs this. By hand, it needs the commit to be on main at GitHub.
set -euo pipefail
cd "$(dirname "$0")/../.."
VERSION=$(tools/release/notes.sh)
REPO=${GITHUB_REPOSITORY:-bostondv/slate}
COMMIT=$(git rev-parse HEAD)
gh api "repos/$REPO/compare/$COMMIT...main" --jq .status | grep -qE '^(ahead|identical)$' || { echo "$COMMIT is not on main at GitHub" >&2; exit 1; }
KIND=(--latest); case $VERSION in *-beta.*) KIND=(--prerelease --latest=false) ;; esac
{ tools/release/notes.sh --body; printf '\nInstall it with the Downloader app or adb: [getslate.fyi/download](https://www.getslate.fyi/download/). `SHA256SUMS` has the checksum of `slate.apk`.\n'; } |
  gh release create "v$VERSION" "${KIND[@]}" --repo "$REPO" --target "$COMMIT" --title "Slate $VERSION" --notes-file - \
    "dist/$VERSION/slate.apk" "dist/$VERSION/SHA256SUMS" "dist/$VERSION/latest.json"
