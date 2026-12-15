# Onboarding & Phone Companion

## What exists
- **First-run QR setup (`QrSetupOverlay`):** Shown automatically when 0 playlists exist (non-dismissible via `BACK` until a playlist is added); displays QR code + local IP/port URL.
- **Phone Wi-Fi Companion (`LocalQrSetupServer`):** Embedded HTTP server serving a mobile-optimized (`no-zoom`, SLATE design) web form for adding Xtream Codes or M3U playlists, plus encrypted backup export/restore (`EncryptedBackupCodec`).
- **Playlist mirror persistence:** Synchronous `SharedPreferences` playlist mirror auto-restores configured playlists across app reinstalls or DB wipes.

## Entry points
- Cold start with 0 configured playlists (onboarding mode).
- `Settings → Playlists → Add Playlist` (playlist mode).
- `Settings → Backup → Show Wi-Fi Setup QR Code` (backup mode).

## D-pad & runtime checks
- **Onboarding auto-dismiss:** Submitting a valid playlist to `LocalQrSetupServer` (or `Load Local .env Dev Playlist` in debug) automatically dismisses `QrSetupOverlay`, starts catalog sync, and lands on `Home`.
- **Dismissal gating:** With 0 playlists, `BACK` does NOT dismiss `QrSetupOverlay`. With ≥1 playlist, `BACK` or `Close` dismisses cleanly and restores focus to `Settings`.
- **Mode copy & focus:** Backup mode shows `Backup & Restore Over Wi-Fi` copy and focuses `Close` on open; onboarding mode shows `Connect Your Playlist`.
- **Companion HTTP & backup round-trip:** `GET /` returns SLATE mobile HTML (`viewport` no-zoom); invalid Xtream/M3U submissions return clear validation errors; encrypted backup export → restore preserves profiles, favorites, saved items, and playlists.
- **Persistence across reinstall:** `adb install -r` + cold launch with existing playlist goes straight to `Home`, never to QR setup.

## What usually lies
- Opening `QrSetupOverlay` from `Backup` can accidentally show onboarding copy or leave focus behind the scrim unless `isBackupMode` and topmost `trapFocus()` are wired.
- Never print, log, or screenshot real Xtream credentials or playlist URLs from `.env` or the companion form.
