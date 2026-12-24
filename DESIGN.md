# Design System — **SLATE** (Google TV / Android TV)

<!-- impeccable:design-schema 1 -->
<!-- seed:914896dadc24bee5 · world: brand-identity-canon-saville-catalog-sleeve (Operate mode, slim left sidebar) -->

## 1. Visual World & Product Thesis

* **World:** Factory Records / Saville Archival Catalog Discipline adapted to a 10-foot living-room Google TV Operate surface.
* **Thesis:** Transform a chaotic 50,000-item IPTV library into a calm, gallery-grade film and broadcast index where unfocused chrome stays hushed monochrome, geometric color-code blocks identify providers and media types at a glance, and D-pad focus decodes the selected item's artwork and technical stream provenance in a split top stage.
* **What it refuses:** Generic dark-gray SaaS cards with glowing neon borders, decorative glassmorphism blur, eyebrow kickers above headings, mixed Live/VOD rows, fake live-video thumbnails, and ad-hoc brand drawings outside the component system.

---

## 2. Brand Identity & Lockup System (Evergreen Canon)

All brand artwork is 100% custom geometric vector art (zero 3P IP, zero external font dependency). Canonical SVG masters live in `brand/` at the repository root and are mirrored 1:1 in Compose (`SlateBrandMark.kt`), Android VectorDrawables (`ic_launcher_*`, `tv_banner.xml`), and the Wi-Fi setup companion (`LocalQrSetupServer.kt`).

### 2.1 Primary Symbol — **Phosphor Triad**
* **Construction (`256×256` master grid):** Three identical 45°-rotated RGB squares (half-diagonal `r = 52u`, side `73.5u`) nested into a right-pointing CRT phosphor triad with an implicit forward-Play silhouette:
  * **Red (`#E5483B`):** top-left diamond centered at `(95, 68)`
  * **Green (`#22C55E`):** nested right-center diamond centered at `(155, 128)`
  * **Blue (`#3B82F6`):** bottom-left diamond centered at `(95, 188)`
* **Gutters:** `16u` vertical gap between Red/Blue and `11.3u` perpendicular diagonal channels between Green and Red/Blue so the silhouette stays crisp down to `16px`.
* **Monochrome rule:** Single-color contexts use `#F4F2EC` (on dark) or `#0C0C0E` (on light) via `SlateRgbMark(monochromeColor = ...)`. Never apply gradients, drop shadows, or bevel overlays to the symbol.

### 2.2 Wordmark — **Custom Condensed Uppercase `SLATE`**
* **Construction (`450×164` normalized grid, `2.744:1` aspect ratio):** Hand-constructed narrow condensed Archival Grotesk vector paths (`#F4F2EC` on dark, `#141417` on light):
  * Vertical stems `24u`, optically thinned horizontal bars `21u` (~12% thinner for even dark-mode weight).
  * **`S`:** Optically raised diagonal spine (`y_mid = 124` on the `256u` master grid, `4u` above geometric center) with uniform `21.5u` perpendicular stroke weight and `±2u` optical overshoot.
  * **`A`:** Crossbarless chevron (`211..239` flat apex, sharp `225, 46` interior cut) echoing the angular geometry of the Phosphor Triad.
  * **`L`, `T`, `E`:** Crisp Swiss condensed grotesque with optical `L–A` and `A–T` kerning and slightly shortened `E` middle bar.

### 2.3 Invariant Lockup, Clear Space & Minimum Sizes
* **Sidebar Lockup (`SlateBrandMark`):**
  * **Collapsed (`72dp` rail):** Renders ONLY `SlateRgbMark` at `30×30dp` (`padding(start = 20.dp)` → `x = 20..50dp`, centered on the rail's `35dp` optical spine alongside nav icons and the profile avatar).
  * **Expanded (`216dp` rail):** Keeps `SlateRgbMark` in the exact same position, size, and shape (zero jump, zero morph) while revealing `SlateWordmark` (`58×21dp`, `10dp` gap) to its right via `160ms` `FastOutSlowInEasing` (instant `0ms` when reduced motion is enabled).
* **Clear space:** Maintain at least `0.25×` the symbol height around standalone marks and horizontal lockups.
* **Minimum sizes:** Symbol `16dp` / `16px`; horizontal lockup `18dp` wordmark height.
* **Canonical SVG Masters (`brand/`):**
  * `brand/slate-symbol-color.svg` · `brand/slate-symbol-white.svg` · `brand/slate-symbol-black.svg`
  * `brand/slate-lockup-dark.svg` · `brand/slate-lockup-light.svg`
  * `brand/slate-app-icon.svg` · `brand/slate-tv-banner.svg`

### 2.4 Full-Bleed App Icon & Google TV Banner
* **Adaptive App Icon (`ic_launcher_background.xml` + `ic_launcher_foreground.xml`, `108×108dp`):**
  * Background: Full-bleed `#0C0C0E` obsidian canvas with a centered 45° `#14141A` diamond facet and crisp `#1E1E26` bevel hairline bleeding edge-to-edge across circle, squircle, and rounded-square launcher masks.
  * Foreground: Phosphor Triad scaled cleanly (`0.245×`, optically centered at `(24.9, 22.6)`) inside the `66dp` circular safe zone.
* **Google TV Launcher Banner (`tv_banner.xml`, `320×180dp`, `16:9`):**
  * Full-bleed `#0C0C0E` obsidian canvas, top `5dp` full-bleed RGB calibration bar (`#E5483B` / `#22C55E` / `#3B82F6`), subtle `#1C1C22` framing hairlines (`y = 24`, `y = 155`), and the centered Phosphor Triad + `SLATE` horizontal lockup.

---

## 3. Color Tokens (`SlateTheme.colors` · Dark Living-Room First)

All UI surfaces read exclusively from `SlateTheme.colors` (`app/src/main/java/com/slate/tv/ui/theme/SlateTheme.kt`). Raw `Color(0xFF...)` literals are banned outside the `slateLint` allowlist.

| Token (`SlateColorTokens`) | Hex | Role |
| :--- | :--- | :--- |
| `canvas` | `#0C0C0E` | Primary OLED-friendly matte archival canvas |
| `rail` | `#141417` | Committed matte warm-stone slim left sidebar |
| `card` | `#111114` | Matte Live TV broadcast cards & secondary surfaces |
| `cardElevated` | `#1C1C21` | Active rail tile & focused/elevated interactive containers |
| `hairlineSubtle` | `#222228` | Section dividers (Stage bottom rule, rail footer divider) |
| `hairlineCard` | `#27272E` | `1dp` architectural card borders (Live TV, outlined buttons) |
| `hairlineRail` | `#2A2A31` | `1dp` sidebar vertical separator |
| `inkPrimary` | `#F4F2EC` | Warm bone-white display titles, primary labels, active focus border |
| `inkSecondary` | `#A1A1AA` | Cool ash metadata, synopses, "Up Next" subtitles |
| `inkMuted` | `#868692` | Quiet inline type tags, right-aligned sort cues (`5.4:1` AA contrast) |
| `focusBorder` | `#F4F2EC` | Solid `2dp` bone-white D-pad focus border (zero neon glow) |
| `ctaPrimaryBg` | `#F4F2EC` | Solid bone-white primary `▶ Play` button fill |
| `ctaPrimaryInk` | `#0C0C0E` | High-contrast dark ink on primary CTA (`> 16:1` contrast) |
| `stateLive` | `#E5483B` | **Reserved exclusively** for `● LIVE` pills, live progress bars, Live TV index blocks, and error states |
| `stateRating` | `#F2C14E` | **Reserved exclusively** for TMDB star ratings (`★ 8.7`) |
| `rgbRed` / `rgbGreen` / `rgbBlue` | `#E5483B` / `#22C55E` / `#3B82F6` | Brand Phosphor Triad & status accents |
| `accentMovie` / `accentSeries` | `#3B82F6` / `#8B5CF6` | General Movie / Series shelf index blocks |

### Saville Provider & Media-Type Color-Code Blocks (Inline `14×6dp` Solid Markers)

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

## 4. Layout Architecture & Component System (16:9 Google TV · 10-Foot Grid)

Every screen is assembled from the shared tokens in `ui/theme/` (`SlateTheme.kt`, `SlateDimens.kt`) and reusable primitives in `ui/components/`:

| Surface / Pattern | Canonical Implementation | Key Invariants |
| :--- | :--- | :--- |
| **Brand Lockup & Symbol** | `SlateBrandMark`, `SlateRgbMark`, `SlateWordmark` (`SlateBrandMark.kt`) | Invariant `30dp` Phosphor Triad on `x = 35dp` spine; never draw ad-hoc RGB `Box` squares |
| **Navigation Shell** | `SlateSidebarOverlay` (`SlateSidebar.kt`) | `72dp` collapsed (`SlateSize.railCollapsed`), `216dp` expanded (`SlateSize.railExpanded`); `1dp` `hairlineRail`; `3dp` bone-white active indicator bar |
| **Level-2 Sub-Navigation** | `SubNavBar` (`SubNavBar.kt`) | Single-row horizontal strip (`54dp` height) with `2dp` bone-white active underline; omitted on Home so Hero starts full-bleed |
| **Top Dynamic Stage** | `HeroStage` (`HeroStage.kt`) | Full-bleed `16:9` un-tinted TMDB backdrop (`ContentScale.Crop`), left/bottom scrims to `#0C0C0E`, zero eyebrow kicker |
| **Shelf Feed & Empty States** | `ShelfFeed`, `EmptyStateCard` (`ShelfFeed.kt`) | Strict type-pure rows (`LIVE_TV`, `MOVIE`, `SERIES`); single-baseline header (`14×6dp` Saville block + `rowHeading` + inline tag + optional sort cue) |
| **Media Cards** | `PosterCard`, `LiveChannelCard` (`MediaCards.kt`) | `2:3` poster (`136dp` wide, `SlateShapes.md` `6dp` radius), `16:9` live card (`256dp` wide); `1.04x` focus scale via `graphicsLayer`, zero `Modifier.shadow()` |
| **D-Pad Focus & Buttons** | `SlateFocusable`, `SlateActionButton` (`SlateFocusable.kt`) | Invariant padding/border geometry (zero focus layout shift); solid `2dp` `focusBorder` (`#F4F2EC`) |
| **Wi-Fi QR Setup** | `QrSetupOverlay` (`QrSetupOverlay.kt`) & `LocalQrSetupServer` (`LocalQrSetupServer.kt`) | Uses `SlateRgbMark` on TV and identical inline Phosphor Triad + `SLATE` SVG lockup on mobile companion |

* **7 Primary & Utility Sidebar Destinations (`48dp` height, `22dp` icons):**
  1. **Search** *(instant local FTS5 + voice)*
  2. **Home** *(blended launchpad; active `3dp` bone-white left indicator bar + `#1C1C21` tile)*
  3. **Live TV** *(1D "Now & Next" + 2D EPG Guide)*
  4. **Movies**
  5. **Series**
  6. **Providers** *(Netflix, Apple TV+, HBO/Max, Disney+, Prime, Hulu, Peacock, Paramount+)*
  7. **Library** *(Continue Watching, Saved, History, Favorite Channels)*
  * Bottom-pinned footer separated by `hairlineSubtle`: **Profiles** (`30dp` avatar slot on `35dp` spine) and **Settings**.
* **10-Foot D-Pad Focus Rules:** Pressing **Left** from column 0 of any row (or past the first sub-tab) focuses & expands the Left Rail; pressing **Up** from the top row focuses the inline sub-nav strip; pressing **Back** steps cleanly from content → sub-nav → Home/Rail.
* **Player and Search keys:** both route D-pad keys through a small state machine rather than geometric focus. The player shows one level at a time (clean screen, line, controls, then a panel, row or guide) and `Back` returns to the control that opened it. Search opens on the microphone, with keys below it and history or grouped results below those.
* **Spacing & Shape Tokens (`SlateDimens.kt`):** All padding/gaps come from `SlateSpace` (`s0`..`s48`); radii from `SlateRadius` / `SlateShapes` (`xs = 2dp`, `sm = 4dp`, `md = 6dp`, `lg = 8dp`, `xl = 10dp`).

---

## 5. Typography Scale (`SlateTheme.typography` · 10-Foot TV)

Single crisp sans-serif family with `fontFeatureSettings = "tnum"` on all times, ratings, durations, and resolution tags:

| Role (`SlateTypographyRamp`) | Size / Line Height | Weight | Tracking | Usage |
| :--- | :---: | :---: | :---: | :--- |
| `displayHero` | `36sp / 40sp` | ExtraBold (800) | `-0.03em` | Dynamic Stage title |
| `rowHeading` | `18sp / 24sp` | SemiBold (600) | `-0.015em` | Horizontal shelf titles |
| `cardTitle` | `14sp / 18sp` | SemiBold (600) | `-0.005em` | Live TV show titles, rail labels, primary buttons |
| `bodySynopsis` | `14sp / 21sp` | Regular (400) | `0em` | 2-line Stage synopsis (max 62ch) |
| `metaTabular` | `12sp / 16sp` | Medium (500) | `0.01em` | Ratings, years, remaining times (`58m left · 1080p60`) |
| `techReadout` | `11sp / 14sp` | SemiBold (600) | `0.07em` | Uppercase auto-source status & inline type labels |

---

## 6. Real-Asset Card Specifications & Accessibility

1. **Movie & Series Poster Cards (`2:3` strict portrait, `136dp` width):**
   * Un-tinted TMDB `poster_path` (`w342`), `SlateShapes.md` (`6dp` radius), `1dp` `hairlineCard` at rest.
   * **Focused state:** `1.04x` scale (`160ms` ease-out via `graphicsLayer`), crisp `2dp` solid `#F4F2EC` border (`focusBorder`). Updates the Dynamic Stage after a `180ms` D-pad settle debounce.
2. **Live TV Broadcast Cards (`16:9` strict landscape, `256dp` width):**
   * Matte `#111114` surface + `1dp` `#27272E` border (upgraded to `30%`-opacity dark-scrimmed TMDB `backdrop_path` *only* when current EPG title high-confidence matches our local TMDB snapshot).
   * Top row: Auto-padded Xtream `stream_icon` PNG logo left (max `24dp` height) + crisp `● LIVE` (`#E5483B`) right.
   * Bottom content: Bold current EPG title + tabular `58m left · Next: ... · 1080p60` + flush `2dp` `#E5483B` progress bar.
3. **Motion & Accessibility:**
   * Focus & rail transitions: `150–180ms` crisp ease-out; honor `Settings.Global.ANIMATOR_DURATION_SCALE == 0` (`SlateTheme.isReducedMotion`) with instant `0ms` swaps.
   * Minimum contrast: `>= 4.5:1` for all body/metadata ink (`#A1A1AA` on `#0C0C0E` is `7.9:1`; `#F4F2EC` on `#0C0C0E` is `17.6:1`).
