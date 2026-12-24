"""Deterministic catalogue, guide and playlist payloads for the mock provider."""

import gzip
import json
import random
import time
from xml.sax.saxutils import escape, quoteattr

import demo_data

SEED = 1207
TZ = "Europe/London"

PREFIXES = ["", "", "", "EN - ", "EN| ", "|EN| ", "US: ", "UK | ", "[EN] ", "4K - ", "NF - ", "AMZ - ",
            "|FR| ", "DE - ", "ES: ", "|IT| ", "VOSTFR - "]
SUFFIXES = ["", "", "", " 4K", " 1080p", " [MULTI]", " (MULTISUB)", " 720p WEBRip", " UHD HDR", " HEVC",
            " BluRay", " CAM", " [4K HDR]", " HDCAM"]
MOVIE_GENRES = ["ACTION", "COMEDY", "DRAMA", "THRILLER", "HORROR", "FAMILY", "DOCUMENTARY", "SCIFI",
                "ROMANCE", "CRIME", "ANIMATION", "4K UHD", "NEW RELEASES", "NETFLIX", "PRIME", "FRENCH"]
SERIES_GENRES = ["DRAMA", "COMEDY", "CRIME", "KIDS", "DOCU", "REALITY", "SCIFI", "NETFLIX", "HBO",
                 "APPLE TV+", "BRITISH", "ANIME"]
LIVE_GROUPS = ["US| ENTERTAINMENT", "US| SPORTS", "US| NEWS", "US| MOVIES", "US| KIDS", "US| DOCUMENTARY",
               "UK| ENTERTAINMENT", "UK| SPORTS", "UK| NEWS", "CA| GENERAL", "FR| GENERAL", "DE| GENERAL",
               "ES| GENERAL", "IT| GENERAL", "US| MUSIC", "US| LIFESTYLE", "PPV EVENTS", "24/7 SHOWS",
               "US| LOCALS", "UK| KIDS"]
NETWORKS = ["ESPN", "ABC", "NBC", "CBS", "FOX", "HBO", "TNT", "TBS", "FX", "AMC", "CNN", "Discovery",
            "History", "Food Network", "HGTV", "Bravo", "A&E", "Nat Geo", "Showtime", "Starz", "Syfy", "TLC",
            "Nickelodeon", "Cartoon Network", "BBC One", "MTV", "Regional Sports", "City", "Movie Channel"]
FEEDS = ["", " HD", " FHD", " (EAST)", " (WEST)", " 4K", " HEVC", " SD", " RAW", " BACKUP"]
SHOWS = ["Morning News", "The Late Show", "Matchday Live", "Premier Highlights", "Cooking at Home",
         "Wild Planet", "Quiz Night", "Crime Files", "Weekend Movie", "Paid Programming", "City Stories",
         "Top Gear Replay", "Court Report", "Cartoon Hour", "World Tonight", "House Hunters", "Film Club",
         "No Information"]
WORDS = ["Night", "Last", "Iron", "Silent", "Broken", "Golden", "Hidden", "Final", "River", "Shadow",
         "Summer", "Winter", "Empire", "Station", "Signal", "Harbour", "Garden", "Protocol", "Horizon",
         "Letters", "Machine", "Island", "Frontier", "Echo", "Orchard", "Valley", "Archive", "Meridian"]


def _j(obj):
    return json.dumps(obj, separators=(",", ":")).encode()


class Catalog:
    """Full-size (default) or demo catalogue. Stream and artwork URLs are relative to `base`,
    which the server fills in from the request Host so emulator and LAN clients both work."""

    def __init__(self, demo, seed_path=None, movies=50000, series=12000, live=8000, now=None):
        self.demo = demo
        self.rng = random.Random(SEED)
        self.hour = int((now if now is not None else time.time()) // 3600 * 3600)
        if demo:
            self._build_demo()
        else:
            self._build_full(seed_path, movies, series, live)

    # ---------------------------------------------------------------- builders

    def _messy(self, title, year):
        r = self.rng
        name = r.choice(PREFIXES) + title
        style = r.random()
        if year and style < 0.55:
            name += " (%d)" % year
        elif year and style < 0.65:
            name += " %d" % year
        return name + r.choice(SUFFIXES)

    def _entries(self, items, total, unmatched_share):
        """(title, year, tmdb id or None) rows: seed titles with duplicate quality variants plus junk."""
        r = self.rng
        matched_total = int(total * (1 - unmatched_share))
        rows = []
        order = list(items)
        r.shuffle(order)
        i = 0
        while len(rows) < matched_total:
            item = order[i % len(order)]
            i += 1
            copies = r.choice([1, 1, 1, 2, 2, 3, 4, 6])
            for _ in range(min(copies, matched_total - len(rows))):
                rows.append((item["ti"], item.get("y"), item["id"] if r.random() < 0.6 else None))
        while len(rows) < total:
            title = "%s %s %s" % (r.choice(WORDS), r.choice(WORDS), len(rows))
            rows.append((title, r.randint(1980, 2026), None))
        r.shuffle(rows)
        return rows

    def _build_full(self, seed_path, movies, series, live):
        r = self.rng
        with gzip.open(seed_path) as handle:
            items = json.load(handle)["items"]
        self.movie_categories = MOVIE_GENRES
        self.series_categories = SERIES_GENRES
        self.live_categories = LIVE_GROUPS
        self.movies = []
        for i, (title, year, tmdb) in enumerate(self._entries([x for x in items if x["t"] == "M"], movies, 0.12)):
            self.movies.append(dict(
                id=100000 + i, name=self._messy(title, year), title=title, year=year, tmdb=tmdb,
                ext=r.choice(["mp4", "mkv"]), cat=r.randrange(len(MOVIE_GENRES)),
                added=self.hour - r.randrange(400 * 86400), rating=round(r.uniform(4, 9), 1), art="poster%d" % i))
        self.series = []
        for i, (title, year, tmdb) in enumerate(self._entries([x for x in items if x["t"] == "S"], series, 0.12)):
            self.series.append(dict(
                id=300000 + i, name=self._messy(title, year), title=title, year=year, tmdb=tmdb,
                cat=r.randrange(len(SERIES_GENRES)), added=self.hour - r.randrange(400 * 86400),
                rating=round(r.uniform(4, 9), 1), art="cover%d" % i))
        self.live = []
        for i in range(live):
            cat = r.randrange(len(LIVE_GROUPS))
            network = r.choice(NETWORKS)
            name = "%s: %s %d%s" % (LIVE_GROUPS[cat].split("|")[0].split()[0], network, i % 97 + 1, r.choice(FEEDS))
            self.live.append(dict(
                id=500000 + i, num=i + 1, name=name, cat=cat, art="logo%d" % (i % 600),
                epg="ch%d.mock" % i if r.random() < 0.65 else "", archive=r.random() < 0.3,
                days=r.choice([2, 3, 7]), titles=None))

    def _build_demo(self):
        r = self.rng
        cats = lambda rows: sorted(set(rows))
        self.movie_categories = ["FEATURES", "NEW ARRIVALS", "ARCHIVE"]
        self.series_categories = ["SERIALS", "LIMITED"]
        self.live_categories = cats(c[1] for c in demo_data.CHANNELS)
        self.movies = [dict(
            id=100000 + i, name=m[0] + " (%d)" % m[1], title=m[0], year=m[1], tmdb=90000000 + i, ext="mp4" if i % 2 else "mkv",
            cat=i % 3, added=self.hour - i * 86400, rating=m[4], art="demo/" + demo_data.movie_art(i))
            for i, m in enumerate(demo_data.MOVIES)]
        # Providers list the same film several times, once per quality
        self.movies += [dict(m, id=m["id"] + 1000 * n, name=m["name"] + suffix, ext="mkv", added=m["added"] - 60 * n)
                        for m in self.movies[::3] for n, suffix in enumerate((" 4K HDR", " 1080p", " 720p"), 1)]
        self.series = [dict(
            id=300000 + i, name=s[0], title=s[0], year=s[1], tmdb=95000000 + i, cat=i % 2,
            added=self.hour - i * 86400, rating=s[4], art="demo/" + demo_data.series_art(i))
            for i, s in enumerate(demo_data.SERIES)]
        self.live = [dict(
            id=500000 + i, num=101 + i, name=c[0], cat=self.live_categories.index(c[1]),
            art="demo/" + demo_data.channel_art(i), epg="%s.demo" % demo_data.channel_art(i),
            archive=r.random() < 0.5, days=3, titles=c[2])
            for i, c in enumerate(demo_data.CHANNELS)]

    # ---------------------------------------------------------------- payloads

    def account(self, base):
        return _j({"user_info": {"auth": 1, "status": "Active", "max_connections": "1", "username": "mock"},
                   "server_info": {"timezone": TZ, "url": base, "time_now": time.strftime("%Y-%m-%d %H:%M:%S")}})

    def categories(self, kind):
        names = {"live": self.live_categories, "vod": self.movie_categories, "series": self.series_categories}[kind]
        return _j([{"category_id": str(i + 1), "category_name": n, "parent_id": 0} for i, n in enumerate(names)])

    def _icon(self, base, art, kind):
        return "%s/art/%s/%s.%s" % (base, kind, art, "png" if kind == "logo" else "jpg")

    def live_streams(self, base):
        return _j([{"num": c["num"], "name": c["name"], "stream_type": "live", "stream_id": c["id"],
                    "stream_icon": self._icon(base, c["art"], "logo"), "epg_channel_id": c["epg"],
                    "category_id": str(c["cat"] + 1), "tv_archive": int(c["archive"]),
                    "tv_archive_duration": c["days"] if c["archive"] else 0, "direct_source": ""}
                   for c in self.live])

    def vod_streams(self, base):
        rows = []
        for n, m in enumerate(self.movies):
            row = {"num": n + 1, "name": m["name"], "stream_type": "movie", "stream_id": m["id"],
                   "stream_icon": self._icon(base, m["art"], "poster"), "rating": str(m["rating"]),
                   "rating_5based": round(m["rating"] / 2, 1), "added": str(m["added"]),
                   "category_id": str(m["cat"] + 1), "container_extension": m["ext"]}
            if m["tmdb"]:
                row["tmdb"] = str(m["tmdb"])
            rows.append(row)
        return _j(rows)

    def series_list(self, base):
        rows = []
        for n, s in enumerate(self.series):
            row = {"num": n + 1, "name": s["name"], "series_id": s["id"], "cover": self._icon(base, s["art"], "poster"),
                   "rating": str(s["rating"]), "releaseDate": "%d-03-01" % (s["year"] or 2020),
                   "last_modified": str(s["added"]), "category_id": str(s["cat"] + 1)}
            if s["tmdb"]:
                row["tmdb"] = str(s["tmdb"])
            rows.append(row)
        return _j(rows)

    def vod_info(self, vod_id, base):
        i = max(0, min(len(self.movies) - 1, vod_id - 100000))
        m = self.movies[i]
        plot = demo_data.MOVIES[i][5] if self.demo else "%s: a mock synopsis used for performance testing." % m["title"]
        cast = ", ".join(random.Random(vod_id).sample(demo_data.PEOPLE, 4))
        return _j({"info": {"tmdb_id": m["tmdb"] or 0, "plot": plot, "cast": cast, "duration_secs": 6000,
                            "backdrop_path": ["%s/art/backdrop/%s.jpg" % (base, m["art"])]},
                   "movie_data": {"stream_id": vod_id, "container_extension": m["ext"]}})

    def series_info(self, series_id, base):
        i = max(0, min(len(self.series) - 1, series_id - 300000))
        s = self.series[i]
        plot = demo_data.SERIES[i][5] if self.demo else "%s: a mock series used for performance testing." % s["title"]
        episodes = {}
        for season in (1, 2, 3):
            episodes[str(season)] = [{
                "id": str(series_id * 1000 + season * 100 + e), "episode_num": e, "season": season,
                "title": "%s - S%02dE%02d - Part %d" % (s["title"], season, e, e), "container_extension": "mkv",
                "info": {"plot": "Episode %d of season %d." % (e, season), "duration_secs": 2700,
                         "movie_image": "%s/art/backdrop/%s.jpg" % (base, s["art"])}} for e in range(1, 11)]
        return _j({"info": {"tmdb_id": s["tmdb"] or 0, "plot": plot,
                            "cast": ", ".join(random.Random(series_id).sample(demo_data.PEOPLE, 4)),
                            "backdrop_path": ["%s/art/backdrop/%s.jpg" % (base, s["art"])]},
                   "episodes": episodes})

    def programmes(self, channel, index):
        """48 hours of guide data (24h back for catch-up, 24h ahead) as (start, stop, title, desc)."""
        r = random.Random(SEED * 31 + index)
        start = self.hour - 24 * 3600
        end = self.hour + 24 * 3600
        t = start - r.choice([0, 900, 1800])
        while t < end:
            length = r.choice([1800, 1800, 3600, 3600, 5400, 7200])
            if channel["titles"]:
                title = r.choice(channel["titles"])
                desc = "%s on %s." % (title, channel["name"])
            elif r.random() < 0.08 and self.movies:
                title = r.choice(self.movies)["title"]
                desc = "Feature film."
            else:
                title = r.choice(SHOWS)
                desc = "Mock listing for %s with enough description text to be realistic." % title
            yield t, t + length, title, desc
            t += length

    def xmltv(self, base):
        fmt = lambda s: time.strftime("%Y%m%d%H%M%S +0000", time.gmtime(s))
        out = ['<?xml version="1.0" encoding="UTF-8"?>\n<tv generator-info-name="slate-mock">\n']
        guided = [(i, c) for i, c in enumerate(self.live) if c["epg"]]
        for _, c in guided:
            out.append("<channel id=%s><display-name>%s</display-name></channel>\n" % (quoteattr(c["epg"]), escape(c["name"])))
        for i, c in guided:
            ident = quoteattr(c["epg"])
            for start, stop, title, desc in self.programmes(c, i):
                out.append('<programme start="%s" stop="%s" channel=%s><title>%s</title><desc>%s</desc></programme>\n'
                           % (fmt(start), fmt(stop), ident, escape(title), escape(desc)))
        out.append("</tv>\n")
        return "".join(out).encode()

    def m3u(self, base, user, password):
        out = ["#EXTM3U"]
        for c in self.live:
            out.append('#EXTINF:-1 tvg-id="%s" tvg-logo="%s" group-title="%s",%s' % (
                c["epg"], self._icon(base, c["art"], "logo"), self.live_categories[c["cat"]], c["name"]))
            out.append("%s/live/%s/%s/%d.ts" % (base, user, password, c["id"]))
        for m in self.movies:
            out.append('#EXTINF:-1 tvg-logo="%s" group-title="%s",%s' % (
                self._icon(base, m["art"], "poster"), self.movie_categories[m["cat"]], m["name"]))
            out.append("%s/movie/%s/%s/%d.%s" % (base, user, password, m["id"], m["ext"]))
        for s in self.series:
            out.append('#EXTINF:-1 tvg-logo="%s" group-title="%s",%s S01E01' % (
                self._icon(base, s["art"], "poster"), self.series_categories[s["cat"]], s["name"]))
            out.append("%s/series/%s/%s/%d.mkv" % (base, user, password, s["id"] * 1000 + 101))
        return ("\n".join(out) + "\n").encode()

    def demo_snapshot(self):
        """TMDB-snapshot-shaped catalogue for the invented titles; artwork paths resolve back to the mock."""
        items = []
        date = lambda year, i: "%d-%02d-%02d" % (year, max(1, 11 - i % 10), 1 + i % 27)
        for kind, first, source, art in (("M", 90000000, demo_data.MOVIES, demo_data.movie_art),
                                         ("S", 95000000, demo_data.SERIES, demo_data.series_art)):
            for i, row in enumerate(source):
                title, year, cert, genres, vote, plot = row
                key = art(i)
                items.append({"id": first + i, "t": kind, "ti": title, "rd": date(year, i), "ld": date(year, i), "y": year,
                              "rt": 104 if kind == "M" else 46, "p": 900 - i * 7, "va": vote, "vc": 4200 - i * 30,
                              "g": genres, "pm": 0, "mm": 1 << (i % 10), "c": cert, "pp": "/demo/%s.jpg" % key,
                              "bp": "/demo/%sb.jpg" % key, "ov": plot,
                              "rec": [first + (i + k) % len(source) for k in range(1, 7)]})
        return gzip.compress(_j({"version": 1, "count": len(items), "items": items}), mtime=0)
