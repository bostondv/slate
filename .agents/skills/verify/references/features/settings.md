# Settings

## What exists
- Section names down the left (`Sources`, `Playback`, `Subtitles and audio`, `Live TV`, `Recording`, `Profiles and Kids`, `Backup`, `About`; `Account and TVs` shows only when the account server offers Premium or this TV is linked), that section's rows on the right with current value, and one line of help for the focused row.
- **Recording (DVR):** `Storage location` (TV internal storage, plugged-in USB/SD volumes, and configured SMB LAN share with free space / estimated hours), `Network folder (SMB)` (opens local Wi-Fi phone QR setup on the `Network Folder` tab to test & save SMB host/share/folder/credentials), `Start early` / `End late` padding, `Provider connections` (1 safe default / 2 / 3), and `Auto-delete oldest watched`.
- Play builds have no `Recording` section (see [navigation-shell.md](navigation-shell.md)).
- A row with options opens a choice list in place (check on the current one). A playlist row opens `Update now`, `Turn off`/`Turn on`, `Move up`/`Move down`, `Remove` (confirm panel); the server address is masked.

- **Account and TVs:** signed out: `Get Premium` (direct builds when Premium is available, not in Kids mode) and `Link this TV` (plus a note if this TV was removed from the account page). Linking: full-screen QR, typed address, code and check number; `Back` or `Cancel` cancels. Linked: email hint, `Plan` (`Free · Upgrade` opens the Premium buy screen on direct builds), `Sync now` (opens Premium when paused on Free in direct builds), TV list, `Add another TV` (opens Premium when on Free at TV limit in direct builds; otherwise QR only, never text), `Rename this TV` (room names), `Unlink this TV` (confirm). `Rename this TV` opens on five suggested names with the keyboard closed; `UP` goes to the name to type any other. A link that fails after the phone approved it gives its place on the account back.
- **Sources at limit:** when on Free at the source limit (1 source across all types) in direct builds, `Add a source` stays visible with detail `Premium` and opens the Premium buy screen (`MULTIPLE_PLAYLISTS` copy).
- **Premium buy screen & phone QR checkout** (direct builds only, never shown in Kids mode or `-Pslate.store=play`): full-screen overlay with top RGB bar, two-column plan selector (Yearly pre-focused with trial note, Monthly, Lifetime launch offer, plus `"Already have Premium? Link this TV"` when signed out). Selecting a plan opens the phone QR step (`FINISH ON YOUR PHONE` with `240dp` QR, short URL, 3 numbered instructions, manual code + check number when unlinked, and live spinner polling `/v1/me` every ~4s). Once Premium activates, the screen flips immediately to `"YOU'RE ON SLATE PREMIUM"` with `Done`.
- **Play build buy screen** (`-Pslate.store=play`): Premium entry points appear only once Google Play returns plans and the server says `play_billing`, never in Kids mode. Plans show Google Play's prices. Not linked: choosing a plan shows `LINK THIS TV FIRST` with the link QR, then Google Play's purchase screen opens. Linked: choosing a plan opens Google Play's purchase screen at once, and `Restore purchases` sits under the plans with a line saying what happened (pending, another account, nothing found). On a device or emulator without Google Play billing nothing Premium is offered.
- **Limit prompts** (bottom panel, never over playback): another TV active offers `Use it on this TV`, `Get Premium` (direct builds only), and `Not now`; playlist limit offers `Get Premium` (primary on direct builds) alongside `OK`.
- **Playback** also holds `Still watching?` (On/Off) and, only on a display with several refresh rates, `Match frame rate` (Off/On). **Subtitles and audio** holds `Subtitle size` (Small, Medium, Large, Extra large) and `Subtitle style` (Standard, White outline, White on black, Yellow outline) with a sample line under the rows drawn by the player's own subtitle view.
- **About:** `Details and artwork from` names the catalogue source with its required credit (`TheTVDB`, or `TMDB` with `-Pslate.catalogue=tmdb`; no row with `none`). TheTVDB builds also show `Ratings from` with the credit for TVmaze (series ratings and episode dates) and Wikidata. Direct builds show `Update available` with where to get it; nothing is downloaded. Store builds never do.
- Verify accounts with a debug build and `-Pslate.cloud=staging`.

## Entry points
- Sidebar bottom `Settings` button (PIN-gated when a Kids profile is active and a guardian PIN exists).

## D-pad & runtime checks
- **Sections:** focusing a section on the left shows its rows; `DPAD_LEFT` from the rows returns to that section; `BACK` closes a choice list back onto its row.
- **Playlists sync:** `Update now` / `Update all now` progress shows bottom-left without stealing focus.
- **Persistence & effect:** every choice (audio, subtitles, player, audio output, loudness, source language, channel change delay, still watching, frame rate, subtitle size and style) persists across restarts and takes effect on the next playback.
- **Backup:** `Back up or restore` opens the QR screen with `Close` focused and dismisses back.

## What usually lies
- Playback preference toggles can update UI state without propagating to the active playback engine — verify changed settings on actual playback, not just in Settings.
- Never expose real playlist URLs or Xtream credentials in logs or screenshots.
- **Plan changes:** after paying, `Plan` shows Premium at the next sync, not the next day. A playlist that never loaded doesn't count toward the Free limit. Closing a limit message returns focus to where it was.
- **Live TV → Channel groups:** `New group` (name screen, then the channel picker), then the profile's own groups (`Add or remove channels`, `Rename`, `Move up`/`Move down`, `Delete` with confirm), then `From your playlists`, where groups are checked on and off and the list stays open; `BACK` returns to the row it came from. Hidden groups leave Live TV, the guide, Home, Search and channel up/down for that profile; favorite channels and own groups still show theirs. Not shown for Kids.
- **Channel picker:** `In this group` and the playlist's groups (hidden ones too, adult never) on the left, checkable channels on the right. A group holds 250 channels.
