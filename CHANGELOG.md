# Changelog

## v2026.12.24.3 - 2026-12-24

- The guide moves more smoothly, up and down and sideways
- Screens open with shorter pauses
- Going back from a title leaves the shelves where they were

## v2026.12.24.2 - 2026-12-24

- Rename a profile, and give a TV any name you like
- Slate asks for the PIN when it starts on a locked profile
- Forgot a PIN? Set a new one from your phone with your playlist's password
- Start over plays the source you picked for that film
- VLC 3.7.2, ready for newer TVs that need 16 KB memory pages
- A TV that fails to link no longer uses up a place on the account
- Search lines up with the other screens
- A film you unsave leaves Library right away
- Going back to a screen you've already opened no longer reloads your whole library

## v2026.12.24.1 - 2026-12-24

- Title details, artwork and shelves come from TheTVDB, with film ratings from critics and series ratings from TVmaze
- Watch history and saved titles stay with their film or series when the catalogue or the playlist changes

## v2026.12.24 - 2026-12-24

- BOZ-48: Show subtitle names in full and keep the time under the playhead
- BOZ-48: Credit OpenSubtitles and keep live Start over for on-demand matches
- BOZ-48: Don't crash when the guide loses its focused cell
- BOZ-48: Let the guide scroll back to catch-up shows
- BOZ-48: Describe the new player, Search and guide behaviour in the verify notes
- BOZ-48: Keep live categories from two playlists apart
- BOZ-48: Release the stream in the background and reconnect live feeds that just end
- BOZ-48: Voice-first Search with its own keys and grouped results
- BOZ-48: Live TV line, controls, channels row and guide over the picture
- BOZ-48: Settings panel replaces the player drawers
- BOZ-48: Line player for movies, series and catch-up
- Bring the Compose stability notes up to date
- Start over works for a live film that is also in the library
- Faster guide: a move touches two cells, held keys keep the time, focus never lands out of sight
- Release notes for v2026.12.24
- Live TV opens at once from the last channel list
- Add a profile: keyboard stays closed, down from the PIN reaches Create, Kids picture in the sidebar; demo library with several qualities
- Guide shows the show's title first; category row lines up with the tabs
- Demo art: no divider line, channel names readable on light tiles
- Precompile the code Slate uses most; steadier guide test
- Skip intro and recap button, with a switch in Settings
- Hide channel groups, and type a channel number while watching
- Performance runs: refresh once after an install, and pass through an empty Library
- Say plainly when the provider has no recording, and keep code names readable in release builds
- Movies and Series open from memory and are prepared once Home is idle
- Live TV side panel in the player's style, with its buttons always in view
- Faster guide import, lighter poster rows, and shelves that hold still while in use
- Merge the performance tests
- perf journeys: tell the profile avatar apart from Home
- perf journeys: reach the Live tabs from a list row; keep soaking past a lost journey
- Keep profile generation going past a failed journey
- Document the performance runner
- perf journeys: wait for the channel list; never send a second Back on a stale focus report
- Paint Home from the last saved copy on a cold start
- Look up now and next per channel instead of scanning the whole guide; say Play everywhere on demand
- Merge the redesigned screens and accounts with the new player
- Merge remote-tracking branch 'origin/main' into launch
- Update label at the top right in plain words; focus after unlinking; verify notes for accounts and setup
- Corrected details replace a failed playlist, plain update message, focus stays out of the rail while Home loads
- Account fixes from the staging test: paid plan shows at once, mistyped playlists don't count, a new TV can join an account
- perf journeys: wait for content focus before driving a screen
- Merge branch 'launch' into launch-ui
- Release script refuses an APK that carries a playlist login
- perf runner: ignore the launcher's muted previews
- Account and TVs, plan limit prompts, PIN lockout countdown, update notice, category keys
- perf runner: host-timed cold start, sturdier sidebar navigation, skip identical installs
- Merge remote-tracking branch 'origin/main' into launch-ui
- Refill a server that lost its data instead of deleting what the TV has
- Verify feature files match the new screens
- DESIGN.md describes the line design
- perf runner: keep macrobenchmark output in its own folder
- Skip the free check when secure storage fails instead of crashing
- Sync line sits on a matte plate
- Kids editor and PIN wording
- Line design: shared pieces and first pass of every screen (checkpoint, final checks pending)
- Document schema 5, account sync, the setup server and the new build options
- Merge launch
- Add account linking, entitlement, free-tier check and encrypted sync
- Add benchmark build type, test hooks, macrobenchmark journeys and the perf runner
- Public README, GPL licence, and no home-network details in tracked files
- Update check: once a day, tells the viewer where to get a newer version
- Merge launch
- Lock the LAN setup server behind a per-session code, run it only while setup is open, add OpenSubtitles sign-in
- Data layer fixes for launch: playlist-safe merges and categories, stable M3U ids, next episode, safer PIN and errors, schema 5, store and catalogue build options
- Release builds: permanent signing key, calendar version, ARM only, shrunk; bridge APK for debug-signed TVs
- Themed shelves from TMDB keywords; publish the daily catalogue to catalog.getslate.fyi
- Add a deterministic mock Xtream provider with original demo artwork

## v2026.12.24 - 2026-12-24

**New**
- New player: the picture, one timeline, and controls when you ask for them. Live TV has a channel row, the guide over the picture, and channel numbers on the remote.
- New Search: speak or type, with films, series and channels in one list.
- Every other screen redrawn to match.
- Skip intro and recap button, for shows that introdb.app knows. Turn it off in Settings, Playback.
- Go back in the guide and play shows you missed, where your provider keeps recordings.
- Hide channel groups you never watch, in Settings, Live TV.
- Themed shelves on Home, and Home shows at once when you open Slate.
- Slate tells you when a newer version is out.

**Faster**
- Opens to a full Home in about half a second on a Google TV Streamer. It took nine.
- Scrolling is smoother, and a playlist update takes a third of the time.

**Fixed**
- Shelves no longer move under you during an update.
- Two playlists no longer mix up their live categories.
- Phone setup only works with the address on the TV, and only while that screen is open.

## v2026.12.23 - 2026-12-23

- BOZ-44: Enable Compose Compiler Metrics and fix unstable recompositions
- BOZ-45: Kids Mode Live TV: parent allowlist for categories and channels
- BOZ-46: Resume playback directly when clicking Continue Watching items
- Faster catalog and kids queries, folder categories load before items, first shelf reveals the hero, player key focus target, back up the VLC setting

## v2026.12.20 - 2026-12-20

- Require all repo checks before agents call work done
