#!/usr/bin/env python3
"""Build Slate's next-episodes file: for each series in the catalogue, the next episode TVmaze has scheduled.

It stays apart from the catalogue: TVmaze's licence (CC BY-SA 4.0) covers the whole file its data is in. Needs no
key, only the series ids that build_tvdb_snapshot.py writes with --ids-out.

    python3 snapshot-builder/build_episodes.py --ids snapshot-builder/out/tvdb/series-ids.json \\
        --out snapshot-builder/out/tvdb/episodes.json.gz --copy-android-seed
"""

from __future__ import annotations

import argparse
from datetime import datetime, timezone
import gzip
import json
from pathlib import Path
import sys
from typing import Any, Dict, Iterable, List, Optional, Sequence

from build_ratings import REPO_ROOT, fetch_json

ANDROID_SEED = REPO_ROOT / "app/src/main/assets/episodes_seed.json.gz"
# Every episode TVmaze has scheduled, with its show
SCHEDULE_URL = "https://api.tvmaze.com/schedule/full"
# TVmaze schedules about a thousand shows, and over a hundred are in the catalogue even in a quiet week.
# Far fewer means the source or the ids broke.
MIN_SHOWS = 50


def next_episodes(episodes: Iterable[Dict[str, Any]], series: Iterable[Sequence[Any]], now: datetime) -> List[List[Any]]:
    """[catalogue id, season, episode, air date, airs at (epoch seconds, 0 if only the day is known), title] per series."""
    by_tvdb = {tvdb: slate_id for slate_id, tvdb, _ in series}
    by_imdb = {imdb: slate_id for slate_id, _, imdb in series if imdb}
    today = now.date().isoformat()
    best: Dict[int, tuple] = {}
    for episode in episodes:
        show = (episode.get("_embedded") or {}).get("show") or episode.get("show") or {}
        externals = show.get("externals") or {}
        slate_id = by_tvdb.get(externals.get("thetvdb")) or by_imdb.get(externals.get("imdb"))
        season, number, day = episode.get("season"), episode.get("number"), str(episode.get("airdate") or "")
        # Specials have no number
        if not slate_id or not season or not number or len(day) != 10:
            continue
        # Without a time of day, TVmaze's stamp is a placeholder
        airs_at = 0
        if episode.get("airtime") and episode.get("airstamp"):
            airs_at = int(datetime.fromisoformat(str(episode["airstamp"]).replace("Z", "+00:00")).timestamp())
        if airs_at <= now.timestamp() if airs_at else day < today:
            continue
        order = (day, season, number, airs_at)
        if slate_id not in best or order < best[slate_id][0]:
            name = str(episode.get("name") or "")
            best[slate_id] = (order, [slate_id, season, number, day, airs_at, "" if name == "TBA" else name])
    return [best[slate_id][1] for slate_id in sorted(best)]


def main(argv: Optional[List[str]] = None) -> int:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--ids", type=Path, required=True, help="Written by build_tvdb_snapshot.py --ids-out")
    parser.add_argument("--out", type=Path, required=True)
    parser.add_argument("--copy-android-seed", action="store_true", help=f"also write {ANDROID_SEED.relative_to(REPO_ROOT)}")
    args = parser.parse_args(argv)

    series = json.loads(args.ids.read_text(encoding="utf-8"))["series"]
    shows = next_episodes(fetch_json(SCHEDULE_URL) or [], series, datetime.now(timezone.utc))
    print(f"[episodes] {len(shows)} series have a next episode")
    if len(shows) < MIN_SHOWS:
        print("[episodes] too few, so nothing was written", file=sys.stderr)
        return 1

    payload = {
        "v": 1,
        "licence": "https://creativecommons.org/licenses/by-sa/4.0/",
        "credit": "Episode dates from TVmaze (https://www.tvmaze.com).",
        "shows": shows,
    }
    body = gzip.compress(json.dumps(payload, separators=(",", ":"), ensure_ascii=False).encode(), 9, mtime=0)
    for path in [args.out] + ([ANDROID_SEED] if args.copy_android_seed else []):
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(body)
    print(f"[episodes] {len(body)} bytes")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
