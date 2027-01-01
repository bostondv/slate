"""Unit tests for Movie of the Night availability sync, caching, budget, and catalogue merging.

All responses are faked in memory; no test calls the live API.
"""
from __future__ import annotations

from datetime import date
import io
from pathlib import Path
import tempfile
import unittest
from unittest import mock
import urllib.error

import build_tvdb_snapshot as tvdb
import motn_availability as motn
from build_snapshot import ProviderBits

NOW = 1_767_225_600  # 2026-01-01T00:00:00Z (UTC)
TODAY = date(2026, 1, 1)


class FakeMotnClient:
    """Scripted stand-in for MotnClient."""

    def __init__(self, handler, quota_headers=None):
        self._handler = handler
        self.calls = []
        self.requests_made = 0
        self.errors = 0
        self.last_quota_headers = dict(quota_headers or {"x-ratelimit-requests-remaining": "899"})

    def get_json(self, path, params=None):
        self.calls.append((path, dict(params or {})))
        self.requests_made += 1
        result = self._handler(path, params or {})
        if isinstance(result, Exception):
            self.errors += 1
            raise result
        return result


def _show(imdb_id, tmdb_id, title, show_type="movie", options=None):
    return {
        "id": tmdb_id,
        "imdbId": imdb_id,
        "tmdbId": tmdb_id,
        "title": title,
        "showType": show_type,
        "streamingOptions": {"us": options if options is not None else []},
    }


def _finish(cache, service, pass_number):
    for kind in ("movie", "series"):
        cache["backfill"][f"{service}.{kind}.{pass_number}"] = {"cursor": "", "done": True, "pages": 1}


class MotnCacheAndMatchingTests(unittest.TestCase):
    def test_cache_round_trip_and_month_rollover(self):
        with tempfile.TemporaryDirectory() as folder:
            path = Path(folder) / "motn-cache.json.gz"
            cache = motn.empty_cache(NOW)
            cache["requests_used"] = 42
            cache["last_quota_headers"] = {"x-ratelimit-requests-remaining": "858"}
            motn.record_availability(
                cache, service="netflix.subscription", imdb_id="tt0133093",
                media_type="M", tmdb_id="movie/603", title="The Matrix", added_ts=NOW - 100,
            )
            motn.save_cache(path, cache)
            raw = path.read_bytes()
            self.assertNotIn(b"MOTN_API_KEY", raw)

            loaded = motn.load_cache(path, now_ts=NOW)
            self.assertEqual(loaded["requests_used"], 42)
            self.assertEqual(loaded["billing_month"], "2026-01")
            self.assertEqual(motn.active_mask(loaded["entries"]["im:tt0133093"]), ProviderBits.NETFLIX)

            rolled = motn.load_cache(path, now_ts=NOW + 40 * 86400)
            self.assertEqual(rolled["billing_month"], "2026-02")
            self.assertEqual(rolled["requests_used"], 0)
            self.assertIn("im:tt0133093", rolled["entries"])

    def test_skips_rent_buy_addon_and_unknown_services(self):
        cache = motn.empty_cache(NOW)
        show = _show(
            "tt1234567", "movie/123", "Example",
            options=[
                {"type": "rent", "service": {"id": "prime"}, "availableSince": NOW},
                {"type": "buy", "service": {"id": "apple"}, "availableSince": NOW},
                {"type": "addon", "service": {"id": "paramount"}, "availableSince": NOW},
                {"type": "subscription", "service": {"id": "unknownsvc"}, "availableSince": NOW},
                {"type": "free", "service": {"id": "peacock"}, "availableSince": NOW},
                {"type": "subscription", "service": {"id": "netflix"}, "availableSince": NOW},
            ],
        )
        updated = motn._record_show_options(cache, show, NOW)
        self.assertEqual(updated, 2)
        mask = motn.active_mask(cache["entries"]["im:tt1234567"])
        self.assertEqual(mask, ProviderBits.PEACOCK | ProviderBits.NETFLIX)

    def test_match_by_imdb_then_tmdb_and_union_vs_replace(self):
        cache = motn.empty_cache(NOW)
        # Active on Netflix, matched by IMDb id
        motn.record_availability(
            cache, service="netflix", imdb_id="tt0000001", media_type="M", tmdb_id="movie/999",
            title="By IMDb", added_ts=NOW - 50,
        )
        # Active on Hulu, matched only by TMDB id
        motn.record_availability(
            cache, service="hulu", imdb_id="", media_type="M", tmdb_id="movie/200",
            title="By TMDB", added_ts=NOW - 50,
        )
        # Active on Netflix, missing from catalogue
        motn.record_availability(
            cache, service="netflix", imdb_id="tt0000003", media_type="M", tmdb_id="movie/300",
            title="Missing", added_ts=NOW - 50,
        )

        items = [
            {"id": 100, "t": "M", "im": "tt0000001", "pm": ProviderBits.HBO_MAX},
            {"id": 200, "t": "M", "im": "", "pm": ProviderBits.NETFLIX},
            {"id": 400, "t": "M", "im": "tt0000004", "pm": ProviderBits.NETFLIX | ProviderBits.APPLE_TV},
        ]

        # Backfill not done: union with studio/network bits (item 400 keeps Netflix).
        stats = motn.apply_to_items(items, cache)
        self.assertEqual(stats["matched"], 2)
        self.assertEqual(items[0]["pm"], ProviderBits.HBO_MAX | ProviderBits.NETFLIX)
        self.assertEqual(items[1]["pm"], ProviderBits.NETFLIX | ProviderBits.HULU)
        self.assertEqual(items[2]["pm"], ProviderBits.NETFLIX | ProviderBits.APPLE_TV)
        self.assertEqual([e["im"] for e in stats["missing_entries"]], ["tt0000003"])

        # Pass 1 done: availability decides Netflix from 2024 on only.
        items[2]["y"] = 2024
        _finish(cache, "netflix", 1)
        recent = [dict(item) for item in items]
        motn.apply_to_items(recent, cache)
        self.assertEqual(recent[1]["pm"], ProviderBits.NETFLIX | ProviderBits.HULU)
        self.assertEqual(recent[2]["pm"], ProviderBits.APPLE_TV)

        # Pass 2 done too: availability decides Netflix for older titles as well.
        _finish(cache, "netflix", 2)
        stats2 = motn.apply_to_items(items, cache)
        self.assertEqual(items[0]["pm"], ProviderBits.HBO_MAX | ProviderBits.NETFLIX)
        self.assertEqual(items[1]["pm"], ProviderBits.HULU)
        self.assertEqual(items[2]["pm"], ProviderBits.APPLE_TV)
        self.assertEqual(stats2["removed_bits"], 2)

    def test_removal_and_readd(self):
        cache = motn.empty_cache(NOW)
        motn.record_availability(
            cache, service="netflix", imdb_id="tt0000010", media_type="M", tmdb_id="10", added_ts=100,
        )
        entry = cache["entries"]["im:tt0000010"]
        self.assertEqual(motn.active_mask(entry), ProviderBits.NETFLIX)

        motn.record_availability(
            cache, service="netflix", imdb_id="tt0000010", media_type="M", tmdb_id="10", removed_ts=200,
        )
        self.assertEqual(motn.active_mask(entry), 0)

        motn.record_availability(
            cache, service="netflix", imdb_id="tt0000010", media_type="M", tmdb_id="10", added_ts=300,
        )
        self.assertEqual(motn.active_mask(entry), ProviderBits.NETFLIX)
        self.assertEqual(entry["services"]["netflix"]["removed"], 0)


class MotnSyncTests(unittest.TestCase):
    def test_changes_first_run_uses_30_days_pages_and_handles_removed(self):
        cache = motn.empty_cache(NOW)

        def handler(path, params):
            self.assertEqual(path, "/changes")
            if params["change_type"] == "new":
                if "cursor" not in params:
                    self.assertEqual(params["from"], NOW - 30 * 86400)
                    return {
                        "changes": [{"showId": "s1", "service": "netflix", "streamingOptionType": "subscription", "timestamp": NOW - 10}],
                        "shows": {"s1": _show("tt0000001", "movie/1", "Added One")},
                        "hasMore": True,
                        "nextCursor": "c1",
                    }
                self.assertEqual(params["cursor"], "c1")
                return {
                    "changes": [{"showId": "s2", "service": "hbo", "streamingOptionType": "subscription", "timestamp": NOW - 5}],
                    "shows": {"s2": _show("tt0000002", "movie/2", "Added Two")},
                    "hasMore": False,
                }
            # removed phase
            return {
                "changes": [{"showId": "s1", "service": "netflix", "streamingOptionType": "subscription", "timestamp": NOW - 1}],
                "shows": {"s1": _show("tt0000001", "movie/1", "Added One")},
                "hasMore": False,
            }

        client = FakeMotnClient(handler)
        report = motn.sync(client, cache, now_ts=NOW, budget_limit=900, backfill_pages=0)
        self.assertEqual(report["requests_this_run"], 3)
        self.assertEqual(report["requests_used_month"], 3)
        self.assertTrue(report["changes"]["done"])
        self.assertEqual(cache["changes_since"], NOW)
        self.assertEqual(motn.active_mask(cache["entries"]["im:tt0000001"]), 0)
        self.assertEqual(motn.active_mask(cache["entries"]["im:tt0000002"]), ProviderBits.HBO_MAX)
        self.assertEqual(report["quota_headers"]["x-ratelimit-requests-remaining"], "899")

    def test_backfill_pass_order_and_resume(self):
        cache = motn.empty_cache(NOW)
        seen = []

        def handler(path, params):
            if path == "/changes":
                return {"changes": [], "shows": {}, "hasMore": False}
            self.assertEqual(path, "/shows/search/filters")
            self.assertEqual((params["order_by"], params["order_direction"]), ("release_date", "desc"))
            number = 1 if params.get("year_min") == 2024 else 2
            if number == 2:
                self.assertEqual(params["year_max"], 2023)
            svc = params["catalogs"].split(".")[0]
            seen.append((number, svc, params["show_type"], params.get("cursor", "")))
            first_netflix_movie = (number, svc, params["show_type"]) == (1, "netflix", "movie")
            if first_netflix_movie and "cursor" not in params:
                return {"shows": [], "hasMore": True, "nextCursor": "p2"}
            return {"shows": [], "hasMore": False}

        client = FakeMotnClient(handler)
        motn.sync(client, cache, now_ts=NOW, backfill_pages=1)
        self.assertEqual(cache["backfill"]["netflix.movie.1"]["cursor"], "p2")
        report = motn.sync(client, cache, now_ts=NOW + 10)

        services = [svc for svc, _ in motn.BACKFILL_SERVICES]
        expected = [(n, svc, kind, "") for n in (1, 2) for svc in services for kind in ("movie", "series")]
        expected.insert(1, (1, "netflix", "movie", "p2"))
        self.assertEqual(seen, expected)
        self.assertEqual(report["pass1_done"], services)
        self.assertEqual(report["pass2_done"], services)

        seen.clear()
        motn.sync(client, cache, now_ts=NOW + 20)
        self.assertEqual(seen, [])

    def test_backfill_uses_quota_headers_and_keeps_changes_reserve(self):
        reset_at = NOW + 10 * 86400
        cache = motn.empty_cache(NOW)
        cache["changes_since"] = NOW - 86400
        client = None

        def handler(path, params):
            # The server counts more than this cache knows about.
            used = 500 if not client.calls[:-1] else int(client.last_quota_headers["x-quota-used"]) + 1
            client.last_quota_headers = {
                "x-quota-used": str(used), "x-quota-granted": "600", "x-quota-reset": str(reset_at),
            }
            if path == "/changes":
                return {"changes": [], "hasMore": False}
            return {"shows": [], "hasMore": True, "nextCursor": f"c{used}"}

        client = FakeMotnClient(handler)
        report = motn.sync(client, cache, now_ts=NOW, budget_limit=900)
        # 9 daily runs left, 2 changes requests each; the granted 600 is below the 900 cap.
        self.assertEqual(report["reserved_for_changes"], 18)
        self.assertEqual(report["requests_used_month"], 600 - 18)
        self.assertEqual(report["requests_this_run"], 2 + (582 - 501))
        self.assertTrue(report["backfill"]["budget_exhausted"])

        # A new calendar month before the reset does not clear the count; the reset does.
        motn._roll_month(cache, reset_at - 1)
        self.assertEqual(cache["requests_used"], 582)
        motn._roll_month(cache, reset_at)
        self.assertEqual(cache["requests_used"], 0)

    def test_parse_reset_formats(self):
        later = NOW + 3600
        for value in (str(later), str(later * 1000), "3600", "2026-01-01T01:00:00Z", "Thu, 01 Jan 2026 01:00:00 GMT"):
            self.assertEqual(motn._parse_reset(value, NOW), later, value)
        self.assertEqual(motn._parse_reset("soon", NOW), 0)

    def test_budget_limit_stops_before_backfill_and_preserves_cursor(self):
        cache = motn.empty_cache(NOW)
        cache["requests_used"] = 899

        def handler(path, params):
            self.assertEqual(path, "/changes")
            return {
                "changes": [{"showId": "s1", "service": "netflix", "streamingOptionType": "subscription", "timestamp": NOW - 5}],
                "shows": {"s1": _show("tt0000099", "movie/99", "Budget Hit")},
                "hasMore": True,
                "nextCursor": "resume-here",
            }

        client = FakeMotnClient(handler)
        report = motn.sync(client, cache, now_ts=NOW, budget_limit=900, backfill_pages=5)
        self.assertEqual(report["requests_this_run"], 1)
        self.assertEqual(report["requests_used_month"], 900)
        self.assertTrue(report["changes"]["budget_exhausted"])
        self.assertFalse(report["changes"]["done"])
        self.assertEqual(cache["changes_cursor"], "resume-here")
        self.assertEqual(report["backfill"]["pages"], 0)

    def test_api_error_is_non_fatal_and_keeps_progress(self):
        cache = motn.empty_cache(NOW)
        calls = {"n": 0}

        def handler(path, params):
            calls["n"] += 1
            if calls["n"] == 1:
                return {
                    "changes": [{"showId": "s1", "service": "netflix", "streamingOptionType": "subscription", "timestamp": NOW - 5}],
                    "shows": {"s1": _show("tt0000055", "movie/55", "Saved Before Error")},
                    "hasMore": True,
                    "nextCursor": "after-p1",
                }
            return motn.MotnError("HTTP 503 on /changes")

        client = FakeMotnClient(handler)
        report = motn.sync(client, cache, now_ts=NOW, budget_limit=900, backfill_pages=5)
        self.assertFalse(report["changes"]["done"])
        self.assertIn("HTTP 503", report["changes"]["error"])
        self.assertEqual(cache["changes_cursor"], "after-p1")
        self.assertIn("im:tt0000055", cache["entries"])
        self.assertEqual(report["backfill"]["pages"], 0)


class MotnRequestTests(unittest.TestCase):
    def test_changes_start_inside_the_apis_31_day_limit(self):
        asked = []

        class Client:
            requests_made = errors = 0
            last_quota_headers: dict = {}

            def get_json(self, path, params=None):
                asked.append(params)
                return {"changes": [], "shows": {}, "hasMore": False}

        now = 1_800_000_000
        motn.sync_changes(Client(), motn.load_cache(None), now_ts=now)
        # A later page is asked for after now, so a start at the limit itself would have fallen outside it
        self.assertGreaterEqual(asked[0]["from"], now - 30 * 86400)

    def test_a_refused_request_says_why(self):
        refusal = urllib.error.HTTPError("https://x", 400, "Bad Request", None, io.BytesIO(b'{"message":"from is too old"}'))
        with mock.patch.object(motn.urllib.request, "urlopen", side_effect=refusal):
            with self.assertRaisesRegex(motn.MotnError, "HTTP 400 on /changes: .*from is too old"):
                motn.MotnClient("key").get_json("/changes")


class MissingTitleFetchTests(unittest.TestCase):
    def test_adds_missing_service_title_from_tvdb(self):
        class FakeTvdb:
            def get_json(self, path, params=None):
                if path == "/search/remoteid/tt0133093":
                    return {"data": [{"movie": {"id": 169}}]}
                if path == "/movies/169/extended":
                    return {
                        "data": {
                            "id": 169, "name": "The Matrix", "image": "https://artworks.thetvdb.com/p.jpg",
                            "score": 5, "runtime": 136, "year": "1999", "status": {"name": "Released"},
                            "first_release": {"date": "1999-03-31"}, "genres": [{"name": "Action"}],
                            "artworks": [], "translations": {}, "contentRatings": [], "characters": [],
                            "companies": {"studio": [{"name": "HBO"}]},
                            "remoteIds": [{"id": "tt0133093", "sourceName": "IMDB"}, {"id": "603", "sourceName": "TheMovieDB.com"}],
                            "tagOptions": [], "lists": [],
                        }
                    }
                return None

        entry = {
            "im": "tt0133093", "tm": "603", "t": "M", "ti": "The Matrix",
            "services": {"netflix": {"added": NOW, "removed": 0}},
        }
        types = {"Mposter": [14], "Mbackground": [15], "Sposter": [2], "Sbackground": [3]}
        existing = set()
        added = motn.fetch_missing_from_tvdb(
            FakeTvdb(), [entry], types, tvdb.trim_record, tvdb.build_item, TODAY, existing,
            max_adds=10, done_mask=lambda year: ProviderBits.HBO_MAX,
        )
        self.assertEqual(len(added), 1)
        self.assertEqual(added[0]["id"], 603)
        # HBO backfill is complete so studio HBO bit is cleared; Netflix bit is applied.
        self.assertEqual(added[0]["pm"], ProviderBits.NETFLIX)


if __name__ == "__main__":
    unittest.main()
