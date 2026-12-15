"""Télétravail module: the year's share of remote work (40 % threshold, canton of Geneva), the default remote
weekdays and the half-day overrides of telework/telework.json. Rules and format are the Windows core's
(core/telework.py), shared with the phone.

GET  /api/telework?year=Y            the state for year Y (the current year by default)
PUT  /api/telework/days              If-Match; {dates: [...], am, pm, year}: am/pm null = keep, "" = default, a state
PUT  /api/telework/defaults          If-Match; {remote_days: [1..5], year}
"""
from __future__ import annotations

from datetime import date

from starlette.requests import Request
from starlette.responses import JSONResponse
from starlette.routing import Route

from .. import core  # noqa: F401 (puts the Windows core on the path)
from memento_win.core import pdimport  # noqa: E402
from memento_win.core import telework as tw  # noqa: E402
from ..errors import bad_request, json_body
from ..files import require_version
from . import jsonfile


def year_of(value) -> int:
    try:
        year = int(value) if value not in (None, "") else date.today().year
    except (TypeError, ValueError):
        raise bad_request("Année invalide") from None
    if not 2000 <= year <= 2100:
        raise bad_request("Année invalide")
    return year


def state(data: tw.Telework, version: str, year: int, root) -> dict:
    s = tw.compute_year(year, data)
    current = date.today().year
    return {
        "version": version, "year": year, "years": list(range(current + 1, current - 6, -1)),
        "remote_days": sorted(data.remote_days), "import_available": pdimport.available(root),
        "summary": {"worked": s.worked, "remote": s.remote, "on_site": s.on_site, "leave": s.leave,
                    "remote_pct": s.remote_pct, "on_site_pct": s.on_site_pct, "over_threshold": s.over_threshold,
                    "to_recover": s.to_recover, "threshold": tw.THRESHOLD_PCT},
        "days": [{"date": d.date.isoformat(), "weekend": d.weekend, "holiday": d.holiday, "am": d.am, "pm": d.pm,
                  "overridden": d.overridden} for d in s.days],
        "overrides": {k: {"am": v.am, "pm": v.pm} for k, v in data.overrides.items() if k.startswith(f"{year}-")},
    }


def _half(value, what: str):
    if value is not None and value not in ("", *tw.HALF_STATES):
        raise bad_request(f"{what} invalide")
    return value


class Telework:
    def __init__(self, data):
        self.data = data

    @property
    def path(self):
        return self.data.root / tw.PATH

    def routes(self) -> list[Route]:
        return [
            Route("/api/telework", self.get, methods=["GET"]),
            Route("/api/telework/days", self.put_days, methods=["PUT"]),
            Route("/api/telework/defaults", self.put_defaults, methods=["PUT"]),
        ]

    def _state(self, year: int) -> dict:
        raw, version = jsonfile.read(self.path)
        return state(tw.Telework.parse(raw), version, year, self.data.root)

    async def get(self, request: Request) -> JSONResponse:
        year = year_of(request.query_params.get("year"))
        return JSONResponse(await self.data.read(self._state, year))

    async def _change(self, request: Request, body: dict, fn) -> JSONResponse:
        expected = require_version(request.headers.get("if-match"))
        year = year_of(body.get("year"))

        def run():
            raw, _ = jsonfile.read(self.path)
            data = tw.Telework.parse(raw)
            fn(data)
            version = jsonfile.write(self.path, expected, data.to_json())
            return state(data, version, year, self.data.root)
        return JSONResponse(await self.data.run(run))

    async def put_days(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        dates = body.get("dates")
        if not isinstance(dates, list) or not dates or len(dates) > 400 or not all(isinstance(d, str) for d in dates):
            raise bad_request("Jours invalides")
        try:
            for d in dates:
                date.fromisoformat(d)
        except ValueError:
            raise bad_request("Jours invalides") from None
        am, pm = _half(body.get("am"), "Matin"), _half(body.get("pm"), "Après-midi")
        return await self._change(request, body, lambda t: t.apply(dates, am, pm))

    async def put_defaults(self, request: Request) -> JSONResponse:
        body = await json_body(request)
        days = body.get("remote_days")
        if not isinstance(days, list) or not all(isinstance(d, int) and 0 <= d <= 6 for d in days):
            raise bad_request("Jours par défaut invalides")

        def fn(t: tw.Telework) -> None:
            t.remote_days = sorted(set(days))
        return await self._change(request, body, fn)
