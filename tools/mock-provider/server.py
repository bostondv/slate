#!/usr/bin/env python3
"""Deterministic mock Xtream Codes provider (standard library only).

    python3 server.py --media media            # full-size catalogue on :8899
    python3 server.py --media media --demo     # invented catalogue for screenshots
    python3 server.py --latency 200 --error-rate 0.05 --max-connections 1 --log conn.jsonl

Credentials are fixed test values: user "mock", password "mock". With --plex it is also a Plex Media
Server on the same port, token "mock". With --jellyfin it is also a Jellyfin server, user "mock",
password "mock" or Quick Connect.
"""

import argparse
import gzip
import hashlib
import json
import os
import random
import select
import socket
import sys
import threading
import time
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
from urllib.parse import parse_qs, urlparse

import catalog as catalog_module
import jellyfin as jellyfin_module
import plex as plex_module
import tsloop

HERE = os.path.dirname(os.path.abspath(__file__))
JELLYFIN_PATHS = ("Users", "QuickConnect", "Shows", "Items", "Videos", "Sessions", "LiveTv", "LiveStreams")
USER = PASSWORD = "mock"
CHUNK = 188 * 350


class Connections:
    """Tracks open stream connections, enforces the provider's connection limit and logs both."""

    def __init__(self, limit=0, log_path=None):
        self.limit, self.log_path = limit, log_path
        self.lock = threading.Lock()
        self.active = {}
        self.next_id = 0
        self.peak = 0
        self.rejected = 0
        self.events = []

    @staticmethod
    def _gone(sock):
        try:
            readable, _, _ = select.select([sock], [], [], 0)
            return bool(readable) and sock.recv(1, socket.MSG_PEEK) == b""
        except (OSError, ValueError):
            return True

    def _log(self, event, ident, path):
        row = {"t": round(time.time(), 3), "event": event, "id": ident, "path": path, "active": len(self.active)}
        self.events.append(row)
        del self.events[:-2000]
        if self.log_path:
            with open(self.log_path, "a") as handle:
                handle.write(json.dumps(row) + "\n")

    def _reap(self):
        for ident, (sock, path) in list(self.active.items()):
            if self._gone(sock):
                del self.active[ident]
                self._log("close", ident, path)

    def open(self, sock, path, grace=0.4):
        """Returns a connection id, or None when the limit is reached. A client that is switching
        streams gets `grace` seconds for its old socket to close."""
        deadline = time.time() + grace
        while True:
            with self.lock:
                self._reap()
                if not self.limit or len(self.active) < self.limit:
                    self.next_id += 1
                    self.active[self.next_id] = (sock, path)
                    self.peak = max(self.peak, len(self.active))
                    self._log("open", self.next_id, path)
                    return self.next_id
                if time.time() >= deadline:
                    self.rejected += 1
                    self._log("reject", 0, path)
                    return None
            time.sleep(0.05)

    def close(self, ident):
        with self.lock:
            entry = self.active.pop(ident, None)
            if entry:
                self._log("close", ident, entry[1])

    def stats(self):
        with self.lock:
            self._reap()
            return {"active": len(self.active), "peak": self.peak, "rejected": self.rejected,
                    "limit": self.limit, "events": self.events[-200:]}

    def reset(self):
        with self.lock:
            self.peak, self.rejected, self.events = len(self.active), 0, []


class Provider:
    def __init__(self, args):
        self.args = args
        started = time.time()
        self.catalog = catalog_module.Catalog(
            demo=args.demo, seed_path=args.seed, movies=args.movies, series=args.series, live=args.live)
        self.connections = Connections(args.max_connections, args.log)
        self.rng = random.Random(catalog_module.SEED)
        self.rng_lock = threading.Lock()
        self.plex = plex_module.Plex() if args.plex else None
        self.jellyfin = None
        if args.jellyfin or args.emby:
            self.jellyfin = jellyfin_module.Jellyfin("Emby" if args.emby else "Jellyfin")
        self.cache = {}
        self.cache_lock = threading.Lock()
        self.loops = {}
        art = os.path.join(HERE, "art", "out")
        self.posters = sorted(f for f in os.listdir(art) if f.endswith(".jpg") and not f.endswith("b.jpg"))
        self.backdrops = sorted(f for f in os.listdir(art) if f.endswith("b.jpg"))
        self.logos = sorted(f for f in os.listdir(art) if f.endswith(".png"))
        self.art_dir = art
        print("catalogue ready in %.1fs: %d movies, %d series, %d live" % (
            time.time() - started, len(self.catalog.movies), len(self.catalog.series), len(self.catalog.live)), flush=True)

    def fail(self):
        with self.rng_lock:
            return self.rng.random() < self.args.error_rate

    def cached(self, key, build):
        """Payloads are built once, gzipped, and replayed."""
        with self.cache_lock:
            if key not in self.cache:
                self.cache[key] = gzip.compress(build(), 5, mtime=0)
            return self.cache[key]

    def art(self, kind, name):
        stem = os.path.basename(name).rsplit(".", 1)[0]
        if name.startswith("demo/"):
            file = stem + ({"backdrop": "b.jpg", "logo": ".png"}.get(kind, ".jpg"))
            if kind == "backdrop" and stem.endswith("b"):
                file = stem + ".jpg"
        else:
            pool = {"poster": self.posters, "backdrop": self.backdrops, "logo": self.logos}[kind]
            file = pool[int(hashlib.md5(name.encode()).hexdigest(), 16) % len(pool)]
        path = os.path.join(self.art_dir, file)
        return path if os.path.isfile(path) else None

    def clip(self, ident):
        folder = os.path.join(self.args.media, "live")
        clips = sorted(f for f in os.listdir(folder) if f.endswith(".ts"))
        return os.path.join(folder, clips[ident % len(clips)])

    def loop(self, path):
        with self.cache_lock:
            if path not in self.loops:
                with open(path, "rb") as handle:
                    data = handle.read()
                with open(path + ".duration") as handle:
                    duration = float(handle.read())
                self.loops[path] = tsloop.TsLoop(data, duration)
            return self.loops[path]


class Handler(BaseHTTPRequestHandler):
    protocol_version = "HTTP/1.1"
    server_version = "slate-mock"
    provider = None

    def log_message(self, fmt, *args):
        if self.provider.args.verbose:
            sys.stderr.write("%s %s\n" % (self.client_address[0], fmt % args))

    def base(self):
        return "http://" + self.headers.get("Host", "127.0.0.1:%d" % self.provider.args.port)

    def send_body(self, body, content_type="application/json", status=200, gzipped=False, extra=None):
        if gzipped and "gzip" not in self.headers.get("Accept-Encoding", ""):
            body, gzipped = gzip.decompress(body), False
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Content-Length", str(len(body)))
        if gzipped:
            self.send_header("Content-Encoding", "gzip")
        for key, value in (extra or {}).items():
            self.send_header(key, value)
        self.end_headers()
        if self.command != "HEAD":
            self.wfile.write(body)

    def error(self, status, message):
        self.send_body(message.encode(), "text/plain", status)

    def do_HEAD(self):
        self.do_GET()

    def do_GET(self):
        try:
            self.route()
        except (BrokenPipeError, ConnectionResetError, socket.timeout):
            self.close_connection = True

    def do_POST(self):
        self.write()

    def do_DELETE(self):
        self.write()

    def write(self):
        url = urlparse(self.path)
        data = self.rfile.read(int(self.headers.get("Content-Length") or 0))
        if not (self.provider.jellyfin and url.path.split("/")[1] in JELLYFIN_PATHS):
            return self.error(404, "not found")
        query = {k: v[0] for k, v in parse_qs(url.query).items()}
        self.jellyfin_api(url.path, query, json.loads(data) if data else {})

    def jellyfin_api(self, path, query, body):
        p = self.provider
        parts = path.split("/")[1:]
        if path == "/Users/AuthenticateByName":
            if (body.get("Username"), body.get("Pw")) != (USER, PASSWORD):
                return self.error(401, "bad credentials")
            return self.jellyfin_session()
        if path == "/Users/AuthenticateWithQuickConnect":
            if body.get("Secret") != "mock-secret":
                return self.error(401, "bad secret")
            return self.jellyfin_session()
        # As on a real server, artwork needs no sign-in and streams carry the token in the address
        if parts[0] == "Items" and len(parts) == 4 and parts[2] == "Images":
            art = p.jellyfin.art(int(parts[1]))
            return self.send_art(p.art("poster" if parts[3] == "Primary" else "backdrop", art))
        if parts[0] == "Videos" and parts[-1] == "stream":
            if query.get("api_key") != PASSWORD:
                return self.error(401, "bad token")
            if "liveStreamId" in query:
                return self.stream("live", [parts[1] + ".ts"])
            return self.stream("movie", [parts[1] + ".mp4"])
        signing_in = parts[0] == "QuickConnect" and not p.args.emby
        if p.args.emby:
            authorised = self.headers.get("X-Emby-Token") == PASSWORD
        else:
            authorised = 'Token="%s"' % PASSWORD in self.headers.get("Authorization", "")
        if not signing_in and not authorised:
            return self.error(401, "bad token")
        reply = p.jellyfin.respond(self.command, path, query, body)
        if reply is None:
            return self.error(404, "not found")
        self.send_body(json.dumps(reply).encode())

    def jellyfin_session(self):
        user = {"Id": jellyfin_module.USER_ID, "Name": USER}
        self.send_body(json.dumps({"AccessToken": PASSWORD, "ServerId": "slate-mock", "User": user}).encode())

    def route(self):
        p, url = self.provider, urlparse(self.path)
        query = {k: v[0] for k, v in parse_qs(url.query).items()}
        parts = [x for x in url.path.split("/") if x]
        head = parts[0] if parts else ""
        if head == "_stats":
            return self.send_body(json.dumps(p.connections.stats()).encode())
        if head == "_reset":
            p.connections.reset()
            return self.send_body(b"{}")
        if head == "art" and len(parts) >= 3:
            return self.send_art(p.art(parts[1], "/".join(parts[2:])))
        if head == "tmdb" and len(parts) >= 3:  # stand-in for image.tmdb.org/t/p/<size>/<path>
            kind = "poster" if parts[1] == "w342" else "backdrop"
            return self.send_art(p.art(kind, "/".join(parts[2:])))
        if p.args.latency:
            time.sleep(p.args.latency / 1000.0)
        if p.args.error_rate and p.fail():
            return self.error(503, "injected error")
        if head == "demo" and parts[-1] == "catalog.json.gz" and p.args.demo:
            return self.send_body(p.catalog.demo_snapshot(), "application/gzip")
        if head in ("player_api.php", "xmltv.php", "get.php"):
            if query.get("username") != USER or query.get("password") != PASSWORD:
                return self.send_body(b'{"user_info":{"auth":0}}', status=401)
            return self.api(head, query)
        if p.plex and head in ("identity", "library", ":"):
            return self.plex_api(url.path.rstrip("/"), query)
        if p.jellyfin and head in JELLYFIN_PATHS:
            return self.jellyfin_api(url.path.rstrip("/"), query, {})
        if head in ("live", "movie", "series", "timeshift") and len(parts) >= 4:
            if parts[1] != USER or parts[2] != PASSWORD:
                return self.error(401, "bad credentials")
            if head == "live" and parts[-1].startswith("seg"):
                return self.send_file(os.path.join(p.args.media, "hls", parts[-1]), "video/mp2t")
            return self.stream(head, parts)
        self.error(404, "not found")

    def plex_api(self, path, query):
        p = self.provider
        token = self.headers.get("X-Plex-Token") or query.get("X-Plex-Token")
        if path != "/identity" and token != PASSWORD:
            return self.error(401, "bad token")
        parts = path.split("/")[1:]
        if parts[:2] == ["library", "parts"]:
            return self.stream("movie", parts)
        if parts[:2] == ["library", "metadata"] and len(parts) > 3 and parts[3] in ("thumb", "art"):
            art = p.plex.art(int(parts[2]))
            return self.send_art(p.art("poster" if parts[3] == "thumb" else "backdrop", art))
        container = p.plex.respond(path, query)
        if container is None:
            return self.error(404, "not found")
        self.send_body(json.dumps({"MediaContainer": container}).encode())

    def api(self, head, query):
        p, base = self.provider, self.base()
        c = p.catalog
        if head == "xmltv.php":
            return self.send_body(p.cached(("xml", base), lambda: c.xmltv(base)), "application/xml", gzipped=True)
        if head == "get.php":
            return self.send_body(p.cached(("m3u", base), lambda: c.m3u(base, USER, PASSWORD)),
                                  "audio/x-mpegurl", gzipped=True)
        action = query.get("action", "")
        builders = {
            "": lambda: c.account(base),
            "get_live_categories": lambda: c.categories("live"),
            "get_vod_categories": lambda: c.categories("vod"),
            "get_series_categories": lambda: c.categories("series"),
            "get_live_streams": lambda: c.live_streams(base),
            "get_vod_streams": lambda: c.vod_streams(base),
            "get_series": lambda: c.series_list(base),
        }
        if action in builders:
            return self.send_body(p.cached((action, base), builders[action]), gzipped=True)
        if action == "get_vod_info":
            return self.send_body(c.vod_info(int(query.get("vod_id", 0)), base))
        if action == "get_series_info":
            return self.send_body(c.series_info(int(query.get("series_id", 0)), base))
        self.send_body(b"[]")

    def send_art(self, path):
        if not path:
            return self.error(404, "no art")
        with open(path, "rb") as handle:
            self.send_body(handle.read(), "image/png" if path.endswith(".png") else "image/jpeg",
                           extra={"Cache-Control": "max-age=86400"})

    def send_file(self, path, content_type):
        """Whole file or a single byte range."""
        if not os.path.isfile(path):
            return self.error(404, "missing media; run gen_media.py")
        size = os.path.getsize(path)
        start, end, status = 0, size - 1, 200
        spec = self.headers.get("Range", "")
        if spec.startswith("bytes="):
            first, _, last = spec[6:].split(",")[0].partition("-")
            if first:
                start, end = int(first), min(int(last), size - 1) if last else size - 1
            else:
                start = max(0, size - int(last))
            status = 206
            if start >= size:
                return self.send_body(b"", status=416, extra={"Content-Range": "bytes */%d" % size})
        self.send_response(status)
        self.send_header("Content-Type", content_type)
        self.send_header("Accept-Ranges", "bytes")
        self.send_header("Content-Length", str(end - start + 1))
        if status == 206:
            self.send_header("Content-Range", "bytes %d-%d/%d" % (start, end, size))
        self.end_headers()
        if self.command == "HEAD":
            return
        with open(path, "rb") as handle:
            handle.seek(start)
            left = end - start + 1
            while left:
                block = handle.read(min(CHUNK, left))
                if not block:
                    break
                self.wfile.write(block)
                left -= len(block)

    def stream(self, head, parts):
        p = self.provider
        name = parts[-1]
        ident = int("".join(ch for ch in name.split(".")[0] if ch.isdigit()) or 0)
        ext = name.rsplit(".", 1)[-1]
        conn = p.connections.open(self.connection, "/%s/%s" % (head, name))
        if conn is None:
            return self.error(403, "maximum connections reached")
        try:
            if head in ("movie", "series"):
                path = os.path.join(p.args.media, "vod", "feature.%s" % ("mkv" if ext == "mkv" else "mp4"))
                return self.send_file(path, "video/x-matroska" if ext == "mkv" else "video/mp4")
            if ext == "m3u8":
                return self.playlist(parts)
            self.live_ts(p.clip(ident))
        finally:
            p.connections.close(conn)

    def playlist(self, parts):
        """Sliding-window live HLS over the pre-cut segments."""
        folder = os.path.join(self.provider.args.media, "hls")
        segments = sorted(f for f in os.listdir(folder) if f.endswith(".ts"))
        sequence = int(time.time() // 2)
        lines = ["#EXTM3U", "#EXT-X-VERSION:3", "#EXT-X-TARGETDURATION:2", "#EXT-X-MEDIA-SEQUENCE:%d" % sequence]
        for k in range(5):
            if (sequence + k) % len(segments) == 0:
                lines.append("#EXT-X-DISCONTINUITY")
            lines += ["#EXTINF:2.0,", segments[(sequence + k) % len(segments)]]
        self.send_body(("\n".join(lines) + "\n").encode(), "application/vnd.apple.mpegurl")

    def live_ts(self, path):
        """Endless MPEG-TS: a short burst, then real-time pacing, like a real live feed."""
        if not os.path.isfile(path):
            return self.error(404, "missing media; run gen_media.py")
        loop = self.provider.loop(path)
        rate = len(loop.data) / loop.duration_s
        self.send_response(200)
        self.send_header("Content-Type", "video/mp2t")
        self.send_header("Connection", "close")
        self.end_headers()
        self.close_connection = True
        if self.command == "HEAD":
            return
        started, sent, n = time.time(), 0, 0
        while True:
            body = loop.pass_bytes(n)
            for offset in range(0, len(body), CHUNK):
                block = body[offset:offset + CHUNK]
                self.wfile.write(block)
                sent += len(block)
                ahead = sent / rate - (time.time() - started) - 3.0  # 3s burst
                if ahead > 0:
                    time.sleep(ahead)
            n += 1


class Server(ThreadingHTTPServer):
    daemon_threads = True
    request_queue_size = 128

    def handle_error(self, request, client_address):
        if not isinstance(sys.exc_info()[1], (BrokenPipeError, ConnectionResetError)):
            super().handle_error(request, client_address)


def build_parser():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--host", default="0.0.0.0")
    parser.add_argument("--port", type=int, default=8899)
    parser.add_argument("--demo", action="store_true")
    parser.add_argument("--plex", action="store_true", help="also serve the demo titles as a Plex Media Server")
    assets = os.path.join(HERE, "..", "..", "app", "src", "main", "assets")
    seeds = [os.path.join(assets, name) for name in ("catalog_seed.json.gz", "catalog_seed_tvdb.json.gz")]
    parser.add_argument("--jellyfin", action="store_true", help="also serve the demo titles as a Jellyfin server")
    parser.add_argument("--emby", action="store_true", help="like --jellyfin, but answering as an Emby server")
    parser.add_argument("--seed", default=next(filter(os.path.exists, seeds), seeds[-1]))
    parser.add_argument("--media", default=os.path.join(HERE, "media"))
    parser.add_argument("--movies", type=int, default=50000)
    parser.add_argument("--series", type=int, default=12000)
    parser.add_argument("--live", type=int, default=8000)
    parser.add_argument("--latency", type=int, default=0, help="milliseconds added to API and stream requests")
    parser.add_argument("--error-rate", type=float, default=0.0, help="0..1 share of requests answered with 503")
    parser.add_argument("--max-connections", type=int, default=0, help="1 rejects a second simultaneous stream")
    parser.add_argument("--log", help="append connection events to this JSONL file")
    parser.add_argument("--verbose", action="store_true")
    return parser


def make_server(args):
    Handler.provider = Provider(args)
    return Server((args.host, args.port), Handler)


if __name__ == "__main__":
    make_server(build_parser().parse_args()).serve_forever()
