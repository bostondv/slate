# Video Player

## What exists
- Fullscreen playback for VOD Movies, VOD Series, and Live TV powered by Media3 (with FFmpeg software audio decode) and seamless LibVLC fallback switching.
- **On-screen display (OSD):** Title/metadata, progress scrubber (`VodSeekBar`), quick-seek (`-10s`/`+10s`), `Play Next` (series), `Ch-`/`Ch+` (live), `VLC`/`Media3` engine toggle, and `Sources` / `Audio` / `Subtitles` drawers.
- **Side drawers:** Switch stream sources, audio tracks, and subtitles (embedded tracks plus live `Search OpenSubtitles` download and attach).
- **Overlays, shortcuts & lifecycle:** `Up Next` episode countdown, `PlaybackErrorOverlay` (retry / switch engine / exit), hidden-OSD quick-seek (`DPAD_LEFT`/`RIGHT` clamping at `00:00`), `MEDIA_PLAY_PAUSE` & `DPAD_CENTER` pause/play, OSD auto-hide timeout, wake-lock kept active while playing, and Live `DPAD_UP`/`DOWN` channel zapping.

## Entry points
- VOD: Hero `Play`, `Continue Watching` (direct resume), Detail `Play`/`Resume`/Source pick, Episode card, or Live TV `Start from Beginning in VOD`.
- Live TV: `On TV Right Now`, `Live TV` channel `Watch Fullscreen`, `Guide` cell, or `Library → Channels`.

## D-pad & runtime checks
- **Real playback & single-connection teardown:** Confirm advancing video frames, audio/video continuity, and timecode progress on Movie, Series (`Play Next` advances to next episode), and Live TV (`DPAD_UP`/`DOWN` zapping tears down the previous stream before opening the next).
- **Consistent `BACK` unwind (VOD & Live):** Drawer open → `BACK` closes drawer and restores focus to its OSD trigger; OSD visible → 1st `BACK` hides OSD; `Up Next` visible → `BACK` dismisses it; OSD hidden → `BACK` exits playback cleanly.
- **Drawer trap & OpenSubtitles continuity:** With any drawer open, `DPAD_LEFT`/`RIGHT` stays strictly trapped inside the drawer (never triggers OSD controls behind it). Completing `Search OpenSubtitles` moves focus to the first result (or back to the search button on 0 results/error), never dropping focus.
- **Remote controls & error recovery:** `MEDIA_PLAY_PAUSE` pauses/resumes; hidden quick-seek clamps cleanly at `00:00`; OSD auto-hides during uninterrupted playback; unreachable/failing streams surface `PlaybackErrorOverlay` with working Retry / VLC fallback / Exit and zero focus traps.
- **OSD polish & progress:** Singular/plural track and result counts (`1 track`, `1 result`), scrubber remains at `0%` while duration is unknown, seek feedback never overlaps buffering status, and VOD exit persists resume timestamp.

## What usually lies
- Async state changes inside drawers (such as OpenSubtitles search finishing) frequently unmount the focused control and leave D-pad focus dead — always verify with `android layout` + `DPAD_DOWN`.
- Single-connection IPTV providers stall if the prior player instance isn't fully released before opening the next channel — verify clean release in logcat on zaps and engine switches.
