"""Unit tests for the extras and next-episodes builders."""
from __future__ import annotations

from datetime import date, datetime, timezone
import gzip
import json
from pathlib import Path
import tempfile
import unittest
from unittest import mock

import build_episodes
import build_tvdb_snapshot as tvdb
import tvdb_extras as extras
from test_tvdb_snapshot import ART, TODAY, TYPES, FakeClient, movie, series


def actor(person, name, **changes):
    return {"peopleType": "Actor", "peopleId": person, "personName": name, "name": f"as {name}",
            "personImgURL": f"{ART}person/{person}.jpg", **changes}


def facts(media_type="M", **changes):
    record = movie(**changes) if media_type == "M" else series(**changes)
    return tvdb.trim_record(media_type, record, TYPES)


def future(tvdb_id=1, title="Big Film", released="2027-06-01", media_type="M", **changes):
    """A title that isn't out, with everything a coming soon card needs."""
    common = {
        "id": tvdb_id, "name": title, "remoteIds": [], "lists": [], "score": 10, "image": ART + "posters/p.jpg", "year": released[:4],
        "artworks": [{"type": 15 if media_type == "M" else 3, "image": ART + "bg.jpg"}],
        "translations": {
            "nameTranslations": [{"language": "eng", "name": title}], "overviewTranslations": [{"language": "eng", "overview": "Soon."}],
        },
    }
    if media_type == "M":
        common.update(first_release={"date": released}, runtime=0, companies={"studio": [{"name": "Marvel Studios"}]}, genres=[{"name": "Action"}])
    else:
        common.update(firstAired=released, originalNetwork={"name": "Netflix"}, companies=[], score=900)
    return facts(media_type, **{**common, **changes})


def trailer(url, name="Trailer", language="eng"):
    return {"url": url, "name": name, "language": language}


class RecordTests(unittest.TestCase):
    def test_trailer_is_youtube_english_and_a_trailer_before_a_teaser(self):
        rows = [
            trailer("https://vimeo.com/1"), trailer("https://www.youtube.com/watch?v=frenchfrenc", language="fra"),
            trailer("https://youtu.be/teasertease", "Official Teaser"), trailer("https://youtu.be/clipclipcli", "Clip"),
            trailer("https://www.youtube.com/watch?v=trailertrai&t=2"), trailer("https://www.youtube.com/watch?v=dubdubdubdu", "Trailer Deutsch"),
        ]
        self.assertEqual(facts(trailers=rows)["tr"], "trailertrai")
        self.assertEqual(facts(trailers=rows[:4])["tr"], "teasertease")
        self.assertEqual(facts(originalLanguage="jpn", trailers=[trailer("https://youtu.be/originaljpn", language="jpn")])["tr"], "originaljpn")
        self.assertEqual(facts(trailers=rows[:2])["tr"], "")

    def test_people_keep_billing_order_once_each_with_small_photo_paths(self):
        cast = [actor(2, "Second", sort=2), actor(1, "First", sort=1), actor(1, "First", sort=3), actor(3, "No Photo", sort=4, personImgURL=None)]
        crew = [{"peopleType": "Director", "peopleId": 9, "personName": "Director"}]
        trimmed = facts(characters=cast + crew + [actor(n, f"Extra {n}", sort=n) for n in range(20, 40)])
        self.assertEqual(trimmed["cast"][0], [1, "First", "/banners/person/1.jpg", "as First"])
        self.assertEqual([row[0] for row in trimmed["cast"][:3]], [1, 2, 3])
        self.assertEqual((len(trimmed["cast"]), trimmed["cast"][2][2], trimmed["di"], trimmed["cr"]), (tvdb.CAST_PEOPLE, "", [[9, "Director", "", ""]], []))


class SoonTests(unittest.TestCase):
    def names(self, *coming, listed=None):
        rows = [(("S" if "firstAired" in row else "M"), row) for row in coming]
        return [row[1]["ti"] for row in extras.upcoming(rows, listed or {}, TODAY)]

    def test_takes_big_titles_with_a_date_ahead(self):
        big = future()
        self.assertEqual(self.names(big), ["Big Film"])
        self.assertEqual([row[1]["ti"] for row in extras.upcoming([("S", future(media_type="S", title="Big Show"))], {}, TODAY)], ["Big Show"])
        for changes in (
            {"released": TODAY.isoformat()}, {"released": "2028-09-01"}, {"released": "2027-01-01"}, {"released": ""},
            {"genres": [{"name": "Documentary"}]}, {"runtime": 20}, {"artworks": []}, {"image": ""},
            {"companies": {"studio": [{"name": "Somebody's Basement"}]}},
            {"translations": {"nameTranslations": [{"language": "eng", "name": "Big Film"}]}},
            {"translations": {"overviewTranslations": [{"language": "eng", "overview": "Soon."}]}, "originalLanguage": "tel"},
        ):
            with self.subTest(changes=changes):
                self.assertEqual(self.names(future(**changes)), [])

    def test_only_a_really_big_title_may_lack_a_wide_picture(self):
        stars = [actor(n, f"Star {n}") for n in (1, 2, 3)]
        listed = {("M", n): facts(id=n, name=f"Hit {n}", translations={}, characters=stars) for n in range(3)}
        self.assertEqual(self.names(future(artworks=[]), listed=listed), [])
        self.assertEqual(self.names(future(artworks=[], characters=stars), listed=listed), ["Big Film"])

    def test_a_sequel_or_a_cast_the_catalogue_knows_counts(self):
        unknown = {"companies": {"studio": [{"name": "Independent"}]}}
        stars = [actor(n, f"Star {n}") for n in (1, 2, 3)]
        listed = {("M", n): facts(id=n, name=f"Hit {n}", translations={}, characters=stars, lists=[{"id": 5, "isOfficial": True}]) for n in range(3)}
        self.assertEqual(self.names(future(characters=stars, **unknown), listed=listed), ["Big Film"])
        self.assertEqual(self.names(future(characters=stars[:1], lists=[{"id": 5, "isOfficial": True}], **unknown), listed=listed), ["Big Film"])
        self.assertEqual(self.names(future(**unknown), listed=listed), [])
        fame = extras.Fame({("M", 1): facts(name="Shrek", translations={}), ("S", 2): facts("S", name="You", translations={})})
        self.assertTrue(fame.follows("M", future(title="Shrek 5")))
        self.assertFalse(fame.follows("M", future(title="You Deserve Each Other")))

    def test_candidates_are_recent_films_and_series_still_to_air(self):
        index = [{"id": 1, "y": "2026", "first": "2026-01-01"}, {"id": 2, "y": "2027", "first": "2027-01-01"}, {"id": 3, "y": "2010", "first": ""}]
        self.assertEqual([row["id"] for row in extras.candidates("M", index, TODAY)], [1, 2])
        self.assertEqual([row["id"] for row in extras.candidates("S", index, TODAY)], [2])


def wikidata_row(tvdb_id, qid, name):
    return {"tvdb": {"value": str(tvdb_id)}, "creator": {"value": f"http://www.wikidata.org/entity/Q{qid}"}, "name": {"value": name}}


class CreatorTests(unittest.TestCase):
    def test_matches_by_name_in_the_show_and_merges_the_person_across_shows(self):
        first = facts("S", id=1, characters=[actor(50, "Vince Gilligan")])
        second = facts("S", id=2, characters=[])
        rows = [wikidata_row(1, 7, "Vince Gilligan"), wikidata_row(2, 7, "Vince Gilligan"), wikidata_row(2, 8, "Someone New")]
        found = extras.creators([first, second], lambda url, accept: {"results": {"bindings": rows}})
        known = [50, "Vince Gilligan", "/banners/person/50.jpg", ""]
        self.assertEqual(found, {1: [known], 2: [known, [-8, "Someone New", "", ""]]})

    def test_an_outage_means_no_creators(self):
        def down(url, accept):
            raise OSError("down")
        self.assertEqual(extras.creators([facts("S")], down), {})


class FileTests(unittest.TestCase):
    def test_holds_catalogue_titles_and_drops_one_off_people_without_a_photo(self):
        cast = [actor(1, "Pictured"), actor(2, "Unpictured", personImgURL=None), actor(3, "In Both", personImgURL=None)]
        crew = [{"peopleType": "Director", "peopleId": 4, "personName": "Director"}]
        listed = {
            ("M", 603): facts(characters=cast + crew, trailers=[trailer("https://youtu.be/trailertrai")]),
            ("M", 700): facts(characters=cast[2:]),
            ("M", 701): facts(characters=[]),
        }
        items = [{"id": key[1], "t": key[0]} for key in listed]
        payload = extras.build(items, listed, [("M", future(characters=cast[:1]))], TODAY, {}, tvdb.describe)
        self.assertEqual([row[0] for row in payload["people"]], [1, 3, 4])
        self.assertEqual(payload["titles"], [
            {"id": 603, "t": "M", "tr": "trailertrai", "ca": [[1, "as Pictured"], [3, "as In Both"]], "di": [4]},
            {"id": 700, "t": "M", "ca": [[3, "as In Both"]]},
        ])
        soon = payload["soon"][0]
        self.assertEqual((soon["id"], soon["rd"], soon["y"], soon["co"], soon["g"]), (tvdb.TVDB_ID_BASE + 1, "2027-06-01", 2027, "Marvel Studios", [28]))
        self.assertEqual(soon["ca"], [[1, "as Pictured"]])
        self.assertGreater(soon["score"], 0)

    def test_the_build_writes_extras_and_series_ids_and_their_failure_keeps_the_catalogue(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(tvdb.TvdbClient, "login", return_value=FakeClient()), \
                mock.patch.dict("os.environ", {"TVDB_API_KEY": "test"}), mock.patch.object(extras.build_ratings, "fetch_json", side_effect=OSError):
            root = Path(folder)

            def build():
                tvdb.build("quick", root / "catalog.json.gz", 2, None, False, root / "extras.json.gz", root / "ids.json")

            with mock.patch.object(extras, "MIN_CAST_SHARE", 0):
                build()
            payload = json.loads(gzip.decompress((root / "extras.json.gz").read_bytes()))
            self.assertEqual((payload["v"], payload["soon"]), (1, []))
            self.assertEqual(json.loads((root / "ids.json").read_text()), {"series": [[1396, 81189, ""]]})
            (root / "extras.json.gz").unlink()
            with mock.patch.object(extras, "build", side_effect=KeyError("shape")):
                build()
            self.assertTrue((root / "catalog.json.gz").is_file())
            self.assertFalse((root / "extras.json.gz").exists())

    def test_a_title_added_from_the_streaming_data_does_not_stop_the_extras(self):
        class WithAddedTitle(FakeClient):
            def get_json(self, path, params=None):
                if path == "/search/remoteid/tt0133093":
                    return {"data": [{"movie": {"id": 777}}]}
                if path == "/movies/777/extended":
                    return {"data": {
                        "id": 777, "name": "Added Film", "image": "https://artworks.thetvdb.com/p.jpg", "year": "1999",
                        "first_release": {"date": "1999-03-31"},
                        "remoteIds": [{"id": "99603", "sourceName": "TheMovieDB.com"}],
                    }}
                return super().get_json(path, params)

        entry = {"im": "tt0133093", "t": "M", "services": {}}
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(tvdb.TvdbClient, "login", return_value=WithAddedTitle()), \
                mock.patch.dict("os.environ", {"TVDB_API_KEY": "test", "MOTN_API_KEY": ""}), \
                mock.patch.object(extras.build_ratings, "fetch_json", side_effect=OSError), \
                mock.patch.object(extras, "MIN_CAST_SHARE", 0), \
                mock.patch.object(tvdb.motn_availability, "apply_to_items", return_value={"missing_entries": [entry]}), \
                mock.patch.object(tvdb.motn_availability, "log_summary"):
            root = Path(folder)
            tvdb.build(
                "quick", root / "catalog.json.gz", 2, None, False, root / "extras.json.gz", root / "ids.json",
                motn_cache_path=root / "motn.json",
            )
            catalog = gzip.decompress((root / "catalog.json.gz").read_bytes()).decode()
            self.assertIn("Added Film", catalog)
            self.assertTrue((root / "extras.json.gz").is_file())


class EpisodeTests(unittest.TestCase):
    NOW = datetime(2026, 12, 24, 9, tzinfo=timezone.utc)

    def episode(self, airdate, number=1, tvdb_id=81189, imdb=None, airtime="20:00", season=2, name="Next"):
        return {"season": season, "number": number, "airdate": airdate, "airtime": airtime, "airstamp": f"{airdate}T20:00:00+00:00",
                "name": name, "_embedded": {"show": {"externals": {"thetvdb": tvdb_id, "imdb": imdb}}}}

    def test_each_series_gets_its_earliest_episode_still_ahead(self):
        series_ids = [[10, 81189, "tt1"], [20, 5, "tt2"]]
        shows = build_episodes.next_episodes([
            self.episode("2026-12-23"), self.episode("2027-01-08", number=2), self.episode("2027-01-01"),
            self.episode("2026-12-24", number=None), self.episode("2026-12-24", tvdb_id=999),
            self.episode("2026-12-24", tvdb_id=None, imdb="tt2", airtime="", name="TBA"),
        ], series_ids, self.NOW)
        stamp = int(datetime(2027, 1, 1, 20, tzinfo=timezone.utc).timestamp())
        self.assertEqual(shows, [[10, 2, 1, "2027-01-01", stamp, "Next"], [20, 2, 1, "2026-12-24", 0, ""]])

    def test_too_few_shows_writes_nothing(self):
        with tempfile.TemporaryDirectory() as folder, mock.patch.object(build_episodes, "fetch_json", return_value=[]):
            ids, out = Path(folder) / "ids.json", Path(folder) / "episodes.json.gz"
            ids.write_text('{"series":[]}')
            self.assertEqual(build_episodes.main(["--ids", str(ids), "--out", str(out)]), 1)
            self.assertFalse(out.exists())


if __name__ == "__main__":
    unittest.main()
