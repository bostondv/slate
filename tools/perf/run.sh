#!/bin/sh
# Performance journeys on one device: tools/perf/run.sh <serial> [options]. See README.md.
exec python3 "$(dirname "$0")/run.py" "$@"
