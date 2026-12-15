# Streaming Hub

## What exists
- Top sub-nav tabs for major streaming services (e.g. Netflix, Apple TV+, Disney+, Prime Video, Max) with right-edge fade before the status cue.
- Per-provider type-pure horizontal shelves surfacing the newest and most popular releases first (separate Movies and Series shelves, never mixed).

## Entry points
- Sidebar → `Streaming`.

## D-pad & runtime checks
- **Provider switching:** Navigating across provider tabs updates shelves to titles available on that provider, with recent/popular titles front-loaded.
- **Sub-nav & rail navigation:** `DPAD_UP` from shelf row 0 on any non-first provider tab lands on the active provider tab; `DPAD_LEFT` from column 0 opens the left sidebar rail.
- **Detail round-trip:** Opening a title from a provider shelf and pressing `BACK` restores focus cleanly to that shelf card.
- **Overflow & empty states:** Long provider tab strips fade cleanly without colliding with the right-aligned status cue; providers with 0 matched titles show a clean empty state rather than a blank canvas.
- **Kids filtering:** Under a Kids profile, provider shelves strictly enforce Kids allowlist filtering.

## What usually lies
- Switching between Adult and Kids profiles can leave cached Adult shelves visible on Streaming until reloaded — verify provider content immediately after a profile switch.
