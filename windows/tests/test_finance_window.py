"""The Télétravail and Portfolio screens on the shared vectors: they render every view, write the file through their
edits, keep the file untouched when it cannot be read, and offer the PersonalDashboard import only once."""
import json
import shutil
from datetime import date
from pathlib import Path

import pytest
from PySide6.QtWidgets import QApplication

from memento_win.core import market, pdimport
from memento_win.core import portfolio as pf
from memento_win.core import telework as tw
from memento_win.ui import finance_format as fmt
from memento_win.ui import portfolio_view, theme
from memento_win.ui.portfolio_view import PortfolioScreen
from memento_win.ui.telework_view import TeleworkScreen

DATA = Path(__file__).resolve().parents[2] / "testdata" / "portfolio"


class FakeConfig:
    portfolio_confidential = False
    portfolio_range = "1A"


@pytest.fixture(scope="module")
def app():
    application = QApplication.instance() or QApplication([])
    application.setStyle("Fusion")
    theme.apply_theme(application, "light")
    return application


@pytest.fixture
def folder(tmp_path, monkeypatch):
    (tmp_path / "portfolio").mkdir()
    (tmp_path / "telework").mkdir()
    shutil.copy(DATA / "portfolio.json", tmp_path / "portfolio" / "portfolio.json")
    shutil.copy(DATA / "telework.json", tmp_path / "telework" / "telework.json")
    cache = tmp_path / "cache" / "prices.json"
    cache.parent.mkdir()
    shutil.copy(DATA / "prices.json", cache)
    monkeypatch.setattr(portfolio_view, "prices_path", lambda: cache)
    monkeypatch.setattr(market.Prices, "stale", lambda self, now=None: False)

    def offline(url, headers):
        raise OSError("hors ligne")
    monkeypatch.setattr(market, "urllib_get", offline)
    monkeypatch.setattr(portfolio_view, "run_async", run_now)
    return tmp_path


def run_now(fn, on_done, on_error):
    """The screens' network work, run at once: no thread outlives a test."""
    try:
        result = fn()
    except Exception as error:  # handed to the screen like run_async does
        on_error(error)
        return
    on_done(result)


def test_telework_screen_shows_the_year_and_saves_edits(app, folder):
    screen = TeleworkScreen()
    screen.resize(1300, 900)
    screen.set_store(folder)
    screen.show_year(2026)
    expected = tw.compute_year(2026, tw.Telework.parse(json.loads((DATA / "telework.json").read_text("utf-8"))))
    assert screen.pct.text() == fmt.num(expected.remote_pct, 2) + " %"
    assert not screen.import_button.isVisible()
    screen.grab()

    monday = date(2026, 3, 2)
    screen._save(lambda t: t.apply([monday.isoformat()], "leave", "leave"))
    saved = json.loads((folder / tw.PATH).read_text("utf-8"))
    assert saved["overrides"][monday.isoformat()] == {"am": "leave", "pm": "leave"}

    screen.weekday_buttons[1].setChecked(True)
    screen._save_weekdays()
    assert 1 in json.loads((folder / tw.PATH).read_text("utf-8"))["remote_days"]


def test_telework_calendar_maps_points_to_days(app, folder):
    screen = TeleworkScreen()
    screen.resize(1300, 900)
    screen.set_store(folder)
    screen.show_year(2026)
    cal = screen.calendar
    d = date(2026, 5, 13)
    assert cal.date_at(cal._cell_rect(d).center()) == d


def test_an_unreadable_telework_file_is_never_written(app, folder):
    (folder / tw.PATH).write_text("{ pas du json", "utf-8")
    screen = TeleworkScreen()
    screen.set_store(folder)
    assert screen.data is None and not screen.error.isHidden()
    screen._save(lambda t: t.apply(["2026-03-02"], "leave", "leave"))
    assert (folder / tw.PATH).read_text("utf-8") == "{ pas du json"


def test_portfolio_screen_renders_every_view(app, folder):
    screen = PortfolioScreen(FakeConfig())
    screen.resize(1400, 900)
    screen.set_store(folder)
    p = pf.Portfolio.parse(json.loads((DATA / "portfolio.json").read_text("utf-8")))
    total = pf.summarize(p, market.Prices.load(DATA / "prices.json").quotes).total
    assert screen.total_label.text() == fmt.eur(total)
    for key, _ in portfolio_view.VIEWS:
        screen.show_view(key)
        screen.grab()
    screen.toggle_confidential()
    assert screen.total_label.text() == fmt.HIDDEN
    screen.resize(700, 900)  # narrow: one column
    screen.grab()


def test_portfolio_history_shows_a_loaded_range(app, folder, monkeypatch):
    screen = PortfolioScreen(FakeConfig())
    screen.resize(1400, 900)
    screen.set_store(folder)
    h = market.History("1A", [1_700_000_000_000 + i * 86_400_000 for i in range(5)], [100, 110, 105, 120, 130],
                       [market.Series("MSCI World", ["CW8.PA"], [100, 110, 105, 120, 130])], [])
    screen.histories["1A"] = h
    screen.show_view("history")
    screen.grab()
    assert screen.hist_window == (0, 4)


def test_portfolio_edits_write_the_file_and_undo_restores_it(app, folder):
    screen = PortfolioScreen(FakeConfig())
    screen.set_store(folder)
    before = (folder / pf.PATH).read_text("utf-8")
    assert screen.change(lambda p: p.add_asset("livret", "Livret Test", 1000.0, rate=3.0))
    assert any(a["name"] == "Livret Test" for a in json.loads((folder / pf.PATH).read_text("utf-8"))["assets"])
    undo = []
    screen.undoable.connect(lambda text, fn: undo.append(fn))
    new_id = max(a.id for a in screen.data.assets)
    messages = []
    screen.message.connect(messages.append)
    screen.delete_asset(new_id)
    assert not messages
    assert not any(a.name == "Livret Test" for a in screen.data.assets)
    undo[0]()
    assert any(a.name == "Livret Test" for a in screen.data.assets)
    assert json.loads(before)["assets"][0]["id"] == screen.data.assets[0].id


def test_portfolio_change_from_another_device_is_not_overwritten(app, folder):
    screen = PortfolioScreen(FakeConfig())
    screen.set_store(folder)
    messages = []
    screen.message.connect(messages.append)
    other = json.loads((folder / pf.PATH).read_text("utf-8"))
    other["assets"] = other["assets"][:1]
    (folder / pf.PATH).write_text(json.dumps(other), "utf-8")
    assert not screen.change(lambda p: p.add_asset("livret", "Livret Test", 1000.0))
    assert messages and len(screen.data.assets) == 1


def test_import_is_offered_only_while_no_file_exists(app, tmp_path, monkeypatch):
    monkeypatch.setattr(portfolio_view, "run_async", run_now)
    monkeypatch.setattr(market, "urllib_get", lambda url, headers: (500, b""))
    screen = PortfolioScreen(FakeConfig())
    screen.set_store(tmp_path)
    assert pdimport.available(tmp_path) and not screen.import_button.isHidden()
    pdimport.run_from_folder(tmp_path, DATA)
    screen.load()
    assert screen.import_button.isHidden() and screen.data.assets
