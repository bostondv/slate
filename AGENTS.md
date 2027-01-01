# SLATE — Agent & Engineering Guidelines

SLATE is a native Kotlin + Jetpack Compose for TV Bring-Your-Own-Playlist (BYOP) media player for Android TV / Google TV (Xtream Codes playlists: Live TV, Movies, Series).

---

## 1. Architecture & Non-Negotiables

- **Room SQLite (WAL + FTS5) is the single source of truth.** All UI screens read reactive flows from local Room repositories. Catalog matching and deduplication run locally on-device against a daily static catalogue file (TheTVDB, or TMDB with `-Pslate.catalogue=tmdb`)—never proxy user streams, never bundle playlists, and never ship fake or mocked catalog data.
- **Playback stack:** Jetpack Media3 (ExoPlayer) with Jellyfin FFmpeg audio decoder extension, plus LibVLC fallback for incompatible streams.
- **Single-connection IPTV slot safety:**
  - Always perform strict player teardown before opening a new channel or stream.
  - Never bulk-probe IPTV streams in the background.
  - Never scrape remote seek-bar thumbnails.
- **Real asset honesty:** Design strictly around real assets supplied by the catalogue source (`2:3` vertical posters, `16:9` backdrops) and Xtream/XMLTV (`stream_icon` PNG logos + EPG text). Never fabricate live-video thumbnails.
- **Structured concurrency only:** Never use `GlobalScope` anywhere in `app/src/main/java/`. Scope coroutines to `viewModelScope`, `lifecycleScope`, or an injected application `CoroutineScope`.

---

## 2. Design System Rules (Factory Records / Saville Archival Discipline)

Refer to `DESIGN.md` for full specifications. Every UI change must uphold:

- **Color tokens (`SlateTheme.colors`):**
  - Canvas `#0C0C0E`, Rail `#141417`, Card `#111114`, Elevated Card `#1C1C21`.
  - Hairlines `#222228` (subtle), `#27272E` (card), `#2A2A31` (rail).
  - Primary ink & focus border `#F4F2EC` (warm bone-white); secondary ink `#A1A1AA`; muted ink `#868692`.
  - `#E5483B` (`stateLive`) is **strictly reserved** for `● LIVE` indicators, live progress bars, Live TV index blocks, error states, the brand's red, green and blue shown together, and a red profile color.
  - `#F2C14E` (`stateRating`) is **strictly reserved** for star ratings.
  - Never hardcode raw `Color(0xFF...)` literals in `ui/screens/` or `ui/components/` outside the lint allowlist; use `SlateTheme.colors`.
- **Brand identity & component system (`SlateBrandMark.kt`, `brand/`):**
  - The canonical SLATE mark is the **Phosphor Triad** (3 equal 45°-rotated RGB squares `#E5483B`, `#22C55E`, `#3B82F6` in a right-pointing triad) paired with the custom condensed uppercase **`SLATE`** vector wordmark, drawn heavy to match the title typeface, with a crossbar on the `A`. Titles use Archivo Condensed (SIL Open Font License).
  - Always reuse `SlateBrandMark`, `SlateRgbMark`, `SlateWordmark` and `SlateRgbBar` from `ui/components/SlateBrandMark.kt` — never hand-draw ad-hoc RGB `Box` squares in screens or overlays. Use them sparingly: page tabs, profiles, setup and loading, not every heading.
  - Keep `brand/*.svg` masters, `SlateBrandMark.kt`, `ic_launcher_*`, `tv_banner.xml`, and `LocalQrSetupServer.kt` in strict geometric sync whenever brand artwork changes.
- **Zero eyebrow kickers:** Never place small uppercase kicker labels above section or hero headings. Shelf headers follow the single-baseline rule: Saville `14×6dp` color block + `rowHeading` + quiet inline media-type tag + optional right-aligned sort cue.
- **Zero neon glow & zero GPU-jank shadows:** D-pad focus uses a crisp `2dp` solid `#F4F2EC` border (`focusBorder`) and subtle `1.04x` scale via `graphicsLayer`. Never use `Modifier.shadow(` in `ui/components/` and never add decorative glassmorphism blur.
- **Zero layout shift on focus:** Never conditionally add, remove, or resize `.padding(` inside `isFocused` or `isActive` branches. Keep border/padding geometry invariant and animate scale/alpha/translation exclusively via `graphicsLayer`.
- **Strict type-pure rows:** Every horizontal shelf is exclusively `LIVE_TV`, `MOVIE`, or `SERIES`—never mixed.
- **Hero backdrops:** Always crop full-bleed `16:9` hero backdrops with `ContentScale.Crop` and `Alignment.Center`, overlaid with left/bottom scrims fading cleanly to `#0C0C0E`.
- **60fps TV discipline:** Honor `Settings.Global.ANIMATOR_DURATION_SCALE == 0` (`SlateTheme.isReducedMotion`) with instant `0ms` transitions. Use tabular numerals (`fontFeatureSettings = "tnum"`) on all numeric metadata (times, ratings, durations, resolutions).

---

## Definition of done (required)
Before you say a change is done, fixed, ready or passing, and before you commit, push or open a PR as finished work:
- Run every required check below on the final code. Any later edit means running them again.
- Report each command and whether it passed.
- A check that fails or cannot run means the work is **not done**, even if the failure predates your change: say so and show the error. Never skip, disable or weaken a check or test to get a pass.

Agents run these themselves. CI repeats them on pull requests and before a release; it does not replace running them.

Releases are made by hand with `tools/release/release.sh` (see the README). Never run it, start the Release workflow or add a version heading to `CHANGELOG.md` unless you were asked to cut a release. Write its notes for viewers, in plain words: what they will notice, not commit titles.

Required for every code or build change, once, on the final code:
```bash
tools/check.py
```
It runs the commands below, and skips them when these exact inputs (files, JDK, build environment) already passed. Report the commands and its `PASSED` or `SKIPPED` line with the time; `--force` runs them again.
```bash
JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home ./gradlew --no-watch-fs slateLint :app:lintDebug :app:compileDebugKotlin :app:testDebugUnitTest :slate-core:jvmTest
cd snapshot-builder && python3 -m unittest
```
Changes to Home rails, `MediaCards.kt`, `GuideGrid.kt`, `LiveTvScreen.kt`, `SearchScreen.kt`, `DetailScreen.kt` or their models must keep the [Compose stability bar](ARCHITECTURE.md#compose-stability). Audit with:
```bash
./gradlew --no-watch-fs :app:compileReleaseKotlin -Pslate.composeReports=true --rerun
```
UI, focus, player, sync or navigation changes also require the verify skill (below). Markdown-only changes need no checks.

---

## 3. Build, Lint & Verification Rules

- **While iterating, run only the tests for what you are changing**, such as `:app:testDebugUnitTest --tests '*GuideGrid*'`. Save the full required checks for the final code.
- **Never pass `--rerun-tasks`.** To rerun one task, put `--rerun` after it.
- **One heavy job at a time:** where `heavy` is installed, prefix every Gradle build or test and emulator test with it (`heavy ./gradlew …`). `tools/check.py` and `tools/e2e/run.py` already do. Never run a long-lived emulator under it.
- **Waiting:** run long commands as background tasks and act on their completion notification. No `sleep` polling loops.

- **JDK 17 is required for every Gradle command:**
  ```bash
  export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
  ```
- **Always pass `--no-watch-fs` to `./gradlew`** to avoid macOS file-watcher issues.
- **Verification skill & feature map (`.agents/skills/verify/`):** Before claiming UI, focus, player, sync, or navigation work complete, follow [`.agents/skills/verify/SKILL.md`](.agents/skills/verify/SKILL.md) and exercise the matching file(s) in [`.agents/skills/verify/references/features/`](.agents/skills/verify/references/features/README.md). Update the affected feature file in the same commit whenever a screen's behavior, tabs, or focus rules change.
- **Emulator testing:** Run ADB / instrumentation / visual verification **only** on emulators and simulators, started with `tools/emu up tv|phone|tablet [--ios]` (TV: `ANDROID_SERIAL=emulator-5554`). Shut down what you started (`tools/emu down …`) when done.
- **Secrets hygiene:** Never print, log, echo, or commit `.env` contents, Xtream credentials, or playlist URLs.
