# Design System — **SLATE** (Google TV / Android TV)

<!-- impeccable:design-schema 1 -->
<!-- seed:914896dadc24bee5 · world: brand-identity-canon-saville-catalog-sleeve (Operate mode, slim left sidebar) -->

## 1. Visual World & Product Thesis

* **World:** Factory Records / Saville Archival Catalog Discipline adapted to a 10-foot living-room Google TV Operate surface.
* **Thesis ("line design"):** Type and pictures sit on black canvas, and only the focused thing is white. Every screen is built from the same few pieces the player and Search use, so a 50,000-item library reads as one calm list.
* **What it refuses:** Boxes, pills and borders around things that are not focused, uppercase labels and eyebrow kickers, neon glow, glassmorphism, mixed Live/VOD rows, fake live-video thumbnails, technical stream detail outside the source list, and ad-hoc brand drawings outside the component system.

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
| `rail` | `#141417` | Bottom panel and status plates |
| `card` | `#111114` | Secondary matte surface |
| `cardElevated` | `#1C1C21` | Channel cards, image placeholders, fields at rest |
| `hairlineSubtle` | `#222228` | Section dividers (player and guide internals) |
| `hairlineCard` | `#27272E` | Hairlines in the player and guide |
| `hairlineRail` | `#2A2A31` | Reserved |
| `inkPrimary` | `#F4F2EC` | Warm bone-white display titles, primary labels, active focus border |
| `inkSecondary` | `#A1A1AA` | Cool ash metadata, synopses, "Up Next" subtitles |
| `inkMuted` | `#868692` | Quiet inline type tags, right-aligned sort cues (`5.4:1` AA contrast) |
| `focusBorder` | `#F4F2EC` | Solid `2dp` bone-white D-pad focus border (zero neon glow) |
| `ctaPrimaryBg` | `#F4F2EC` | Fill of whatever row, button, tab or key has focus |
| `ctaPrimaryInk` | `#0C0C0E` | Ink on that fill (`> 16:1` contrast) |
| `stateLive` | `#E5483B` | **Reserved exclusively** for `● LIVE` pills, live progress bars, Live TV index blocks, and error states |
| `stateRating` | `#F2C14E` | **Reserved exclusively** for TMDB star ratings (`★ 8.7`) |
| `rgbRed` / `rgbGreen` / `rgbBlue` | `#E5483B` / `#22C55E` / `#3B82F6` | Brand Phosphor Triad & status accents |
| `accentMovie` / `accentSeries` | `#3B82F6` / `#8B5CF6` | General Movie / Series shelf index blocks |

### Provider color blocks (only where a row or tab names a provider)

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

## 4. Layout and Components (960×540 dp grid)

**Edges.** Content starts `108dp` from the left (`72dp` rail + `36dp`, `SlateSize.edgeStart`), `28dp` from the top, `27dp` from the bottom, `48dp` from the right. Full-screen surfaces that cover the rail keep the same `108dp` line.

**Focus, the one rule.**
* Text, rows, buttons, tabs, keys and icons: solid `ctaPrimaryBg` fill with `ctaPrimaryInk`, radius `6dp`. No border, no scale, nothing at rest.
* Artwork and channel cards: `2dp` `focusBorder` ring outside the picture with a `2dp` gap, `1.04x` scale.
* A selected tab has a `2dp` underline. A chosen option has a check mark. Neither is a fill.

| Piece | Implementation | Notes |
| :--- | :--- | :--- |
| Row, choice list, bottom panel, confirm, tab, group heading, meta line, empty, loading, placeholders | `LineKit.kt` | `SlateRow`, `SlateChoiceList`, `SlateBottomPanel`, `SlateConfirmPanel`, `SlateTab`, `GroupHeading`, `MetaLine`, `SlateEmptyState`, `SlateLoadingState`, `SlatePlaceholderShelves` |
| Buttons and focusable cards | `SlateFocusable.kt` | `SlateActionButton`, `SlateFocusableCard` |
| Screen header with tabs | `SubNavBar.kt` | Title, quiet count, text tabs |
| Shelf and its caption line | `ShelfFeed.kt` | One line under the focused row names the card; cards carry no text or badges |
| Cards | `MediaCards.kt` | Poster `112dp` `2:3`; channel card `208dp` `16:9` with logo tile, number and `3dp` red progress; `SizedImage` decodes at card size |
| Picture with words | `HeroStage.kt` | `heroScrim` draws left and bottom scrims in one pass |
| Rail | `SlateSidebar.kt` | Icons on bare canvas; opens to `216dp` over a scrim |
| Words for data | `Format.kt` | "2h 46m", "S1 E5", sentence-case row titles |

**Screens.**
* **Home:** picture and title, then shelves. Updates are one quiet line at the top right that never pushes or covers content.
* **Movies / Series:** Discover has a pinned picture that follows the focused poster, over shelves. Genres, Streaming and All are a text list beside a five-column poster grid.
* **Detail:** full-bleed picture, title, facts, three lines of synopsis, one line of cast, actions; season tabs and episode stills; More like this. Source quality and provider appear only in More sources (bottom panel).
* **Library:** one page of shelves with counts.
* **Settings:** section names on the left, that section's rows on the right, one line of help for the focused row. A choice list replaces the rows in place. Server addresses are masked.
* **Setup:** QR on the left, title, three steps, address and progress in words on the right.
* **Profiles:** round avatars; add and edit are two columns (choices, preview). **PIN:** four dots over one row of digits.

**Rail destinations:** Search, Home, Live TV, Movies, Series, Streaming, Library; then Profiles and Settings. Left from the first column opens the rail; Back steps from content to tabs to rail.

**Player and Search keys:** both route D-pad keys through a small state machine rather than geometric focus. The player shows one level at a time (clean screen, line, controls, then a panel, row or guide) and `Back` returns to the control that opened it. Search opens on the microphone, with keys below it and history or grouped results below those.

Spacing and radii come from `SlateSpace` and `SlateRadius` / `SlateShapes`.

---

## 5. Typography (`SlateTheme.typography`)

Sans-serif, sentence case, tabular figures on numbers, nothing under `12sp`. Facts join with " · ".

| Role | Size / line | Weight | Use |
| :--- | :---: | :---: | :--- |
| `displayHero` | `40 / 42` | ExtraBold | Title over a picture |
| `screenTitle` | `28 / 32` | ExtraBold | Screen name |
| `rowHeading` | `18 / 24` | SemiBold | Shelf and group headings, with a `12sp` muted count |
| `rowText` | `16 / 20` | SemiBold | Rows and buttons |
| `bodySynopsis` | `14 / 21` | Regular | Synopsis and messages |
| `cardTitle` | `14 / 18` | SemiBold | Card titles |
| `metaTabular`, `techReadout` | `12 / 16` | Medium / SemiBold | Facts, counts, help |

---

## 6. Motion, performance and accessibility

* `150–180ms` ease-out on transform and alpha only, read in `graphicsLayer` or draw lambdas; instant when `SlateTheme.isReducedMotion`.
* Focus never changes padding or border geometry, so nothing shifts.
* Images are requested at their drawn size; scrims are one draw pass, never stacked full-screen layers.
* Loading is matte placeholders; empty and error states are a left-aligned title, one sentence and one action.
* Body and metadata ink keep at least `4.5:1` contrast.
