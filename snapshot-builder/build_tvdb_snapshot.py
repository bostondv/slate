#!/usr/bin/env python3
"""Builds the title catalogue from TheTVDB, in the same file format as build_snapshot.py (TMDB).

Used by apps built with -Pslate.catalogue=tvdb. Two things differ from the TMDB catalogue:

- TheTVDB has no star ratings. `va` is always 0, and `p` and `vc` come from the title's place in TheTVDB's
  own popularity order, scaled like TMDB's numbers. The app ranks with them and never shows them.
- Titles keep their TMDB id, which TheTVDB lists, so history, saved titles and sync carry over between
  sources. A title without one gets TVDB_ID_BASE + its TheTVDB id.
"""
from __future__ import annotations

import argparse
from bisect import bisect_right
from concurrent.futures import ThreadPoolExecutor
from datetime import date, timedelta
import gzip
import heapq
import json
import math
from pathlib import Path
import re
import sys
import time
from typing import Any, Dict, Iterable, List, Optional, Sequence, Tuple
import urllib.error
import urllib.request

import motn_availability
import tvdb_extras
from build_snapshot import (
    KEYWORD_MIN_VOTES,
    LOW_SIGNAL_TV_GENRES,
    MAX_RECOMMENDATIONS,
    MicroGenreBits,
    ProviderBits,
    TmdbClient,
    compute_micro_genre_mask,
    load_api_key,
    normalize_title,
    parse_date_safe,
    parse_year,
    truncate_overview,
    write_snapshot_artifacts,
)

TVDB_HOST = "api4.thetvdb.com"
TVDB_BASE_PATH = "/v4"
ARTWORK_ORIGIN = "https://artworks.thetvdb.com"
SEED_PATH = Path(__file__).resolve().parent.parent / "app/src/main/assets/catalog_seed_tvdb.json.gz"

# Must match TVDB_ID_BASE in CatalogSource.kt. Far above any TMDB id and still a 32-bit int.
TVDB_ID_BASE = 1_000_000_000
# The TV has no key to look the full text up with, so it gets more of it than from TMDB.
OVERVIEW_CHARS = 320
CAST_NAMES = 6
# People kept per title for the cast page (the extras file)
CAST_PEOPLE = 12
CREW_PEOPLE = 3
# Raise when `trim_record` changes, so cached records are fetched again.
CACHE_VERSION = 2

TITLE_LIMITS = {"quick": {"M": 1500, "S": 1000}, "full": {"M": 12000, "S": 7000}}
PATHS = {"M": "movies", "S": "series"}
MAX_FAILED_SHARE = 0.02
MAX_FRANCHISE_TITLES = 60
# TheTVDB's popularity builds up over years. The Nth biggest title of this year or last counts as at least the
# (N x 15)th biggest of all time, or new releases would never make the list.
NEW_TITLE_RANK_STEP = 15
# Similar titles: how many of the cast count as leads, and how many titles may share a tag before it says too little.
LEAD_ACTORS = 4
COMMON_TRAIT = 400
# Exported content tags per title: rarest useful tags pointing into one shared list in the snapshot file.
MAX_TITLE_TAGS = 5
MIN_TAG_TITLES = 2
MAX_TAG_TITLES = COMMON_TRAIT

# Tags that describe format, awards, release metadata, or broad genres rather than what a title is about.
USELESS_TAGS = frozenset({
    "based on a book", "based on a novel", "based on a comic", "based on a comic book",
    "based on a true story", "based on a video game", "based on a play", "based on a podcast",
    "based on a tv series", "based on a movie", "based on a true event", "based on a magazine article",
    "based on a newspaper article", "based on a short story", "based on a song", "based on a manga",
    "based on a webcomic", "based on a radio program", "biography fiction", "biography non fiction",
    "adaptation", "remake", "reboot", "sequel", "prequel", "spin off", "spinoff", "miniseries",
    "mini series", "limited series", "anthology", "docuseries", "standalone", "franchise", "original",
    "feature film", "short film", "tv movie", "made for tv", "direct to video", "live action",
    "black and white", "found footage", "silent film", "musical", "animated", "animation", "anime",
    "cgi", "stop motion",
    "critically acclaimed", "award winner", "oscar winner", "emmy winner", "golden globe winner",
    "cult classic", "classic", "underrated", "overrated", "banned", "controversial", "popular",
    "fan favorite", "acclaimed", "box office hit", "blockbuster", "flop", "sleeper hit",
    "aftercreditsstinger", "duringcreditsstinger", "no dialogue", "narrator", "voice over",
    "breaking the fourth wall", "nonlinear timeline", "multiple storylines", "twist ending",
    "cliffhanger", "open ending", "happy ending", "sad ending", "bittersweet ending",
    "ensemble cast", "all star cast", "one man show", "two hander", "single location",
    "bottle episode", "crossover", "holiday special", "pilot", "finale", "remastered",
    "director's cut", "extended cut", "unrated", "censored", "uncensored",
    "drama", "comedy", "action", "adventure", "thriller", "horror", "romance", "crime",
    "mystery", "fantasy", "science fiction", "sci fi", "documentary", "family", "children",
    "kids", "adult", "mature", "teen", "young adult", "dark", "lighthearted", "funny",
    "scary", "sad", "happy", "emotional", "intense", "suspenseful", "exciting", "entertaining",
    "interesting", "boring", "slow", "fast paced", "serious", "silly", "weird", "strange",
    "unique", "realistic", "surreal",
})

# TheTVDB genre name to the TMDB genre ids the app's genre filters and rows use.
MOVIE_GENRES: Dict[str, Tuple[int, ...]] = {
    "action": (28,), "adventure": (12,), "animation": (16,), "anime": (16,), "children": (10751,), "comedy": (35,),
    "crime": (80,), "documentary": (99,), "drama": (18,), "family": (10751,), "fantasy": (14,), "history": (36,),
    "horror": (27,), "martial arts": (28,), "musical": (10402,), "mystery": (9648,), "romance": (10749,),
    "science fiction": (878,), "suspense": (53,), "thriller": (53,), "war": (10752,), "western": (37,),
}
SERIES_GENRES: Dict[str, Tuple[int, ...]] = {
    "action": (10759,), "adventure": (10759,), "animation": (16,), "anime": (16,), "children": (10762,), "comedy": (35,),
    "crime": (80,), "documentary": (99,), "drama": (18,), "family": (10751,), "fantasy": (10765,), "game show": (10764,),
    "horror": (27,), "martial arts": (10759,), "mystery": (9648,), "news": (10763,), "reality": (10764,),
    "science fiction": (10765,), "soap": (10766,), "suspense": (53,), "talk show": (10767,), "thriller": (53,),
    "war": (10768,), "western": (37,),
}

COMPANY_BITS: Dict[str, int] = {
    "netflix": ProviderBits.NETFLIX, "netflix studios": ProviderBits.NETFLIX, "netflix animation": ProviderBits.NETFLIX,
    "hbo": ProviderBits.HBO_MAX, "hbo max": ProviderBits.HBO_MAX, "max": ProviderBits.HBO_MAX, "hbo films": ProviderBits.HBO_MAX,
    "apple tv": ProviderBits.APPLE_TV, "apple tv+": ProviderBits.APPLE_TV, "apple original films": ProviderBits.APPLE_TV,
    "apple studios": ProviderBits.APPLE_TV,
    "disney+": ProviderBits.DISNEY_PLUS, "disney plus": ProviderBits.DISNEY_PLUS,
    "prime video": ProviderBits.PRIME_VIDEO, "amazon prime video": ProviderBits.PRIME_VIDEO, "amazon": ProviderBits.PRIME_VIDEO,
    "amazon prime": ProviderBits.PRIME_VIDEO, "amazon studios": ProviderBits.PRIME_VIDEO, "amazon mgm studios": ProviderBits.PRIME_VIDEO,
    "hulu": ProviderBits.HULU,
    "paramount+": ProviderBits.PARAMOUNT_PLUS, "paramount plus": ProviderBits.PARAMOUNT_PLUS,
    "paramount+ with showtime": ProviderBits.PARAMOUNT_PLUS, "cbs all access": ProviderBits.PARAMOUNT_PLUS,
    "peacock": ProviderBits.PEACOCK,
    "fx": ProviderBits.PRESTIGE_CABLE, "fxx": ProviderBits.PRESTIGE_CABLE, "amc": ProviderBits.PRESTIGE_CABLE,
    "showtime": ProviderBits.PRESTIGE_CABLE, "starz": ProviderBits.PRESTIGE_CABLE,
}

# TheTVDB has no tag for heists or whodunits, so those two rows don't appear.
TAG_BITS: Dict[str, int] = {
    "time travel": MicroGenreBits.TIME_TRAVEL, "based on a true story": MicroGenreBits.TRUE_STORY,
    "biography fiction": MicroGenreBits.TRUE_STORY, "biography non fiction": MicroGenreBits.TRUE_STORY,
    "espionage": MicroGenreBits.SPY, "superhero": MicroGenreBits.SUPERHERO, "post apocalyptic": MicroGenreBits.POST_APOCALYPTIC,
    "coming of age": MicroGenreBits.COMING_OF_AGE, "martial arts": MicroGenreBits.MARTIAL_ARTS,
    "outer space": MicroGenreBits.SPACE, "spaceship / space craft": MicroGenreBits.SPACE,
    "courtroom": MicroGenreBits.COURTROOM, "holiday christmas": MicroGenreBits.CHRISTMAS,
}

# (place in the popularity order, value) points measured on the TMDB catalogue; values between are interpolated.
VOTES_BY_RANK = {
    "M": ((1, 42000), (100, 19000), (300, 11800), (1000, 5400), (3000, 1900), (5000, 1000), (8000, 400), (12000, 60)),
    "S": ((1, 28000), (100, 3900), (300, 1800), (1000, 610), (3000, 155), (5000, 60), (7000, 40)),
}
POPULARITY_BY_RANK = {
    "M": ((1, 300), (10, 119), (100, 33), (1000, 10), (3000, 5), (8000, 2.3), (12000, 1)),
    "S": ((1, 800), (10, 220), (100, 87), (1000, 24), (3000, 8.8), (5000, 3.2), (7000, 1)),
}


def value_at_rank(points: Sequence[Tuple[int, float]], rank: int) -> float:
    """Interpolates on log scales, which is how popularity falls off. Flat beyond the last point."""
    index = bisect_right([place for place, _ in points], rank)
    if index >= len(points):
        return float(points[-1][1])
    (place_a, value_a), (place_b, value_b) = points[index - 1], points[index]
    share = math.log(rank / place_a) / math.log(place_b / place_a)
    return value_a * (value_b / value_a) ** share


class TvdbClient(TmdbClient):
    """TheTVDB's v4 API: a project key buys a month-long bearer token."""

    host = TVDB_HOST
    base_path = TVDB_BASE_PATH
    service = "TheTVDB"

    @classmethod
    def login(cls, key: str) -> "TvdbClient":
        request = urllib.request.Request(
            f"https://{TVDB_HOST}{TVDB_BASE_PATH}/login",
            data=json.dumps({"apikey": key}).encode("utf-8"),
            headers={"Content-Type": "application/json", "Accept": "application/json", "User-Agent": "SlateSnapshotBuilder/1.0"},
        )
        try:
            with urllib.request.urlopen(request, timeout=20) as response:
                token = (json.load(response).get("data") or {}).get("token")
        except urllib.error.HTTPError as error:
            raise RuntimeError(f"TheTVDB refused the key (HTTP {error.code}). Check TVDB_API_KEY.") from None
        if not token:
            raise RuntimeError("TheTVDB sent no token. Check TVDB_API_KEY.")
        return cls(token)


def _key(name: Any) -> str:
    return re.sub(r"[\s\-_]+", " ", str(name or "")).strip().lower()


def _image(url: Any) -> str:
    url = str(url or "").strip()
    return f"{ARTWORK_ORIGIN}{url}" if url.startswith("/") else url if url.startswith("https://") else ""


def _names(rows: Any) -> List[str]:
    return [str(row["name"]).strip() for row in rows or [] if isinstance(row, dict) and row.get("name")]


def _english(rows: Any, field: str) -> str:
    texts = [row for row in rows or [] if isinstance(row, dict) and row.get("language") == "eng" and row.get(field) and not row.get("isAlias")]
    return str(max(texts, key=lambda row: bool(row.get("isPrimary")))[field]).strip() if texts else ""


def _title(name: str) -> str:
    """Without the "(2014)" or "(US)" TheTVDB adds to tell namesakes apart. Playlists don't write those."""
    return re.sub(r"(?<=\S)\s+\((?:\d{4}|[A-Z]{2})\)$", "", name.strip())


def _pick_poster(record: Dict[str, Any], artworks: List[Dict[str, Any]], types: Sequence[int]) -> str:
    """The record's own poster, as its small version when there is one. A full poster is too big for a card."""
    chosen = _image(record.get("image"))
    posters = [art for art in artworks if art.get("type") in types and art.get("image")]
    match = next((art for art in posters if _image(art["image"]) == chosen), None)
    if match is None and not chosen and posters:
        match = max(posters, key=lambda art: (art.get("language") == "eng", art.get("score") or 0))
        chosen = _image(match["image"])
    return _image((match or {}).get("thumbnail")) or chosen


def _pick_backdrop(artworks: List[Dict[str, Any]], types: Sequence[int]) -> str:
    """The best-liked background, preferring ones without text."""
    options = [art for art in artworks if art.get("type") in types and art.get("image")]
    if not options:
        return ""
    return _image(max(options, key=lambda art: (not art.get("includesText"), not art.get("language"), art.get("score") or 0))["image"])


def _companies(record: Dict[str, Any], media_type: str) -> List[str]:
    if media_type == "S":
        # Where the show is at home, so originals stay on their own service's shelf
        homes = [record.get("originalNetwork") or {}, record.get("latestNetwork") or {}]
        return _names(homes) or _names(record.get("companies"))
    groups = record.get("companies") or {}
    rows = [row for name in ("studio", "network", "production", "distributor") for row in groups.get(name) or []]
    return _names(rows)


def _remote_id(record: Dict[str, Any], source: str, pattern: str) -> str:
    for row in record.get("remoteIds") or []:
        if source in _key(row.get("sourceName")) and re.fullmatch(pattern, str(row.get("id") or "").strip()):
            return str(row["id"]).strip()
    return ""


# Words in a trailer's name that say it is dubbed for somewhere else
_OTHER_LANGUAGE = re.compile(r"portugu|deutsch|german|fran[cç]ais|french|bande|espa[nñ]ol|latino|tráiler|hindi|italiano|\bvf\b", re.I)
_YOUTUBE = re.compile(r"(?:youtube\.com/(?:watch\?(?:.*&)?v=|embed/|shorts/)|youtu\.be/)([A-Za-z0-9_-]{11})(?![A-Za-z0-9_-])")


def _pick_trailer(rows: Any, original_language: str) -> str:
    """The YouTube id of the best trailer: English before the original language, a trailer before a teaser."""
    best: Tuple[Any, ...] = ()
    chosen = ""
    for row in rows or []:
        match = _YOUTUBE.search(str(row.get("url") or "")) if isinstance(row, dict) else None
        language = str((row or {}).get("language") or "") if match else ""
        # A dub for another country is worse than no trailer
        if not match or language not in ("", "eng", original_language):
            continue
        name = str(row.get("name") or "")
        kind = 0 if re.search(r"clip|featurette|behind|recap|promo|spot", name, re.I) else 1 if re.search("teaser", name, re.I) else 2
        order = (language == "eng", not _OTHER_LANGUAGE.search(name), kind, "official" in name.lower())
        if not chosen or order > best:
            best, chosen = order, match[1]
    return chosen


def _people(rows: Iterable[Dict[str, Any]], limit: int) -> List[List[Any]]:
    """[person id, name, photo path, character] in the order given, each person once."""
    found: Dict[int, List[Any]] = {}
    for row in rows:
        person, name = row.get("peopleId"), str(row.get("personName") or "").strip()
        if isinstance(person, int) and person > 0 and name and person not in found:
            photo = _image(row.get("personImgURL")).replace(ARTWORK_ORIGIN, "", 1)
            found[person] = [person, name, photo, str(row.get("name") or "").strip()]
            if len(found) == limit:
                break
    return list(found.values())


def trim_record(media_type: str, record: Dict[str, Any], artwork_types: Dict[str, List[int]]) -> Dict[str, Any]:
    """Keeps only what the catalogue uses, so the cache stays small and independent of ranking rules."""
    translations = record.get("translations") or {}
    artworks = [art for art in record.get("artworks") or [] if isinstance(art, dict)]
    ratings = [row.get("name") for row in record.get("contentRatings") or [] if _key(row.get("country")) in ("usa", "us")]
    characters = sorted(
        (row for row in record.get("characters") or [] if row.get("personName")),
        key=lambda row: (not row.get("isFeatured"), row.get("sort") or 0),
    )
    actors = [row for row in characters if row.get("peopleType") == "Actor"]
    movie = media_type == "M"
    released = (record.get("first_release") or {}).get("date") if movie else record.get("firstAired")
    seasons = {
        row.get("number") for row in record.get("seasons") or []
        if (row.get("type") or {}).get("type") == "official" and (row.get("number") or 0) > 0
    }
    return {
        "id": int(record["id"]),
        "ti": _english(translations.get("nameTranslations"), "name") or str(record.get("name") or "").strip(),
        "ov": truncate_overview(_english(translations.get("overviewTranslations"), "overview"), OVERVIEW_CHARS),
        "rd": str(released or "")[:10],
        "last": str(record.get("lastAired") or "")[:10],
        "next": str(record.get("nextAired") or "")[:10],
        "y": str(record.get("year") or ""),
        "rt": int(record.get("runtime" if movie else "averageRuntime") or 0),
        "status": str((record.get("status") or {}).get("name") or ""),
        "seasons": len(seasons),
        "genres": [_key(name) for name in _names(record.get("genres"))],
        "companies": _companies(record, media_type),
        "tags": sorted({_key(name) for name in _names(record.get("tagOptions" if movie else "tags"))}),
        "c": str(next((name for name in ratings if name), "")),
        "pp": _pick_poster(record, artworks, artwork_types[f"{media_type}poster"]),
        "bp": _pick_backdrop(artworks, artwork_types[f"{media_type}background"]),
        "ca": list(dict.fromkeys(str(row["personName"]).strip() for row in actors))[:CAST_NAMES],
        "cast": _people(actors, CAST_PEOPLE),
        "di": _people((row for row in characters if row.get("peopleType") == "Director"), CREW_PEOPLE) if movie else [],
        "cr": [] if movie else _people((row for row in characters if row.get("peopleType") == "Creator"), CREW_PEOPLE),
        "tr": _pick_trailer(record.get("trailers"), str(record.get("originalLanguage") or "")),
        "score": float(record.get("score") or 0),
        # Whether there is an English name to show
        "eng": bool(_english(translations.get("nameTranslations"), "name")) or record.get("originalLanguage") == "eng",
        "tmdb": _remote_id(record, "themoviedb", r"[1-9]\d{0,8}"),
        "im": _remote_id(record, "imdb", r"tt\d{5,12}"),
        "lists": [row["id"] for row in record.get("lists") or [] if isinstance(row, dict) and row.get("isOfficial")],
    }


def title_id(facts: Dict[str, Any]) -> int:
    return int(facts["tmdb"]) if facts["tmdb"] else TVDB_ID_BASE + facts["id"]


def describe(media_type: str, facts: Dict[str, Any]) -> Dict[str, Any]:
    """The fields a catalogue row and a coming title share."""
    title = _title(facts["ti"])
    table = MOVIE_GENRES if media_type == "M" else SERIES_GENRES
    return {
        "id": title_id(facts),
        "t": media_type,
        "ti": title,
        "nt": normalize_title(title),
        "rt": max(0, facts["rt"]),
        "g": list(dict.fromkeys(gid for name in facts["genres"] for gid in table.get(name, ()))),
        "c": facts["c"],
        "pp": facts["pp"],
        "bp": facts["bp"],
        "ov": facts["ov"],
    }


def build_item(media_type: str, facts: Dict[str, Any], rank: int, today: date) -> Optional[Dict[str, Any]]:
    """One catalogue row, or None for a title that isn't out, has no poster or can't be matched by name."""
    shared = describe(media_type, facts)
    released = parse_date_safe(facts["rd"])
    year = parse_year(facts["rd"]) or parse_year(f"{facts['y']}-01-01")
    if not shared["nt"] or not facts["pp"] or year < 1920 or year > today.year + 1:
        return None
    if released is None and _key(facts["status"]) not in ("released", "continuing", "ended"):
        return None
    if released is not None and (released - today).days > 30:
        return None

    genres = shared["g"]
    votes = round(value_at_rank(VOTES_BY_RANK[media_type], rank))
    if media_type == "S" and votes < 300 and LOW_SIGNAL_TV_GENRES.intersection(genres):
        return None

    recent = [parse_date_safe(facts["rd"])] if media_type == "M" else [parse_date_safe(facts["last"]), parse_date_safe(facts["next"])]
    window = timedelta(days=45 if media_type == "M" else 10)
    current = any(day is not None and abs(day - today) <= window for day in recent)

    # With no ratings to test, a rating of 10 leaves the popularity, genre and length rules to decide.
    # The two rows that claim critical praise go by TheTVDB's own tag instead.
    moods = compute_micro_genre_mask(
        media_type=media_type, genre_ids=genres, release_year=year, runtime=facts["rt"], vote_average=10.0, vote_count=votes,
        is_now_playing_or_airing=current, number_of_seasons=facts["seasons"], series_status=facts["status"],
    ) & ~(MicroGenreBits.ACCLAIMED_DRAMA | MicroGenreBits.PRESTIGE_DRAMA_TV)
    if 18 in genres and "critically acclaimed" in facts["tags"]:
        moods |= MicroGenreBits.ACCLAIMED_DRAMA if media_type == "M" else MicroGenreBits.PRESTIGE_DRAMA_TV
    if media_type == "S" and "mini series" in facts["genres"]:
        moods |= MicroGenreBits.LIMITED_SERIES
    if votes >= KEYWORD_MIN_VOTES[media_type]:
        for name in [*facts["tags"], *facts["genres"]]:
            moods |= TAG_BITS.get(name, 0)

    providers = 0
    for company in facts["companies"]:
        providers |= COMPANY_BITS.get(re.sub(r" \((us|usa)\)$", "", _key(company)), 0)

    last = facts["last"] if media_type == "S" else ""
    return {
        **shared,
        "rd": facts["rd"] if released else "",
        "ld": last or (facts["rd"] if released else ""),
        "y": year,
        "p": round(value_at_rank(POPULARITY_BY_RANK[media_type], rank), 1),
        "va": 0,
        "vc": votes,
        "pm": providers,
        "mm": moods,
        "ca": ", ".join(facts["ca"]),
        "im": facts["im"],
        "rec": [],
    }


def similar_titles(facts_by_id: Dict[int, Dict[str, Any]], limit: int = MAX_RECOMMENDATIONS) -> Dict[int, List[int]]:
    """For each title, those sharing its rarest tags and lead actors and most of its genres. Popular ones win ties.

    TheTVDB has no recommendations. Titles must be in popularity order.
    """
    traits = {
        title_id: {("tag", tag) for tag in facts["tags"]} | {("actor", name) for name in facts["ca"][:LEAD_ACTORS]}
        for title_id, facts in facts_by_id.items()
    }
    holders: Dict[Tuple[str, str], List[int]] = {}
    for title_id, own in traits.items():
        for trait in own:
            holders.setdefault(trait, []).append(title_id)
    genres = {title_id: set(facts["genres"]) for title_id, facts in facts_by_id.items()}
    place = {title_id: index for index, title_id in enumerate(facts_by_id)}
    result: Dict[int, List[int]] = {}
    for title_id, own in traits.items():
        shared: Dict[int, float] = {}
        for trait in own:
            if len(holders[trait]) <= COMMON_TRAIT:
                weight = (1.0 if trait[0] == "tag" else 0.5) / math.log(1 + len(holders[trait]))
                for other in holders[trait]:
                    shared[other] = shared.get(other, 0.0) + weight
        shared.pop(title_id, None)

        def closeness(other: int) -> float:
            either = genres[title_id] | genres[other]
            alike = len(genres[title_id] & genres[other]) / len(either) if either else 0.0
            return (shared[other] + alike) * alike / math.log(20 + place[other])

        result[title_id] = [other for other in heapq.nlargest(limit, shared, key=closeness) if closeness(other) > 0]
    return result


def _is_useful_tag(tag: str) -> bool:
    return (
        len(tag) >= 2
        and tag not in USELESS_TAGS
        and tag not in MOVIE_GENRES
        and tag not in SERIES_GENRES
    )


def attach_tags(
    items: Sequence[Dict[str, Any]],
    raw_tags_by_item: Dict[Tuple[str, int], Sequence[str]],
    max_per_title: int = MAX_TITLE_TAGS,
    min_titles: int = MIN_TAG_TITLES,
    max_titles: int = MAX_TAG_TITLES,
) -> List[str]:
    """Attach each title's rarest useful tags as indices into one shared tag list.

    Mutates items in place by adding optional `tg` (omitted when empty). Does not touch `rec`.
    Returns the shared tag list ordered most-frequently-used first so common tags get the smallest indices.
    """
    counts: Dict[str, int] = {}
    cleaned: Dict[Tuple[str, int], List[str]] = {}
    for item in items:
        key = (item["t"], item["id"])
        tags = sorted({tag for tag in (_key(t) for t in raw_tags_by_item.get(key, ())) if _is_useful_tag(tag)})
        if tags:
            cleaned[key] = tags
            for tag in tags:
                counts[tag] = counts.get(tag, 0) + 1

    eligible = {tag for tag, count in counts.items() if min_titles <= count <= max_titles}
    if not eligible:
        return []

    chosen_by_key: Dict[Tuple[str, int], List[str]] = {}
    used_counts: Dict[str, int] = {}
    for key, tags in cleaned.items():
        picked = sorted(
            (tag for tag in tags if tag in eligible),
            key=lambda tag: (counts[tag], tag),
        )[:max_per_title]
        if picked:
            chosen_by_key[key] = picked
            for tag in picked:
                used_counts[tag] = used_counts.get(tag, 0) + 1

    tag_list = sorted(used_counts, key=lambda tag: (-used_counts[tag], tag))
    tag_index = {tag: idx for idx, tag in enumerate(tag_list)}
    for item in items:
        picked = chosen_by_key.get((item["t"], item["id"]))
        if picked:
            item["tg"] = sorted(tag_index[tag] for tag in picked)
    return tag_list


def assemble(media_type: str, ranked: Iterable[Dict[str, Any]], today: date) -> List[Dict[str, Any]]:
    """Rows for one media type from facts in popularity order, each linked to its franchise, then to similar titles."""
    items: Dict[int, Dict[str, Any]] = {}
    franchises: Dict[int, List[int]] = {}
    facts_by_id: Dict[int, Dict[str, Any]] = {}
    for rank, facts in enumerate(ranked, start=1):
        item = build_item(media_type, facts, rank, today)
        # Two records can name the same TMDB title; the more popular one came first
        if item is None or item["id"] in items:
            continue
        items[item["id"]] = item
        facts_by_id[item["id"]] = facts
        for franchise in facts["lists"]:
            franchises.setdefault(franchise, []).append(item["id"])
    similar = similar_titles(facts_by_id)
    for title_id, facts in facts_by_id.items():
        related = [other for name in facts["lists"] if len(franchises[name]) <= MAX_FRANCHISE_TITLES for other in franchises[name] if other != title_id]
        items[title_id]["rec"] = list(dict.fromkeys(related + similar[title_id]))[:MAX_RECOMMENDATIONS]
    return list(items.values())


def most_popular(index: Iterable[Dict[str, Any]], limit: int, today: date) -> List[Dict[str, Any]]:
    """The biggest titles in order, with new ones moved up (see NEW_TITLE_RANK_STEP)."""
    by_score = sorted(index, key=lambda row: (-row["score"], row["id"]))
    places = {row["id"]: place for place, row in enumerate(by_score, start=1)}
    recent = [row for row in by_score if row["y"] in (str(today.year), str(today.year - 1))]
    for place, row in enumerate(recent, start=1):
        places[row["id"]] = min(places[row["id"]], place * NEW_TITLE_RANK_STEP)
    return sorted(by_score, key=lambda row: places[row["id"]])[:limit]


def fetch_index(client: TvdbClient, media_type: str, pool: ThreadPoolExecutor) -> List[Dict[str, Any]]:
    """Every title's id, popularity, year and change date. Any missing page would silently drop titles, so it stops the build."""
    path = f"/{PATHS[media_type]}"

    def page(number: int) -> Dict[str, Any]:
        body = client.get_json(path, {"page": number})
        if not body or not isinstance(body.get("data"), list):
            raise RuntimeError(f"TheTVDB's {PATHS[media_type]} list failed on page {number}.")
        return body

    first = page(0)
    links = first.get("links") or {}
    size, total = int(links.get("page_size") or 0), int(links.get("total_items") or 0)
    if size <= 0 or total <= 0:
        raise RuntimeError(f"TheTVDB's {PATHS[media_type]} list didn't say how long it is.")
    rows: Dict[int, Dict[str, Any]] = {}
    for body in [first, *pool.map(page, range(1, math.ceil(total / size)))]:
        for row in body["data"]:
            if isinstance(row, dict) and isinstance(row.get("id"), int) and row.get("image") and row.get("name"):
                rows[row["id"]] = {
                    "id": row["id"], "score": float(row.get("score") or 0), "u": str(row.get("lastUpdated") or ""),
                    "y": str(row.get("year") or row.get("firstAired") or "")[:4],
                    "first": str(row.get("firstAired") or "")[:10],  # series only
                }
    return list(rows.values())


def fetch_artwork_types(client: TvdbClient) -> Dict[str, List[int]]:
    rows = (client.get_json("/artwork/types") or {}).get("data") or []
    types: Dict[str, List[int]] = {}
    for media_type, record_type in (("M", "movie"), ("S", "series")):
        for name in ("poster", "background"):
            ids = [row["id"] for row in rows if _key(row.get("recordType")) == record_type and _key(row.get("name")).rstrip("s") == name]
            if not ids:
                raise RuntimeError(f"TheTVDB lists no {record_type} {name} artwork type.")
            types[f"{media_type}{name}"] = ids
    return types


def load_cache(path: Optional[Path]) -> Dict[str, Any]:
    if path is None or not path.is_file():
        return {}
    try:
        cache = json.loads(gzip.decompress(path.read_bytes()))
    except (OSError, EOFError, ValueError):
        return {}
    return cache["records"] if cache.get("version") == CACHE_VERSION else {}


def save_cache(path: Optional[Path], records: Dict[str, Any]) -> None:
    if path is not None:
        path.parent.mkdir(parents=True, exist_ok=True)
        payload = json.dumps({"version": CACHE_VERSION, "records": records}, separators=(",", ":"), ensure_ascii=False)
        path.write_bytes(gzip.compress(payload.encode("utf-8")))


def build(
    mode: str, out_path: Path, workers: int, cache_path: Optional[Path], copy_android_seed: bool,
    extras_path: Optional[Path] = None, ids_path: Optional[Path] = None,
    motn_cache_path: Optional[Path] = None,
    motn_budget: int = motn_availability.DEFAULT_MONTHLY_BUDGET,
    motn_backfill_pages: Optional[int] = None,
    motn_max_adds: int = motn_availability.DEFAULT_MAX_ADDS,
) -> Dict[str, Any]:
    started = time.time()
    client = TvdbClient.login(load_api_key("TVDB_API_KEY"))
    artwork_types = fetch_artwork_types(client)
    cached = load_cache(cache_path)
    kept: Dict[str, Any] = {}
    items: List[Dict[str, Any]] = []
    # For the extras file: what each catalogue title and each not yet out was built from
    listed: Dict[Tuple[str, int], Dict[str, Any]] = {}
    raw_tags_by_item: Dict[Tuple[str, int], List[str]] = {}
    coming: List[Tuple[str, Dict[str, Any]]] = []
    today = date.today()

    with ThreadPoolExecutor(max_workers=workers) as pool:
        for media_type, limit in TITLE_LIMITS[mode].items():
            index = fetch_index(client, media_type, pool)
            chosen = most_popular(index, limit, today)
            print(f"[tvdb] {PATHS[media_type]}: {len(index)} titles, using the {len(chosen)} most popular")

            def facts(row: Dict[str, Any]) -> Optional[Dict[str, Any]]:
                known = cached.get(f"{media_type}{row['id']}")
                if known and known["u"] == row["u"]:
                    return known["r"]
                body = client.get_json(f"/{PATHS[media_type]}/{row['id']}/extended", {"meta": "translations"})
                return trim_record(media_type, body["data"], artwork_types) if body and body.get("data") else None

            def keep(rows: List[Dict[str, Any]], found: List[Optional[Dict[str, Any]]]) -> None:
                kept.update({f"{media_type}{row['id']}": {"u": row["u"], "r": record} for row, record in zip(rows, found) if record})

            records = list(pool.map(facts, chosen))
            failed = records.count(None)
            if failed > len(chosen) * MAX_FAILED_SHARE:
                raise RuntimeError(f"{failed} of {len(chosen)} {PATHS[media_type]} failed to load, so nothing was written.")
            keep(chosen, records)
            found = [record for record in records if record]
            rows = assemble(media_type, found, today)
            items += rows
            by_id = {title_id(record): record for record in reversed(found)}
            for row in rows:
                raw_tags_by_item[(media_type, row["id"])] = by_id[row["id"]].get("tags", [])
            if extras_path or ids_path:
                listed.update({(media_type, row["id"]): by_id[row["id"]] for row in rows})
            if extras_path:
                # Most of these aren't popular enough for the catalogue yet. One that fails to load is only left out.
                have = {row["id"]: record for row, record in zip(chosen, records) if record}
                candidates = tvdb_extras.candidates(media_type, index, today)
                more = [row for row in candidates if row["id"] not in have]
                fetched = list(pool.map(facts, more))
                keep(more, fetched)
                have.update({row["id"]: record for row, record in zip(more, fetched) if record})
                coming += [(media_type, have[row["id"]]) for row in candidates if row["id"] in have]
                print(f"[tvdb] {PATHS[media_type]}: {len(candidates)} could be coming soon")

    save_cache(cache_path, kept)
    if motn_cache_path is not None:
        try:
            motn_cache = motn_availability.load_cache(motn_cache_path)
            motn_report: Dict[str, Any] = {
                "requests_this_run": 0,
                "requests_used_month": int(motn_cache.get("requests_used") or 0),
                "budget_limit": motn_budget,
                "quota_headers": dict(motn_cache.get("last_quota_headers") or {}),
                "changes": {},
                "backfill": {},
            }
            motn_key = ""
            try:
                motn_key = load_api_key("MOTN_API_KEY")
            except RuntimeError:
                print("[motn] MOTN_API_KEY not set; using cached availability only")
            if motn_key:
                try:
                    motn_report = motn_availability.sync(
                        motn_availability.MotnClient(motn_key),
                        motn_cache,
                        budget_limit=motn_budget,
                        backfill_pages=motn_backfill_pages,
                    )
                finally:
                    # Keep the requests already paid for if the run is cut short.
                    motn_availability.save_cache(motn_cache_path, motn_cache)
            motn_availability.save_cache(motn_cache_path, motn_cache)
            merge_stats = motn_availability.apply_to_items(items, motn_cache)
            existing_ids = {int(item["id"]) for item in items}
            added_items = motn_availability.fetch_missing_from_tvdb(
                client,
                merge_stats["missing_entries"],
                artwork_types,
                trim_record,
                build_item,
                today,
                existing_ids,
                max_adds=motn_max_adds,
                done_mask=lambda year: motn_availability.complete_bits(motn_cache, year),
                added_facts=listed,
            )
            items += added_items
            motn_availability.log_summary(motn_report, merge_stats, added=len(added_items))
        except Exception as error:
            print(f"[motn] failed (non-fatal): {type(error).__name__}: {error}", file=sys.stderr)
    items.sort(key=lambda item: (-item["p"], -item["vc"], item["t"], item["id"]))
    tag_list = attach_tags(items, raw_tags_by_item)
    manifest = write_snapshot_artifacts(
        items=items, out_path=out_path, mode=mode, copy_android_seed=copy_android_seed, android_seed_path=SEED_PATH,
        tags=tag_list or None,
    )
    if ids_path:
        tvdb_extras.write_series_ids(ids_path, listed)
    if extras_path:
        # The catalogue is already written: without this file the app only misses cast, trailers and coming titles
        try:
            tvdb_extras.write(extras_path, items, listed, coming, today, describe, copy_android_seed)
        except Exception as error:
            print(f"[extras] failed, so nothing was written: {type(error).__name__}: {error}", file=sys.stderr)
    own_ids = sum(1 for item in items if item["id"] >= TVDB_ID_BASE)
    print(
        f"[tvdb] done in {time.time() - started:.0f}s: {manifest['movie_count']} movies, {manifest['series_count']} series, "
        f"{manifest['size_bytes']} bytes, {own_ids} without a TMDB id, {client.requests_made} requests, {client.errors} errors"
    )
    return manifest


def main(argv: Optional[Sequence[str]] = None) -> int:
    parser = argparse.ArgumentParser(description="Build the SLATE title catalogue from TheTVDB.")
    parser.add_argument("--mode", choices=tuple(TITLE_LIMITS), default="quick")
    parser.add_argument("--out", type=Path, default=Path("snapshot-builder/out/tvdb/catalog.json.gz"))
    parser.add_argument("--workers", type=int, default=8)
    parser.add_argument("--cache", type=Path, help="Keeps fetched titles here, so the next run asks only for changed ones")
    parser.add_argument("--extras-out", type=Path, help="Also write cast, trailers and coming titles here")
    parser.add_argument("--ids-out", type=Path, help="Also write the series' TheTVDB and IMDb ids here, for build_episodes.py")
    parser.add_argument("--motn-cache", type=Path, help="Durable Movie of the Night availability cache (not published)")
    parser.add_argument("--motn-budget", type=int, default=motn_availability.DEFAULT_MONTHLY_BUDGET, help="Hard monthly MOTN request cap")
    parser.add_argument("--motn-backfill-pages", type=int, help="Max MOTN backfill pages per run (default: all the monthly cap can spare)")
    parser.add_argument("--motn-max-adds", type=int, default=motn_availability.DEFAULT_MAX_ADDS, help="Max missing MOTN titles to add from TheTVDB per run")
    parser.add_argument("--copy-android-seed", action="store_true", help=f"Also write {SEED_PATH.name} (and the extras seed) into the app's assets")
    args = parser.parse_args(argv)
    try:
        build(
            args.mode, args.out, max(1, args.workers), args.cache, args.copy_android_seed, args.extras_out, args.ids_out,
            args.motn_cache, args.motn_budget, args.motn_backfill_pages, args.motn_max_adds,
        )
    except RuntimeError as error:
        print(f"[tvdb] {error}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
