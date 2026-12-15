# Movies & Series VOD

## What exists
- Dedicated `Movies` and `Series` destinations sharing `CatalogSectionScreen` + top `SubNavBar` (`Discover`, `Genres`, `Browse All`) and right-aligned tabular section count.
- `Discover`: curated type-pure horizontal shelves (popular, trending, recent releases, genre rows).
- `Genres`: genre filter chips above an uncapped 6-column vertical poster grid (`LazyVerticalGrid`).
- `Browse All`: provider category chips above an uncapped 6-column vertical poster grid.

## Entry points
- Sidebar → `Movies` or `Series`.

## D-pad & runtime checks
- **Accurate media-type counts:** `Movies` top-right header shows movies-only total; `Series` header shows series-only total (never combined `matchedVodCount`). In Kids mode, both reflect Kids allowlist totals.
- **6-column vertical grid scrolling:** In `Genres` and `Browse All`, fast-scroll down 6+ rows — focus stays centered and visible with zero clipped/broken posters; `DPAD_LEFT` from col 0 enters the sidebar rail; switching chips resets grid scroll to row 0.
- **SubNav `DPAD_UP`:** From top row of `Genres` or `Browse All`, `DPAD_UP` lands on the active tab (verify with `DPAD_CENTER` that it does not bounce to `Discover`).
- **Kids category filtering:** In Kids mode, `Browse All` hides adult/blocked/0-item category chips (`XXX`, `UFC`, `Horror`) completely; `Genres` shows only G/PG/TV-Y allowlisted titles.

## What usually lies
- `Series` header count easily regresses to `syncProgress.matchedVodCount` if not sourced from the `SERIES` section feed.
- Switching profiles (Adult ↔ Kids) must reload category chips and totals via `refreshNonce`, not reuse cached Adult categories.
