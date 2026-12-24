# Performance runs

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
(cd tools/mock-provider && python3 gen_media.py)            # once
tools/perf/run.sh <serial>                                  # everything, idle and during sync (over an hour)
tools/perf/run.sh <serial> --journeys home_vertical --sync idle --iterations 1 --no-build
python3 tools/perf/compare.py before/results.json after/results.json
```

The runner builds the `benchmark` variant (`com.slate.tv.perf`) and the `:benchmark` test APK, starts the
mock provider, points the app at it through a broadcast hook, and writes `results.json`, `summary.md`,
logs and the first iteration's Perfetto trace to `--out` (default `build/perf/<timestamp>`).

It never installs, clears or drives any other package, refuses to run while something is playing, and
leaves `com.slate.tv.perf` installed. The first launch after installing a changed APK re-syncs the whole
catalogue, which takes several minutes on a TV; unchanged APKs are not reinstalled.

| Option | Effect |
| --- | --- |
| `--journeys` | `startup`, `home_vertical`, `home_vertical_held`, `home_horizontal`, `home_horizontal_held`, `detail`, `screens`, `live_list`, `guide`, `player_zap`, `soak` |
| `--sync idle\|sync\|both` | measure with the catalogue at rest, during a re-sync, or both |
| `--data` | also time a re-sync and the main repository queries |
| `--fresh` | clear the test app and time a first sync |
| `--compilation partial\|none\|full` | `partial` is what users get: the baseline profile if the APK has one |
| `--report PATH` | also write the summary there |

Targets (from `ARCHITECTURE.md`) are in `report.py`.

## Baseline profile

`SlateBenchmarks` contains `BaselineProfileGenerator`. With the test APKs installed and the app set up:

```bash
adb -s <serial> shell am instrument -w -e class com.slate.tv.benchmark.BaselineProfileGenerator \
  -e additionalTestOutputDir /sdcard/Android/media/com.slate.tv.benchmark/results \
  com.slate.tv.benchmark/androidx.test.runner.AndroidJUnitRunner
```

`app/src/main/baseline-prof.txt` opens with patterns that cover all of Slate, so new and changed Slate code needs
no new recording. To refresh the library part, pull the `*-baseline-prof.txt` it writes, drop the lines that name
`com/slate/tv`, and put the rest under the patterns.
