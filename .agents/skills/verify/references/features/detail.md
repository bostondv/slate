# Detail (Movie & Series)

## What exists
- Full-bleed picture with left/bottom scrims; title, facts, three-line synopsis, one line of cast. No poster and no Back button (remote `BACK`).
- Actions: `Play` / `Resume S2 E4 · 23m left`, `Start over` (when resuming; plays the source last picked on the page), `Save` / `Saved`, and `More sources` (only with 2+ sources), which opens a bottom panel; quality, language and camera labels appear only there.
- **Series:** season tabs and a row of episode stills (number, title, length, watched, progress); moving down from the tabs lands on the next episode to watch.
- **Related titles:** `More like this` shelf that pushes onto the Detail stack.
- **Rating:** in the default build, a film rated by the catalogue shows `critics` after the star rating. Series, and films showing the playlist's rating, show the number alone.

## Entry points
- Clicking any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Streaming`, `Library`, `More Info`, or another Detail screen's `More Like This`.

## D-pad & runtime checks
- **Nothing moves on the way back:** open and leave the same title from a Home shelf several times: focus returns to the card and the shelf stays at the same height each time.
- **Viewport framing:** On initial open AND when returning from Player or a related Detail screen, the title and actions stay fully inside the viewport.
- **Actions & `More sources`:** `Save` toggles and syncs with Library; the source panel traps focus, `BACK` closes it back onto `More sources`, and `OK` plays that source.
- **Series seasons & episodes:** Switching seasons updates episodes cleanly; pressing `DPAD_UP` from the first episode lands on the selected season tab.
- **Recursive `More Like This` history:** Opening Related Title B → Related Title C → pressing `BACK` unwinds C → B → A → origin screen cleanly with focus restored at each hop.
- **Synopsis polish:** Synopsis truncates cleanly without double ellipses.

## What usually lies
- Initial focus on `Play`/`Resume` can scroll the vertical container slightly downward when episodes or `More Like This` exist below, pushing the title off the top.
- Launching the player from Detail must hand off modal focus cleanly so player controls receive D-pad input immediately.
