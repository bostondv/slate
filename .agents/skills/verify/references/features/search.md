# Search

## What exists
- A large microphone button beside the query, which takes first focus; voice starts only when it is pressed.
- One row of letter keys with space, `123`/`abc` and delete. A hardware keyboard types too.
- With an empty query: up to twelve recent searches in two columns, then `Clear history`, per profile. Under them, for a profile with three or more signals, `Movie picks for you` and `Series picks for you`; typed results are not personalized.
- With a query: results grouped as `Movies`, `Series` and `Live TV` with counts, and a caption under the focused poster once focus is in the results. Live cards show the current show.

## Entry points
- Sidebar → `Search`, or the remote's voice search.

## D-pad & runtime checks
- **Order:** mic → `DOWN` keys → `DOWN` history or results; `UP` reverses.
- **Picks:** `DOWN` from `Clear history` enters the first picks row, and the focused row moves to the top; `UP` returns to `Clear history` (the keys when there is no history). `LEFT` from a row's first poster goes to the sidebar.
- **Long rows:** hold `RIGHT` along a group: the row glides with the focused poster and never jumps.
- **Groups:** `DOWN`/`UP` move between result groups and keep the focused group in view.
- **Return:** open a title, press `BACK`, and the same poster has focus.
- **`BACK`:** with a query, clears it and focuses the mic; with none, goes to the sidebar.
- **Matching:** punctuation, wildcards, spaces and no-match queries give clean states with no database errors.
- **Kids mode:** restricted titles and channels give no results, and history stays per profile.

## What usually lies
- `BACK` pressed while a detail page is still loading must close the detail, not clear the query behind it.
- Results replace history as you type; check focus is still on a key afterwards.

## Phones and tablets (`ui/touch/TouchSearchScreen.kt`)
- The keyboard opens on an empty search; results follow typing with the TV rules (2 characters, 200ms).
- The microphone uses the system speech recogniser. Recent searches show until a query is typed (and under results on a tablet), with the two picks rows under them before typing.
- Results are grouped as Movies, Series and Live TV; tapping a channel plays it.
