# Mock provider

A deterministic Xtream Codes server for tests, performance runs and screenshots. Standard library only.
Credentials are `mock` / `mock`.

```bash
python3 gen_media.py                 # once: test-pattern streams into media/ (gitignored, ~100 MB, needs ffmpeg)
python3 server.py                    # full catalogue: 50k movie entries, 12k series, 8k channels, 48 h guide
python3 gen_media.py --demo          # once: abstract motion from the demo art into media-demo/
python3 server.py --demo --media media-demo   # invented catalogue, safe for public screenshots
```

Reach it at `http://10.0.2.2:8899` from an emulator, or the Mac's LAN address from a TV.

| Option | Effect |
| --- | --- |
| `--plex` | also a Plex Media Server on the same port (token `mock`) with the demo titles; use with `--demo` so they match |
| `--jellyfin` | also a Jellyfin server on the same port (user `mock`, password `mock`, or Quick Connect, which approves itself) with the demo titles and Live TV; use with `--demo` so they match |
| `--emby` | like `--jellyfin`, but answering as an Emby server (user `mock`, password `mock`; no Quick Connect) |
| `--latency MS` | delay API and stream requests |
| `--error-rate 0.05` | answer that share of requests with 503 |
| `--max-connections 1` | 403 on a second simultaneous stream |
| `--log conn.jsonl` | append open/close/reject events |
| `--movies/--series/--live N` | catalogue size |

`GET /_stats` returns active, peak and rejected stream connections for assertions; `GET /_reset` clears them.

Endpoints: `player_api.php`, `xmltv.php`, `get.php` (M3U), `/live/…(.ts|.m3u8)`, `/movie/…`, `/series/…`,
`/timeshift/…`, `/art/…`, `/tmdb/…` (stand-in for image.tmdb.org) and `/demo/catalog.json.gz`.

Demo artwork is original, rendered by `art/gen_art.swift` from `demo_data.py` and committed:

```bash
python3 demo_data.py > /tmp/spec.json && swift art/gen_art.swift /tmp/spec.json art/out
```

Tests: `python3 -m unittest test_mock`
