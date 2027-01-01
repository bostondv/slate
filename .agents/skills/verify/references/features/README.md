# SLATE Feature Map

Evergreen, behavior-level verification map for SLATE (`com.slate.tv`). Open only the file(s) matching your change; for a broad regression sweep, walk this table top to bottom and finish with [multi-surface-journeys.md](multi-surface-journeys.md).

## Sweep Order

| # | Surface | File | Covers |
| :-: | :--- | :--- | :--- |
| 1 | Navigation, Shell & History Stack | [navigation-shell.md](navigation-shell.md) | Sidebar rail, top sub-nav bars, Back unwind & rail open, Detail history stack, focus restoration & modal trapping |
| 2 | Onboarding & Phone Companion | [onboarding-qr-companion.md](onboarding-qr-companion.md) | First-run QR setup, mobile companion web form (Xtream/M3U), encrypted backup export/restore, reinstall persistence |
| 3 | Sync & Catalog Health | [sync-catalog-health.md](sync-catalog-health.md) | Non-blocking startup sync, manual Sync Now/All, TMDB caching, partial-sync isolation, multi-playlist merging |
| 4 | Home & Shelves | [home-rail.md](home-rail.md) | Cold start, Hero banner, type-pure shelves, direct Continue Watching resume, per-row scroll preservation |
| 5 | Live TV & 2D Guide | [live-tv-guide.md](live-tv-guide.md) | `Guide`, `All`, `Channels` + category chips, `Favorites`, sticky EPG, Watch Fullscreen, Start from Beginning in VOD, zapping |
| 6 | Movies & Series VOD | [movies-series-vod.md](movies-series-vod.md) | `Discover`, `Genres`, `Streaming`, `All`, uncapped vertical grids, accurate media-type & Kids counts, Kids category filtering |
| 7 | Library | [library.md](library.md) | `Continue Watching` (direct resume), `Saved`, `History`, `Channels`, profile isolation & persistence round-trips |
| 8 | Search | [search.md](search.md) | Voice-first focus, on-screen keys, grouped results, recent searches, focus return |
| 9 | Detail (Movie & Series) | [detail.md](detail.md) | Backdrop & metadata, `Play`/`Resume`/`Save`, `Sources` picker, Seasons/Episodes, recursive `More Like This` stack |
| 10 | Video Player | [player.md](player.md) | VOD & Live playback, Media3/FFmpeg/VLC, player line & controls, settings panel, channel/episode rows, `Up Next`, backgrounding, error recovery |
| 11 | Profiles, Kids Mode & PIN | [profiles-kids-pin.md](profiles-kids-pin.md) | `Who's watching?`, Create/Manage Profiles, Adult PIN management, Kids avatars/allowlist, PIN retry/cancel & trapping |
| 12 | Settings | [settings.md](settings.md) | `Sources`, `Playback` (languages, audio decode, fallback engine, zap debounce), `Backup`, `About` |
| 13 | Multi-Surface Journeys | [multi-surface-journeys.md](multi-surface-journeys.md) | End-to-end living-room journeys spanning multiple surfaces and restart/persistence round-trips |

Scripted flows for the main journeys, named after these files, are in [tools/e2e](../../../../../tools/e2e/README.md).

## Maintenance Rules

- **Evergreen & behavior-level:** Describe intended user-facing behavior, never internal class/modifier names, ticket IDs, past-bug workarounds, or specific playlist titles.
- **Short & actionable:** Keep each file ~25–35 lines answering four questions: **What exists**, **Entry points**, **D-pad & runtime checks**, and **What usually lies**.
- **Updated with code:** Update the matching feature file in the same commit whenever intended UX, tabs, or navigation rules change.
