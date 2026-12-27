"""Unit tests for SLATE TMDB snapshot builder."""
from __future__ import annotations

from datetime import date
import gzip
import json
import os
from pathlib import Path
import re
import tempfile
import unittest

from build_snapshot import (
    MicroGenreBits,
    ProviderBits,
    build_catalog_item,
    compute_keyword_mask,
    compute_micro_genre_mask,
    compute_provider_mask,
    detect_auth_mode,
    extract_keyword_ids,
    load_tmdb_api_key,
    normalize_title,
    passes_quality_floor,
    redact_secret,
    truncate_overview,
    write_snapshot_artifacts,
)


class TitleNormalizationTests(unittest.TestCase):
    def test_strips_leading_articles_and_punctuation(self) -> None:
        self.assertEqual(normalize_title("The Dark Knight"), "dark knight")
        self.assertEqual(normalize_title("A Quiet Place: Day One"), "quiet place day one")
        self.assertEqual(normalize_title("An Officer and a Gentleman"), "officer and a gentleman")

    def test_handles_accents_ampersands_and_apostrophes(self) -> None:
        self.assertEqual(normalize_title("Amélie"), "amelie")
        self.assertEqual(normalize_title("Fast & Furious"), "fast and furious")
        self.assertEqual(normalize_title("Schindler's List"), "schindlers list")
        self.assertEqual(normalize_title("Spider-Man: Across the Spider-Verse"), "spider man across the spider verse")

    def test_preserves_single_token_and_handles_empty(self) -> None:
        self.assertEqual(normalize_title("The"), "the")
        self.assertEqual(normalize_title("It"), "it")
        self.assertEqual(normalize_title("   "), "")
        self.assertEqual(normalize_title(""), "")


class BitmaskAlignmentTests(unittest.TestCase):
    def test_provider_bits_match_bitmasks_kt(self) -> None:
        self.assertEqual(ProviderBits.NETFLIX, 1 << 0)
        self.assertEqual(ProviderBits.HBO_MAX, 1 << 1)
        self.assertEqual(ProviderBits.APPLE_TV, 1 << 2)
        self.assertEqual(ProviderBits.DISNEY_PLUS, 1 << 3)
        self.assertEqual(ProviderBits.PRIME_VIDEO, 1 << 4)
        self.assertEqual(ProviderBits.HULU, 1 << 5)
        self.assertEqual(ProviderBits.PARAMOUNT_PLUS, 1 << 6)
        self.assertEqual(ProviderBits.PEACOCK, 1 << 7)
        self.assertEqual(ProviderBits.PRESTIGE_CABLE, 1 << 8)

    def test_compute_provider_mask_combines_providers_networks_and_seed(self) -> None:
        mask = compute_provider_mask(
            watch_provider_ids=[8, 1899, 350, 337, 9, 15, 2303, 386],
            network_ids=[174],  # AMC -> PRESTIGE_CABLE
        )
        expected = (
            ProviderBits.NETFLIX
            | ProviderBits.HBO_MAX
            | ProviderBits.APPLE_TV
            | ProviderBits.DISNEY_PLUS
            | ProviderBits.PRIME_VIDEO
            | ProviderBits.HULU
            | ProviderBits.PARAMOUNT_PLUS
            | ProviderBits.PEACOCK
            | ProviderBits.PRESTIGE_CABLE
        )
        self.assertEqual(mask, expected)

    def test_transactional_store_ids_ignored(self) -> None:
        # 2 = Apple TV Store (buy/rent), 10 = Amazon Video (buy/rent)
        self.assertEqual(compute_provider_mask([2, 10]), 0)
        self.assertEqual(compute_provider_mask([], seed_mask=ProviderBits.HULU), ProviderBits.HULU)

    def test_micro_genre_bits_match_bitmasks_kt(self) -> None:
        source = (Path(__file__).parent.parent / "slate-core/src/commonMain/kotlin/com/slate/tv/domain/Bitmasks.kt").read_text()
        body = source.split("object MicroGenreBits {", 1)[1].split("}", 1)[0]
        kotlin = {name: 1 << int(bit) for name, bit in re.findall(r"const val (\w+): Long = 1L shl (\d+)", body)}
        python = {name: value for name, value in vars(MicroGenreBits).items() if name.isupper()}
        self.assertEqual(kotlin, python)
        self.assertEqual(len(set(python.values())), len(python))

    def test_keywords_set_themed_shelf_bits(self) -> None:
        movie = {"keywords": {"keywords": [{"id": 10051, "name": "heist"}, {"id": 1, "name": "other"}]}}
        series = {"keywords": {"results": [{"id": 4379, "name": "time travel"}]}}
        self.assertEqual(compute_keyword_mask("M", extract_keyword_ids(movie), 7.0, 500), MicroGenreBits.HEIST)
        self.assertEqual(compute_keyword_mask("S", extract_keyword_ids(series), 7.0, 150), MicroGenreBits.TIME_TRAVEL)
        self.assertEqual(compute_keyword_mask("M", [10051], 5.0, 500), 0)
        self.assertEqual(compute_keyword_mask("M", [10051], 7.0, 150), 0)
        self.assertEqual(extract_keyword_ids({}), [])

    def test_micro_genre_mask_computation_movie_and_series(self) -> None:
        movie_mask = compute_micro_genre_mask(
            media_type="M",
            genre_ids=[18, 878, 53, 28],
            release_year=1999,
            runtime=155,
            vote_average=8.2,
            vote_count=2500,
            is_trending_week=True,
            is_now_playing_or_airing=False,
        )
        self.assertTrue(movie_mask & MicroGenreBits.TRENDING_WEEK)
        self.assertFalse(movie_mask & MicroGenreBits.NOW_PLAYING_OR_AIRING)
        self.assertFalse(movie_mask & MicroGenreBits.QUICK_MOVIE)
        self.assertTrue(movie_mask & MicroGenreBits.ACCLAIMED_DRAMA)
        self.assertTrue(movie_mask & MicroGenreBits.CLASSICS_90S_00S)
        self.assertTrue(movie_mask & MicroGenreBits.EPIC_CINEMA)
        self.assertTrue(movie_mask & MicroGenreBits.SCI_FI_WORLDS)
        self.assertTrue(movie_mask & MicroGenreBits.THRILLER_NIGHT)
        self.assertTrue(movie_mask & MicroGenreBits.ACTION_BLOCKBUSTER)
        self.assertFalse(movie_mask & MicroGenreBits.PRESTIGE_DRAMA_TV)

        quick_family_mask = compute_micro_genre_mask(
            media_type="M",
            genre_ids=[16, 10751, 35],
            release_year=2023,
            runtime=92,
            vote_average=7.1,
            vote_count=600,
        )
        self.assertTrue(quick_family_mask & MicroGenreBits.QUICK_MOVIE)
        self.assertTrue(quick_family_mask & MicroGenreBits.FAMILY_MOVIE_NIGHT)
        self.assertTrue(quick_family_mask & MicroGenreBits.CROWD_COMEDY)

        series_mask = compute_micro_genre_mask(
            media_type="S",
            genre_ids=[18, 80, 99, 27],
            release_year=2022,
            runtime=55,
            vote_average=8.0,
            vote_count=500,
            is_now_playing_or_airing=True,
            number_of_seasons=1,
            series_type="Miniseries",
            series_status="Ended",
        )
        self.assertTrue(series_mask & MicroGenreBits.NOW_PLAYING_OR_AIRING)
        self.assertTrue(series_mask & MicroGenreBits.LIMITED_SERIES)
        self.assertTrue(series_mask & MicroGenreBits.BINGE_CRIME)
        self.assertTrue(series_mask & MicroGenreBits.PRESTIGE_DRAMA_TV)
        self.assertTrue(series_mask & MicroGenreBits.DOCS_AND_TRUE_CRIME)
        self.assertTrue(series_mask & MicroGenreBits.HORROR_NIGHT)


class QualityFloorTests(unittest.TestCase):
    def setUp(self) -> None:
        self.today = date(2026, 6, 15)

    def test_rejects_missing_poster_adult_and_far_future(self) -> None:
        self.assertFalse(
            passes_quality_floor(
                media_type="M",
                title="Good Movie",
                poster_path="",
                release_date="2024-05-01",
                popularity=50.0,
                vote_average=7.5,
                vote_count=500,
                today=self.today,
            )
        )
        self.assertFalse(
            passes_quality_floor(
                media_type="M",
                title="Adult Movie",
                poster_path="/p.jpg",
                release_date="2024-05-01",
                popularity=50.0,
                vote_average=7.5,
                vote_count=500,
                adult=True,
                today=self.today,
            )
        )
        self.assertFalse(
            passes_quality_floor(
                media_type="M",
                title="Future Sequel",
                poster_path="/p.jpg",
                release_date="2028-05-01",
                popularity=50.0,
                vote_average=0.0,
                vote_count=0,
                today=self.today,
            )
        )

    def test_rejects_low_quality_filler_and_talk_shows(self) -> None:
        self.assertFalse(
            passes_quality_floor(
                media_type="M",
                title="Bad B Movie",
                poster_path="/p.jpg",
                release_date="2020-05-01",
                popularity=2.0,
                vote_average=3.2,
                vote_count=120,
                today=self.today,
            )
        )
        self.assertFalse(
            passes_quality_floor(
                media_type="S",
                title="Late Night Clip Show",
                poster_path="/p.jpg",
                release_date="2020-05-01",
                popularity=700.0,
                vote_average=4.9,
                vote_count=105,
                genre_ids=[10767, 35],
                is_now_playing_or_airing=True,
                today=self.today,
            )
        )

    def test_accepts_fresh_streaming_release_and_classics(self) -> None:
        self.assertTrue(
            passes_quality_floor(
                media_type="S",
                title="Brand New Streaming Original",
                poster_path="/p.jpg",
                release_date="2026-06-10",
                popularity=32.5,
                vote_average=7.6,
                vote_count=12,
                provider_mask=ProviderBits.NETFLIX,
                today=self.today,
            )
        )
        self.assertTrue(
            passes_quality_floor(
                media_type="M",
                title="The Godfather",
                poster_path="/p.jpg",
                release_date="1972-03-14",
                popularity=95.0,
                vote_average=8.7,
                vote_count=19000,
                today=self.today,
            )
        )


class SchemaAndSerializationTests(unittest.TestCase):
    def test_build_catalog_item_movie_schema(self) -> None:
        detail = {
            "id": 693134,
            "title": "Dune: Part Two",
            "release_date": "2024-02-27",
            "runtime": 167,
            "popularity": 142.37,
            "vote_average": 8.16,
            "vote_count": 5800,
            "genres": [{"id": 878, "name": "Science Fiction"}, {"id": 12, "name": "Adventure"}],
            "poster_path": "/poster.jpg",
            "backdrop_path": "/backdrop.jpg",
            "overview": "A " + ("very long overview " * 20),
            "adult": False,
            "watch/providers": {
                "results": {
                    "US": {
                        "flatrate": [{"provider_id": 1899}, {"provider_id": 1825}],
                        "rent": [{"provider_id": 2}],
                    }
                }
            },
            "release_dates": {
                "results": [
                    {
                        "iso_3166_1": "US",
                        "release_dates": [{"type": 3, "certification": "PG-13"}],
                    }
                ]
            },
            "recommendations": {
                "results": [{"id": i} for i in range(100, 115)]
            },
        }
        item = build_catalog_item(
            media_type="M",
            detail=detail,
            is_trending_week=True,
            include_recommendations=True,
        )
        self.assertIsNotNone(item)
        assert item is not None
        expected_keys = {
            "id", "t", "ti", "nt", "rd", "ld", "y", "rt",
            "p", "va", "vc", "g", "pm", "mm", "c", "pp", "bp", "ov", "rec",
        }
        self.assertEqual(set(item.keys()), expected_keys)
        self.assertEqual(item["id"], 693134)
        self.assertEqual(item["t"], "M")
        self.assertEqual(item["ti"], "Dune: Part Two")
        self.assertEqual(item["nt"], "dune part two")
        self.assertEqual(item["rd"], "2024-02-27")
        self.assertEqual(item["ld"], "2024-02-27")
        self.assertEqual(item["y"], 2024)
        self.assertEqual(item["rt"], 167)
        self.assertEqual(item["p"], 142.4)
        self.assertEqual(item["va"], 8.2)
        self.assertEqual(item["vc"], 5800)
        self.assertEqual(item["g"], [878, 12])
        self.assertEqual(item["pm"], ProviderBits.HBO_MAX)
        self.assertTrue(item["mm"] & MicroGenreBits.TRENDING_WEEK)
        self.assertTrue(item["mm"] & MicroGenreBits.EPIC_CINEMA)
        self.assertTrue(item["mm"] & MicroGenreBits.SCI_FI_WORLDS)
        self.assertEqual(item["c"], "PG-13")
        self.assertEqual(item["pp"], "/poster.jpg")
        self.assertEqual(item["bp"], "/backdrop.jpg")
        self.assertLessEqual(len(item["ov"]), 220)
        self.assertEqual(len(item["rec"]), 8)

    def test_build_catalog_item_series_schema_uses_last_air_date_and_episode_runtime(self) -> None:
        detail = {
            "id": 1396,
            "name": "Breaking Bad",
            "first_air_date": "2008-01-20",
            "last_air_date": "2013-09-29",
            "episode_run_time": [],
            "last_episode_to_air": {"runtime": 56},
            "number_of_seasons": 5,
            "type": "Scripted",
            "status": "Ended",
            "popularity": 200.0,
            "vote_average": 8.9,
            "vote_count": 14000,
            "genres": [{"id": 18}, {"id": 80}],
            "networks": [{"id": 174}],
            "poster_path": "/bb.jpg",
            "backdrop_path": "/bb_bg.jpg",
            "overview": "A chemistry teacher turns to making meth.",
            "watch/providers": {"results": {"US": {"flatrate": [{"provider_id": 8}]}}},
            "content_ratings": {"results": [{"iso_3166_1": "US", "rating": "TV-MA"}]},
            "recommendations": {"results": [{"id": 60059}]},
        }
        item = build_catalog_item(media_type="S", detail=detail)
        assert item is not None
        self.assertEqual(item["t"], "S")
        self.assertEqual(item["rd"], "2008-01-20")
        self.assertEqual(item["ld"], "2013-09-29")
        self.assertEqual(item["rt"], 56)
        self.assertEqual(item["c"], "TV-MA")
        # Home TV network (AMC -> PRESTIGE_CABLE) takes precedence over licensed streaming providers
        self.assertEqual(item["pm"], ProviderBits.PRESTIGE_CABLE)
        self.assertTrue(item["mm"] & MicroGenreBits.PRESTIGE_DRAMA_TV)
        self.assertTrue(item["mm"] & MicroGenreBits.BINGE_CRIME)

    def test_write_snapshot_artifacts_and_android_seed(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            out_gz = root / "out" / "catalog.json.gz"
            seed_gz = root / "assets" / "catalog_seed.json.gz"
            items = [
                {
                    "id": 1,
                    "t": "M",
                    "ti": "The Matrix",
                    "nt": "matrix",
                    "rd": "1999-03-31",
                    "ld": "1999-03-31",
                    "y": 1999,
                    "rt": 136,
                    "p": 88.5,
                    "va": 8.2,
                    "vc": 25000,
                    "g": [28, 878],
                    "pm": ProviderBits.HBO_MAX,
                    "mm": MicroGenreBits.CLASSICS_90S_00S,
                    "c": "R",
                    "pp": "/m.jpg",
                    "bp": "/mb.jpg",
                    "ov": "A hacker learns reality is a simulation.",
                    "rec": [604],
                }
            ]
            manifest = write_snapshot_artifacts(
                items=items,
                out_path=out_gz,
                mode="quick",
                generated_at_ms=1700000000000,
                copy_android_seed=True,
                android_seed_path=seed_gz,
            )
            self.assertTrue(out_gz.is_file())
            self.assertTrue(seed_gz.is_file())
            manifest_path = out_gz.parent / "manifest.json"
            self.assertTrue(manifest_path.is_file())
            self.assertEqual(manifest["count"], 1)
            self.assertEqual(manifest["movie_count"], 1)
            self.assertEqual(manifest["series_count"], 0)

            decoded = json.loads(gzip.decompress(out_gz.read_bytes()).decode("utf-8"))
            self.assertEqual(decoded["version"], 1)
            self.assertEqual(decoded["generated_at_ms"], 1700000000000)
            self.assertEqual(decoded["count"], 1)
            self.assertEqual(decoded["items"], items)
            self.assertEqual(out_gz.read_bytes(), seed_gz.read_bytes())


class AuthAndRedactionTests(unittest.TestCase):
    def test_detect_auth_mode(self) -> None:
        self.assertEqual(detect_auth_mode("a" * 32), "v3")
        self.assertEqual(detect_auth_mode("eyJhbGciOiJIUzI1NiJ9.payload.sig"), "v4")

    def test_load_key_from_dotenv_and_redact(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            env_file = Path(tmp) / ".env"
            env_file.write_text('# comment\nTMDB_API_KEY="dummy_v3_key_1234567890"\n', encoding="utf-8")
            prev = os.environ.pop("TMDB_API_KEY", None)
            try:
                loaded = load_tmdb_api_key(env_file)
                self.assertEqual(loaded, "dummy_v3_key_1234567890")
                redacted = redact_secret(
                    "GET https://api.themoviedb.org/3/movie/1?api_key=dummy_v3_key_1234567890",
                    loaded,
                )
                self.assertNotIn("dummy_v3_key_1234567890", redacted)
            finally:
                if prev is not None:
                    os.environ["TMDB_API_KEY"] = prev

    def test_truncate_overview_caps_at_220(self) -> None:
        text = "word " * 80
        truncated = truncate_overview(text, 220)
        self.assertLessEqual(len(truncated), 220)
        self.assertTrue(truncated.endswith("…"))


if __name__ == "__main__":
    unittest.main()
