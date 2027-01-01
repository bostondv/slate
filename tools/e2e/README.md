# End-to-end flows

Remote-control tests that check focus and on-screen text, on an emulator against `tools/mock-provider`.

```bash
tools/e2e/run.py                      # flows affected by this branch's changes against main
tools/e2e/run.py --all
tools/e2e/run.py search settings      # by feature name
tools/e2e/run.py --list               # what would run
python3 -m unittest discover -s tools/e2e   # the runner's own tests
```

Needs a booted TV emulator (`tools/emu up tv`; `--serial` or `ANDROID_SERIAL`, default `emulator-5554`), JDK 17, ffmpeg and,
for the first build, the Android SDK. The runner builds `com.slate.tv.perf` with no catalogue, so no seed or
key is needed, starts its own mock provider with the demo titles, and clears that app before each flow. It
refuses any device that is not an emulator and never touches `com.slate.tv`. It waits for another run or UI
automation (`android layout`, say) to finish first; one that starts midway crashes the run, so run it again.

Screenshots, the mock's log and logcat go to `build/e2e/<time>/`. Look at the screenshots after a UI change;
nothing compares them and nobody has to approve them. A failed flow leaves a `…-FAILED-…png`.

| Feature (`.agents/skills/verify/references/features/`) | Checks |
| --- | --- |
| `onboarding-qr-companion` | First run: setup can't be dismissed, the phone form adds a playlist, Home takes focus |
| `home-rail` | Hero actions, moving through shelves and back, the sidebar |
| `live-tv-guide` | Channel list and side panel, the guide's header, watching a channel |
| `search` | Typing with the remote, opening a result and returning, recent searches |
| `detail` | A film plays and offers Resume, an episode plays from the season list |
| `profiles-kids-pin` | Set a PIN, make a Kids profile, what Kids hides, wrong and right PIN |
| `settings` | Sections, and a choice that survives a restart |

The flows are in `benchmark/src/main/java/com/slate/tv/e2e/`. A changed file runs only its own feature when
`OWNED` in `run.py` names it; shared and unrecognised changes run everything.
