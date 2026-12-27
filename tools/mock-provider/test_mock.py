"""python3 -m unittest test_mock  (needs app/src/main/assets/catalog_seed.json.gz and media/ from gen_media.py)"""

import gzip
import http.client
import json
import os
import threading
import time
import unittest

import catalog
import server
import tsloop

HERE = os.path.dirname(os.path.abspath(__file__))
SEED = os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "catalog_seed.json.gz")
AUTH = "username=mock&password=mock"


def start(*extra):
    args = server.build_parser().parse_args(
        ["--port", "0", "--host", "127.0.0.1", "--movies", "400", "--series", "80", "--live", "60", *extra])
    srv = server.make_server(args)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    return srv


def get(srv, path, headers=None):
    conn = http.client.HTTPConnection("127.0.0.1", srv.server_address[1], timeout=10)
    conn.request("GET", path, headers=headers or {})
    return conn, conn.getresponse()


class ProviderTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = start("--max-connections", "1")

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def api(self, action):
        _, response = get(self.srv, "/player_api.php?%s&action=%s" % (AUTH, action))
        return json.load(response)

    def test_catalogue_sizes_and_shapes(self):
        movies = self.api("get_vod_streams")
        self.assertEqual(400, len(movies))
        self.assertLess(len({m["tmdb"] for m in movies if "tmdb" in m}), len([m for m in movies if "tmdb" in m]))
        self.assertEqual(80, len(self.api("get_series")))
        live = self.api("get_live_streams")
        self.assertEqual(60, len(live))
        self.assertTrue(any(c["tv_archive"] for c in live))

    def test_deterministic(self):
        a, b = (catalog.Catalog(False, SEED, 200, 20, 20, now=1_800_000_000) for _ in range(2))
        self.assertEqual(a.vod_streams("http://x"), b.vod_streams("http://x"))
        self.assertEqual(a.xmltv("http://x"), b.xmltv("http://x"))

    def test_bad_credentials(self):
        _, response = get(self.srv, "/player_api.php?username=no&password=no")
        self.assertEqual(401, response.status)

    def test_second_simultaneous_stream_is_rejected_and_logged(self):
        first, response = get(self.srv, "/live/mock/mock/500000.ts")
        self.assertEqual(200, response.status)
        response.read(188)
        second, rejected = get(self.srv, "/live/mock/mock/500001.ts")
        self.assertEqual(403, rejected.status)
        stats = json.load(get(self.srv, "/_stats")[1])
        self.assertEqual((1, 1), (stats["peak"], stats["rejected"]))
        response.close()
        first.close()
        time.sleep(0.5)
        third, ok = get(self.srv, "/live/mock/mock/500001.ts")
        self.assertEqual(200, ok.status)
        ok.close()
        third.close()

    def test_range_requests(self):
        conn, response = get(self.srv, "/movie/mock/mock/100000.mp4", {"Range": "bytes=100-199"})
        self.assertEqual(206, response.status)
        self.assertEqual(100, len(response.read()))
        conn.close()


class PlexTest(unittest.TestCase):
    @classmethod
    def setUpClass(cls):
        cls.srv = start("--plex", "--demo")

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def container(self, path):
        _, response = get(self.srv, path, {"X-Plex-Token": "mock"})
        self.assertEqual(200, response.status)
        return json.load(response)["MediaContainer"]

    def test_token_is_required(self):
        self.assertEqual(401, get(self.srv, "/library/sections", {"X-Plex-Token": "no"})[1].status)

    def test_libraries_guids_and_artwork(self):
        films = self.container("/library/sections/1/all")["Metadata"]
        self.assertEqual("tmdb://90000000", films[0]["Guid"][0]["id"])
        self.assertEqual(3, len(self.container("/library/metadata/2000/allLeaves")["Metadata"]))
        _, art = get(self.srv, films[-1]["art"] + "?X-Plex-Token=mock")
        self.assertEqual((200, "image/jpeg"), (art.status, art.getheader("Content-Type")))

    def test_progress_is_kept(self):
        self.container("/:/timeline?ratingKey=1000&time=5000")
        self.assertEqual(5000, self.container("/library/metadata/1000")["Metadata"][0]["viewOffset"])
        self.container("/:/scrobble?key=1000")
        watched = self.container("/library/metadata/1000")["Metadata"][0]
        self.assertEqual((0, 1), (watched["viewOffset"], watched["viewCount"]))


class EmbyTest(unittest.TestCase):
    """Emby answers Jellyfin's API, signed with its own token header and without Quick Connect."""

    @classmethod
    def setUpClass(cls):
        cls.srv = start("--emby", "--demo")

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def test_only_the_emby_token_header_signs_in(self):
        path = "/Users/mockuser/Views"
        _, response = get(self.srv, path, {"X-Emby-Token": "mock"})
        self.assertEqual("Emby Films", json.loads(response.read())["Items"][0]["Name"])
        self.assertEqual(401, get(self.srv, path, {"Authorization": 'MediaBrowser Token="mock"'})[1].status)
        self.assertEqual(401, get(self.srv, "/QuickConnect/Initiate")[1].status)


class JellyfinTest(unittest.TestCase):
    AUTH = {"Authorization": 'MediaBrowser Token="mock"'}

    @classmethod
    def setUpClass(cls):
        cls.srv = start("--jellyfin", "--demo")

    @classmethod
    def tearDownClass(cls):
        cls.srv.shutdown()
        cls.srv.server_close()

    def post(self, path, body, headers=None):
        conn = http.client.HTTPConnection("127.0.0.1", self.srv.server_address[1], timeout=10)
        conn.request("POST", path, json.dumps(body), headers or {})
        response = conn.getresponse()
        return response.status, response.read()

    def reply(self, path):
        _, response = get(self.srv, path, self.AUTH)
        self.assertEqual(200, response.status)
        return json.load(response)

    def test_sign_in(self):
        self.assertEqual(401, self.post("/Users/AuthenticateByName", {"Username": "mock", "Pw": "no"})[0])
        status, body = self.post("/Users/AuthenticateByName", {"Username": "mock", "Pw": "mock"})
        self.assertEqual((200, "mock"), (status, json.loads(body)["AccessToken"]))
        self.assertEqual(401, get(self.srv, "/Users/mockuser/Views")[1].status)

    def test_libraries_ids_and_artwork(self):
        films = self.reply("/Users/mockuser/Items?ParentId=films")["Items"]
        self.assertEqual("90000000", films[0]["ProviderIds"]["Tmdb"])
        self.assertEqual(3, len(self.reply("/Shows/2000/Episodes")["Items"]))
        _, art = get(self.srv, "/Items/999/Images/Primary?tag=1")
        self.assertEqual((200, "image/jpeg"), (art.status, art.getheader("Content-Type")))

    def test_progress_is_kept(self):
        self.post("/Sessions/Playing/Progress", {"ItemId": "0", "PositionTicks": 50}, self.AUTH)
        self.assertEqual(50, self.reply("/Users/mockuser/Items/0")["UserData"]["PlaybackPositionTicks"])
        self.post("/Users/mockuser/PlayedItems/0", {}, self.AUTH)
        watched = self.reply("/Users/mockuser/Items/0")["UserData"]
        self.assertEqual((0, True), (watched["PlaybackPositionTicks"], watched["Played"]))


class DemoTest(unittest.TestCase):
    def test_demo_is_invented_and_self_contained(self):
        demo = catalog.Catalog(True, now=1_800_000_000)
        snapshot = json.loads(gzip.decompress(demo.demo_snapshot()))["items"]
        self.assertEqual({row["tmdb"] for row in demo.movies + demo.series}, {item["id"] for item in snapshot})
        self.assertGreater(len(demo.movies), len({row["tmdb"] for row in demo.movies}), "some films come in several qualities")
        self.assertTrue(all(item["id"] >= 90000000 and item["pp"].startswith("/demo/") for item in snapshot))


class TsLoopTest(unittest.TestCase):
    def test_timestamps_and_continuity_advance(self):
        path = os.path.join(HERE, "media", "live", "ch0.ts")
        with open(path, "rb") as handle:
            loop = tsloop.TsLoop(handle.read(), 30)
        offset = next(o for o, kind in loop.stamps if kind == "ts")
        second = loop.pass_bytes(1)
        self.assertEqual(tsloop._read_ts(loop.data, offset) + 30 * 90000, tsloop._read_ts(second, offset))
        self.assertEqual(len(loop.data), len(second))


if __name__ == "__main__":
    unittest.main()
