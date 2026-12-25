# Library

## What exists
- One page (no tabs) of shelves with counts: continue watching, coming up, saved, coming soon, favorite channels and history, all scoped to the active profile. Empty library shows one left-aligned message.
- **`Coming up`:** series saved, or watched in the last six months, whose next episode airs within 45 days, soonest first (`S23 E7` over `7 January`). OK opens the show. Hidden when empty.
- **`Series coming soon` / `Movies coming soon`:** saved titles the playlist doesn't have, with their date, or `Not added yet` once out. They move to `Saved` by themselves when a playlist update brings them. Never shown to Kids.

## Entry points
- Sidebar → `Library`.

## D-pad & runtime checks
- **Favorite channels:** follow the order set in Live TV → Favorites; channel up/down from one steps through the favorites in that order.
- **Profile isolation:** Switching between Adult and Kids profiles isolates `Continue Watching`, `Saved`, `History`, and `Channels` completely.
- **Direct `Continue Watching` resume:** Clicking a `Continue Watching` item resumes playback immediately at the saved timestamp; exiting playback updates progress and returns focus to that card (the first card if the title finished). Holding OK opens the card menu (see home-rail.md). `History` cards open Detail.
- **Removed from Continue Watching:** it leaves `Continue Watching` here and on Home but stays in `History`, its page still offers `Resume`, and watching it again brings it back.
- **Round-trip persistence:**
  - Watching a VOD title past the resume threshold adds it to `Continue Watching` and `History`.
  - Saving a title on Detail adds it to `Saved`; unsaving removes it cleanly without losing focus.
  - Favoriting a Live TV channel adds it to `Channels`, and clicking it launches live playback.
  - All library state survives a cold app restart.
- **Saved coming titles:** save one from `Coming soon`, open Library, unsave it from its page: the shelf updates on return without losing focus. It survives a cold restart.
- **Navigation & empty states:** `DPAD_LEFT` from column 0 opens the sidebar rail; an empty Library still reaches the rail.

## What usually lies
- An empty Library can leave zero focusable elements if focus doesn't fall back to the rail.
- Removing the currently focused item (unsaving or unfavoriting) can drop focus unless focus transfers to a neighboring card.
