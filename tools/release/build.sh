#!/bin/bash
# Builds and signs the release in dist/<version>/. Needs the release key: see sign.sh.
set -euo pipefail
cd "$(dirname "$0")/../.."
./gradlew --no-watch-fs :app:assembleRelease "$@"
tools/release/sign.sh app/build/outputs/apk/release/app-release.apk
