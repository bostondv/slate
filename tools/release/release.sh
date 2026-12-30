#!/bin/bash
# Releases the version at the top of CHANGELOG.md: starts the Release workflow on main and waits for it.
# Nothing is released until this is run. Push the new heading and its notes to main first.
set -euo pipefail
cd "$(dirname "$0")/../.."
REPO=bostondv/slate
VERSION=$(tools/release/notes.sh)
[ -n "$VERSION" ] || { echo "No version heading in CHANGELOG.md" >&2; exit 1; }
[ -z "$(git status --porcelain)" ] || { echo "Commit or put away your changes first" >&2; exit 1; }
COMMIT=$(git rev-parse HEAD)
[ "$COMMIT" = "$(gh api "repos/$REPO/commits/main" --jq .sha)" ] || { echo "This is not the newest commit on main at GitHub: pull or push first" >&2; exit 1; }
RELEASED=$(gh api --paginate "repos/$REPO/releases" --jq '.[].tag_name')
if grep -qxF "v$VERSION" <<<"$RELEASED"; then echo "v$VERSION is already released: add a new heading to CHANGELOG.md" >&2; exit 1; fi

printf 'Slate %s\n\n%s\n\n' "$VERSION" "$(tools/release/notes.sh --body)"
[ "${1:-}" = --check ] && { echo "Ready. Run it without --check to release."; exit 0; }
WHO=everyone; case $VERSION in *-beta.*) WHO="people on beta releases" ;; esac
read -r -p "Publish this to $WHO? [y/N] " answer
[ "$answer" = y ] || { echo "Nothing released"; exit 1; }

latest() { gh run list --repo "$REPO" --workflow release.yml --event workflow_dispatch --commit "$COMMIT" -L 1 --json databaseId --jq '.[0].databaseId // 0'; }
BEFORE=$(latest)
gh workflow run release.yml --repo "$REPO" --ref main
for _ in $(seq 30); do RUN=$(latest); [ "$RUN" != "$BEFORE" ] && break; sleep 2; done
[ "$RUN" != "$BEFORE" ] || { echo "The run did not show up: see https://github.com/$REPO/actions" >&2; exit 1; }
gh run watch "$RUN" --repo "$REPO" --exit-status --interval 15
echo "https://github.com/$REPO/releases/tag/v$VERSION"
