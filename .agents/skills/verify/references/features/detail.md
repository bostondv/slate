# Detail (Movie & Series)

## What exists
- Full-bleed picture with left/bottom scrims; title, facts, three-line synopsis, one line of cast. No poster and no Back button (remote `BACK`).
- Actions, in order: `Play` / `Resume S2 E4 · 23m left`, Start over (when resuming; plays the source last picked on the page), `Save` / `Saved`, Mark as watched / Watched (not on a title that isn't out), Thumbs up, Thumbs down, Remove from Continue Watching (only while it is there), and More sources (only with 2+ sources), which opens a bottom panel; quality, language and camera labels appear only there. All but `Play` and `Save` are icons whose name shows under them while focused.
- **Watched:** history keeps one place per series. Watched on the page means finished through the last episode, after which `Play` starts from the first. Holding OK on an episode opens `Play` and one mark: `Mark as watched`, `Mark all up to here as watched`, `Mark as not watched` or `Mark as not watched from here`, whichever is true of what it will do.
- **Thumbs:** pressing the chosen thumb again clears it. Thumbs up counts towards suggestions like several viewings; thumbs down takes the title off suggestion shelves (Home, Discover, More like this), never off Search, browse, Saved or Continue Watching, and never empties a shelf.
- **Series:** season tabs and a row of episode stills (number, title, length, watched, progress); moving down from the tabs lands on the next episode to watch.
- **Related titles:** `More like this` shelf that pushes onto the Detail stack.
- **Rating:** in the default build, a film rated by the catalogue shows `critics` after the star rating. Series, and films showing the playlist's rating, show the number alone.

## Entry points
- Clicking any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Streaming`, `Library`, `More Info`, or another Detail screen's `More Like This`.

## D-pad & runtime checks
- **Nothing moves on the way back:** open and leave the same title from a Home shelf several times: focus returns to the card and the shelf stays at the same height each time.
- **Viewport framing:** On initial open AND when returning from Player or a related Detail screen, the title and actions stay fully inside the viewport.
- **Marking in place:** watched, thumbs and removal change the buttons and episode cards without moving the season, the chosen source or focus; removing from Continue Watching puts focus on `Play`.
- **Action row width:** with every action present on a 960 dp screen nothing is cut off, and focusing an icon moves nothing.
- **Actions & `More sources`:** `Save` toggles and syncs with Library; the source panel traps focus, `BACK` closes it back onto `More sources`, and `OK` plays that source.
- **Series seasons & episodes:** Switching seasons updates episodes cleanly; pressing `DPAD_UP` from the first episode lands on the selected season tab.
- **Recursive `More Like This` history:** Opening Related Title B → Related Title C → pressing `BACK` unwinds C → B → A → origin screen cleanly with focus restored at each hop.
- **Synopsis polish:** Synopsis truncates cleanly without double ellipses.

## What usually lies
- Initial focus on `Play`/`Resume` can scroll the vertical container slightly downward when episodes or `More Like This` exist below, pushing the title off the top.
- Launching the player from Detail must hand off modal focus cleanly so player controls receive D-pad input immediately.
