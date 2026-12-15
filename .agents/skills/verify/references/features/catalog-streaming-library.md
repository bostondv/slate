# Movies, Series, Streaming & Library

## What exists
- `Movies` & `Series`: `SubNavBar` (`Discover`, `Genres`, `Browse All`) + right-aligned media-type count; `Genres` and `Browse All` render uncapped 6-column poster `LazyVerticalGrid`s.
- `Streaming`: Provider hub with horizontal shelves and right-edge fade.
- `Library`: `SubNavBar` (`Continue Watching`, `Saved`, `History`, `Channels`) with vertical grids for Saved and Favorite Channels.

## Entry points
- Sidebar → `Movies`, `Series`, `Streaming`, or `Library`.

## D-pad & runtime checks
- **Accurate counts:** `Movies` header shows movies-only total; `Series` header shows series-only total (never combined VOD total). In Kids mode, both show Kids allowlist totals.
- **Vertical grid navigation:** In `Genres` / `Browse All`, fast-scroll down 6+ rows — focus stays visible and centered, zero broken/clipped posters; `DPAD_LEFT` from col 0 enters sidebar rail; switching category chip resets scroll to row 0.
- **SubNav `DPAD_UP`:** From top row of content on any non-first tab (e.g. `Genres`, `Browse All`, `Saved`), `DPAD_UP` lands on the currently active tab.
- **Kids `Browse All`:** Adult/blocked/0-item chips (`XXX`, `UFC`, `Horror`) are completely absent in Kids mode.

## What usually lies
- `Series` count regresses easily to `matchedVodCount` (Movies+Series) if wired to sync progress instead of section feed count.
- Partial sync timeouts must never wipe existing `SERIES` rows while `MOVIE` succeeds; check `Series` count after sync errors.
