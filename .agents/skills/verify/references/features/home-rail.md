# Home & Shelves

## What exists
- Full-bleed `16:9` centered Hero stage (featured title, metadata, concise synopsis, `Play` and `More Info` actions) above type-pure horizontal shelves (`Continue Watching`, `On TV Right Now`, Movies shelves, Series shelves).
- Each horizontal shelf contains exclusively one media type (`Live TV`, `Movies`, or `Series`) and preserves its horizontal scroll position during vertical browsing.

## Entry points
- Cold start (when ≥1 playlist is configured).
- Sidebar → `Home`.
- `BACK` from Detail or Player launched from Home.

## D-pad & runtime checks
- **Initial focus & framing:** Cold start focuses the Hero primary action with 0px layout shift; Hero artwork, title, and focus border are never clipped at the top or left edges.
- **Direct `Continue Watching` resume:** Clicking any card in `Continue Watching` resumes playback immediately at the saved timestamp (single click to resume), and exiting playback restores focus cleanly to that card with updated progress. Holding OK on the card opens Detail.
- **Per-shelf scroll memory:** Scroll right several cards in a shelf, move vertically down 2+ shelves, and return up — the shelf preserves its horizontal position; switching to another top-level destination and returning to Home resets shelf positions cleanly.
- **Copy & visual polish:** Hero and card synopses truncate cleanly (no double ellipses) and posters/backdrops match real aspect ratios with zero broken placeholders.

## What usually lies
- Returning from Detail or Player can leave the vertical feed slightly offset so the top of the Hero or column 0 clips under the collapsed sidebar rail — inspect bounds and a screenshot on return.
- A background sync finishing while the user is browsing Home must never hijack focus back to the Hero.
