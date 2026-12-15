# Video Player

## What exists
- Fullscreen `PlayerScreen` backed by Media3 (`ExoPlayer` + Jellyfin FFmpeg) with LibVLC fallback toggle.
- `PlayerOsd`: title/metadata, scrubber (`VodSeekBar`), quick-seek (`-10s`/`+10s`), `Play Next` (series), `Ch-`/`Ch+` (live), `VLC`/`Media3` toggle, and `Sources` / `Audio` / `Subtitles` drawer triggers.
- `PlayerDrawer`: side drawer for Sources, Audio tracks, and Subtitles + `Search OpenSubtitles`.

## Entry points
- VOD: Hero `Play`, Detail `Play`/`Resume`, or Episode card.
- Live TV: `On TV Right Now`, `Live TV` channel `Watch Fullscreen`, or `Guide` cell.

## D-pad & runtime checks
- **Real playback & single-connection safety:** Confirm real video frames + advancing timecode on VOD Movie, VOD Series (`Play Next`), and Live TV (`DPAD_UP`/`DOWN` zapping with clean teardown in logcat).
- **Consistent `BACK` unwind (VOD & Live):** Drawer open → `BACK` closes drawer & restores focus to its OSD trigger; OSD visible → 1st `BACK` hides OSD; OSD hidden → `BACK` exits playback cleanly.
- **Drawer focus trap:** With Audio or Subtitles drawer open, `DPAD_LEFT`/`RIGHT` stays strictly inside the drawer (cannot toggle `VLC` or OSD controls behind the scrim).
- **OpenSubtitles focus continuity:** Click `Search OpenSubtitles` → once results populate (or 0 results), focus lands on the first result (or Search button), never lost.
- **OSD polish:** `"1 track"` / `"1 result"` singular; scrubber stays at `0%` when duration is `--:--`; seek toast never overlaps `Buffering…`.

## What usually lies
- Opening/closing `PlayerDrawer` or transitioning `isSearchingSubtitles` from `true` → `false` can unmount the focused node and drop D-pad focus completely; verify with `android layout` + `DPAD_DOWN`.
- Emulator 4K HEVC streams auto-fallback to LibVLC (expected); verify Media3 ↔ VLC toggle cleanly tears down the prior engine.
