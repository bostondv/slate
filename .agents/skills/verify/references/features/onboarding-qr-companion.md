# Onboarding & Phone Companion

## What exists
- The address ends in a six-character code, new each time the server starts.
- **First-run QR setup modal:** Opens automatically when no playlists are configured and displays a scannable QR code plus local LAN address ending in a 6-character code that changes each time the screen opens. Cannot be dismissed until at least one playlist is added. Under the title, onboarding and add-playlist say "Slate is a player. It comes with no channels, playlists or content."
- **Phone Wi-Fi companion web app:** Mobile-optimized (`no-zoom`, SLATE-styled) web interface served over local Wi-Fi for submitting Xtream Codes, M3U, or MAC Portal (Stalker) playlists and exporting/restoring encrypted backups. Personal sources (Plex, Jellyfin, Emby, Shared Folder (SMB)) get their own tabs, in that order ahead of Xtream, only when this build has an adapter for them (Plex: server address and `X-Plex-Token`; a bare address gets port 32400). `tools/mock-provider/server.py --plex` stands in for a server (token `mock`). Jellyfin: server address (a bare address gets port 8096), then username and password, or leave the username empty and the phone shows a Quick Connect code while the TV waits for approval; `server.py --jellyfin` stands in (`mock`/`mock`, Quick Connect approves itself). Emby: server address (a bare address gets port 8096), username and password (may be empty), no Quick Connect; `server.py --emby` stands in (`mock`/`mock`). Shared Folder (SMB): address (may carry a port) and share name, optional username and password (empty username signs in as guest), optional Movies and Series folders (both empty reads the whole share). `Test Connection` reports the result on the phone without saving. `smbserver.py Media <dir> -smb2support -ip 127.0.0.1 -port 4455` (from `pip install impacket`) stands in (the emulator reaches it at `10.0.2.2:4455`). The `Network Folder` tab is the recording folder, not the SMB source.
- **Playlist persistence:** Configured playlists persist reliably across app upgrades, reinstalls, and cold restarts so existing users never drop back into first-run onboarding.

## Entry points
- Cold start with 0 configured playlists (onboarding mode).
- `Settings → Sources → Add a source` (add-playlist mode).
- `Settings → Backup → Show Wi-Fi Setup QR Code` (backup/restore mode).

## D-pad & runtime checks
- **Server lifetime and access:** The server answers only while the setup/backup overlay is open and the app is in front. Without the code every path but `/status` returns nothing.
- **Scripted setup (debug builds):** `adb shell am broadcast -a com.slate.tv.SETUP_SERVER -n com.slate.tv/.debug.SetupHookReceiver --es code testcode`, then POST to `http://127.0.0.1:8765/testcode/setup` over `adb forward`.
- **Onboarding auto-transition:** Submitting a valid playlist over Wi-Fi dismisses the QR overlay automatically, starts catalog sync, and lands on `Home` with focus on content.
- **Dismissal rules:** With 0 playlists, `BACK` does not dismiss setup. With ≥1 playlist, `BACK` or `Close` dismisses the overlay and restores focus to `Settings`.
- **Context-appropriate copy & focus:** Onboarding/add-playlist shows playlist setup copy; backup mode shows backup/restore copy and opens with `Close` focused.
- **Companion web validation & backup:** Companion loads cleanly on mobile viewport without pinch-zoom; malformed credentials or URLs return clear inline validation errors; encrypted backup export → restore preserves playlists, profiles, favorites, and saved items.
- **Upgrade/reinstall persistence:** Reinstalling over a configured build boots directly to `Home`, not onboarding.

## What usually lies
- Opening the QR modal from Backup can display onboarding copy or leave focus behind the scrim — always test both entry points and verify D-pad stays inside the modal.
- Never log, print, or capture real playlist URLs or Xtream credentials in screenshots or verification reports.
- **Joining an account:** a TV without a playlist shows `I have an account` when the server says Premium is on sale. It opens the link screen; once approved, the account's playlist arrives and setup closes. Back returns to setup.
- **Correcting a mistake:** sending new details for the same server or username replaces a playlist whose first load failed. A playlist that has worked, or is still loading, is never replaced.
