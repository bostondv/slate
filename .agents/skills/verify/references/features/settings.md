# Settings

## What exists
- Section names down the left (`Playlists`, `Playback`, `Subtitles and audio`, `Live TV`, `Profiles and Kids`, `Backup`, `About`; `Account and TVs` stays hidden until accounts exist), that section's rows on the right with current value, and one line of help for the focused row.
- A row with options opens a choice list in place (check on the current one). A playlist row opens `Update now`, `Turn off`/`Turn on`, `Move up`/`Move down`, `Remove` (confirm panel); the server address is masked.

## Entry points
- Sidebar bottom `Settings` button (PIN-gated when a Kids profile is active and a guardian PIN exists).

## D-pad & runtime checks
- **Sections:** focusing a section on the left shows its rows; `DPAD_LEFT` from the rows returns to that section; `BACK` closes a choice list back onto its row.
- **Playlists sync:** `Update now` / `Update all now` progress shows bottom-left without stealing focus.
- **Persistence & effect:** every choice (audio, subtitles, player, audio output, loudness, source language, channel change delay) persists across restarts and takes effect on the next playback.
- **Backup:** `Back up or restore` opens the QR screen with `Close` focused and dismisses back.

## What usually lies
- Playback preference toggles can update UI state without propagating to the active playback engine — verify changed settings on actual playback, not just in Settings.
- Never expose real playlist URLs or Xtream credentials in logs or screenshots.
