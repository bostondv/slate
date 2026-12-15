# Live TV & 2D Guide

## What exists
- Top `SubNavBar` tabs: `Guide`, `All`, `Channels`, `Favorites` (with right-aligned channel count).
- `Guide`: 2D timeline grid anchored to the current 30-min slot, sticky program titles, top focused-program header, and `"No guide info · Watch Live"` fallback cells.
- `All` / `Channels` / `Favorites`: channel list on left + detail panel on right (`Watch Fullscreen`, `Add to Favorites`, optional catch-up/VOD).

## Entry points
- Sidebar → `Live TV`.
- Home `On TV Right Now` card → Live player → `BACK`.

## D-pad & runtime checks
- **Guide left-rail exit:** From leftmost cell in `Guide`, `DPAD_LEFT` exits directly to the left sidebar rail (never scrolls into past 7d replay or bounces up to `Favorites`).
- **Guide layout & sticky titles:** Time header sits directly above row 0 (no ~150px blank gap); already-started programs pin titles cleanly to the visible left edge; `DPAD_UP`/`DOWN` keeps horizontal time window consistent across rows.
- **Row focus symmetry:** On `All`, highlight row 3 → `DPAD_RIGHT` (`Watch Fullscreen`) → `DPAD_LEFT` returns to row 3 (not Y-aligned row 5).
- **SubNav `DPAD_UP`:** From row 0 (`001`) on `All`, `DPAD_UP` focuses `All` (pressing `DPAD_CENTER` stays on `All`, not `Guide` or `Favorites`).
- **Exit focus restoration:** Launch playback from channel row N, press `BACK` (hide OSD) → `BACK` (exit) → focus restores to row N, not `Guide`.
- **EPG text:** No `Â` (`\u00C2`) mojibake in descriptions.

## What usually lies
- Compose `focusRestorer` on `SubNavBar` can silently restore tab 0 (`Guide`) instead of the active tab; always press `DPAD_CENTER` after `DPAD_UP` to prove which tab actually has focus.
- Kids profile hides Live TV: verify Kids empty copy (`Live TV Hidden for Kids`), not generic playlist sync copy.
