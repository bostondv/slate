# SLATE — Architecture & Engineering North Star

This document is the technical north star for developing SLATE. Every feature, refactor, and bug fix must satisfy the architectural boundaries and speed/quality bars defined here.

---

## 1. System Architecture

SLATE is a strict **Bring-Your-Own-Playlist (BYOP)** native Android TV / Google TV app. All catalog matching, deduplication, ranking, search, and playback happen **on-device**. Developer infrastructure serves only a static, daily title catalogue (`catalog.json.gz`), its ratings (`ratings.json.gz`), cast, trailers and coming titles (`extras.json.gz`) and next episodes (`episodes.json.gz`).

```mermaid
flowchart TD
    subgraph Sources["External & Local Inputs"]
        XT["Xtream Codes / M3U<br/>& XMLTV EPG"]
        CAT["Daily title catalogue<br/>(ETag-cached .json.gz)"]
        OSUB["SubDL Subtitle Proxy<br/>(Cached SRT/VTT)"]
        QR["Local Wi-Fi Setup<br/>(NanoHTTPD :8765)"]
    end

    subgraph Data["Data & Sync Layer (data/)"]
        SYNC["CatalogSyncer<br/>(Isolated Live/Movie/Series)"]
        MATCH["CatalogMatcher<br/>(Dedup & Quality Score)"]
        DB[("Room SQLite<br/>WAL + FTS4")]
    end

    subgraph Domain["Domain Layer (domain/)"]
        ROW["RowEngine & RankingEngine<br/>(Type-Pure Shelves)"]
        KIDS["KidsFilter<br/>(Strict G/PG/TV-Y Allowlist)"]
    end

    subgraph Presentation["10-Foot TV UI & Playback (ui/, player/)"]
        UI["Compose for TV<br/>(Shell, Detail, Profiles, Guide)"]
        PLAY["SlatePlayerManager<br/>(Media3 + FFmpeg / LibVLC)"]
    end

    XT --> SYNC
    CAT --> SYNC
    QR --> DB
    SYNC --> MATCH --> DB
    DB --> ROW --> UI
    DB --> KIDS --> UI
    UI --> PLAY
    OSUB --> PLAY
```

### Package Boundaries

| Package | Responsibility | Must NOT Do |
| :--- | :--- | :--- |
| `data/remote` | Streaming HTTP/JSON/XMLTV/M3U/Stalker/Subtitle clients (`XtreamClient`, `StalkerClient`, `TmdbSnapshotClient`, `XmltvParser`, `SubtitleClient`, `LocalQrSetupServer`). All but `LocalQrSetupServer` are in `:slate-core` over Ktor; `jvmSharedMain` (Android and JVM) adds `OkHttpClient` factories under the same names | Hold UI state, write directly to Room, or buffer multi-MB payloads in RAM |
| `data/cloud` | Account server client, protocol cryptography, entitlement check, linking, free-tier check (`AccountRepository`; contract: the server's `PROTOCOL.md`). Protocol crypto, entitlement check and transport are in `:slate-core` (Apple AES-GCM and P-256 are not implemented yet) | Block the UI, fail anything because the server is down, or send playlist details unencrypted |
| `data/sync` | `SyncEngine`/`SyncStore` (account sync over portable keys, state in `sync_state`), encrypted backup, Trakt. The engine and backup codec are in `:slate-core`; `SyncStore` implements `SyncRecords` and Room's `SyncDao` implements `SyncLedger` | Delete local data on a first link |
| `data/db` | In `:slate-core` (`commonMain`): Room KMP `SlateDatabase` (WAL + FTS4), entities, DAOs, migrations, schema exports (`slate-core/schemas/`). Android opens it on the framework SQLite (`getInstance`), Apple and the JVM with the bundled one (`openSlateDatabase`); common code writes transactions with `writeTransaction` | Perform network I/O or UI formatting |
| `data/repo` | `SlateRepository`, `UserActivityStore` — single source of truth & sync orchestration. `CatalogSyncer`, `CatalogWriter`, `TitleLinks`, `TitleExtrasStore` and `UpcomingReads` are in `:slate-core`; `:app` supplies the syncer's preferences, addresses and personal sources | Expose raw DAOs to UI or block main thread |
| `data/sync` | Encrypted `.slate` household backup/restore (`AES-256-GCM` + `PBKDF2WithHmacSHA256`) | Transmit credentials unencrypted or to third-party servers |
| `domain` | In `:slate-core` (`commonMain`, also built for iOS/tvOS; `contracts` and `CatalogSource.current` stay in `:app`): pure Kotlin models, contracts, `CatalogMatcher`, `RowEngine`, `RankingEngine`, `LiveCuration`, `KidsFilter`, `TitleNormalizer` | Import Android `Context`, Compose, or Room DAOs |
| `player` | `SlatePlayerManager`, `VlcFallbackEngine`, `PlayerScreen`, `PlayerOsd`, `PlayerDrawer` | Leak player surfaces or open two concurrent IPTV streams |
| `ui/touch` | The phone and tablet shell and screens (`TouchRootApp`, `FormFactor`). Shares `SlateViewModel`, repositories, `ui/RootWiring.kt` and `player/PlayerSession` with the TV; `MainActivity` picks the shell by device | Copy TV logic instead of sharing it, or run on a TV |
| `ui` | `SlateRootApp`, `SlateViewModel`, screens, reusable components, `SlateTheme` tokens | Query network directly, hardcode colors, or use `GlobalScope` |

---

## 2. Speed & Performance Quality Bars

SLATE targets **2 GB RAM Google TV sticks** (Chromecast with Google TV, Onn 4K, Google TV Streamer) running at **60 FPS**.

| Metric | Target Bar | How We Hold It |
| :--- | :--- | :--- |
| **Cold startup (cached)** | `< 1.0 s` to interactive Home | Paint immediately from Room cache; run startup refresh non-blocking in background (`IO`) with anti-thrash cooldown |
| **Frame pacing (release)** | **60 FPS** (`P95 < 16.6 ms`, `< 5%` janky frames) | Verify on release/non-debug builds; debug Compose overhead is not representative |
| **Home feed rebuild** | `< 400 ms` data + `< 150 ms` rank | Query only next 3 hours of EPG; run Room reads in parallel (`async`); keep last Home feed in memory |
| **Catalog & Library queries** | `< 200 ms` | Matched-only queries on browse tabs; `getItemsByKeys` for Library instead of full 40k-row scans |
| **Scroll recomposition** | **0 recompositions** during focus scale | Read `animateFloatAsState` values **inside** `Modifier.graphicsLayer { ... }`, never in composition |
| **Image decoding** | Exact target pixel bounds | Pre-size every Coil `ImageRequest` (`1280×720` hero, `342×513` poster, `480×270` live); memoize requests |
| **GPU overdraw** | Zero card shadows / blur | Never use `Modifier.shadow(...)` on TV cards or decorative `blur`; use `1dp` hairlines and tonal contrast |
| **List recycling** | Stable identity everywhere | Every `LazyColumn` and `LazyRow` `item`/`items` block specifies stable `key` and `contentType` |
| **Hero updates on scroll** | Zero off-screen churn | Debounce focus-to-hero updates (`180 ms` via `MutableStateFlow.collectLatest`) and skip when scrolled past hero (`firstVisibleItemIndex > 0`) |
| **Carousel scroll state** | Preserved vertically, reset on page change | Use `rememberCarouselScrollStates(pageKey)` keyed per screen/sub-tab so vertical scrolling preserves horizontal positions while switching pages resets to index `0` |

---

## 3. Visual & 10-Foot Interaction Quality Bars

SLATE follows **Factory Records / Saville Archival Catalog Discipline** ([DESIGN.md](DESIGN.md)): calm monochrome chrome, geometric color-code blocks for providers and media types, and unmistakable D-pad focus from 10 feet away.

### Non-Negotiable UI Invariants

1. **Zero Layout Shift on Focus (0dp TV CLS):**
   - Focused and unfocused bounds of every button, chip, tab, sidebar item, card, and player control must be **pixel-identical**.
   - Never add or change `.padding(...)`, height, width, or font weight conditionally on `isFocused` or `isActive`.
   - Draw multi-ring focus outlines with `Modifier.drawWithContent` (or invariant borders) and animate scale/alpha/translation exclusively inside `graphicsLayer`.
2. **Design System Tokens Only:**
   - Use `SlateTheme.colors`, `SlateTheme.typography`, `SlateShapes`, and `SlateSpace` everywhere.
   - `#E5483B` (`stateLive`) is reserved strictly for `● LIVE` pills, live progress bars, Live TV index blocks, and error states.
   - `#F2C14E` (`stateRating`) is reserved strictly for star ratings.
3. **Zero Eyebrow Kickers:**
   - Never place small uppercase kicker text above section or hero headings.
   - Shelf headers follow the single-baseline rule: Saville color block + `rowHeading` + quiet inline media-type tag + optional right-aligned sort cue.
4. **Strict Type-Pure Rows:**
   - Every horizontal shelf contains exclusively `LIVE_TV`, `MOVIE`, or `SERIES` — never mixed.
5. **Centered Image Cropping & Real Asset Honesty:**
   - All full-bleed `16:9` hero and detail backdrops use `ContentScale.Crop` with `Alignment.Center` for equal top/bottom cropping.
   - Live TV cards use honest logo-forward `16:9` matte tiles (`stream_icon` PNG + EPG text + flush `#E5483B` progress bar) — never fake live-video thumbnails.
6. **Predictable D-Pad Focus & Overlay Trapping:**
   - `Modifier.trapFocus()` must only be active on the **topmost** visible overlay (never leave an underlying screen's focus trap active beneath `PlayerScreen` or dialogs).
   - Never attach `.focusable()` to a parent container while child controls inside it need D-pad focus.
   - Pressing `Back` unwinds cleanly: Drawer → Hide OSD → Cancel Up Next → Exit Player → Pop Detail → Home.
   - Honor `Settings.Global.ANIMATOR_DURATION_SCALE == 0` (`SlateTheme.isReducedMotion`) with `0 ms` transitions.
   - Apply `fontFeatureSettings = "tnum"` on all numeric metadata (clocks, timecodes, ratings, years, durations, counts).

---

## 4. Playback & IPTV Reliability Bars

- **Single-Connection IPTV Slot Safety:** Most IPTV providers enforce 1 active connection. Always perform **synchronous teardown** (`stopAndRelease()`) before opening a new stream or switching engines. Never bulk-probe streams in the background or scrape remote seek-bar thumbnails.
- **Dual-Engine Resilience:**
  - **Primary:** Jetpack Media3 (ExoPlayer) + Jellyfin FFmpeg audio decoder (AC-3, E-AC-3, DTS, TrueHD, FLAC) + on-device `LoudnessEnhancer` (auto-bypassed on audio passthrough).
  - **Fallback:** Lazy-initialized `VlcFallbackEngine` (LibVLC 3.7.2) triggered automatically on Media3 codec/container/parsing errors or manually from the player OSD.
- **Multi-Source Failover:** Collapsed duplicates are ranked by language preference, resolution, and error history (`lastErrorCode`); failed sources automatically roll over to the next working source.
- **On-Demand Subtitles:** Cached SubDL proxy (`account.getslate.fyi/v1/subtitles/*`) searches by `tmdb_id` (plus season/episode for series) or query with zero user signup, caches `.srt`/`.vtt` locally under `cacheDir/subtitles/`, and attaches cleanly to both Media3 and LibVLC without losing playback position.
- **Live TV Resilience:** Passive dead-channel detection marks permanently unreachable channels without background probing; Live-to-VOD handoff surfaces `Watch from Beginning (VOD)` when an airing movie matches the local VOD library.

---

## 5. Data, Sync & Safety Boundaries

- **Isolated Ingestion:** Live TV, Movies, and Series fetches run in isolated `runCatching` blocks so an empty or failing VOD/Series endpoint never drops Live TV channels (and vice versa).
- **Provider Compatibility:** `XtreamClient` handles both JSON arrays and JSON object maps, `direct_source` URLs, `#EXTGRP:` directives, quoted/unquoted M3U attributes, and classifies `/live/`, `.m3u8`, and `.ts` URLs as `LIVE_TV` before episode regex matching.
- **Startup Refresh & Manual Control:** An empty library syncs at once. A library older than a day (or from before an app update) refreshes after Home has been idle, never during playback or browsing. Settings also exposes per-playlist `Sync Now` and global `Sync All Playlists`.
- **Catalogue source:** `-Pslate.catalogue` picks it for the whole build: `tvdb` (TheTVDB, the default), `tmdb` (TMDB) or `none`. `CatalogSource` holds each one's seed file and credit; a build ships one source's data and credits only that source. See [snapshot-builder/README.md](snapshot-builder/README.md).
- **Catalogue ids:** titles are keyed by TMDB id with either source. TheTVDB lists that id for nearly every title it has; the few without one use 1,000,000,000 + their TheTVDB id, which is never sent to another service. Changing the source empties `tmdb_catalog` and loads the new one.
- **History and saved titles don't depend on the source** (schema 7): their rows are keyed by library title, and `title_links` records what each one is by name and year. When a title's key changes, `TitleLinks` moves its rows to the new one: first by the provider stream, if its name is unchanged, then by exact name and year. A title it can't find, or can't tell from another with the same name and year, keeps its row until a later update finds it. Backups carry the name and year too.
- **Ratings file:** TheTVDB has no ratings, so its builds add `ratings.json.gz` (`TitleRatings`): critics' averages for films and TVmaze's for series, joined by IMDb id as the catalogue loads. If the download fails, the bundled copy is used. It stays a separate file because TVmaze's licence covers everything it is merged into.
- **Extras files:** TheTVDB builds also load `extras.json.gz` (people, trailers, coming titles) and `episodes.json.gz` (TVmaze's next episode per series, its own file for the same licence reason). `TitleExtrasSyncer` runs after a sync, never inside it: it downloads each file to disk on the catalogue's daily ETag schedule, then replaces its tables in one transaction, so a bad or cut-off file leaves the old rows. The bundled copy only fills empty tables. While it writes, screens read without the change-count cache, which would wait for the writer.
- **Catalogue is optional:** with `-Pslate.catalogue=none` the APK ships no catalogue data; Home and browse rows come from the provider's categories, artwork, year and rating. `-Pslate.store=play` shows no prices or purchase links.
- **Saving streams has one switch:** recording and offline downloads ship in both direct and Play builds; `-Pslate.saving=off` leaves them out. Within a build only TVs record: `DvrRepository.canRecord` comes from `Context.isTelevision()`, and where it is off nothing starts or is scheduled, while downloads still use its storage settings.
- **Downloads:** the queue (`downloads` table), its states and the engine are UI-free in `:slate-core` (`data/download`), so touch can reuse them. Transfers run up to each source's connection limit, after playback and recordings; playback cuts a download off before it connects. `app/data/download` adds HTTP range transfers, internal/USB/SMB files, and a user-initiated data transfer job (a foreground service before Android 14).
- **Setup server:** listens only while a setup, backup or restore screen is open. Every page lives under a per-session 6-character code, foreign `Host`/`Origin` is refused and wrong codes lock the caller out. Debug and benchmark builds add an adb-only hook (`app/src/debug`).
- **Account sync (schema 5):** records are keyed the same on every TV (TMDB id, else playlist sync id + provider id). A title first synced under a TMDB id keeps that key when this TV's catalogue no longer uses it, and its record adds the name and year so any TV can place it, bodies are AES-GCM encrypted with a key the server never sees, last write wins, and a record this TV cannot place yet waits in `sync_state.pending`.
- **Profile Isolation & Kids Allowlist:** Watch history, saved items, affinities, and favorite channels are scoped per `profileId`. Kids mode enforces a strict positive allowlist (`matchConfidence >= 2` and `G`/`PG`/`TV-Y`/`TV-Y7`/`TV-G`/`TV-PG` plus approved Live channels), gated behind a 4-digit PIN for exit or Settings access.
- **Structured Concurrency & Secrets Hygiene:** Zero `GlobalScope`. Never print, log, or commit `.env` values, Xtream credentials, or API keys.

---

## Compose Stability

Audit with compiler reports from a clean release compile:

```bash
./gradlew --no-watch-fs :app:compileReleaseKotlin -Pslate.composeReports=true --rerun-tasks
```

Reports land in `app/build/compose_reports/` (`*-classes.txt`, `*-composables.txt`) and totals in `app/build/compose_metrics/`.

**The bar**, for Home rails (`HomeScreen.kt`, `ShelfFeed.kt`, `HeroStage.kt`), `MediaCards.kt`, `GuideGrid.kt`, `LiveTvScreen.kt`, `SearchScreen.kt`, `DetailScreen.kt`, `:slate-core`'s `domain/Models.kt` and `data/db/Entities.kt`: every restartable composable is skippable, and every unstable class or parameter is either fixed or listed below with its reason. Strong skipping compares unstable parameters by reference, so one matters when its value is rebuilt with equal contents.

Fix with `@Immutable` / `@Stable`, or for `:slate-core` types (no Compose imports; every one is unstable to the app's compiler until listed) an entry in [app/compose_stability.conf](app/compose_stability.conf). Never mark a type that something mutates after creation.

| Still unstable | Reason |
| --- | --- |
| `PlaybackRequest` | Consumed by the player, which is outside this audit. |
| `KidsLiveEditorModel` | Consumed only by the parent channel editor, outside this audit. |
| `GuideSelection` (class and `GuideGrid` param) | Its lambdas read changing state, so marking it stable could leave the picker stale. |
| `GuideRow.programmes` | The same list instance stays in the state map until the guide reloads. |
| `GuideRow.rowFocus`, `GuideCell.requesters` / `keys` | Remembered once per guide row, so the same instance comes back every time. |
| `SourcesPanel.sources` | Owned by one `TitleDetailModel`; it changes only when the detail reloads with new contents. |
| `ChannelGroupModel` | Consumed only by the channel group list in Settings, outside this audit. |
| `rememberTopHeldScrollSpec.headerFocus` (Detail) | Returns a value, so it is never skipped; the array is remembered once for the page. |
| `History.entries`, `Results.groups` / `onNow` (Search) | Held in state or remembered for one set of results; they change only with new results. |
| `rememberCarouselScrollStates.pageKey` | Returns a value, so it is never skipped; `remember` compares the key with `equals()`. |

---

## 6. Automated Enforcement & Definition of Done

Every change must pass all gates before merging or shipping an APK:

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home

# 1. Design-system & architecture lint (0 violations required)
./gradlew slateLint --no-watch-fs

# 2. Unit tests + release APK build
./gradlew testDebugUnitTest :slate-core:jvmTest assembleRelease --no-watch-fs
```

1. **`slateLint` ([gradle/slate-lint.gradle.kts](gradle/slate-lint.gradle.kts)):** Enforces zero `Modifier.shadow(` in `ui/components/`, zero `GlobalScope`, zero conditional `.padding(` inside `isFocused` branches in `SlateFocusable.kt`, and zero raw `Color(0xFF...)` literals outside the explicit allowlist.
2. **Unit Tests:** All domain matching, ranking, Kids allowlist, backup encryption, Xtream/M3U/Stalker parsing, and subtitle parsing tests pass.
3. **Emulator Verification:** Visual and D-pad verification runs exclusively on `ANDROID_SERIAL=emulator-5554` (never run automated tests against physical living-room TVs).

---

## Related Docs

- [PRODUCT.md](PRODUCT.md) — Product thesis, user context, and positioning
- [DESIGN.md](DESIGN.md) — Visual tokens, typography scale, and card specifications
- [AGENTS.md](AGENTS.md) — Concise operational checklist for coding agents
- [README.md](README.md) — Test TV IPs, ADB sideload commands, and local build instructions
