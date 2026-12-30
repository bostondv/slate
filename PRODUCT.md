# Product

<!-- impeccable:product-schema 1 -->

## Platform

android

## Stack

delegated: Native Kotlin + Jetpack Compose for TV + Jetpack Media3 (with FFmpeg audio decoder) + Room SQLite (WAL + FTS5) + Coil 3 + daily GitHub Action / Cloudflare R2 static TMDB snapshot (confirmed by user across planning turns)

## Users

Household TV viewers (starting with internal dogfooding on Google TV, with potential future friends/family and commercial release) sitting 8–12 feet from a 16:9 television in an evening living room, using a 5-button Google TV D-pad remote to find something great to watch—Live TV, Movies, or Series—within 15 seconds.

The same app also runs on Android phones and tablets, for watching away from the TV and for finding and managing things by touch.

## Product Purpose

A discovery-first Bring-Your-Own-Playlist (BYOP) Android TV / Google TV media player for Xtream Codes playlists (a modern alternative to TiviMate and Chillio). It transforms messy IPTV feeds into a fast, reliable, Netflix-style blended Home screen that surfaces genuinely popular new releases, newest titles per major streaming provider (Netflix, Apple TV+, HBO/Max, Disney+, Prime Video, Hulu, Paramount+, Peacock), and favorite Live TV channels—filtering out low-budget filler, CAM rips, and duplicate copies.

## Positioning

- **Catalog-first local matching & deduplication:** Joins the user's Xtream playlist locally against a daily ~5–8 MB TMDB snapshot in seconds on-device, collapsing 4–6 messy duplicate streams into one clean card with automatic best-source selection and failover.
- **Blended Home with strict row purity:** Combines Live TV, Movies, and Series on Home via an on-device Row Ranking Engine (~40+ candidate categories, including per-streaming-provider "Most Recent First" shelves), while guaranteeing every individual row is strictly one type (`LIVE_TV`, `MOVIE`, or `SERIES`)—never mixed.
- **Real asset honesty:** Designed strictly around real assets returned by TMDB (`2:3` vertical posters, `16:9` widescreen backdrops) and Xtream/XMLTV (`stream_icon` channel logo PNGs + EPG text—no fake live video thumbnails).

## Operating Context

- 16:9 television screens viewed at 10-foot distance in dim/warm living rooms, operated exclusively via D-pad (Up/Down/Left/Right/Select/Back).
- Phones and tablets held in the hand, in portrait, landscape or split screen, operated by touch.
- 2 GB RAM Google TV sticks (Chromecast with Google TV, Onn 4K, Google TV Streamer) requiring <400 ms cached cold start and low memory overhead.
- Local Wi-Fi QR phone-browser onboarding (zero remote typing, zero companion app).
- Phase 1 ships a real vertical slice (both VOD and 1D "Now & Next" Live TV; zero fake/mocked home screens).

## Capabilities and Constraints

- Strict BYOP architecture: zero stream proxying, zero bundled playlists, zero user data on developer servers.
- Single-connection IPTV slot safety: no bulk stream probing, no remote seek-bar thumbnail scraping; strict teardown on channel switch.
- Mass-market pleasable yet differentiated from generic dark-red Netflix/IPTV clones.

## Evidence on Hand

- Full product & taxonomy plan: `tv_mate_alternative_plan.md`.
- Real asset constraints confirmed: TMDB `2:3` posters (`w342`), TMDB `16:9` backdrops (`w1280`/`w780`), Xtream PNG channel logos + XMLTV text (no live stream frame grabs).

## Product Principles

- **Minimal in breadth, real in depth:** Every POC screen runs on real data and production architecture—never fake scaffolding.
- **Signal over noise:** Demote CAM rips, unrated B-movies, and duplicates out of discovery shelves automatically.
- **Strict row purity:** Each Home shelf is always exclusively Live TV, Movies, or Series.
- **10-foot clarity and speed:** Instant startup, unmistakable D-pad focus, effortless scanability from across the room.
- **Honest design-to-data fit:** Never design UI around media assets (like live video previews) that the protocol cannot safely supply.

## Accessibility & Inclusion

- 10-foot legibility on 1080p/4K TVs (high contrast >= 4.5:1 for body text, clear D-pad focus rings that never disappear against bright poster art, generous spacing to avoid visual fatigue in dark rooms).
