# Movies & Series VOD

## What exists
- `Movies` and `Series` with title, count and tabs `Discover`, `Genres`, `Streaming`, `All`; the tab is remembered.
- **`Discover`:** a pinned picture and title that follow the focused poster, over type-pure shelves.
- **`Genres` / `Streaming` / `All`:** a text list on the left (genres, providers, playlist folders) beside a five-column poster grid with a caption line. The grid follows the focused list row once it settles; old posters stay until new ones arrive.

## Entry points
- Sidebar → `Movies` or `Series`.

## D-pad & runtime checks
- **Scoped totals:** `Movies` displays only the movie count; `Series` displays only the series count. Under a Kids profile, both totals reflect only Kids-allowlisted items.
- **Pinned picture:** On `Discover`, scroll down several shelves: the picture stays and follows focus, long titles stay on one line, and the focused shelf is never cut off.
- **Vertical grid navigation:** In `Genres` and `All`, scroll rapidly down multiple rows — focus stays clearly visible and centered with zero clipped or broken posters; `DPAD_LEFT` from column 0 opens the sidebar rail; switching the list row resets grid scroll to row 0.
- **Sub-nav active-tab entry:** From row 0 of `Genres` or `All`, `DPAD_UP` focuses the active tab (confirm with `DPAD_CENTER`).
- **Kids filtering:** Under a Kids profile, `All` omits mature, restricted, or zero-item folders completely, and `Genres` displays only age-appropriate allowlisted titles.

## What usually lies
- Section totals can accidentally show combined Movies + Series counts or stale Adult counts after switching into Kids mode — verify counts after switching profiles.
- Rapid vertical scrolling in large grids can reveal unstable card recompositions or image-loading stalls; inspect both layout bounds and visual frame cleanliness.
