# Detail (Movie & Series), Person and Trailer

## What exists
- Full-bleed picture with left/bottom scrims; title, facts, three-line synopsis (two on a series with a next episode line). One line of cast only when the catalogue has names but no people. No poster and no Back button (remote `BACK`).
- Actions, in order: `Play` / `Resume S2 E4 · 23m left`, Start over (when resuming; plays the source last picked on the page), `Download` (films only, builds with saving on; see below), `Trailer` (when the title has one; never on Kids), `Save` / `Saved`, Mark as watched / Watched (not on a title that isn't out), Thumbs up, Thumbs down, Remove from Continue Watching (only while it is there), and More sources (only with 2+ sources), which opens a bottom panel; quality, language and camera labels appear only there. All but `Play`, `Trailer` and `Save` are icons whose name shows under them while focused.
- **Watched:** history keeps one place per series. Watched on the page means finished through the last episode, after which `Play` starts from the first. Holding OK on an episode opens `Play` and one mark: `Mark as watched`, `Mark all up to here as watched`, `Mark as not watched` or `Mark as not watched from here`, whichever is true of what it will do.
- **Plex, Jellyfin and Emby titles:** the default profile's progress and watched marks are sent to the server, and `Play` resumes from the server's position when it is newer than this TV's.
- **Thumbs:** pressing the chosen thumb again clears it. Thumbs up counts towards suggestions like several viewings; thumbs down takes the title off suggestion shelves (Home, Discover, More like this), never off Search, browse, Saved or Continue Watching, and never empties a shelf.
- **Series:** season tabs, `Download season` and `Next 3 unwatched`, then a horizontal shelf of 16:9 episode cards (still, progress line, download mark, number and title, length, watched, download state) under a title that shows once the header scrolls away; moving down from the tabs lands on the next episode to watch. Holding OK on a card adds the download actions that apply. OK on a failed card retries.
- **Film download button:** `Download` (with the size when the source allows 2+ connections) / `Queued` / `Downloading 40%` / `Paused …` / `Failed · Retry` / `Downloaded`; once started, OK opens only the actions that apply. On Free the button, the season buttons and the episode menu keep their names with a lock, and open the Premium screen; Kids profiles without Premium get no new downloads.
- **Next episode:** a series still going shows `Next episode · S23 E7 · Thursday, January 7` under the facts, or `Season 4 · Coming Friday, May 7` when the next episode opens a new season. Either can be reminded of with `Remind me` (not on Kids).
- **Cast shelf:** below the header and episodes, above `More like this`. Portrait photos (initials when there is none) with name and part; directors and creators come last, marked `Director` / `Creator`, and someone who also acts appears once with both.
- **Related titles:** `More like this` shelf that pushes onto the Detail stack. The catalogue's own list comes first (the franchise, then similar titles), watched or not, without thumbs-down titles. Titles close by shared people, genres and mood, or that list this one as similar, are added after it up to 15; they arrive a moment later and move nothing already there. Taste only orders near-ties among the added ones. With nothing close enough the row stays short, or is absent.
- **Person page:** opened from the cast shelf. Photo, name, counts, then `Movies` and `Series` shelves of this playlist's titles (newest first, no camera-only copies, Kids filter). It sits on the Detail stack (`PERSON:<id>`), so title → person → title chains go on without limit. With nothing to show it says `Nothing else here` and offers `Back`.
- **Trailer:** YouTube's IFrame player in a WebView, full screen in its own window with nothing of Slate's over it. `OK` / play-pause toggles, `LEFT` / `RIGHT` skip 10 s, `BACK` closes onto `Trailer`, and it closes by itself at the end or when Slate leaves the screen. Captions and YouTube's control bar are off. An error, no playback within 15 s or no WebView shows `Trailer can't play here` with `Open in YouTube` (when a YouTube app can take it) and `Close`.
- **Not out yet:** the same page with `Coming Friday 18 December 2026`, the company, `Remind me` / `Reminder set` (first focus), `Save`/`Saved`, `Trailer`, the cast, and a note (`Set a reminder to see it on Home and Library when it arrives.`; once set, `You'll see it on Home and Library when it arrives.`) No play, sources or episodes.
- **Rating:** in the default build, a film rated by the catalogue shows `critics` after the star rating. Series, and films showing the playlist's rating, show the number alone.

## Entry points
- Clicking any Movie or Series card from `Home`, `Search`, `Movies`, `Series`, `Library`, `More Info`, another Detail screen's `More Like This`, or a Person page.

## D-pad & runtime checks
- **Nothing moves on the way back:** open and leave the same title from a Home shelf several times: focus returns to the card and the shelf stays at the same height each time.
- **Back from the player:** focus is on what started it, an episode card included, not on the season tab.
- **Viewport framing:** On initial open AND when returning from Player or a related Detail screen, the title and actions stay fully inside the viewport.
- **Header stays at the top:** moving `LEFT` / `RIGHT` across the header buttons never scrolls the page; `UP` from any shelf brings the title back.
- **Cast and person:** `OK` on a face opens the person; `BACK` returns to the same face. Opening a title there and pressing `BACK` returns to the same card.
- **Trailer:** no playlist stream is open while it plays; a video that can't be embedded ends on the `Trailer can't play here` page, not a YouTube error.
- **Marking in place:** watched, thumbs and removal change the buttons and episode cards without moving the season, the chosen source or focus; removing from Continue Watching puts focus on `Play`.
- **Action row width:** with every action present on a 960 dp screen nothing is cut off, and focusing an icon moves nothing.
- **Actions & `More sources`:** `Save` toggles and syncs with Library; the source panel traps focus, `BACK` closes it back onto `More sources`, and `OK` plays that source.
- **Series seasons & episodes:** Switching seasons updates episodes cleanly; pressing `DPAD_UP` from the first episode lands on the selected season tab.
- **Recursive `More Like This` history:** Opening Related Title B → Related Title C → pressing `BACK` unwinds C → B → A → origin screen cleanly with focus restored at each hop.
- **Added related titles:** `BACK` from one opened near the end of `More like this` returns to that same card.
- **Synopsis polish:** Synopsis truncates cleanly without double ellipses.

## What usually lies
- Initial focus on `Play`/`Resume` can scroll the vertical container slightly downward when episodes or `More Like This` exist below, pushing the title off the top.
- Launching the player from Detail must hand off modal focus cleanly so player controls receive D-pad input immediately.

## Phones and tablets (`ui/touch/TouchDetailScreen.kt`)
- One white button: Play or Resume (Remind me for a coming title). Save, Trailer, Watched, Like and Download beside it; Start over, Thumbs down, Remove from Continue Watching and Sources are in More.
- Series: season tabs and episodes; tap plays, press and hold opens the episode menu, the mark at the right downloads. A wide tablet shows the episodes beside the title.
- Without Premium the download controls show a padlock.
- The trailer has Close and Play or pause above the player.
