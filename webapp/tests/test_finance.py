"""Télétravail and Portfolio over the API, on the shared vectors of testdata/portfolio: same numbers as the apps,
versioned writes (409 over a change made elsewhere), undo, an unreadable file left alone, the once-only import.
No network: Yahoo is replaced."""
from __future__ import annotations

import json
import shutil
from pathlib import Path

import pytest

from conftest import HEADERS
from memento_win.core import market
from memento_win.core import portfolio as pf
from memento_win.core import telework as tw

VECTORS = Path(__file__).resolve().parents[2] / "testdata" / "portfolio"


@pytest.fixture
def offline(monkeypatch):
    calls = []

    def get(url, headers):
        calls.append(url)
        return 503, b""
    monkeypatch.setattr(market, "urllib_get", get)
    return calls


@pytest.fixture
def finance(data_dir, folders, offline):
    for sub, name in (("portfolio", "portfolio.json"), ("telework", "telework.json")):
        (data_dir / sub).mkdir()
        shutil.copy(VECTORS / name, data_dir / sub / name)
    cache = folders[1] / "cache"
    cache.mkdir()
    shutil.copy(VECTORS / "prices.json", cache / "portfolio-prices.json")
    return data_dir


def test_telework_year_matches_the_core(client, finance):
    body = client.get("/api/telework?year=2026").json()
    expected = tw.compute_year(2026, tw.Telework.parse(json.loads((VECTORS / "telework.json").read_text("utf-8"))))
    assert body["summary"]["remote_pct"] == expected.remote_pct
    assert len(body["days"]) == 365 and body["import_available"] is False


def test_telework_days_and_defaults_are_versioned(client, finance):
    version = client.get("/api/telework?year=2026").json()["version"]
    stale = client.put("/api/telework/days", json={"dates": ["2026-03-02"], "am": "leave", "pm": None, "year": 2026},
                       headers={**HEADERS, "If-Match": "old"})
    assert stale.status_code == 409
    body = client.put("/api/telework/days", json={"dates": ["2026-03-02"], "am": "leave", "pm": None, "year": 2026},
                      headers={**HEADERS, "If-Match": version}).json()
    saved = json.loads((finance / tw.PATH).read_text("utf-8"))
    assert saved["overrides"]["2026-03-02"]["am"] == "leave"
    body = client.put("/api/telework/defaults", json={"remote_days": [1, 5], "year": 2026},
                      headers={**HEADERS, "If-Match": body["version"]}).json()
    assert body["remote_days"] == [1, 5]
    assert client.put("/api/telework/days", json={"dates": ["2026-03-02"], "am": "nap", "year": 2026},
                      headers={**HEADERS, "If-Match": body["version"]}).status_code == 400


def test_an_unreadable_file_is_reported_and_kept(client, finance):
    (finance / tw.PATH).write_text("{ cassé", "utf-8")
    assert client.get("/api/telework").status_code == 422
    assert client.put("/api/telework/defaults", json={"remote_days": [1]},
                      headers={**HEADERS, "If-Match": "none"}).status_code == 422
    assert (finance / tw.PATH).read_text("utf-8") == "{ cassé"


def test_portfolio_state_matches_the_core(client, finance):
    body = client.get("/api/portfolio").json()
    p = pf.Portfolio.parse(json.loads((VECTORS / "portfolio.json").read_text("utf-8")))
    s = pf.summarize(p, market.Prices.load(VECTORS / "prices.json").quotes)
    assert body["total"] == pytest.approx(s.total)
    assert [c["label"] for c in body["by_category"]] == list(s.by_category)
    assert len(body["projection"]["total"]) == 12 and body["has_stocks"]


def test_portfolio_edits_undo_and_conflicts(client, finance):
    version = client.get("/api/portfolio").json()["version"]
    added = client.post("/api/portfolio/assets", json={"type": "livret", "name": "LDDS", "value": 1200, "rate": 3},
                        headers={**HEADERS, "If-Match": version})
    assert added.status_code == 200, added.text
    body = added.json()
    new = next(a for a in body["assets"] if a["name"] == "LDDS")
    assert new["rate"] == 3
    assert client.post("/api/portfolio/assets", json={"type": "livret", "name": "X"},
                       headers={**HEADERS, "If-Match": version}).status_code == 409
    deleted = client.delete(f"/api/portfolio/assets/{new['id']}", headers={**HEADERS, "If-Match": body["version"]}).json()
    assert all(a["name"] != "LDDS" for a in deleted["assets"])
    assert client.post(f"/api/undo/{deleted['undo']}", headers=HEADERS).status_code == 200
    assert any(a["name"] == "LDDS" for a in client.get("/api/portfolio").json()["assets"])


def test_holdings_and_rates(client, finance):
    body = client.get("/api/portfolio").json()
    pea = next(a for a in body["assets"] if a["name"] == "PEA")
    body = client.put(f"/api/portfolio/assets/{pea['id']}/holdings",
                      json={"index": 0, "ticker": "air.pa", "shares": 12, "category": ""},
                      headers={**HEADERS, "If-Match": body["version"]}).json()
    pea = next(a for a in body["assets"] if a["name"] == "PEA")
    assert pea["holdings"][0] == {"ticker": "AIR.PA", "shares": 12, "price": pytest.approx(171.4)}
    key = body["category_rates"][0]["key"]
    body = client.put("/api/portfolio/rates", json={"key": key, "override": 5.5},
                      headers={**HEADERS, "If-Match": body["version"]}).json()
    assert next(r for r in body["category_rates"] if r["key"] == key)["override"] == 5.5


def test_refresh_offline_says_so_and_records_nothing(client, finance, offline):
    before = (finance.parent / "config" / "cache" / "portfolio-prices.json").read_text("utf-8")
    answer = client.post("/api/portfolio/refresh", headers=HEADERS)
    assert answer.status_code == 502 and offline
    assert (finance.parent / "config" / "cache" / "portfolio-prices.json").read_text("utf-8") == before
    assert client.get("/api/portfolio/history?range=1A").status_code == 502
    assert client.get("/api/portfolio/history?range=9Z").status_code == 400


def test_import_once(client, data_dir, offline):
    texts = {k: (VECTORS / f"{k}.json").read_text("utf-8") for k in ("portfolio", "telework")}
    assert client.get("/api/portfolio").json()["import_available"] is True
    done = client.post("/api/portfolio/import", json=texts, headers=HEADERS)
    assert done.status_code == 200 and done.json()["assets"] == 7
    assert client.post("/api/portfolio/import", json=texts, headers=HEADERS).status_code == 409
    assert client.get("/api/telework").json()["import_available"] is False
