"""Unit tests for the TheTVDB catalogue builder, on records shaped like its v4 API."""
from __future__ import annotations

from concurrent.futures import ThreadPoolExecutor
from datetime import date
import gzip
import json
from pathlib import Path
import re
import tempfile
import unittest
from unittest import mock

import build_tvdb_snapshot as tvdb
from build_snapshot import MicroGenreBits, ProviderBits, load_api_key

TODAY = date(2026, 12, 24)
TYPES = {"Mposter": [14], "Mbackground": [15], "Sposter": [2], "Sbackground": [3]}
ART = "https://artworks.thetvdb.com/banners/"


def movie(**changes):
    record = {
        "id": 169, "name": "Matrix (original)", "image": ART + "posters/m.jpg", "score": 900, "runtime": 136, "year": "1999",
        "status": {"name": "Released"}, "first_release": {"country": "global", "date": "1999-03-31"},
        "genres": [{"name": "Action"}, {"name": "Science Fiction"}],
        "artworks": [
            {"type": 14, "image": ART + "posters/m.jpg", "thumbnail": ART + "posters/m_t.jpg", "score": 1},
            {"type": 15, "image": ART + "bg/text.jpg", "language": "eng", "includesText": True, "score": 99},
            {"type": 15, "image": ART + "bg/clean.jpg", "language": None, "includesText": False, "score": 5},
        ],
        "translations": {
            "nameTranslations": [{"language": "fra", "name": "Matrice"}, {"language": "eng", "name": "The Matrix"}],
            "overviewTranslations": [{"language": "eng", "overview": "A hacker learns the truth. " * 30}],
        },
        "contentRatings": [{"country": "gbr", "name": "15"}, {"country": "usa", "name": "R"}],
        "characters": [
            {"peopleType": "Director", "personName": "Someone Else"},
            {"peopleType": "Actor", "personName": "Second", "sort": 2}, {"peopleType": "Actor", "personName": "First", "sort": 1},
        ],
        "companies": {"studio": [{"name": "Netflix Studios"}], "distributor": [{"name": "Warner Bros."}]},
        "remoteIds": [{"id": "tt0133093", "sourceName": "IMDB"}, {"id": "603", "sourceName": "TheMovieDB.com"}],
        "tagOptions": [{"name": "Martial-Arts"}],
        "lists": [{"id": 7, "isOfficial": True}, {"id": 8, "isOfficial": False}],
    }
    return {**record, **changes}


def series(**changes):
    record = {
        "id": 81189, "name": "Breaking Bad", "image": "/banners/posters/bb.jpg", "score": 800, "averageRuntime": 50, "year": "2008",
        "status": {"name": "Ended"}, "firstAired": "2008-01-20", "lastAired": "2013-09-29", "nextAired": "",
        "genres": [{"name": "Crime"}, {"name": "Drama"}], "artworks": [],
        "contentRatings": [{"country": "usa", "name": "TV-MA"}],
        "originalNetwork": {"name": "AMC"}, "companies": [{"name": "Netflix"}],
        "seasons": [{"number": n, "type": {"type": kind}} for kind in ("official", "dvd") for n in range(0, 6)],
        "remoteIds": [{"id": "1396", "sourceName": "TheMovieDB.com"}],
    }
    return {**record, **changes}


def item(media_type, record, rank=1):
    return tvdb.build_item(media_type, tvdb.trim_record(media_type, record, TYPES), rank, TODAY)


class ItemTests(unittest.TestCase):
    def test_movie_uses_the_shared_format(self):
        row = item("M", movie())
        self.assertEqual((row["id"], row["t"], row["ti"], row["nt"]), (603, "M", "The Matrix", "matrix"))
        self.assertEqual((row["rd"], row["ld"], row["y"], row["rt"]), ("1999-03-31", "1999-03-31", 1999, 136))
        self.assertEqual((row["g"], row["c"], row["im"], row["ca"]), ([28, 878], "R", "tt0133093", "First, Second"))
        self.assertEqual(row["pp"], ART + "posters/m_t.jpg")
        self.assertEqual(row["bp"], ART + "bg/clean.jpg")
        self.assertEqual(row["pm"], ProviderBits.NETFLIX)
        self.assertTrue(row["mm"] & MicroGenreBits.MARTIAL_ARTS)
        self.assertLessEqual(len(row["ov"]), tvdb.OVERVIEW_CHARS)

    def test_series_belongs_to_its_home_network(self):
        row = item("S", series())
        self.assertEqual((row["id"], row["g"], row["rt"], row["ld"]), (1396, [80, 18], 50, "2013-09-29"))
        self.assertEqual(row["pm"], ProviderBits.PRESTIGE_CABLE)
        self.assertEqual(row["pp"], ART + "posters/bb.jpg")
        self.assertFalse(row["mm"] & MicroGenreBits.LIMITED_SERIES)
        single = item("S", series(seasons=[{"number": 1, "type": {"type": "official"}}]))
        self.assertTrue(single["mm"] & MicroGenreBits.LIMITED_SERIES)

    def test_no_rating_or_praise_is_made_up(self):
        for media_type, record in (("M", movie(genres=[{"name": "Drama"}])), ("S", series())):
            row = item(media_type, record)
            self.assertEqual(row["va"], 0)
            self.assertFalse(row["mm"] & (MicroGenreBits.ACCLAIMED_DRAMA | MicroGenreBits.PRESTIGE_DRAMA_TV))
        praised = item("S", series(tags=[{"name": "Critically Acclaimed"}]))
        self.assertTrue(praised["mm"] & MicroGenreBits.PRESTIGE_DRAMA_TV)

    def test_title_without_a_tmdb_id_gets_one_that_cannot_clash(self):
        row = item("M", movie(remoteIds=[{"id": "matrix-1999", "sourceName": "TheMovieDB.com"}]))
        self.assertEqual(row["id"], tvdb.TVDB_ID_BASE + 169)
        self.assertLess(tvdb.TVDB_ID_BASE + 10_000_000, 2**31)

    def test_namesake_marks_are_dropped_so_playlist_titles_match(self):
        for name, title in (("The Flash (2014)", "The Flash"), ("Shameless (US)", "Shameless"), ("(500) Days", "(500) Days"), ("It (Part One)", "It (Part One)")):
            self.assertEqual(item("S", series(name=name))["ti"], title)

    def test_leaves_out_what_cannot_be_shown_or_matched(self):
        self.assertIsNone(item("M", movie(image="", artworks=[])))
        self.assertIsNone(item("M", movie(first_release={"date": "2027-06-01"}, year="2027")))
        self.assertIsNone(item("M", movie(first_release=None, status={"name": "Announced"})))
        self.assertIsNone(item("M", movie(name="千と千尋", translations={})))
        self.assertIsNotNone(item("M", movie(first_release=None)))
        self.assertIsNone(item("S", series(genres=[{"name": "Talk Show"}]), rank=5000))

    def test_on_now_means_recent_or_about_to_air(self):
        flag = MicroGenreBits.NOW_PLAYING_OR_AIRING
        self.assertTrue(item("S", series(nextAired="2026-12-28"))["mm"] & flag)
        self.assertFalse(item("S", series())["mm"] & flag)
        self.assertTrue(item("M", movie(first_release={"date": "2026-12-01"}))["mm"] & flag)

    def test_matches_the_app(self):
        source = Path(__file__).resolve().parent.parent / "slate-core/src/commonMain/kotlin/com/slate/tv/domain/CatalogSource.kt"
        value = re.search(r"TVDB_ID_BASE = ([\d_]+)", source.read_text(encoding="utf-8")).group(1)
        self.assertEqual(int(value), tvdb.TVDB_ID_BASE)


class CatalogueTests(unittest.TestCase):
    def test_popularity_falls_with_rank(self):
        for points in (*tvdb.VOTES_BY_RANK.values(), *tvdb.POPULARITY_BY_RANK.values()):
            values = [tvdb.value_at_rank(points, rank) for rank in range(1, 15000, 7)]
            self.assertEqual(values, sorted(values, reverse=True))
            self.assertAlmostEqual(tvdb.value_at_rank(points, points[2][0]), points[2][1])

    def test_franchises_link_their_titles_and_duplicates_keep_the_most_popular(self):
        def facts(tvdb_id, tmdb, title, lists):
            return tvdb.trim_record("M", movie(
                id=tvdb_id, name=title, translations={}, lists=[{"id": x, "isOfficial": True} for x in lists],
                remoteIds=[{"id": tmdb, "sourceName": "TheMovieDB.com"}]), TYPES)
        rows = tvdb.assemble("M", [facts(1, "603", "One", [7]), facts(2, "604", "Two", [7]), facts(3, "603", "Copy", [7]), dict(facts(4, "9", "Other", []), ca=[], tags=[])], TODAY)
        self.assertEqual([(row["ti"], row["rec"]) for row in rows], [("One", [604]), ("Two", [603]), ("Other", [])])


class FakeClient:
    """Answers like TheTVDB, and records what was asked."""

    def __init__(self, broken=()):
        self.asked, self.broken = [], broken
        self.requests_made = self.errors = 0

    def get_json(self, path, params=None):
        self.asked.append(path)
        if path in self.broken:
            return None
        if path == "/artwork/types":
            return {"data": [{"id": ids[0], "recordType": "movie" if key[0] == "M" else "series", "name": key[1:].title()} for key, ids in TYPES.items()]}
        record = movie() if path.startswith("/movies") else series()
        if path.endswith("/extended"):
            return {"data": record}
        base = {**{k: record[k] for k in ("id", "name", "image", "score")}, "lastUpdated": "2026-01-01"}
        rows = [[base, {**base, "id": 5, "image": ""}], [{**base, "id": 6, "score": 1}]]
        return {"data": rows[params["page"]], "links": {"page_size": 2, "total_items": 3}}


class BuildTests(unittest.TestCase):
    def build(self, client, root):
        with mock.patch.object(tvdb.TvdbClient, "login", return_value=client), mock.patch.dict("os.environ", {"TVDB_API_KEY": "test"}):
            return tvdb.build("quick", root / "out/catalog.json.gz", 2, root / "cache.json.gz", copy_android_seed=False)

    def test_builds_a_file_and_asks_only_for_changes_next_time(self):
        with tempfile.TemporaryDirectory() as folder:
            root, first, second = Path(folder), FakeClient(), FakeClient()
            self.assertEqual(self.build(first, root)["count"], 2)
            payload = json.loads(gzip.decompress((root / "out/catalog.json.gz").read_bytes()))
            self.assertEqual({row["id"] for row in payload["items"]}, {603, 1396})
            self.assertEqual(sum(path.endswith("/extended") for path in first.asked), 4)
            self.assertEqual(self.build(second, root)["count"], 2)
            self.assertFalse([path for path in second.asked if path.endswith("/extended")])

    def test_a_bad_run_writes_nothing(self):
        for broken in ("/series", "/movies/169/extended", "/artwork/types"):
            with tempfile.TemporaryDirectory() as folder, self.assertRaises(RuntimeError):
                try:
                    self.build(FakeClient(broken=(broken,)), Path(folder))
                finally:
                    self.assertFalse((Path(folder) / "out/catalog.json.gz").exists())

    def test_index_is_in_popularity_order_without_titles_that_have_no_poster(self):
        with ThreadPoolExecutor(2) as pool:
            index = tvdb.fetch_index(FakeClient(), "M", pool)
        self.assertEqual([row["id"] for row in tvdb.most_popular(index, 10, TODAY)], [169, 6])

    def test_similar_titles_share_tags_or_leads_and_genres(self):
        def title(tags, cast, genres):
            return {"tags": tags, "ca": cast, "genres": genres}
        similar = tvdb.similar_titles({
            1: title(["superhero"], ["Ann"], ["action"]), 2: title(["superhero"], ["Ann"], ["action"]), 3: title(["superhero"], [], ["action", "comedy"]),
            4: title(["superhero"], [], ["documentary"]), 5: title(["courtroom"], ["Bo"], ["action"]),
        })
        self.assertEqual((similar[1], similar[5]), ([2, 3], []))

    def test_new_releases_move_up_the_popularity_order(self):
        old = [{"id": n, "score": 1000 - n, "y": "2010"} for n in range(1, 101)]
        new = [{"id": 200 + n, "score": 10 - n, "y": "2026"} for n in range(1, 4)]
        order = [row["id"] for row in tvdb.most_popular(old + new, 60, TODAY)]
        self.assertEqual((len(order), [order.index(n) + 1 for n in (201, 202, 203)]), (60, [16, 32, 48]))

    def test_key_comes_from_a_dotenv_file_by_name(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch.dict("os.environ", {}, clear=True):
            env = Path(folder) / ".env"
            env.write_text("TMDB_API_KEY=one\nTVDB_API_KEY='two'\n", encoding="utf-8")
            self.assertEqual(load_api_key("TVDB_API_KEY", env), "two")


class TagTests(unittest.TestCase):
    def test_selects_rarest_useful_tags_and_skips_noise_singletons_and_common_ones(self):
        items = [{"t": "M", "id": i, "rec": []} for i in range(1, 7)]
        raw = {
            ("M", 1): [
                "heist", "time travel", "small town", "espionage", "courtroom", "outer space",
                "only one title", "based on a book", "critically acclaimed", "drama", "too common", "x",
            ],
            ("M", 2): ["heist", "time travel", "small town", "espionage", "courtroom", "outer space", "too common"],
            ("M", 3): ["time travel", "small town", "espionage", "courtroom", "outer space", "too common"],
            ("M", 4): ["small town", "espionage", "courtroom", "outer space", "too common"],
            ("M", 5): ["espionage", "courtroom", "outer space", "too common"],
            ("M", 6): ["too common"],
        }
        # Set max_titles=5 so "too common" (6 titles) is dropped while the others stay.
        tag_list = tvdb.attach_tags(items, raw, max_per_title=5, min_titles=2, max_titles=5)
        self.assertNotIn("only one title", tag_list)
        self.assertNotIn("based on a book", tag_list)
        self.assertNotIn("critically acclaimed", tag_list)
        self.assertNotIn("drama", tag_list)
        self.assertNotIn("too common", tag_list)
        self.assertNotIn("x", tag_list)
        # Item 1 had 6 eligible tags; it keeps the 5 rarest (dropping "outer space", count=5).
        picked_1 = {tag_list[i] for i in items[0]["tg"]}
        self.assertEqual(picked_1, {"heist", "time travel", "small town", "espionage", "courtroom"})
        self.assertEqual(len(items[0]["tg"]), 5)
        # Item 6 had only the too-common tag, so `tg` is omitted.
        self.assertNotIn("tg", items[5])
        # Every index points to a valid entry in the shared list.
        for row in items:
            for idx in row.get("tg", []):
                self.assertIn(idx, range(len(tag_list)))

    def test_rec_list_is_unchanged_when_tags_are_attached(self):
        def facts(tvdb_id, tmdb, title, tags, lists=()):
            return tvdb.trim_record("M", movie(
                id=tvdb_id, name=title, translations={},
                tagOptions=[{"name": t} for t in tags],
                lists=[{"id": x, "isOfficial": True} for x in lists],
                remoteIds=[{"id": tmdb, "sourceName": "TheMovieDB.com"}],
            ), TYPES)

        source = [
            facts(1, "1", "One", ["heist", "time travel"], lists=[99]),
            facts(2, "2", "Two", ["heist", "time travel"]),
            facts(3, "3", "Three", ["heist"]),
            facts(4, "4", "Four", ["time travel"], lists=[99]),
        ]
        before = tvdb.assemble("M", source, TODAY)
        expected_recs = {row["id"]: list(row["rec"]) for row in before}
        after = tvdb.assemble("M", source, TODAY)
        raw_tags = {("M", int(f["tmdb"])): f["tags"] for f in source}
        tag_list = tvdb.attach_tags(after, raw_tags)
        self.assertTrue(tag_list)
        self.assertEqual({row["id"]: row["rec"] for row in after}, expected_recs)

    def test_tags_appear_before_items_and_preserve_additive_format(self):
        items = [{"id": 1, "t": "M", "ti": "A", "nt": "a", "rd": "2020-01-01", "ld": "2020-01-01",
                  "y": 2020, "rt": 90, "p": 10.0, "va": 0, "vc": 100, "g": [18], "pm": 0, "mm": 0,
                  "c": "", "pp": "p", "bp": "", "ov": "", "ca": "", "im": "", "rec": [2]},
                 {"id": 2, "t": "M", "ti": "B", "nt": "b", "rd": "2020-01-01", "ld": "2020-01-01",
                  "y": 2020, "rt": 90, "p": 9.0, "va": 0, "vc": 90, "g": [18], "pm": 0, "mm": 0,
                  "c": "", "pp": "p", "bp": "", "ov": "", "ca": "", "im": "", "rec": [1]}]
        raw = {("M", 1): ["heist", "small town"], ("M", 2): ["heist", "small town"]}
        tag_list = tvdb.attach_tags(items, raw)
        with tempfile.TemporaryDirectory() as folder:
            out = Path(folder) / "catalog.json.gz"
            manifest = tvdb.write_snapshot_artifacts(items=items, out_path=out, mode="quick", tags=tag_list)
            raw_json = gzip.decompress(out.read_bytes()).decode("utf-8")
            self.assertLess(raw_json.index('"tags"'), raw_json.index('"items"'))
            payload = json.loads(raw_json)
            self.assertEqual(payload["version"], 1)
            self.assertEqual(payload["count"], 2)
            self.assertEqual(payload["tags"], tag_list)
            self.assertEqual(manifest["count"], 2)
            # Without tags (TMDB path), the `tags` key is omitted entirely.
            out_plain = Path(folder) / "plain.json.gz"
            tvdb.write_snapshot_artifacts(items=items, out_path=out_plain, mode="quick")
            self.assertNotIn('"tags"', gzip.decompress(out_plain.read_bytes()).decode("utf-8"))

    def test_compressed_tag_overhead_stays_under_one_mb_on_full_scale(self):
        # 19,000 titles, 5 tags each from a 2,500-tag shared list (realistic full TheTVDB scale).
        tag_pool = [f"theme word {i}" for i in range(2500)]
        base_items = [
            {"id": i, "t": "M" if i <= 12000 else "S", "ti": f"Title {i}", "nt": f"title {i}",
             "rd": "2020-01-01", "ld": "2020-01-01", "y": 2020, "rt": 100, "p": float(20000 - i),
             "va": 0, "vc": 500, "g": [18, 53], "pm": 0, "mm": 0, "c": "PG-13",
             "pp": f"https://artworks.thetvdb.com/banners/posters/{i}.jpg",
             "bp": f"https://artworks.thetvdb.com/banners/bg/{i}.jpg",
             "ov": "A story about people.", "ca": "Actor One, Actor Two", "im": f"tt{i:07d}",
             "rec": [i + 1, i + 2]}
            for i in range(1, 19001)
        ]
        tagged_items = [dict(item) for item in base_items]
        raw = {
            (item["t"], item["id"]): [tag_pool[(item["id"] * 37 + k * 53) % len(tag_pool)] for k in range(5)]
            for item in tagged_items
        }
        tag_list = tvdb.attach_tags(tagged_items, raw)
        with tempfile.TemporaryDirectory() as folder:
            before = Path(folder) / "before.json.gz"
            after = Path(folder) / "after.json.gz"
            tvdb.write_snapshot_artifacts(items=base_items, out_path=before, mode="full")
            tvdb.write_snapshot_artifacts(items=tagged_items, out_path=after, mode="full", tags=tag_list)
            added = after.stat().st_size - before.stat().st_size
            self.assertLess(added, 1_000_000, f"tag overhead {added} bytes exceeds 1 MB")


if __name__ == "__main__":
    unittest.main()
