"""Portfolio and Télétravail core against the shared vectors of testdata/portfolio (expected.json was computed by
PersonalDashboard's own code on the same files, so both apps agree to the cent)."""
import json
from datetime import date
from pathlib import Path

import pytest

from memento_win.core import jsondoc, market, pdimport, projection, telework
from memento_win.core.portfolio import Loan, Portfolio, Quote, summarize

DATA = Path(__file__).resolve().parents[2] / "testdata" / "portfolio"
EXPECTED = json.loads((DATA / "expected.json").read_text("utf-8"))
TODAY = date(2026, 12, 15)


def load():
    p = Portfolio.parse(json.loads((DATA / "portfolio.json").read_text("utf-8")))
    prices = market.Prices.load(DATA / "prices.json")
    return p, prices.quotes


def test_summary_matches_personal_dashboard():
    p, quotes = load()
    s = summarize(p, quotes, TODAY)
    assert s.total == pytest.approx(EXPECTED["total"], abs=0.01)
    for t, v in EXPECTED["by_type"].items():
        assert s.by_type[t] == pytest.approx(v, abs=0.01)
    assert {k: round(v, 2) for k, v in s.by_category.items()} == pytest.approx(EXPECTED["by_category"])
    assert list(s.by_category) == ["MSCI World", "AIR.PA"]  # largest first
    for view in s.assets:
        if str(view.asset.id) in EXPECTED["account_values"]:
            assert view.value == pytest.approx(EXPECTED["account_values"][str(view.asset.id)], abs=0.01)
    loan = next(v for v in s.assets if v.asset.type == "dette")
    assert loan.loan_monthly == pytest.approx(EXPECTED["dettes"]["6"]["monthly_payment"], abs=0.001)
    assert loan.loan_remaining == pytest.approx(EXPECTED["dettes"]["6"]["remaining_capital"], abs=0.01)


def test_rates_shown():
    p, quotes = load()
    s = summarize(p, quotes, TODAY)
    rates = {r.name: r.rate for r in s.account_rates}
    assert rates == {"Appartement": None, "Livret A": 2.4, "Assurance vie": 2.5}
    cats = {c.label: (c.rate, c.override) for c in s.category_rates}
    assert cats == {"AIR.PA": (11.3, 6), "MSCI World": (8.12, None)}


def test_projection_matches_personal_dashboard():
    p, quotes = load()
    proj = projection.project(p, quotes, TODAY)
    mine = {a.id: a for a in proj.assets}
    assert len(mine) == len(EXPECTED["projection"])
    for e in EXPECTED["projection"]:
        a = mine[e["id"]]
        assert a.current == pytest.approx(e["current"], abs=0.01)
        if a.type not in ("crypto", "dette"):
            assert a.rate == pytest.approx(e["rate"], abs=0.001)
        for y, v in e["values"].items():
            assert a.values[int(y)] == pytest.approx(v, abs=0.01), (e["id"], y)


def test_file_round_trip_keeps_unknown_keys():
    raw = json.loads((DATA / "portfolio.json").read_text("utf-8"))
    out = Portfolio.parse(raw).to_json()
    assert next(a for a in out["assets"] if a["id"] == 7)["note"] == "kept"
    assert Portfolio.parse(out).to_json() == out


def test_changes():
    p, _ = load()
    a = p.add_asset("livret", "LDDS", 5000, rate=3.0)
    assert a.id == 8 and p.rate("livret_8").override == 3.0
    p.update_asset(8, "LDDS perso", 6000, rate=None)
    assert p.asset(8).value == 6000 and p.rate("livret_8").override is None
    p.delete_asset(8)
    assert p.rate("livret_8") is None
    p.set_holding(3, None, " msft ", 2)
    assert p.asset(3).holdings[-1].ticker == "MSFT"
    p.delete_holding(3, len(p.asset(3).holdings) - 1)
    p.set_category("AIR.PA", "Europe")
    assert p.holding_rate_key("AIR.PA") == "category_europe"
    p.set_category("AIR.PA", " ")
    assert "AIR.PA" not in p.categories
    d = p.add_asset("dette", "Auto", loan=Loan("2026-01-10", 48, 0, 12000))
    assert d.loan.remaining(date(2026, 3, 15)) == 12000 - 250 * 2


def test_telework_matches_personal_dashboard():
    tw = telework.Telework.parse(json.loads((DATA / "telework.json").read_text("utf-8")))
    s = telework.compute_year(2026, tw)
    e = EXPECTED["telework_2026"]
    assert (s.worked, s.remote, s.on_site, s.leave) == (e["worked"], e["remote"], e["on_site"], e["leave"])
    assert (s.remote_pct, s.on_site_pct, s.over_threshold, s.to_recover) == \
        (e["remote_pct"], e["on_site_pct"], e["over"], e["to_recover"])
    assert sorted((d.isoformat(), label.lower()) for d, label in telework.geneva_holidays(2026)) == \
        sorted((h["date"], h["label"].lower()) for h in e["holidays"])
    over = telework.compute_year(2025, telework.Telework([1, 3, 5]))
    o = EXPECTED["telework_2025_over"]
    assert (over.worked, over.remote, over.remote_pct, over.over_threshold, over.to_recover) == \
        (o["worked"], o["remote"], o["remote_pct"], o["over"], o["to_recover"])


def test_telework_apply():
    tw = telework.Telework()
    tw.apply(["2026-03-02", "2026-03-03"], "leave", None)
    assert tw.overrides["2026-03-02"] == telework.Half("leave", "")
    tw.apply(["2026-03-02"], None, "remote")
    assert tw.overrides["2026-03-02"] == telework.Half("leave", "remote")
    tw.apply(["2026-03-02", "2026-03-03"], "", "")
    assert tw.overrides == {}
    with pytest.raises(ValueError):
        tw.apply(["2026-03-02"], "beach", None)


def test_history_alignment():
    groups = [("MSCI World", [("A", 2.0), ("B", 1.0)]), ("C", [("C", 1.0)]), ("Z", [("Z", 1.0)])]
    day = 86400
    quotes = [market.Closes("A", [0, day, 2 * day], [10, None, 12], 0),
              market.Closes("B", [day, 2 * day], [5, 6], 0),
              market.Closes("C", [2 * day], [100], 0)]
    h = market.build_history("1M", groups, quotes, "day")
    assert h.x == [0, day * 1000, 2 * day * 1000]
    assert h.series[0].values == [25, 25, 30]  # B before its first quote takes it; A keeps 10 over its gap
    assert h.series[1].values == [100, 100, 100]
    assert h.total == [125, 125, 130]
    assert h.missing == ["Z"]


def test_cagr_and_refresh(monkeypatch):
    year = 3600 * 8760
    assert market.cagr_from_series([0, 2 * year], [100, 121])[0] == pytest.approx(10)
    with pytest.raises(market.MarketError):
        market.cagr_from_series([0, year // 2], [100, 121])

    def get(url, headers):
        ticker = url.split("/chart/")[1].split("?")[0]
        if "UNKNOWN" in ticker:
            return 404, json.dumps({"chart": {"error": {"description": "No data found"}}}).encode()
        if "range=1d" in url:
            return 200, json.dumps({"chart": {"result": [{"meta": {"regularMarketPrice": 10, "currency": "EUR"},
                                                           "indicators": {"quote": [{"open": [9]}]}}]}}).encode()
        return 200, json.dumps({"chart": {"result": [{"timestamp": [0, 2 * year],
                                                       "indicators": {"quote": [{"close": [100, 121]}]}}]}}).encode()
    p, _ = load()
    p.set_holding(3, None, "UNKNOWN", 1)
    prices = market.Prices()
    market.refresh_prices(get, p, prices)
    assert prices.quotes["CW8.PA"].price == 10 and "UNKNOWN" not in prices.quotes
    assert prices.last_refresh and not prices.stale()
    assert market.refresh_cagrs(get, p)
    assert p.rate("category_msci_world").rate == 10.0
    assert p.rate("ticker_AIR.PA").override == 6  # the user's override survives

    offline = market.Prices()
    with pytest.raises(market.MarketError):
        market.refresh_prices(lambda u, h: (_ for _ in ()).throw(market.MarketError("réseau indisponible")), p, offline)
    assert offline.last_refresh is None


def test_jsondoc_refuses_unseen_versions(tmp_path):
    doc = jsondoc.JsonDoc(tmp_path / "telework" / "telework.json", retry_delay=0)
    assert doc.load() is None
    doc.save({"remote_days": [1]})
    other = jsondoc.JsonDoc(doc.path)
    other.load()
    other.save({"remote_days": [2]})
    with pytest.raises(jsondoc.ExternalChange):
        doc.save({"remote_days": [3]})
    doc.path.write_text("{broken")
    with pytest.raises(jsondoc.UnreadableFile):
        jsondoc.JsonDoc(doc.path, retry_delay=0).load()


def test_import_only_once(tmp_path):
    src = tmp_path / "PersonalDashboard"
    src.mkdir()
    (src / "portfolio.json").write_text((DATA / "portfolio.json").read_text("utf-8"), "utf-8")
    (src / "telework.json").write_text((DATA / "telework.json").read_text("utf-8"), "utf-8")
    root = tmp_path / "Memento"
    assert pdimport.available(root)
    assert pdimport.run_from_folder(root, src) == (7, 5)
    assert not pdimport.available(root)
    assert Portfolio.parse(json.loads((root / "portfolio" / "portfolio.json").read_text("utf-8"))).asset(6).loan
    with pytest.raises(pdimport.ImportRefused):
        pdimport.run_from_folder(root, src)
