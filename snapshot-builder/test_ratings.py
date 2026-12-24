import unittest

import build_ratings as ratings


def review(imdb, method, score, date="2024-01-01", rank="NormalRank"):
    values = {"imdb": imdb, "method": f"http://www.wikidata.org/entity/{method}", "score": score, "date": date, "rank": f"http://wikiba.se/ontology#{rank}"}
    return {key: {"value": value} for key, value in values.items()}


class RatingsTests(unittest.TestCase):
    def test_scores_are_read_out_of_ten(self):
        for score, most, expected in (
            ("7.4/10", 10, 7.4), ("74/100", 100, 7.4), ("74", 100, 7.4), ("6.7", 10, 6.7), ("75/100 (Generally favorable)", 100, 7.5),
            ("tbd/100", 100, None), ("4/5", 10, None), ("74", 10, None), ("0/100", 100, None), ("", 10, None),
        ):
            self.assertEqual(ratings.out_of_ten(score, most), expected, score)

    def test_a_film_gets_the_middle_of_both_critics_scores(self):
        rows = [
            review("tt1", ratings.AVERAGE_RATING, "8/10"), review("tt1", ratings.METASCORE, "70/100"),
            review("tt2", ratings.METASCORE, "60/100", "2020-01-01"), review("tt2", ratings.METASCORE, "64/100", "2023-01-01"),
            review("tt3", ratings.METASCORE, "50/100", "2020-01-01", "PreferredRank"), review("tt3", ratings.METASCORE, "90/100"),
            review("tt4", ratings.METASCORE, "tbd/100"), review("nm5", ratings.METASCORE, "50/100"),
        ]
        self.assertEqual(ratings.film_ratings(rows), {"tt1": 7.5, "tt2": 6.4, "tt3": 5.0})

    def test_series_need_a_rating_and_an_imdb_id(self):
        shows = [
            {"rating": {"average": 8.4}, "externals": {"imdb": "tt1"}}, {"rating": {"average": None}, "externals": {"imdb": "tt2"}},
            {"rating": {"average": 7}, "externals": {"imdb": None}}, {"rating": None, "externals": None},
        ]
        self.assertEqual(ratings.series_ratings(shows), {"tt1": 8.4})

    def test_every_page_of_series_is_read(self):
        pages = {f"https://api.tvmaze.com/shows?page={number}": [{"id": number}] for number in range(8)}
        self.assertEqual([show["id"] for show in ratings.fetch_series(pages.get)], list(range(8)))


if __name__ == "__main__":
    unittest.main()
