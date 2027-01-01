"""US streaming availability from Movie of the Night (Streaming Availability API v4).

Runs only in the daily TheTVDB catalogue build. Keeps a durable gzipped JSON cache between runs so
changes and service backfills stay inside the free tier's monthly request cap (1,000/month, hard
limit 900 by default). Each run spends
what is left of that cap on the backfill, after reserving the daily changes calls until the quota
resets: pass 1 covers titles released 2024 or later on every service, pass 2 the older ones. Never takes images from this API and never logs or commits MOTN_API_KEY.
"""
from __future__ import annotations

from datetime import datetime, timezone
from email.utils import parsedate_to_datetime
import gzip
import json
import math
from pathlib import Path
import re
import sys
import time
from typing import Any, Callable, Dict, Iterable, List, Optional, Sequence, Set, Tuple
import urllib.error
import urllib.parse
import urllib.request

from build_snapshot import ProviderBits

MOTN_HOST = "api.movieofthenight.com"
MOTN_BASE_PATH = "/v4"
COUNTRY = "us"
CACHE_VERSION = 1

DEFAULT_MONTHLY_BUDGET = 900
# Daily changes requests held back per remaining day until a run has measured the real number.
DEFAULT_CHANGES_PER_DAY = 6
MIN_CHANGES_PER_DAY = 2  # one "new" and one "removed" page
RECENT_YEAR = 2024
BACKFILL_PASSES: Tuple[Tuple[int, Dict[str, int]], ...] = (
    (1, {"year_min": RECENT_YEAR}),
    (2, {"year_max": RECENT_YEAR - 1}),
)
SHOW_TYPES = ("movie", "series")
DEFAULT_MAX_ADDS = 200
# The API goes back 31 days from the moment of each request, so later pages need a day to spare
CHANGES_LOOKBACK_DAYS = 30
ALLOWED_OPTION_TYPES = frozenset({"subscription", "free"})
REQUEST_TIMEOUT_S = 25

# US catalog service id -> ProviderBits bit. Services not listed (e.g. rent/buy stores or unsupported
# networks like FX/FXX) are skipped.
CATALOG_SERVICE_BITS: Dict[str, int] = {
    "netflix": ProviderBits.NETFLIX,
    "hbo": ProviderBits.HBO_MAX,
    "max": ProviderBits.HBO_MAX,
    "apple": ProviderBits.APPLE_TV,
    "disney": ProviderBits.DISNEY_PLUS,
    "prime": ProviderBits.PRIME_VIDEO,
    "hulu": ProviderBits.HULU,
    "paramount": ProviderBits.PARAMOUNT_PLUS,
    "peacock": ProviderBits.PEACOCK,
    "starz": ProviderBits.PRESTIGE_CABLE,
    "showtime": ProviderBits.PRESTIGE_CABLE,
    "amc": ProviderBits.PRESTIGE_CABLE,
}

# Backfill order: Netflix first, then the remaining major US SVOD services.
BACKFILL_SERVICES: Tuple[Tuple[str, int], ...] = (
    ("netflix", ProviderBits.NETFLIX),
    ("hbo", ProviderBits.HBO_MAX),
    ("apple", ProviderBits.APPLE_TV),
    ("disney", ProviderBits.DISNEY_PLUS),
    ("prime", ProviderBits.PRIME_VIDEO),
    ("hulu", ProviderBits.HULU),
    ("paramount", ProviderBits.PARAMOUNT_PLUS),
    ("peacock", ProviderBits.PEACOCK),
    ("starz", ProviderBits.PRESTIGE_CABLE),
)

# Which canonical service ids must finish a backfill pass before a ProviderBits bit switches from union
# with TheTVDB studio/network bits to availability-only (so departed titles are removed).
BIT_SERVICES: Dict[int, Tuple[str, ...]] = {}
for _service, _bit in BACKFILL_SERVICES:
    BIT_SERVICES.setdefault(_bit, ())
    BIT_SERVICES[_bit] = (*BIT_SERVICES[_bit], _service)

_IMDB_RE = re.compile(r"^tt\d{5,12}$", re.I)
_TMDB_RE = re.compile(r"^(?:(movie|tv)/)?([1-9]\d{0,8})$", re.I)
_TVDB_ID_BASE = 1_000_000_000


class MotnError(RuntimeError):
    """Non-fatal error while calling the Streaming Availability API."""


def _billing_month(now_ts: int) -> str:
    return datetime.fromtimestamp(now_ts, tz=timezone.utc).strftime("%Y-%m")


def _clean_imdb(value: Any) -> str:
    text = str(value or "").strip().lower()
    return text if _IMDB_RE.match(text) else ""


def _parse_tmdb(value: Any, show_type: Any = "") -> Tuple[str, str]:
    """Return (media_type 'M'|'S', numeric id) or ('', '')."""
    text = str(value or "").strip()
    match = _TMDB_RE.match(text)
    if not match:
        return ("", "")
    prefix, num = (match.group(1) or "").lower(), match.group(2)
    kind = str(show_type or "").strip().lower()
    if prefix == "movie" or kind == "movie":
        return ("M", num)
    if prefix == "tv" or kind in ("series", "tv"):
        return ("S", num)
    return ("", num)


def _media_type(show: Dict[str, Any]) -> str:
    kind = str(show.get("showType") or show.get("type") or "").strip().lower()
    if kind == "movie":
        return "M"
    if kind in ("series", "tv"):
        return "S"
    media, _ = _parse_tmdb(show.get("tmdbId"))
    return media


def _extract_service_id(value: Any) -> str:
    """Normalize a catalog/service id like 'netflix.subscription' or {'id': 'netflix'} -> 'netflix'."""
    if isinstance(value, dict):
        raw = str(value.get("id") or "")
    else:
        raw = str(value or "")
    return raw.split(".", 1)[0].strip().lower()


def _extract_option_type(option: Dict[str, Any]) -> str:
    return str(option.get("type") or "").strip().lower()


def empty_cache(now_ts: int) -> Dict[str, Any]:
    return {
        "version": CACHE_VERSION,
        "billing_month": _billing_month(now_ts),
        "requests_used": 0,
        "quota_granted": 0,
        "quota_reset_at": 0,
        "changes_per_day": DEFAULT_CHANGES_PER_DAY,
        "changes_pages": 0,
        "changes_days": 0,
        "last_quota_headers": {},
        "changes_since": 0,
        "changes_target_to": 0,
        "changes_phase": "new",
        "changes_cursor": "",
        "backfill": {},
        "entries": {},
    }


def load_cache(path: Optional[Path], now_ts: Optional[int] = None) -> Dict[str, Any]:
    ts = int(now_ts if now_ts is not None else time.time())
    if path is None or not path.is_file():
        return empty_cache(ts)
    try:
        data = json.loads(gzip.decompress(path.read_bytes()))
    except (OSError, EOFError, ValueError):
        return empty_cache(ts)
    if not isinstance(data, dict) or data.get("version") != CACHE_VERSION:
        return empty_cache(ts)
    cache = empty_cache(ts)
    cache.update(data)
    if not isinstance(cache.get("entries"), dict):
        cache["entries"] = {}
    if not isinstance(cache.get("backfill"), dict):
        cache["backfill"] = {}
    if not isinstance(cache.get("last_quota_headers"), dict):
        cache["last_quota_headers"] = {}
    _roll_month(cache, ts)
    return cache


def save_cache(path: Optional[Path], cache: Dict[str, Any]) -> None:
    if path is None:
        return
    path.parent.mkdir(parents=True, exist_ok=True)
    payload = json.dumps(cache, separators=(",", ":"), ensure_ascii=False, sort_keys=True)
    path.write_bytes(gzip.compress(payload.encode("utf-8")))


def _roll_month(cache: Dict[str, Any], now_ts: int) -> None:
    """Zero the count when the quota resets: at the reported time, else at the calendar month."""
    month = _billing_month(now_ts)
    reset_at = int(cache.get("quota_reset_at") or 0)
    if reset_at > 0:
        if now_ts < reset_at:
            return
    elif cache.get("billing_month") == month:
        return
    cache["billing_month"] = month
    cache["requests_used"] = 0
    cache["quota_reset_at"] = 0
    cache["quota_granted"] = 0
    cache["last_quota_headers"] = {}


def _canonical_key(imdb_id: str, media_type: str, tmdb_id: str) -> str:
    if imdb_id:
        return f"im:{imdb_id}"
    if tmdb_id:
        return f"tm:{media_type or '?'}:{tmdb_id}"
    return ""


def _find_or_create_entry(
    entries: Dict[str, Any],
    imdb_id: str,
    media_type: str,
    tmdb_id: str,
    title: str = "",
) -> Optional[Dict[str, Any]]:
    key = _canonical_key(imdb_id, media_type, tmdb_id)
    if not key:
        return None
    entry = entries.get(key)
    # If we previously stored this title by TMDB id and now know its IMDb id, merge it forward.
    if entry is None and imdb_id and tmdb_id:
        for alt in (f"tm:{media_type}:{tmdb_id}", f"tm:?:{tmdb_id}"):
            if alt in entries:
                entry = entries.pop(alt)
                entries[key] = entry
                break
    if entry is None:
        entry = {"im": imdb_id, "tm": tmdb_id, "t": media_type, "ti": title, "services": {}}
        entries[key] = entry
    else:
        if imdb_id and not entry.get("im"):
            entry["im"] = imdb_id
        if tmdb_id and not entry.get("tm"):
            entry["tm"] = tmdb_id
        if media_type and not entry.get("t"):
            entry["t"] = media_type
        if title and not entry.get("ti"):
            entry["ti"] = title
        if not isinstance(entry.get("services"), dict):
            entry["services"] = {}
    return entry


def record_availability(
    cache: Dict[str, Any],
    *,
    service: str,
    imdb_id: str,
    media_type: str,
    tmdb_id: str,
    title: str = "",
    added_ts: int = 0,
    removed_ts: int = 0,
) -> bool:
    """Record a service addition or removal. Returns True if an entry was updated."""
    svc = _extract_service_id(service)
    if svc not in CATALOG_SERVICE_BITS:
        return False
    im = _clean_imdb(imdb_id)
    mt, tm = _parse_tmdb(tmdb_id, "movie" if media_type == "M" else "series" if media_type == "S" else "")
    mt = media_type or mt
    entry = _find_or_create_entry(cache["entries"], im, mt, tm, title)
    if entry is None:
        return False
    services = entry["services"]
    state = services.setdefault(svc, {"added": 0, "removed": 0})
    changed = False
    if added_ts > 0:
        if state.get("removed", 0) > 0 and added_ts >= state["removed"]:
            state["added"] = added_ts
            state["removed"] = 0
            changed = True
        elif state.get("removed", 0) == 0:
            prev = state.get("added", 0)
            if prev == 0 or added_ts < prev:
                state["added"] = added_ts
                changed = True
    if removed_ts > 0:
        if removed_ts >= state.get("removed", 0) and removed_ts >= state.get("added", 0):
            state["removed"] = removed_ts
            changed = True
    return changed


def is_active_on(state: Dict[str, Any]) -> bool:
    added = int(state.get("added") or 0)
    removed = int(state.get("removed") or 0)
    return added > 0 and (removed == 0 or added > removed)


def active_mask(entry: Dict[str, Any]) -> int:
    mask = 0
    for svc, state in (entry.get("services") or {}).items():
        if isinstance(state, dict) and is_active_on(state):
            mask |= CATALOG_SERVICE_BITS.get(svc, 0)
    return mask


def _stream_key(service: str, show_type: str, pass_number: int) -> str:
    return f"{service}.{show_type}.{pass_number}"


def service_finished(cache: Dict[str, Any], service: str, pass_number: int) -> bool:
    backfill = cache.get("backfill") or {}
    return all((backfill.get(_stream_key(service, kind, pass_number)) or {}).get("done") for kind in SHOW_TYPES)


def complete_bits(cache: Dict[str, Any], year: int = 0) -> int:
    """ProviderBits bits that availability alone decides for a title released in `year`.

    From 2024 on, pass 1 is enough; older or undated titles also need pass 2.
    """
    passes = (1,) if year >= RECENT_YEAR else (1, 2)
    mask = 0
    for bit, services in BIT_SERVICES.items():
        if services and all(service_finished(cache, svc, n) for svc in services for n in passes):
            mask |= bit
    return mask


class MotnClient:
    """Minimal HTTPS client for Movie of the Night's Streaming Availability API (v4)."""

    host = MOTN_HOST
    base_path = MOTN_BASE_PATH

    def __init__(self, api_key: str) -> None:
        if not api_key:
            raise ValueError("MOTN_API_KEY is empty")
        self._api_key = api_key
        self.requests_made = 0
        self.errors = 0
        self.last_quota_headers: Dict[str, str] = {}

    def get_json(self, path: str, params: Optional[Dict[str, Any]] = None) -> Dict[str, Any]:
        query = urllib.parse.urlencode(
            {k: v for k, v in (params or {}).items() if v is not None and v != ""},
            doseq=True,
        )
        url = f"https://{self.host}{self.base_path}{path}"
        if query:
            url = f"{url}?{query}"
        request = urllib.request.Request(
            url,
            headers={
                "Accept": "application/json",
                "User-Agent": "SlateSnapshotBuilder/1.0",
                "X-API-Key": self._api_key,
            },
        )
        self.requests_made += 1
        self.last_quota_headers = {}
        try:
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_S) as response:
                self._capture_quota_headers(response.headers)
                body = json.load(response)
        except urllib.error.HTTPError as error:
            self.errors += 1
            if error.headers is not None:
                self._capture_quota_headers(error.headers)
            try:
                reason = " ".join(error.read().decode("utf-8", "replace").split())[:200]
            except Exception:
                reason = ""
            raise MotnError(f"HTTP {error.code} on {path}" + (f": {reason}" if reason else "")) from None
        except (urllib.error.URLError, TimeoutError, OSError, ValueError) as error:
            self.errors += 1
            raise MotnError(f"{type(error).__name__} on {path}") from None
        if not isinstance(body, dict):
            self.errors += 1
            raise MotnError(f"unexpected response shape on {path}")
        return body

    def _capture_quota_headers(self, headers: Any) -> None:
        items = headers.items() if hasattr(headers, "items") else ()
        captured = {
            str(k).lower(): str(v)
            for k, v in items
            if "ratelimit" in str(k).lower() or "quota" in str(k).lower()
        }
        if captured:
            self.last_quota_headers = captured


def _header_int(headers: Dict[str, str], name: str) -> Optional[int]:
    try:
        return int(float(headers.get(name, "")))
    except (ValueError, OverflowError):
        return None


def _parse_reset(value: str, now_ts: int) -> int:
    """x-quota-reset as an epoch second: accepts epoch s or ms, seconds from now, or a date. 0 if unreadable."""
    text = str(value or "").strip()
    if not text:
        return 0
    try:
        number = float(text)
    except ValueError:
        try:
            parsed = datetime.fromisoformat(text.replace("Z", "+00:00"))
        except ValueError:
            try:
                parsed = parsedate_to_datetime(text)
            except (TypeError, ValueError):
                return 0
        if parsed.tzinfo is None:
            parsed = parsed.replace(tzinfo=timezone.utc)
        return int(parsed.timestamp())
    if not math.isfinite(number) or number <= 0:
        return 0
    if number > 1e11:
        return int(number / 1000)
    if number > 1e9:
        return int(number)
    return now_ts + int(number)


def _record_budget_call(cache: Dict[str, Any], client: Any, now_ts: int) -> None:
    headers = getattr(client, "last_quota_headers", None)
    headers = dict(headers) if isinstance(headers, dict) else {}
    used = _header_int(headers, "x-quota-used")
    cache["requests_used"] = used if used is not None else int(cache.get("requests_used") or 0) + 1
    granted = _header_int(headers, "x-quota-granted")
    if granted is not None and granted > 0:
        cache["quota_granted"] = granted
    reset_at = _parse_reset(headers.get("x-quota-reset", ""), now_ts)
    if reset_at > now_ts:
        cache["quota_reset_at"] = reset_at
    if headers:
        cache["last_quota_headers"] = headers


def _limit(cache: Dict[str, Any], budget_limit: int) -> int:
    granted = int(cache.get("quota_granted") or 0)
    return min(int(budget_limit), granted) if granted > 0 else int(budget_limit)


def _remaining_budget(cache: Dict[str, Any], budget_limit: int) -> int:
    return max(0, _limit(cache, budget_limit) - int(cache.get("requests_used") or 0))


def _changes_reserve(cache: Dict[str, Any], now_ts: int) -> int:
    """Requests to hold back for the daily runs still to come before the quota resets."""
    reset_at = int(cache.get("quota_reset_at") or 0)
    if reset_at <= now_ts:
        today = datetime.fromtimestamp(now_ts, tz=timezone.utc)
        year, month = (today.year + 1, 1) if today.month == 12 else (today.year, today.month + 1)
        reset_at = int(datetime(year, month, 1, tzinfo=timezone.utc).timestamp())
    runs_left = max(0, math.ceil((reset_at - now_ts) / 86400) - 1)
    per_day = max(MIN_CHANGES_PER_DAY, int(cache.get("changes_per_day") or DEFAULT_CHANGES_PER_DAY))
    return runs_left * per_day


def _record_show_options(
    cache: Dict[str, Any],
    show: Dict[str, Any],
    now_ts: int,
    *,
    only_service: str = "",
) -> int:
    if not isinstance(show, dict):
        return 0
    im = _clean_imdb(show.get("imdbId"))
    mt = _media_type(show)
    tm_mt, tm = _parse_tmdb(show.get("tmdbId"), show.get("showType") or show.get("type") or "")
    mt = mt or tm_mt
    title = str(show.get("title") or "").strip()
    options = ((show.get("streamingOptions") or {}).get(COUNTRY)) or []
    updated = 0
    if options and isinstance(options, list):
        for option in options:
            if not isinstance(option, dict):
                continue
            if _extract_option_type(option) not in ALLOWED_OPTION_TYPES:
                continue
            svc = _extract_service_id(option.get("service"))
            if svc not in CATALOG_SERVICE_BITS:
                continue
            if only_service and svc != only_service:
                continue
            ts = int(option.get("availableSince") or now_ts)
            if record_availability(
                cache, service=svc, imdb_id=im, media_type=mt, tmdb_id=tm, title=title, added_ts=ts,
            ):
                updated += 1
    elif only_service:
        # Backfill query already filtered by subscription/free on `only_service`.
        if record_availability(
            cache, service=only_service, imdb_id=im, media_type=mt, tmdb_id=tm, title=title, added_ts=now_ts,
        ):
            updated += 1
    return updated


def _record_change(
    cache: Dict[str, Any],
    change: Dict[str, Any],
    shows_by_id: Dict[str, Dict[str, Any]],
    change_type: str,
    now_ts: int,
) -> int:
    if not isinstance(change, dict):
        return 0
    opt_type = str(change.get("streamingOptionType") or "").strip().lower()
    if opt_type and opt_type not in ALLOWED_OPTION_TYPES:
        return 0
    svc = _extract_service_id(change.get("service"))
    if svc not in CATALOG_SERVICE_BITS:
        return 0
    show_id = str(change.get("showId") or "").strip()
    show = shows_by_id.get(show_id) or change.get("show") or {}
    im = _clean_imdb(show.get("imdbId") or change.get("imdbId"))
    mt = _media_type(show) or _media_type(change)
    tm_mt, tm = _parse_tmdb(show.get("tmdbId") or change.get("tmdbId"), show.get("showType") or "")
    mt = mt or tm_mt
    title = str(show.get("title") or "").strip()
    ts = int(change.get("timestamp") or now_ts)
    if change_type == "removed":
        return 1 if record_availability(
            cache, service=svc, imdb_id=im, media_type=mt, tmdb_id=tm, title=title, removed_ts=ts,
        ) else 0
    return 1 if record_availability(
        cache, service=svc, imdb_id=im, media_type=mt, tmdb_id=tm, title=title, added_ts=ts,
    ) else 0


def sync_changes(
    client: Any,
    cache: Dict[str, Any],
    *,
    now_ts: int,
    budget_limit: int = DEFAULT_MONTHLY_BUDGET,
) -> Dict[str, Any]:
    """Fetch new and removed US catalog changes via /v4/changes (resumable across runs)."""
    _roll_month(cache, now_ts)
    floor_ts = now_ts - CHANGES_LOOKBACK_DAYS * 86400
    last_since = int(cache.get("changes_since") or 0)
    from_ts = max(floor_ts, last_since) if last_since > 0 else floor_ts
    target_to = int(cache.get("changes_target_to") or 0) or now_ts
    if not int(cache.get("changes_target_to") or 0):
        cache["changes_pages"] = 0
        cache["changes_days"] = max(1, math.ceil((target_to - from_ts) / 86400))
    cache["changes_target_to"] = target_to

    catalogs = ",".join(f"{svc}.subscription,{svc}.free" for svc, _ in BACKFILL_SERVICES)
    pages = 0
    updates = 0
    error = ""
    phases = ("new", "removed")
    start_phase = cache.get("changes_phase") if cache.get("changes_phase") in phases else "new"

    for phase in phases[phases.index(start_phase):]:
        cache["changes_phase"] = phase
        cursor = str(cache.get("changes_cursor") or "")
        while True:
            if _remaining_budget(cache, budget_limit) <= 0:
                return {"pages": pages, "updates": updates, "done": False, "budget_exhausted": True, "error": error}
            params: Dict[str, Any] = {
                "country": COUNTRY,
                "change_type": phase,
                "item_type": "show",
                "catalogs": catalogs,
                "from": from_ts,
                "to": target_to,
                "order_direction": "asc",
            }
            if cursor:
                params["cursor"] = cursor
            try:
                body = client.get_json("/changes", params)
            except MotnError as exc:
                _record_budget_call(cache, client, now_ts)
                return {"pages": pages, "updates": updates, "done": False, "budget_exhausted": False, "error": str(exc)}
            _record_budget_call(cache, client, now_ts)
            pages += 1
            cache["changes_pages"] = int(cache.get("changes_pages") or 0) + 1

            shows_raw = body.get("shows") or {}
            if isinstance(shows_raw, list):
                shows_by_id = {str(s.get("id") or ""): s for s in shows_raw if isinstance(s, dict)}
            elif isinstance(shows_raw, dict):
                shows_by_id = shows_raw
            else:
                shows_by_id = {}

            for change in body.get("changes") or []:
                updates += _record_change(cache, change, shows_by_id, phase, now_ts)

            has_more = bool(body.get("hasMore"))
            next_cursor = str(body.get("nextCursor") or "")
            if has_more and next_cursor and next_cursor != cursor:
                cursor = next_cursor
                cache["changes_cursor"] = cursor
            else:
                cache["changes_cursor"] = ""
                break

    cache["changes_per_day"] = math.ceil(
        int(cache.get("changes_pages") or 0) / max(1, int(cache.get("changes_days") or 1))
    )
    cache["changes_since"] = target_to
    cache["changes_target_to"] = 0
    cache["changes_phase"] = "new"
    cache["changes_cursor"] = ""
    return {"pages": pages, "updates": updates, "done": True, "budget_exhausted": False, "error": error}


def _off_year(show: Any, pass_number: int) -> bool:
    if not isinstance(show, dict):
        return False
    year = int(show.get("releaseYear") or show.get("firstAirYear") or 0)
    return year > 0 and (year >= RECENT_YEAR) != (pass_number == 1)


def sync_backfill(
    client: Any,
    cache: Dict[str, Any],
    *,
    now_ts: int,
    budget_limit: int = DEFAULT_MONTHLY_BUDGET,
    max_pages: Optional[int] = None,
) -> Dict[str, Any]:
    """Backfill titles per service and type via /v4/shows/search/filters, newest first.

    Pass 1 (2024 onward) finishes for every service before pass 2 (older) starts. Stops at the
    budget less the changes reserve, and resumes from the saved cursors.
    """
    _roll_month(cache, now_ts)
    backfill = cache.setdefault("backfill", {})
    result: Dict[str, Any] = {"pages": 0, "updates": 0, "off_year": 0, "budget_exhausted": False, "error": ""}
    streams = [
        (svc, kind, number, years)
        for number, years in BACKFILL_PASSES
        for svc, _ in BACKFILL_SERVICES
        for kind in SHOW_TYPES
    ]

    for svc, kind, number, years in streams:
        state = backfill.setdefault(_stream_key(svc, kind, number), {"cursor": "", "done": False, "pages": 0})
        while not state.get("done"):
            if max_pages is not None and result["pages"] >= max_pages:
                return result
            if _remaining_budget(cache, budget_limit) <= _changes_reserve(cache, now_ts):
                result["budget_exhausted"] = True
                return result
            cursor = str(state.get("cursor") or "")
            params: Dict[str, Any] = {
                "country": COUNTRY,
                "catalogs": f"{svc}.subscription,{svc}.free",
                "show_type": kind,
                "order_by": "release_date",
                "order_direction": "desc",
                "series_granularity": "show",
                **years,
            }
            if cursor:
                params["cursor"] = cursor
            try:
                body = client.get_json("/shows/search/filters", params)
            except MotnError as exc:
                _record_budget_call(cache, client, now_ts)
                result["error"] = str(exc)
                return result
            _record_budget_call(cache, client, now_ts)
            result["pages"] += 1
            state["pages"] = int(state.get("pages") or 0) + 1

            for show in body.get("shows") or []:
                result["off_year"] += _off_year(show, number)
                result["updates"] += _record_show_options(cache, show, now_ts, only_service=svc)

            next_cursor = str(body.get("nextCursor") or "")
            if body.get("hasMore") and next_cursor and next_cursor != cursor:
                state["cursor"] = next_cursor
            else:
                state["cursor"] = ""
                state["done"] = True

    return result


def sync(
    client: Any,
    cache: Dict[str, Any],
    *,
    now_ts: Optional[int] = None,
    budget_limit: int = DEFAULT_MONTHLY_BUDGET,
    backfill_pages: Optional[int] = None,
) -> Dict[str, Any]:
    """Run changes first, then backfill with what the monthly budget can spare."""
    ts = int(now_ts if now_ts is not None else time.time())
    _roll_month(cache, ts)
    calls_before = client.requests_made
    changes = sync_changes(client, cache, now_ts=ts, budget_limit=budget_limit)
    backfill = {"pages": 0, "updates": 0, "off_year": 0, "budget_exhausted": False, "error": ""}
    if changes["done"] and not changes["error"]:
        backfill = sync_backfill(
            client, cache, now_ts=ts, budget_limit=budget_limit, max_pages=backfill_pages,
        )
    return {
        "requests_this_run": client.requests_made - calls_before,
        "requests_used_month": int(cache.get("requests_used") or 0),
        "budget_limit": _limit(cache, budget_limit),
        "reserved_for_changes": _changes_reserve(cache, ts),
        "quota_headers": dict(cache.get("last_quota_headers") or {}),
        "changes": changes,
        "backfill": backfill,
        "pass1_done": [svc for svc, _ in BACKFILL_SERVICES if service_finished(cache, svc, 1)],
        "pass2_done": [svc for svc, _ in BACKFILL_SERVICES if service_finished(cache, svc, 2)],
    }


def _index_entries(cache: Dict[str, Any]) -> Tuple[Dict[str, Dict[str, Any]], Dict[Tuple[str, str], Dict[str, Any]]]:
    by_imdb: Dict[str, Dict[str, Any]] = {}
    by_tmdb: Dict[Tuple[str, str], Dict[str, Any]] = {}
    for entry in (cache.get("entries") or {}).values():
        if not isinstance(entry, dict):
            continue
        im = _clean_imdb(entry.get("im"))
        if im:
            by_imdb[im] = entry
        tm = str(entry.get("tm") or "").strip()
        mt = str(entry.get("t") or "").strip()
        if tm:
            by_tmdb[(mt, tm)] = entry
    return by_imdb, by_tmdb


def match_entry(
    item: Dict[str, Any],
    by_imdb: Dict[str, Dict[str, Any]],
    by_tmdb: Dict[Tuple[str, str], Dict[str, Any]],
) -> Optional[Dict[str, Any]]:
    """Match a catalogue row by IMDb id first, then TMDB id."""
    im = _clean_imdb(item.get("im"))
    if im and im in by_imdb:
        return by_imdb[im]
    item_id = int(item.get("id") or 0)
    if 0 < item_id < _TVDB_ID_BASE:
        mt = str(item.get("t") or "")
        return by_tmdb.get((mt, str(item_id))) or by_tmdb.get(("", str(item_id)))
    return None


def apply_to_items(items: List[Dict[str, Any]], cache: Dict[str, Any]) -> Dict[str, Any]:
    """Merge cached availability into catalogue rows.

    Until a service's backfill covers a title's release year, union availability with its
    studio/network bits. After that, availability decides that bit (removing titles that left).
    """
    entries = cache.get("entries") or {}
    if not entries:
        return {"matched": 0, "updated": 0, "removed_bits": 0, "missing_entries": []}

    by_imdb, by_tmdb = _index_entries(cache)
    matched_ids: Set[int] = set()
    matched = 0
    updated = 0
    removed_bits = 0

    for item in items:
        entry = match_entry(item, by_imdb, by_tmdb)
        old_pm = int(item.get("pm") or 0)
        new_pm = old_pm
        avail = 0
        if entry is not None:
            matched += 1
            matched_ids.add(id(entry))
            avail = active_mask(entry)
        done_mask = complete_bits(cache, int(item.get("y") or 0))
        # Union for incomplete services; replace for complete services.
        new_pm = (old_pm & ~done_mask) | (avail & done_mask) | (avail & ~done_mask)
        if new_pm != old_pm:
            updated += 1
            cleared = old_pm & ~new_pm
            if cleared:
                removed_bits += bin(cleared).count("1")  # int.bit_count needs Python 3.10
            item["pm"] = new_pm

    missing: List[Dict[str, Any]] = []
    for entry in entries.values():
        if not isinstance(entry, dict) or id(entry) in matched_ids:
            continue
        if active_mask(entry) == 0:
            continue
        if entry.get("im") or entry.get("tm"):
            missing.append(entry)

    return {
        "matched": matched,
        "updated": updated,
        "removed_bits": removed_bits,
        "missing_entries": missing,
    }


def log_summary(report: Dict[str, Any], merge_stats: Optional[Dict[str, Any]] = None, added: int = 0) -> None:
    changes = report.get("changes") or {}
    backfill = report.get("backfill") or {}
    parts = [
        f"requests={report.get('requests_this_run', 0)}",
        f"month={report.get('requests_used_month', 0)}/{report.get('budget_limit', DEFAULT_MONTHLY_BUDGET)}",
        f"changes_pages={changes.get('pages', 0)}",
        f"backfill_pages={backfill.get('pages', 0)}",
        f"off_year={backfill.get('off_year', 0)}",
        f"reserved={report.get('reserved_for_changes', 0)}",
        f"pass1_done={','.join(report.get('pass1_done') or ()) or 'none'}",
        f"pass2_done={','.join(report.get('pass2_done') or ()) or 'none'}",
    ]
    quota = report.get("quota_headers") or {}
    if quota:
        parts.append("quota=" + ",".join(f"{k}:{v}" for k, v in sorted(quota.items())))
    if merge_stats:
        parts.append(f"matched={merge_stats.get('matched', 0)}")
        parts.append(f"updated={merge_stats.get('updated', 0)}")
        parts.append(f"removed_bits={merge_stats.get('removed_bits', 0)}")
        parts.append(f"missing={len(merge_stats.get('missing_entries') or ())}")
    if added:
        parts.append(f"added={added}")
    print(f"[motn] {' '.join(parts)}")
    err = changes.get("error") or backfill.get("error")
    if err:
        print(f"[motn] stopped early (non-fatal): {err}", file=sys.stderr)


def fetch_missing_from_tvdb(
    tvdb_client: Any,
    missing_entries: Sequence[Dict[str, Any]],
    artwork_types: Dict[str, List[int]],
    trim_record: Callable[[str, Dict[str, Any], Dict[str, List[int]]], Dict[str, Any]],
    build_item: Callable[[str, Dict[str, Any], int, Any], Optional[Dict[str, Any]]],
    today: Any,
    existing_ids: Set[int],
    *,
    max_adds: int = DEFAULT_MAX_ADDS,
    tail_rank: int = 12000,
    done_mask: Callable[[int], int] = lambda year: 0,
    added_facts: Optional[Dict[Tuple[str, int], Dict[str, Any]]] = None,
) -> List[Dict[str, Any]]:
    """Look up active service titles missing from the catalogue via TheTVDB remote ID search.

    [added_facts] takes what each added row was built from, by (type, id), for the extras and ids files.
    """
    if max_adds <= 0 or not missing_entries:
        return []
    added: List[Dict[str, Any]] = []
    for entry in missing_entries:
        if len(added) >= max_adds:
            break
        remote_id = _clean_imdb(entry.get("im")) or str(entry.get("tm") or "").strip()
        if not remote_id:
            continue
        wanted_type = str(entry.get("t") or "").strip()
        body = tvdb_client.get_json(f"/search/remoteid/{remote_id}")
        if not body or not isinstance(body.get("data"), list):
            continue
        record_type = ""
        tvdb_id = 0
        for row in body["data"]:
            if not isinstance(row, dict):
                continue
            if isinstance(row.get("movie"), dict) and wanted_type in ("", "M"):
                record_type, tvdb_id = "M", int(row["movie"].get("id") or 0)
                break
            if isinstance(row.get("series"), dict) and wanted_type in ("", "S"):
                record_type, tvdb_id = "S", int(row["series"].get("id") or 0)
                break
        if not record_type or tvdb_id <= 0:
            continue
        path = f"/{'movies' if record_type == 'M' else 'series'}/{tvdb_id}/extended"
        detail = tvdb_client.get_json(path, {"meta": "translations"})
        if not detail or not isinstance(detail.get("data"), dict):
            continue
        facts = trim_record(record_type, detail["data"], artwork_types)
        item = build_item(record_type, facts, tail_rank, today)
        if item is None or item["id"] in existing_ids:
            continue
        avail = active_mask(entry)
        old_pm = int(item.get("pm") or 0)
        item["pm"] = (old_pm & ~done_mask(int(item.get("y") or 0))) | avail
        existing_ids.add(item["id"])
        added.append(item)
        if added_facts is not None:
            added_facts[(record_type, item["id"])] = facts
    return added
