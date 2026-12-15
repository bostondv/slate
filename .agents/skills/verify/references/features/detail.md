# Detail (Movie & Series)

## What exists
- Full-bleed centered `16:9` backdrop with left/bottom readability scrims, `Back` button, `2:3` poster, title, year/rating/runtime metadata, `GENRES` and `STARRING` credits, and clean synopsis.
- Primary actions: `Play` / `Resume` (reflecting saved watch progress), `Save` / `Saved` toggle, and an expandable `Sources (N)` stream picker showing quality badges (`4K`, `1080p`, `AUTO`, `CAM`, etc.).
- **Series:** Season selector chips and a horizontal episode strip with thumbnails, progress indicators, and direct episode playback.
- **Related titles:** Below-the-fold `More Like This` shelf that pushes onto the Detail navigation stack.

## Entry points
- Clicking any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Streaming`, `Library`, `More Info`, or another Detail screen's `More Like This`.

## D-pad & runtime checks
- **Viewport framing:** On initial open AND when returning from Player or a related Detail screen, `Back`, title, and poster top stay fully inside the viewport with zero top clipping.
- **Actions & `Sources (N)`:** `Save` toggles cleanly and syncs with `Library → Saved`; expanding `Sources (N)` lets D-pad browse and launch any stream source or collapse without losing focus.
- **Series seasons & episodes:** Switching seasons updates episodes cleanly; pressing `DPAD_UP` from the first episode lands on the currently selected season chip rather than an arbitrary geometrically aligned season.
- **Recursive `More Like This` history:** Opening Related Title B → Related Title C → pressing `BACK` unwinds C → B → A → origin screen cleanly with focus restored at each hop.
- **Synopsis polish:** Synopsis truncates cleanly without double ellipses.

## What usually lies
- Initial focus on `Play`/`Resume` can scroll the vertical container slightly downward when episodes or `More Like This` exist below, clipping `Back` and the top of the hero off-screen.
- Launching the player from Detail must hand off modal focus cleanly so player controls receive D-pad input immediately.
