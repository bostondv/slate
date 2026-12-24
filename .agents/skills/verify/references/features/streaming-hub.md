# Streaming Hub

## What exists
- Top sub-nav tabs for major streaming services (e.g. Netflix, Apple TV+, Disney+, Prime Video, Max) each with its color block.
- Two shelves per provider, `Series` and `Movies`, newest and popular first. No hero.

## Entry points
- Sidebar → `Streaming`.

## D-pad & runtime checks
- **Provider switching:** Navigating across provider tabs updates shelves to titles available on that provider, with recent/popular titles front-loaded.
- **Sub-nav & rail navigation:** `DPAD_UP` from shelf row 0 on any non-first provider tab lands on the active provider tab; `DPAD_LEFT` from column 0 opens the left sidebar rail.
- **Detail round-trip:** Opening a title from a provider shelf and pressing `BACK` restores focus cleanly to that shelf card.
- **Overflow & empty states:** Long provider tab strips scroll cleanly; providers with 0 matched titles show a clean empty state rather than a blank canvas.
- **Kids filtering:** Under a Kids profile, provider shelves strictly enforce Kids allowlist filtering.

## What usually lies
- Switching between Adult and Kids profiles can leave cached Adult shelves visible on Streaming until reloaded — verify provider content immediately after a profile switch.
