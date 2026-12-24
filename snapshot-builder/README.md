# Title catalogue

Slate matches a playlist against a file of film and series details. Two builders write that file, in the same format:

| | TMDB (default) | TheTVDB |
| --- | --- | --- |
| Build the app with | nothing extra | `-Pslate.catalogue=tvdb` |
| Builder | `build_snapshot.py` | `build_tvdb_snapshot.py` |
| Key, in `.env` | `TMDB_API_KEY` | `TVDB_API_KEY` (never goes in the app) |
| Bundled file | `catalog_seed.json.gz` | `catalog_seed_tvdb.json.gz` |
| Hosted at `catalog.getslate.fyi` | `/v1/catalog.json.gz` | `/v1/tvdb/catalog.json.gz` |
| Star ratings | TMDB's | From a second file: critics' averages for films, viewers' ratings for series. Other titles show the playlist's own |
| "New on" rows | Everything streaming there in the US | Titles that service made or first showed |
| US age rating (Kids shows only rated titles) | Most films | About a quarter of films |
| Weekly chart | Yes | No: rows say "Popular" instead of "Trending" |
| Related titles | TMDB's recommendations | The rest of the franchise, then titles sharing tags, leads and genres |
| Cast and description | Looked up when a title opens | In the file |

## Build TheTVDB's file

```bash
python3 snapshot-builder/build_tvdb_snapshot.py --mode full --cache snapshot-builder/out/tvdb/cache.json.gz --copy-android-seed
```

The first full run takes about ten minutes. With `--cache`, later runs ask only for titles that changed. It writes nothing if a list page or more than 2% of titles fail.

## Build its ratings

```bash
python3 snapshot-builder/build_ratings.py --out snapshot-builder/out/tvdb/ratings.json.gz --copy-android-seed
```

This needs no key and takes about a minute. The file is bundled as `ratings_seed.json.gz` and hosted at `/v1/tvdb/ratings.json.gz`. The app joins it to the catalogue by IMDb id, on the TV.

- **Films:** the average of Rotten Tomatoes' average rating and Metacritic's score, as listed on Wikidata (CC0). A film's page says "critics" after the number. Don't show either site's name or logo.
- **Series:** TVmaze's viewer rating, under CC BY-SA 4.0. That licence covers the whole file, so never merge these ratings into the catalogue file. TVmaze must be credited with a link.

## Switch the app to TheTVDB

1. Add the repository secret `TVDB_API_KEY` and set the repository variable `TVDB_CATALOGUE` to `on`, then run the "Build Daily Catalogue Snapshot" workflow once.
2. In the website repo, set `SERVING_TVDB` to `on` in `catalog/wrangler.jsonc` and deploy the catalogue host.
3. Build both files above, then the release with `-Pslate.catalogue=tvdb`.
4. In the website repo, set `catalogue` to `tvdb` in `src/config.ts` and deploy with that release.

Installed TMDB builds keep working until they update, because the two files have separate addresses. To stop TMDB's daily build, set the repository variable `TMDB_CATALOGUE` to `off`. To go back, build without the property: the app reloads TMDB's file by itself.
