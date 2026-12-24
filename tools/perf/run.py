#!/usr/bin/env python3
"""Run Slate's performance journeys on one device and write results.json and summary.md.

    tools/perf/run.sh <serial>                                  # everything, idle and during sync
    tools/perf/run.sh <serial> --journeys home_vertical --no-build
    tools/perf/run.sh <serial> --journeys startup,player_zap --iterations 3

Only ever installs, clears or drives com.slate.tv.perf and com.slate.tv.benchmark. See README.md.
"""

import argparse
import datetime
import glob
import hashlib
import json
import os
import re
import socket
import subprocess
import sys
import time
import urllib.request

import report

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APP, TEST, OWNER_APP = "com.slate.tv.perf", "com.slate.tv.benchmark", "com.slate.tv"
RECEIVER = APP + "/com.slate.tv.perf.PerfHookReceiver"
RUNNER = TEST + "/androidx.test.runner.AndroidJUnitRunner"
DEVICE_OUT = "/sdcard/Android/media/" + TEST
# Must differ from DEVICE_OUT: the library stages traces there and "moving" a file onto itself deletes it
DEVICE_RESULTS = DEVICE_OUT + "/results"
APKS = {
    APP: "app/build/outputs/apk/benchmark/app-benchmark.apk",
    TEST: "benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk",
}
JOURNEYS = ["home_vertical", "home_vertical_held", "home_horizontal", "home_horizontal_held", "detail",
            "screens", "live_list", "guide", "player_zap"]
# Foreground packages that mean nobody is using the TV
IDLE_PACKAGES = (APP, TEST, "com.google.android.apps.tv.launcherx", "com.google.android.apps.tv.dreamx",
                 "com.google.android.backdrop")


def sdk():
    for path in (os.environ.get("ANDROID_HOME"), "/opt/homebrew/share/android-commandlinetools",
                 os.path.expanduser("~/Library/Android/sdk")):
        if path and os.path.isdir(os.path.join(path, "platform-tools")):
            return path
    sys.exit("Android SDK not found; set ANDROID_HOME")


def forbidden_hosts():
    """TVs these runs must never touch, one address per line in the untracked .perf-forbidden-hosts."""
    try:
        with open(os.path.join(ROOT, ".perf-forbidden-hosts"), encoding="utf-8") as lines:
            return [line.strip() for line in lines if line.strip()]
    except FileNotFoundError:
        return []


class Device:
    def __init__(self, serial):
        if any(host in serial for host in forbidden_hosts()):
            sys.exit("refusing to run on %s" % serial)
        self.serial = serial
        self.adb_path = os.path.join(sdk(), "platform-tools", "adb")

    def adb(self, *args, timeout=900, check=True):
        result = subprocess.run([self.adb_path, "-s", self.serial, *args], capture_output=True, text=True,
                                errors="replace", timeout=timeout)
        if check and result.returncode:
            raise RuntimeError("adb %s failed: %s" % (" ".join(args[:4]), result.stderr.strip()[:500]))
        return result.stdout

    def shell(self, command, **kwargs):
        return self.adb("shell", command, **kwargs)

    def awake(self):
        return "mWakefulness=Awake" in self.shell("dumpsys power | grep mWakefulness= || true")

    def owner_app_stamp(self):
        match = re.search(r"lastUpdateTime=(.+)", self.shell("dumpsys package %s || true" % OWNER_APP))
        return match.group(1).strip() if match else "not installed"

    def foreground(self):
        match = re.search(r"topResumedActivity=.*? u\d+ ([\w.]+)/", self.shell(
            "dumpsys activity activities | grep topResumedActivity || true"))
        return match.group(1) if match else ""

    def require_unused(self):
        """Stops the run if the TV is on and someone appears to be using it."""
        if not self.awake():
            return
        front = self.foreground()
        busy = []
        if front != APP:
            if "state=PLAYING" in self.shell("dumpsys media_session || true"):
                busy.append("media is playing")
            # The Google TV home screen autoplays muted trailers of its own; that is not someone watching
            launcher = re.search(r"launcherx uid:(\d+)", self.shell("cmd package list packages -U launcherx || true"))
            own = "u/pid:%s/" % launcher.group(1) if launcher else None
            playing = self.shell("dumpsys audio | grep state:started | grep -v SoundPool || true").splitlines()
            if any(not (own and own in line and "mutedState:clientVolume" in line) for line in playing):
                busy.append("audio is playing")
        if front and front not in IDLE_PACKAGES:
            busy.append("%s is in front" % front)
        if busy:
            sys.exit("TV looks in use (%s). Not running; try again later." % ", ".join(busy))

    def hook(self, extras):
        output = self.shell("am broadcast -n %s %s" % (RECEIVER, extras))
        match = re.search(r'data="(.*)"', output, re.S)
        if not match:
            raise RuntimeError("perf hook did not answer: %s" % output.strip()[:300])
        return json.loads(match.group(1))

    def meminfo(self):
        return report.parse_meminfo(self.shell("dumpsys meminfo %s || true" % APP))


def lan_address(device):
    if device.serial.startswith("emulator-"):
        return "10.0.2.2"
    probe = socket.socket(socket.AF_INET, socket.SOCK_DGRAM)
    try:
        probe.connect((device.serial.split(":")[0], 9))
        return probe.getsockname()[0]
    finally:
        probe.close()


def start_mock(port, out):
    """Returns the server process, or None when one is already listening."""
    url = "http://127.0.0.1:%d/_stats" % port
    try:
        urllib.request.urlopen(url, timeout=2).read()
        return None
    except OSError:
        pass
    mock = os.path.join(ROOT, "tools", "mock-provider")
    if not os.path.isfile(os.path.join(mock, "media", "vod", "feature.mp4")):
        subprocess.run([sys.executable, os.path.join(mock, "gen_media.py")], check=True)
    log = open(os.path.join(out, "mock.log"), "w")
    process = subprocess.Popen([sys.executable, os.path.join(mock, "server.py"), "--port", str(port),
                                "--log", os.path.join(out, "connections.jsonl")], stdout=log, stderr=log)
    for _ in range(100):
        time.sleep(0.3)
        try:
            urllib.request.urlopen(url, timeout=2).read()
            return process
        except OSError:
            if process.poll() is not None:
                break
    sys.exit("mock provider did not start; see %s" % log.name)


def build_and_install(device, build):
    if build:
        env = dict(os.environ)
        env.setdefault("JAVA_HOME", "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home")
        subprocess.run(["./gradlew", "--no-watch-fs", "--no-daemon", "-q",
                        ":app:assembleBenchmark", ":benchmark:assembleBenchmark"], cwd=ROOT, env=env, check=True)
    aapt = sorted(glob.glob(os.path.join(sdk(), "build-tools", "*", "aapt2")))[-1]
    for package, path in APKS.items():
        apk = os.path.join(ROOT, path)
        found = subprocess.run([aapt, "dump", "packagename", apk], capture_output=True, text=True, check=True).stdout.strip()
        if found != package:
            sys.exit("%s has application id %s, expected %s" % (path, found, package))
        with open(apk, "rb") as handle:
            built = hashlib.md5(handle.read()).hexdigest()
        installed = device.shell("pm path %s | head -1 | cut -d: -f2 | xargs -r md5sum || true" % package).split()
        if installed[:1] == [built]:
            continue  # reinstalling would make the next launch re-sync for minutes
        print("install %s -> %s" % (found, device.serial))
        device.adb("install", "-r", apk)


def wait_for_sync(device, sample_every=2.0, timeout=900):
    """Polls until the sync ends, keeping the peak memory seen."""
    peak = {}
    time.sleep(3)
    end = time.time() + timeout
    while time.time() < end:
        status = device.hook("--es cmd status")
        for key, value in device.meminfo().items():
            peak[key] = max(value, peak.get(key, 0))
        if not status["syncing"] and status["stage"]:
            return status, peak
        time.sleep(sample_every)
    sys.exit("sync did not finish within %ds" % timeout)


def set_up(device, mock_url, fresh):
    """Loads the mock playlist if needed. Returns the first-sync measurement when one ran."""
    if fresh:
        device.shell("pm clear %s" % APP)
    status = device.hook("--es cmd status")
    if status["movies"] > 0 and status["lastSyncMs"] > 0:
        # Slate refreshes once after an update, as soon as nobody is using it. Do that now, not mid-run
        updated = re.search(r"lastUpdateTime=(.+)", device.shell("dumpsys package %s" % APP))
        installed = device.shell("date -d '%s' +%%s" % updated.group(1).strip()).strip() if updated else "0"
        if int(installed or 0) * 1000 > status["lastSyncMs"]:
            print("refreshing once after the install...")
            device.hook("--es cmd sync")
            time.sleep(2)
            wait_for_sync(device)
        return None
    print("first sync of the mock playlist...")
    device.hook("--es cmd setup --es mock %s" % mock_url)
    device.shell("am start -W -n %s/com.slate.tv.MainActivity" % APP)
    status, peak = wait_for_sync(device)
    if status["error"]:
        sys.exit("sync failed: %s" % status["error"])
    return sync_record(status, peak)


def sync_record(status, peak):
    return {"durationMs": status["syncDurationMs"], "stages": status["stages"], "peakMemoryKb": peak,
            "movies": status["movies"], "series": status["series"], "live": status["live"]}


def measure_resync(device):
    print("measuring a re-sync with cached data...")
    device.shell("am start -W -n %s/com.slate.tv.MainActivity" % APP)
    device.hook("--es cmd sync")
    status, peak = wait_for_sync(device)
    return sync_record(status, peak)


def measure_queries(device):
    print("timing data queries...")
    device.hook("--es cmd bench")
    for _ in range(120):
        time.sleep(2)
        bench = device.hook("--es cmd status")["bench"]
        if bench.get("done"):
            bench.pop("done")
            return bench
    raise RuntimeError("query timing did not finish")


def instrument(device, raw_dir, label, method, extras):
    device.require_unused()
    if not device.awake():
        device.shell("input keyevent KEYCODE_WAKEUP")
        time.sleep(3)
    device.shell("rm -rf %s/* 2>/dev/null || true; mkdir -p %s" % (DEVICE_OUT, DEVICE_RESULTS))
    arguments = " ".join("-e %s %s" % pair for pair in extras.items())
    started = time.time()
    print("-- %s" % label, flush=True)
    output = device.shell("am instrument -w -e class %s.%s %s -e additionalTestOutputDir %s %s" % (
        TEST, method, arguments, DEVICE_RESULTS, RUNNER), timeout=3600)
    with open(os.path.join(raw_dir, label + ".log"), "w") as handle:
        handle.write(output)
    ok = "OK (" in output and "FAILURES" not in output
    result = {"ok": ok, "seconds": round(time.time() - started)}
    if not ok:
        failure = re.search(r"(?:java\.\S+|Error)[^\n]*", output)
        result["error"] = failure.group(0)[:300] if failure else output.strip()[-300:]
        print("   FAILED: %s" % result["error"])
    folder = os.path.join(raw_dir, label)
    os.makedirs(folder, exist_ok=True)
    for source in (DEVICE_OUT, DEVICE_RESULTS):
        for name in device.shell("ls %s 2>/dev/null || true" % source).split():
            trace = name.endswith(".perfetto-trace") and "iter000" in name
            if name.endswith(".json") or name.endswith("-prof.txt") or trace:
                device.adb("pull", "%s/%s" % (source, name), os.path.join(folder, name))
    return result


def measure_startup(device, iterations, compilation):
    """Cold starts timed from the system's own "Displayed" and "Fully drawn" log lines.

    (StartupTimingMetric reads no metrics from this app's traces on the Streamer.)
    """
    device.require_unused()
    device.shell("input keyevent KEYCODE_WAKEUP")
    device.shell("am broadcast -a androidx.profileinstaller.action.INSTALL_PROFILE "
                 "-n %s/androidx.profileinstaller.ProfileInstallReceiver" % APP)
    mode = {"partial": "speed-profile", "full": "speed", "none": "verify"}[compilation]
    device.shell("cmd package compile -f -m %s %s" % (mode, APP))
    launched, drawn = [], []
    print("-- startup", flush=True)
    for _ in range(iterations):
        device.shell("am force-stop %s" % APP)
        device.shell("input keyevent KEYCODE_HOME")
        time.sleep(2)
        device.require_unused()
        device.adb("logcat", "-c", check=False)
        device.shell("am start -W -n %s/com.slate.tv.MainActivity" % APP)
        # "Fully drawn" waits for the shelves, which can take many seconds on a full catalogue
        for _ in range(40):
            time.sleep(1)
            log = device.adb("logcat", "-d", "-s", "ActivityTaskManager:I")
            if "Fully drawn %s/" % APP in log:
                break
        for label, values in (("Displayed", launched), ("Fully drawn", drawn)):
            match = re.search(r"%s %s/\S+.*?\+(?:(\d+)s)?(\d+)ms" % (label, re.escape(APP)), log)
            if match:
                values.append(int(match.group(1) or 0) * 1000 + int(match.group(2)))
    result = {"ok": len(launched) == len(drawn) == iterations}
    for key, values in (("timeToInitialDisplayMs", launched), ("timeToFullDisplayMs", drawn)):
        if values:
            result[key] = {"minimum": min(values), "median": round(report.percentile(values, 50)),
                           "maximum": max(values), "runs": values}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("serial")
    parser.add_argument("--journeys", default="all", help="comma list of startup,%s,soak" % ",".join(JOURNEYS))
    parser.add_argument("--iterations", type=int, default=5)
    parser.add_argument("--sync", choices=["idle", "sync", "both"], default="both")
    parser.add_argument("--compilation", choices=["partial", "none", "full"], default="partial")
    parser.add_argument("--soak-minutes", type=float, default=10)
    parser.add_argument("--out", help="default: build/perf/<timestamp>")
    parser.add_argument("--no-build", action="store_true", help="install the APKs already built")
    parser.add_argument("--fresh", action="store_true", help="clear the perf app and time a first sync")
    parser.add_argument("--port", type=int, default=8899)
    parser.add_argument("--data", action="store_true", help="also time a re-sync and the data queries")
    parser.add_argument("--report", help="also write the summary to this path")
    args = parser.parse_args()

    out = os.path.abspath(os.path.expanduser(
        args.out or os.path.join(ROOT, "build", "perf", datetime.datetime.now().strftime("%Y%m%d-%H%M%S"))))
    raw = os.path.join(out, "raw")
    os.makedirs(raw, exist_ok=True)
    names = ["startup"] + JOURNEYS + ["soak"] if args.journeys == "all" else args.journeys.split(",")
    unknown = set(names) - set(JOURNEYS) - {"startup", "soak"}
    if unknown:
        sys.exit("unknown journeys: %s" % ", ".join(sorted(unknown)))

    device = Device(args.serial)
    device.require_unused()
    owner_stamp = device.owner_app_stamp()
    was_asleep = not device.awake()
    results_path = os.path.join(out, "results.json")
    results = {"journeys": {}}
    if os.path.isfile(results_path):
        with open(results_path) as handle:
            results = json.load(handle)
    results.update({
        "device": {"serial": args.serial, "model": device.shell("getprop ro.product.model").strip(),
                   "sdk": device.shell("getprop ro.build.version.sdk").strip()},
        "commit": subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=ROOT, capture_output=True, text=True).stdout.strip(),
        "when": datetime.datetime.now().isoformat(timespec="seconds"),
        "compilation": args.compilation,
    })

    def save():
        with open(results_path, "w") as handle:
            json.dump(results, handle, indent=1)
        for path in filter(None, (os.path.join(out, "summary.md"), args.report)):
            with open(os.path.expanduser(path), "w") as handle:
                handle.write(report.markdown(results))

    mock = start_mock(args.port, out)
    try:
        build_and_install(device, not args.no_build)
        if was_asleep:
            device.shell("input keyevent KEYCODE_WAKEUP")
            time.sleep(3)
        first = set_up(device, "http://%s:%d" % (lan_address(device), args.port), args.fresh)
        if first:
            results["firstSync"] = first
        save()
        common = {"iterations": args.iterations, "compilation": args.compilation}

        def data():
            # A completed sync first: it also clears anything a killed launch-time sync left behind
            results["resync"] = measure_resync(device)
            results["queries"] = measure_queries(device)
            save()

        if (args.data or args.journeys == "all") and "startup" not in names:
            data()
        for name in names:
            if name == "startup":
                results["journeys"]["startup"] = measure_startup(device, args.iterations, args.compilation)
                save()
                if args.data or args.journeys == "all":
                    data()
            elif name != "soak":
                for syncing in ([False, True] if args.sync == "both" else [args.sync == "sync"]):
                    label = name + ("_sync" if syncing else "")
                    device.shell("am force-stop %s" % APP)
                    entry = instrument(device, raw, label, "SlateBenchmarks#journey",
                                       dict(common, journey=name, sync=str(syncing).lower()))
                    entry.update(report.journey(os.path.join(raw, label), label))
                    results["journeys"][label] = entry
                    save()
        if "soak" in names:
            device.shell("am force-stop %s" % APP)
            entry = instrument(device, raw, "soak", "SlateBenchmarks#soak", {"minutes": args.soak_minutes})
            results["soak"] = dict(entry, **report.soak(os.path.join(raw, "soak")))
            save()
        results["connections"] = json.load(urllib.request.urlopen("http://127.0.0.1:%d/_stats" % args.port, timeout=5))
        results["connections"].pop("events")
        save()
    finally:
        # Only our own test app is stopped; the TV goes back to sleep if that is how we found it
        device.shell("am force-stop %s" % APP, check=False)
        if was_asleep and device.foreground() in IDLE_PACKAGES + ("",):
            device.shell("input keyevent KEYCODE_SLEEP", check=False)
        if mock:
            mock.terminate()
        after = device.owner_app_stamp()
        print("%s lastUpdateTime: %s -> %s" % (OWNER_APP, owner_stamp, after))
        if after != owner_stamp:
            sys.exit("THE OWNER'S APP CHANGED. Investigate before running again.")
    print("results: %s" % out)


if __name__ == "__main__":
    main()
