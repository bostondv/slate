#!/bin/bash
# Prints the newest release in CHANGELOG.md: its version, or with --body its notes.
set -euo pipefail
cd "$(dirname "$0")/../.."
if [ "${1:-}" = --body ]; then
  awk '/^## /{ if (seen++) exit; next } seen' CHANGELOG.md | sed -e '/./,$!d'
else
  awk '/^## v/ { sub("v", "", $2); print $2; exit }' CHANGELOG.md
fi
