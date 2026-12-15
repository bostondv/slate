# Settings & Wi-Fi QR

## What exists
- Top `SubNavBar` tabs: `Playlists`, `Playback`, `Backup`, `About`.
- `Playlists`: configured Xtream/M3U playlists, per-playlist `Sync Now`, `Sync All Playlists`, and `Add Playlist` (Wi-Fi QR).
- `Playback`: decoder/engine toggles, Audio Language (`EN`, `ES`, `FR`, `DE`), Subtitle Language (`EN`, `ES`, `FR`, `DE`, `OFF`).
- `Backup`: local backup address info chip + `Show Wi-Fi Setup QR Code` modal (`QrSetupOverlay` in backup mode).

## Entry points
- Sidebar bottom `Settings` button (prompts for Parental PIN if Kids profile is active).
- Cold start with zero playlists (opens `QrSetupOverlay` in onboarding mode).

## D-pad & runtime checks
- **SubNav `DPAD_UP`:** From content inside `Playback`, `Backup`, or `About`, `DPAD_UP` lands on the active tab (never jumps left to `Playlists`).
- **Playback consistency:** Audio and Subtitle language chips use consistent uppercase labels (`EN`, `ES`, `FR`, `DE`) and persist across tab switches.
- **Backup QR modal:** Backup URL is styled as a read-only info chip (not a button). Clicking `Show Wi-Fi Setup QR Code` opens `QrSetupOverlay` with backup copy (`Backup & Restore Over Wi-Fi`) and initial focus on `Close`; `BACK` or `Close` returns focus cleanly to Backup.
- **Playlist persistence:** Existing playlists survive app reinstall / cold start via the `SharedPreferences` mirror without dropping into QR setup.

## What usually lies
- Opening `QrSetupOverlay` from `Backup` can accidentally show onboarding `Connect Your Playlist` copy or leave focus behind the modal unless `isBackupMode` and topmost `trapFocus()` are wired.
- Never print or screenshot raw Xtream credentials or playlist URLs from `.env` or Settings into logs or commits.
