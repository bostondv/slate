# Library

## What exists
- One page (no tabs) of shelves with counts: continue watching, coming up, reminded, saved, favorite channels and history, all scoped to the active profile. Empty library shows one left-aligned message.
- **`Coming up`:** series saved, or watched in the last six months, whose next episode airs within 45 days, or whose new season starts within a year, soonest first (`S23 E7` or `Season 4` over `January 7`). OK opens the show. Hidden when empty.
- **`Reminded movies` / `Reminded series`:** titles with a reminder, ahead of `Saved`: `Now available`, `Season N is out`, `S2 E5 is out`, `Not added yet` or the date, each with a `Reminded` badge. They stay past the release date until watched or started, dismissed (hold OK, `Dismiss reminder`) or toggled off. Separate from `Saved`. Never shown to Kids.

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
- **Reminders:** set one from `Coming soon`, open Library, turn it off from its page: the shelf updates on return without losing focus. It survives a cold restart.
- **Navigation & empty states:** `DPAD_LEFT` from column 0 opens the sidebar rail; an empty Library still reaches the rail.

## What usually lies
- An empty Library can leave zero focusable elements if focus doesn't fall back to the rail.
- Removing the currently focused item (unsaving or unfavoriting) can drop focus unless focus transfers to a neighboring card.
