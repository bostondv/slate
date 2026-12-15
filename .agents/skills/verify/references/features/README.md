# SLATE Feature Map

Behavior-level verification index for SLATE (`com.slate.tv`). Open only the file(s) matching your change; for a broad regression sweep, walk this table top to bottom and finish with [multi-surface-journeys.md](multi-surface-journeys.md).

## Sweep Order

| # | Surface | File | Covers |
| :-: | :--- | :--- | :--- |
| 1 | Navigation, Shell & History Stack | [navigation-shell.md](navigation-shell.md) | Sidebar rail, `SubNavBar` top bars, `BackHandler` priority, `detailStack`, `FocusMemory`, modal `trapFocus` |
| 2 | Onboarding & Phone Companion | [onboarding-qr-companion.md](onboarding-qr-companion.md) | First-run QR setup, mobile companion web form (Xtream/M3U), encrypted backup export/restore, reinstall persistence |
| 3 | Sync & Catalog Health | [sync-catalog-health.md](sync-catalog-health.md) | Background startup sync, manual Sync Now/All, TMDB `ETag` snapshot, partial-sync isolation, multi-playlist merging |
| 4 | Home & Shelves | [home-rail.md](home-rail.md) | Cold start, `HeroStage`, type-pure shelves, per-carousel scroll preservation, return focus |
| 5 | Live TV & 2D Guide | [live-tv-guide.md](live-tv-guide.md) | `Guide`, `All`, `Channels` + category chips, `Favorites`, sticky EPG, `Watch Fullscreen`, `Start from Beginning in VOD`, zapping |
| 6 | Movies & Series VOD | [movies-series-vod.md](movies-series-vod.md) | `Discover`, `Genres`, `Browse All`, uncapped 6-col grids, media-type & Kids counts, Kids category filtering |
| 7 | Streaming Hub | [streaming-hub.md](streaming-hub.md) | Provider tabs (Netflix, Apple TV+, Disney+, etc.), newest-first rows, right-edge fade, empty states |
| 8 | Library | [library.md](library.md) | `Continue Watching`, `Saved`, `History`, `Channels`, save/favorite/watch-progress round-trips |
| 9 | Search | [search.md](search.md) | Default `Voice` focus, FTS/LIKE & special chars, filter chips & filtered counts, Recent Searches, unmount focus safety |
| 10 | Detail (Movie & Series) | [detail.md](detail.md) | Backdrop/metadata (`GENRES`/`STARRING`), `Play`/`Resume`/`Save`, `Sources (N)` picker, Seasons/Episodes, `More Like This` stack |
| 11 | Video Player | [player.md](player.md) | VOD & Live playback, Media3/FFmpeg/VLC, OSD, `Sources`/`Audio`/`Subtitles`/`OpenSubtitles`, `Up Next`, errors, hidden shortcuts |
| 12 | Profiles, Kids Mode & PIN | [profiles-kids-pin.md](profiles-kids-pin.md) | `Who's watching?`, Create/Manage Profiles, Adult PIN editing, Kids avatars/allowlist, stacked `PinDialog` |
| 13 | Settings | [settings.md](settings.md) | `Playlists`, `Playback` (languages, FFmpeg decode, VLC fallback, zap debounce), `Backup` (QR modal), `About` |
| 14 | Multi-Surface Journeys | [multi-surface-journeys.md](multi-surface-journeys.md) | End-to-end living-room journeys spanning 3+ surfaces and restart/persistence round-trips |

## Maintenance Rules

- Keep every file short (~25–40 lines) and behavior-level so an agent can execute it without reading source.
- Each file answers four questions: **What exists**, **Entry points**, **D-pad & runtime checks**, and **What usually lies**.
- Update the matching feature file in the **same commit** whenever a screen's behavior, tabs, or focus rules change.
