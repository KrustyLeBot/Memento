"""The Portfolio module: net worth, the split by asset type and by stock category, the projection over 20 years, the
stock-market history, and the accounts with their positions. Same file and rules as the phone (core/portfolio.py,
core/projection.py, core/market.py); quotes are cached on this PC only and refreshed once a day."""
from __future__ import annotations

import copy
from datetime import datetime, timezone
from pathlib import Path

from PySide6.QtCore import QStandardPaths, Qt, Signal
from PySide6.QtWidgets import (QBoxLayout, QButtonGroup, QFrame, QGridLayout, QHBoxLayout, QLabel, QLayout,
                               QPushButton, QScrollArea, QSizePolicy, QStackedWidget, QToolButton, QVBoxLayout,
                               QWidget)

from ..core import market, pdimport
from ..core import portfolio as pf
from ..core.jsondoc import ExternalChange, JsonDoc, UnreadableFile
from ..core.projection import YEARS, Projection, project
from ..services.async_util import run_async
from . import finance_format as fmt
from . import icons, pd_import, theme
from .finance_charts import GAIN, LOSS, Donut, HistoryChart, LineChart, color
from .portfolio_dialogs import AssetDialog, HoldingsDialog, RateDialog, loan_line

VIEWS = [("charts", "Répartition"), ("projection", "Projection"), ("history", "Historique")]
RANGE_TITLES = {"1S": "5 derniers jours de bourse", "1M": "30 derniers jours", "3M": "3 derniers mois",
                "1A": "12 derniers mois", "5A": "5 dernières années"}
MONTHS_SHORT = ["janv.", "févr.", "mars", "avr.", "mai", "juin", "juil.", "août", "sept.", "oct.", "nov.", "déc."]
DAYS_SHORT = ["lun.", "mar.", "mer.", "jeu.", "ven.", "sam.", "dim."]
WIDE = 1100  # below this width the accounts go under the charts
TOTAL = "__total__"


def prices_path() -> Path:
    """Quotes are a cache of this PC, never synced."""
    base = Path(QStandardPaths.writableLocation(QStandardPaths.StandardLocation.AppLocalDataLocation))
    return base / "portfolio" / "prices.json"


def change_color(v: float | None) -> str:
    if not v:
        return theme.scheme().on_surface_variant
    return GAIN if v > 0 else LOSS


def slot_text(range_: str, ms: int, long: bool) -> str:
    """Day slots are UTC midnights of the exchange's day; hour slots are real instants, shown in local time."""
    hourly = market.RANGES[range_][2] == "hour"
    t = datetime.fromtimestamp(ms / 1000, timezone.utc)
    if hourly:
        t = t.astimezone()
        day = DAYS_SHORT[t.weekday()]
        return f"{day} {t.day} {MONTHS_SHORT[t.month - 1]} {t:%H:%M}" if long else f"{day} {t:%H}h"
    if long:
        return f"{DAYS_SHORT[t.weekday()]} {t.day} {MONTHS_SHORT[t.month - 1]} {t.year}"
    if range_ == "5A":
        return f"{MONTHS_SHORT[t.month - 1]} {t:%y}"
    return f"{t.day} {MONTHS_SHORT[t.month - 1]}"


def clear(layout: QLayout) -> None:
    while layout.count():
        item = layout.takeAt(0)
        widget = item.widget()
        if widget is not None:
            widget.setParent(None)  # gone now: deleteLater alone leaves it painted until the event loop runs
            widget.deleteLater()
        elif item.layout() is not None:
            clear(item.layout())


def label(text: str = "", size: float | None = None, bold: bool = False, col: str | None = None,
          wrap: bool = False) -> QLabel:
    w = QLabel(text)
    css = []
    if size:
        css.append(f"font-size: {size}pt;")
    if bold:
        css.append("font-weight: 600;")
    if col:
        css.append(f"color: {col};")
    w.setStyleSheet(" ".join(css))
    w.setWordWrap(wrap)
    return w


def muted(text: str = "", size: float = 9, wrap: bool = False) -> QLabel:
    return label(text, size, col=theme.scheme().on_surface_variant, wrap=wrap)


class Card(QFrame):
    """A rounded section with an optional title."""

    def __init__(self, title: str = "", background: str | None = None):
        super().__init__()
        self.setObjectName("pfCard")
        self.setStyleSheet(f"QFrame#pfCard {{ background: {background or theme.scheme().surface_container}; "
                           "border-radius: 20px; }")
        self.body = QVBoxLayout(self)
        self.body.setContentsMargins(18, 14, 18, 14)
        self.body.setSpacing(8)
        if title:
            self.body.addWidget(label(title, 11.5, True))


class ClickRow(QFrame):
    """A hoverable row that calls `on_click`."""

    def __init__(self, on_click, selected: bool = False):
        super().__init__()
        self.on_click = on_click
        self.setObjectName("clickRow")
        s = theme.scheme()
        self.setStyleSheet(f"QFrame#clickRow {{ border-radius: 10px; background: "
                           f"{s.secondary_container if selected else 'transparent'}; }}"
                           f"QFrame#clickRow:hover {{ background: {s.surface_high}; }}")
        self.setCursor(Qt.CursorShape.PointingHandCursor)
        self.row = QHBoxLayout(self)
        self.row.setContentsMargins(8, 6, 8, 6)

    def mouseReleaseEvent(self, event):
        if event.button() == Qt.MouseButton.LeftButton and self.rect().contains(event.position().toPoint()):
            self.on_click()


class PortfolioScreen(QWidget):
    message = Signal(str)
    undoable = Signal(str, object)
    imported = Signal()

    def __init__(self, config):
        super().__init__()
        self.config = config
        self.root: Path | None = None
        self.doc: JsonDoc | None = None
        self.data: pf.Portfolio | None = None
        self.prices = market.Prices.load(prices_path())
        self.summary: pf.Summary | None = None
        self.projection: Projection | None = None
        self.view = "charts"
        self.range = config.portfolio_range if config.portfolio_range in market.RANGES else "1A"
        self.histories: dict[str, object] = {}  # range -> "loading" | History | error text
        self.history_cache = market.HistoryCache()
        self.refreshing = False
        self.refresh_error = ""
        self.pick_year = len(YEARS)
        self.hist_series = TOTAL
        self.hist_window: tuple[int, int] | None = None
        self.hist_pick: int | None = None
        self._groups = None

        outer = QVBoxLayout(self)
        outer.setContentsMargins(16, 12, 16, 0)
        top = QHBoxLayout()
        top.addWidget(label("Portfolio", 16, True))
        top.addStretch()
        s = theme.scheme()
        self.confidential_button = QToolButton()
        self.confidential_button.clicked.connect(self.toggle_confidential)
        self.refresh_button = QToolButton()
        self.refresh_button.setIcon(icons.icon("refresh", s.on_surface, 22))
        self.refresh_button.setToolTip("Actualiser les cours")
        self.refresh_button.clicked.connect(lambda: self.refresh_prices(manual=True))
        self.import_button = QPushButton("Importer depuis PersonalDashboard…")
        self.import_button.clicked.connect(self._import)
        self.add_button = QPushButton("Ajouter un actif")
        self.add_button.setObjectName("primary")
        self.add_button.clicked.connect(lambda: self.edit_asset(None))
        for w in (self.confidential_button, self.refresh_button, self.import_button, self.add_button):
            top.addWidget(w)
        outer.addLayout(top)

        self.error = label(col=s.error, wrap=True)
        self.error.hide()
        outer.addWidget(self.error)

        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        body = QWidget()
        self.body = QBoxLayout(QBoxLayout.Direction.LeftToRight, body)
        self.body.setContentsMargins(0, 8, 4, 16)
        self.body.setSpacing(20)
        self.main = QVBoxLayout()
        self.main.setSpacing(14)
        self.header = Card(background=s.primary_container)
        self.total_label = label(size=26, bold=True, col=s.on_primary_container)
        self.refresh_label = label(size=9, col=s.on_primary_container)
        self.refresh_error_label = label(size=9, col=s.error, wrap=True)
        self.header.body.addWidget(label("Patrimoine net", 10, col=s.on_primary_container))
        self.header.body.addWidget(self.total_label)
        self.header.body.addWidget(self.refresh_label)
        self.header.body.addWidget(self.refresh_error_label)
        self.main.addWidget(self.header)
        tabs = QFrame()
        tabs.setObjectName("mapSwitch")
        tab_row = QHBoxLayout(tabs)
        tab_row.setContentsMargins(2, 2, 2, 2)
        tab_row.setSpacing(2)
        self.tab_group = QButtonGroup(self)
        self.tabs: dict[str, QPushButton] = {}
        for key, text in VIEWS:
            b = QPushButton(text)
            b.setObjectName("mapSegment")
            b.setCheckable(True)
            b.clicked.connect(lambda _=False, k=key: self.show_view(k))
            self.tab_group.addButton(b)
            tab_row.addWidget(b)
            self.tabs[key] = b
        self.main.addWidget(tabs)
        self.panel = QVBoxLayout()
        self.panel.setSpacing(14)
        self.main.addLayout(self.panel)
        self.main.addStretch()
        self.body.addLayout(self.main, 3)
        self.side_widget = QWidget()
        self.side = QVBoxLayout(self.side_widget)
        self.side.setContentsMargins(0, 0, 0, 0)
        self.side.setSpacing(10)
        self.body.addWidget(self.side_widget, 2)
        scroll.setWidget(body)
        outer.addWidget(scroll, 1)
        self.content = scroll
        self.empty = QWidget()
        e = QVBoxLayout(self.empty)
        e.addStretch()
        e.addWidget(label("Aucun actif", 16, True), 0, Qt.AlignmentFlag.AlignHCenter)
        e.addWidget(muted("Ajoute un livret, un compte titres, un bien immobilier ou un prêt pour suivre ton "
                          "patrimoine.", 10, wrap=True), 0, Qt.AlignmentFlag.AlignHCenter)
        e.addStretch()
        outer.addWidget(self.empty, 1)
        self._update_confidential_button()

    # ---- data ----

    @property
    def confidential(self) -> bool:
        return self.config.portfolio_confidential

    def set_store(self, root: Path) -> None:
        self.root = Path(root)
        self.doc = JsonDoc(self.root / pf.PATH)
        self.histories.clear()
        self.load()

    def refresh(self) -> None:
        """After a change on disk (sync): reloads only when the file changed."""
        if self.doc is None:
            return
        if self.data is None or self.doc.changed_on_disk():
            self.load()
        self.import_button.setVisible(pdimport.available(self.root))

    def load(self) -> None:
        if self.doc is None:
            return
        try:
            self.data = pf.Portfolio.parse(self.doc.load())
            self.error.hide()
        except UnreadableFile as error:
            self.data = None
            self.error.setText(f"{error}. Le fichier n'est pas modifié : corrige-le ou restaure-le depuis la "
                               "synchronisation.")
            self.error.show()
        self._track_positions()
        self.import_button.setVisible(pdimport.available(self.root))
        self.render()
        if self.data is not None and self.data.tickers() and (self.prices.stale() or self._missing_quotes()):
            self.refresh_prices()

    def _missing_quotes(self) -> bool:
        return any(t not in self.prices.quotes for t in self.data.tickers())

    def _write(self, new: pf.Portfolio) -> bool:
        """Writes `new` as the file; on a conflict the file is reloaded and nothing on disk is lost."""
        if self.doc is None:
            return False
        try:
            self.doc.save(new.to_json())
        except ExternalChange as error:
            self.message.emit(str(error))
            self.load()
            return False
        except OSError as error:
            self.message.emit(f"Enregistrement impossible : {error}")
            return False
        self.data = new
        self._track_positions()
        self.import_button.setVisible(pdimport.available(self.root))
        self.render()
        return True

    def _track_positions(self) -> None:
        """Histories shown are dropped as soon as the stock positions change (the cache keys on them too)."""
        groups = market.bourse_groups(self.data) if self.data is not None else None
        if groups != self._groups:
            self.histories.clear()
            self._groups = groups

    def change(self, fn) -> bool:
        """Applies `fn` to a copy of the data and writes it; model errors are shown, nothing is half-applied."""
        if self.data is None:
            return False
        new = copy.deepcopy(self.data)
        try:
            fn(new)
        except (ValueError, KeyError, IndexError) as error:
            self.message.emit(str(error).strip("'"))
            return False
        return self._write(new)

    # ---- quotes ----

    def refresh_prices(self, manual: bool = False) -> None:
        if self.data is None or self.refreshing:
            return
        snapshot = copy.deepcopy(self.data)
        prices = market.Prices(dict(self.prices.quotes), self.prices.last_refresh)

        def work():
            market.refresh_prices(market.urllib_get, snapshot, prices)
            cagrs = market.refresh_cagrs(market.urllib_get, snapshot)
            return prices, (snapshot.rates if cagrs else None)

        def done(result):
            self.refreshing = False
            if isinstance(result, Exception):
                self.refresh_error = str(result)
                if manual:
                    self.message.emit(str(result))
            else:
                new_prices, rates = result
                self.refresh_error = ""
                self.prices = new_prices
                try:
                    self.prices.save(prices_path())
                except OSError:
                    pass  # only a cache: the next launch fetches again
                if rates is not None and self.data is not None:
                    self._apply_cagrs(rates)
            self.render()

        self.refreshing = True
        self.refresh_error = ""
        self.render_header()
        run_async(work, done, done)

    def _apply_cagrs(self, rates: list[pf.Rate]) -> None:
        computed = [r for r in rates if r.key.startswith(("category_", "ticker_"))]
        same = all((cur := self.data.rate(r.key)) is not None and (cur.label, cur.rate, cur.source_url) ==
                   (r.label, r.rate, r.source_url) for r in computed)
        if not same:
            self.change(lambda p: [p.upsert_rate(r.key, r.label, r.rate, r.source_url) for r in computed])

    # ---- actions ----

    def toggle_confidential(self) -> None:
        self.config.portfolio_confidential = not self.confidential
        self._update_confidential_button()
        self.render()

    def _update_confidential_button(self) -> None:
        hidden = self.confidential
        self.confidential_button.setIcon(icons.icon("visibility_off" if hidden else "visibility",
                                                    theme.scheme().on_surface, 22))
        self.confidential_button.setToolTip("Afficher les montants" if hidden else "Masquer les montants")

    def show_view(self, key: str) -> None:
        self.view = key
        self.render_panel()

    def edit_asset(self, asset: pf.Asset | None) -> None:
        if self.data is None:
            return
        dialog = AssetDialog(self, self.data, asset)
        if not dialog.exec() or dialog.outcome is None:
            return
        if dialog.outcome[0] == "delete":
            self.delete_asset(asset.id)
            return
        _, type_, name, value, loan, rate = dialog.outcome
        if asset is None:
            self.change(lambda p: p.add_asset(type_, name, value, loan, rate))
            if type_ in pf.TICKER_TYPES:
                created = max(a.id for a in self.data.assets)
                HoldingsDialog(self, self, created).exec()
        else:
            self.change(lambda p: p.update_asset(asset.id, name, value, loan, rate))

    def delete_asset(self, asset_id: int) -> None:
        before = copy.deepcopy(self.data)
        name = before.asset(asset_id).name
        if self.change(lambda p: p.delete_asset(asset_id)):
            self.undoable.emit(f"« {name} » supprimé", lambda: self._restore(before))

    def _restore(self, before: pf.Portfolio) -> None:
        if self.data is not None:
            self._write(copy.deepcopy(before))

    def set_holding(self, asset_id: int, index: int | None, ticker: str, shares: float, category: str) -> bool:
        def fn(p: pf.Portfolio):
            p.set_holding(asset_id, index, ticker, shares)
            p.set_category(ticker, category)
        ok = self.change(fn)
        if ok and (ticker not in self.prices.quotes or market.needs_cagrs(self.data)):
            self.refresh_prices()
        return ok

    def delete_holding(self, asset_id: int, index: int) -> None:
        before = copy.deepcopy(self.data)
        ticker = before.asset(asset_id).holdings[index].ticker
        if self.change(lambda p: p.delete_holding(asset_id, index)):
            self.undoable.emit(f"Position {ticker} supprimée", lambda: self._restore(before))

    def open_holdings(self, asset_id: int) -> None:
        HoldingsDialog(self, self, asset_id).exec()

    def edit_rate(self, key: str, title: str, current: float | None, auto: float | None) -> None:
        dialog = RateDialog(self, title, current, auto)
        if dialog.exec():
            self.change(lambda p: p.set_rate_override(key, dialog.value))

    def _import(self) -> None:
        if self.root is not None and pd_import.ask_and_run(self, self.root):
            self.imported.emit()

    # ---- rendering ----

    def render(self) -> None:
        has = self.data is not None and bool(self.data.assets)
        self.content.setVisible(has)
        self.empty.setVisible(not has and self.data is not None)
        self.add_button.setEnabled(self.data is not None)
        self.refresh_button.setEnabled(self.data is not None and not self.refreshing)
        if not has:
            self.summary = self.projection = None
            return
        self.summary = pf.summarize(self.data, self.prices.quotes)
        self.projection = project(self.data, self.prices.quotes)
        self.tabs["history"].setVisible(bool(market.bourse_groups(self.data)))
        if self.view == "history" and not self.tabs["history"].isVisible():
            self.view = "charts"
        self.render_header()
        self.render_panel()
        self.render_assets()

    def render_header(self) -> None:
        if self.summary is None:
            return
        self.total_label.setText(fmt.eur(self.summary.total, self.confidential))
        if self.refreshing:
            line = "Actualisation des cours…"
        elif self.prices.last_refresh:
            t = datetime.fromisoformat(self.prices.last_refresh.replace("Z", "+00:00")).astimezone()
            line = f"Cours du {t.day} {MONTHS_SHORT[t.month - 1]} à {t:%H:%M}"
        else:
            line = "Cours jamais actualisés"
        self.refresh_label.setText(line)
        self.refresh_error_label.setText(self.refresh_error)
        self.refresh_error_label.setVisible(bool(self.refresh_error))
        self.refresh_button.setEnabled(not self.refreshing)

    def render_panel(self) -> None:
        clear(self.panel)
        self.tabs[self.view].setChecked(True)
        if self.summary is None:
            return
        if self.view == "charts":
            self._charts()
        elif self.view == "projection":
            self._projection()
        else:
            self._history()

    # ---- charts ----

    def _charts(self) -> None:
        s = self.summary
        by_type = [(pf.TYPES[k], v) for k, v in s.by_type.items() if v > 0]
        by_cat = [(k, v) for k, v in s.by_category.items() if v > 0]
        grid = QGridLayout()
        grid.setSpacing(14)
        side_by_side = self._main_width() >= 720 and by_cat
        grid.addWidget(self._donut_card("Par type d'actif", by_type, 0), 0, 0)
        if by_cat:
            grid.addWidget(self._donut_card("Bourse par catégorie", by_cat, 3), 0 if side_by_side else 1,
                           1 if side_by_side else 0)
        self.panel.addLayout(grid)
        if s.account_rates or s.category_rates:
            self.panel.addWidget(self._rates_card())

    def _main_width(self) -> int:
        return self.width() * 3 // 5 if self.width() >= WIDE else self.width()

    def _donut_card(self, title: str, slices: list[tuple[str, float]], offset: int) -> Card:
        card = Card(title)
        hidden = self.confidential
        if not slices:
            card.body.addWidget(muted("Aucune valeur positive", 10))
            return card
        total = sum(v for _, v in slices)
        donut = Donut()
        donut.set_data([k for k, _ in slices], [v for _, v in slices], offset)
        card.body.addWidget(donut)
        legend = QVBoxLayout()
        legend.setSpacing(0)
        rows: list[QLabel] = []
        for i, (name, v) in enumerate(slices):
            row = ClickRow(lambda k=i: show(None if donut.current == k else k))
            dot = label("●", 11, col=color(i + offset))
            text = label(name, 10)
            text.setSizePolicy(QSizePolicy.Policy.Ignored, QSizePolicy.Policy.Preferred)
            row.row.addWidget(dot)
            row.row.addWidget(text, 1)
            row.row.addWidget(muted(fmt.pct(v / total * 100, signed=False), 9))
            if not hidden:
                amount = label(fmt.eur(v), 10)
                amount.setMinimumWidth(90)
                amount.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
                row.row.addWidget(amount)
            legend.addWidget(row)
            rows.append(text)
        card.body.addLayout(legend)

        def show(i):
            donut.set_current(i)
            center(i)

        def center(i):
            if i is None:
                donut.center_text = ("Total", fmt.eur(total, hidden))
            else:
                donut.center_text = (slices[i][0], f"{fmt.eur(slices[i][1], hidden)} · "
                                                   f"{fmt.pct(slices[i][1] / total * 100, signed=False)}")
            for k, t in enumerate(rows):
                f = t.font()
                f.setBold(k == i)
                t.setFont(f)
            donut.update()

        donut.selected.connect(center)
        center(None)
        return card

    def _rates_card(self) -> Card:
        s = self.summary
        card = Card("Taux de projection")
        card.body.addWidget(muted("Clique un taux pour le modifier."))
        for r in s.account_rates:
            card.body.addWidget(self._rate_row(
                r.name, pf.TYPES.get(r.type, r.type), fmt.rate(r.rate) if r.rate is not None else "non défini",
                r.rate is not None, lambda r=r: self.edit_rate(r.key, r.name, r.rate, None)))
        for r in s.category_rates:
            sub = f"CAGR auto {fmt.rate(r.rate)}" if r.override is not None else "CAGR historique"
            card.body.addWidget(self._rate_row(
                r.label, sub, fmt.rate(r.override if r.override is not None else r.rate), r.override is not None,
                lambda r=r: self.edit_rate(r.key, r.label, r.override, r.rate)))
        return card

    def _rate_row(self, name: str, sub: str, value: str, set_: bool, on_click) -> ClickRow:
        s = theme.scheme()
        row = ClickRow(on_click)
        col = QVBoxLayout()
        col.setSpacing(0)
        col.addWidget(label(name, 10))
        col.addWidget(muted(sub, 8.5))
        row.row.addLayout(col, 1)
        pill = QLabel(value)
        bg, fg = (s.secondary_container, s.on_secondary_container) if set_ else (s.surface_high, s.on_surface_variant)
        pill.setStyleSheet(f"background: {bg}; color: {fg}; border-radius: 11px; padding: 3px 10px; font-size: 9pt;")
        row.row.addWidget(pill)
        return row

    # ---- projection ----

    def _projection(self) -> None:
        p = self.projection
        hidden = self.confidential
        xs = [0] + YEARS
        card = Card("Projection du patrimoine")
        head = label(size=18, bold=True)
        caption = muted()
        diff_label = label(size=9)
        card.body.addWidget(caption)
        card.body.addWidget(head)
        card.body.addWidget(diff_label)
        chart = LineChart()
        chart.hidden = hidden
        chart.y_label = fmt.compact_eur
        series = [(a.name, color(i), [a.current] + [a.values[y] for y in YEARS], False) for i, a in enumerate(p.assets)]
        series.append(("Total", theme.scheme().primary, [p.total(y) for y in xs], True))

        def picked(i):
            self.pick_year = i
            year = xs[i]
            caption.setText("Aujourd'hui" if year == 0 else f"Dans {year} an{'s' if year > 1 else ''}")
            head.setText(fmt.eur(p.total(year), hidden))
            diff = p.total(year) - p.total(0)
            diff_label.setText(f"{fmt.signed_eur(diff, hidden)} par rapport à aujourd'hui" if year else "")
            diff_label.setStyleSheet(f"font-size: 9pt; color: {change_color(diff)};")

        chart.picked.connect(picked)
        chart.set_data(xs, series, self.pick_year)
        picked(min(self.pick_year, len(xs) - 1))
        card.body.addWidget(chart)
        card.body.addWidget(muted("Survole la courbe pour choisir l'année."))
        self.panel.addWidget(card)

        table = Card("Par actif")
        grid = QGridLayout()
        grid.setHorizontalSpacing(14)
        grid.setVerticalSpacing(6)
        cols = [0, 5, 10, 20]
        headers = ["Actif"] + ["Auj." if y == 0 else f"+{y} ans" for y in cols] + ["Taux"]
        for c, text in enumerate(headers):
            h = muted(text, 8.5)
            if c:
                h.setAlignment(Qt.AlignmentFlag.AlignRight)
            grid.addWidget(h, 0, c)
        value = lambda a, y: a.current if y == 0 else a.values[y]  # noqa: E731
        for i, a in enumerate(p.assets, start=1):
            name = label(f"<span style='color:{color(i - 1)}'>●</span> {a.name}", 10)
            name.setToolTip(pf.TYPES.get(a.type, a.type))
            grid.addWidget(name, i, 0)
            for c, y in enumerate(cols, start=1):
                v = label(fmt.eur(value(a, y), hidden), 10)
                v.setAlignment(Qt.AlignmentFlag.AlignRight)
                grid.addWidget(v, i, c)
            rate = fmt.rate(a.rate) if a.rate is not None else ("échéancier" if a.type == "dette" else "stable")
            r = muted(rate, 9)
            r.setAlignment(Qt.AlignmentFlag.AlignRight)
            grid.addWidget(r, i, len(cols) + 1)
        last = len(p.assets) + 1
        line = QFrame()
        line.setFixedHeight(1)
        line.setStyleSheet(f"background: {theme.scheme().outline_variant};")
        grid.addWidget(line, last, 0, 1, len(cols) + 2)
        grid.addWidget(label("Total", 10, True), last + 1, 0)
        for c, y in enumerate(cols, start=1):
            v = label(fmt.eur(p.total(y), hidden), 10, True)
            v.setAlignment(Qt.AlignmentFlag.AlignRight)
            grid.addWidget(v, last + 1, c)
        grid.setColumnStretch(0, 1)
        table.body.addLayout(grid)
        self.panel.addWidget(table)

    # ---- history ----

    def _history(self) -> None:
        card = Card("Historique boursier")
        chips = QHBoxLayout()
        chips.setSpacing(6)
        for key in market.RANGES:
            b = QPushButton(key)
            b.setObjectName("chip")
            b.setCheckable(True)
            b.setChecked(key == self.range)
            b.setToolTip(RANGE_TITLES[key])
            b.clicked.connect(lambda _=False, k=key: self.show_range(k))
            chips.addWidget(b)
        chips.addStretch()
        card.body.addLayout(chips)
        state = self.histories.get(self.range)
        if state is None:
            self.show_range(self.range, render=False)
            state = "loading"
        if state == "loading":
            card.body.addWidget(muted(f"Chargement des {RANGE_TITLES[self.range]}…", 10))
        elif isinstance(state, str):
            card.body.addWidget(label(state, 10, col=theme.scheme().error, wrap=True))
            retry = QPushButton("Réessayer")
            retry.clicked.connect(lambda: self.show_range(self.range, retry=True))
            card.body.addWidget(retry, 0, Qt.AlignmentFlag.AlignLeft)
        else:
            self._history_content(card, state)
        self.panel.addWidget(card)

    def show_range(self, key: str, retry: bool = False, render: bool = True) -> None:
        if key != self.range:
            self.hist_window = None
            self.hist_pick = None
        self.range = key
        self.config.portfolio_range = key
        state = self.histories.get(key)
        if state is None or (retry and isinstance(state, str) and state != "loading"):
            self.histories[key] = "loading"
            snapshot = copy.deepcopy(self.data)
            cache = self.history_cache

            def done(result, key=key):
                self.histories[key] = f"Historique indisponible : {result}" if isinstance(result, Exception) \
                    else result
                if self.view == "history" and self.range == key:
                    self.render_panel()

            run_async(lambda: cache.get(market.urllib_get, snapshot, key), done, done)
        if render:
            self.render_panel()

    def _history_content(self, card: Card, h: market.History) -> None:
        hidden = self.confidential
        if len(h.x) < 2:
            card.body.addWidget(muted("Aucune position en bourse à retracer.", 10))
            return
        rows = [(TOTAL, "Total bourse", h.total)] + [(sr.label, sr.label, sr.values) for sr in h.series]
        if self.hist_series not in [k for k, _, _ in rows]:
            self.hist_series = TOTAL
        lo, hi = self.hist_window or (0, len(h.x) - 1)
        hi = min(hi, len(h.x) - 1)
        lo = min(lo, hi - 1)
        name = muted(size=10)
        value = label(size=18, bold=True)
        diff_label = label(size=10)
        span = muted()
        for w in (name, value, diff_label, span):
            card.body.addWidget(w)
        chart = HistoryChart()
        chart.hidden = hidden
        chart.y_label = fmt.compact_eur
        chart.x_label = lambda i: slot_text(h.range, h.x[i], False)
        card.body.addWidget(chart)
        tools = QHBoxLayout()
        reset = QPushButton("Tout afficher")
        tools.addWidget(reset)
        tools.addWidget(muted("Molette pour zoomer, glisser pour se déplacer. Valeur des positions actuelles aux cours "
                              "passés.", wrap=True), 1)
        card.body.addLayout(tools)
        if h.missing:
            card.body.addWidget(label(f"Sans historique Yahoo, non comptés : {', '.join(h.missing)}.", 9,
                                      col=theme.scheme().error, wrap=True))
        table = QVBoxLayout()
        table.setSpacing(0)
        card.body.addLayout(table)

        def current_values():
            return next(v for k, _, v in rows if k == self.hist_series)

        def update_head():
            values = current_values()
            a, b = self.hist_window or (0, len(h.x) - 1)
            end_i = self.hist_pick if self.hist_pick is not None else b
            start, end, diff, pct = market.history_stats(values, a, end_i)
            name.setText(next(lbl for k, lbl, _ in rows if k == self.hist_series))
            value.setText(fmt.eur(end, hidden))
            diff_label.setText(f"{fmt.signed_eur(diff, hidden)} · {fmt.pct(pct)}")
            diff_label.setStyleSheet(f"font-size: 10pt; color: {LOSS if diff < 0 else GAIN};")
            span.setText(f"{slot_text(h.range, h.x[a], True)} → {slot_text(h.range, h.x[end_i], True)}")
            reset.setVisible(a > 0 or b < len(h.x) - 1)

        def update_chart():
            values = current_values()
            a, b = self.hist_window or (0, len(h.x) - 1)
            chart.set_data(values, a, b, LOSS if values[b] < values[a] else GAIN)

        def update_table():
            clear(table)
            a, b = self.hist_window or (0, len(h.x) - 1)
            for key, text, vs in rows:
                row = ClickRow(lambda k=key: select(k), selected=key == self.hist_series)
                col = QVBoxLayout()
                col.setSpacing(0)
                col.addWidget(label(text, 10, bold=key == TOTAL))
                sr = next((x for x in h.series if x.label == key), None)
                if sr and not (len(sr.tickers) == 1 and sr.tickers[0] == key):
                    col.addWidget(muted(", ".join(sr.tickers), 8.5))
                row.row.addLayout(col, 1)
                _, end, _, pct = market.history_stats(vs, a, b)
                row.row.addWidget(label(fmt.pct(pct), 9.5, col=change_color(pct)))
                amount = label(fmt.eur(end, hidden), 10)
                amount.setMinimumWidth(96)
                amount.setAlignment(Qt.AlignmentFlag.AlignRight | Qt.AlignmentFlag.AlignVCenter)
                row.row.addWidget(amount)
                table.addWidget(row)

        def select(key):
            self.hist_series = key
            self.hist_pick = None
            update_chart()
            update_head()
            update_table()

        def window(a, b):
            self.hist_window = (a, b)
            update_head()
            update_table()

        def pick(i):
            self.hist_pick = i
            update_head()

        def reset_window():
            self.hist_window = None
            self.hist_pick = None
            update_chart()
            update_head()
            update_table()

        chart.window_changed.connect(window)
        chart.picked.connect(pick)
        reset.clicked.connect(reset_window)
        self.hist_window = (lo, hi)
        update_chart()
        update_head()
        update_table()

    # ---- accounts ----

    def render_assets(self) -> None:
        clear(self.side)
        s = self.summary
        hidden = self.confidential
        sc = theme.scheme()
        groups: dict[str, list[pf.AssetView]] = {}
        for v in s.assets:
            groups.setdefault(v.asset.type, []).append(v)
        for type_, views in groups.items():
            head = QHBoxLayout()
            head.setContentsMargins(6, 8, 6, 0)
            head.addWidget(label(pf.TYPES.get(type_, type_), 11.5, True, sc.primary), 1)
            head.addWidget(label(fmt.eur(s.by_type.get(type_, 0.0), hidden), 11.5, True,
                                 LOSS if type_ == "dette" else None))
            self.side.addLayout(head)
            if type_ in pf.TICKER_TYPES:
                for v in views:
                    self.side.addWidget(self._account_card(v))
            else:
                card = Card()
                card.body.setContentsMargins(6, 6, 6, 6)
                card.body.setSpacing(0)
                for v in views:
                    row = ClickRow(lambda a=v.asset: self.edit_asset(a))
                    row.row.setContentsMargins(12, 10, 12, 10)
                    col = QVBoxLayout()
                    col.setSpacing(0)
                    name = label(v.asset.name, 10.5, wrap=True)
                    col.addWidget(name)
                    if v.asset.loan:
                        col.addWidget(muted(loan_line(v.asset, v.loan_monthly, hidden), 8.5))
                    row.row.addLayout(col, 1)
                    row.row.addWidget(label(fmt.eur(v.value, hidden), 10.5, True, LOSS if v.value < 0 else None))
                    card.body.addWidget(row)
                self.side.addWidget(card)
        self.side.addStretch()

    def _account_card(self, v: pf.AssetView) -> Card:
        hidden = self.confidential
        sc = theme.scheme()
        card = Card()
        card.body.setContentsMargins(6, 6, 6, 8)
        card.body.setSpacing(0)
        head = ClickRow(lambda: self.open_holdings(v.asset.id))
        head.row.setContentsMargins(12, 8, 4, 8)
        col = QVBoxLayout()
        col.setSpacing(0)
        col.addWidget(label(v.asset.name, 10.5, True))
        n = len(v.lines)
        col.addWidget(muted(f"{n} position{'s' if n > 1 else ''}", 8.5))
        head.row.addLayout(col, 1)
        head.row.addWidget(label(fmt.eur(v.value, hidden), 10.5, True))
        edit = QToolButton()
        edit.setIcon(icons.icon("edit", sc.on_surface, 18))
        edit.setToolTip("Modifier le compte")
        edit.clicked.connect(lambda: self.edit_asset(v.asset))
        head.row.addWidget(edit)
        card.body.addWidget(head)
        if not v.lines:
            card.body.addWidget(muted("   Aucune position : clique le compte pour en ajouter.", 9))
        for line in v.lines:
            row = ClickRow(lambda: self.open_holdings(v.asset.id))
            row.row.setContentsMargins(12, 6, 12, 6)
            left = QVBoxLayout()
            left.setSpacing(0)
            left.addWidget(label(line.ticker, 10, True))
            sub = f"{fmt.shares(line.shares, hidden)} × {fmt.eur(line.price, hidden, 2) if line.price > 0 else '—'}"
            if line.category:
                sub += f" · {line.category}"
            left.addWidget(muted(sub, 8.5))
            row.row.addLayout(left, 1)
            right = QVBoxLayout()
            right.setSpacing(0)
            amount = label(fmt.eur(line.value, hidden), 10)
            amount.setAlignment(Qt.AlignmentFlag.AlignRight)
            change = label(fmt.pct(line.day_change_pct), 8.5, col=change_color(line.day_change_pct))
            change.setAlignment(Qt.AlignmentFlag.AlignRight)
            right.addWidget(amount)
            right.addWidget(change)
            row.row.addLayout(right)
            card.body.addWidget(row)
        return card

    def resizeEvent(self, event):
        super().resizeEvent(event)
        wide = self.width() >= WIDE
        direction = QBoxLayout.Direction.LeftToRight if wide else QBoxLayout.Direction.TopToBottom
        if self.body.direction() != direction:
            self.body.setDirection(direction)
            if self.summary is not None:
                self.render_panel()
