# Home & Shelves

## What exists
- A Featured banner (picture, title, facts, `Play` and `Details`) above type-pure shelves; it scrolls away with the page. The title stays the same for four hours, then the next of six takes its turn. Cards carry no text (only the download mark and line); one caption names the focused card, starting at that card's left edge.
- `Popular new` shelves hold only titles that premiered in the last year. `New and well-rated` movies / series rank that year's releases rated 7.2+ (40+ votes) by rating and age, not popularity. `New seasons` holds older series with an episode in the last six months. `Popular` movies / series fade popularity with age (release date for movies, latest episode date for series) so new popular titles lead while older ones can still fill a short row; `Trending` (on weekly-chart catalogues) keeps its weekly chart order. A shelf with fewer than four titles is left out. These shelves rank the same for every profile.
- **Taste shelves** (free; worked out on the device per profile from watch history, saved titles and thumbs): `Movie picks for you` and `Series picks for you`, about one in five from outside the profile's usual, nothing finished or in `Continue watching`; `Because You Watched` (or `Liked`, after a thumbs up), unwatched first. Never more than two taste shelves in a row. Fewer than three signals: no `Picks`. Built shelves are kept and rebuilt at most once a day, so they don't reshuffle between visits; watching, starting or a thumbs down applies at once. Taste orders the service and mood shelves (not their titles) and nudges Featured.
- `Continue watching` uses the same posters as every other shelf, with a progress line.
- Sync and sync errors show as one quiet line over the banner that never moves content. While loading, the spinner.

## Entry points
- Cold start (when ≥1 playlist is configured and online; offline cold start lands on `Library > Offline`).
- Sidebar → `Home`.
- `BACK` from Detail or Player launched from Home.

## D-pad & runtime checks
- **First shelf:** focusing it, from above or below, keeps the banner fully in view.
- **No jumps:** `LEFT`/`RIGHT` between `Play` and `Details`, or along a shelf, never moves the page. `UP`/`DOWN` moves it only when the next shelf isn't fully in view.
- **Initial focus & framing:** Cold start focuses the Hero primary action with 0px layout shift; Hero artwork, title, and focus border are never clipped at the top or left edges.
- **Direct `Continue Watching` resume:** Clicking any card in `Continue Watching` resumes playback immediately at the saved timestamp (single click to resume), and exiting playback restores focus cleanly to that card with updated progress. Holding OK on the card opens a menu: `Open`, `Mark as watched`, `Remove from Continue Watching`.
- **Reminded shelves:** after `Continue Watching`, reminded titles that are available or past their release date (`Reminded movies` / `Reminded series`). Not on Kids profiles; dismissing the only card moves focus to the next shelf.
- **Card menu:** holding OK on a film or series card (Home, Movies, Series, Library, Search) opens it while OK is still down, and letting go does nothing. `Play`/`Resume`, `Save`/`Saved`, mark watched or not, thumbs, and the download actions that apply (series: `Download next 3 unwatched`); a title not out yet gets `Remind me`/`Reminder set`, `Open`, `Save`/`Saved`; a `Reminded` shelf card offers `Dismiss reminder`. `BACK` closes onto the card. When the choice removes the card, its neighbour takes focus (the next shelf when it was the only one), with no jump to the top and no reload flash.
- **Per-shelf scroll memory:** Scroll right several cards in a shelf, move vertically down 2+ shelves, and return up — the shelf preserves its horizontal position; switching to another top-level destination and returning to Home resets shelf positions cleanly.
- **Copy & visual polish:** Hero and card synopses truncate cleanly (no double ellipses) and posters/backdrops match real aspect ratios with zero broken placeholders.

## What usually lies
- Returning from Detail or Player can leave the vertical feed slightly offset so the top of the Hero or column 0 clips under the collapsed sidebar rail — inspect bounds and a screenshot on return.
- A background sync finishing while the user is browsing Home must never hijack focus back to the Hero.
- **Update label:** one line at the top right while the library updates or after it fails; it goes once the banner has scrolled away, so it never covers a poster. While Home has nothing to focus yet, focus returns to Home's content once it loads, unless the viewer has used the rail.
- **Cold start:** Home paints from `files/home_feed.json` (last Home for this profile) and then refreshes in place. The file holds no stream addresses; channels are stored by key and what's on now is looked up fresh. It is deleted on a profile switch, a Kids allow-list change, a playlist change and after each sync, so it never shows another profile's titles. To check: force-stop, relaunch, and Home should be full with focus on Play in about a second, not a spinner.
- **Rows hold still:** while a card has focus, a finishing update refreshes the cards on screen but never reorders rows or removes the focused card; the new order shows once focus leaves the rows (same on Movies and Series). To check: start an update, move focus to a card deep in Home, wait for it to finish, and focus must still be on that card.
- **Held key:** while a direction key is held, cards that haven't loaded show their title; posters load on release.

## Phones and tablets (`ui/touch/TouchHomeScreen.kt`)
- Same feed as the TV: hero with Play and Details, then type-pure shelves; "On TV" shelves play the channel on tap.
- Press and hold a poster for its menu. Scroll position survives opening a title and coming back, and rotation.
