# Navigation, Shell & History Stack

## What exists
- **Left sidebar rail (`SlateSidebarOverlay`):** 7 destinations (`Search`, `Home`, `Live TV`, `Movies`, `Series`, `Streaming`, `Library`) + bottom `Profile` and `Settings`. Collapses to icon strip when content has focus.
- **Top inline sub-nav (`SubNavBar`):** Shared across `Live TV`, `Movies`, `Series`, `Streaming`, `Library`, and `Settings`. Renders Saville block, section title, horizontal tabs, right-edge fade, and right-aligned tabular status cue.
- **Overlay & Back stack (`SlateRootApp` / `SlateViewModel`):** Priority unwind order: `PlayerScreen` → `PinDialog` → `QrSetupOverlay` (when playlist exists) → `ProfilesScreen` → `detailStack` (arbitrary depth) → non-Home destination (returns to `Home`) → `Home` (exits app).
- **Focus restoration:** `shellFocus` and `detailFocus` (`FocusMemory`), `lastPlayedKey` on Home, and topmost-only `Modifier.trapFocus()`.

## Entry points
- Any screen via `DPAD_LEFT` (rail), `DPAD_UP` (SubNavBar), or `BACK` (overlay/history stack).

## D-pad & runtime checks
- **Sidebar enter/exit:** `DPAD_LEFT` from the leftmost content column on every top-level screen expands the rail onto the active destination; `DPAD_RIGHT` or `BACK` collapses rail and restores content focus.
- **SubNavBar active-tab entry:** From content on ANY non-first tab (`Live TV → All`, `Movies → Genres`, `Library → Saved`, `Settings → Playback`), pressing `DPAD_UP` focuses the currently active tab (verify with `DPAD_CENTER` that it stays on that tab instead of switching to tab 0).
- **Detail history stack:** Open Home → Detail A → `More Like This` Detail B → `More Like This` Detail C → `BACK` pops C → B (with focus restored) → `BACK` pops B → A → `BACK` returns to Home.
- **Destination Back:** From `Movies`, `Series`, `Live TV`, `Search`, `Streaming`, `Library`, or `Settings` (with empty `detailStack`), `BACK` navigates to `Home` and clears stale `shellFocus`.
- **Topmost modal trap:** When `PinDialog` opens over `ProfilesScreen` or `PlayerDrawer` opens over `PlayerOsd`, only the topmost layer traps focus.

## What usually lies
- `focusProperties` attached to a `Column` without `.focusGroup()` leaks onto child `SubNavBar` focus groups and traps `DPAD_UP`.
- `focusRestorer` on `SubNavBar` can silently restore tab 0 instead of `selectedTab`; always test `DPAD_UP` + `DPAD_CENTER` on a non-first tab.
- Stacked `Modifier.trapFocus()` modifiers on two visible overlays break focus completely; verify topmost-only gating whenever adding a modal.
