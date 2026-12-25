#!/bin/bash
# Downloads the current catalogue files into the app, as the copy it uses until its first own download.
set -euo pipefail
cd "$(dirname "$0")/../.."
OUT=app/src/main/assets; mkdir -p "$OUT"
get() { curl -fsS --retry 3 -A Slate-release "https://catalog.getslate.fyi/v1/tvdb/$1.json.gz" -o "$OUT/$2.json.gz" && gzip -t "$OUT/$2.json.gz"; }
get catalog catalog_seed_tvdb
get ratings ratings_seed
get extras extras_seed
get episodes episodes_seed
