# Detail (Movie & Series)

## What exists
- Full-bleed centered `16:9` backdrop with left/bottom scrims, `<- Back` button, `2:3` poster, title, year/rating/runtime metadata, `GENRES` & `STARRING` cast credits, and synopsis.
- Primary CTAs: `Play` / `Resume` (with saved progress), `Save` / `Saved` toggle, and **`Sources (N)`** expandable stream selector (`AVAILABLE SOURCES · N` / `SELECT A STREAM TO PLAY` with resolution, `AUTO`, and `CAM` badges).
- **Series-only:** Horizontal Season chip selector + horizontal Episode cards (thumbnails, titles, progress bars, direct launch).
- **Below fold:** `More Like This` horizontal related-titles shelf pushing onto `detailStack`.

## Entry points
- Click any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Streaming`, `Library`, or another Detail screen's `More Like This`.

## D-pad & runtime checks
- **No top clipping:** On initial open AND when returning from Player or `More Like This`, `<- Back`, hero title, and poster top stay fully visible inside the viewport (`y > 0`), never scrolled off-screen.
- **Primary CTAs & `Sources (N)`:** Toggle `Save` (verifies round-trip to `Library → Saved`); expand `Sources (N)`, navigate stream cards with D-pad, select a specific source to play, or collapse without losing focus.
- **Series seasons & episodes:** Switch seasons on a multi-season show; verify episode list updates; press `DPAD_UP` from episode 0 → focus lands on the currently selected season chip (not geometrically aligned `Season 3` / `Season 48`).
- **`More Like This` history stack:** Scroll to `More Like This`, open Related Title B (and optionally Related Title C), press `BACK` → pops cleanly to previous Detail screen with focus restored, then `BACK` returns to origin screen.
- **Synopsis hygiene:** No double ellipsis (`... ...`).

## What usually lies
- Initial `requestFocus()` on `Play`/`Resume` can trigger `LazyColumn` bring-into-view scrolling that hides `<- Back` and the top of the hero when episodes or `More Like This` exist below.
- Opening `PlayerScreen` from Detail must release Detail's `trapFocus()` (`SlateRootApp` topmost-only rule) so player controls remain focusable.
