# Sync & Catalog Health

## What exists
- **Startup background auto-refresh:** Non-blocking refresh on cold launch with `ETag` (`If-None-Match`) TMDB snapshot caching (`TmdbSnapshotClient`).
- **Manual sync:** Per-playlist `Sync Now` and global `Sync All Playlists` in `Settings → Playlists`.
- **Xtream & M3U ingestion (`XtreamClient` / `CatalogSyncer`):** Handles JSON object maps, `direct_source`, `#EXTGRP`, unquoted attributes, `/live/`/`.m3u8`/`.ts` stream priority, and EPG XMLTV parsing.
- **Atomic search index & section isolation:** `MOVIE` and `SERIES` catalogs replace independently only on section success; `search_index` swaps atomically inside one Room transaction.
- **Multi-playlist merging:** Deduplicates matched VOD titles across playlists and attaches multiple selectable stream sources (`Sources (N)`).

## Entry points
- Cold start with an existing playlist (background sync).
- `Settings → Playlists → Sync Now` / `Sync All Playlists`.

## D-pad & runtime checks
- **Non-blocking startup:** Home renders cached feed immediately during background sync with focus on Hero `Play`, zero ANR, and zero focus steal when sync completes.
- **Partial-sync safety:** If a single section fails (e.g. `SocketTimeoutException` on Series or EPG), existing rows for that section remain intact — Series count never drops to `0`, and `Last sync error` surfaces clearly in `Settings → Playlists`.
- **Search index freshness:** After sync finishes, searching a known Movie, Series, and Live channel returns hits immediately (both FTS5 and SQL `LIKE` fallback) with 0 Room/SQLite errors in logcat.
- **EPG cleanliness:** Synced XMLTV descriptions render without stray `Â` (`\u00C2`) mojibake.

## What usually lies
- A sync can appear green while silently wiping `SERIES` or leaving `search_index` empty if one endpoint times out — always verify `Movies`, `Series`, `Live TV`, and `Search` counts after sync.
- Check logcat for `Room`, `SQLiteException`, and `CatalogSyncer` warnings even when UI doesn't crash.
