# Live TV & 2D Guide

## What exists
- **Top `SubNavBar` tabs:** `Guide`, `All`, `Channels`, `Favorites` + right-aligned tabular channel count.
- **`Guide` (2D EPG):** Time ruler anchored to current 30-min slot, top `GuideFocusHeader` (channel, time range, LIVE/upcoming badge), sticky-pinned titles for already-started programs, `"No guide info · Watch Live"` fallback cells for unmapped channels.
- **`Channels` tab:** Category filter chip strip (`selectedCategoryId`) filtering the channel list by provider group.
- **`All` / `Channels` / `Favorites` split pane:** Scrollable numbered channel rows on left + `LiveChannelDetailPanel` on right (`LIVE` badge + progress bar, `UP NEXT · ...` title, `Watch Fullscreen`, `Add/Remove Favorite`, and conditional **`Start from Beginning in VOD`** when a live title matches local VOD).
- **Live zapping & Kids gating:** `DPAD_UP`/`DOWN` & `Ch-`/`Ch+` channel switching honoring `Settings → Playback` zap debounce; Kids profile hides Live TV with dedicated Kids empty copy.

## Entry points
- Sidebar → `Live TV`.
- Home `On TV Right Now` card → Live player → `BACK`.
- Library → `Channels` (favorite channels grid).

## D-pad & runtime checks
- **Guide left-rail exit:** From leftmost cell in `Guide`, `DPAD_LEFT` exits directly to the left sidebar rail (never scrolls into past 7d replay or bounces up to `Favorites`).
- **Guide geometry & sticky titles:** Time header sits cleanly above row 0 (no ~150px gap or clipped top row); already-started programs pin titles to the visible left edge; `DPAD_UP`/`DOWN` keeps horizontal time window consistent across rows.
- **`Channels` category chips:** Switching categories updates the channel list cleanly and resets scroll without losing focus.
- **Split-pane focus symmetry:** On `All`, highlight row 3 (`004`) → `DPAD_RIGHT` (`Watch Fullscreen`) → `DPAD_LEFT` returns to row 3 (not Y-aligned row 5).
- **Detail panel actions:** Toggle `Add to Favorites` (appears in `Favorites` & `Library → Channels`); when `Start from Beginning in VOD` is shown, clicking it opens VOD playback/detail cleanly.
- **SubNav `DPAD_UP` & player exit:** `DPAD_UP` from row 0 (`001`) focuses `All` (press `DPAD_CENTER` to verify it stays on `All`); exiting Live TV playback restores focus to the played channel row, not `Guide`.
- **Kids mode & EPG text:** Kids profile shows `Live TV Hidden for Kids` (on list & Guide); EPG text has no `Â` mojibake.

## What usually lies
- `SubNavBar` `focusRestorer` or missing `.focusGroup()` on `LiveTvScreen` can trap `DPAD_UP` on row 0 or silently focus `Guide`; always confirm with `DPAD_UP` + `DPAD_CENTER`.
- Emulator 4K HEVC live channels auto-fallback to LibVLC (expected); confirm single-connection teardown in logcat on channel zap.
