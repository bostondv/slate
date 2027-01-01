# Movies & Series VOD

## What exists
- `Movies` and `Series` with title, count and tabs `Discover`, `Genres`, `Streaming`, `All`, `History`; the tab is remembered.
- **`Discover`:** a Featured banner over type-pure shelves; it scrolls away with the page. `Popular new`, `New and well-rated`, `Popular` (or `Trending`) and (Series) `New seasons` follow the same rules as on Home (home-rail.md).
- **`Discover` for a profile with three or more signals:** `Picks for You`, `Popular new`, `Because You Liked/Watched`, `Coming soon`, `New and well-rated`, `From`/`With` a person, the strongest genre pair (`Crime Thrillers`), `Popular`, `Well Rated, Easy to Miss`, `New seasons`, `Something Different`, `Top rated`, mood shelves. A missing shelf closes the gap; never more than two of Picks, Because, person and pair in a row. Person and pair shelves show watched titles last; `Easy to Miss` and `Something Different` leave them out. Thumbs-down titles are in none.
- **`Coming soon`:** the fourth shelf of `Discover` (after `Picks`, `Popular new` and `Because` when taste shelves show; last on a shorter page): the biggest releases of the next year the playlist lacks, soonest first, a date under each poster. Series also lists up to 8 returning popular shows the playlist has, new seasons first (`Season 4 · January 14`), then next episodes (`S3 E8 · January 12`). Not on Kids profiles, nor with fewer than 4 titles. Nothing to play: OK opens the title page. Reminded titles carry a `Reminded` badge; holding OK offers `Remind me`/`Reminder set`, `Open`, `Save`/`Saved`.
- **`Streaming` picks:** for a profile with three or more signals, `Picks for You on <service>` follows `New` (second when there is no `New`; never first or alone): that service's titles only, by the rules of `Picks for You`. The other shelves are the same for every profile.
- **`Genres` / `All`:** a text list on the left (genres, playlist folders) beside a five-column poster grid. The caption sits under the focused poster, starting at its left edge. The grid follows the focused list row once it settles; old posters stay until new ones arrive.
- **`History`:** every movie (or series) in the active profile's watch history, finished or not, newest watched first, including ones removed from Continue Watching; never live TV. The five-column poster grid with no list on the left. One poster per show, placed by its latest episode. Only unfinished titles show the progress line. OK opens the title page; holding OK opens the card menu (`Mark as not watched` takes the title out). Kids profiles list only allowlisted titles. Empty: one left-aligned message.
- **`Streaming`:** the services (plain text and a color block, no logos) beside that service's page, which is rows only (no banner): shelves `New`, `New seasons` (Series), `Popular` (popularity faded with age, 6.0+ rating floor), `Top rated` (150+ votes), `Coming soon` (not on Kids profiles) and up to three genres with 5+ titles. A shelf with fewer than 3 titles is left out. `Browse all N movies/series` at the foot opens the service's complete poster grid; Back returns to the page. The page follows the focused service once it settles, with a spinner in between.

## Entry points
- Sidebar → `Movies` or `Series`.

## D-pad & runtime checks
- **Scoped totals:** `Movies` displays only the movie count; `Series` displays only the series count. Under a Kids profile, both totals reflect only Kids-allowlisted items.
- **Switching tabs:** the page changes at once with the spinner in the middle until its titles arrive, focus stays on the tab, and the sidebar stays closed.
- **Streaming focus:** `DPAD_RIGHT` from a service or `DPAD_DOWN` from the tabs lands on the first card of the first shelf (`Browse all` when there is none), which sits fully visible below the tabs; `DPAD_LEFT` from the start of any shelf or from `Browse all` returns to that same service. Opening `Browse all` focuses the first poster; Back focuses `Browse all` again.
- **Vertical grid navigation:** In `Genres` and `All`, scroll rapidly down multiple rows — focus stays fully visible, the first row's poster tops are never cut, and moving along a row never moves the grid; switching the list row resets grid scroll to row 0.
- **Row wrapping:** `DPAD_RIGHT` on a row's last poster goes to the first of the next row; `DPAD_RIGHT` on the very last poster stays put. `DPAD_LEFT` on a row's first poster leaves the grid for the selected entry in the list on the left (and again for the sidebar rail), without changing the list selection or grid scroll position.
- **Tabs and `Discover`:** `DPAD_DOWN` from a tab lands on Featured's Play (or the first shelf) although the banner runs under the header; `DPAD_UP` returns to the selected tab.
- **Sub-nav active-tab entry:** From row 0 of `Genres` or `All`, `DPAD_UP` focuses the active tab (confirm with `DPAD_CENTER`).
- **History focus:** `DPAD_DOWN` from the tab lands on the first poster, `DPAD_UP` from row 0 returns to the tab, `DPAD_LEFT` from column 0 opens the sidebar, and Back from a title returns to the same poster (even if watching moved it to the front). Removing the focused poster focuses the one that takes its place; removing the last one moves focus to the tab. When empty, focus stays on the tab.
- **History round trip:** watching past the resume threshold puts the title first, survives a cold restart, and switching profiles changes the list.
- **Coming soon:** the caption gives the date instead of the year. Posters and dates stay level (no jump on focus), and Back from a title returns to the same poster.
- **Kids filtering:** Under a Kids profile, `All` omits mature, restricted, or zero-item folders completely, and `Genres` displays only age-appropriate allowlisted titles.

## What usually lies
- `Coming soon` needs rows in `upcoming_titles`; an empty table looks like a missing shelf. Dates are compared with the TV's own day.
- Section totals can accidentally show combined Movies + Series counts or stale Adult counts after switching into Kids mode — verify counts after switching profiles.
- Rapid vertical scrolling in large grids can reveal unstable card recompositions or image-loading stalls; inspect both layout bounds and visual frame cleanliness.

## Phones and tablets (`ui/touch/TouchCatalogScreen.kt`)
- Tabs Discover, Genres, Streaming, All and History. History is the poster grid alone, with no count or sort menu; tap opens the title page, long press the card menu. Genres and provider folders are a chip row on a phone and a list on a tablet.
- Grids show a count and a sort menu (Newest first, Top rated, A to Z, Recommended). `Recommended` is the order the titles came in, moved a little by the profile's taste (about a tenth of the list at most, watched titles included) under `Genres` and a service's `Browse all`; a playlist folder under `All` keeps the playlist's own order.
- A service opens its own page (rows only, no banner) with "Browse all N"; Back returns through the grid to the service and then the list.
