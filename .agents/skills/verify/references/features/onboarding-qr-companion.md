# Onboarding & Phone Companion

## What exists
- **First-run QR setup modal:** Opens automatically when no playlists are configured and displays a scannable QR code plus local LAN address. Cannot be dismissed until at least one playlist is added.
- **Phone Wi-Fi companion web app:** Mobile-optimized (`no-zoom`, SLATE-styled) web interface served over local Wi-Fi for submitting Xtream Codes or M3U playlists and exporting/restoring encrypted backups.
- **Playlist persistence:** Configured playlists persist reliably across app upgrades, reinstalls, and cold restarts so existing users never drop back into first-run onboarding.

## Entry points
- Cold start with 0 configured playlists (onboarding mode).
- `Settings → Playlists → Add Playlist` (add-playlist mode).
- `Settings → Backup → Show Wi-Fi Setup QR Code` (backup/restore mode).

## D-pad & runtime checks
- **Onboarding auto-transition:** Submitting a valid playlist over Wi-Fi dismisses the QR overlay automatically, starts catalog sync, and lands on `Home` with focus on content.
- **Dismissal rules:** With 0 playlists, `BACK` does not dismiss setup. With ≥1 playlist, `BACK` or `Close` dismisses the overlay and restores focus to `Settings`.
- **Context-appropriate copy & focus:** Onboarding/add-playlist shows playlist setup copy; backup mode shows backup/restore copy and opens with `Close` focused.
- **Companion web validation & backup:** Companion loads cleanly on mobile viewport without pinch-zoom; malformed credentials or URLs return clear inline validation errors; encrypted backup export → restore preserves playlists, profiles, favorites, and saved items.
- **Upgrade/reinstall persistence:** Reinstalling over a configured build boots directly to `Home`, not onboarding.

## What usually lies
- Opening the QR modal from Backup can display onboarding copy or leave focus behind the scrim — always test both entry points and verify D-pad stays inside the modal.
- Never log, print, or capture real playlist URLs or Xtream credentials in screenshots or verification reports.
