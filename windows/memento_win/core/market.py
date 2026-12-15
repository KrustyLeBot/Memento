"""Market data from Yahoo Finance: current prices (kept in a cache file of the device, never synced), the CAGR of the
stock categories (written into the portfolio's projection rates) and the stock-market history of the holdings.

Requests go through `get(url, headers) -> (status, body bytes)`, synchronous, so tests and hosts can replace it.
The Kotlin side (portfolio/Market.kt) does the same.
"""
from __future__ import annotations

import json
import time
import urllib.error
import urllib.parse
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path

from . import atomic
from .finance import round2
from .portfolio import Portfolio, Quote, category_key, now_iso, ticker_key

# Yahoo rejects requests without a browser-like User-Agent, throttles bursts and sometimes only one host answers.
HEADERS = {"User-Agent": "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36", "Accept": "application/json"}
HOSTS = ("query1.finance.yahoo.com", "query2.finance.yahoo.com")
TIMEOUT = 20
PARALLEL = 4

# History ranges: Yahoo's range and interval, and whether points are hours or exchange days.
RANGES = {
    "1S": ("5d", "1h", "hour"),
    "1M": ("1mo", "1d", "day"),
    "3M": ("3mo", "1d", "day"),
    "1A": ("1y", "1d", "day"),
    "5A": ("5y", "1wk", "day"),
}


class MarketError(Exception):
    pass


def urllib_get(url: str, headers: dict) -> tuple[int, bytes]:
    request = urllib.request.Request(url, headers=headers)
    try:
        with urllib.request.urlopen(request, timeout=TIMEOUT) as response:
            return response.status, response.read()
    except urllib.error.HTTPError as error:
        return error.code, error.read()
    except (urllib.error.URLError, TimeoutError, OSError) as error:
        raise MarketError(f"réseau indisponible ({getattr(error, 'reason', error)})") from None


def _chart(get, ticker: str, query: str) -> dict:
    failure: Exception | None = None
    for host in HOSTS:
        url = f"https://{host}/v8/finance/chart/{urllib.parse.quote(ticker, safe='')}?{query}"
        try:
            status, body = get(url, HEADERS)
            if status == 429:
                raise MarketError(f"Yahoo refuse les requêtes trop nombreuses pour {ticker}, réessaie dans une minute")
            try:
                parsed = json.loads(body)
            except ValueError:
                raise MarketError(f"réponse illisible pour {ticker} (HTTP {status})") from None
            chart = parsed.get("chart") or {}
            if chart.get("error"):
                raise MarketError(f"{ticker} : {chart['error'].get('description', 'erreur Yahoo')}")
            result = (chart.get("result") or [None])[0]
            if not result:
                raise MarketError(f"aucune donnée pour {ticker}")
            return result
        except MarketError as error:
            failure = failure or error
            if "not found" in str(error).lower() or "no data found" in str(error).lower():
                break
    raise failure  # type: ignore[misc]


def _quote_series(result: dict, key: str) -> list:
    return ((result.get("indicators") or {}).get("quote") or [{}])[0].get(key) or []


def fetch_quote(get, ticker: str) -> Quote:
    r = _chart(get, ticker, "range=1d&interval=1d")
    meta = r.get("meta") or {}
    opens = _quote_series(r, "open")
    return Quote(float(meta.get("regularMarketPrice") or 0), str(meta.get("currency") or ""),
                 float(opens[0] or 0) if opens else 0.0)


def cagr_from_series(timestamps: list, closes: list, ticker: str = "") -> tuple[float, int]:
    """(CAGR %, years) over the longest span of valid closes; at least one year of history."""
    valid = [i for i, c in enumerate(closes) if c and c > 0]
    if len(timestamps) < 2 or len(valid) < 2:
        raise MarketError(f"données insuffisantes pour {ticker}")
    first, last = valid[0], valid[-1]
    years = (timestamps[last] - timestamps[first]) / 3600 / 8760
    if years < 1:
        raise MarketError(f"moins d'un an d'historique pour {ticker}")
    return ((closes[last] / closes[first]) ** (1 / years) - 1) * 100, round(years)


def fetch_cagr(get, ticker: str) -> tuple[float, int]:
    r = _chart(get, ticker, "range=max&interval=1mo")
    return cagr_from_series(r.get("timestamp") or [], _quote_series(r, "close"), ticker)


@dataclass
class Closes:
    ticker: str
    timestamps: list[int]
    closes: list[float | None]
    gmtoffset: int


def fetch_closes(get, ticker: str, range_: str, interval: str) -> Closes:
    r = _chart(get, ticker, f"range={range_}&interval={interval}")
    return Closes(ticker, list(r.get("timestamp") or []), list(_quote_series(r, "close")),
                  int((r.get("meta") or {}).get("gmtoffset") or 0))


def map_limited(items: list, fn) -> list:
    """fn over items, PARALLEL at a time: [(value, None) | (None, error)] in the same order."""
    def run(item):
        try:
            return fn(item), None
        except Exception as error:  # noqa: BLE001 (one failed ticker never stops the others)
            return None, error
    if not items:
        return []
    with ThreadPoolExecutor(max_workers=min(PARALLEL, len(items))) as pool:
        return list(pool.map(run, items))


# ---- prices cache (one file per device) ----

@dataclass
class Prices:
    quotes: dict[str, Quote] = field(default_factory=dict)
    last_refresh: str | None = None  # ISO instant of the last successful refresh

    @staticmethod
    def load(path: Path) -> "Prices":
        try:
            data = json.loads(Path(path).read_text("utf-8"))
        except (OSError, ValueError):
            return Prices()
        quotes = {}
        for t, q in (data.get("ticker_prices") or {}).items():
            if isinstance(q, dict):
                quotes[t] = Quote(float(q.get("price") or 0), str(q.get("currency") or ""), float(q.get("day_open") or 0))
        return Prices(quotes, data.get("last_refresh"))

    def save(self, path: Path) -> None:
        body = {"ticker_prices": {t: {"price": q.price, "currency": q.currency, "day_open": q.day_open}
                                  for t, q in self.quotes.items()}, "last_refresh": self.last_refresh}
        atomic.write_text(Path(path), json.dumps(body, indent=2) + "\n")

    def stale(self, now: datetime | None = None) -> bool:
        """Prices refresh once per calendar day (local time)."""
        if not self.last_refresh:
            return True
        try:
            last = datetime.fromisoformat(self.last_refresh.replace("Z", "+00:00"))
        except ValueError:
            return True
        now = now or datetime.now(timezone.utc)
        return last.astimezone().date() != now.astimezone().date()


def refresh_prices(get, p: Portfolio, prices: Prices) -> None:
    """New quotes for every ticker. Unknown tickers are skipped; when every request fails (offline) MarketError is
    raised and nothing is recorded, so the next launch retries."""
    tickers = p.tickers()
    if tickers:
        results = map_limited(tickers, lambda t: fetch_quote(get, t))
        fresh = {t: q for t, (q, _) in zip(tickers, results) if q is not None}
        if not fresh:
            error = next(e for _, e in results if e is not None)
            raise MarketError(f"actualisation impossible : {error}")
        prices.quotes.update(fresh)
    prices.last_refresh = now_iso()


def refresh_cagrs(get, p: Portfolio) -> bool:
    """One CAGR per category (its ticker with the longest history) and per uncategorised stock ticker, upserted in
    the projection rates (overrides kept). True when a rate was written."""
    tickers = p.tickers(bourse_only=True)
    results = dict(zip(tickers, map_limited(tickers, lambda t: fetch_cagr(get, t))))
    best: dict[str, tuple[float, int, str]] = {}
    changed = False
    for t, (res, _) in results.items():
        if res is None:
            continue
        cat = p.categories.get(t)
        if cat:
            if cat not in best or res[1] > best[cat][1]:
                best[cat] = (res[0], res[1], t)
        else:
            p.upsert_rate(ticker_key(t), f"{t} ({res[1]} ans)", round2(res[0]),
                          f"https://finance.yahoo.com/quote/{t}/history/")
            changed = True
    for cat, (cagr, years, t) in best.items():
        p.upsert_rate(category_key(cat), f"{cat} ({years} ans)", round2(cagr),
                      f"https://finance.yahoo.com/quote/{t}/history/")
        changed = True
    return changed


def needs_cagrs(p: Portfolio) -> bool:
    """Stock tickers without any computed rate: the first refresh fills them."""
    return any(p.rate(p.holding_rate_key(t)) is None for t in p.tickers(bourse_only=True))


# ---- history ----

@dataclass
class Series:
    label: str
    tickers: list[str]
    values: list[float]


@dataclass
class History:
    range: str
    x: list[int]  # epoch ms: UTC midnight of the exchange's day, or the hour
    total: list[float]
    series: list[Series]
    missing: list[str]


def bourse_groups(p: Portfolio) -> list[tuple[str, list[tuple[str, float]]]]:
    """Stock holdings, shares summed per ticker, grouped by category (or the ticker itself), sorted by label."""
    shares: dict[str, float] = {}
    for a in p.assets:
        if a.type == "bourse":
            for h in a.holdings:
                if h.ticker and h.shares > 0:
                    shares[h.ticker] = shares.get(h.ticker, 0.0) + h.shares
    groups: dict[str, list[tuple[str, float]]] = {}
    for t, n in shares.items():
        groups.setdefault(p.categories.get(t) or t, []).append((t, n))
    return [(label, sorted(hs)) for label, hs in sorted(groups.items())]


def _slot(ts: int, gmtoffset: int, step: str) -> int:
    if step == "hour":
        return ts // 3600 * 3600 * 1000
    local = datetime.fromtimestamp(ts + gmtoffset, timezone.utc)
    return int(datetime(local.year, local.month, local.day, tzinfo=timezone.utc).timestamp() * 1000)


def build_history(range_: str, groups, quotes: list[Closes], step: str) -> History:
    """Every ticker aligned on the union of their slots, shares × close summed. A slot without a quote keeps the last
    close (the first one before the first quote), so a line never drops to zero."""
    per: dict[str, dict[int, float]] = {}
    slots: set[int] = set()
    for q in quotes:
        by: dict[int, float] = {}
        for ts, c in zip(q.timestamps, q.closes):
            if c is None or not c > 0:
                continue
            s = _slot(ts, q.gmtoffset, step)
            by[s] = c
            slots.add(s)
        if by:
            per[q.ticker] = by
    x = sorted(slots)
    filled: dict[str, list[float]] = {}
    for t, by in per.items():
        last = by[next(s for s in x if s in by)]
        row = []
        for s in x:
            last = by.get(s, last)
            row.append(last)
        filled[t] = row
    series = []
    for label, holdings in groups:
        known = [(t, n) for t, n in holdings if t in filled]
        if known:
            series.append(Series(label, [t for t, _ in known],
                                 [sum(n * filled[t][i] for t, n in known) for i in range(len(x))]))
    total = [sum(s.values[i] for s in series) for i in range(len(x))]
    missing = [t for _, hs in groups for t, _ in hs if t not in filled]
    return History(range_, x, total, series, missing)


class HistoryCache:
    """Histories kept 10 minutes in memory, dropped as soon as a position changes; never written to disk."""

    TTL = 600

    def __init__(self):
        self._entries: dict[str, tuple[float, str, History]] = {}

    def get(self, get, p: Portfolio, range_: str) -> History:
        if range_ not in RANGES:
            raise ValueError(f"période inconnue : {range_}")
        groups = bourse_groups(p)
        if not groups:
            return History(range_, [], [], [], [])
        key = repr(groups)
        hit = self._entries.get(range_)
        if hit and hit[1] == key and time.time() - hit[0] < self.TTL:
            return hit[2]
        yrange, interval, step = RANGES[range_]
        tickers = [t for _, hs in groups for t, _ in hs]
        results = map_limited(tickers, lambda t: fetch_closes(get, t, yrange, interval))
        quotes = [q for q, _ in results if q is not None]
        if not quotes:
            error = next(e for _, e in results if e is not None)
            raise MarketError(f"historique indisponible : {error}")
        h = build_history(range_, groups, quotes, step)
        self._entries[range_] = (time.time(), key, h)
        return h


def history_stats(values: list[float], lo: int, hi: int) -> tuple[float, float, float, float | None]:
    """(start, end, difference, change %) between two indices of a series."""
    start, end = values[lo], values[hi]
    return start, end, end - start, ((end - start) / start * 100 if start > 0 else None)

