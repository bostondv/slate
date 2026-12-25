# Settings

## What exists
- Section names down the left (`Playlists`, `Playback`, `Subtitles and audio`, `Live TV`, `Profiles and Kids`, `Backup`, `About`; `Account and TVs` shows only when the account server offers Premium or this TV is linked), that section's rows on the right with current value, and one line of help for the focused row.
- A row with options opens a choice list in place (check on the current one). A playlist row opens `Update now`, `Turn off`/`Turn on`, `Move up`/`Move down`, `Remove` (confirm panel); the server address is masked.

- **Account and TVs:** signed out: `Link this TV` (plus a note if this TV was removed from the account page). Linking: full-screen QR, typed address, code and check number; `Back` or `Cancel` cancels. Linked: email hint, plan, `Sync now`, TV list, `Add another TV` (QR only, never text), `Rename this TV` (room names), `Unlink this TV` (confirm). `Rename this TV` opens on five suggested names with the keyboard closed; `UP` goes to the name to type any other. A link that fails after the phone approved it gives its place on the account back.
- **Limit prompts** (bottom panel, never over playback): another TV active offers `Use it on this TV` / `Not now`; playlist limit explains itself (also from `Add a playlist`).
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
