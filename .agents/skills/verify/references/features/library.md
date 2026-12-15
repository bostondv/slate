# Library

## What exists
- `LibraryScreen` with `SubNavBar` tabs: `Continue Watching`, `Saved`, `History`, and `Channels` (favorite Live TV channels).
- Vertical grids for `Saved` (6-col poster grid) and `Channels` (3-col live channel grid), plus profile-scoped `Continue Watching` and `History` views.

## Entry points
- Sidebar → `Library`.

## D-pad & runtime checks
- **Profile scoping:** Each tab reflects only the active profile's watch progress, saved items, watch history, and favorite channels (switching Adult ↔ Kids isolates Library completely).
- **Round-trip persistence:**
  - Play a VOD title past threshold → exits → appears in `Continue Watching` and `History`.
  - Toggle `Save` on a Detail screen → appears in `Saved`; unsave → disappears cleanly without focus loss.
  - Toggle `Add to Favorites` on a Live TV channel → appears in `Channels` grid and launches playback on click.
- **SubNav `DPAD_UP` & rail entry:** From row 0 of `Saved`, `History`, or `Channels`, `DPAD_UP` focuses the active tab; `DPAD_LEFT` from col 0 enters the left sidebar rail.
- **Empty states:** Each tab renders a clean empty state when the profile has 0 items, with `DPAD_UP` back to `SubNavBar` and `DPAD_LEFT` to the rail still working.

## What usually lies
- Empty Library tabs can drop focus if there is no focusable child and `SubNavBar` isn't reachable via `DPAD_UP`/`DPAD_LEFT`.
- Verify changes survive a cold restart (backed by Room `UserActivityStore`, not memory-only state).
