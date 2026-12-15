# Navigation, Shell & History Stack

## What exists
- **Collapsible left sidebar rail:** 7 destinations (`Search`, `Home`, `Live TV`, `Movies`, `Series`, `Streaming`, `Library`) plus bottom `Profile` and `Settings`. Collapses to a slim icon strip while browsing content.
- **Top inline sub-nav bar:** Shared across multi-tab surfaces (`Live TV`, `Movies`, `Series`, `Streaming`, `Library`, `Settings`), showing section accent block, title, horizontal tabs with right-edge fade, and a right-aligned tabular status cue.
- **Back & overlay unwind stack:** Always unwinds one layer at a time: Player overlays → Player exit → PIN modal → QR modal (when ≥1 playlist exists) → Profiles screen → Detail history stack (arbitrary depth) → top-level content opens the left sidebar rail → rail `BACK` on Home exits app.
- **Focus invariants:** Every focused control displays a crisp, unclipped high-contrast focus ring with 0px layout shift; returning from any overlay or rail restores focus cleanly to the prior content element.

## Entry points
- Any screen via `DPAD_LEFT` (rail), `DPAD_UP` (sub-nav bar), or `BACK` (overlay/history unwind).

## D-pad & runtime checks
- **Sidebar enter/exit:** `DPAD_LEFT` from the leftmost column on any top-level screen expands the rail onto the active destination; `DPAD_RIGHT` collapses the rail and restores content focus without clipping the first column.
- **`BACK` from top-level content:** On any top-level destination (`Home`, `Search`, `Live TV`, `Movies`, `Series`, `Streaming`, `Library`, `Settings`) with no open modal or Detail screen, pressing `BACK` opens the left sidebar rail focused on the current destination.
- **Sub-nav active-tab entry:** From content on any non-first tab (e.g. `Live TV → All`, `Movies → Genres`, `Library → Saved`, `Settings → Playback`), pressing `DPAD_UP` focuses the currently active tab — confirm by pressing `DPAD_CENTER` that the screen stays on that tab.
- **Detail history stack:** Open Detail A → related title Detail B → related title Detail C → `BACK` pops C → B (focus restored) → `BACK` pops B → A → `BACK` returns to the origin screen.
- **Modal focus trapping:** When any modal sits over another screen or overlay (e.g. PIN over Profiles, drawer over player OSD), only the topmost modal accepts D-pad input.

## What usually lies
- Entering a sub-nav bar from below can silently focus the first tab instead of the active tab; always confirm with `DPAD_UP` followed by `DPAD_CENTER`.
- Stacked modals can leak D-pad events onto the background scrim or freeze focus completely if more than one layer traps focus simultaneously.
- Focus rings at viewport edges (top of screen, left edge next to collapsed rail) can clip slightly even when the element itself is focusable — verify in a screenshot.
