# Detail (Movie & Series), Person and Trailer

## What exists
- Full-bleed picture with left/bottom scrims; title, facts, three-line synopsis (two on a series with a next episode line). One line of cast only when the catalogue has names but no people. No poster and no Back button (remote `BACK`).
- Actions: `Play` / `Resume S2 E4 · 23m left`, `Start over` (when resuming; plays the source last picked on the page), `Trailer` (when the title has one; never on Kids), `Save` / `Saved`, and `More sources` (only with 2+ sources), which opens a bottom panel; quality, language and camera labels appear only there.
- **Series:** season tabs and a row of episode stills (number, title, length, watched, progress); moving down from the tabs lands on the next episode to watch.
- **Next episode:** a series still going shows `Next episode: S23 E7 · Thursday 7 January` under the facts.
- **Cast shelf:** below the header and episodes, above `More like this`. Portrait photos (initials when there is none) with name and part; directors and creators come last, marked `Director` / `Creator`, and someone who also acts appears once with both.
- **Related titles:** `More like this` shelf that pushes onto the Detail stack.
- **Person page:** opened from the cast shelf. Photo, name, counts, then `Movies` and `Series` shelves of this playlist's titles (newest first, no camera-only copies, Kids filter). It sits on the Detail stack (`PERSON:<id>`), so title → person → title chains go on without limit. With nothing to show it says `Nothing else here` and offers `Back`.
- **Trailer:** YouTube's IFrame player in a WebView, full screen in its own window with nothing of Slate's over it. `OK` / play-pause toggles, `LEFT` / `RIGHT` skip 10 s, `BACK` closes onto `Trailer`, and it closes by itself at the end or when Slate leaves the screen. Captions and YouTube's control bar are off. An error, no playback within 15 s or no WebView shows `Trailer can't play here` with `Open in YouTube` (when a YouTube app can take it) and `Close`.
- **Not out yet:** the same page with `Coming Friday 18 December 2026`, the company, `Remind me` / `Reminder set` (first focus), `Trailer`, the cast, and `It will appear in Library when your playlist adds it.` No play, sources or episodes.
- **Rating:** in the default build, a film rated by the catalogue shows `critics` after the star rating. Series, and films showing the playlist's rating, show the number alone.

## Entry points
- Clicking any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Streaming`, `Library`, `More Info`, another Detail screen's `More Like This`, or a Person page.

## D-pad & runtime checks
- **Nothing moves on the way back:** open and leave the same title from a Home shelf several times: focus returns to the card and the shelf stays at the same height each time.
- **Viewport framing:** On initial open AND when returning from Player or a related Detail screen, the title and actions stay fully inside the viewport.
- **Header stays at the top:** moving `LEFT` / `RIGHT` across the header buttons never scrolls the page; `UP` from any shelf brings the title back.
- **Cast and person:** `OK` on a face opens the person; `BACK` returns to the same face. Opening a title there and pressing `BACK` returns to the same card.
- **Trailer:** no playlist stream is open while it plays; a video that can't be embedded ends on the `Trailer can't play here` page, not a YouTube error.
- **Actions & `More sources`:** `Save` toggles and syncs with Library; the source panel traps focus, `BACK` closes it back onto `More sources`, and `OK` plays that source.
- **Series seasons & episodes:** Switching seasons updates episodes cleanly; pressing `DPAD_UP` from the first episode lands on the selected season tab.
- **Recursive `More Like This` history:** Opening Related Title B → Related Title C → pressing `BACK` unwinds C → B → A → origin screen cleanly with focus restored at each hop.
- **Synopsis polish:** Synopsis truncates cleanly without double ellipses.

## What usually lies
- Initial focus on `Play`/`Resume` can scroll the vertical container slightly downward when episodes or `More Like This` exist below, pushing the title off the top.
- Launching the player from Detail must hand off modal focus cleanly so player controls receive D-pad input immediately.
