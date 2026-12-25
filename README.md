# Slate

A fast, tidy player for your own IPTV playlist on Google TV and Android TV. Slate groups duplicate copies of a film into one card, sorts thousands of channels into a guide you can use, and stays out of the way while you watch.

Slate is a player. It comes with no channels, playlists or content.

- **Playlists:** Xtream Codes and M3U, with XMLTV guides and catch-up
- **Players:** Media3 with FFmpeg audio decoding, and LibVLC for streams Media3 can't play
- **Private:** your library lives on the TV. Sync between TVs is optional and encrypted before it leaves the device
- **One connection:** Slate opens one stream at a time and never tests streams in the background

Website: [getslate.fyi](https://www.getslate.fyi)

## Build it

You need JDK 17 and the Android SDK (platform 35). Point `local.properties` at the SDK, then:

```bash
export JAVA_HOME=/path/to/jdk-17
./gradlew --no-watch-fs :app:assembleDebug
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

Open Slate on the TV and scan the code with your phone to add a playlist. No playlist to hand? `tools/mock-provider` serves an invented one.

Titles, artwork and shelves come from TheTVDB, and ratings from Wikidata and TVmaze, and next episode dates from TVmaze. Debug builds download these files. To bundle them, put your own `TVDB_API_KEY` in a `.env` file at the repo root and build them once:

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
| `OPENSUBTITLES_API_KEY` | Finding subtitles in the player |
| `XTREME_HOST`, `XTREME_USER`, `XTREME_PASSWORD` | Optional playlist prefill, debug builds only |

`.env` is ignored by git. Keep it that way.

## Check your change

```bash
./gradlew --no-watch-fs slateLint :app:lintDebug :app:compileDebugKotlin :app:testDebugUnitTest
cd snapshot-builder && python3 -m unittest
```

## Release

`tools/release/build.sh` builds the signed APKs into `dist/`. The version is the newest heading in [CHANGELOG.md](CHANGELOG.md). The signing key lives outside the repo; without it, release builds are signed with your local debug key.

## Find your way around

- [ARCHITECTURE.md](ARCHITECTURE.md): how it works, and the speed targets
- [DESIGN.md](DESIGN.md): the visual system
- [PRODUCT.md](PRODUCT.md): who it's for and what it won't do
- [AGENTS.md](AGENTS.md): rules for anyone, or anything, changing the code

## Licence

Slate is free software under the [GNU General Public License](LICENSE), version 3 or later. You can use, study, change and share it, and anything you distribute that's built from it must be under the same terms.

The Slate name, wordmark and symbol in `brand/` are not covered by that licence. Give your own version a different name and logo.

Metadata provided by [TheTVDB](https://thetvdb.com). Please consider adding missing information or [subscribing](https://thetvdb.com/subscribe). Series ratings and episode dates by [TVmaze](https://www.tvmaze.com) (CC BY-SA 4.0), film ratings and series creators from [Wikidata](https://www.wikidata.org) (CC0). Builds made with `-Pslate.catalogue=tmdb` use the TMDB API but are not endorsed or certified by TMDB. Subtitles are provided by [OpenSubtitles.com](https://www.opensubtitles.com).
