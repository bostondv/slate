"""Cast, trailers and coming titles for the catalogue build_tvdb_snapshot.py writes: `extras.json.gz`.

    {"v":1,
     "people": [[personId, name, photo path or ""]],
     "titles": [{"id", "t": "M|S", "tr": youtubeId, "ca": [[personId, character]], "di": [personId], "cr": [personId]}],
     "soon":   [{"id", "t", "ti", "nt", "rd", "y", "rt", "g", "c", "pp", "bp", "ov", "co", "score", "tr", "ca", "di", "cr"}]}

A person id is TheTVDB's; a series creator TheTVDB doesn't know has their Wikidata number, negated. Empty keys are
left out. A photo path is under https://artworks.thetvdb.com.
"""
from __future__ import annotations

from collections import Counter
from datetime import date, timedelta
import gzip
import json
import math
from pathlib import Path
import re
import sys
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Set, Tuple
import urllib.parse

import build_ratings
from build_snapshot import normalize_title, parse_date_safe

REPO_ROOT = Path(__file__).resolve().parent.parent
ANDROID_SEED = REPO_ROOT / "app/src/main/assets/extras_seed.json.gz"
MEDIA = ("M", "S")
MAX_CREATORS = 3
MAX_CHARACTER_CHARS = 60
# Under this share of catalogue titles with a cast, TheTVDB's records have changed shape
MIN_CAST_SHARE = 0.5

# Series creators (TheTVDB lists few): Wikidata's "creator" of the item with this TheTVDB series id
WIKIDATA_BATCH = 400
CREATORS_QUERY = """
SELECT ?tvdb ?creator ?name WHERE {
  VALUES ?tvdb { %s }
  ?show wdt:P4835 ?tvdb; wdt:P170 ?creator.
  ?creator wdt:P31 wd:Q5; rdfs:label ?name.
  FILTER(LANG(?name) = "en")
}"""

# How far ahead "coming soon" looks, and the most of each kind it keeps
SOON_DAYS = 548
SOON_LIMIT = 40
# TheTVDB often has a big film's poster months before a wide picture; a title this big is worth showing without one
SCORE_WITHOUT_BACKDROP = 35
NOT_SOON_GENRES = {"documentary", "reality", "talk show", "game show", "news", "soap", "podcast", "adult", "erotic", "short"}
# Studios and services whose releases get promoted
MAJOR_STUDIOS = re.compile(
    r"^(marvel studios|walt disney|disney\b|pixar|lucasfilm|20th century|warner bros|new line|dc studios|universal pictures|"
    r"illumination|dreamworks|focus features|paramount|columbia pictures|sony pictures|lionsgate|a24|amazon|prime video|"
    r"netflix|apple|studio ghibli|toho|legendary|nintendo)", re.I,
)
MAJOR_NETWORKS = re.compile(
    r"^(netflix|prime video|amazon|apple tv|hbo|max$|disney\+|hulu|paramount\+|peacock|fx\b|amc|mgm\+|starz|showtime|nbc|cbs|abc \(us\)|fox$)",
    re.I,
)
# An actor is well known when this many of the most popular titles have them near the top of the bill
STAR_TITLES = 3
POPULAR = 2000


def candidates(media_type: str, index: List[Dict[str, Any]], today: date) -> List[Dict[str, Any]]:
    """Index rows worth fetching to see whether they are coming soon.

    A film's date is only in its own record, so every film of this year and the next two is one. A series' first
    air date is in the list.
    """
    years = {str(today.year + ahead) for ahead in range(3)}
    return [row for row in index if row["y"] in years and (media_type == "M" or row["first"] > today.isoformat())]


def _plain(title: str) -> str:
    return normalize_title(re.sub(r"(?<=\S)\s+\((?:\d{4}|[A-Z]{2})\)$", "", title.strip()))


class Fame:
    """What the catalogue's popular titles say about one that isn't out: its franchise and its leads."""

    def __init__(self, listed: Dict[Tuple[str, int], Dict[str, Any]]) -> None:
        self.stars: Counter = Counter()
        self.franchises: Set[int] = set()
        self.titles: Dict[str, Set[str]] = {}
        for media_type in MEDIA:
            own = [facts for key, facts in listed.items() if key[0] == media_type]
            for facts in sorted(own, key=lambda facts: -facts["score"])[:POPULAR]:
                self.stars.update(person[0] for person in facts["cast"][:6])
                self.franchises.update(facts["lists"])
                self.titles.setdefault(_plain(facts["ti"]), set()).add(media_type)

    def star_count(self, facts: Dict[str, Any]) -> int:
        return sum(self.stars[person[0]] >= STAR_TITLES for person in facts["cast"][:5])

    def follows(self, media_type: str, facts: Dict[str, Any]) -> bool:
        """A sequel, spin-off or remake of something popular."""
        if self.franchises.intersection(facts["lists"]):
            return True
        words = _plain(facts["ti"]).split()
        for length in range(1, len(words) + 1):
            name, rest = " ".join(words[:length]), words[length:]
            types = self.titles.get(name, set())
            # One common word ("legend", "you") is only a franchise when a sequel's number or the like follows it
            if length > 1 and types or media_type in types and rest and re.fullmatch(r"\d+|ii+|part|chapter|vs", rest[0]):
                return True
        return False


def _soon_score(media_type: str, facts: Dict[str, Any], fame: Fame) -> Optional[float]:
    """How big a title that isn't out looks, or None for one too small to promote."""
    score, stars, follows = facts["score"], fame.star_count(facts), fame.follows(media_type, facts)
    companies = MAJOR_STUDIOS if media_type == "M" else MAJOR_NETWORKS
    major = any(companies.match(name) for name in facts["companies"])
    if media_type == "M":
        # A major studio's film with a date and artwork is one it is already promoting
        big = major or score >= 5000 or stars >= 3 or follows and stars >= 1
    elif {"anime", "animation"}.intersection(facts["genres"]):
        # Voice casts are in everything, so they say nothing; most late-night anime is small
        big = score >= 3000 or major and (score >= 1000 or follows)
    else:
        big = score >= 5000 or major and (score >= 400 or stars >= 2 or follows and stars >= 1)
    if not big:
        return None
    return round(10 * math.log10(score + 1) + 6 * stars + 10 * major + 12 * follows + 4 * bool(facts["tr"]), 1)


def upcoming(
    coming: Iterable[Tuple[str, Dict[str, Any]]], listed: Dict[Tuple[str, int], Dict[str, Any]], today: date,
) -> List[Tuple[str, Dict[str, Any], float]]:
    """The big titles with a first release date still ahead, as (media type, facts, how big)."""
    fame = Fame(listed)
    found: Dict[str, List[Tuple[str, Dict[str, Any], float]]] = {media_type: [] for media_type in MEDIA}
    for media_type, facts in coming:
        released = parse_date_safe(facts["rd"])
        if released is None or not today < released <= today + timedelta(days=SOON_DAYS):
            continue
        # A film dated the first or last day of a year only has a year
        if media_type == "M" and (facts["rd"][5:] in ("01-01", "12-31") or 0 < facts["rt"] < 60):
            continue
        if not (facts["pp"] and facts["eng"] and facts["ov"]) or NOT_SOON_GENRES.intersection(facts["genres"]):
            continue
        # An "English" name still in another script is no use
        if not re.search(r"[A-Za-z]", facts["ti"]):
            continue
        score = _soon_score(media_type, facts, fame)
        if score is not None and (facts["bp"] or score >= SCORE_WITHOUT_BACKDROP):
            found[media_type].append((media_type, facts, score))
    return [row for rows in found.values() for row in sorted(rows, key=lambda row: (-row[2], row[1]["rd"]))[:SOON_LIMIT]]


def _fetch_creators(tvdb_ids: Sequence[int], fetch: Callable[..., Any]) -> List[Dict[str, Any]]:
    rows: List[Dict[str, Any]] = []
    for start in range(0, len(tvdb_ids), WIKIDATA_BATCH):
        values = " ".join(f'"{tvdb}"' for tvdb in tvdb_ids[start:start + WIKIDATA_BATCH])
        query = urllib.parse.urlencode({"query": CREATORS_QUERY % values})
        answer = fetch(f"https://query.wikidata.org/sparql?{query}", "application/sparql-results+json")
        rows += answer["results"]["bindings"]
    return rows


def creators(series: Sequence[Dict[str, Any]], fetch: Callable[..., Any] = build_ratings.fetch_json) -> Dict[int, List[List[Any]]]:
    """Wikidata's creators by TheTVDB series id, as [person id, name, photo, ""]. Empty when Wikidata is down."""
    try:
        rows = _fetch_creators([facts["id"] for facts in series], fetch)
    except Exception as error:
        print(f"[extras] Wikidata failed, so no creators from it: {type(error).__name__}", file=sys.stderr)
        return {}
    by_show: Dict[int, Dict[int, str]] = {}
    for row in rows:
        qid = int(row["creator"]["value"].rsplit("/Q", 1)[-1])
        by_show.setdefault(int(row["tvdb"]["value"]), {})[qid] = row["name"]["value"].strip()

    # The same name among a show's own people is that person, here and in their other shows
    known: Dict[int, List[Any]] = {}
    for facts in series:
        own = {person[1].casefold(): person for person in [*facts["cast"], *facts["cr"]]}
        for qid, name in by_show.get(facts["id"], {}).items():
            if name.casefold() in own:
                known.setdefault(qid, own[name.casefold()][:3])
    return {
        show: [[*known.get(qid, [-qid, name, ""]), ""] for qid, name in sorted(people.items())]
        for show, people in by_show.items()
    }


# build_tvdb_snapshot.describe
Describe = Callable[[str, Dict[str, Any]], Dict[str, Any]]


def build(
    items: Sequence[Dict[str, Any]],
    listed: Dict[Tuple[str, int], Dict[str, Any]],
    coming: Sequence[Tuple[str, Dict[str, Any]]],
    today: date,
    wikidata: Dict[int, List[List[Any]]],
    describe: Describe,
) -> Dict[str, Any]:
    """The file's content for the catalogue rows in [items], most popular first."""
    soon = upcoming(coming, listed, today)
    people: Dict[int, List[Any]] = {}

    def refs(media_type: str, facts: Dict[str, Any]) -> Dict[str, Any]:
        made: Dict[int, List[Any]] = {}
        names: Set[str] = set()
        for person in [*facts["cr"], *wikidata.get(facts["id"], [])] if media_type == "S" else []:
            if person[1].casefold() not in names and len(made) < MAX_CREATORS:
                names.add(person[1].casefold())
                made[person[0]] = person
        for person in [*facts["cast"], *facts["di"], *made.values()]:
            # A photo from any of their titles
            if person[0] not in people or not people[person[0]][2]:
                people[person[0]] = person[:3]
        found = {
            "tr": facts["tr"],
            "ca": [[person[0], person[3][:MAX_CHARACTER_CHARS]] for person in facts["cast"]],
            "di": [person[0] for person in facts["di"]],
            "cr": list(made),
        }
        return {key: value for key, value in found.items() if value}

    titles = []
    for item in items:
        found = refs(item["t"], listed[(item["t"], item["id"])])
        if found:
            titles.append({"id": item["id"], "t": item["t"], **found})

    rows = []
    for media_type, facts, score in soon:
        companies = MAJOR_STUDIOS if media_type == "M" else MAJOR_NETWORKS
        row = {
            **describe(media_type, facts), "rd": facts["rd"], "y": int(facts["rd"][:4]),
            "co": next((name for name in facts["companies"] if companies.match(name)), next(iter(facts["companies"]), "")),
            "score": score,
        }
        rows.append({**row, **refs(media_type, facts)})

    # Someone with no photo and one title has no page worth opening
    appearances = Counter(
        person for title in [*titles, *rows] for person in
        {*(ref[0] for ref in title.get("ca", [])), *title.get("di", []), *title.get("cr", [])}
    )
    crew = {person for title in [*titles, *rows] for person in [*title.get("di", []), *title.get("cr", [])]}
    dropped = {person for person, row in people.items() if not row[2] and appearances[person] < 2} - crew
    for title in [*titles, *rows]:
        for key in ("ca", "di", "cr"):
            kept = [ref for ref in title.get(key, []) if (ref[0] if key == "ca" else ref) not in dropped]
            if kept:
                title[key] = kept
            else:
                title.pop(key, None)
    return {
        "v": 1,
        "people": [row for person, row in people.items() if person not in dropped],
        "titles": [title for title in titles if len(title) > 2],
        "soon": rows,
    }


def write_series_ids(path: Path, listed: Dict[Tuple[str, int], Dict[str, Any]]) -> None:
    """Each catalogue series' ids, so build_episodes.py can match TVmaze's shows. Not published."""
    rows = [[slate_id, facts["id"], facts["im"]] for (media_type, slate_id), facts in listed.items() if media_type == "S"]
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(json.dumps({"series": rows}), encoding="utf-8")


def write(
    path: Path,
    items: Sequence[Dict[str, Any]],
    listed: Dict[Tuple[str, int], Dict[str, Any]],
    coming: Sequence[Tuple[str, Dict[str, Any]]],
    today: date,
    describe: Describe,
    copy_android_seed: bool,
) -> None:
    series = [facts for key, facts in listed.items() if key[0] == "S"] + [facts for kind, facts in coming if kind == "S"]
    payload = build(items, listed, coming, today, creators(series), describe)
    with_cast = sum("ca" in title for title in payload["titles"])
    if with_cast < len(items) * MIN_CAST_SHARE:
        raise RuntimeError(f"only {with_cast} of {len(items)} titles have a cast")
    body = gzip.compress(json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode("utf-8"), 9, mtime=0)
    for target in [path] + ([ANDROID_SEED] if copy_android_seed else []):
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_bytes(body)
    creator_count = len({person for title in payload["titles"] for person in title.get("cr", [])})
    print(
        f"[extras] {len(payload['titles'])} titles, {len(payload['people'])} people, {creator_count} creators, "
        f"{sum('tr' in title for title in payload['titles'])} trailers, {len(payload['soon'])} coming soon, {len(body)} bytes"
    )
