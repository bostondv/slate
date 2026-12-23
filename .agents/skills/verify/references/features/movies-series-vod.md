# Movies & Series VOD

## What exists
- Dedicated `Movies` and `Series` destinations sharing a top sub-nav (`Discover`, `Genres`, `Browse All`) and a right-aligned tabular count scoped strictly to that media type (and active profile).
- **`Discover`:** Curated, type-pure horizontal shelves (popular, trending, recent releases, and genre collections).
- **`Genres`:** Genre filter chips above an uncapped multi-column vertical poster grid.
- **`Browse All`:** Playlist category chips above an uncapped multi-column vertical poster grid.

## Entry points
- Sidebar → `Movies` or `Series`.

## D-pad & runtime checks
- **Scoped totals:** `Movies` displays only the movie count; `Series` displays only the series count. Under a Kids profile, both totals reflect only Kids-allowlisted items.
- **Hero reveal:** On `Discover`, scroll down several shelves, then `DPAD_UP` back to the first shelf: the full hero is visible again.
- **Vertical grid navigation:** In `Genres` and `Browse All`, scroll rapidly down multiple rows — focus stays clearly visible and centered with zero clipped or broken posters; `DPAD_LEFT` from column 0 opens the sidebar rail; switching chips resets grid scroll to row 0.
- **Sub-nav active-tab entry:** From row 0 of `Genres` or `Browse All`, `DPAD_UP` focuses the active tab (confirm with `DPAD_CENTER`).
- **Kids filtering:** Under a Kids profile, `Browse All` omits mature, restricted, or zero-item category chips completely, and `Genres` displays only age-appropriate allowlisted titles.

## What usually lies
- Section totals can accidentally show combined Movies + Series counts or stale Adult counts after switching into Kids mode — verify counts after switching profiles.
- Rapid vertical scrolling in large grids can reveal unstable card recompositions or image-loading stalls; inspect both layout bounds and visual frame cleanliness.
