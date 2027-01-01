# Design System — **SLATE** (Google TV / Android TV)

<!-- impeccable:design-schema 1 -->
<!-- seed:914896dadc24bee5 · world: brand-identity-canon-saville-catalog-sleeve (Operate mode, slim left sidebar) -->

## 1. Visual World & Product Thesis

* **World:** Factory Records / Saville Archival Catalog Discipline adapted to a 10-foot living-room Google TV Operate surface.
* **Thesis ("line design"):** Type and pictures sit on black canvas, and only the focused thing is white. Every screen is built from the same few pieces the player and Search use, so a 50,000-item library reads as one calm list.
* **What it refuses:** Boxes, pills and borders around things that are not focused, small uppercase labels and eyebrow kickers, neon glow, glassmorphism, mixed Live/VOD rows, fake live-video thumbnails, technical stream detail outside the source list, and ad-hoc brand drawings outside the component system.

---

## 2. Brand Identity & Lockup System (Evergreen Canon)

The symbol is custom geometric vector art; the wordmark is drawn from Archivo, the typeface the app and the website use for titles (SIL Open Font License, `tools/font/OFL.txt`). Canonical SVG masters live in `brand/` at the repository root and are mirrored 1:1 in Compose (`SlateBrandMark.kt`), Android VectorDrawables (`ic_launcher_*`, `tv_banner.xml`), and the Wi-Fi setup companion (`LocalQrSetupServer.kt`).

### 2.1 Primary Symbol — **Phosphor Triad**
* **Construction (`256×256` master grid):** Three identical 45°-rotated RGB squares (half-diagonal `r = 52u`, side `73.5u`) nested into a right-pointing CRT phosphor triad with an implicit forward-Play silhouette:
  * **Red (`#E5483B`):** top-left diamond centered at `(95, 68)`
  * **Green (`#22C55E`):** nested right-center diamond centered at `(155, 128)`
  * **Blue (`#3B82F6`):** bottom-left diamond centered at `(95, 188)`
* **Gutters:** `16u` vertical gap between Red/Blue and `11.3u` perpendicular diagonal channels between Green and Red/Blue so the silhouette stays crisp down to `16px`.
* **Monochrome rule:** Single-color contexts use `#F4F2EC` (on dark) or `#0C0C0E` (on light) via `SlateRgbMark(monochromeColor = ...)`. Never apply gradients, drop shadows, or bevel overlays to the symbol.

### 2.2 Wordmark — **Condensed Bold Uppercase `SLATE`**
* **Construction (`540×164` grid):** Archivo at width `66`, weight `800`, converted to outlines, with hand-set gaps so `L–A–T` sits as evenly as `S–L` and `T–E`. `#F4F2EC` on dark, `#141417` on light. The `A` has its crossbar.
* **One outline everywhere:** `WORDMARK_PATH` in `SlateBrandMark.kt` is the same path as in `brand/`, `tv_banner.xml` and the phone setup page. `WordmarkTest` fails when one copy differs.

### 2.3 Invariant Lockup, Clear Space & Minimum Sizes
* **Sidebar Lockup (`SlateBrandMark`):**
  * **Collapsed (`72dp` rail):** Renders ONLY `SlateRgbMark` at `30×30dp` (`padding(start = 20.dp)` → `x = 20..50dp`, centered on the rail's `35dp` optical spine alongside nav icons and the profile avatar).
  * **Expanded (`216dp` rail):** Keeps `SlateRgbMark` in the exact same position, size, and shape (zero jump, zero morph) while revealing `SlateWordmark` (`66×20dp`, `10dp` gap) to its right via `160ms` `FastOutSlowInEasing` (instant `0ms` when reduced motion is enabled).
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

### 2.5 Where the brand shows inside the app
Used in a few places so it stays special. Not every heading gets a block.
* **Screen names** (`LIVE TV`, `MOVIES`, `SETTINGS`, `WHO’S WATCHING?`) are uppercase in the title typeface. Film, series and people's names use the same typeface in their own case.
* **The line under a page's selected tab** is red, green and blue in equal thirds. Tabs further in, such as seasons, keep a plain line.
* **`SlateRgbBar`** sits across the top of the setup screen, as on the TV banner, and under `WHO’S WATCHING?`.
* **`SlateSpinner`** is the symbol with its three squares lighting in turn. It is the only loading indicator for a page.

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
| `stateRating` | `#F2C14E` | **Reserved exclusively** for star ratings (`★ 8.7`) |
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
* A selected tab has a `2dp` underline (the brand colours on a page's own tabs). A chosen option has a check mark. Neither is a fill.

| Piece | Implementation | Notes |
| :--- | :--- | :--- |
| Row, choice list, bottom panel, confirm, tab, group heading, meta line, empty, loading | `LineKit.kt` | `SlateRow`, `SlateChoiceList`, `SlateBottomPanel`, `SlateConfirmPanel`, `SlateTab`, `GroupHeading`, `MetaLine`, `SlateEmptyState`, `SlateLoadingState`, `SlateSpinner` |
| Buttons and focusable cards | `SlateFocusable.kt` | `SlateActionButton`, `SlateFocusableCard` |
| Screen header with tabs | `SubNavBar.kt` | Uppercase name, quiet count, text tabs |
| Page scrolling | `CalmScroll.kt` | A page moves only when the focused thing isn't fully in view, and only that far. `RowScroll` gives a sideways row the TV's usual motion back; `holdsSideways` (`SlateFocusable.kt`) keeps Right at the end of a row from jumping to another one |
| Shelf and its caption line | `ShelfFeed.kt` | One line names the focused card, starting at that card's left edge; its space is always there. Cards carry no text or badges, except the download mark; the caption names the download state |
| Cards | `MediaCards.kt` | Poster `112dp` `2:3`; channel card `208dp` `16:9` with logo tile, number and `3dp` red progress; `SizedImage` decodes at card size |
| Download mark and line | `Downloads.kt` | The one thing drawn on a poster: a small round mark bottom right (queued, downloading, paused, failed, downloaded) and, while unfinished, a progress line in place of the watched line. Failed uses `stateLive` |
| Premium lock | `PremiumLock.kt` | The one mark for something the plan doesn't include, on TV and touch. The action keeps its plain name (no "Premium" text): a button swaps its icon for the lock, a row carries it at its end, and a player control keeps its icon with a small lock beside it (a bare lock in the player is the touch-only screen lock). Choosing it opens the Premium page for that feature. Never dimmed, disabled or hidden, except from Kids, who are never sold to |
| Picture with words | `HeroStage.kt` | `heroScrim` draws left and bottom scrims in one pass |
| Rail | `SlateSidebar.kt` | Icons on bare canvas; opens to `216dp` over a scrim |
| Words for data | `Format.kt` | "2h 46m", "S1 E5", sentence-case row titles |

**Screens.**
* **Home:** a Featured banner, then shelves; the banner scrolls away with the page. Updates are one quiet line over the banner.
* **Movies / Series:** Discover opens with the same kind of banner over shelves. Genres and All are a text list beside a five-column poster grid. Streaming is a text list of services beside that service's page: its shelves (no banner), then Browse all, which opens the grid.
* **Featured:** a recent, well rated title the profile hasn't started. The best six take turns, four hours each.
* **Detail:** full-bleed picture, title, facts, three lines of synopsis, one line of cast, actions; a download button; season tabs, `Download season` / `Next 3 unwatched`, and a shelf of episode cards (16:9 still, progress line, download mark, number and title, facts, download state); More like this. Source quality and provider appear only in More sources (bottom panel).
* **Library:** one page of shelves with counts.
* **Settings:** section names on the left, that section's rows on the right, one line of help for the focused row. A choice list replaces the rows in place. Downloads and recording shows one storage bar (downloads, recordings, free) with a legend. Server addresses are masked.
* **Setup:** QR on the left, title, three steps, address and progress in words on the right.
* **Profiles:** round avatars; add and edit are two columns (choices, preview), with a colour for everyone and a character for kids. **PIN:** four dots over one row of digits.

**Rail destinations:** Search, Home, Live TV, Movies, Series, Library; then Profiles and Settings. Left from the first column opens the rail; Back steps from content to tabs to rail.

**Player and Search keys:** both route D-pad keys through a small state machine rather than geometric focus. The player shows one level at a time (clean screen, line, controls, then a panel, row or guide) and `Back` returns to the control that opened it. Search opens on the microphone, with keys below it and history or grouped results below those.

Spacing and radii come from `SlateSpace` and `SlateRadius` / `SlateShapes`.

---

### Phones and tablets (`ui/touch/`)

Same app and same tokens; the layout, sizes and input differ. `FormFactor` picks the shell: TV, phone (smallest width under 600 dp) or tablet.

- **Navigation:** five destinations (Home, Live TV, Movies, Series, Library). Bottom tabs on a phone, a labelled side rail on a tablet. Search and the profile sit in the page header on a phone and in the rail on a tablet.
- **Insets:** a screen owns its top inset through `TouchPageHeader`; the shell owns the sides, bottom and tabs; full-screen layers own all of them.
- **Touch, not focus:** no focus border or focus scale. Targets are at least 48 dp. Tap opens, long-press shows the same menu the TV shows on a held Select.
- **Sheets and panels:** choices open in a bottom sheet on a phone and a side panel on a tablet.
- **Guide:** a list by time on a phone; the grid with details beside it on a tablet.
- **Player:** picture on top with actions and channels below in portrait; full screen in landscape. The padlock ignores every touch, and Back, until it is held.
- **No recording:** only TVs record. Touch has no record actions, marks, locks or `Scheduled` tab, and its Premium pages offer downloads.
- **Words:** messages shared with the TV pass through `touchWords`, so "this TV" becomes "this phone" or "this tablet".

The colour, brand, type-pure row, artwork, scrim and reduced-motion rules above apply unchanged.

## 5. Typography (`SlateTheme.typography`)

Titles are Archivo Condensed (`SlateTitleFont`, built by `tools/font/build-title-font.mjs`); everything else is the system sans-serif. Sentence case except screen names, tabular figures on numbers, nothing under `12sp`. Facts join with " · ".

| Role | Size / line | Weight | Use |
| :--- | :---: | :---: | :--- |
| `displayHero` | `38 / 40` | Title typeface | Title over a picture |
| `screenTitle` | `28 / 32` | Title typeface | Screen name |
| `rowHeading` | `16 / 22` | SemiBold | Shelf and group headings, with a `12sp` muted count |
| `rowText` | `14 / 18` | SemiBold | Rows and buttons |
| `bodySynopsis` | `13 / 19` | Regular | Synopsis and messages |
| `cardTitle` | `13 / 17` | SemiBold | Card titles |
| `metaTabular`, `techReadout` | `12 / 16` | Medium / SemiBold | Facts, counts, help |

---

## 6. Motion, performance and accessibility

* `150–180ms` ease-out on transform and alpha only, read in `graphicsLayer` or draw lambdas; instant when `SlateTheme.isReducedMotion`.
* Focus never changes padding or border geometry, so nothing shifts.
* Images are requested at their drawn size; scrims are one draw pass, never stacked full-screen layers.
* Opening a page switches to it at once and shows the spinner in the middle of the content area until there is something to show; empty and error states are a left-aligned title, one sentence and one action.
* Body and metadata ink keep at least `4.5:1` contrast.
