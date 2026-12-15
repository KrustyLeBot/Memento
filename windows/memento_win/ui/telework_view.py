"""The Télétravail module: the year's share of remote work against the 40 % threshold (canton of Geneva), the default
remote weekdays and a calendar of half-days. Click a day, or drag across days (months included), to set them.
Same file and rules as the phone (core/telework.py)."""
from __future__ import annotations

import math
from datetime import date, timedelta
from pathlib import Path

from PySide6.QtCore import QPointF, QRectF, Qt, Signal
from PySide6.QtGui import QColor, QFont, QPainter, QPainterPath, QPen
from PySide6.QtWidgets import (QBoxLayout, QButtonGroup, QComboBox, QDialog, QFrame, QGridLayout, QHBoxLayout, QLabel,
                               QPushButton, QScrollArea, QSizePolicy, QToolTip, QVBoxLayout, QWidget)

from ..core import pdimport
from ..core import telework as tw
from ..core.jsondoc import ExternalChange, JsonDoc, UnreadableFile
from . import finance_format as fmt
from . import pd_import, theme
from .finance_charts import Gauge

OFFICE = "#4C7BD9"
REMOTE = "#2E9E78"
LEAVE = "#E0882A"
HOLIDAY = "#9A6AD6"
STATES = {"office": ("Bureau", OFFICE), "remote": ("Télétravail", REMOTE), "leave": ("Congé", LEAVE)}
MONTHS = ["Janvier", "Février", "Mars", "Avril", "Mai", "Juin", "Juillet", "Août", "Septembre", "Octobre", "Novembre",
          "Décembre"]
DAY_NAMES = ["lundi", "mardi", "mercredi", "jeudi", "vendredi", "samedi", "dimanche"]
WEEKDAYS = [(1, "Lun"), (2, "Mar"), (3, "Mer"), (4, "Jeu"), (5, "Ven")]  # the file's numbering, 0 = Sunday
WIDE = 960  # below this width the stats go above the calendar


def day_text(d: date) -> str:
    return f"{DAY_NAMES[d.weekday()].capitalize()} {d.day}{'er' if d.day == 1 else ''} {MONTHS[d.month - 1].lower()} {d.year}"


def card() -> QFrame:
    frame = QFrame()
    frame.setObjectName("financeCard")
    frame.setStyleSheet(f"QFrame#financeCard {{ background: {theme.scheme().surface_container}; border-radius: 20px; }}")
    return frame


class YearCalendar(QWidget):
    """Twelve months painted in a grid that follows the width. Press and drag selects a range of workable days;
    the release emits `picked` with them."""

    picked = Signal(list)

    GAP = 18

    def __init__(self):
        super().__init__()
        self.days: dict[date, tw.Day] = {}
        self.year = date.today().year
        self.today = date.today()
        self._anchor: date | None = None
        self._hover: date | None = None
        self.cols = 3
        self.cell = 34.0
        self.setMouseTracking(True)
        self.setSizePolicy(QSizePolicy.Policy.Expanding, QSizePolicy.Policy.Preferred)
        self.setMinimumWidth(7 * 30 + 16)

    def set_summary(self, summary: tw.YearSummary) -> None:
        self.year = summary.year
        self.today = date.today()
        self.days = {d.date: d for d in summary.days}
        self._relayout()
        self.update()

    # ---- geometry ----

    def _relayout(self) -> None:
        w = max(self.width(), self.minimumWidth())
        self.cols = max(1, min(4, int((w + self.GAP) // (7 * 34 + self.GAP))))
        self.cell = max(30.0, min(46.0, ((w + self.GAP) / self.cols - self.GAP) / 7))
        height = math.ceil(12 / self.cols) * self._block_h()
        if self.minimumHeight() != height:
            self.setMinimumHeight(int(height))

    def _block_w(self) -> float:
        return 7 * self.cell + self.GAP

    def _block_h(self) -> float:
        return 34 + 22 + 6 * self.cell + self.GAP

    def _origin(self, month: int) -> QPointF:
        i = month - 1
        return QPointF((i % self.cols) * self._block_w(), (i // self.cols) * self._block_h())

    def _cell_rect(self, d: date) -> QRectF:
        o = self._origin(d.month)
        first = date(d.year, d.month, 1).weekday()
        idx = first + d.day - 1
        return QRectF(o.x() + (idx % 7) * self.cell, o.y() + 56 + (idx // 7) * self.cell, self.cell, self.cell)

    def date_at(self, pos) -> date | None:
        col = int(pos.x() // self._block_w())
        row = int(pos.y() // self._block_h())
        if col >= self.cols:
            return None
        month = row * self.cols + col + 1
        if not 1 <= month <= 12:
            return None
        o = self._origin(month)
        x, y = pos.x() - o.x(), pos.y() - o.y() - 56
        if x < 0 or y < 0 or x >= 7 * self.cell:
            return None
        idx = int(y // self.cell) * 7 + int(x // self.cell)
        day = idx - date(self.year, month, 1).weekday() + 1
        try:
            return date(self.year, month, day) if day >= 1 else None
        except ValueError:
            return None

    def selection(self) -> list[date]:
        if self._anchor is None or self._hover is None:
            return []
        a, b = sorted((self._anchor, self._hover))
        out, d = [], a
        while d <= b:
            if d in self.days and self.days[d].workable:
                out.append(d)
            d += timedelta(days=1)
        return out

    # ---- events ----

    def resizeEvent(self, event):
        super().resizeEvent(event)
        self._relayout()

    def mousePressEvent(self, event):
        if event.button() != Qt.MouseButton.LeftButton:
            return
        d = self.date_at(event.position())
        self._anchor = self._hover = d
        self.update()

    def mouseMoveEvent(self, event):
        d = self.date_at(event.position())
        if self._anchor is not None:
            if d is not None and d != self._hover:
                self._hover = d
                self.update()
            return
        day = self.days.get(d) if d else None
        if day is None:
            QToolTip.hideText()
            return
        lines = [day_text(day.date)]
        if day.holiday:
            lines.append(day.holiday)
        elif day.workable:
            am, pm = STATES[day.am or "office"][0], STATES[day.pm or "office"][0]
            lines.append(am if am == pm else f"Matin : {am} · Après-midi : {pm}")
        QToolTip.showText(event.globalPosition().toPoint(), "\n".join(lines), self)

    def mouseReleaseEvent(self, event):
        if event.button() != Qt.MouseButton.LeftButton or self._anchor is None:
            return
        chosen = self.selection()
        if chosen:
            self.picked.emit(chosen)
        self._anchor = self._hover = None
        self.update()

    # ---- painting ----

    def paintEvent(self, event):
        s = theme.scheme()
        p = QPainter(self)
        p.setRenderHint(QPainter.RenderHint.Antialiasing)
        selected = set(self.selection())
        title_font, small, number = QFont(), QFont(), QFont()
        title_font.setPointSizeF(11.5)
        title_font.setBold(True)
        small.setPointSizeF(8)
        number.setPointSizeF(9.5 if self.cell < 38 else 10.5)
        for month in range(1, 13):
            o = self._origin(month)
            p.setPen(QColor(s.on_surface))
            p.setFont(title_font)
            p.drawText(QRectF(o.x() + 4, o.y(), 7 * self.cell, 30), Qt.AlignmentFlag.AlignVCenter, MONTHS[month - 1])
            p.setFont(small)
            p.setPen(QColor(s.on_surface_variant))
            for i, letter in enumerate("LMMJVSD"):
                p.drawText(QRectF(o.x() + i * self.cell, o.y() + 34, self.cell, 20), Qt.AlignmentFlag.AlignCenter, letter)
            d = date(self.year, month, 1)
            p.setFont(number)
            while d.month == month:
                self._paint_day(p, s, d, d in selected)
                d += timedelta(days=1)
        p.end()

    def _paint_day(self, p: QPainter, s, d: date, selected: bool) -> None:
        day = self.days.get(d)
        r = self._cell_rect(d).adjusted(2, 2, -2, -2)
        radius = 8.0
        p.setPen(Qt.PenStyle.NoPen)
        if day is not None and day.holiday:
            c = QColor(HOLIDAY)
            c.setAlphaF(0.30)
            p.setBrush(c)
            p.drawRoundedRect(r, radius, radius)
        elif day is not None and not day.weekend:
            p.save()
            clip = QPainterPath()
            clip.addRoundedRect(r, radius, radius)
            p.setClipPath(clip)
            half = r.height() / 2
            for i, state in enumerate((day.am, day.pm)):
                c = QColor(STATES[state or "office"][1])
                c.setAlphaF(0.42)
                p.setBrush(c)
                p.drawRect(QRectF(r.x(), r.y() + i * half + (0.5 if i else 0), r.width(), half - 0.5))
            p.restore()
        if day is not None and day.overridden:
            p.setBrush(QColor(s.on_surface))
            p.drawEllipse(QPointF(r.right() - 5, r.top() + 5), 2.2, 2.2)
        if d == self.today:
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(QColor(s.primary), 2))
            p.drawRoundedRect(r, radius, radius)
        if selected:
            p.setBrush(Qt.BrushStyle.NoBrush)
            p.setPen(QPen(QColor(s.on_surface), 2.5))
            p.drawRoundedRect(r.adjusted(-1, -1, 1, 1), radius, radius)
        weekend = day is None or day.weekend
        text = QColor(s.on_surface_variant if weekend else s.on_surface)
        if weekend:
            text.setAlphaF(0.6)
        p.setPen(text)
        f = p.font()
        f.setBold(d == self.today)
        p.setFont(f)
        p.drawText(r, Qt.AlignmentFlag.AlignCenter, str(d.day))
        f.setBold(False)
        p.setFont(f)


class DaysDialog(QDialog):
    """Sets the morning and afternoon of some days: whole-day buttons, or a choice per half."""

    def __init__(self, parent, data: tw.Telework, dates: list[date]):
        super().__init__(parent)
        self.result_halves: tuple[str | None, str | None] | None = None
        single = len(dates) == 1
        self.setWindowTitle("Journée" if single else "Journées")
        self.setMinimumWidth(460)
        layout = QVBoxLayout(self)
        layout.setSpacing(12)
        title = QLabel(day_text(dates[0]) if single else
                       f"{len(dates)} jours, du {dates[0].day:02d}/{dates[0].month:02d} au "
                       f"{dates[-1].day:02d}/{dates[-1].month:02d}")
        title.setStyleSheet("font-size: 13pt; font-weight: 600;")
        layout.addWidget(title)

        quick = QHBoxLayout()
        for key, (label, col) in STATES.items():
            b = QPushButton(label)
            b.setObjectName("chip")
            b.setStyleSheet(f"QPushButton#chip {{ border-color: {col}; }}")
            b.clicked.connect(lambda _=False, k=key: self._finish(k, k))
            quick.addWidget(b)
        default = QPushButton("Par défaut")
        default.setObjectName("chip")
        default.clicked.connect(lambda: self._finish("", ""))
        quick.addWidget(default)
        quick.addStretch()
        layout.addLayout(quick)

        cur = data.overrides.get(dates[0].isoformat()) if single else None
        self.groups: list[QButtonGroup] = []
        grid = QGridLayout()
        grid.setHorizontalSpacing(6)
        choices = ([] if single else [(None, "Inchangé")]) + [("", "Défaut")] + \
                  [(k, label) for k, (label, _) in STATES.items()]
        for row, (half_label, current) in enumerate((("Matin", cur.am if cur else None),
                                                     ("Après-midi", cur.pm if cur else None))):
            grid.addWidget(QLabel(half_label), row, 0)
            group = QButtonGroup(self)
            group.setExclusive(True)
            for col, (value, label) in enumerate(choices, start=1):
                b = QPushButton(label)
                b.setObjectName("chip")
                b.setCheckable(True)
                b.setProperty("value", value)
                group.addButton(b)
                grid.addWidget(b, row, col)
                if (single and value == (current or "")) or (not single and value is None):
                    b.setChecked(True)
            self.groups.append(group)
        layout.addLayout(grid)

        buttons = QHBoxLayout()
        buttons.addStretch()
        cancel = QPushButton("Annuler")
        cancel.clicked.connect(self.reject)
        apply = QPushButton("Appliquer")
        apply.setObjectName("primary")
        apply.clicked.connect(lambda: self._finish(*(g.checkedButton().property("value") for g in self.groups)))
        buttons.addWidget(cancel)
        buttons.addWidget(apply)
        layout.addLayout(buttons)

    def _finish(self, am: str | None, pm: str | None) -> None:
        self.result_halves = (am, pm)
        self.accept()


class TeleworkScreen(QWidget):
    message = Signal(str)
    imported = Signal()

    def __init__(self):
        super().__init__()
        self.root: Path | None = None
        self.doc: JsonDoc | None = None
        self.data: tw.Telework | None = None
        current = date.today().year
        self.year = current

        outer = QVBoxLayout(self)
        outer.setContentsMargins(16, 12, 16, 0)
        top = QHBoxLayout()
        title = QLabel("Télétravail")
        title.setStyleSheet("font-size: 16pt; font-weight: 600;")
        top.addWidget(title)
        top.addSpacing(12)
        self.year_box = QComboBox()
        for y in range(current + 1, current - 6, -1):
            self.year_box.addItem(str(y), y)
        self.year_box.setCurrentIndex(1)
        self.year_box.currentIndexChanged.connect(lambda _: self.show_year(self.year_box.currentData()))
        top.addWidget(self.year_box)
        top.addStretch()
        self.import_button = QPushButton("Importer depuis PersonalDashboard…")
        self.import_button.clicked.connect(self._import)
        top.addWidget(self.import_button)
        outer.addLayout(top)

        self.error = QLabel()
        self.error.setWordWrap(True)
        self.error.setStyleSheet(f"color: {theme.scheme().error}; padding: 8px 0;")
        self.error.hide()
        outer.addWidget(self.error)

        scroll = QScrollArea()
        scroll.setWidgetResizable(True)
        scroll.setHorizontalScrollBarPolicy(Qt.ScrollBarPolicy.ScrollBarAlwaysOff)
        body = QWidget()
        self.body = QBoxLayout(QBoxLayout.Direction.LeftToRight, body)
        self.body.setContentsMargins(0, 8, 4, 16)
        self.body.setSpacing(20)
        self.side = QWidget()
        self.side.setFixedWidth(360)
        side = QVBoxLayout(self.side)
        side.setContentsMargins(0, 0, 0, 0)
        side.setSpacing(14)
        side.addWidget(self._stats_card())
        side.addWidget(self._defaults_card())
        side.addStretch()
        self.body.addWidget(self.side, 0, Qt.AlignmentFlag.AlignTop)
        self.calendar = YearCalendar()
        self.calendar.picked.connect(self.edit_days)
        self.body.addWidget(self.calendar, 1, Qt.AlignmentFlag.AlignTop)
        scroll.setWidget(body)
        outer.addWidget(scroll, 1)

    # ---- cards ----

    def _stats_card(self) -> QFrame:
        frame = card()
        v = QVBoxLayout(frame)
        v.setContentsMargins(20, 18, 20, 18)
        v.setSpacing(10)
        row = QHBoxLayout()
        self.pct = QLabel()
        self.pct.setStyleSheet("font-size: 24pt; font-weight: 600;")
        self.pct_caption = QLabel()
        self.pct_caption.setStyleSheet(f"color: {theme.scheme().on_surface_variant};")
        row.addWidget(self.pct)
        row.addWidget(self.pct_caption, 0, Qt.AlignmentFlag.AlignBottom)
        row.addStretch()
        v.addLayout(row)
        self.gauge = Gauge()
        v.addWidget(self.gauge)
        self.verdict = QLabel()
        self.verdict.setWordWrap(True)
        v.addWidget(self.verdict)
        tiles = QHBoxLayout()
        tiles.setSpacing(8)
        self.tiles: dict[str, QLabel] = {}
        for key, label, col in (("worked", "Travaillés", None), ("on_site", "Bureau", OFFICE),
                                ("remote", "Télétravail", REMOTE), ("leave", "Congés", LEAVE)):
            tile = QFrame()
            tile.setObjectName("tile")
            tile.setStyleSheet(f"QFrame#tile {{ background: {theme.scheme().surface_high}; border-radius: 12px; }}")
            t = QVBoxLayout(tile)
            t.setContentsMargins(8, 8, 8, 8)
            t.setSpacing(2)
            caption = QLabel(("● " if col else "") + label)
            caption.setStyleSheet(f"font-size: 8pt; color: {col or theme.scheme().on_surface_variant};")
            value = QLabel()
            value.setStyleSheet("font-size: 13pt; font-weight: 600;")
            t.addWidget(caption)
            t.addWidget(value)
            self.tiles[key] = value
            tiles.addWidget(tile, 1)
        v.addLayout(tiles)
        self.presence = QLabel()
        self.presence.setStyleSheet(f"font-size: 8.5pt; color: {theme.scheme().on_surface_variant};")
        v.addWidget(self.presence)
        return frame

    def _defaults_card(self) -> QFrame:
        frame = card()
        v = QVBoxLayout(frame)
        v.setContentsMargins(20, 16, 20, 16)
        v.setSpacing(10)
        head = QLabel("Jours de télétravail par défaut")
        head.setStyleSheet("font-weight: 600;")
        v.addWidget(head)
        row = QHBoxLayout()
        row.setSpacing(6)
        self.weekday_buttons: dict[int, QPushButton] = {}
        for number, label in WEEKDAYS:
            b = QPushButton(label)
            b.setObjectName("chip")
            b.setCheckable(True)
            b.clicked.connect(self._save_weekdays)
            row.addWidget(b)
            self.weekday_buttons[number] = b
        row.addStretch()
        v.addLayout(row)
        legend = QLabel("   ".join(f"<span style='color:{c}'>●</span> {label}"
                                   for label, c in (("Bureau", OFFICE), ("Télétravail", REMOTE), ("Congé", LEAVE),
                                                    ("Férié", HOLIDAY))))
        v.addWidget(legend)
        hint = QLabel("Clique un jour, ou fais glisser sur plusieurs jours, pour les modifier. Le haut d'une case est "
                      "le matin, le bas l'après-midi ; un point marque un jour modifié.")
        hint.setWordWrap(True)
        hint.setStyleSheet(f"font-size: 8.5pt; color: {theme.scheme().on_surface_variant};")
        v.addWidget(hint)
        return frame

    # ---- data ----

    def set_store(self, root: Path) -> None:
        self.root = Path(root)
        self.doc = JsonDoc(self.root / tw.PATH)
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
            self.data = tw.Telework.parse(self.doc.load())
            self.error.hide()
        except UnreadableFile as error:
            self.data = None
            self.error.setText(f"{error}. Le fichier n'est pas modifié : corrige-le ou restaure-le depuis la "
                               "synchronisation.")
            self.error.show()
        self.import_button.setVisible(pdimport.available(self.root))
        self._render()

    def show_year(self, year: int) -> None:
        self.year = year
        self._render()

    def _render(self) -> None:
        enabled = self.data is not None
        self.side.setEnabled(enabled)
        self.calendar.setEnabled(enabled)
        if not enabled:
            return
        for number, b in self.weekday_buttons.items():
            b.setChecked(number in self.data.remote_days)
        s = tw.compute_year(self.year, self.data)
        accent = theme.scheme().error if s.over_threshold else REMOTE
        self.pct.setText(fmt.num(s.remote_pct, 2) + " %")
        self.pct.setStyleSheet(f"font-size: 24pt; font-weight: 600; color: {accent};")
        self.pct_caption.setText(f"de télétravail en {s.year}")
        self.gauge.set_value(s.remote_pct, accent)
        if s.over_threshold:
            plural = "s" if s.to_recover > 1 else ""
            self.verdict.setText(f"Au-dessus du seuil de 40 % : encore {fmt.days(s.to_recover)} jour{plural} au "
                                 "bureau pour y revenir.")
            self.verdict.setStyleSheet(f"color: {theme.scheme().error};")
        else:
            self.verdict.setText("Sous le seuil de 40 % (canton de Genève, fériés compris).")
            self.verdict.setStyleSheet("")
        for key in self.tiles:
            self.tiles[key].setText(fmt.days(getattr(s, key)))
        self.presence.setText(f"Présence : {fmt.num(s.on_site_pct, 2)} % · jours comptés par demi-journée")
        self.calendar.set_summary(s)

    def _save(self, change) -> None:
        """Applies `change` to the data and writes the file; on a conflict the data is reloaded and nothing is lost
        on disk."""
        if self.data is None or self.doc is None:
            return
        try:
            change(self.data)
            self.doc.save(self.data.to_json())
        except ExternalChange as error:
            self.message.emit(str(error))
            self.load()
            return
        except (OSError, ValueError) as error:
            self.message.emit(f"Enregistrement impossible : {error}")
            self.load()
            return
        self.import_button.setVisible(pdimport.available(self.root))
        self._render()

    def _save_weekdays(self) -> None:
        days = [n for n, b in self.weekday_buttons.items() if b.isChecked()]
        self._save(lambda t: setattr(t, "remote_days", days))

    def edit_days(self, dates: list[date]) -> None:
        if self.data is None:
            return
        dialog = DaysDialog(self, self.data, dates)
        if dialog.exec() and dialog.result_halves is not None:
            am, pm = dialog.result_halves
            self._save(lambda t: t.apply([d.isoformat() for d in dates], am, pm))

    def _import(self) -> None:
        if self.root is not None and pd_import.ask_and_run(self, self.root):
            self.imported.emit()

    def resizeEvent(self, event):
        super().resizeEvent(event)
        wide = self.width() >= WIDE
        direction = QBoxLayout.Direction.LeftToRight if wide else QBoxLayout.Direction.TopToBottom
        if self.body.direction() != direction:
            self.body.setDirection(direction)
            if wide:
                self.side.setFixedWidth(360)
            else:
                self.side.setMinimumWidth(0)
                self.side.setMaximumWidth(16777215)
