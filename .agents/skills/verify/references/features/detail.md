# Detail (Movie & Series)

## What exists
- Full-bleed centered `16:9` backdrop with left/bottom scrims, `<- Back` button, poster, title, metadata, synopsis, primary `Play`/`Resume` + `Save` CTAs.
- Series: season chip row + horizontal episode list.
- Below fold: `More Like This` shelf.

## Entry points
- Click any Movie or Series poster from Home, Search, Movies, Series, Streaming, Library, or `More Like This`.

## D-pad & runtime checks
- **No top clipping:** On initial open AND when returning from Player or `More Like This`, `<- Back`, hero title, and poster top remain fully visible inside the viewport (`y > 0`), never scrolled off the top edge.
- **Season & Episode focus:** On a multi-season series, `DPAD_UP` from episode 0 lands on the currently selected season chip (not geometrically aligned `Season 3` / `Season 48`).
- **Actions & Back stack:** Toggle `Save` (persists to Library `Saved`), open a `More Like This` title, press `BACK` → pops cleanly back to the previous Detail screen, then `BACK` returns to the origin screen with focus intact.
- **Synopsis hygiene:** No double ellipsis (`... ...`).

## What usually lies
- Initial `requestFocus()` on `Play`/`Resume` can trigger `LazyColumn` bring-into-view scrolling that pushes `<- Back` and the top of the hero off-screen when below-the-fold content exists.
- Focus trapping in `SlateRootApp` must only apply to the topmost overlay so Detail → Player transitions don't trap focus behind `PlayerScreen`.
