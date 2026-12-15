# Video Player

## What exists
- Fullscreen `PlayerScreen` powered by Jetpack Media3 (`ExoPlayer` + Jellyfin FFmpeg software audio decoder) with LibVLC fallback toggle.
- **`PlayerOsd`:** Title/metadata, `VodSeekBar` progress scrubber, quick-seek (`-10s`/`+10s`), `Play Next` (series), `Ch-`/`Ch+` (live), `VLC`/`Media3` engine toggle, and `Sources` / `Audio` / `Subtitles` drawer triggers.
- **`PlayerDrawer`:** Side drawer for switching stream `Sources`, `Audio` tracks, and `Subtitles` (embedded tracks + live **`Search OpenSubtitles`** download & attach).
- **Overlays & hidden shortcuts:** `Up Next` series auto-play countdown, `PlaybackErrorOverlay` (retry / switch to VLC / exit), hidden-OSD VOD `DPAD_LEFT`/`RIGHT` quick-seek (clamping at `00:00`), `DPAD_DOWN` Audio drawer, `DPAD_UP`/`CENTER` OSD reveal, and Live `DPAD_UP`/`DOWN` channel zapping.

## Entry points
- VOD: Home Hero `Play`, Detail `Play`/`Resume`/Source pick, Episode card, `Continue Watching`, or Live TV `Start from Beginning in VOD`.
- Live TV: Home `On TV Right Now`, `Live TV` channel `Watch Fullscreen`, `Guide` cell, or `Library → Channels`.

## D-pad & runtime checks
- **Real playback & single-connection safety:** Confirm advancing frames & timecode on VOD Movie, VOD Series (`Play Next` advances S1E1 → S1E2), and Live TV (`DPAD_UP`/`DOWN` zapping with clean teardown in logcat).
- **Consistent `BACK` unwind (VOD & Live):** Drawer open → `BACK` closes drawer & restores focus to its exact OSD trigger; OSD visible → 1st `BACK` hides OSD; `Up Next` visible → `BACK` dismisses it; OSD hidden → `BACK` exits playback cleanly.
- **Drawer focus trap & OpenSubtitles:** With Audio/Subtitles/Sources drawer open, `DPAD_LEFT`/`RIGHT` stays strictly trapped inside the drawer (never toggles `VLC` behind scrim). Clicking `Search OpenSubtitles` populates results and moves focus to the first result (or Search button if 0 results), never dropping focus.
- **Hidden shortcuts & error/progress states:** Hidden `DPAD_LEFT` near `00:02` clamps cleanly to `00:00`; VOD exit saves resume position to `Continue Watching`; `PlaybackErrorOverlay` (on bad/unreachable stream) allows retrying or switching to VLC without focus trap.
- **OSD polish:** `"1 track"` / `"1 result"` singular; `VodSeekBar` stays at `0%` when duration is `--:--`; seek toast never overlaps `Buffering…`.

## What usually lies
- Transitioning `isSearchingSubtitles` from `true` → `false` or closing a drawer unmounts the focused node — always verify with `android layout` + `DPAD_DOWN`.
- Always check logcat for clean `ExoPlayerImpl: Release` / LibVLC release when zapping live channels or switching engines.
