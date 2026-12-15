"""Wealth projection over 1–20 years: each asset grows at its rate, compounded yearly; stocks at the CAGR of their
categories weighted by value; crypto stays flat; a loan follows its schedule. Same rules as PersonalDashboard."""
from __future__ import annotations

from dataclasses import dataclass
from datetime import date

from . import finance
from .portfolio import Portfolio, Quote, account_key

YEARS = [1, 2, 3, 4, 5, 6, 7, 8, 9, 10, 20]


@dataclass
class ProjectedAsset:
    id: int
    name: str
    type: str
    current: float
    values: dict[int, float]  # year -> value
    rate: float | None  # applied %/year; None for crypto and loans (flat or scheduled)


@dataclass
class Projection:
    years: list[int]
    assets: list[ProjectedAsset]

    def total(self, year: int) -> float:
        if year == 0:
            return sum(a.current for a in self.assets)
        return sum(a.values[year] for a in self.assets)


def project(p: Portfolio, quotes: dict[str, Quote], today: date | None = None) -> Projection:
    today = today or date.today()
    out: list[ProjectedAsset] = []
    price = lambda t: quotes[t].price if t in quotes else 0.0  # noqa: E731
    for a in p.sorted_assets():
        if a.type == "crypto":
            cur = sum(price(h.ticker) * h.shares for h in a.holdings)
            out.append(ProjectedAsset(a.id, a.name, a.type, cur, {y: cur for y in YEARS}, None))
            continue
        if a.type == "dette":
            if not a.loan:
                continue
            values = {y: -a.loan.remaining(finance.add_years(today, y)) for y in YEARS}
            out.append(ProjectedAsset(a.id, a.name, a.type, -a.loan.remaining(today), values, None))
            continue
        if a.type == "bourse":
            cur = weighted = 0.0
            for h in a.holdings:
                pos = price(h.ticker) * h.shares
                cur += pos
                r = p.rate(p.holding_rate_key(h.ticker))
                if r:
                    weighted += r.effective * pos
            rate = finance.round2(weighted / cur) if cur > 0 else 0.0
        else:
            cur = a.value
            r = p.rate(account_key(a.type, a.id))
            rate = r.effective if r else 0.0
        values = {y: finance.round2(cur * (1 + rate / 100) ** y) for y in YEARS}
        out.append(ProjectedAsset(a.id, a.name, a.type, cur, values, rate))
    return Projection(YEARS, out)
