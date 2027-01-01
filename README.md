<p align="center">
  <picture>
    <source media="(prefers-color-scheme: dark)" srcset="brand/slate-lockup-dark.svg">
    <img alt="Slate" src="brand/slate-lockup-light.svg" width="360">
  </picture>
</p>

<p align="center"><strong>One fast, tidy TV app for your media server, your shared folders and your live TV.</strong><br>
Open source, no ads, for Google TV and Android TV.</p>

<p align="center">
  <a href="https://github.com/bostondv/slate/releases/latest"><img alt="Latest release" src="https://img.shields.io/github/v/release/bostondv/slate?label=release"></a>
  <a href="LICENSE"><img alt="Licence: GPL-3.0-or-later" src="https://img.shields.io/badge/licence-GPL--3.0--or--later-blue"></a>
  <img alt="Android 8 or newer" src="https://img.shields.io/badge/Android%20TV-8%2B-3DDC84">
</p>

<p align="center">
  <a href="#install"><strong>Install</strong></a> ·
  <a href="https://www.getslate.fyi">Website</a> ·
  <a href="CHANGELOG.md">What's new</a> ·
  <a href="#build-it">Build it</a>
</p>

![Slate's Home screen, with invented titles](.github/screenshots/home.jpg)

Slate is a player. **It comes with no channels, playlists or content.** You bring your own.

## What you get

- **Everything in one place.** Plex, Jellyfin, Emby, SMB/NAS, Xtream Codes, M3U and MAC/Stalker portals.
- **One card per title.** Slate groups duplicate copies of a film and picks a good one.
- **A guide you can use.** XMLTV listings and catch-up across thousands of channels.
- **Plays what you throw at it.** Media3 with FFmpeg audio decoding, plus LibVLC as a fallback.
- **Made for the whole house.** Profiles, with kids profiles behind a PIN.
- **No typing with a remote.** Scan a code and add your source from your phone.
- **Private.** Your library lives on the TV. Sync is optional and encrypted before it leaves the device.

| Movies and series | Live TV guide |
| --- | --- |
| ![Movies, with invented titles](.github/screenshots/movies.jpg) | ![The live TV guide, with invented channels](.github/screenshots/guide.jpg) |
| **Details** | **Setup from your phone** |
| ![A title's detail screen, invented](.github/screenshots/detail.jpg) | ![The setup screen with its QR code](.github/screenshots/setup.jpg) |

## Install

You need a Google TV or Android TV device with Android 8 or newer.

1. On the TV, install **Downloader** (by AFTVnews) from Google Play.
2. Allow Downloader to install unknown apps, in the TV's settings.
3. In Downloader, enter code **6266796**, or `getslate.fyi/apk`.
4. Open Slate and scan the code with your phone to add your source.

Using adb, or want the checksum? See [the download page](https://www.getslate.fyi/download) or [Releases](https://github.com/bostondv/slate/releases).

## Free and Premium

| | Free | Premium |
| --- | --- | --- |
| Every player feature | Yes | Yes |
| Live TV recording (on TV) | No | Yes |
| Devices | One | Up to 10 |
| Playlists | One | More than one |
| Sync between devices | No | Yes |

Premium is $2.99 a month, $19.99 a year or $49.99 once. Monthly and yearly start with a 14-day trial. It pays for the work and the sync server.

If Slate is useful to you, a ⭐ helps other people find it.

## Build it

You need JDK 17 and the Android SDK (platform 36). Point `local.properties` at the SDK, then:

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew --no-watch-fs :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open Slate on the TV and scan the code with your phone to add a playlist. No playlist to hand? `tools/mock-provider` serves an invented one.

Titles, artwork, cast and trailers come from TheTVDB, ratings from Wikidata and TVmaze, and next episode dates from TVmaze. Debug builds download these files. To bundle them, put your own `TVDB_API_KEY` in a `.env` file at the repo root and build them once:

```bash
python3 snapshot-builder/build_tvdb_snapshot.py --mode full --cache snapshot-builder/out/tvdb/cache.json.gz --copy-android-seed \
  --extras-out snapshot-builder/out/tvdb/extras.json.gz --ids-out snapshot-builder/out/tvdb/series-ids.json
python3 snapshot-builder/build_ratings.py --out snapshot-builder/out/tvdb/ratings.json.gz --copy-android-seed
python3 snapshot-builder/build_episodes.py --ids snapshot-builder/out/tvdb/series-ids.json --out snapshot-builder/out/tvdb/episodes.json.gz --copy-android-seed
```

To use TMDB instead, build with `-Pslate.catalogue=tmdb`. Both are described in [snapshot-builder](snapshot-builder/README.md).

| `.env` key | Used for |
| --- | --- |
| `TVDB_API_KEY` | Building the catalogue. Never goes in the app |
| `TMDB_API_KEY` | The same, plus details in the app, for `-Pslate.catalogue=tmdb` builds |
| `XTREME_HOST`, `XTREME_USER`, `XTREME_PASSWORD` | Optional playlist prefill, debug builds only |

`.env` is ignored by git. Keep it that way.

Debug builds have no playlist limit. To work on accounts and Premium, build with `-Pslate.cloud=staging`: it uses the test server, where the Free limits apply and Stripe takes test cards.

## Check your change

```bash
./gradlew --no-watch-fs slateLint :app:lintDebug :app:compileDebugKotlin :app:testDebugUnitTest :slate-core:jvmTest
cd snapshot-builder && python3 -m unittest
```

`tools/check.py` runs both, and skips them if nothing they read has changed since they last passed.

Apple apps use the shared code as `SlateCore.xcframework`. To check it still builds (macOS with Xcode):

```bash
./gradlew --no-watch-fs :slate-core:smokeCheckXCFramework
```

It is written to `slate-core/build/XCFrameworks/debug/`.

## Contribute

Bug reports and pull requests are welcome: see [CONTRIBUTING.md](CONTRIBUTING.md). Report a vulnerability privately, as in [SECURITY.md](SECURITY.md).

## Release

Add a `## vMAJOR.MINOR.PATCH - YYYY-MM-DD` heading ([semantic versioning](https://semver.org): patch for fixes, minor for new features, major for breaking changes) with its notes at the top of [CHANGELOG.md](CHANGELOG.md) and push it to `main`. The heading is also the app's version. Nothing is released until you run:

```bash
tools/release/release.sh
```

It shows the notes and asks first. Then the [Release workflow](.github/workflows/release.yml) runs the checks, builds and signs the app, and publishes a GitHub release with those notes, the APK and its checksum. Add `--check` to only see whether it's ready.

For a beta, use a heading like `## v1.2.0-beta.1 - YYYY-MM-DD` and run the same command. It becomes a GitHub prerelease, offered only to people who turned on Settings, About, Beta releases or used the beta link on the download page. For the next beta, change that heading to `-beta.2`; to finish, change it to `v1.2.0`, which everyone gets, beta users included. A beta is optional.

To build and publish from your own machine instead, run `tools/release/build.sh`, then `tools/release/publish.sh`. The signing key is never in the repo. Without it you can still build the app, signed with your local debug key.

## Find your way around

- [ARCHITECTURE.md](ARCHITECTURE.md): how it works, and the speed targets
- [DESIGN.md](DESIGN.md): the visual system
- [PRODUCT.md](PRODUCT.md): who it's for and what it won't do
- [AGENTS.md](AGENTS.md): rules for anyone, or anything, changing the code

## Licence

Slate is free software under the [GNU General Public License](LICENSE), version 3 or later. You can use, study, change and share it, and anything you distribute that's built from it must be under the same terms.

The whole app is here, including the code that talks to Slate Premium. Premium pays for an optional service, account sync between TVs, that runs on our server. The server's code is not in this repo.

Titles use [Archivo](https://github.com/Omnibus-Type/Archivo), under the [SIL Open Font License](tools/font/OFL.txt).

The Slate name, wordmark and symbol in `brand/` are not covered by that licence. Give your own version a different name and logo.

Metadata provided by [TheTVDB](https://thetvdb.com). Please consider adding missing information or [subscribing](https://thetvdb.com/subscribe). Series ratings and episode dates by [TVmaze](https://www.tvmaze.com) (CC BY-SA 4.0), film ratings and series creators from [Wikidata](https://www.wikidata.org) (CC0). Builds made with `-Pslate.catalogue=tmdb` use the TMDB API but are not endorsed or certified by TMDB. Subtitles are provided by [SubDL](https://subdl.com).
