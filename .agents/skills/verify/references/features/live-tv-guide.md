# Live TV & 2D Guide

## What exists
- **Top sub-nav tabs:** `Guide`, `All`, `Channels`, and `Favorites`, with right-aligned channel count.
- **`Guide` (2D EPG):** Time ruler aligned cleanly above channel rows, top detail header for the focused program, sticky-pinned program titles for in-progress shows, and focusable watch-live fallback cells when guide metadata is unavailable. Opens at the current time and scrolls back as far as the channel's catch-up window and the stored guide allow; midnight on the time ruler shows the weekday. The same guide opens over live playback.
- **`Channels` tab:** Category filter chip strip filtering channels by playlist group. Playlists that reuse a category id stay separate.
- **Split-pane list (`All` / `Channels` / `Favorites`):** Scrollable numbered channel list on the left paired with a live detail panel on the right (`LIVE` indicator + progress bar, `UP NEXT` program, `Watch Fullscreen`, `Add/Remove Favorite`, and conditional `Start from Beginning in VOD` when the airing title exists in VOD).
- **Kids Mode:** Live TV shows only parent-allowed channels and categories. With none allowed, a `No Channels Yet` empty state says a parent can add them, with `Add Channels` when a PIN can unlock the editor (see [profiles-kids-pin.md](profiles-kids-pin.md)).

## Entry points
- Sidebar → `Live TV`.
- Home `On TV Right Now` shelf → Live playback → `BACK`.
- `Library → Channels` (favorite channels).

## D-pad & runtime checks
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
