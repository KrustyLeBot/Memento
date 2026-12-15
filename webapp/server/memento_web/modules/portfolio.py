"""Portfolio module: net worth, split by asset type and stock category, projection, stock history, accounts and
positions of portfolio/portfolio.json, plus the one-time PersonalDashboard import. Valuation, projection, quotes and
history are the Windows core's (core/portfolio.py, projection.py, market.py), shared with the phone. Quotes are this
server's cache (config dir), never synced, refreshed once a day when a page asks.

GET    /api/portfolio                              the whole state (below), with `stale` when quotes are old
POST   /api/portfolio/refresh                      new quotes and CAGRs, then the state
POST   /api/portfolio/assets                       If-Match; {type, name, value, loan, rate}
PUT    /api/portfolio/assets/{id}                  If-Match; {name, value, loan, rate}
DELETE /api/portfolio/assets/{id}                  If-Match; the state with an `undo` token
PUT    /api/portfolio/assets/{id}/holdings         If-Match; {index|null, ticker, shares, category}
DELETE /api/portfolio/assets/{id}/holdings/{i}     If-Match; with `undo`
PUT    /api/portfolio/rates                        If-Match; {key, override|null}
GET    /api/portfolio/history?range=1A             the stock positions' value over a range
POST   /api/portfolio/import                       {portfolio: text|null, telework: text|null}, only while neither
                                                   file exists
"""
from __future__ import annotations

import copy
from datetime import date

from starlette.concurrency import run_in_threadpool
from starlette.requests import Request
from starlette.responses import JSONResponse
from starlette.routing import Route

from .. import core  # noqa: F401 (puts the Windows core on the path)
from memento_win.core import market, pdimport  # noqa: E402
from memento_win.core import portfolio as pf  # noqa: E402
from memento_win.core.projection import YEARS, project  # noqa: E402
from ..errors import ApiError, bad_request, json_body, not_found
from ..files import require_version
from . import jsonfile

MAX_IMPORT = 5_000_000


def _loan(loan: pf.Loan | None, today: date) -> dict | None:
    if loan is None:
        return None
    return {"start_date": loan.start_date, "duration_months": loan.duration_months, "taeg": loan.taeg,
            "amount_borrowed": loan.amount_borrowed, "monthly": loan.monthly, "remaining": loan.remaining(today)}


def state(p: pf.Portfolio, version: str, prices: market.Prices, root) -> dict:
    today = date.today()
    s = pf.summarize(p, prices.quotes, today)
    proj = project(p, prices.quotes, today)
    xs = [0] + YEARS
    return {
        "version": version, "import_available": pdimport.available(root),
        "last_refresh": prices.last_refresh, "stale": prices.stale() and bool(p.tickers()),
        "types": [{"key": k, "label": v} for k, v in pf.TYPES.items()],
        "ticker_types": list(pf.TICKER_TYPES), "rated_types": list(pf.RATED_TYPES),
        "total": s.total,
        "by_type": [{"key": k, "label": pf.TYPES[k], "value": v} for k, v in s.by_type.items()],
        "by_category": [{"label": k, "value": v} for k, v in s.by_category.items()],
        "assets": [{
            "id": v.asset.id, "type": v.asset.type, "name": v.asset.name, "value": v.value,
            "input_value": v.asset.value, "rate": p.asset_rate(v.asset),
            "loan": _loan(v.asset.loan, today), "loan_monthly": v.loan_monthly,
            "holdings": [{"ticker": h.ticker, "shares": h.shares,
                          "price": prices.quotes[h.ticker].price if h.ticker in prices.quotes else None}
                         for h in v.asset.holdings],
            "lines": [{"index": ln.index, "ticker": ln.ticker, "shares": ln.shares, "price": ln.price,
                       "value": ln.value, "day_change_pct": ln.day_change_pct, "category": ln.category}
                      for ln in v.lines],
        } for v in s.assets],
        "account_rates": [{"asset_id": r.asset_id, "name": r.name, "type": r.type, "key": r.key, "rate": r.rate}
                          for r in s.account_rates],
        "category_rates": [{"label": r.label, "key": r.key, "rate": r.rate, "override": r.override,
                            "source_url": r.source_url} for r in s.category_rates],
        "categories": sorted(set(p.categories.values()), key=str.lower),
        "ticker_categories": dict(p.categories),
        "has_stocks": bool(market.bourse_groups(p)),
        "projection": {
            "years": xs,
            "assets": [{"id": a.id, "name": a.name, "type": a.type, "rate": a.rate,
                        "values": [a.current] + [a.values[y] for y in YEARS]} for a in proj.assets],
            "total": [proj.total(y) for y in xs],
        },
    }


def _number(value, what: str, optional: bool = False) -> float | None:
    if value is None or value == "":
        if optional:
            return None
        raise bad_request(f"{what} invalide")
    if isinstance(value, bool) or not isinstance(value, (int, float)):
        raise bad_request(f"{what} invalide")
    return float(value)


def _loan_of(body) -> pf.Loan | None:
    raw = body.get("loan")
    if raw is None:
        return None
    try:
        start = str(raw["start_date"])
        date.fromisoformat(start)
        months = raw["duration_months"]
        if isinstance(months, bool) or not isinstance(months, int) or months <= 0:
            raise ValueError
        return pf.Loan(start, months, _number(raw["taeg"], "TAEG"), _number(raw["amount_borrowed"], "Montant"))
    except (KeyError, TypeError, ValueError):
        raise bad_request("Prêt invalide : date de début, durée en mois, TAEG et montant") from None


class Portfolio:
    def __init__(self, data):
        self.data = data
        self.histories = market.HistoryCache()

    @property
    def path(self):
        return self.data.root / pf.PATH

    @property
    def prices_path(self):
        return self.data.config.config_dir / "cache" / "portfolio-prices.json"

    @staticmethod
    def http(url: str, headers: dict):
        return market.urllib_get(url, headers)  # looked up at each call: the tests replace it

    def routes(self) -> list[Route]:
        return [
            Route("/api/portfolio", self.get, methods=["GET"]),
            Route("/api/portfolio/refresh", self.refresh, methods=["POST"]),
            Route("/api/portfolio/assets", self.add_asset, methods=["POST"]),
            Route("/api/portfolio/assets/{id:int}", self.update_asset, methods=["PUT"]),
            Route("/api/portfolio/assets/{id:int}", self.delete_asset, methods=["DELETE"]),
            Route("/api/portfolio/assets/{id:int}/holdings", self.set_holding, methods=["PUT"]),
            Route("/api/portfolio/assets/{id:int}/holdings/{index:int}", self.delete_holding, methods=["DELETE"]),
            Route("/api/portfolio/rates", self.set_rate, methods=["PUT"]),
            Route("/api/portfolio/history", self.history, methods=["GET"]),
            Route("/api/portfolio/import", self.import_pd, methods=["POST"]),
        ]

    def _load(self) -> tuple[pf.Portfolio, str]:
        raw, version = jsonfile.read(self.path)
        return pf.Portfolio.parse(raw), version

    def _state(self) -> dict:
        p, version = self._load()
        return state(p, version, market.Prices.load(self.prices_path), self.data.root)

    async def get(self, request: Request) -> JSONResponse:
        return JSONResponse(await self.data.read(self._state))

    # ---- changes ----

    async def _change(self, request: Request, fn, undo: bool = False) -> JSONResponse:
        expected = require_version(request.headers.get("if-match"))

        def run():
            p, _ = self._load()
            try:
                fn(p)
            except KeyError:
                raise not_found("Élément introuvable (supprimé ailleurs ?)") from None
            except (ValueError, IndexError) as error:
                raise bad_request(str(error)) from None
            token = self.data.undo.stash(self.data.root, [pf.PATH]) if undo else None
            version = jsonfile.write(self.path, expected, p.to_json())
            out = state(p, version, market.Prices.load(self.prices_path), self.data.root)
            if token:
                out["undo"] = token
            return out
        return JSONResponse(await self.data.run(run))

    async def add_asset(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        type_ = body.get("type")
        if type_ not in pf.TYPES:
            raise bad_request("Type d'actif inconnu")
        name = str(body.get("name") or "")
        value = _number(body.get("value"), "Valeur", optional=True) or 0.0
        rate = _number(body.get("rate"), "Rendement", optional=True)
        loan = _loan_of(body)
        if type_ == "dette" and loan is None:
            raise bad_request("Prêt invalide : date de début, durée en mois, TAEG et montant")
        return await self._change(request, lambda p: p.add_asset(type_, name, value, loan, rate))

    async def update_asset(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        asset_id = request.path_params["id"]
        name = str(body.get("name") or "")
        value = _number(body.get("value"), "Valeur", optional=True) or 0.0
        rate = _number(body.get("rate"), "Rendement", optional=True)
        loan = _loan_of(body)
        return await self._change(request, lambda p: p.update_asset(asset_id, name, value, loan, rate))

    async def delete_asset(self, request: Request) -> JSONResponse:
        asset_id = request.path_params["id"]
        return await self._change(request, lambda p: p.delete_asset(asset_id), undo=True)

    async def set_holding(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        asset_id = request.path_params["id"]
        index = body.get("index")
        if index is not None and (isinstance(index, bool) or not isinstance(index, int)):
            raise bad_request("Position invalide")
        ticker = pf.clean_ticker(str(body.get("ticker") or ""))
        shares = _number(body.get("shares"), "Nombre de parts")
        if shares < 0:
            raise bad_request("Nombre de parts invalide")
        category = str(body.get("category") or "")

        def fn(p: pf.Portfolio) -> None:
            if p.asset(asset_id).type not in pf.TICKER_TYPES:
                raise ValueError("Ce compte n'a pas de positions")
            p.set_holding(asset_id, index, ticker, shares)
            p.set_category(ticker, category)
        response = await self._change(request, fn)
        if not (await self.data.read(lambda: market.Prices.load(self.prices_path))).quotes.get(ticker):
            response = JSONResponse(await self._refresh())  # a new ticker: its quote (and CAGR) at once
        return response

    async def delete_holding(self, request: Request) -> JSONResponse:
        asset_id, index = request.path_params["id"], request.path_params["index"]
        return await self._change(request, lambda p: p.delete_holding(asset_id, index), undo=True)

    async def set_rate(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        key = str(body.get("key") or "")
        override = _number(body.get("override"), "Taux", optional=True)
        return await self._change(request, lambda p: p.set_rate_override(key, override))

    # ---- quotes ----

    async def _refresh(self) -> dict:
        p, _ = await self.data.read(self._load)
        prices = await self.data.read(lambda: market.Prices.load(self.prices_path))
        snapshot = copy.deepcopy(p)

        def fetch():  # outside the lock: tens of seconds over a slow link
            market.refresh_prices(self.http, snapshot, prices)
            return market.refresh_cagrs(self.http, snapshot)
        try:
            cagrs = await run_in_threadpool(fetch)
        except market.MarketError as error:
            raise ApiError(502, str(error).capitalize()) from None
        computed = [r for r in snapshot.rates if r.key.startswith(("category_", "ticker_"))] if cagrs else []

        def apply():
            prices.save(self.prices_path)
            current, version = self._load()
            changed = False
            for r in computed:
                cur = current.rate(r.key)
                if cur is None or (cur.label, cur.rate, cur.source_url) != (r.label, r.rate, r.source_url):
                    current.upsert_rate(r.key, r.label, r.rate, r.source_url)
                    changed = True
            if changed:  # computed values merged into the file as it is now: nothing typed is lost
                version = jsonfile.write(self.path, version, current.to_json())
            return state(current, version, prices, self.data.root)
        return await self.data.run(apply)

    async def refresh(self, request: Request) -> JSONResponse:
        return JSONResponse(await self._refresh())

    async def history(self, request: Request) -> JSONResponse:
        range_ = request.query_params.get("range", "1A")
        if range_ not in market.RANGES:
            raise bad_request("Période inconnue")
        p, _ = await self.data.read(self._load)
        try:
            h = await run_in_threadpool(self.histories.get, self.http, p, range_)
        except market.MarketError as error:
            raise ApiError(502, str(error).capitalize()) from None
        return JSONResponse({"range": h.range, "hourly": market.RANGES[range_][2] == "hour", "x": h.x,
                             "total": h.total, "missing": h.missing,
                             "series": [{"label": s.label, "tickers": s.tickers, "values": s.values}
                                        for s in h.series]})

    # ---- PersonalDashboard ----

    async def import_pd(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        texts = []
        for key in ("portfolio", "telework"):
            text = body.get(key)
            if text is not None and (not isinstance(text, str) or len(text) > MAX_IMPORT):
                raise bad_request(f"{key}.json invalide")
            texts.append(text)

        def run():
            try:
                assets, overrides = pdimport.run(self.data.root, *texts)
            except pdimport.ImportRefused as error:
                raise ApiError(409, str(error)) from None
            return {"assets": assets, "overrides": overrides}
        return JSONResponse(await self.data.run(run))
