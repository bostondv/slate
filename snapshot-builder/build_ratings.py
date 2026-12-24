#!/usr/bin/env python3
"""Build Slate's ratings file, for the catalogue that has none (TheTVDB's).

Films get the average critics gave them, from Wikidata. Series get viewers' ratings from TVmaze. Both are out of ten
and keyed by IMDb id. The file stays apart from the catalogue: TVmaze's licence (CC BY-SA 4.0) covers the whole file
its data is in. Needs no key.

    python3 snapshot-builder/build_ratings.py --out snapshot-builder/out/tvdb/ratings.json.gz --copy-android-seed
"""

from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor
import gzip
from itertools import count
import json
from pathlib import Path
import re
import sys
import time
from typing import Any, Callable, Dict, Iterable, List, Optional
import urllib.error
import urllib.parse
import urllib.request

REPO_ROOT = Path(__file__).resolve().parent.parent
ANDROID_SEED = REPO_ROOT / "app/src/main/assets/ratings_seed.json.gz"
USER_AGENT = "title-ratings-builder/1.0"

# Critics' averages on Wikidata, and the most each can be: Rotten Tomatoes' average rating and Metacritic's score.
# Rotten Tomatoes' percentage is left out: it counts good reviews, so 90% doesn't mean 9 out of 10.
AVERAGE_RATING, METASCORE = "Q108403540", "Q106515043"
OUT_OF = {AVERAGE_RATING: 10, METASCORE: 100}
WIKIDATA_QUERY = f"""
SELECT ?imdb ?method ?score ?date ?rank WHERE {{
  VALUES (?by ?method) {{ (wd:Q105584 wd:{AVERAGE_RATING}) (wd:Q150248 wd:{METASCORE}) }}
  ?film wdt:P345 ?imdb; p:P444 ?review.
  ?review pq:P447 ?by; pq:P459 ?method; ps:P444 ?score; wikibase:rank ?rank.
  FILTER(?rank != wikibase:DeprecatedRank)
  OPTIONAL {{ ?review pq:P585 ?date }}
}}"""

TVMAZE_PAGES_AT_ONCE = 6

# About 25,000 films and 11,000 series are rated. Far fewer means a source broke.
MIN_FILMS = 18_000
MIN_SERIES = 8_000


def fetch_json(url: str, accept: str = "application/json", tries: int = 8) -> Any:
    """The parsed answer, or None for a page that doesn't exist."""
    for attempt in range(1, tries + 1):
        try:
            request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT, "Accept": accept, "Accept-Encoding": "gzip"})
            with urllib.request.urlopen(request, timeout=90) as response:
                body = response.read()
                return json.loads(gzip.decompress(body) if response.headers.get("Content-Encoding") == "gzip" else body)
        except urllib.error.HTTPError as error:
            if error.code == 404:
                return None
            if attempt == tries or error.code not in (429, 500, 502, 503, 504):
                raise
            time.sleep(5)
        except (OSError, ValueError):
            if attempt == tries:
                raise
            time.sleep(2)
    return None


def out_of_ten(score: str, most: int) -> Optional[float]:
    """"74/100", "7.4/10" or a bare "74" as 7.4. None for "tbd" or a scale that isn't this source's."""
    match = re.fullmatch(r"(\d+(?:\.\d+)?)(?:/(\d+))?(?: \(.*\))?", score.strip())
    if not match or match[2] not in (None, str(most)):
        return None
    value = float(match[1]) * 10 / most
    return value if 0 < value <= 10 else None


def film_ratings(rows: Iterable[Dict[str, Any]]) -> Dict[str, float]:
    """Each film's critics' average. A film scored by both sources gets the middle of the two."""
    best: Dict[str, Dict[str, tuple]] = {}
    for row in rows:
        imdb = row["imdb"]["value"]
        method = row["method"]["value"].rsplit("/", 1)[-1]
        value = out_of_ten(row["score"]["value"], OUT_OF[method])
        if value is None or not re.fullmatch(r"tt\d+", imdb):
            continue
        # Several scores from one source: the one editors prefer, then the newest
        order = (row["rank"]["value"].endswith("PreferredRank"), row.get("date", {}).get("value", ""), value)
        scores = best.setdefault(imdb, {})
        scores[method] = max(scores.get(method, order), order)
    return {imdb: round(sum(order[2] for order in scores.values()) / len(scores), 1) for imdb, scores in best.items()}


def series_ratings(shows: Iterable[Dict[str, Any]]) -> Dict[str, float]:
    ratings: Dict[str, float] = {}
    for show in shows:
        imdb = (show.get("externals") or {}).get("imdb") or ""
        value = (show.get("rating") or {}).get("average")
        if value and re.fullmatch(r"tt\d+", imdb):
            ratings.setdefault(imdb, round(float(value), 1))
    return ratings


def fetch_films() -> List[Dict[str, Any]]:
    query = urllib.parse.urlencode({"query": WIKIDATA_QUERY})
    return fetch_json(f"https://query.wikidata.org/sparql?{query}", "application/sparql-results+json")["results"]["bindings"]


def fetch_series(fetch: Callable[[str], Any] = fetch_json) -> List[Dict[str, Any]]:
    """Every show on TVmaze. Its list ends at the first page that doesn't exist."""
    shows: List[Dict[str, Any]] = []
    with ThreadPoolExecutor(TVMAZE_PAGES_AT_ONCE) as pool:
        for first in count(0, TVMAZE_PAGES_AT_ONCE):
            numbers = range(first, first + TVMAZE_PAGES_AT_ONCE)
            pages = list(pool.map(lambda number: fetch(f"https://api.tvmaze.com/shows?page={number}"), numbers))
            for page in pages:
                shows.extend(page or [])
            if None in pages:
                return shows
    return shows


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--copy-android-seed", action="store_true", help=f"also write {ANDROID_SEED.relative_to(REPO_ROOT)}")
    args = parser.parse_args(argv)

    with ThreadPoolExecutor(2) as pool:
        films, series = pool.submit(fetch_films), pool.submit(fetch_series)
        ratings = {"films": film_ratings(films.result()), "series": series_ratings(series.result())}
    print(f"[ratings] {len(ratings['films'])} films, {len(ratings['series'])} series")
    if len(ratings["films"]) < MIN_FILMS or len(ratings["series"]) < MIN_SERIES:
        print("[ratings] too few, so nothing was written", file=sys.stderr)
        return 1

    payload = {
        "version": 1,
        "licence": "https://creativecommons.org/licenses/by-sa/4.0/",
        "credit": "Series ratings from TVmaze (https://www.tvmaze.com). Films' critics' averages from Wikidata (https://www.wikidata.org), CC0.",
        **{kind: dict(sorted(rows.items())) for kind, rows in ratings.items()},
    }
    body = gzip.compress(json.dumps(payload, separators=(",", ":")).encode(), 9, mtime=0)
    for path in [args.out] + ([ANDROID_SEED] if args.copy_android_seed else []):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(body)
    print(f"[ratings] {len(body)} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
