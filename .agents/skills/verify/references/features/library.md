# Library

## What exists
- Top sub-nav tabs: `Continue Watching`, `Saved`, `History`, and `Channels` (favorite Live TV channels), all scoped strictly to the active profile.
- Multi-column vertical grids for `Saved` posters and favorite `Channels`, plus chronological `Continue Watching` and `History` views.

## Entry points
- Sidebar → `Library`.

## D-pad & runtime checks
- **Profile isolation:** Switching between Adult and Kids profiles isolates `Continue Watching`, `Saved`, `History`, and `Channels` completely.
- **Direct `Continue Watching` resume:** Clicking a `Continue Watching` item resumes playback immediately at the saved timestamp; exiting playback updates progress and returns focus to that card (the first card if the title finished). Holding OK opens Detail. `History` cards open Detail.
- **Round-trip persistence:**
  - Watching a VOD title past the resume threshold adds it to `Continue Watching` and `History`.
  - Saving a title on Detail adds it to `Saved`; unsaving removes it cleanly without losing focus.
  - Favoriting a Live TV channel adds it to `Channels`, and clicking it launches live playback.
  - All library state survives a cold app restart.
- **Navigation & empty states:** `DPAD_UP` from row 0 of any non-first tab lands on the active tab; `DPAD_LEFT` from column 0 opens the sidebar rail; empty tabs remain navigable back to sub-nav and rail.

## What usually lies
- Empty Library tabs can leave zero focusable elements if focus doesn't fall back cleanly to the sub-nav bar or rail.
- Removing the currently focused item (unsaving or unfavoriting) can drop focus unless focus transfers to a neighboring card or tab.
