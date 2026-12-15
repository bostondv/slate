# SLATE Feature Map

Behavior-level verification index for SLATE (`com.slate.tv`). Open only the file(s) matching your change; for a broad regression sweep, walk this table top to bottom.

## Sweep Order

| # | Surface | File | Covers |
| :-: | :--- | :--- | :--- |
| 1 | Home & Sidebar Rail | [home-rail.md](home-rail.md) | Cold start, hero stage, shelves, rail expand/collapse, scroll preservation |
| 2 | Live TV & 2D Guide | [live-tv-guide.md](live-tv-guide.md) | `Guide`, `All`, `Channels`, `Favorites`, EPG grid, Watch Fullscreen, zapping |
| 3 | Movies, Series, Streaming & Library | [catalog-streaming-library.md](catalog-streaming-library.md) | Sub-nav tabs, 6-col vertical grids, counts, Streaming hub, Library tabs |
| 4 | Search | [search.md](search.md) | Voice default focus, FTS/LIKE queries, filter chips, Recent Searches, Clear |
| 5 | Detail (Movie & Series) | [detail.md](detail.md) | Centered backdrop, Play/Resume/Save, seasons/episodes, More Like This, Back |
| 6 | Video Player | [player.md](player.md) | VOD & Live playback, Media3/VLC toggle, OSD, Audio/Subtitles/OpenSubtitles drawers |
| 7 | Profiles, Kids Mode & PIN | [profiles-kids-pin.md](profiles-kids-pin.md) | Who's watching, Create/Manage Profiles, Kids allowlist, Parental PIN modal |
| 8 | Settings & Wi-Fi QR | [settings-qr.md](settings-qr.md) | Playlists & Sync Now, Playback prefs, Backup/Restore QR modal, About |

## Maintenance Rules

- Keep every file short (~25–45 lines) and behavior-level so an agent can execute it without reading source.
- Each file answers four questions: **What exists**, **Entry points**, **D-pad & runtime checks**, and **What usually lies**.
- Update the matching feature file in the **same commit** whenever a UI flow, tab name, or focus rule changes.
