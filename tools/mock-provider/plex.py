"""The demo titles as a Plex Media Server's libraries, with watch state kept in memory."""

import time

import demo_data

MOVIE_KEY, SHOW_KEY, HOME_VIDEO_KEY, EPISODES = 1000, 2000, 1999, 3


class Plex:
    def __init__(self):
        self.state = {}  # ratingKey -> {"viewOffset", "lastViewedAt", "viewCount"}

    def respond(self, path, query):
        """The MediaContainer for an API path, or None."""
        parts = path.split("/")[1:]
        if path == "/identity":
            return {"machineIdentifier": "slate-mock-plex"}
        if path == "/library/sections":
            return {"Directory": [{"key": "1", "type": "movie", "title": "Plex Films"},
                                  {"key": "2", "type": "show", "title": "Plex Shows"}]}
        if path in ("/library/sections/1/all", "/library/sections/2/all"):
            items = self._movies() if parts[2] == "1" else self._shows()
            start = int(query.get("X-Plex-Container-Start", 0))
            size = int(query.get("X-Plex-Container-Size", len(items)))
            return {"totalSize": len(items), "Metadata": items[start:start + size]}
        if parts[:2] == ["library", "metadata"] and len(parts) == 4 and parts[3] == "allLeaves":
            return {"Metadata": self._episodes(int(parts[2]))}
        if parts[:2] == ["library", "metadata"] and len(parts) == 3:
            return {"Metadata": [dict({"ratingKey": parts[2]}, **self.state.get(parts[2], {}))]}
        if path == "/:/timeline":
            self._watch(query["ratingKey"], viewOffset=int(query["time"]))
            return {}
        if path in ("/:/scrobble", "/:/unscrobble"):
            self._watch(query["key"], viewOffset=0, viewCount=int(path.endswith("/scrobble")))
            return {}
        return None

    def art(self, key):
        """The demo artwork behind a ratingKey; an episode shows its series'."""
        if key >= SHOW_KEY * 100:
            key //= 100
        if key >= SHOW_KEY:
            return "demo/" + demo_data.series_art(key - SHOW_KEY)
        return "demo/" + demo_data.movie_art(0 if key == HOME_VIDEO_KEY else key - MOVIE_KEY)

    def _watch(self, key, **changes):
        self.state.setdefault(key, {}).update(changes, lastViewedAt=int(time.time()))

    def _item(self, key, title, year):
        return {"ratingKey": str(key), "title": title, "year": year, "addedAt": 1700000000 + key,
                "thumb": "/library/metadata/%d/thumb" % key, "art": "/library/metadata/%d/art" % key}

    def _media(self, key):
        return [{"videoResolution": "1080", "Part": [{"key": "/library/parts/%d/file.mp4" % key, "container": "mp4"}]}]

    def _movies(self):
        items = [dict(self._item(MOVIE_KEY + i, m[0], m[1]), rating=m[4], Media=self._media(MOVIE_KEY + i),
                      Guid=[{"id": "tmdb://%d" % (90000000 + i)}]) for i, m in enumerate(demo_data.MOVIES)]
        # In no catalogue, so the app has only the server's artwork for it
        items.append(dict(self._item(HOME_VIDEO_KEY, "Lakeside Weekend", 2025), Media=self._media(HOME_VIDEO_KEY)))
        return items

    def _shows(self):
        return [dict(self._item(SHOW_KEY + i, s[0], s[1]), rating=s[4], Guid=[{"id": "tmdb://%d" % (95000000 + i)}])
                for i, s in enumerate(demo_data.SERIES)]

    def _episodes(self, show):
        return [dict(self._item(show * 100 + n, "Episode %d" % n, 2025), parentIndex=1, index=n,
                     duration=1800000, Media=self._media(show * 100 + n)) for n in range(1, EPISODES + 1)]
