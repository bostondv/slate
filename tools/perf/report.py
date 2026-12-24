"""Turns raw macrobenchmark output into results.json fields, thresholds and markdown."""

import glob
import json
import os
import re

# ARCHITECTURE.md section 2
TARGETS = {"startupMs": 1000, "p95FrameMs": 16.6, "jankPercent": 5.0, "homeFeedMs": 550, "queryMs": 200}


def percentile(values, p):
    if not values:
        return None
    ordered = sorted(values)
    rank = (len(ordered) - 1) * p / 100.0
    low = int(rank)
    high = min(low + 1, len(ordered) - 1)
    return round(ordered[low] + (ordered[high] - ordered[low]) * (rank - low), 1)


def parse_meminfo(text):
    """PSS and object counts, in KB and instances."""
    fields = {"totalPssKb": r"TOTAL PSS:\s+(\d+)", "totalRssKb": r"TOTAL RSS:\s+(\d+)",
              "javaHeapKb": r"Java Heap:\s+(\d+)", "nativeHeapKb": r"Native Heap:\s+(\d+)",
              "graphicsKb": r"Graphics:\s+(\d+)", "views": r"Views:\s+(\d+)",
              "viewRoots": r"ViewRootImpl:\s+(\d+)", "activities": r"Activities:\s+(\d+)"}
    found = {}
    for key, pattern in fields.items():
        match = re.search(pattern, text)
        if match:
            found[key] = int(match.group(1))
    return found


def _benchmark(folder):
    for path in glob.glob(os.path.join(folder, "*benchmarkData.json")):
        with open(path) as handle:
            return json.load(handle)["benchmarks"][0]
    return None


def startup(folder):
    data = _benchmark(folder)
    if not data:
        return {}
    result = {}
    for metric in ("timeToInitialDisplayMs", "timeToFullDisplayMs"):
        values = data["metrics"].get(metric)
        if values:
            result[metric] = {k: round(values[k]) for k in ("minimum", "median", "maximum")}
            result[metric]["runs"] = [round(v) for v in values["runs"]]
    return result


def journey(folder, label):
    result = {}
    data = _benchmark(folder)
    if data:
        sampled = data.get("sampledMetrics", {})
        for metric in ("frameDurationCpuMs", "frameOverrunMs"):
            runs = sampled.get(metric, {}).get("runs", [])
            values = [v for run in runs for v in run]
            if values:
                result[metric] = {"p%d" % p: percentile(values, p) for p in (50, 90, 95, 99)}
                result["frames"] = len(values)
        overruns = [v for run in sampled.get("frameOverrunMs", {}).get("runs", []) for v in run]
        if overruns:
            result["jankPercent"] = round(100.0 * sum(v > 0 for v in overruns) / len(overruns), 1)
    for path in glob.glob(os.path.join(folder, "extra_%s.json" % label)):
        with open(path) as handle:
            extra = json.load(handle)
        frames = extra.get("firstFrameMs", [])
        if frames:
            good = [v for v in frames if v >= 0]
            # The first press of each iteration opens the player; the rest change channel
            per_run = 5
            zaps = [v for i, v in enumerate(frames) if i % per_run and v >= 0]
            opens = [v for i, v in enumerate(frames) if i % per_run == 0 and v >= 0]
            result["firstFrame"] = {"openMedianMs": percentile(opens, 50), "zapMedianMs": percentile(zaps, 50),
                                    "zapP90Ms": percentile(zaps, 90), "missed": len(frames) - len(good),
                                    "samples": len(frames)}
        if extra.get("syncStages"):
            result["syncStagesAtStart"] = extra["syncStages"]
    return result


def soak(folder):
    path = os.path.join(folder, "extra_soak.json")
    if not os.path.isfile(path):
        return {}
    with open(path) as handle:
        samples = json.load(handle)["samples"]
    rows = [dict(parse_meminfo(s["meminfo"]), seconds=s["seconds"], lap=s["lap"], after=s["after"]) for s in samples]
    result = {"samples": rows, "minutes": round(rows[-1]["seconds"] / 60, 1), "laps": rows[-1]["lap"]}
    for key in ("totalPssKb", "javaHeapKb", "nativeHeapKb", "graphicsKb", "views", "viewRoots", "activities"):
        series = [r[key] for r in rows if key in r]
        if series:
            third = max(1, len(series) // 3)
            result[key] = {"start": series[0], "peak": max(series), "end": series[-1],
                           "firstThirdAvg": round(sum(series[:third]) / third),
                           "lastThirdAvg": round(sum(series[-third:]) / third)}
    return result


def failures(results):
    """Targets missed, as short strings."""
    missed = []
    for name, entry in results.get("journeys", {}).items():
        if not entry.get("ok"):
            missed.append("%s: did not complete" % name)
        if name == "startup":
            full = entry.get("timeToFullDisplayMs")
            if full and full["median"] > TARGETS["startupMs"]:
                missed.append("startup: %d ms to fully drawn (< %d)" % (full["median"], TARGETS["startupMs"]))
            continue
        frame = entry.get("frameDurationCpuMs")
        if frame and frame["p95"] > TARGETS["p95FrameMs"]:
            missed.append("%s: P95 frame %.1f ms (< %.1f)" % (name, frame["p95"], TARGETS["p95FrameMs"]))
        if entry.get("jankPercent", 0) > TARGETS["jankPercent"]:
            missed.append("%s: %.1f%% janky (< %.0f%%)" % (name, entry["jankPercent"], TARGETS["jankPercent"]))
    for name, times in results.get("queries", {}).items():
        target = TARGETS["homeFeedMs" if name == "home_feed" else "queryMs"]
        median = percentile(times, 50)
        if median > target:
            missed.append("%s: %.0f ms (< %d)" % (name, median, target))
    return missed


def markdown(results):
    device = results.get("device", {})
    out = ["# Performance run", "",
           "%s (SDK %s), commit `%s`, %s, compilation `%s`." % (
               device.get("model"), device.get("sdk"), results.get("commit"), results.get("when"), results.get("compilation")),
           ""]
    journeys = results.get("journeys", {})
    start = journeys.get("startup", {})
    if "timeToInitialDisplayMs" in start:
        out += ["## Cold start (ms)", "", "| Metric | min | median | max | target |", "|---|---|---|---|---|"]
        for label, key, target in (("Initial display", "timeToInitialDisplayMs", "-"),
                                   ("Fully drawn", "timeToFullDisplayMs", "< 1000")):
            values = start.get(key)
            if values:
                out.append("| %s | %d | %d | %d | %s |" % (label, values["minimum"], values["median"], values["maximum"], target))
        out.append("")
    rows = [(n, e) for n, e in journeys.items() if n != "startup"]
    if rows:
        out += ["## Frames (ms)", "",
                "Targets: P95 duration < 16.6 ms, janky (overrun > 0) < 5%.", "",
                "| Journey | frames | P50 | P90 | P95 | P99 | overrun P50 | P90 | P95 | P99 | janky % |",
                "|---|---|---|---|---|---|---|---|---|---|---|"]
        for name, e in rows:
            d, o = e.get("frameDurationCpuMs"), e.get("frameOverrunMs")
            if not d or not o:
                out.append("| %s | %s | | | | | | | | | |" % (name, "no data" if e.get("ok") else "FAILED"))
                continue
            out.append("| %s%s | %d | %s | %s | %s |" % (
                name, "" if e.get("ok") else " (FAILED)", e["frames"],
                " | ".join("%.1f" % d[k] for k in ("p50", "p90", "p95", "p99")),
                " | ".join("%.1f" % o[k] for k in ("p50", "p90", "p95", "p99")), e["jankPercent"]))
        out.append("")
    zaps = [(n, e["firstFrame"]) for n, e in rows if "firstFrame" in e]
    if zaps:
        out += ["## First video frame (ms)", "", "| Journey | open player | zap median | zap P90 | missed |", "|---|---|---|---|---|"]
        out += ["| %s | %s | %s | %s | %d/%d |" % (n, z["openMedianMs"], z["zapMedianMs"], z["zapP90Ms"], z["missed"], z["samples"])
                for n, z in zaps]
        out.append("")
    for key, title in (("firstSync", "First sync (empty database)"), ("resync", "Re-sync (cached library)")):
        sync = results.get(key)
        if sync:
            stages = sync["stages"]
            spans = ", ".join("%s %.1f s" % (name, (stages[i + 1][1] - at) / 1000.0)
                              for i, (name, at) in enumerate(stages[:-1]))
            out += ["## " + title, "",
                    "%.1f s for %d movies, %d series (after de-duplication), %d live channels. Stages: %s." % (
                        sync["durationMs"] / 1000.0, sync["movies"], sync["series"], sync["live"], spans),
                    "Peak memory: PSS %d MB, Java heap %d MB, native %d MB." % tuple(
                        sync["peakMemoryKb"].get(k, 0) // 1024 for k in ("totalPssKb", "javaHeapKb", "nativeHeapKb")), ""]
    if results.get("queries"):
        out += ["## Data queries (ms, 5 runs)", "", "| Query | median | max | target |", "|---|---|---|---|"]
        for name, times in results["queries"].items():
            out.append("| %s | %.0f | %.0f | < %d |" % (
                name, percentile(times, 50), max(times), TARGETS["homeFeedMs" if name == "home_feed" else "queryMs"]))
        out.append("")
    soak_result = results.get("soak")
    if soak_result and "totalPssKb" in soak_result:
        out += ["## Memory soak", "", "%s minutes, %s laps." % (soak_result["minutes"], soak_result["laps"]), "",
                "| Measure | start | first third avg | last third avg | peak | end |", "|---|---|---|---|---|---|"]
        for key in ("totalPssKb", "javaHeapKb", "nativeHeapKb", "graphicsKb", "views", "viewRoots", "activities"):
            v = soak_result.get(key)
            if v:
                scale = 1024 if key.endswith("Kb") else 1
                out.append("| %s | %d | %d | %d | %d | %d |" % (
                    key.replace("Kb", " (MB)"), v["start"] // scale, v["firstThirdAvg"] // scale,
                    v["lastThirdAvg"] // scale, v["peak"] // scale, v["end"] // scale))
        out.append("")
    missed = failures(results)
    out += ["## Targets missed", ""] + (["- " + m for m in missed] or ["None."]) + [""]
    return "\n".join(out)
