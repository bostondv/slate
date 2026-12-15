# Search

## What exists
- Top search bar with default-focused primary `Voice` action, text input field, and conditional `× Clear` action.
- Profile-scoped clickable `Recent Searches` chips with a `Clear` action when the query is empty.
- Filter chip bar (`All`, `Movies`, `Series`, `Live`) with a right-aligned result count matching the active filter, above type-pure result rows.

## Entry points
- Sidebar → `Search`.

## D-pad & runtime checks
- **Initial focus:** Opening Search focuses the `Voice` button cleanly.
- **Query matching & resilience:** Searching any known title in the active catalog returns matching Movies, Series, and/or Live TV channels with proper singular/plural labels (`1 result`, `1 channel`). Punctuation, colons, wildcards, hyphens, whitespace, and no-match queries return clean states with 0 database errors.
- **Filter routing & counts:** With results displayed, `DPAD_DOWN` from the search bar lands on the filter chip row (never skipping straight to results). Switching filters (`All` / `Movies` / `Series` / `Live`) updates both visible rows and the top-right result count accurately.
- **Unmount focus continuity:** Clicking `× Clear`, a `Recent Searches` chip, or Recent Searches `Clear` keeps focus inside Search (never escaping to the left sidebar rail).
- **Kids mode isolation:** Under a Kids profile, mature/restricted titles return 0 results and Recent Searches stay isolated from Adult profiles.

## What usually lies
- Clicking any conditionally mounted control (`× Clear`, a Recent chip, or Recent `Clear`) can drop focus to the sidebar rail when the button disappears — always check focused node after clicking.
- Wide search input geometry causes geometric `DPAD_DOWN` focus search to jump past narrow filter chips unless vertical focus routing is explicitly verified.
