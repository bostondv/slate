# Home & Sidebar Rail

## What exists
- Collapsible left sidebar rail (`Search`, `Home`, `Live TV`, `Movies`, `Series`, `Streaming`, `Library`, plus bottom `Profile` and `Settings`).
- Home feed: full-bleed `16:9` centered `HeroStage` (Play / More Info) above type-pure horizontal shelves (`Continue Watching`, `On TV Right Now`, Movies, Series).

## Entry points
- Cold start (`am start -W -n com.slate.tv/.MainActivity`).
- Sidebar `Home` item from any top-level screen.
- `BACK` from `DetailScreen` or `PlayerScreen` launched from Home.

## D-pad & runtime checks
- **Initial focus:** Cold start lands on Hero primary CTA (`Play` / `Play Movie`) without layout shift; `HeroStage` is not clipped at top (`y >= 0`).
- **Rail enter/exit:** `DPAD_LEFT` from col 0 of any shelf or Hero expands the rail onto `Home`; `DPAD_RIGHT` or `BACK` collapses rail and restores content focus without clipping col 0 under the collapsed rail.
- **Scroll preservation:** Scroll right 4+ cards in row 1, `DPAD_DOWN` 2 rows, `DPAD_UP` back to row 1 — horizontal scroll offset is preserved; switching top-level tabs and returning resets cleanly.
- **Synopsis hygiene:** Hero overview has no double ellipsis (`... ...`).

## What usually lies
- Returning from Detail/Player can subtly scroll Home `LazyColumn` so the top of Hero or col 0 clips under the rail — check bounds in `android layout` and screenshot.
- Cold start can show stale empty UI briefly if playlists failed mirror-restore; confirm Home populates without opening QR setup when playlists exist.
