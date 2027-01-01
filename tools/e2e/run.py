#!/usr/bin/env python3
"""Run Slate's end-to-end flows on an emulator against the mock provider.

    tools/e2e/run.py                       # the flows affected by this branch's changes
    tools/e2e/run.py --all
    tools/e2e/run.py search settings       # named after .agents/skills/verify/references/features/

Only ever installs, clears or drives com.slate.tv.perf and com.slate.tv.benchmark. See README.md.
"""

import argparse
import datetime
import fcntl
import os
import re
import shutil
import socket
import subprocess
import sys
import time
import urllib.request

HERE = os.path.dirname(os.path.abspath(__file__))
ROOT = os.path.dirname(os.path.dirname(HERE))
APP, TEST = "com.slate.tv.perf", "com.slate.tv.benchmark"
RUNNER = TEST + "/androidx.test.runner.AndroidJUnitRunner"
DEVICE_OUT = "/sdcard/Android/media/" + TEST + "/e2e"
APKS = ("app/build/outputs/apk/benchmark/app-benchmark.apk",
        "benchmark/build/outputs/apk/benchmark/benchmark-benchmark.apk")

# Feature file name -> test class
FLOWS = {
    "onboarding-qr-companion": "OnboardingQrCompanionTest",
    "home-rail": "HomeRailTest",
    "live-tv-guide": "LiveTvGuideTest",
    "search": "SearchTest",
    "detail": "DetailTest",
    "profiles-kids-pin": "ProfilesKidsPinTest",
    "settings": "SettingsTest",
}

SCREENS = "app/src/main/java/com/slate/tv/ui/screens/"
# Files that belong to one feature. Anything else that can reach the app runs everything.
OWNED = [
    (r"app/src/main/java/com/slate/tv/ui/components/QrSetupOverlay\.kt|.*/LocalQrSetupServer\.kt", "onboarding-qr-companion"),
    (SCREENS + r"HomeScreen\.kt", "home-rail"),
    (SCREENS + r"(LiveTvScreen|GuideGrid|GuideWindow|LiveCategorySelection)\.kt", "live-tv-guide"),
    (SCREENS + r"Search(Screen|Remote)\.kt", "search"),
    (SCREENS + r"(DetailScreen|CastShelf|EpisodeMenu|PersonScreen|TitleFacts|TrailerPlayer)\.kt", "detail"),
    (SCREENS + r"(ProfilesScreen|PinDialog|KidsLiveEditorScreen)\.kt|.*/KidsAvatarArt\.kt", "profiles-kids-pin"),
    (SCREENS + r"SettingsScreen\.kt", "settings"),
] + [(r"benchmark/src/main/java/com/slate/tv/e2e/%s\.kt" % test, name) for name, test in FLOWS.items()]
# Cannot change the Android app
IGNORED = r".*\.md|slate-apple/.*|snapshot-builder/.*"


def affected(paths):
    """The features to run for these changed files, in FLOWS order."""
    found = set()
    for path in paths:
        if re.fullmatch(IGNORED, path):
            continue
        owners = [name for pattern, name in OWNED if re.fullmatch(pattern, path)]
        if not owners:
            return list(FLOWS)
        found.update(owners)
    return [name for name in FLOWS if name in found]


def git(*args):
    return subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=True).stdout.split("\n")


def changed_paths(base):
    """Committed, staged, unstaged and untracked changes since this branch left [base]."""
    fork = git("merge-base", base, "HEAD")[0]
    paths = git("diff", "--name-only", "--no-renames", fork) + git("ls-files", "--others", "--exclude-standard")
    return sorted({path for path in paths if path})


def sdk():
    for path in (os.environ.get("ANDROID_HOME"), "/opt/homebrew/share/android-commandlinetools",
                 os.path.expanduser("~/Library/Android/sdk")):
        if path and os.path.isdir(os.path.join(path, "platform-tools")):
            return path
    sys.exit("Android SDK not found; set ANDROID_HOME")


class Emulator:
    def __init__(self, serial):
        # A TV must never be touched: these flows clear the app they drive
        if not re.fullmatch(r"emulator-\d+", serial):
            sys.exit("refusing to run on %s: emulators only" % serial)
        self.serial = serial
        self.adb_path = os.path.join(sdk(), "platform-tools", "adb")

    def adb(self, *args, timeout=600):
        result = subprocess.run([self.adb_path, "-s", self.serial, *args], capture_output=True, text=True,
                                errors="replace", timeout=timeout)
        if result.returncode:
            sys.exit("adb %s failed: %s" % (" ".join(args[:3]), result.stderr.strip()[:500]))
        return result.stdout


def wait_until_free(emulator, minutes=15):
    """Android allows one UI automation at a time: another tool's session would crash the flows midway."""
    for attempt in range(minutes * 6):
        if "commands.am.Am instrument" not in emulator.adb("shell", "ps -A -o ARGS"):
            return
        if not attempt:
            print("waiting: something else is driving %s..." % emulator.serial, flush=True)
        time.sleep(10)
    sys.exit("%s is still being driven by something else" % emulator.serial)


def start_mock(out):
    """A mock of our own on a free port, so another run's catalogue or settings cannot leak in."""
    mock = os.path.join(ROOT, "tools", "mock-provider")
    if not os.path.isfile(os.path.join(mock, "media", "vod", "feature.mp4")):
        subprocess.run([sys.executable, os.path.join(mock, "gen_media.py")], check=True)
    with socket.socket() as probe:
        probe.bind(("127.0.0.1", 0))
        port = probe.getsockname()[1]
    log = open(os.path.join(out, "mock.log"), "w")
    process = subprocess.Popen([sys.executable, os.path.join(mock, "server.py"), "--demo", "--media",
                                os.path.join(mock, "media"), "--port", str(port)], stdout=log, stderr=log)
    for _ in range(100):
        time.sleep(0.2)
        try:
            urllib.request.urlopen("http://127.0.0.1:%d/_stats" % port, timeout=2).read()
            return process, port
        except OSError:
            if process.poll() is not None:
                break
    process.terminate()
    sys.exit("mock provider did not start; see %s" % log.name)


def build():
    env = dict(os.environ)
    env.setdefault("JAVA_HOME", "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home")
    # No catalogue: the demo one comes from the mock, so no seed file, key or download is needed
    subprocess.run(["./gradlew", "--no-watch-fs", "-q", "-Pslate.catalogue=none",
                    ":app:assembleBenchmark", ":benchmark:assembleBenchmark"], cwd=ROOT, env=env, check=True)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("features", nargs="*", help="any of: %s" % ", ".join(FLOWS))
    parser.add_argument("--all", action="store_true", help="every flow")
    parser.add_argument("--base", default="main", help="branch to diff against (default: main)")
    parser.add_argument("--serial", default=os.environ.get("ANDROID_SERIAL", "emulator-5554"))
    parser.add_argument("--no-build", action="store_true", help="install the APKs already built by this script")
    parser.add_argument("--list", action="store_true", help="print which flows would run, then stop")
    args = parser.parse_args()

    unknown = set(args.features) - set(FLOWS)
    if unknown:
        sys.exit("no flow for: %s" % ", ".join(sorted(unknown)))
    names = list(FLOWS) if args.all else args.features or affected(changed_paths(args.base))
    if args.list or not names:
        print("\n".join(names) if names else "no flow is affected by these changes")
        return
    # One heavy job at a time on machines that have the lock; it passes nested calls straight through
    if shutil.which("heavy") and not os.environ.get("HEAVY_HELD"):
        os.execvp("heavy", ["heavy", sys.executable, os.path.abspath(__file__), *sys.argv[1:]])

    emulator = Emulator(args.serial)
    # One run per emulator: two would clear each other's app
    lock = open("/tmp/slate-e2e-%s.lock" % args.serial, "w")
    try:
        fcntl.flock(lock, fcntl.LOCK_EX | fcntl.LOCK_NB)
    except BlockingIOError:
        print("waiting for another run on %s..." % args.serial, flush=True)
        fcntl.flock(lock, fcntl.LOCK_EX)

    out = os.path.join(ROOT, "build", "e2e", datetime.datetime.now().strftime("%Y%m%d-%H%M%S"))
    os.makedirs(out)
    if not args.no_build:
        build()
    wait_until_free(emulator)
    for apk in APKS:
        emulator.adb("install", "-r", os.path.join(ROOT, apk))

    print("running: %s" % ", ".join(names), flush=True)
    mock, port = start_mock(out)
    try:
        emulator.adb("logcat", "-c")
        emulator.adb("shell", "rm -rf %s; mkdir -p %s" % (DEVICE_OUT, DEVICE_OUT))
        classes = ",".join("com.slate.tv.e2e." + FLOWS[name] for name in names)
        output = emulator.adb("shell", "am instrument -w -e class %s -e mockUrl http://10.0.2.2:%d "
                              "-e additionalTestOutputDir %s %s" % (classes, port, DEVICE_OUT, RUNNER), timeout=3600)
        emulator.adb("pull", DEVICE_OUT + "/.", out)
        with open(os.path.join(out, "instrument.log"), "w") as handle:
            handle.write(output)
        with open(os.path.join(out, "logcat.log"), "w") as handle:
            handle.write(emulator.adb("logcat", "-d"))
    finally:
        mock.terminate()
        emulator.adb("shell", "am force-stop %s" % APP)

    print(output.strip())
    print("screenshots and logs: %s" % out)
    if not re.search(r"^OK \(\d+ tests?\)", output, re.M):
        sys.exit("FAILED")


if __name__ == "__main__":
    main()
