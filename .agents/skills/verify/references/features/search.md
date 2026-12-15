# Search

## What exists
- Search bar with default-focused primary `Voice` button, text input (`BasicTextField`), and `× Clear` button.
- Profile-scoped clickable `Recent Searches` chips + `Clear` action when query is empty.
- Filter chip row (`All`, `Movies`, `Series`, `Live`) + top-right filtered result count + type-pure result rows.

## Entry points
- Sidebar → `Search`.

## D-pad & runtime checks
- **Default focus:** Opening Search focuses `Voice` button.
- **Query & FTS/LIKE fallback:** Enter `"Bluey"` → returns both Series (`Bluey`) and Live TV (`1 channel` singular, not `1 channels`). Special chars (`"a:b"`, `"test*"`, `"spider-man"`, `"   "`) produce 0 SQLite/FTS errors.
- **Filter chip routing:** With results visible, `DPAD_DOWN` from the Search input / Voice bar lands on the `All / Movies / Series / Live` filter row (never skips straight to results).
- **Filtered count:** Switching `All` → `Series` → `Movies` updates the top-right count to match the active filter (`1 result`, `0 results`, etc.).
- **Unmount focus safety:** Clicking `× Clear`, a `Recent Searches` chip, or Recent Searches `Clear` keeps focus inside Search (never escapes to the left sidebar rail).

## What usually lies
- Clicking any button that conditionally unmounts itself (`× Clear`, Recent chip, Recent `Clear`) causes Compose to drop focus to the left sidebar unless focus is transferred before state clears.
- Wide search input geometry causes Compose 2D focus search to skip narrow filter chips unless `focusProperties { down = ... }` is explicitly wired.
