#!/usr/bin/env python3
"""Compare two runs: compare.py before/results.json after/results.json [--tolerance 10]

Exits 1 when a metric got worse by more than the tolerance (percent) and by a meaningful amount.
"""

import argparse
import json
import os
import sys

import report

# (label, path into an entry, smallest absolute change that counts)
FRAME_METRICS = [("P50 frame ms", ("frameDurationCpuMs", "p50"), 1.0), ("P95 frame ms", ("frameDurationCpuMs", "p95"), 2.0),
                 ("P99 overrun ms", ("frameOverrunMs", "p99"), 4.0), ("janky %", ("jankPercent",), 1.0),
                 ("zap ms", ("firstFrame", "zapMedianMs"), 100), ("fully drawn ms", ("timeToFullDisplayMs", "median"), 50),
                 ("initial display ms", ("timeToInitialDisplayMs", "median"), 50)]


def dig(entry, path):
    for key in path:
        if not isinstance(entry, dict):
            return None
        entry = entry.get(key)
    return entry


def rows(before, after):
    for name in sorted(set(before.get("journeys", {})) & set(after.get("journeys", {}))):
        for label, path, floor in FRAME_METRICS:
            yield name, label, dig(before["journeys"][name], path), dig(after["journeys"][name], path), floor
    for key in ("firstSync", "resync"):
        yield key, "duration ms", dig(before.get(key, {}), ("durationMs",)), dig(after.get(key, {}), ("durationMs",)), 2000
        yield key, "peak PSS KB", dig(before.get(key, {}), ("peakMemoryKb", "totalPssKb")), dig(
            after.get(key, {}), ("peakMemoryKb", "totalPssKb")), 20000
    for name in before.get("queries", {}):
        if name in after.get("queries", {}):
            yield name, "query ms", report.percentile(before["queries"][name], 50), report.percentile(after["queries"][name], 50), 20
    yield "soak", "PSS last third KB", dig(before.get("soak", {}), ("totalPssKb", "lastThirdAvg")), dig(
        after.get("soak", {}), ("totalPssKb", "lastThirdAvg")), 20000


def load(path):
    if os.path.isdir(path):
        path = os.path.join(path, "results.json")
    with open(path) as handle:
        return json.load(handle)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("before")
    parser.add_argument("after")
    parser.add_argument("--tolerance", type=float, default=10.0)
    args = parser.parse_args()
    before, after = load(args.before), load(args.after)
    worse = []
    print("| Journey | Metric | before | after | change |\n|---|---|---|---|---|")
    for name, label, old, new, floor in rows(before, after):
        if old is None or new is None:
            continue
        change = new - old
        percent = 100.0 * change / abs(old) if old else 0.0
        flag = ""
        if change > floor and (not old or percent > args.tolerance):
            flag, _ = " **worse**", worse.append("%s %s" % (name, label))
        elif -change > floor and -percent > args.tolerance:
            flag = " better"
        print("| %s | %s | %.1f | %.1f | %+.0f%%%s |" % (name, label, old, new, percent, flag))
    broken = [n for n, e in after.get("journeys", {}).items() if not e.get("ok")]
    print("\nTargets missed after:")
    for line in report.failures(after) or ["none"]:
        print("- " + line)
    if worse or broken:
        print("\nRegressions: %s" % ", ".join(worse + ["%s failed" % n for n in broken]))
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
