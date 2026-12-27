"""The demo titles as a Jellyfin (or Emby) server's libraries and Live TV, with watch state kept in memory."""

import time

import demo_data

SHOWS_AT, HOME_VIDEO, EPISODES, CHANNELS, TICKS_PER_SECOND = 2000, 999, 3, 3, 10_000_000
APPROVE_AFTER_POLLS = 3  # Quick Connect approves itself, so there is time to see the code
USER_ID = "mockuser"


class Jellyfin:
    def __init__(self, name="Jellyfin"):
        self.name = name  # "Emby" answers the same API
        self.state = {}  # item id -> UserData
        self.polls = 0

    def respond(self, method, path, query, body):
        """The JSON for an API path, or None. Signing in is checked by the server."""
        parts = path.split("/")[1:]
        if path == "/QuickConnect/Initiate":
            self.polls = 0
            return {"Code": "123456", "Secret": "mock-secret"}
        if path == "/QuickConnect/Connect":
            self.polls += 1
            return {"Authenticated": self.polls >= APPROVE_AFTER_POLLS}
        if parts[0] == "Users" and len(parts) == 3 and parts[2] == "Views":
            return _page([{"Id": "films", "Name": "%s Films" % self.name, "CollectionType": "movies"},
                          {"Id": "shows", "Name": "%s Shows" % self.name, "CollectionType": "tvshows"}])
        if parts[0] == "Users" and len(parts) == 3 and parts[2] == "Items":
            items = self._movies() if query.get("ParentId") == "films" else self._shows()
            start = int(query.get("StartIndex", 0))
            limit = int(query.get("Limit", len(items)))
            return {"TotalRecordCount": len(items), "Items": items[start:start + limit]}
        if parts[0] == "Users" and len(parts) == 4 and parts[2] == "Items":
            return dict(self._movie(parts[3], "Item", 2025), UserData=self.state.get(parts[3], {}))
        if parts[0] == "Users" and len(parts) == 4 and parts[2] == "PlayedItems":
            self._watch(parts[3], Played=method == "POST", PlaybackPositionTicks=0)
            return {}
        if parts[0] == "Shows" and parts[2:] == ["Episodes"]:
            return _page(self._episodes(int(parts[1])))
        if path == "/LiveTv/Channels":
            return _page([{"Id": str(n), "Name": "%s Channel %d" % (self.name, n), "ChannelNumber": str(n)}
                          for n in range(1, CHANNELS + 1)])
        if parts[0] == "Items" and parts[2:] == ["PlaybackInfo"]:
            return {"MediaSources": [{"Id": parts[1], "LiveStreamId": "tuner-" + parts[1],
                                      "SupportsDirectStream": True}]}
        if path == "/LiveStreams/Close":
            return {}
        if parts[:2] == ["Sessions", "Playing"]:
            self._watch(body["ItemId"], PlaybackPositionTicks=body["PositionTicks"])
            return {}
        return None

    def art(self, key):
        """The demo artwork behind an item id; an episode shows its series'."""
        if key >= SHOWS_AT * 100:
            key //= 100
        if key >= SHOWS_AT:
            return "demo/" + demo_data.series_art(key - SHOWS_AT)
        return "demo/" + demo_data.movie_art(0 if key == HOME_VIDEO else key)

    def _watch(self, key, **changes):
        now = time.strftime("%Y-%m-%dT%H:%M:%SZ", time.gmtime())
        self.state.setdefault(key, {}).update(changes, LastPlayedDate=now)

    def _item(self, key, kind, title, year):
        return {"Id": str(key), "Type": kind, "Name": title, "ProductionYear": year,
                "ImageTags": {"Primary": "1"}, "BackdropImageTags": ["1"]}

    def _movie(self, key, title, year, kind="Movie"):
        streams = [{"Type": "Video", "Width": 1920}]
        return dict(self._item(key, kind, title, year),
                    MediaSources=[{"Id": str(key), "Container": "mp4", "MediaStreams": streams}])

    def _movies(self):
        items = [dict(self._movie(i, m[0], m[1]), CommunityRating=m[4], ProviderIds={"Tmdb": str(90000000 + i)})
                 for i, m in enumerate(demo_data.MOVIES)]
        # In no catalogue, so the app has only the server's artwork for it
        items.append(self._movie(HOME_VIDEO, "Lakeside Weekend", 2025))
        return items

    def _shows(self):
        return [dict(self._item(SHOWS_AT + i, "Series", s[0], s[1]), CommunityRating=s[4],
                     ProviderIds={"Tmdb": str(95000000 + i)}) for i, s in enumerate(demo_data.SERIES)]

    def _episodes(self, show):
        return [dict(self._movie(show * 100 + n, "Episode %d" % n, 2025, "Episode"), ParentIndexNumber=1,
                     IndexNumber=n, RunTimeTicks=1800 * TICKS_PER_SECOND) for n in range(1, EPISODES + 1)]


def _page(items):
    return {"TotalRecordCount": len(items), "Items": items}
