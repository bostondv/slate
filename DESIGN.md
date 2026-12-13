# Design System — **SLATE** (Google TV / Android TV)

<!-- impeccable:design-schema 1 -->
<!-- seed:914896dadc24bee5 · world: brand-identity-canon-saville-catalog-sleeve (Operate mode, slim left sidebar) -->

## 1. Visual World & Product Thesis

* **World:** Factory Records / Saville Archival Catalog Discipline adapted to a 10-foot living-room Google TV Operate surface.
* **Thesis:** Transform a chaotic 50,000-item IPTV library into a calm, gallery-grade film and broadcast index where unfocused chrome stays hushed monochrome, geometric color-code blocks identify providers and media types at a glance, and D-pad focus decodes the selected item's artwork and technical stream provenance in a split top stage.
* **What it refuses:** Generic dark-gray SaaS cards with glowing neon borders, decorative glassmorphism blur, eyebrow kickers above headings, mixed Live/VOD rows, and fake live-video thumbnails.

---

## 2. Color Tokens (Compose `ColorScheme` / Dark Living-Room First)

| Token | Hex | Role |
| :--- | :--- | :--- |
| `surfaceCanvas` | `#0C0C0E` | Primary OLED-friendly matte archival canvas |
| `surfaceRail` | `#141417` | Committed matte warm-stone slim left sidebar |
| `surfaceCard` | `#111114` | Matte Live TV broadcast cards & secondary surfaces |
| `surfaceCardElevated` | `#1A1A1F` | Active rail tile & interactive hover/selected containers |
| `hairlineSubtle` | `#222228` | Section dividers (Stage bottom rule) |
| `hairlineCard` | `#26262C` | 1px architectural card borders (Live TV, outlined buttons) |
| `hairlineRail` | `#2A2A30` | 1px sidebar vertical separator |
| `inkPrimary` | `#F4F2EC` | Warm bone-white display titles, primary labels, active focus border |
| `inkSecondary` | `#9A9AA2` | Cool ash metadata, synopses, "Up Next" subtitles |
| `inkMuted` | `#868692` | Quiet inline type tags, right-aligned sort cues (`Most recent first`, `5.4:1` AA contrast) |
| `focusBorder` | `#F4F2EC` | Solid `2dp` bone-white D-pad focus border (zero neon glow) |
| `ctaPrimaryBg` | `#F4F2EC` | Solid bone-white primary `▶ Play` button fill |
| `ctaPrimaryInk` | `#0C0C0E` | High-contrast dark ink on primary CTA (`> 16:1` contrast) |
| `stateLive` | `#E5483B` | **Reserved exclusively** for `● LIVE` pills, live progress bars, and `LIVE TV` index blocks |
| `stateRating` | `#F2C14E` | **Reserved exclusively** for TMDB star ratings (`★ 8.7`) |

### Saville Provider & Media-Type Color-Code Blocks (Inline `12×6dp` Solid Markers)

| Provider / Category | Hex | Used On |
| :--- | :--- | :--- |
| **Live TV** | `#E5483B` | *On TV Right Now*, *Live Sports*, *Movies Airing Live* |
| **Netflix** | `#E50914` | *New on Netflix (Series / Movies)* |
| **Apple TV+** | `#F4F2EC` | *New on Apple TV+ (Series / Movies)* |
| **HBO / Max** | `#2563EB` | *New on HBO & Max (Series / Movies)* |
| **Disney+** | `#0EA5E9` | *New on Disney+ (Series / Movies)* |
| **Prime Video** | `#06B6D4` | *New on Prime Video (Series / Movies)* |
| **Hulu** | `#22C55E` | *New on Hulu (Series / Movies)* |
| **Paramount+ / Peacock** | `#A855F7` | *New on Paramount+ / Peacock* |
| **General Movies / Series** | `#3B82F6` / `#8B5CF6` | Genre & micro-genre shelves |

---

## 3. Layout Architecture (16:9 Google TV · 10-Foot Grid)

* **Navigation Shell — Slim Left Vertical Sidebar (`72dp` collapsed, `210dp` expanded on rail focus):**
  * Top: **3 crisp RGB broadcast squares** (`#E5483B`, `#22C55E`, `#3B82F6`, `11×11dp`, `4dp` gap) stacked above a larger, condensed tracked uppercase **`SLATE`** wordmark (`18sp` Bold Condensed, `0.11em` tracking).
  * **7 Primary & Utility Destinations (`48×48dp` targets, `1.75dp` stroke icons):**
    1. **Search** *(instant local FTS5 + voice)*
    2. **Home** *(blended launchpad; active `3dp` bone-white left indicator bar + `#1C1C21` tile)*
    3. **Live TV** *(1D "Now & Next" in Phase 1; 2D Guide added in Phase 2)*
    4. **Movies**
    5. **Series**
    6. **Providers** *(dedicated streaming-service hub: Netflix, Apple TV+, HBO/Max, Disney+, Prime, Hulu, Peacock, Paramount+)*
    7. **Library** *(unified personal hub: Continue Watching, Saved, History, Favorite Channels)*
  * Bottom-pinned: **Settings** *(Playlists & QR, Playback & Audio, Catalog & Sync, Updates)*.
* **Level-2 Sub-Navigation (Inline Horizontal Pill Strip — Never a Second Sidebar):**
  * **Home** has no sub-nav so the full-bleed Hero starts cleanly at the top edge.
  * Every other section renders a clean **single-row horizontal sub-nav strip** at the top of its canvas (with a crisp `2dp` bone-white active underline):
    * **Movies / Series:** `Discover` · `Genres` · `Providers` · `Saved` · `History` · `Folders` *(raw Xtream escape hatch)*
    * **Live TV:** `Favorites` · `Recent` · `Categories` · `All Channels` *(Phase 2 adds `Guide`)*
    * **Providers:** `Netflix` · `Apple TV+` · `HBO / Max` · `Disney+` · `Prime Video` · `Hulu` · `Peacock` · `Paramount+`
    * **Library:** `Continue` · `Saved` · `History` · `Favorite Channels`
    * **Settings:** `Playlists & QR` · `Playback & Audio` · `Catalog & Sync` · `About & Updates`
  * **10-Foot D-Pad Focus Rules:** Pressing **Left** from column 0 of any row (or past the first sub-tab) focuses & expands the Left Rail; pressing **Up** from the top row focuses the inline sub-nav strip; pressing **Back** steps cleanly from content → sub-nav → Home/Rail (never double-sidebar traps).
* **Main Canvas Outer Margins:** `36dp` left/right on shelf rows, full edge-to-edge bleed on the Hero backdrop.
* **Top Full-Bleed Fill Hero (~38% height, bounded by `1dp` `hairlineSubtle` bottom rule):**
  * Full-bleed `16:9` un-tinted TMDB backdrop filling the top stage edge-to-edge, with a smooth horizontal scrim fading gently to `#0C0C0E` across the left ~35–40% (and a soft bottom edge fade) for high-contrast text legibility.
  * Left-aligned editorial overlay (`max 560dp`): Title → inline tabular metadata (`■ Netflix · Limited Series · ★ 8.2 · 2024 · 8 Episodes [4K HDR]`) → 2-line synopsis → `▶ Play` + `Sources (N)` → quiet uppercase technical readout (`AUTO-SOURCE · EN 4K HDR · E-AC-3 · 2 FAILOVER LINKS READY`). **Zero eyebrow/kicker above the title.**
* **Row Headers (Single-Baseline Rule — Zero Kickers Above Headings):**
  * Left: `12×6dp` Saville color block + `TitleMedium` (`18sp` SemiBold `inkPrimary`) + quiet uppercase inline media-type tag (`LIVE TV` / `MOVIES` / `SERIES`, `11sp` `inkMuted`, `0.08em` tracking).
  * Right: Optional sort cue (`Most recent first`, `12sp` `inkMuted`).

---

## 4. Typography Scale (Compose `Typography` · 10-Foot TV)

Single crisp geometric/grotesk sans-serif family (e.g., **General Sans** / **Satoshi** / **Roboto** fallback) with `fontFeatureSettings = "tnum"` on all times, ratings, and resolution tags:

| Role | Size / Line Height | Weight | Tracking | Usage |
| :--- | :---: | :---: | :---: | :--- |
| `displayHero` | `36sp / 40sp` | Bold (700) | `-0.03em` | Dynamic Stage title (`SEVERANCE`) |
| `rowHeading` | `18sp / 24sp` | SemiBold (600) | `-0.01em` | Horizontal shelf titles |
| `cardTitle` | `14sp / 18sp` | SemiBold (600) | `0em` | Live TV show titles, episode names |
| `bodySynopsis` | `14sp / 21sp` | Regular (400) | `0em` | 2-line Stage synopsis (max 62ch) |
| `metaTabular` | `12sp / 16sp` | Medium (500) | `0.01em` | Ratings, years, remaining times (`58m left · 1080p60`) |
| `techReadout` | `11sp / 14sp` | Medium (500) | `0.06em` | Uppercase auto-source status & inline type labels |

---

## 5. Real-Asset Card Specifications

1. **Movie & Series Poster Cards (`2:3` strict portrait, 7 across at `16:9`):**
   * Un-tinted TMDB `poster_path` (`w342`), `6dp` corner radius, `1dp` `hairlineCard` at rest.
   * **Focused state:** `1.04x` scale (`160ms` exponential ease-out), crisp `2dp` solid `#F4F2EC` border + subtle `0dp, 8dp, 20dp` dark drop shadow (`rgba(0,0,0,0.65)`). Updates the Dynamic Stage after a `180ms` D-pad settle debounce.
2. **Live TV Broadcast Cards (`16:9` strict landscape, 4 across at `16:9`):**
   * Matte `#111114` surface + `1dp` `#26262C` border (upgraded to `30%`-opacity dark-scrimmed TMDB `backdrop_path` *only* when current EPG title high-confidence matches our local TMDB snapshot).
   * Top row: Auto-padded Xtream `stream_icon` PNG logo left (max `24dp` height, neutral dark/light contrast protection) + crisp `● LIVE` (`#E5483B`) right.
   * Bottom content: Bold current EPG title + tabular `58m left · Next: SportsCenter · 1080p60`.
   * Flush bottom edge: `2dp` flat `#E5483B` progress bar on `#26262C` track.
3. **Motion & Accessibility:**
   * Focus transitions: `150–180ms` crisp ease-out; honor Android `Settings.Global.ANIMATOR_DURATION_SCALE == 0` with instant state swap.
   * Minimum contrast: `>= 4.5:1` for all body/metadata ink (`#9A9AA2` on `#0C0C0E` is `7.3:1`; `#F4F2EC` on `#0C0C0E` is `17.6:1`).
