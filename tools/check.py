#!/usr/bin/env python3
"""Run the required checks (AGENTS.md), unless they already passed on exactly these inputs.

    tools/check.py            # run, or report the earlier pass
    tools/check.py --force    # run regardless

The inputs are every tracked and untracked file except Markdown (CHANGELOG.md counts: it sets the version),
the ignored files the build reads, the JDK, the SDK and the build's environment variables.
Passes are recorded in the git directory, so all worktrees of this clone share them.
"""

import hashlib
import os
import shutil
import subprocess
import sys
import time
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
JDK = "/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home"
COMMANDS = [
    (["./gradlew", "--no-watch-fs", "slateLint", ":app:lintDebug", ":app:compileDebugKotlin",
      ":app:testDebugUnitTest", ":slate-core:jvmTest"], "."),
    (["python3", "-m", "unittest"], "snapshot-builder"),
]
# Ignored by git but read by the build
IGNORED_INPUTS = ["local.properties", ".env", "../.env", "app/src/main/assets/*.gz"]
ENV = ("XTREME_", "TMDB_", "TVDB_", "SNAPSHOT_URL", "ANDROID_HOME", "ANDROID_SDK_ROOT", "SLATE_", "ORG_GRADLE_PROJECT_",
       "GRADLE_OPTS")


def git(root, *args):
    return subprocess.run(["git", *args], cwd=root, capture_output=True, text=True, check=True).stdout


def fingerprint(root, environ):
    digest = hashlib.sha256()

    def add(name, value):
        digest.update(b"%d:%s%d:%s" % (len(name), name.encode(), len(value), value))

    listed = git(root, "ls-files", "-z", "--cached", "--others", "--exclude-standard").split("\0")
    names = {n for n in listed if n and (not n.endswith(".md") or n == "CHANGELOG.md")}
    extra = [root / n for pattern in IGNORED_INPUTS
             for n in ([pattern] if "*" not in pattern else [str(p.relative_to(root)) for p in root.glob(pattern)])]
    extra += [Path.home() / ".gradle/gradle.properties", Path(environ.get("JAVA_HOME", JDK)) / "release"]
    for path in sorted(root / n for n in names) + extra:
        name = os.path.relpath(path, root)
        if path.is_file():
            add(name, b"%o " % (path.stat().st_mode & 0o111) + hashlib.sha256(path.read_bytes()).digest())
        else:
            add(name, b"absent")
    add("JAVA_HOME", environ.get("JAVA_HOME", JDK).encode())
    for key in sorted(k for k in environ if k.startswith(ENV)):
        add(key, environ[key].encode())
    return digest.hexdigest()


def main(argv):
    if argv not in ([], ["--force"]):
        sys.exit(__doc__)
    env = dict(os.environ)
    env.setdefault("JAVA_HOME", JDK)
    passes = Path(ROOT, git(ROOT, "rev-parse", "--git-common-dir").strip()) / "slate-checks"
    before = fingerprint(ROOT, env)
    stamp = passes / before
    listing = "\n".join("  %s%s" % ("" if cwd == "." else "(%s) " % cwd, " ".join(cmd)) for cmd, cwd in COMMANDS)
    if stamp.is_file() and not argv:
        print("SKIPPED: these inputs already passed at %s:\n%s\n--force runs them again." % (stamp.read_text(), listing))
        return 0
    wrapper = ["heavy"] if shutil.which("heavy") else []
    for cmd, cwd in COMMANDS:
        code = subprocess.run(wrapper + cmd, cwd=ROOT / cwd, env=env).returncode
        if code:
            print("FAILED (%d): %s" % (code, " ".join(cmd)))
            return code
    if fingerprint(ROOT, env) == before:
        passes.mkdir(exist_ok=True)
        stamp.write_text(time.strftime("%Y-%m-%d %H:%M"))
    else:
        print("Not recorded: files changed while the checks ran.")
    print("PASSED:\n%s" % listing)
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
