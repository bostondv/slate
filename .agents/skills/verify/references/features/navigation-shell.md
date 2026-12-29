# Navigation, Shell & History Stack

## What exists
- **Collapsible left sidebar rail:** 6 destinations (`Search`, `Home`, `Live TV`, `Movies`, `Series`, `Library` — tinted live red while a recording is active) plus bottom optional `Update` (direct builds when an update is available), optional `Get Premium` (direct builds only when `!plan.premium && plan.premiumAvailable && !isKids`), `Profile`, and `Settings`. Collapses to a slim icon strip while browsing content.
- **Play builds (`-Pslate.store=play`, unless also `-Pslate.saving=on`) do not record or download:** no `Offline` or `Scheduled` tabs in `Library`, no record actions on channels, the guide or the player, no `Downloads and recording` settings section, no `Network Folder` tab on the phone page, and Premium copy leaves recording out.
- **Screen header:** title, quiet count and text tabs on `Live TV`, `Movies`, `Series`, and `Library` (`Saved`, `Offline`, `Scheduled`). The line under the selected tab is red, green and blue. `Settings` has no tabs.
- **Back & overlay unwind stack:** Always unwinds one layer at a time: Player overlays → Player exit → PIN modal → Premium buy overlay (step 2 returns to step 1, step 1 closes) → QR modal (when ≥1 playlist exists) → Profiles screen → Detail history stack (arbitrary depth) → top-level content opens the left sidebar rail → rail `BACK` on Home exits app.
- **Focus invariants:** Focused rows, buttons and tabs fill white; focused artwork gets a white ring; 0px layout shift; returning from any overlay or rail restores focus cleanly to the prior content element.

## Entry points
- Any screen via `DPAD_LEFT` (rail), `DPAD_UP` (sub-nav bar), or `BACK` (overlay/history unwind).

## D-pad & runtime checks
- **Sidebar enter/exit:** `DPAD_LEFT` from the leftmost column on any top-level screen expands the rail onto the active destination; `DPAD_RIGHT` collapses the rail and restores content focus without clipping the first column.
- **Ends of rows:** `DPAD_RIGHT` on the last card, tab or button of a row does nothing. On a title page `DPAD_LEFT` on the first does nothing either.
- **`BACK` from top-level content:** On any top-level destination (`Home`, `Search`, `Live TV`, `Movies`, `Series`, `Library`, `Settings`) with no open modal or Detail screen, pressing `BACK` opens the left sidebar rail focused on the current destination.
- **Sub-nav active-tab entry:** From content on any non-first tab (e.g. `Live TV → All`, `Movies → Genres`, `Series → All`), pressing `DPAD_UP` focuses the currently active tab — confirm by pressing `DPAD_CENTER` that the screen stays on that tab.
- **Detail history stack:** Open Detail A → related title Detail B → related title Detail C → `BACK` pops C → B (focus restored) → `BACK` pops B → A → `BACK` returns to the origin screen. Person pages are entries on the same stack (A → face → title B → `BACK` → `BACK` lands on that face on A).
- **Modal focus trapping:** When any modal sits over another screen or overlay (e.g. PIN over Profiles, drawer over player OSD), only the topmost modal accepts D-pad input.

## What usually lies
- Entering a sub-nav bar from below can silently focus the first tab instead of the active tab; always confirm with `DPAD_UP` followed by `DPAD_CENTER`.
- Stacked modals can leak D-pad events onto the background scrim or freeze focus completely if more than one layer traps focus simultaneously.
- Focus rings at viewport edges (top of screen, left edge next to collapsed rail) can clip slightly even when the element itself is focusable — verify in a screenshot.
