# Settings

## What exists
- Top sub-nav tabs: `Playlists`, `Playback`, `Backup`, and `About`.
- **`Playlists`:** `Add Playlist` (Wi-Fi QR), `Sync All Playlists`, per-playlist `Sync Now` and source management, sync status/error display, and empty state.
- **`Playback`:** Preferred Audio Language (`EN`, `ES`, `FR`, `DE`), Default Subtitle Language (`OFF`, `EN`, `ES`, `FR`, `DE`), FFmpeg software audio decode toggle (AC-3/E-AC-3/DTS/TrueHD), default player / LibVLC fallback preference, and Live TV channel zap debounce delay.
- **`Backup`:** Active profile summary + `Open Profiles & Kids Mode` shortcut, read-only `LOCAL ADDRESS` info chip, and `Show Wi-Fi Setup QR Code` (backup/restore mode).
- **`About`:** App version and build information.

## Entry points
- Sidebar bottom `Settings` button (PIN-gated when a Kids profile is active and a guardian PIN exists).

## D-pad & runtime checks
- **Sub-nav active-tab entry:** From content inside `Playback`, `Backup`, or `About`, `DPAD_UP` focuses the active tab (confirm with `DPAD_CENTER` that it stays on that tab).
- **Playlists sync:** Triggering `Sync Now` or `Sync All Playlists` updates progress non-blockingly without stealing D-pad focus.
- **Playback preference persistence & effect:** Language chips use consistent uppercase labels across Audio and Subtitles; all playback toggles (audio/sub language, FFmpeg decode, VLC fallback, zap debounce) persist across tab switches and cold restarts and take effect on subsequent playback.
- **Backup controls:** `LOCAL ADDRESS` renders as non-interactive informational text; `Open Profiles & Kids Mode` opens Profiles; `Show Wi-Fi Setup QR Code` opens the backup QR modal with `Close` focused and dismisses cleanly back to Backup.

## What usually lies
- Playback preference toggles can update UI state without propagating to the active playback engine — verify changed settings on actual playback, not just in Settings.
- Never expose real playlist URLs or Xtream credentials in logs or screenshots.
