"""Portfolio: net worth by asset, in portfolio/portfolio.json (PersonalDashboard's format, imported as is).

    {"assets": [{"id": 3, "type": "bourse", "name": "PEA", "value": 0, "created_at": "…", "updated_at": "…",
                 "holdings": [{"ticker": "CW8.PA", "shares": 12}],
                 "dette": {"start_date": "2024-05-01", "duration_months": 240, "taeg": 3.5, "amount_borrowed": 200000}}],
     "ticker_categories": {"CW8.PA": "MSCI World"},
     "projection_rates": [{"key": "category_msci_world", "label": "MSCI World (14 ans)", "rate": 8.1,
                           "source_url": "…", "rate_override": null}]}

Asset ids are stable (rate keys such as `livret_12` name them); holdings are addressed by their index in the asset.
Stocks and crypto are valued from the prices of the device's cache (market.py), loans from their schedule, the other
types by their typed value. Unknown keys are kept. The Kotlin side (portfolio/Portfolio.kt) follows the same rules.
"""
from __future__ import annotations

from dataclasses import dataclass, field
from datetime import date, datetime, timezone

from . import finance

PATH = "portfolio/portfolio.json"

TYPES = {
    "immobilier": "Immobilier",
    "fond_euro": "Fonds euro",
    "livret": "Livret",
    "bourse": "Bourse",
    "crypto": "Crypto",
    "structure": "Produit structuré",
    "dette": "Dette",
}
TICKER_TYPES = ("bourse", "crypto")
RATED_TYPES = ("livret", "fond_euro", "structure", "immobilier")  # one projection rate typed on the asset


def now_iso() -> str:
    return datetime.now(timezone.utc).isoformat(timespec="milliseconds").replace("+00:00", "Z")


def _num(value, default: float = 0.0) -> float:
    try:
        v = float(value)
    except (TypeError, ValueError):
        return default
    return v if v == v else default  # NaN


@dataclass
class Holding:
    ticker: str
    shares: float


@dataclass
class Loan:
    start_date: str  # YYYY-MM-DD
    duration_months: int
    taeg: float
    amount_borrowed: float

    def to_json(self) -> dict:
        return {"start_date": self.start_date, "duration_months": self.duration_months, "taeg": self.taeg,
                "amount_borrowed": self.amount_borrowed}

    @property
    def monthly(self) -> float:
        return finance.monthly_payment(self.amount_borrowed, self.taeg, self.duration_months)

    def remaining(self, on: date) -> float:
        return finance.remaining_capital(date.fromisoformat(self.start_date), self.duration_months, self.taeg,
                                         self.amount_borrowed, on)


@dataclass
class Asset:
    id: int
    type: str
    name: str
    value: float = 0.0
    created_at: str = ""
    updated_at: str = ""
    holdings: list[Holding] = field(default_factory=list)
    loan: Loan | None = None
    extra: dict = field(default_factory=dict)


@dataclass
class Rate:
    key: str
    label: str
    rate: float
    source_url: str = ""
    override: float | None = None

    @property
    def effective(self) -> float:
        return self.rate if self.override is None else self.override


def clean_ticker(raw: str) -> str:
    return str(raw or "").strip().upper()


def category_key(category: str) -> str:
    return "category_" + category.lower().replace(" ", "_")


def ticker_key(ticker: str) -> str:
    return "ticker_" + ticker


def account_key(type_: str, asset_id: int) -> str:
    return f"{type_}_{asset_id}"


@dataclass
class Portfolio:
    assets: list[Asset] = field(default_factory=list)
    categories: dict[str, str] = field(default_factory=dict)
    rates: list[Rate] = field(default_factory=list)
    extra: dict = field(default_factory=dict)

    # ---- file ----

    @staticmethod
    def parse(data: dict | None) -> "Portfolio":
        if not data:
            return Portfolio()
        assets = []
        for a in data.get("assets") or []:
            if not isinstance(a, dict) or "id" not in a:
                continue
            d = a.get("dette")
            loan = Loan(str(d.get("start_date", "")), int(_num(d.get("duration_months"))), _num(d.get("taeg")),
                        _num(d.get("amount_borrowed"))) if isinstance(d, dict) else None
            holdings = [Holding(clean_ticker(h.get("ticker")), _num(h.get("shares")))
                        for h in a.get("holdings") or [] if isinstance(h, dict) and h.get("ticker")]
            known = {"id", "type", "name", "value", "created_at", "updated_at", "holdings", "dette"}
            assets.append(Asset(int(a["id"]), str(a.get("type", "")), str(a.get("name", "")), _num(a.get("value")),
                                str(a.get("created_at") or ""), str(a.get("updated_at") or ""), holdings, loan,
                                {k: v for k, v in a.items() if k not in known}))
        cats = data.get("ticker_categories")
        categories = {str(k): str(v) for k, v in cats.items() if v} if isinstance(cats, dict) else {}
        rates = []
        for r in data.get("projection_rates") or []:
            if isinstance(r, dict) and r.get("key"):
                ov = r.get("rate_override")
                rates.append(Rate(str(r["key"]), str(r.get("label") or ""), _num(r.get("rate")),
                                  str(r.get("source_url") or ""), None if ov is None else _num(ov)))
        extra = {k: v for k, v in data.items() if k not in ("assets", "ticker_categories", "projection_rates")}
        return Portfolio(assets, categories, rates, extra)

    def to_json(self) -> dict:
        assets = []
        for a in self.assets:
            out = {**a.extra, "id": a.id, "type": a.type, "name": a.name, "value": a.value,
                   "created_at": a.created_at, "updated_at": a.updated_at,
                   "holdings": [{"ticker": h.ticker, "shares": h.shares} for h in a.holdings]}
            if a.loan:
                out["dette"] = a.loan.to_json()
            assets.append(out)
        return {**self.extra, "assets": assets, "ticker_categories": dict(sorted(self.categories.items())),
                "projection_rates": [{"key": r.key, "label": r.label, "rate": r.rate, "source_url": r.source_url,
                                      "rate_override": r.override} for r in self.rates]}

    # ---- lookups ----

    def asset(self, asset_id: int) -> Asset:
        for a in self.assets:
            if a.id == asset_id:
                return a
        raise KeyError("actif introuvable")

    def sorted_assets(self) -> list[Asset]:
        order = list(TYPES)
        return sorted(self.assets, key=lambda a: (order.index(a.type) if a.type in order else 99, a.name.lower()))

    def rate(self, key: str) -> Rate | None:
        return next((r for r in self.rates if r.key == key), None)

    def holding_rate_key(self, ticker: str) -> str:
        cat = self.categories.get(ticker)
        return category_key(cat) if cat else ticker_key(ticker)

    def tickers(self, bourse_only: bool = False) -> list[str]:
        seen: dict[str, None] = {}
        for a in self.assets:
            if a.type in TICKER_TYPES and (not bourse_only or a.type == "bourse"):
                for h in a.holdings:
                    seen.setdefault(h.ticker)
        return list(seen)

    def asset_rate(self, a: Asset) -> float | None:
        """The rate typed on a single-rate asset, None when never set (0 % in the projection)."""
        r = self.rate(account_key(a.type, a.id))
        if r is None:
            return None
        if r.override is not None:
            return r.override
        return r.rate if r.rate != 0 else None

    # ---- changes ----

    def add_asset(self, type_: str, name: str, value: float = 0.0, loan: Loan | None = None,
                  rate: float | None = None) -> Asset:
        if type_ not in TYPES:
            raise ValueError(f"type inconnu : {type_}")
        if not name.strip():
            raise ValueError("le nom est obligatoire")
        now = now_iso()
        a = Asset(max((x.id for x in self.assets), default=0) + 1, type_, name.strip(), 0.0, now, now)
        self.assets.append(a)
        self._set_fields(a, value, loan, rate)
        return a

    def update_asset(self, asset_id: int, name: str, value: float = 0.0, loan: Loan | None = None,
                     rate: float | None = None) -> Asset:
        if not name.strip():
            raise ValueError("le nom est obligatoire")
        a = self.asset(asset_id)
        a.name = name.strip()
        a.updated_at = now_iso()
        self._set_fields(a, value, loan, rate)
        return a

    def _set_fields(self, a: Asset, value: float, loan: Loan | None, rate: float | None) -> None:
        a.value = 0.0 if a.type in TICKER_TYPES or a.type == "dette" else float(value)
        if a.type == "dette" and loan is not None:
            a.loan = loan
        if a.type in RATED_TYPES:
            key = account_key(a.type, a.id)
            r = self.rate(key)
            if r is None:
                r = Rate(key, a.name, 0.0)
                self.rates.append(r)
            r.label = a.name
            r.override = rate

    def delete_asset(self, asset_id: int) -> None:
        a = self.asset(asset_id)
        self.assets.remove(a)
        key = account_key(a.type, a.id)
        self.rates = [r for r in self.rates if r.key != key]

    def set_holding(self, asset_id: int, index: int | None, ticker: str, shares: float) -> None:
        """Adds a holding (index None) or replaces the one at `index`."""
        a = self.asset(asset_id)
        t = clean_ticker(ticker)
        if not t:
            raise ValueError("le ticker est obligatoire")
        h = Holding(t, float(shares))
        if index is None:
            a.holdings.append(h)
        else:
            a.holdings[index] = h
        a.updated_at = now_iso()

    def delete_holding(self, asset_id: int, index: int) -> None:
        a = self.asset(asset_id)
        del a.holdings[index]
        a.updated_at = now_iso()

    def set_category(self, ticker: str, category: str) -> None:
        c = category.strip()
        if c:
            self.categories[ticker] = c
        else:
            self.categories.pop(ticker, None)

    def set_rate_override(self, key: str, override: float | None) -> None:
        r = self.rate(key)
        if r is None:
            raise KeyError("taux introuvable")
        r.override = override

    def upsert_rate(self, key: str, label: str, rate: float, source_url: str) -> None:
        """A computed rate (CAGR): the user's override is kept."""
        r = self.rate(key)
        if r is None:
            self.rates.append(Rate(key, label, rate, source_url))
        else:
            r.label, r.rate, r.source_url = label, rate, source_url


# ---- valuation ----

@dataclass
class Quote:
    price: float
    currency: str = ""
    day_open: float = 0.0

    @property
    def day_change_pct(self) -> float | None:
        return (self.price - self.day_open) / self.day_open * 100 if self.day_open > 0 else None


@dataclass
class Line:
    """One holding as shown: shares summed per ticker within its account."""
    index: int
    ticker: str
    shares: float
    price: float
    value: float
    day_change_pct: float | None
    category: str


@dataclass
class AssetView:
    asset: Asset
    value: float  # negative for a loan
    lines: list[Line]
    loan_monthly: float = 0.0
    loan_remaining: float = 0.0


@dataclass
class AccountRate:
    asset_id: int
    name: str
    type: str
    key: str
    rate: float | None  # None: not set


@dataclass
class CategoryRate:
    label: str
    key: str
    rate: float
    override: float | None
    source_url: str


@dataclass
class Summary:
    total: float
    by_type: dict[str, float]  # in TYPES order
    by_category: dict[str, float]  # stock holdings by category (or ticker), largest first
    assets: list[AssetView]
    account_rates: list[AccountRate]
    category_rates: list[CategoryRate]


def summarize(p: Portfolio, quotes: dict[str, Quote], today: date | None = None) -> Summary:
    today = today or date.today()
    by_type: dict[str, float] = {}
    by_category: dict[str, float] = {}
    views: list[AssetView] = []
    total = 0.0
    for a in p.sorted_assets():
        lines: list[Line] = []
        monthly = remaining = 0.0
        if a.type in TICKER_TYPES:
            for i, h in enumerate(a.holdings):
                q = quotes.get(h.ticker)
                price = q.price if q else 0.0
                pos = price * h.shares
                cat = p.categories.get(h.ticker, "")
                lines.append(Line(i, h.ticker, h.shares, price, pos, q.day_change_pct if q else None, cat))
                if a.type == "bourse":
                    label = cat or h.ticker
                    by_category[label] = by_category.get(label, 0.0) + pos
            lines.sort(key=lambda x: x.ticker)
            val = sum(x.value for x in lines)
        elif a.type == "dette":
            if a.loan:
                monthly, remaining = a.loan.monthly, a.loan.remaining(today)
            val = -remaining
        else:
            val = a.value
        by_type[a.type] = by_type.get(a.type, 0.0) + val
        total += val
        views.append(AssetView(a, val, lines, monthly, remaining))

    account_rates = [AccountRate(a.id, a.name, a.type, account_key(a.type, a.id), p.asset_rate(a))
                     for a in p.sorted_assets() if a.type in RATED_TYPES]
    keys: dict[str, str] = {}
    for a in p.assets:
        if a.type == "bourse":
            for h in a.holdings:
                cat = p.categories.get(h.ticker)
                keys[cat or h.ticker] = p.holding_rate_key(h.ticker)
    category_rates = []
    for label in sorted(by_category):
        r = p.rate(keys.get(label, ""))
        if r:
            category_rates.append(CategoryRate(label, r.key, r.rate, r.override, r.source_url))
    by_category = dict(sorted(by_category.items(), key=lambda kv: -kv[1]))
    return Summary(total, by_type, by_category, views, account_rates, category_rates)
