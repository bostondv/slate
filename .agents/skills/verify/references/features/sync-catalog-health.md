# Sync & Catalog Health

## What exists
- **Non-blocking startup refresh:** Cold start renders cached catalog data immediately. Playlists, EPG and the snapshot refresh only when older than a day (or after an app update), once Home is idle; an empty library syncs at once.
- **Account sync:** A linked TV sends changes shortly after they settle and pulls on return to the app.
- **Taste picks sync:** A linked Premium account shares each profile's daily taste shelves (`picks`, two records per profile: `MOVIE` and `SERIES`) and recommendations reset time. Devices check the account before a due rebuild without blocking on the network; fresh synced picks are reused as-is, and short rows fill locally without syncing back. Free and unlinked devices stay local.
- **Catalogue source:** fixed per build with `-Pslate.catalogue` (TheTVDB unless set). After updating to a build with another source, the first update replaces the whole catalogue; artwork addresses should all be the new source's (`image.tmdb.org` or `artworks.thetvdb.com`). Every title in Continue Watching and My List must still be there and open the same film or series, including after removing a playlist and adding it again.
- **Extras files (TheTVDB builds):** cast, trailers, coming titles and next episodes load after the sync, on their own daily schedule, and never hold up Home. `logcat -s TitleExtras` says how long each load took or why it failed. A failed download keeps the rows already there; a fresh install offline loads the bundled copies. A build with another source or none has empty tables.
- **Plex libraries:** movie and show libraries merge into Movies and Series; a title the IPTV playlist also has appears once and plays from Plex. Unmatched titles show the server's own artwork.
- **Jellyfin libraries and Live TV:** movie, show and mixed libraries merge the same way, matched by TMDB, IMDb or TheTVDB id. Server Live TV channels appear under `Jellyfin Live TV`; leaving a channel closes its tuner.
- **Emby libraries and Live TV:** as for Jellyfin; its channels appear under `Emby Live TV`.
- **Shared Folder (SMB):** `.mkv .mp4 .m4v .ts .avi .mov` files named `Movie Name (2021)` or `Show Name/Season 01/Show Name S01E02` merge into Movies and Series and play from the share ahead of Plex, Jellyfin, Emby and IPTV. Unmatched titles show `poster.jpg` / `fanart.jpg` from their folder. `.srt .vtt .ass` files beside a video are offered as subtitles.
- **Manual sync controls:** Per-playlist `Sync Now` and global `Sync All Playlists` in `Settings → Sources`.
- **Resilient multi-format ingestion:** Supports Xtream Codes and M3U playlists plus XMLTV EPG feeds, handling varied server formats, clean UTF-8 text decoding, and multi-playlist title deduplication into selectable stream sources.
- **Fault-isolated updates:** Movies, Series, Live TV, and EPG update independently on section success, and the search index updates atomically so partial network failures never wipe existing library data.

## Entry points
- Cold start with an existing playlist.
- `Settings → Sources → Sync Now` / `Sync All Playlists`.

## D-pad & runtime checks
- **Non-blocking startup:** Home renders cached shelves immediately during background refresh with focus intact, zero ANR, and zero focus steal when sync completes.
- **Partial failure resilience:** If a section fails or times out (or network drops mid-sync), previously synced sections remain populated, search stays functional, and a clear sync error surfaces in `Settings → Sources`.
- **Search & catalog consistency:** After a sync completes, Movies, Series, and Live TV counts are populated and searching known titles returns results immediately with 0 database errors in logcat.
- **Text encoding hygiene:** Synced titles, synopses, and EPG descriptions render clean UTF-8 punctuation with no mojibake or broken entities.

## What usually lies
- A sync can finish without crashing while silently zeroing out one media type or leaving the search index stale — always spot-check Movies, Series, Live TV, and Search after sync.
- Check logcat for database, parser, or network errors even when the UI looks populated from cache.
