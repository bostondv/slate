# Streaming Hub

## What exists
- `ProvidersScreen` (`Streaming` in sidebar): `SubNavBar` with major streaming provider tabs (e.g. Netflix, Apple TV+, Disney+, Prime Video, Max, etc.) + right-edge fade before status cue.
- Per-provider type-pure shelves ordered with newest / popular releases first (separate Movies and Series rows, never mixed).

## Entry points
- Sidebar → `Streaming`.

## D-pad & runtime checks
- **Provider tab switching:** Move across provider tabs via `DPAD_LEFT`/`RIGHT` + `DPAD_CENTER` — shelves update to titles matched to that streaming provider, with newest/popular releases surfaced first.
- **SubNav `DPAD_UP`:** From shelf row 0 on a non-first provider tab, `DPAD_UP` returns to the active provider tab (not tab 0).
- **Rail entry & Detail launch:** `DPAD_LEFT` from col 0 of any provider shelf enters the left sidebar rail; clicking a poster opens `DetailScreen` and `BACK` restores focus cleanly to the shelf.
- **Right-edge fade & empty states:** Long provider tab strips fade cleanly on the right without colliding with the status cue; providers with 0 matched titles render a clean empty state instead of a blank screen.

## What usually lies
- Provider matching depends on the TMDB snapshot watch-provider bitmask; after a fresh sync or Kids switch, confirm provider shelves respect Kids allowlist filtering.
