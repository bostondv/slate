#!/usr/bin/env python3
"""Daily public TMDB catalog snapshot builder for SLATE Google TV.

Uses Python 3 stdlib only so both local macOS and GitHub Actions run with zero setup.
Bitmask positions in ProviderBits and MicroGenreBits match:
    slate-core/src/commonMain/kotlin/com/slate/tv/domain/Bitmasks.kt
"""
from __future__ import annotations

import argparse
from concurrent.futures import ThreadPoolExecutor, as_completed
from datetime import date, datetime, timezone
import gzip
import hashlib
import http.client
import json
import os
from pathlib import Path
import re
import shutil
import sys
import threading
import time
from typing import Any, Dict, Iterable, List, Optional, Sequence, Set, Tuple
import unicodedata
import urllib.error
import urllib.parse
import urllib.request


TMDB_HOST = "api.themoviedb.org"
TMDB_BASE_PATH = "/3"
SCHEMA_VERSION = 1
OVERVIEW_MAX_CHARS = 220
MAX_RECOMMENDATIONS = 8


class ProviderBits:
    """Must stay 100% aligned with com.slate.tv.domain.ProviderBits."""

    NETFLIX = 1 << 0         # 1
    HBO_MAX = 1 << 1         # 2
    APPLE_TV = 1 << 2        # 4
    DISNEY_PLUS = 1 << 3     # 8
    PRIME_VIDEO = 1 << 4     # 16
    HULU = 1 << 5            # 32
    PARAMOUNT_PLUS = 1 << 6  # 64
    PEACOCK = 1 << 7         # 128
    PRESTIGE_CABLE = 1 << 8  # 256 (FX, AMC, Showtime, Starz)


class MicroGenreBits:
    """Must stay 100% aligned with com.slate.tv.domain.MicroGenreBits."""

    TRENDING_WEEK = 1 << 0
    NOW_PLAYING_OR_AIRING = 1 << 1
    QUICK_MOVIE = 1 << 2          # runtime 70..100m, rating >= 6.7, votes >= 250
    ACCLAIMED_DRAMA = 1 << 3      # Drama, rating >= 7.5, votes >= 500
    CLASSICS_90S_00S = 1 << 4     # 1990..2009, votes >= 1500, rating >= 7.3
    EPIC_CINEMA = 1 << 5          # runtime >= 150m, rating >= 7.4, votes >= 500
    FAMILY_MOVIE_NIGHT = 1 << 6   # Family/Animation, rating >= 6.8
    LIMITED_SERIES = 1 << 7       # 1-season self-contained, rating >= 7.4
    BINGE_CRIME = 1 << 8          # Crime/Mystery, rating >= 7.3
    PRESTIGE_DRAMA_TV = 1 << 9    # Drama TV, rating >= 7.8, votes >= 300
    SCI_FI_WORLDS = 1 << 10       # Sci-Fi / Fantasy, rating >= 7.0
    DOCS_AND_TRUE_CRIME = 1 << 11
    THRILLER_NIGHT = 1 << 12
    CROWD_COMEDY = 1 << 13
    ACTION_BLOCKBUSTER = 1 << 14
    HORROR_NIGHT = 1 << 15
    # From TMDB keywords (KEYWORD_BIT_MAP)
    HEIST = 1 << 16
    WHODUNIT = 1 << 17
    TIME_TRAVEL = 1 << 18
    TRUE_STORY = 1 << 19
    SPY = 1 << 20
    SUPERHERO = 1 << 21
    POST_APOCALYPTIC = 1 << 22
    COMING_OF_AGE = 1 << 23
    MARTIAL_ARTS = 1 << 24
    SPACE = 1 << 25
    COURTROOM = 1 << 26
    CHRISTMAS = 1 << 27


# TMDB US watch provider IDs (subscription/ad-supported tiers only; excludes transactional rent/buy).
WATCH_PROVIDER_BIT_MAP: Dict[int, int] = {
    # Netflix
    8: ProviderBits.NETFLIX,
    175: ProviderBits.NETFLIX,
    1796: ProviderBits.NETFLIX,
    # HBO / Max
    118: ProviderBits.HBO_MAX,
    384: ProviderBits.HBO_MAX,
    1825: ProviderBits.HBO_MAX,
    1899: ProviderBits.HBO_MAX,
    # Apple TV+
    350: ProviderBits.APPLE_TV,
    2243: ProviderBits.APPLE_TV,
    # Disney+
    337: ProviderBits.DISNEY_PLUS,
    # Prime Video
    9: ProviderBits.PRIME_VIDEO,
    119: ProviderBits.PRIME_VIDEO,
    613: ProviderBits.PRIME_VIDEO,
    2100: ProviderBits.PRIME_VIDEO,
    # Hulu
    15: ProviderBits.HULU,
    # Paramount+
    531: ProviderBits.PARAMOUNT_PLUS,
    582: ProviderBits.PARAMOUNT_PLUS,
    633: ProviderBits.PARAMOUNT_PLUS,
    1853: ProviderBits.PARAMOUNT_PLUS,
    2303: ProviderBits.PARAMOUNT_PLUS,
    2616: ProviderBits.PARAMOUNT_PLUS,
    # Peacock
    386: ProviderBits.PEACOCK,
    387: ProviderBits.PEACOCK,
    2553: ProviderBits.PEACOCK,
    # Prestige Cable (FX, AMC, Showtime, Starz)
    37: ProviderBits.PRESTIGE_CABLE,
    43: ProviderBits.PRESTIGE_CABLE,
    80: ProviderBits.PRESTIGE_CABLE,
    123: ProviderBits.PRESTIGE_CABLE,
    526: ProviderBits.PRESTIGE_CABLE,
    528: ProviderBits.PRESTIGE_CABLE,
    634: ProviderBits.PRESTIGE_CABLE,
    635: ProviderBits.PRESTIGE_CABLE,
    1794: ProviderBits.PRESTIGE_CABLE,
    1854: ProviderBits.PRESTIGE_CABLE,
    1855: ProviderBits.PRESTIGE_CABLE,
}

# TMDB TV network IDs mapped to ProviderBits.
TV_NETWORK_BIT_MAP: Dict[int, int] = {
    213: ProviderBits.NETFLIX,
    49: ProviderBits.HBO_MAX,
    3186: ProviderBits.HBO_MAX,
    2552: ProviderBits.APPLE_TV,
    2739: ProviderBits.DISNEY_PLUS,
    1024: ProviderBits.PRIME_VIDEO,
    453: ProviderBits.HULU,
    4330: ProviderBits.PARAMOUNT_PLUS,
    3353: ProviderBits.PEACOCK,
    88: ProviderBits.PRESTIGE_CABLE,    # FX
    1035: ProviderBits.PRESTIGE_CABLE,  # FXX
    174: ProviderBits.PRESTIGE_CABLE,   # AMC
    67: ProviderBits.PRESTIGE_CABLE,    # Showtime
    318: ProviderBits.PRESTIGE_CABLE,   # Starz
}

# Major provider discovery filters (name, bit, pipe-separated TMDB watch_provider IDs).
MAJOR_DISCOVER_PROVIDERS: List[Tuple[str, int, str]] = [
    ("Netflix", ProviderBits.NETFLIX, "8|1796"),
    ("HBO/Max", ProviderBits.HBO_MAX, "1899|1825|384"),
    ("Apple TV+", ProviderBits.APPLE_TV, "350"),
    ("Disney+", ProviderBits.DISNEY_PLUS, "337"),
    ("Prime Video", ProviderBits.PRIME_VIDEO, "9|2100"),
    ("Hulu", ProviderBits.HULU, "15"),
    ("Paramount+", ProviderBits.PARAMOUNT_PLUS, "2303|2616|531|1853"),
    ("Peacock", ProviderBits.PEACOCK, "386|387"),
]

# True TV network IDs for Series discovery so originals stay on their home platform.
MAJOR_DISCOVER_TV_NETWORKS: List[Tuple[str, int, str]] = [
    ("Netflix", ProviderBits.NETFLIX, "213"),
    ("HBO/Max", ProviderBits.HBO_MAX, "49|3186"),
    ("Apple TV+", ProviderBits.APPLE_TV, "2552"),
    ("Disney+", ProviderBits.DISNEY_PLUS, "2739"),
    ("Prime Video", ProviderBits.PRIME_VIDEO, "1024"),
    ("Hulu", ProviderBits.HULU, "453"),
    ("Paramount+", ProviderBits.PARAMOUNT_PLUS, "4330"),
    ("Peacock", ProviderBits.PEACOCK, "3353"),
]

PRESTIGE_CABLE_DISCOVER = ("Prestige Cable", ProviderBits.PRESTIGE_CABLE, "80|526|123|43|37")

LEADING_ARTICLES = ("the", "a", "an")
LOW_SIGNAL_TV_GENRES = {10763, 10766, 10767}  # News, Soap, Talk


def redact_secret(text: str, secret: str = "") -> str:
    """Remove any API key or token from error/log strings."""
    cleaned = re.sub(r"api_key=[^&\s]+", "api_key=[REDACTED]", text)
    cleaned = re.sub(r"Bearer\s+[^\s]+", "Bearer [REDACTED]", cleaned)
    if secret and len(secret) >= 8:
        cleaned = cleaned.replace(secret, "[REDACTED]")
    return cleaned


def load_api_key(name: str, env_path: Optional[Path] = None) -> str:
    """Read a key from the environment, the repo's .env or the one beside the repo, without ever logging its value."""
    key = os.environ.get(name, "").strip()
    if key:
        return key

    root = Path(__file__).resolve().parent.parent
    for path in [env_path] if env_path is not None else [root / ".env", root.parent / ".env"]:
        if not path.is_file():
            continue
        for raw_line in path.read_text(encoding="utf-8").splitlines():
            line = raw_line.strip()
            if not line or line.startswith("#"):
                continue
            if line.startswith("export "):
                line = line[len("export "):].strip()
            if "=" not in line:
                continue
            k, v = line.split("=", 1)
            if k.strip() == name:
                val = v.strip()
                if len(val) >= 2 and val[0] == val[-1] and val[0] in ('"', "'"):
                    val = val[1:-1]
                val = val.strip()
                if val:
                    return val

    raise RuntimeError(f"{name} not found in environment or .env file.")


def load_tmdb_api_key(env_path: Optional[Path] = None) -> str:
    return load_api_key("TMDB_API_KEY", env_path)


def detect_auth_mode(api_key: str) -> str:
    """Detect whether TMDB_API_KEY is a v3 api_key or a v4 Bearer token."""
    cleaned = api_key.strip()
    if cleaned.startswith("eyJ") or "." in cleaned or len(cleaned) > 64:
        return "v4"
    return "v3"


def normalize_title(title: str) -> str:
    """Normalize a title to lowercase alphanumeric ASCII stripped of punctuation and leading articles."""
    if not title:
        return ""
    # Decompose accents/diacritics (e.g. Amélie -> Amelie)
    decomposed = unicodedata.normalize("NFKD", title)
    ascii_only = "".join(ch for ch in decomposed if not unicodedata.combining(ch))
    lowered = ascii_only.lower()
    # Normalize '&' to 'and' and strip apostrophes cleanly without splitting words
    lowered = lowered.replace("&", " and ")
    lowered = re.sub(r"['’`]", "", lowered)
    # Replace remaining punctuation/non-alphanumerics with spaces
    alnum_spaced = re.sub(r"[^a-z0-9]+", " ", lowered).strip()
    if not alnum_spaced:
        return ""
    tokens = alnum_spaced.split()
    if len(tokens) > 1 and tokens[0] in LEADING_ARTICLES:
        tokens = tokens[1:]
    return " ".join(tokens)


def truncate_overview(overview: str, max_chars: int = OVERVIEW_MAX_CHARS) -> str:
    """Collapse whitespace and truncate overview cleanly to <= max_chars."""
    if not overview:
        return ""
    compact = re.sub(r"\s+", " ", overview).strip()
    if len(compact) <= max_chars:
        return compact
    cutoff = compact[: max_chars - 1].rsplit(" ", 1)[0].rstrip(" ,;:-")
    if len(cutoff) < max_chars // 2:
        cutoff = compact[: max_chars - 1].rstrip()
    return f"{cutoff}…"


def parse_year(date_str: str) -> int:
    """Extract 4-digit year from YYYY-MM-DD or return 0."""
    if not date_str or len(date_str) < 4:
        return 0
    try:
        year = int(date_str[:4])
        return year if 1880 <= year <= 2100 else 0
    except ValueError:
        return 0


def parse_date_safe(date_str: str) -> Optional[date]:
    """Parse YYYY-MM-DD string safely."""
    if not date_str or len(date_str) < 10:
        return None
    try:
        return date.fromisoformat(date_str[:10])
    except ValueError:
        return None


def compute_provider_mask(
    watch_provider_ids: Iterable[int],
    network_ids: Iterable[int] = (),
    seed_mask: int = 0,
) -> int:
    """Compute ProviderBits bitmask from TMDB US watch provider IDs, TV networks, and seed mask."""
    mask = seed_mask
    for pid in watch_provider_ids:
        mask |= WATCH_PROVIDER_BIT_MAP.get(int(pid), 0)
    for nid in network_ids:
        mask |= TV_NETWORK_BIT_MAP.get(int(nid), 0)
    return mask


# TMDB keyword id to themed shelf bit.
KEYWORD_BIT_MAP: Dict[int, int] = {
    10051: MicroGenreBits.HEIST,
    191845: MicroGenreBits.HEIST,
    250043: MicroGenreBits.HEIST,
    12570: MicroGenreBits.WHODUNIT,
    207046: MicroGenreBits.WHODUNIT,
    4379: MicroGenreBits.TIME_TRAVEL,
    9672: MicroGenreBits.TRUE_STORY,
    470: MicroGenreBits.SPY,
    190654: MicroGenreBits.SPY,
    160063: MicroGenreBits.SPY,
    9715: MicroGenreBits.SUPERHERO,
    155030: MicroGenreBits.SUPERHERO,
    4458: MicroGenreBits.POST_APOCALYPTIC,
    186565: MicroGenreBits.POST_APOCALYPTIC,
    10683: MicroGenreBits.COMING_OF_AGE,
    779: MicroGenreBits.MARTIAL_ARTS,
    156159: MicroGenreBits.MARTIAL_ARTS,
    156162: MicroGenreBits.MARTIAL_ARTS,
    9882: MicroGenreBits.SPACE,
    3801: MicroGenreBits.SPACE,
    3386: MicroGenreBits.SPACE,
    33519: MicroGenreBits.COURTROOM,
    214780: MicroGenreBits.COURTROOM,
    207317: MicroGenreBits.CHRISTMAS,
    5570: MicroGenreBits.CHRISTMAS,
    260365: MicroGenreBits.CHRISTMAS,
}

# Themed shelves are for browsing, so weak or barely rated titles stay out of them.
KEYWORD_MIN_RATING = 6.3
KEYWORD_MIN_VOTES = {"M": 200, "S": 100}


def extract_keyword_ids(detail: Dict[str, Any]) -> List[int]:
    """TMDB lists movie keywords under `keywords.keywords` and series keywords under `keywords.results`."""
    block = detail.get("keywords") or {}
    rows = block.get("keywords") or block.get("results") or []
    return [row["id"] for row in rows if isinstance(row, dict) and isinstance(row.get("id"), int)]


def compute_keyword_mask(media_type: str, keyword_ids: Sequence[int], vote_average: float, vote_count: int) -> int:
    """Themed shelf bits for a title's TMDB keywords."""
    if vote_average < KEYWORD_MIN_RATING or vote_count < KEYWORD_MIN_VOTES[media_type]:
        return 0
    mask = 0
    for keyword_id in keyword_ids:
        mask |= KEYWORD_BIT_MAP.get(keyword_id, 0)
    return mask


def compute_micro_genre_mask(
    *,
    media_type: str,
    genre_ids: Sequence[int],
    release_year: int,
    runtime: int,
    vote_average: float,
    vote_count: int,
    is_trending_week: bool = False,
    is_now_playing_or_airing: bool = False,
    number_of_seasons: int = 0,
    series_type: str = "",
    series_status: str = "",
) -> int:
    """Compute MicroGenreBits bitmask matching Bitmasks.kt rules."""
    genres = set(genre_ids)
    mask = 0

    if is_trending_week:
        mask |= MicroGenreBits.TRENDING_WEEK

    if is_now_playing_or_airing:
        mask |= MicroGenreBits.NOW_PLAYING_OR_AIRING

    if media_type == "M" and 70 <= runtime <= 100 and vote_average >= 6.7 and vote_count >= 250:
        mask |= MicroGenreBits.QUICK_MOVIE

    if 18 in genres and vote_average >= 7.5 and vote_count >= 500:
        mask |= MicroGenreBits.ACCLAIMED_DRAMA

    if 1990 <= release_year <= 2009 and vote_count >= 1500 and vote_average >= 7.3:
        mask |= MicroGenreBits.CLASSICS_90S_00S

    if media_type == "M" and runtime >= 150 and vote_average >= 7.4 and vote_count >= 500:
        mask |= MicroGenreBits.EPIC_CINEMA

    if media_type == "M" and (10751 in genres or 16 in genres) and 27 not in genres and vote_average >= 6.8 and vote_count >= 150:
        mask |= MicroGenreBits.FAMILY_MOVIE_NIGHT

    if (
        media_type == "S"
        and number_of_seasons == 1
        and (series_type == "Miniseries" or series_status in ("Ended", "Canceled"))
        and vote_average >= 7.4
        and vote_count >= 150
    ):
        mask |= MicroGenreBits.LIMITED_SERIES

    if (80 in genres or 9648 in genres) and vote_average >= 7.3 and vote_count >= 200:
        mask |= MicroGenreBits.BINGE_CRIME

    if media_type == "S" and 18 in genres and vote_average >= 7.8 and vote_count >= 300:
        mask |= MicroGenreBits.PRESTIGE_DRAMA_TV

    if (878 in genres or 14 in genres or 10765 in genres) and vote_average >= 7.0 and vote_count >= 200:
        mask |= MicroGenreBits.SCI_FI_WORLDS

    if 99 in genres and vote_average >= 7.0 and vote_count >= 100:
        mask |= MicroGenreBits.DOCS_AND_TRUE_CRIME

    if 53 in genres and vote_average >= 6.8 and vote_count >= 300:
        mask |= MicroGenreBits.THRILLER_NIGHT

    if 35 in genres and vote_average >= 6.8 and vote_count >= 400:
        mask |= MicroGenreBits.CROWD_COMEDY

    if (28 in genres or 10759 in genres) and vote_average >= 6.7 and vote_count >= 500:
        mask |= MicroGenreBits.ACTION_BLOCKBUSTER

    if 27 in genres and vote_average >= 6.4 and vote_count >= 250:
        mask |= MicroGenreBits.HORROR_NIGHT

    return mask


def passes_quality_floor(
    *,
    media_type: str,
    title: str,
    poster_path: str,
    release_date: str,
    popularity: float,
    vote_average: float,
    vote_count: int,
    genre_ids: Sequence[int] = (),
    provider_mask: int = 0,
    is_trending: bool = False,
    is_now_playing_or_airing: bool = False,
    adult: bool = False,
    softcore: bool = False,
    today: Optional[date] = None,
) -> bool:
    """Filter out adult/softcore/missing-poster/low-budget filler and far-future entries."""
    if adult or softcore:
        return False
    if not title or not title.strip():
        return False
    if not poster_path or not poster_path.strip():
        return False
    if not normalize_title(title):
        return False

    ref_today = today or date.today()
    parsed_rd = parse_date_safe(release_date)
    if parsed_rd is None:
        return False
    if parsed_rd.year < 1920:
        return False
    # Exclude far-future unreleased titles (>30 days out)
    days_ahead = (parsed_rd - ref_today).days
    if days_ahead > 30:
        return False

    days_old = (ref_today - parsed_rd).days

    # Drop heavily downvoted trash regardless of popularity
    if vote_count >= 40 and vote_average < 4.0:
        return False

    # Suppress daily talk/news/soap shows unless genuinely high-signal and well-rated
    genres = set(genre_ids)
    if media_type == "S" and (genres & LOW_SIGNAL_TV_GENRES):
        if vote_count < 300 or vote_average < 6.5:
            return False

    # Allow fresh streaming releases and currently trending/airing items with lighter vote count
    if is_trending or is_now_playing_or_airing:
        return popularity >= 5.0 or vote_count >= 15

    if 0 <= days_old <= 180 and provider_mask != 0:
        if popularity >= 12.0 or (vote_count >= 10 and vote_average >= 5.0):
            return True

    if media_type == "M":
        if vote_count >= 50 and vote_average >= 4.5:
            return True
        if vote_count >= 25 and popularity >= 10.0 and vote_average >= 5.0:
            return True
        return False

    # Series
    if vote_count >= 25 and vote_average >= 5.0:
        return True
    if provider_mask != 0 and popularity >= 10.0 and vote_count >= 15 and vote_average >= 5.0:
        return True
    return False


def extract_us_certification(media_type: str, detail: Dict[str, Any]) -> str:
    """Extract US MPAA certification or TV content rating if known."""
    if media_type == "M":
        countries = detail.get("release_dates", {}).get("results", [])
        for country in countries:
            if country.get("iso_3166_1") != "US":
                continue
            entries = country.get("release_dates", [])
            # Prefer Theatrical (3), then Digital/Physical/TV (4, 5, 6), then any
            for preferred_types in ((3,), (4, 5, 6), (2, 1)):
                for entry in entries:
                    cert = (entry.get("certification") or "").strip()
                    if cert and entry.get("type") in preferred_types:
                        return cert
            for entry in entries:
                cert = (entry.get("certification") or "").strip()
                if cert:
                    return cert
        return ""

    ratings = detail.get("content_ratings", {}).get("results", [])
    for entry in ratings:
        if entry.get("iso_3166_1") == "US":
            rating = (entry.get("rating") or "").strip()
            if rating:
                return rating
    return ""


def extract_us_watch_provider_ids(detail: Dict[str, Any]) -> Set[int]:
    """Extract US subscription/ad-supported watch provider IDs from TMDB detail response."""
    us_data = detail.get("watch/providers", {}).get("results", {}).get("US", {})
    ids: Set[int] = set()
    for bucket in ("flatrate", "ads", "free"):
        for item in us_data.get(bucket, []) or []:
            pid = item.get("provider_id")
            if isinstance(pid, int):
                ids.add(pid)
    return ids


def extract_series_runtime(detail: Dict[str, Any]) -> int:
    """Extract representative episode runtime in minutes for a TV series."""
    ep_runtimes = detail.get("episode_run_time") or []
    for rt in ep_runtimes:
        if isinstance(rt, (int, float)) and rt > 0:
            return int(round(rt))
    for key in ("last_episode_to_air", "next_episode_to_air"):
        ep = detail.get(key)
        if isinstance(ep, dict):
            rt = ep.get("runtime")
            if isinstance(rt, (int, float)) and rt > 0:
                return int(round(rt))
    return 0


def extract_recommendations(detail: Dict[str, Any], self_id: int, limit: int = MAX_RECOMMENDATIONS) -> List[int]:
    """Extract up to `limit` non-adult related TMDB IDs."""
    recs: List[int] = []
    seen: Set[int] = {self_id}
    for item in detail.get("recommendations", {}).get("results", []) or []:
        if item.get("adult"):
            continue
        rid = item.get("id")
        if isinstance(rid, int) and rid > 0 and rid not in seen:
            seen.add(rid)
            recs.append(rid)
            if len(recs) >= limit:
                break
    return recs


def build_catalog_item(
    *,
    media_type: str,
    detail: Dict[str, Any],
    seed_provider_mask: int = 0,
    is_trending_week: bool = False,
    is_now_playing_or_airing: bool = False,
    include_recommendations: bool = True,
) -> Optional[Dict[str, Any]]:
    """Transform a TMDB detail response into a compact snapshot catalog item dict."""
    tmdb_id = detail.get("id")
    if not isinstance(tmdb_id, int) or tmdb_id <= 0:
        return None

    if media_type == "M":
        title = (detail.get("title") or detail.get("original_title") or "").strip()
        rd = (detail.get("release_date") or "").strip()
        ld = rd
        runtime = int(detail.get("runtime") or 0)
        network_ids: List[int] = []
        num_seasons = 0
        series_type = ""
        series_status = ""
    else:
        title = (detail.get("name") or detail.get("original_name") or "").strip()
        rd = (detail.get("first_air_date") or "").strip()
        last_air = (detail.get("last_air_date") or "").strip()
        ld = last_air or rd
        runtime = extract_series_runtime(detail)
        network_ids = [
            n["id"]
            for n in (detail.get("networks") or [])
            if isinstance(n, dict) and isinstance(n.get("id"), int)
        ]
        num_seasons = int(detail.get("number_of_seasons") or 0)
        series_type = (detail.get("type") or "").strip()
        series_status = (detail.get("status") or "").strip()

    genres = [
        int(g["id"])
        for g in (detail.get("genres") or [])
        if isinstance(g, dict) and isinstance(g.get("id"), int)
    ]
    if not genres and isinstance(detail.get("genre_ids"), list):
        genres = [int(gid) for gid in detail["genre_ids"] if isinstance(gid, int)]

    poster_path = (detail.get("poster_path") or "").strip()
    backdrop_path = (detail.get("backdrop_path") or "").strip()
    popularity = round(float(detail.get("popularity") or 0.0), 1)
    vote_average = round(float(detail.get("vote_average") or 0.0), 1)
    vote_count = int(detail.get("vote_count") or 0)

    watch_pids = extract_us_watch_provider_ids(detail)
    if media_type == "S":
        net_mask = compute_provider_mask((), network_ids, seed_mask=0)
        provider_mask = net_mask if net_mask != 0 else compute_provider_mask(watch_pids, (), seed_mask=seed_provider_mask)
    else:
        provider_mask = compute_provider_mask(watch_pids, network_ids, seed_mask=seed_provider_mask)

    if not passes_quality_floor(
        media_type=media_type,
        title=title,
        poster_path=poster_path,
        release_date=rd,
        popularity=popularity,
        vote_average=vote_average,
        vote_count=vote_count,
        genre_ids=genres,
        provider_mask=provider_mask,
        is_trending=is_trending_week,
        is_now_playing_or_airing=is_now_playing_or_airing,
        adult=bool(detail.get("adult")),
        softcore=bool(detail.get("softcore")),
    ):
        return None

    release_year = parse_year(rd)
    micro_genre_mask = compute_micro_genre_mask(
        media_type=media_type,
        genre_ids=genres,
        release_year=release_year,
        runtime=runtime,
        vote_average=vote_average,
        vote_count=vote_count,
        is_trending_week=is_trending_week,
        is_now_playing_or_airing=is_now_playing_or_airing,
        number_of_seasons=num_seasons,
        series_type=series_type,
        series_status=series_status,
    )
    micro_genre_mask |= compute_keyword_mask(media_type, extract_keyword_ids(detail), vote_average, vote_count)

    rec = extract_recommendations(detail, tmdb_id) if include_recommendations else []

    return {
        "id": tmdb_id,
        "t": media_type,
        "ti": title,
        "nt": normalize_title(title),
        "rd": rd,
        "ld": ld,
        "y": release_year,
        "rt": max(0, runtime),
        "p": popularity,
        "va": vote_average,
        "vc": vote_count,
        "g": genres,
        "pm": provider_mask,
        "mm": micro_genre_mask,
        "c": extract_us_certification(media_type, detail),
        "pp": poster_path,
        "bp": backdrop_path,
        "ov": truncate_overview(detail.get("overview") or ""),
        "rec": rec,
    }


class TmdbClient:
    """Thread-safe keep-alive JSON API client using Python stdlib only."""

    host = TMDB_HOST
    base_path = TMDB_BASE_PATH
    service = "TMDB"

    def __init__(self, api_key: str, max_retries: int = 4, timeout: float = 15.0) -> None:
        self._api_key = api_key.strip()
        self._auth_mode = detect_auth_mode(self._api_key)
        self._max_retries = max_retries
        self._timeout = timeout
        self._local = threading.local()
        self._lock = threading.Lock()
        self.requests_made = 0
        self.retries = 0
        self.errors = 0

    def _get_conn(self) -> http.client.HTTPSConnection:
        conn = getattr(self._local, "conn", None)
        if conn is None:
            conn = http.client.HTTPSConnection(self.host, timeout=self._timeout)
            self._local.conn = conn
        return conn

    def _reset_conn(self) -> None:
        conn = getattr(self._local, "conn", None)
        if conn is not None:
            try:
                conn.close()
            except Exception:
                pass
            self._local.conn = None

    def get_json(self, path: str, params: Optional[Dict[str, Any]] = None) -> Optional[Dict[str, Any]]:
        """GET a path under `base_path`, with retries and 429 backoff."""
        query: Dict[str, Any] = dict(params or {})
        headers = {
            "Accept": "application/json",
            "Accept-Encoding": "gzip",
            "Connection": "keep-alive",
            "User-Agent": "SlateSnapshotBuilder/1.0",
        }
        if self._auth_mode == "v4":
            headers["Authorization"] = f"Bearer {self._api_key}"
        else:
            query["api_key"] = self._api_key

        qs = urllib.parse.urlencode(query)
        full_path = f"{self.base_path}{path}"
        if qs:
            full_path = f"{full_path}?{qs}"

        for attempt in range(self._max_retries + 1):
            try:
                conn = self._get_conn()
                with self._lock:
                    self.requests_made += 1
                conn.request("GET", full_path, headers=headers)
                resp = conn.getresponse()
                body = resp.read()
                status = resp.status

                if status == 200:
                    if resp.getheader("Content-Encoding") == "gzip":
                        body = gzip.decompress(body)
                    return json.loads(body.decode("utf-8"))
                if status == 404:
                    return None
                if status == 429 or 500 <= status < 600:
                    retry_after = resp.getheader("Retry-After")
                    wait_s = float(retry_after) if retry_after and retry_after.isdigit() else (0.5 * (2 ** attempt))
                    wait_s = min(max(wait_s, 0.25), 10.0)
                    with self._lock:
                        self.retries += 1
                    time.sleep(wait_s)
                    continue
                if status in (401, 403):
                    raise RuntimeError(f"{self.service} authentication failed with HTTP {status}.")
                with self._lock:
                    self.errors += 1
                return None
            except RuntimeError:
                raise
            except (http.client.HTTPException, OSError, TimeoutError, json.JSONDecodeError) as exc:
                self._reset_conn()
                if attempt < self._max_retries:
                    with self._lock:
                        self.retries += 1
                    time.sleep(0.4 * (2 ** attempt))
                    continue
                with self._lock:
                    self.errors += 1
                safe_msg = redact_secret(str(exc), self._api_key)
                print(f"[warn] request failed for {path}: {safe_msg}", file=sys.stderr)
                return None
        return None


class CandidateAccumulator:
    """Thread-safe registry of discovered TMDB items prior to detail enrichment."""

    def __init__(self) -> None:
        self._lock = threading.Lock()
        self._items: Dict[Tuple[str, int], Dict[str, Any]] = {}

    def add_results(
        self,
        media_type: str,
        results: Iterable[Dict[str, Any]],
        *,
        provider_bit: int = 0,
        is_trending_week: bool = False,
        is_now_playing_or_airing: bool = False,
    ) -> None:
        with self._lock:
            for item in results:
                tid = item.get("id")
                if not isinstance(tid, int) or tid <= 0:
                    continue
                key = (media_type, tid)
                existing = self._items.get(key)
                if existing is None:
                    self._items[key] = {
                        "media_type": media_type,
                        "tmdb_id": tid,
                        "summary": item,
                        "seed_provider_mask": provider_bit,
                        "is_trending_week": is_trending_week,
                        "is_now_playing_or_airing": is_now_playing_or_airing,
                    }
                else:
                    existing["seed_provider_mask"] |= provider_bit
                    if is_trending_week:
                        existing["is_trending_week"] = True
                    if is_now_playing_or_airing:
                        existing["is_now_playing_or_airing"] = True
                    # Keep whichever summary has higher vote_count or popularity
                    if (item.get("vote_count") or 0) > (existing["summary"].get("vote_count") or 0):
                        existing["summary"] = item

    def snapshot_entries(self) -> List[Dict[str, Any]]:
        with self._lock:
            return list(self._items.values())


def _build_discovery_tasks(mode: str, today: date) -> List[Dict[str, Any]]:
    """Build list of paginated TMDB list/discover queries for quick or full mode."""
    today_iso = today.isoformat()
    tasks: List[Dict[str, Any]] = []

    def add_task(
        path: str,
        media_type: str,
        pages: int,
        params: Optional[Dict[str, Any]] = None,
        provider_bit: int = 0,
        trending: bool = False,
        now_airing: bool = False,
    ) -> None:
        tasks.append(
            {
                "path": path,
                "media_type": media_type,
                "pages": pages,
                "params": params or {},
                "provider_bit": provider_bit,
                "trending": trending,
                "now_airing": now_airing,
            }
        )

    if mode == "quick":
        # Trending & current theatrical/on-air
        add_task("/trending/movie/week", "M", 8, trending=True)
        add_task("/trending/tv/week", "S", 8, trending=True)
        add_task("/movie/now_playing", "M", 8, {"region": "US"}, now_airing=True)
        add_task("/tv/on_the_air", "S", 8, now_airing=True)

        # Core popular, top rated, and high-vote iconic catalogs
        add_task("/movie/popular", "M", 30, {"region": "US"})
        add_task("/tv/popular", "S", 30)
        add_task("/movie/top_rated", "M", 30, {"region": "US"})
        add_task("/tv/top_rated", "S", 30)
        add_task(
            "/discover/movie",
            "M",
            40,
            {"sort_by": "vote_count.desc", "include_adult": "false", "vote_count.gte": 100},
        )
        add_task(
            "/discover/tv",
            "S",
            40,
            {"sort_by": "vote_count.desc", "include_adult": "false", "vote_count.gte": 50},
        )

        # Per-provider newest & popular sweeps across the 8 major streaming providers
        for _, bit, pids in MAJOR_DISCOVER_PROVIDERS:
            add_task(
                "/discover/movie",
                "M",
                5,
                {
                    "watch_region": "US",
                    "with_watch_providers": pids,
                    "with_watch_monetization_types": "flatrate",
                    "sort_by": "primary_release_date.desc",
                    "primary_release_date.lte": today_iso,
                    "vote_count.gte": 5,
                    "include_adult": "false",
                },
                provider_bit=bit,
            )
            add_task(
                "/discover/movie",
                "M",
                10,
                {
                    "watch_region": "US",
                    "with_watch_providers": pids,
                    "with_watch_monetization_types": "flatrate",
                    "sort_by": "popularity.desc",
                    "vote_count.gte": 15,
                    "include_adult": "false",
                },
                provider_bit=bit,
            )
        for _, bit, nids in MAJOR_DISCOVER_TV_NETWORKS:
            add_task(
                "/discover/tv",
                "S",
                5,
                {
                    "with_networks": nids,
                    "sort_by": "first_air_date.desc",
                    "first_air_date.lte": today_iso,
                    "vote_count.gte": 3,
                    "include_adult": "false",
                },
                provider_bit=bit,
            )
            add_task(
                "/discover/tv",
                "S",
                10,
                {
                    "with_networks": nids,
                    "sort_by": "popularity.desc",
                    "vote_count.gte": 10,
                    "include_adult": "false",
                },
                provider_bit=bit,
            )
        return tasks

    # Full mode: ~25,000 - 40,000 worthwhile movies & series
    add_task("/trending/movie/week", "M", 10, trending=True)
    add_task("/trending/tv/week", "S", 10, trending=True)
    add_task("/trending/movie/day", "M", 5)
    add_task("/trending/tv/day", "S", 5)
    add_task("/movie/now_playing", "M", 10, {"region": "US"}, now_airing=True)
    add_task("/tv/on_the_air", "S", 10, now_airing=True)
    add_task("/tv/airing_today", "S", 5, now_airing=True)

    add_task("/movie/popular", "M", 50, {"region": "US"})
    add_task("/tv/popular", "S", 50)
    add_task("/movie/top_rated", "M", 50, {"region": "US"})
    add_task("/tv/top_rated", "S", 50)
    add_task(
        "/discover/movie",
        "M",
        100,
        {"sort_by": "vote_count.desc", "include_adult": "false", "vote_count.gte": 50},
    )
    add_task(
        "/discover/tv",
        "S",
        100,
        {"sort_by": "vote_count.desc", "include_adult": "false", "vote_count.gte": 25},
    )

    for _, bit, pids in [*MAJOR_DISCOVER_PROVIDERS, PRESTIGE_CABLE_DISCOVER]:
        add_task(
            "/discover/movie",
            "M",
            10,
            {
                "watch_region": "US",
                "with_watch_providers": pids,
                "with_watch_monetization_types": "flatrate",
                "sort_by": "primary_release_date.desc",
                "primary_release_date.lte": today_iso,
                "vote_count.gte": 5,
                "include_adult": "false",
            },
            provider_bit=bit,
        )
        add_task(
            "/discover/movie",
            "M",
            25,
            {
                "watch_region": "US",
                "with_watch_providers": pids,
                "with_watch_monetization_types": "flatrate",
                "sort_by": "popularity.desc",
                "vote_count.gte": 15,
                "include_adult": "false",
            },
            provider_bit=bit,
        )
        add_task(
            "/discover/movie",
            "M",
            15,
            {
                "watch_region": "US",
                "with_watch_providers": pids,
                "with_watch_monetization_types": "flatrate",
                "sort_by": "vote_count.desc",
                "vote_count.gte": 40,
                "include_adult": "false",
            },
            provider_bit=bit,
        )
    for _, bit, nids in MAJOR_DISCOVER_TV_NETWORKS:
        add_task(
            "/discover/tv",
            "S",
            10,
            {
                "with_networks": nids,
                "sort_by": "first_air_date.desc",
                "first_air_date.lte": today_iso,
                "vote_count.gte": 3,
                "include_adult": "false",
            },
            provider_bit=bit,
        )
        add_task(
            "/discover/tv",
            "S",
            25,
            {
                "with_networks": nids,
                "sort_by": "popularity.desc",
                "vote_count.gte": 10,
                "include_adult": "false",
            },
            provider_bit=bit,
        )
        add_task(
            "/discover/tv",
            "S",
            15,
            {
                "with_networks": nids,
                "sort_by": "vote_count.desc",
                "vote_count.gte": 20,
                "include_adult": "false",
            },
            provider_bit=bit,
        )

    # Year & decade slices to gather deep 25k-40k catalog without hitting TMDB's 500-page limit
    cur_year = today.year
    for yr in range(cur_year, 1999, -1):
        add_task(
            "/discover/movie",
            "M",
            18 if yr >= cur_year - 5 else 12,
            {
                "primary_release_year": yr,
                "sort_by": "vote_count.desc",
                "vote_count.gte": 40,
                "include_adult": "false",
            },
        )
        if yr >= cur_year - 4:
            add_task(
                "/discover/movie",
                "M",
                10,
                {
                    "primary_release_year": yr,
                    "sort_by": "popularity.desc",
                    "vote_count.gte": 20,
                    "include_adult": "false",
                },
            )
    for start_yr, end_yr in ((1990, 1999), (1980, 1989), (1970, 1979), (1920, 1969)):
        add_task(
            "/discover/movie",
            "M",
            25,
            {
                "primary_release_date.gte": f"{start_yr}-01-01",
                "primary_release_date.lte": f"{end_yr}-12-31",
                "sort_by": "vote_count.desc",
                "vote_count.gte": 50,
                "include_adult": "false",
            },
        )

    for yr in range(cur_year, 2009, -1):
        add_task(
            "/discover/tv",
            "S",
            14 if yr >= cur_year - 5 else 10,
            {
                "first_air_date_year": yr,
                "sort_by": "vote_count.desc",
                "vote_count.gte": 20,
                "include_adult": "false",
            },
        )
    for start_yr, end_yr in ((2000, 2009), (1960, 1999)):
        add_task(
            "/discover/tv",
            "S",
            18,
            {
                "first_air_date.gte": f"{start_yr}-01-01",
                "first_air_date.lte": f"{end_yr}-12-31",
                "sort_by": "vote_count.desc",
                "vote_count.gte": 25,
                "include_adult": "false",
            },
        )

    return tasks


def _run_discovery_task(client: TmdbClient, acc: CandidateAccumulator, task: Dict[str, Any]) -> None:
    """Fetch pages 1..N for a discovery query, stopping early if total_pages is exhausted."""
    path = task["path"]
    media_type = task["media_type"]
    max_pages = task["pages"]
    base_params = task["params"]

    for page in range(1, max_pages + 1):
        params = dict(base_params)
        params["page"] = page
        data = client.get_json(path, params)
        if not data:
            break
        results = data.get("results") or []
        if not results:
            break
        acc.add_results(
            media_type,
            results,
            provider_bit=task["provider_bit"],
            is_trending_week=task["trending"],
            is_now_playing_or_airing=task["now_airing"],
        )
        total_pages = int(data.get("total_pages") or 1)
        if page >= total_pages:
            break


def _candidate_priority_key(entry: Dict[str, Any]) -> Tuple[int, int, float, int]:
    """Rank candidates so trending, current, provider-backed, and popular titles come first."""
    s = entry["summary"]
    is_featured = 1 if (entry["is_trending_week"] or entry["is_now_playing_or_airing"]) else 0
    has_provider = 1 if entry["seed_provider_mask"] != 0 else 0
    pop = float(s.get("popularity") or 0.0)
    vc = int(s.get("vote_count") or 0)
    return (is_featured, has_provider, pop + (vc / 40.0), vc)


def _filter_and_cap_candidates(entries: List[Dict[str, Any]], mode: str, today: date) -> List[Dict[str, Any]]:
    """Apply pre-detail quality floor and cap candidate count by mode."""
    filtered: List[Dict[str, Any]] = []
    for entry in entries:
        s = entry["summary"]
        mt = entry["media_type"]
        title = (s.get("title") or s.get("name") or "").strip()
        rd = (s.get("release_date") or s.get("first_air_date") or "").strip()
        if passes_quality_floor(
            media_type=mt,
            title=title,
            poster_path=(s.get("poster_path") or "").strip(),
            release_date=rd,
            popularity=float(s.get("popularity") or 0.0),
            vote_average=float(s.get("vote_average") or 0.0),
            vote_count=int(s.get("vote_count") or 0),
            genre_ids=s.get("genre_ids") or [],
            provider_mask=entry["seed_provider_mask"],
            is_trending=entry["is_trending_week"],
            is_now_playing_or_airing=entry["is_now_playing_or_airing"],
            adult=bool(s.get("adult")),
            softcore=bool(s.get("softcore")),
            today=today,
        ):
            filtered.append(entry)

    filtered.sort(key=_candidate_priority_key, reverse=True)
    cap = 4500 if mode == "quick" else 38000
    return filtered[:cap]


def _enrich_candidate(client: TmdbClient, entry: Dict[str, Any], mode: str) -> Optional[Dict[str, Any]]:
    """Fetch TMDB detail + watch/providers + certs + recommendations for one candidate."""
    mt = entry["media_type"]
    tid = entry["tmdb_id"]
    summary = entry["summary"]
    is_top = (
        entry["is_trending_week"]
        or entry["is_now_playing_or_airing"]
        or float(summary.get("popularity") or 0.0) >= 15.0
        or int(summary.get("vote_count") or 0) >= (80 if mode == "quick" else 200)
    )

    if mt == "M":
        append = "watch/providers,release_dates,keywords" + (",recommendations" if is_top else "")
        detail = client.get_json(f"/movie/{tid}", {"append_to_response": append})
    else:
        append = "watch/providers,content_ratings,keywords" + (",recommendations" if is_top else "")
        detail = client.get_json(f"/tv/{tid}", {"append_to_response": append})

    if not detail:
        return None

    return build_catalog_item(
        media_type=mt,
        detail=detail,
        seed_provider_mask=entry["seed_provider_mask"],
        is_trending_week=entry["is_trending_week"],
        is_now_playing_or_airing=entry["is_now_playing_or_airing"],
        include_recommendations=is_top,
    )


def serialize_snapshot(
    items: List[Dict[str, Any]],
    generated_at_ms: int,
    tags: Optional[Sequence[str]] = None,
) -> bytes:
    """Serialize the catalog snapshot payload to compact UTF-8 JSON bytes."""
    payload: Dict[str, Any] = {
        "version": SCHEMA_VERSION,
        "generated_at_ms": generated_at_ms,
        "count": len(items),
    }
    # Put the shared tag list before `items` so streaming readers resolve indices in a single pass.
    if tags:
        payload["tags"] = list(tags)
    payload["items"] = items
    return json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8")


def write_snapshot_artifacts(
    *,
    items: List[Dict[str, Any]],
    out_path: Path,
    mode: str,
    generated_at_ms: Optional[int] = None,
    copy_android_seed: bool = False,
    android_seed_path: Optional[Path] = None,
    tags: Optional[Sequence[str]] = None,
) -> Dict[str, Any]:
    """Write gzipped catalog snapshot, manifest.json, and optional Android seed copy."""
    ts_ms = generated_at_ms if generated_at_ms is not None else int(time.time() * 1000)
    raw_bytes = serialize_snapshot(items, ts_ms, tags=tags)

    out_path.parent.mkdir(parents=True, exist_ok=True)
    gz_bytes = gzip.compress(raw_bytes, compresslevel=9)
    out_path.write_bytes(gz_bytes)

    movie_count = sum(1 for it in items if it.get("t") == "M")
    series_count = sum(1 for it in items if it.get("t") == "S")
    sha256 = hashlib.sha256(gz_bytes).hexdigest()

    manifest = {
        "version": SCHEMA_VERSION,
        "generated_at_ms": ts_ms,
        "generated_at_iso": datetime.fromtimestamp(ts_ms / 1000.0, tz=timezone.utc).isoformat(),
        "mode": mode,
        "count": len(items),
        "movie_count": movie_count,
        "series_count": series_count,
        "file": out_path.name,
        "size_bytes": len(gz_bytes),
        "uncompressed_bytes": len(raw_bytes),
        "sha256": sha256,
    }
    manifest_path = out_path.parent / "manifest.json"
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")

    if copy_android_seed:
        seed_dest = android_seed_path or (
            Path(__file__).resolve().parent.parent
            / "app"
            / "src"
            / "main"
            / "assets"
            / "catalog_seed.json.gz"
        )
        seed_dest.parent.mkdir(parents=True, exist_ok=True)
        shutil.copy2(out_path, seed_dest)
        manifest["android_seed_path"] = str(seed_dest)

    return manifest


def build_snapshot(
    *,
    mode: str,
    out_path: Path,
    workers: int = 24,
    copy_android_seed: bool = False,
    env_path: Optional[Path] = None,
) -> Dict[str, Any]:
    """Run the full TMDB discovery + detail enrichment pipeline and write outputs."""
    t0 = time.time()
    api_key = load_tmdb_api_key(env_path)
    client = TmdbClient(api_key=api_key)
    today = date.today()

    tasks = _build_discovery_tasks(mode, today)
    acc = CandidateAccumulator()
    print(f"[snapshot] mode={mode} running {len(tasks)} discovery queries (workers={workers})...")

    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(_run_discovery_task, client, acc, t) for t in tasks]
        for fut in as_completed(futures):
            fut.result()

    raw_entries = acc.snapshot_entries()
    candidates = _filter_and_cap_candidates(raw_entries, mode, today)
    print(
        f"[snapshot] discovered={len(raw_entries)} unique candidates, "
        f"enriching={len(candidates)} after quality floor..."
    )

    items: List[Dict[str, Any]] = []
    with ThreadPoolExecutor(max_workers=workers) as pool:
        futures = [pool.submit(_enrich_candidate, client, c, mode) for c in candidates]
        done = 0
        for fut in as_completed(futures):
            done += 1
            item = fut.result()
            if item is not None:
                items.append(item)
            if done % 1000 == 0 or done == len(candidates):
                elapsed = time.time() - t0
                print(f"[snapshot] enriched {done}/{len(candidates)} -> kept={len(items)} ({elapsed:.1f}s)")

    items.sort(key=lambda x: (-float(x["p"]), -int(x["vc"]), str(x["t"]), int(x["id"])))

    manifest = write_snapshot_artifacts(
        items=items,
        out_path=out_path,
        mode=mode,
        copy_android_seed=copy_android_seed,
    )
    elapsed = time.time() - t0
    print(
        f"[snapshot] complete in {elapsed:.1f}s: count={manifest['count']} "
        f"(movies={manifest['movie_count']}, series={manifest['series_count']}), "
        f"size={manifest['size_bytes']} bytes, requests={client.requests_made}, "
        f"retries={client.retries}, errors={client.errors}"
    )
    return manifest


def parse_args(argv: Optional[Sequence[str]] = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description="Build daily SLATE TMDB catalog snapshot.")
    parser.add_argument(
        "--mode",
        choices=("quick", "full"),
        default="quick",
        help="quick (~3.5k-5k items in ~30-60s) or full (~25k-40k items for daily CI)",
    )
    parser.add_argument(
        "--out",
        default="snapshot-builder/out/catalog.json.gz",
        help="Output path for gzipped catalog JSON (manifest.json written alongside)",
    )
    parser.add_argument(
        "--workers",
        type=int,
        default=32,
        help="Concurrent TMDB request worker threads (default: 32)",
    )
    parser.add_argument(
        "--copy-android-seed",
        action="store_true",
        help="Copy generated catalog.json.gz to app/src/main/assets/catalog_seed.json.gz",
    )
    return parser.parse_args(argv)


def main(argv: Optional[Sequence[str]] = None) -> int:
    args = parse_args(argv)
    build_snapshot(
        mode=args.mode,
        out_path=Path(args.out),
        workers=max(1, args.workers),
        copy_android_seed=args.copy_android_seed,
    )
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
