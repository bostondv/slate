# Live TV & 2D Guide

## What exists
- **Top sub-nav tabs:** `Guide`, `All`, `Channels`, and `Favorites`, with right-aligned channel count.
- **`Guide` (2D EPG):** Time ruler aligned cleanly above channel rows, top detail header for the focused program, sticky-pinned program titles for in-progress shows, and focusable watch-live fallback cells when guide metadata is unavailable. Opens at the current time and scrolls back as far as the channel's catch-up window and the stored guide allow; midnight on the time ruler shows the weekday. The same guide opens over live playback.
- **`Channels` tab:** Category filter chip strip: the profile's own groups first (names as typed), then playlist groups. Playlists that reuse a category id stay separate. An empty own group offers `Add channels`.
- **Held OK on a channel** (not Kids): panel with `Watch`, `Record now` and `Schedule recording…` (a lock on both without Premium; they open the Premium page), `Move` (Favorites and own groups), `Add to group…`, `Add to favorites`/`Remove from favorites`, `Remove from group` (own groups). `Add to group…` lists own groups with checks and `New group`. The guide record panel also offers `Connect Google Drive` / `Reconnect Google Drive` when Drive is configured in the build, unlocked by Premium, and not currently connected. Once connected, instant, scheduled and repeating recordings go to Drive by default: they spool on the TV and upload in the background (a `Uploading recordings to Google Drive` notification), continuing after the recording ends, a restart or a network loss, into a `SLATE Recordings` folder. Uploading takes no playlist connection, waits while playback buffers and slows while something plays. At 300 MB free the capture stops and what was recorded still uploads.
- **Move:** the lifted row shows an up/down mark and the others dim; `UP`/`DOWN` carry it, `OK` drops and saves, `BACK` puts it back. A new favorite goes last once an order exists.
- **Split-pane list (`All` / `Channels` / `Favorites`):** Scrollable numbered channel list on the left paired with a live detail panel on the right (`LIVE` indicator + progress bar, `UP NEXT` program, `Watch Fullscreen`, `Move` (in Favorites and own groups), `Add/Remove Favorite`, `Add to group…` (elsewhere), and conditional `Start from Beginning in VOD` when the airing title exists in VOD).
- **Kids Mode:** Live TV shows only parent-allowed channels and categories. With none allowed, a `No Channels Yet` empty state says a parent can add them, with `Add Channels` when a PIN can unlock the editor (see [profiles-kids-pin.md](profiles-kids-pin.md)).

## Phones and tablets
- **Tabs:** `Guide`, `Favorites`, `Categories`, `All`; a header button manages channel groups.
- **Phone `Guide`:** channel list for one time, with a time strip and a go-to-day-and-time button; each row shows now, progress and next.
- **Tablet `Guide`:** grid that pans both ways, channel column and time ruler pinned, now marker and `Now` button. Details show in a side panel when wide, in a sheet otherwise.
- **Touch:** tap a channel or current programme to watch; tap another programme for details; hold for the channel menu (not Kids). `Move` reorders by drag handle; Back cancels.
- **Recording:** none. No record or schedule action, booked mark or lock in the menu, details, grid or player.

## Entry points
- Sidebar → `Live TV`.
- Home `On TV Right Now` shelf → Live playback → `BACK`.
- `Library → Channels` (favorite channels).

## D-pad & runtime checks
- **Order is used everywhere:** favorites order shows in Favorites, the guide (favorites first), Library and Home's On TV row; channel up/down and the player's channel row follow Favorites or the own group the channel was picked from. It survives a playlist update and an app restart.
- **Menus return focus:** closing the held-OK panel, the group list or the name screen lands on the same channel (or its neighbour if it left the list).
- **Guide rail exit & layout:** `DPAD_LEFT` walks back through past shows; at the oldest one it exits to the left sidebar rail (never trapping or bouncing upward to tabs). Over playback it stays in the grid. Time header sits directly above row 0 with no dead gap or clipped top row; in-progress program titles stay legible pinned to the visible left edge; vertical moves keep the timeline window steady across channels.
- **Held keys in the guide:** Holding Up or Down moves one row per repeat and stays at the same time, even past rows that are still loading; a row with nothing at that time takes the nearest show. One Left moves one show, also when it scrolls far. Focus is always visible: never on the channel column. While the key is held the header drops its description, and titles at the left edge may be clipped; both are whole again once the grid stops.
- **Start over from live:** appears with catch-up or an on-demand match for the current show.
- **Catch-up:** `OK` on a replayable past cell starts it; moving `UP`/`DOWN` while in the past keeps the focused cell on screen, including on rows without data that far back.
- **Category filtering:** On `Channels`, switching category chips updates the channel list, resets scroll to top, and keeps focus valid.
- **Split-pane symmetry:** Highlighting any channel row → `DPAD_RIGHT` into the detail panel (`Watch Fullscreen` / favorite / VOD) → `DPAD_LEFT` returns focus to that exact channel row.
- **Sub-nav & player return:** `DPAD_UP` from the first channel row focuses the active tab (confirm with `DPAD_CENTER`); exiting Live playback restores focus to the played channel row.
- **Detail actions & Kids gating:** Toggling Favorite syncs immediately with `Favorites` and `Library → Channels`; `Start from Beginning in VOD` launches the matching VOD title; Kids profiles see only allowed channels, or the `No Channels Yet` state, on both list and Guide views.

## What usually lies
- Geometric 2D focus lookup often jumps from `Watch Fullscreen` back to a Y-aligned channel row instead of the previously highlighted row — always verify with a non-first row.
- Guide text encoding and missing EPG rows are common regression points; verify clean UTF-8 text and that channels without EPG data remain focusable and playable.
- **All and Favorites, side panel:** logo and channel, show, progress, time left, description, next show, then `Watch`, `Add to favorites` and, when the film is in the library, `Start over`. A long description shortens; the buttons always show in full.
