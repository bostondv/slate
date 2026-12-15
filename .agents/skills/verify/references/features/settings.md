# Settings

## What exists
- Top `SubNavBar` tabs: `Playlists`, `Playback`, `Backup`, `About`.
- **`Playlists`:** `Add Playlist` (Wi-Fi QR), `Sync All Playlists`, per-playlist `Sync Now` & active/manage controls, debug-only `Load Local .env Dev Playlist`, `Last sync error` surface, and empty state.
- **`Playback`:** Preferred Audio Language (`EN`, `ES`, `FR`, `DE`), Default Subtitle Language (`OFF`, `EN`, `ES`, `FR`, `DE`), **FFmpeg software audio decode** toggle (AC-3/E-AC-3/DTS/TrueHD), **Default player / LibVLC fallback** setting, and **Live TV channel zap debounce delay**.
- **`Backup`:** Active profile summary + `Open Profiles & Kids Mode` CTA, read-only `LOCAL ADDRESS` info chip, and `Show Wi-Fi Setup QR Code` (opens `QrSetupOverlay` in backup mode).
- **`About`:** App version and build metadata.

## Entry points
- Sidebar bottom `Settings` button (requires Parental PIN when Kids profile is active and a guardian PIN exists).

## D-pad & runtime checks
- **SubNav `DPAD_UP`:** From content inside `Playback`, `Backup`, or `About`, `DPAD_UP` focuses the currently active tab (never jumps left to `Playlists`).
- **Playlists actions:** Trigger per-playlist `Sync Now` or `Sync All Playlists` — sync status updates non-blockingly without stealing focus.
- **Playback preferences:** Audio and Subtitle language chips use consistent uppercase labels (`EN`, `ES`, `FR`, `DE`), FFmpeg decode, VLC fallback, and zap debounce toggles persist across tab switches and cold restarts, and take effect in `PlayerScreen`.
- **Backup tab:** `LOCAL ADDRESS` is styled as read-only (non-interactive); `Open Profiles & Kids Mode` opens `ProfilesScreen`; `Show Wi-Fi Setup QR Code` opens backup-mode QR modal with focus on `Close`.

## What usually lies
- Settings changed in `Playback` must propagate immediately via `playerManager.updateSettings(playbackSettings)` in `SlateRootApp` — verify on next playback, not just in UI state.
- Never log or screenshot raw Xtream URLs or credentials from `Playlists`.
